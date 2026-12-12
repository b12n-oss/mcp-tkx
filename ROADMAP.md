# Roadmap

Status of `mcp-tkx`, and what is deliberately not done yet.

## Not implemented

**Pagination.** `prompts/list`, `resources/list` and `tools/list` do not
paginate. The handlers leave a `#_#_:next-cursor "next-page-cursor"`
placeholder where the cursor would go. Clients that expect a cursor get
a single full page instead.

**Babashka support.** The CLJC core runs on the JVM and on Node via
shadow-cljs. It does not load on Babashka. The blocker is `promesa`,
which `mcp-toolkit.json-rpc` depends on for its promise-based handler
contract: loading it under `bb --classpath $(clojure -Spath)` fails at
`promesa/util.cljc:9:3` on an unresolvable
`java.util.concurrent.locks.ReentrantLock` import. Supporting bb means
finding a promise layer that bb can load.

## Deliberately deferred

These are known and chosen, not oversights.

**The docs site is built but not published.** The deploy job is gated on
a `PUBLISH_SITE` repository variable that is not set, and GitHub Pages
is not enabled. Both are waiting on the decision to open source this
repo.

**No `upstream` remote.** Stale `refs/remotes/upstream/*` tracking refs
exist from an earlier clone, but no remote is configured. As a result no
document here states how far this fork has diverged from upstream, since
that number cannot be verified without adding the remote back.

**No Clojars release.** The library is consumed by git SHA. The `:jar`
and `:deploy` aliases carry the right coordinate,
`io.github.b12n-oss/mcp-tkx`, so that a future release cannot land on
Metosin's coordinate by accident, but neither alias is used today.

## Done

Protocol support for four handshake revisions (`2024-11-05`, `2025-03-26`,
`2025-06-18`, `2025-11-25`) with automatic negotiation, plus the stateless
`2026-07-28` revision on both sides. Elicitation and
server description from the `2025-11-25` revision, plus tasks, which the
spec itself marks experimental. A Malli schema registry for protocol
types.
Dynamic resources via `:read-fn`. Four runnable examples, including a
complete Streamable HTTP reference implementation with session
management, the JSON-or-SSE response flip, `Last-Event-Id` resumability
and Host/Origin validation.

## 2026-07-28, and what is left of it

The stateless core and Multi Round-Trip Requests are done on both sides.
`server/discover`, per-request `_meta`, `resultType` on every result,
`ttlMs` and `cacheScope` on the six cacheable ones, deterministic list
ordering and the renumbered error codes all work. A client fulfils a
server's requests for input and retries automatically, so calling code does
not change between revisions. `subscriptions/listen` carries change
notifications on both sides, and `example/clj-server-streamable-http` ships
a stateless HTTP transport for it beside the 2025 one. See
[the guide page](docs/guide/2026-07-28-stateless.md).

Two pieces of the revision are not implemented.

**Tasks as an extension.** Tasks moved out of the core protocol into
`io.modelcontextprotocol/tasks`, and the redesign replaced the blocking
`tasks/result` with polling via `tasks/get`, added `tasks/update`, and
dropped `tasks/list`. The experimental in-core implementation is still
here, and it is still reachable from the handshake revisions only.

**Streamable HTTP header requirements.** The revision requires `Mcp-Method`
and `Mcp-Name` on POST requests and adds `x-mcp-header` for passing custom
headers from tool parameters. The example transport predates all of that.
It also still implements the session id and the resumability that
`2026-07-28` removed, which is correct for the revisions it serves and wrong
for this one.

## Spec coverage plan, from the 2026-12-12 audit

This section compares the library against the `modelcontextprotocol`
repository at `f440e1ea` (2026-12-10): the `2026-07-28` revision, the
`draft` that will become the next one, and the official extensions under
`docs/extensions/`. Each item below was checked in the source, not taken
from earlier entries in this file. The phases are ordered so that each one
unblocks the next.

### Phase 1: correctness fixes in what already ships

These are bugs or omissions in features the library already claims, so they
come before anything new.

- **Payload keys are rewritten at the JSON boundary.** The transports run
  `protocol/encode-key` over the whole message, so a tool whose
  `inputSchema` has a `user_id` property advertises `userId`, while its
  `required` array still says `"user_id"`. The schema a client receives
  contradicts itself. The same rewrite turns the `x-mcp-header` schema
  keyword into `xMcpHeader`, and it reaches tool arguments,
  `structuredContent`, elicitation `requestedSchema` and elicitation
  `content`. `2026-07-28` loosened `inputSchema`, `outputSchema` and
  `structuredContent` to arbitrary JSON, which makes this worse. User data
  has to cross the boundary verbatim, the way `_meta` keys already do.
  `GAPS.md` has the repro.
- **List entries drop fields.** `tool-list-handler` keeps only `:name`,
  `:title`, `:description`, `:input-schema`, `:icon` and `:output-schema`.
  Tool `annotations`, present since `2025-03-26`, never reach a client, and
  neither does `_meta` on any list entry. MCP Apps links a tool to its UI
  through that `_meta`, so it depends on this fix.
- **Icons use the wrong shape.** The library has a singular `:icon` string
  where the schema wants `icons: Icon[]` on tools, prompts, resources,
  templates and server info.
- **The client drops `instructions`** from the `initialize` result. Already
  in `GAPS.md`.
- **Pagination.** The three list handlers still return one page. The skills
  and events extensions both paginate their own list methods, so this has to
  exist before either of them.

### Phase 2: small `2026-07-28` and draft items

