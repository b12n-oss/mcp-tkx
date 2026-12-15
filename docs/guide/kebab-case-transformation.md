# Kebab-case key transformation

This is the most distinctive ergonomic choice in this fork. Your handler code uses kebab-case keys (`:max-tokens`, `:input-schema`, `:list-changed`); the wire format uses camelCase (`maxTokens`, `inputSchema`, `listChanged`). Conversion happens at the transport layer, not inside handlers.

## Why kebab-case

The MCP spec and JSON-RPC use camelCase keys on the wire. Idiomatic Clojure uses kebab-case. The fork's stance is that handlers should look like Clojure, not like a JS port:

```clojure fragment
;; Handler code, kebab-case throughout
(def my-tool
  {:name "summarize"
   :description "Summarize text"
   :input-schema {:type "object"
                  :properties {:text {:type "string"}}}
   :output-schema {:type "object"
                   :properties {:summary {:type "string"}}}
   :tool-fn (fn [_context {:keys [text]}]
              {:content [{:type "text" :text "..."}]
               :is-error false
               :structured-content {:summary "..."}})})

;; Same data on the wire (what the client sees)
{
  "name": "summarize",
  "description": "Summarize text",
  "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}},
  "outputSchema": {"type": "object", "properties": {"summary": {"type": "string"}}},
  ...
}
```

You never write `:inputSchema` in handler code. The toolkit's internal handlers (`prompt-list-handler`, `resource-list-handler`, `tool-list-handler`, etc.) all expect kebab-case keys when reading your registered prompts / resources / tools, and emit kebab-case keys in their results. The conversion to / from camelCase happens at the JSON encode / decode boundary you control.

## Where the conversion happens

Two functions in `mcp-toolkit.protocol` do it, one per direction:

- `protocol/decode-message` takes a JSON-RPC message parsed with plain string keys and returns the library's version of it, with kebab-case keyword keys.
- `protocol/encode-message` takes a library message and returns one with string keys, ready for a JSON writer that has no key function.

