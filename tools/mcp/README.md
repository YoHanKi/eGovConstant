# eGovConstant MCP server

Lets an AI coding agent look names up in the same Korean government standard dictionary
(행정표준용어) the IDE plugin uses, instead of inventing identifiers.

AI 코딩 에이전트가 변수명을 직접 지어내지 않고, 플러그인과 동일한 행정표준용어 사전에서
표준 변수명을 조회할 수 있게 합니다.

---

## How it works / 동작 방식

```
agent  ──stdio JSON-RPC──▶  egovconstant-mcp.mjs  ──HTTP──▶  IDE built-in server
                                                              └─ EgovDictionaryRestService
                                                                 └─ the same index the plugin searches
```

Ranking, Hangul initial-consonant search, and any dictionary the user imported all live in the
plugin. The MCP server is a thin proxy rather than a second implementation, so results match what the
tool window shows — and the user's own imported entries are visible too.

**The IDE has to be running.** That is the trade-off for reusing the plugin's index and seeing custom
entries.

랭킹·초성 검색·사용자 임포트 사전이 모두 플러그인 쪽에 있으므로, 이 서버는 재구현이 아닌 얇은
프록시입니다. 따라서 도구 창에서 보이는 결과와 일치하며 사용자가 추가한 항목도 함께 조회됩니다.
**대신 IDE가 실행 중이어야 합니다.**

## Requirements

- Node.js 18 or newer (no dependencies, built-ins only)
- An IDE with the eGovConstant plugin installed and running

## Setup

`.mcp.json` in the repository root already registers the server for this project. For another project,
or for a user-level configuration:

```json
{
  "mcpServers": {
    "egovconstant": {
      "command": "node",
      "args": ["/absolute/path/to/tools/mcp/egovconstant-mcp.mjs"],
      "env": { "EGOVCONSTANT_PORT": "63342" }
    }
  }
}
```

### Port / 포트

The IDE's built-in server defaults to **63342**. When several IDEs run at once, later ones take the
next free port — a sandbox IDE started by `./gradlew runIde` typically lands on 63343. Check
<kbd>Settings</kbd> → <kbd>Advanced Settings</kbd> → <kbd>Built-in server</kbd> and set
`EGOVCONSTANT_PORT` accordingly.

IDE 내장 서버 기본 포트는 **63342**입니다. IDE를 여러 개 실행하면 뒤에 뜬 쪽이 다음 포트를
사용하므로(`runIde` 샌드박스는 보통 63343), 설정에서 확인해 `EGOVCONSTANT_PORT`를 맞추세요.

## Tools

| Tool | Purpose |
|---|---|
| `egov_search` | Look up a Korean term, an English abbreviation, or Hangul initial consonants. Returns the official abbreviation plus camelCase, PascalCase, snake_case and CONSTANT_CASE spellings. |
| `egov_convert` | Check a name you already have against the standard, and convert it into all four spellings. |
| `egov_status` | Report how many entries are loaded. Useful for checking the connection. |

### Example

```
egov_search { "query": "사용자아이디" }
```

```json
{
  "query": "사용자아이디",
  "count": 1,
  "results": [
    {
      "type": "TERM",
      "koName": "사용자아이디",
      "enAbbr": "USER_ID",
      "description": "...",
      "domain": "아이디",
      "camel": "userId",
      "pascal": "UserId",
      "snake": "user_id",
      "constant": "USER_ID",
      "score": 10000
    }
  ]
}
```

`egov_search` also accepts `type` (`TERM` | `WORD` | `DOMAIN`) and `limit`.

Initial-consonant search works: `{ "query": "ㅅㅇㅈ" }` finds 사용자, 승인자, 사업장 and so on.

`DOMAIN` entries carry no English abbreviation, so they have no `camel`/`snake` fields. That is
deliberate — the dictionary has no Latin name for them, and generating one from the Korean name
produces identifiers like `가격n10`.

### Validating a name you already have

```
egov_convert { "abbreviation": "userName" }
```

```json
{
  "ok": true,
  "input": "userName",
  "camel": "userName",
  "snake": "user_name",
  "standard": false,
  "spelledOutWords": [{ "word": "name", "abbreviation": "nm" }],
  "standardSpelling": { "camel": "userNm", "snake": "user_nm", "constant": "USER_NM" },
  "warning": "Not standard as written. Use standardSpelling, ..."
}
```

The standard names a concept with each word's **abbreviation**, so `userName` is the right concept
spelled the wrong way. When a part of the name is not standard vocabulary at all it appears in
`unknownTokens` and there is no `standardSpelling` — search the Korean concept with `egov_search`
instead of correcting it.

표준용어는 표준단어의 **영문약어**를 조합해 만듭니다. `userName` 은 개념은 맞지만 표기가 틀린
경우이며, `standardSpelling` 에 바른 표기가 들어옵니다. 사전에 없는 단어가 섞여 있으면
`unknownTokens` 만 채워지고 교정안은 제공하지 않습니다.

## The HTTP endpoints

The MCP server is a convenience wrapper. The endpoints are plain read-only HTTP, so a shell script, a
code generator or a CI check can use them directly.

```bash
curl 'http://127.0.0.1:63342/api/egovconstant/status'
curl 'http://127.0.0.1:63342/api/egovconstant/search?q=사용자&type=TERM&limit=5'
curl 'http://127.0.0.1:63342/api/egovconstant/convert?abbr=USER_ID_YN'
```

Requests that send no `Origin` header are served directly; requests that do — which in practice means
a browser — go through the platform's usual confirmation. So local tooling works without a dialog on
every call, while a web page cannot quietly query the IDE.

Nothing here can modify the dictionary or touch the project.

## Troubleshooting

| Symptom | Cause |
|---|---|
| `Could not reach the IDE on 127.0.0.1:63342` | The IDE is not running, or its built-in server is on another port. See **Port** above. |
| `HTTP 404` | The IDE is running but without this plugin version. The endpoint was added in 2.0.0. |
| `entries: 0` | The index is still building. Retry in a moment. |