- **An `extensions` field in capabilities.** Both `ClientCapabilities` and
  `ServerCapabilities` carry `extensions` keyed by identifier. The server
  needs to advertise registered extensions in `server/discover`, the client
  needs to send its own in `io.modelcontextprotocol/clientCapabilities`, and
  a handler needs a way to ask whether the calling client declared one.
  Every extension in phase 4 negotiates through this field.
- **OpenTelemetry trace context.** Nothing reads or sets `traceparent`,
  `tracestate` or `baggage` in `_meta`. Exposing them on the handler context
  and letting the client set them is enough.
- **`_meta` on input requests and responses (draft).** The draft restores
  `_meta` on `CreateMessageRequestParams`, both elicitation param types,
  `ElicitResult` and `ListRootsResult`. `impl/mrtr.cljc` doesn't carry it
  through, so the multi round-trip path should pass it both ways.

### Phase 3: the Streamable HTTP transport for `2026-07-28`

This was already listed above and is unchanged by the audit. The example
transport needs to require `Mcp-Method` and `Mcp-Name`, answer a mismatch
with `HeaderMismatchError` (`-32020`, already defined in `protocol.cljc`),
and support `x-mcp-header`, which depends on the key fix in phase 1. Routing
for a dual-era session belongs in the same piece of work.

### Phase 4: official extensions

All four have a Final SEP. They are listed in the order we'd take them.

| Extension | Identifier | Methods | Depends on |
|---|---|---|---|
| Tasks (SEP-2663) | `io.modelcontextprotocol/tasks` | `tasks/get`, `tasks/update`, `tasks/cancel`, unsolicited task handles | phase 2 `extensions` |
| Skills (SEP-2640) | `io.modelcontextprotocol/skills` | `skills/list`, `skills/get` | pagination, `extensions` |
| MCP Apps (SEP-1865) | `io.modelcontextprotocol/ui` | none new; `ui://` resources linked from tool `_meta` | list-entry `_meta` |
| Events (SEP-3415, extension in Beta) | `io.modelcontextprotocol/events` | `events/list`, `events/subscribe`, `events/poll`, `events/stream`, `notifications/events/list_changed` | pagination, `extensions`, a streaming transport |

Tasks goes first because the in-core experimental version is still here and
still served to handshake clients. Once the extension exists, the in-core
version stays only for `2025-11-25`. For MCP Apps the library's part is
small: helpers to register a `ui://` resource and to attach it to a tool.

### Not planned, and why

- **Authorization.** `2026-07-28` changes OAuth in several ways: `iss`
  validation, `application_type` at registration, credentials keyed by
  issuer, and Client ID Metadata Documents replacing Dynamic Client
  Registration. The two auth extensions add client credentials and
  enterprise-managed authorization on top. The library has no OAuth code at
  all, since auth sits in the HTTP layer the application owns, so none of
  this applies until that changes.
- **`$ref` resolution and composition bounds.** These rules bind whoever
  validates a schema. The library doesn't validate `inputSchema` or
  `outputSchema`, so there's nothing to change unless validation is added.
- **Removing Roots, Sampling and Logging.** `2026-07-28` deprecates all
  three, but the policy keeps a deprecated feature for at least twelve
  months. They stay working. The guide should mark them deprecated.

## Dual-era serving

Done in the library. `(server/create-session {:dual-era? true ...})` answers
a handshake client and a stateless one on the same session, choosing per
request: a protocol version in `_meta` selects stateless semantics, an
`initialize` selects the handshake.

Not done in the example HTTP transport. The stateless transport routes a
notification by the subscription id the library stamps on it, and drops
anything untagged. On a dual session the untagged copy is the one meant for
the handshake client's own connection, so an HTTP transport serving both
needs to hold that connection and send it there. stdio needs nothing: one
process is one connection, and the subscription id separates the streams.

Two things about the implementation are worth keeping written down, because
both were confirmed rather than assumed and both fail silently.

Merging the two dispatch tables and letting `notifications/initialized` swap
in the post-handshake table does not work. It shrinks the table from 16
entries to 14 as soon as one handshake client connects, stranding every
stateless client on that session. The dual table is therefore fixed for the
session's life, and the handshake table it delegates to moves underneath it.

Era detection keys on a protocol version being present, not absent. The
stateless handler is lenient about a missing version so the STDIO
`server/discover` probe works, and that leniency is ambiguity here, so the
dual dispatcher decides first. `server/discover` is the single exception.

## Pagination, and why it is still not done

`2026-07-28` touched the list-result path, since every list result now
carries `ttlMs` and `cacheScope`. That made it worth asking whether
pagination should ride along. It should not.

The two are unrelated. Caching is about how long a client may reuse a
result, and pagination is about splitting one that is too big. The revision
requires the first and says nothing about the second. The
`#_#_:next-cursor` placeholders in the three list handlers are untouched,
and a client that expects a cursor still gets a single full page.

What did land is the ordering the revision asks for. List results are now
sorted, by name for tools and prompts and by URI for resources and
templates, which is a precondition for stable pagination if it is ever
added.

## Partially done

Three things work well enough to use but do not fully match the spec.
`README.md`'s capability table has the detail.

- **Sampling with tools.** `request-sampling` refuses a tool-carrying
  request when the client has not declared the `sampling.tools`
  capability, rejecting with `:missing-client-capability` rather than
  sending something the client cannot answer. The `FIXME` this entry
  used to cite is gone from the source; `CHANGELOG.md` records when.
- **Icons.** Shipped as a singular `:icon` holding a bare URI string,
  where the spec wants `icons?: Icon[]`, an array of objects. Icons are
  not attached to server info at all, so a spec-conforming client will
  not see one.
- **`_meta` passthrough.** Works inbound and on results, but the three
  list handlers drop `:_meta` from every entry they return.