A transport parses with the default mapper, calls `decode-message`, and on the way out calls `encode-message` and writes with the default mapper. In the canonical wiring ([`example/cljc-server-stdio/src/example/my_server.cljc`](https://github.com/b12n-oss/mcp-tkx/blob/main/example/cljc-server-stdio/src/example/my_server.cljc)):

```clojure fragment
;; Outbound: kebab-case keywords -> camelCase string keys
(def context
  {:session session
   :send-message (let [^OutputStreamWriter writer *out*]
                   (fn [message]
                     (.write writer (j/write-value-as-string (protocol/encode-message message)))
                     (.write writer "\n")
                     (.flush writer)))})

;; Inbound: camelCase string keys -> kebab-case keywords
(defn listen-messages [context reader]
  (let [{:keys [send-message]} context]
    (loop []
      (when-some [line (.readLine reader)]
        (let [message (try (protocol/decode-message (j/read-value line))
                           (catch Exception _
                             (send-message json-rpc/parse-error-response)
                             nil))]
          (when message (json-rpc/handle-message context message))
          (recur))))))
```

The functions are field-aware because a message holds two kinds of keys. Protocol fields such as `inputSchema` and `isError` are the library's, so they convert. Keys that a tool author chose (a property name, an argument, a `structuredContent` field) belong to the author, so they cross unchanged. Converting those too is what produced a schema with `"properties": {"filePath": ...}` next to `"required": ["file-path"]`. See [Wire-to-Clojure key reference](#wire-to-clojure-key-reference) for exactly which fields are which.

`protocol/encode-key` and `protocol/decode-key` are still public. They convert one key, and the message functions build on them. **Use them, or the message functions, rather than `camel-snake-kebab` directly.** They wrap `csk` and add the two exceptions the protocol requires, and both exceptions fail silently if you skip them:

- **A leading underscore survives.** `"_meta"` decodes to `:_meta`. Raw
  `csk/->kebab-case-keyword` returns `:meta`, so every `_meta` field on the
  message quietly stops matching.
- **A namespaced key stays a string, verbatim.** `"io.modelcontextprotocol/protocolVersion"`
  decodes to itself. Raw `csk` mangles it to
  `:io.modelcontextprotocol/protocol-version`, and re-encoding drops the
  namespace, so the field never round-trips. Every `2026-07-28` `_meta` key is
  namespaced, and so is every multi round-trip correlation key.

Ordinary fields behave identically either way, which is exactly why the
difference is easy to miss until a `_meta` field goes missing in production.

Both message functions walk the whole document, so you don't walk anything yourself. A set anywhere in a message is written as a JSON array.

## Wire-to-Clojure key reference

This is the table of every conversion that fires in the MCP protocol, pulled from the MIGRATION-2025-11-25 doc and verified against the schema:

| Wire (camelCase) | Clojure (kebab-case) |
|---|---|
| `inputSchema` | `:input-schema` |
| `outputSchema` | `:output-schema` |
| `structuredContent` | `:structured-content` |
| `isError` | `:is-error` |
| `mimeType` | `:mime-type` |
| `listChanged` | `:list-changed` |
| `maxTokens` | `:max-tokens` |
| `toolChoice` | `:tool-choice` |
| `toolUseId` | `:tool-use-id` |
| `modelPreferences` | `:model-preferences` |
| `intelligencePriority` | `:intelligence-priority` |
| `speedPriority` | `:speed-priority` |
| `costPriority` | `:cost-priority` |
| `systemPrompt` | `:system-prompt` |
| `stopReason` | `:stop-reason` |
| `stopSequences` | `:stop-sequences` |
| `includeContext` | `:include-context` |
| `requestedSchema` | `:requested-schema` |
| `elicitationId` | `:elicitation-id` |
| `statusMessage` | `:status-message` |
| `oneOf` | `:one-of` |
| `anyOf` | `:any-of` |
| `minItems` | `:min-items` |
| `maxItems` | `:max-items` |
| `taskId` | `:task-id` |
| `pollInterval` | `:poll-interval` |
| `nextCursor` | `:next-cursor` |
| `hasMore` | `:has-more` |
| `progressToken` | `:progress-token` |
| `requestId` | `:request-id` |
| `clientInfo` | `:client-info` |
| `serverInfo` | `:server-info` |
| `protocolVersion` | `:protocol-version` |
| `resourceTemplates` | `:resource-templates` |
| `uriTemplate` | `:uri-template` |
| `serverInstructions` | `:server-instructions` |

When in doubt: write kebab-case for protocol fields. If the spec says camelCase, the table above covers it.

### Which keys cross unchanged

Some fields hold data the tool author or the client chose, so their keys keep the spelling they were written with. Outbound, a keyword key becomes its full name (`:file-path` goes out as `"file-path"`) and a string key stays as it is. Inbound, each key becomes a keyword with the same spelling (`"user_id"` becomes `:user_id`, `"maxResults"` becomes `:maxResults`, `"src/a.clj"` becomes `:src/a.clj`).

| Field | Rule |
|---|---|
| `arguments` in `tools/call`, `prompts/get` and `completion/complete` `context` | Verbatim when the value is an object. A `prompts/list` entry's `arguments` is an array of protocol objects, so it converts as usual. |
| `structuredContent` | Verbatim. |
| `content` of an elicitation result | Verbatim when the object has an `action` beside it. Everywhere else `content` is a content block and converts. |
| `input` of a sampling `tool_use` block | Verbatim. |
| `experimental` in client and server capabilities | Verbatim. |
| `metadata` in `sampling/createMessage` params | Verbatim. |
| `inputRequests` and `inputResponses` (2026-07-28) | The map's own keys stay strings in both directions. Each value goes through the normal rules. |

Everything under a verbatim field is verbatim, `_meta` keys and keys containing a slash included.

### JSON Schemas

`inputSchema`, `outputSchema` and an elicitation `requestedSchema` are JSON Schema documents, and the walk treats their keys in three ways.

- **Keywords convert.** `:max-length` and `:maxLength` both go out as `"maxLength"`, and come back as `:max-length`. This holds whether you wrote the keyword as a keyword or a string, so `"any-of"` and `:any-of` are the same keyword. Keys starting with `$` (`$ref`, `$defs`) and `x-` (`x-mcp-header`) stay verbatim.
- **Names stay as written.** The keys of `properties`, `patternProperties`, `$defs`, `definitions`, `dependentSchemas`, `dependentRequired` and `dependencies` are author names, and so are the entries of `required`. A property declared `:file-path` goes out as `"file-path"`, and `required` agrees with it. Inbound, `required` entries come back as strings.
- **Instance data stays as written.** `enum`, `const`, `default` and `examples` hold values, not schema, so their keys follow the verbatim rule.

Subschemas are walked wherever the JSON Schema dialect puts them: `items`, `prefixItems`, `additionalItems`, `additionalProperties`, `unevaluatedProperties`, `unevaluatedItems`, `contains`, `contentSchema`, `propertyNames`, `not`, `if`, `then`, `else`, `anyOf`, `oneOf` and `allOf`. Any other keyword converts its key, and its value goes through the verbatim walk, so keys inside it go out as strings with their spelling and come back as keywords with the same spelling.

### What still converts

Three places hold arbitrary JSON but still go through the old rules: the contents of `_meta` (underscore and namespaced keys stay, ordinary keys convert), `error.data` in a JSON-RPC error, and the `data` of a logging notification. See [the 2.0.0 migration guide](https://github.com/b12n-oss/mcp-tkx/blob/main/docs/reference/MIGRATION-2.0.0.md#what-still-converts).

## Edge case: keys that are already lowercase or that contain non-ASCII

For an ordinary field, `protocol/decode-key` delegates to
`csk/->kebab-case-keyword`, which is robust to:

- Already-lowercase strings: `"name"` → `:name`, `"text"` → `:text`. No-op.
- Snake_case (rare in MCP): `"server_info"` → `:server-info`.
- Acronyms-as-prefixes: `"URLMessage"` → `:url-message` (but `"urlMessage"` also → `:url-message`).
- Single-letter acronyms: `"isOK"` → `:is-ok`.

`protocol/encode-key` is the inverse and delegates to `csk/->camelCaseString`: `:url-message` → `"urlMessage"`. The first segment is always lowercase; subsequent segments capitalise the first letter.

Neither function delegates for the two protocol exceptions. A key starting with `_`, and a key containing `/`, are returned verbatim in both directions:

```clojure
(protocol/decode-key "_meta")                                   ;=> :_meta
(protocol/decode-key "io.modelcontextprotocol/protocolVersion") ;=> "io.modelcontextprotocol/protocolVersion"
(protocol/decode-key "inputSchema")                             ;=> :input-schema
```

The one trap: **string keys that are already camelCase** survive intact through `csk/->camelCaseString`, `"inputSchema"` stays `"inputSchema"`. So if you happen to mix `:input-schema` and `"inputSchema"` in the same map, both serialize to the same wire key. Don't rely on that, pick one.

## Setup for STDIO (JVM)

Library deps:

```clojure
{:deps {metosin/jsonista                   {:mvn/version "0.3.13"}
        camel-snake-kebab/camel-snake-kebab {:mvn/version "0.4.3"}}}
```

Wiring (full version in [`example/cljc-server-stdio/src/example/my_server.cljc`](https://github.com/b12n-oss/mcp-tkx/blob/main/example/cljc-server-stdio/src/example/my_server.cljc)):

```clojure fragment
(:require
 [jsonista.core :as j]
 [mcp-toolkit.protocol :as protocol])

;; Outbound: no key function on the mapper, the library has already
;; converted the keys.
(defn send-line [^OutputStreamWriter writer message]
  (.write writer (j/write-value-as-string (protocol/encode-message message)))
  (.write writer "\n")
  (.flush writer))

;; Inbound: parse with string keys, then decode.
(defn read-line! [reader]
  (when-some [line (.readLine reader)]
    (protocol/decode-message (j/read-value line))))
```

`jsonista` is a Jackson wrapper, so the encoding is fast (~5x faster than `cheshire` in microbenchmarks) and predictable. Any writer that takes plain string keys works the same way: `cheshire` on Babashka, `clojure.data.json`, or `js/JSON` on Node.

## Setup for shadow-cljs / Node.js

`JSON.parse` has no key function, so the Node side was always parse, then convert. The conversion is now one call each way:

```clojure fragment
(:require
 [mcp-toolkit.protocol :as protocol])

;; Outbound
(defn send-message [message]
  (js/process.stdout.write
   (-> (protocol/encode-message message)
       clj->js
       js/JSON.stringify
       (str "\n"))))

;; Inbound
(defn parse-line [line]
  (-> (js/JSON.parse line)
      js->clj
      protocol/decode-message))
```

Do not pass `:keywordize-keys true` to `js->clj`. It keywordises every key before `decode-message` runs, which destroys `_meta` and namespaced keys, and `decode-message` expects string keys.

## Setup for HTTP / SSE

The same pattern applies in [`example/clj-server-sse/`](https://github.com/b12n-oss/mcp-tkx/tree/main/example/clj-server-sse), http-kit + reitit middleware reads the request body, parses it and calls `decode-message`, hands the Clojure map to `json-rpc/handle-message`, and writes the response back through `encode-message`. The transport changes; the kebab-case story doesn't.

## Writing JSON Schemas

The `:input-schema` and `:output-schema` values are JSON Schema documents, and the message functions know it. You can write the keywords either way, and property names go out exactly as you spell them:

```clojure
{:type "object"
 :properties {:file-path {:type "string"
                          :min-length 1}}   ; goes out as "minLength"
 :additional-properties false               ; goes out as "additionalProperties"
 :required [:file-path]}                    ; "file-path", matching the property
```

Both `:min-length` and `:minLength` reach the wire as `minLength`, so pick one style and keep to it. The property name is the one decision that now belongs to you. The client sees `file-path` and sends `file-path` back, and the handler receives `{:file-path ...}`. If you want the client to see `filePath`, write `:filePath`, and the handler receives `:filePath`.

A transport that still uses `encode-key` and `decode-key` through a JSON mapper doesn't get any of this. It converts every key, including property names, and that is how a schema ends up with a property `filePath` and a `required` entry `file-path`. [Switch it](https://github.com/b12n-oss/mcp-tkx/blob/main/docs/reference/MIGRATION-2.0.0.md#switching-a-transport).

The 2025-11-25 spec adopts JSON Schema 2020-12 explicitly, see [2025-11-25 features](2025-11-25-features.md) §JSON Schema dialect.

## See also

- [Architecture](architecture.md): the message lifecycle that this conversion sits at the boundary of.
- [Extraction recipes](extraction-recipes.md): Recipe 1 lifts this kebab-case transport pattern out of the toolkit for use in other JSON-RPC services.
- [Migrating to 2.0.0](https://github.com/b12n-oss/mcp-tkx/blob/main/docs/reference/MIGRATION-2.0.0.md): what changed for tool authors, clients and transports.
- The canonical wiring is in [`example/cljc-server-stdio/src/example/my_server.cljc`](https://github.com/b12n-oss/mcp-tkx/blob/main/example/cljc-server-stdio/src/example/my_server.cljc).
