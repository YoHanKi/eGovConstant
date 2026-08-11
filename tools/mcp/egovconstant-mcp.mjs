#!/usr/bin/env node
/**
 * MCP server exposing the eGovConstant dictionary to AI coding agents.
 *
 * Why this exists: an agent asked to name a Korean domain concept in code will otherwise invent an
 * identifier. This lets it look the concept up in the same 7,200-entry government standard dictionary the
 * IDE plugin uses, and get back the official abbreviation plus all four spellings.
 *
 * Transport is stdio with newline-delimited JSON-RPC 2.0, which is what MCP clients speak.
 *
 * Ranking, Hangul initial-consonant search and the user's own imported entries all live in the plugin, so
 * this process is a thin proxy over the IDE's built-in web server rather than a second implementation.
 * That means the IDE must be running -- which is also what makes a user's imported dictionary visible here.
 *
 * No dependencies: Node built-ins only.
 *
 * Configuration (environment):
 *   EGOVCONSTANT_PORT  built-in server port (default 63342)
 *   EGOVCONSTANT_HOST  host to reach it on   (default 127.0.0.1)
 */

import { createInterface } from 'node:readline';
import { request } from 'node:http';

const HOST = process.env.EGOVCONSTANT_HOST ?? '127.0.0.1';
const PORT = Number(process.env.EGOVCONSTANT_PORT ?? 63342);
const BASE = `/api/egovconstant`;
const SERVER_NAME = 'egovconstant';
const SERVER_VERSION = '2.0.0';
/**
 * Protocol versions this server actually implements, newest first.
 *
 * Echoing back whatever the client asked for -- which is what happened before -- claims support for
 * versions that do not exist yet, and the client then holds the server to them.
 */
const SUPPORTED_PROTOCOLS = ['2025-06-18', '2025-03-26', '2024-11-05'];
const DEFAULT_PROTOCOL = SUPPORTED_PROTOCOLS[SUPPORTED_PROTOCOLS.length - 1];
const REQUEST_TIMEOUT_MS = 10_000;

/** Calls the plugin's REST endpoint. Deliberately sends no Origin header, which is what it allows. */
function callPlugin(path, params = {}) {
  const query = new URLSearchParams(
    Object.entries(params).filter(([, v]) => v !== undefined && v !== null && v !== ''),
  ).toString();
  const fullPath = query ? `${BASE}/${path}?${query}` : `${BASE}/${path}`;

  return new Promise((resolve, reject) => {
    const req = request(
      { host: HOST, port: PORT, path: fullPath, method: 'GET', headers: { Accept: 'application/json' } },
      (res) => {
        let body = '';
        res.setEncoding('utf8');
        res.on('data', (chunk) => (body += chunk));
        res.on('end', () => {
          if (res.statusCode === 429) {
            // Named rather than passed through: the platform's 429 body is an HTML page, and an agent
            // that cannot tell a rate limit from a crash retries immediately and stays limited.
            reject(
              new Error(
                'RATE_LIMITED: the IDE endpoint accepts a limited number of requests per minute. ' +
                  'Wait about a minute before trying again, and prefer one search per concept ' +
                  'over repeated lookups of the same one.',
              ),
            );
            return;
          }
          if (res.statusCode !== 200) {
            reject(new Error(`The IDE returned HTTP ${res.statusCode}: ${body.slice(0, 200)}`));
            return;
          }
          try {
            resolve(JSON.parse(body));
          } catch {
            reject(new Error(`The IDE returned a non-JSON response: ${body.slice(0, 200)}`));
          }
        });
      },
    );

    req.setTimeout(REQUEST_TIMEOUT_MS, () => {
      req.destroy(new Error('The IDE did not respond within 10s.'));
    });

    req.on('error', (err) => {
      const hint =
        err.code === 'ECONNREFUSED'
          ? `Could not reach the IDE on ${HOST}:${PORT}. Open the IDE with the eGovConstant plugin ` +
            `installed, or set EGOVCONSTANT_PORT if its built-in server uses a different port ` +
            `(Settings | Advanced Settings | Built-in server).`
          : err.message;
      reject(new Error(hint));
    });

    req.end();
  });
}

