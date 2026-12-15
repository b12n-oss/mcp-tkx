# Gaps

Things mcp-tkx gets wrong or doesn't do yet, each with a repro.

| Found in | Gap | Repro | Workaround |
|---|---|---|---|
| client use over HTTP (2026-12-12) | The client drops the server's `instructions` from the `initialize` answer. `send-first-handshake-message` destructures only `protocol-version`, `capabilities` and `server-info` in its `p/then` (`src/mcp_toolkit/client.cljc`) and never stores `instructions`. Only the `server/discover` path stores it, as `:server-instructions`. The server does send it: a raw POST of initialize gets `"instructions"` back. | A server session created with `:server-instructions "use echo"`, served over a streamable HTTP transport. Connect a client session to it, send the handshake and wait on `:on-initialized`. `(:server-info @session)` is `{:name "s" :version "0"}`, `(:server-instructions @session)` is nil. Run on jolt v0.8.34-254-g38b3ea2a8 at mcp-tkx 55c11b5. | Read the instructions from a raw initialize POST. Fix: destructure `instructions` in the initialize `p/then` and `assoc` it as `:server-instructions`, as the discover path does. |
