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
const DEFAULT_PROTOCOL = '2024-11-05';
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
          description: 'Maximum results (default 20).',
        },
      },
      required: ['query'],
    },
  },
  {
    name: 'egov_convert',
    description:
      'Convert a standard abbreviation such as USER_ID into camelCase, PascalCase, snake_case and ' +
      'CONSTANT_CASE, following the same rules the plugin applies. Use this when you already know the ' +
      'abbreviation and only need the spelling for a particular language.',
    inputSchema: {
      type: 'object',
      properties: {
        abbreviation: { type: 'string', description: 'For example USER_ID or REG_YMD.' },
      },
      required: ['abbreviation'],
    },
  },
  {
    name: 'egov_status',
    description:
      'Report how many dictionary entries are loaded, including any the user imported. Useful to check ' +
      'the connection before relying on the other tools.',
    inputSchema: { type: 'object', properties: {} },
  },
];

async function runTool(name, args) {
  switch (name) {
    case 'egov_search': {
      const query = args?.query;
      if (typeof query !== 'string' || query.trim() === '') {
        throw new Error('`query` is required.');
      }
      return callPlugin('search', { q: query, type: args?.type, limit: args?.limit });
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
        protocolVersion: params?.protocolVersion ?? DEFAULT_PROTOCOL,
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
        respond(id, {
          content: [{ type: 'text', text: JSON.stringify(result, null, 2) }],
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