const TOOLS = [
  {
    name: 'egov_search',
    description:
      'Search the Korean government standard dictionary (행정표준용어) for a term and get the ' +
      'standardized identifier for it. Accepts a Korean term, an English abbreviation, or Hangul ' +
      'initial consonants. Use this before naming a variable, field, or database column that ' +
      'represents a Korean public-sector domain concept, instead of inventing a name. Each result ' +
      'includes the official abbreviation and camelCase, PascalCase, snake_case and CONSTANT_CASE ' +
      'spellings.',
    inputSchema: {
      type: 'object',
      properties: {
        query: {
          type: 'string',
          description:
            'Korean term (사용자아이디), English abbreviation (USER_ID), or initial consonants (ㅅㅇㅈ).',
        },
        type: {
          type: 'string',
          enum: ['TERM', 'WORD', 'DOMAIN'],
          description:
            'Optional filter. TERM is a full standard term, WORD a single vocabulary word, DOMAIN a ' +
            'data-type domain. Omit to search all three.',
        },
        limit: {
          type: 'integer',
          minimum: 1,
          maximum: 200,
          description:
            'Maximum results. Defaults to 5, which is enough to choose from; raise it only when the ' +
            'first few are all wrong.',
        },
      },
      required: ['query'],
    },
  },
  {
    name: 'egov_convert',
    description:
      'Check whether a name you already have is standard, and convert it into camelCase, PascalCase, ' +
      'snake_case and CONSTANT_CASE. The response carries `standard`. When it is false, read on: ' +
      '`standardSpelling` holds the corrected name in all four spellings and `spelledOutWords` says ' +
      'which words were written out instead of abbreviated (userName -> userNm, because the standard ' +
      'word 명 is NM); `unknownTokens` lists parts that are not standard vocabulary at all, in which ' +
      'case there is no correction and you should search the Korean concept with egov_search instead. ' +
      'Use this to validate a name you have; use egov_search when you have a concept and need a name.',
    inputSchema: {
      type: 'object',
      properties: {
        abbreviation: {
          type: 'string',
          description: 'Any identifier or abbreviation: USER_ID, REG_YMD, userName.',
        },
      },
      required: ['abbreviation'],
    },
  },
  {
    name: 'egov_status',
    description:
      'Report how many dictionary entries are loaded, including any the user imported, and the plugin ' +
      'version. For diagnosing an unexpectedly empty search result -- the other tools report their own ' +
      'connection problems, so there is no need to call this first.',
    inputSchema: { type: 'object', properties: {} },
  },
];

/** Results per search when the caller does not say. The endpoint's own default is higher. */
const DEFAULT_SEARCH_LIMIT = 5;

async function runTool(name, args) {
  switch (name) {
    case 'egov_search': {
      const query = args?.query;
      if (typeof query !== 'string' || query.trim() === '') {
        throw new Error('`query` is required.');
      }
      return callPlugin('search', {
        q: query,
        type: args?.type,
        limit: args?.limit ?? DEFAULT_SEARCH_LIMIT,
      });
    }
    case 'egov_convert': {
      const abbr = args?.abbreviation;
      if (typeof abbr !== 'string' || abbr.trim() === '') {
        throw new Error('`abbreviation` is required.');
      }
      return callPlugin('convert', { abbr });
    }
    case 'egov_status':
      return callPlugin('status');
    default:
      throw new Error(`Unknown tool: ${name}`);
  }
}

function send(message) {
  process.stdout.write(`${JSON.stringify(message)}\n`);
}

function respond(id, result) {
  send({ jsonrpc: '2.0', id, result });
}

function respondError(id, code, message) {
  send({ jsonrpc: '2.0', id, error: { code, message } });
}

async function handle(message) {
  const { id, method, params } = message;

  // Notifications carry no id and must not be answered.
  const isNotification = id === undefined || id === null;

  switch (method) {
    case 'initialize':
      respond(id, {
        protocolVersion: SUPPORTED_PROTOCOLS.includes(params?.protocolVersion)
          ? params.protocolVersion
          : DEFAULT_PROTOCOL,
        capabilities: { tools: {} },
        serverInfo: { name: SERVER_NAME, version: SERVER_VERSION },
      });
      return;

    case 'notifications/initialized':
    case 'initialized':
      return;

    case 'ping':
      if (!isNotification) respond(id, {});
      return;

    case 'tools/list':
      respond(id, { tools: TOOLS });
      return;

    case 'tools/call': {
      const toolName = params?.name;
      try {
        const result = await runTool(toolName, params?.arguments ?? {});
        // The endpoint marks its own failures rather than signalling them with a status code, so that
        // callers get JSON either way. Surfacing that as a tool error keeps the agent from reading a
        // rejection as a result.
        if (result && result.ok === false) {
          respond(id, {
            content: [{ type: 'text', text: JSON.stringify(result.error ?? result) }],
            isError: true,
          });
          return;
        }
        // Not pretty-printed. Indentation added roughly 44% to a response that is already mostly Korean
        // text, and every byte of it lands in the agent's context for no gain -- nothing reads this by eye.
        respond(id, {
          content: [{ type: 'text', text: JSON.stringify(result) }],
        });
      } catch (err) {
        // Reported as a tool-level error so the agent can read the message and adjust, rather than as a
        // protocol failure.
        respond(id, {
          content: [{ type: 'text', text: `eGovConstant error: ${err.message}` }],
          isError: true,
        });
      }
      return;
    }

    default:
      if (!isNotification) respondError(id, -32601, `Method not found: ${method}`);
  }
}

const reader = createInterface({ input: process.stdin, crlfDelay: Infinity });

reader.on('line', (line) => {
  const trimmed = line.trim();
  if (trimmed === '') return;
  let message;
  try {
    message = JSON.parse(trimmed);
  } catch {
    respondError(null, -32700, 'Parse error');
    return;
  }
  handle(message).catch((err) => {
    respondError(message?.id ?? null, -32603, err.message);
  });
});

reader.on('close', () => process.exit(0));
