# Migrating to 2.0.0

Version 2.0.0 changes how keys cross the JSON boundary. This is the fork's own guide. The library has two new functions, `protocol/encode-message` and `protocol/decode-message`, and a transport that calls them carries tool arguments and schema property names across exactly as written. A transport that keeps its old key mapper behaves as it did before, bugs included, so nothing changes until you switch.

## What changed and why

MCP is camelCase on the wire and the library is kebab-case inside, so every transport converted keys. It did that for every key in the message, through a JSON mapper's key function, and that included keys the tool author chose. A tool whose schema had the property `:file-path` and `:required [:file-path]` went out as

```json
{"properties": {"filePath": {"type": "string"}}, "required": ["file-path"]}
```

so `required` named a property that didn't exist, and every call to that tool was invalid. Snake_case authors hit the same thing from the other side: `user_id` went out as `userId` while `required` still said `user_id`. The same rewrite turned `x-mcp-header`, the `2026-07-28` keyword that maps a parameter to an HTTP header, into `xMcpHeader`, and it renamed nested data. An argument `{"env": {"PATH_VAR": "x"}}` arrived as `{:env {:path-var "x"}}`, and a `structuredContent` key `"file_name"` went out as `"fileName"`.

With the new functions, protocol fields still convert and the data inside a message doesn't. The rules are in [Kebab-case key transformation](../guide/kebab-case-transformation.md#wire-to-clojure-key-reference). In short:

- User data crosses verbatim: tool and prompt `arguments` (when an object), `structuredContent`, elicitation `content` (when beside `action`), `tool_use` `input`, capability `experimental` and sampling `metadata`.
- In a JSON Schema (`inputSchema`, `outputSchema`, `requestedSchema`), keywords still convert, so `:max-length` goes out as `maxLength`. Property names and `required` entries stay as written. Keys starting with `$` or `x-` stay as written.
- The keys of `inputRequests` and `inputResponses` stay strings.
- A set anywhere in a message is written as a JSON array.

## What it means for you

### Tool authors

Once the transport you run on has switched:

- **Kebab-case property names** (`:file-path`). Your handler still receives `{:file-path ...}`. Clients now see `file-path` in the schema and send `file-path`, where they used to see `filePath`. The schema agrees with itself, which is the fix.
- **snake_case or camelCase property names** (`:user_id`, `:maxResults`). The handler now receives `:user_id` and `:maxResults`. It used to receive `:user-id` and `:max-results`. This is the break that makes this a major version. Destructure with the spelling you declared in the schema:

  ```clojure fragment
  ;; before: schema declared :user_id, handler read the converted key
  (fn [_ctx {:keys [user-id]}] ...)

  ;; after: the handler reads what the schema says
  (fn [_ctx {:keys [user_id]}] ...)
  ```

- **Nested argument data and `structuredContent`** keep their exact keys, in both directions. `{"env" {"PATH_VAR" "x"}}` arrives as `{:env {:PATH_VAR "x"}}`, and a key containing a slash such as `"src/a.clj"` arrives as `:src/a.clj`.
- **Schema keywords** written in kebab-case or in camelCase both keep working, as keywords or as strings.

### Client code

Arguments you pass to a tool call go out as written. If you passed `{:max-results 5}` to a server whose schema says `maxResults`, you relied on the old conversion. Pass `{:maxResults 5}` now, or read the property names from the tool list you received. That list now holds the server author's names, so reading them from the list is the safer habit.

Results work the same way in reverse. Keys inside a result's `structuredContent` come back as keywords with the spelling the server used.

## Switching a transport

A transport reads JSON with string keys and no key function, calls `decode-message`, and on the way out calls `encode-message` and writes with no key function. The four example transports in `example/` made this change, and the diff in each is small.

### A jsonista mapper

Before:

```clojure fragment
(def object-mapper
  (j/object-mapper {:decode-key-fn protocol/decode-key
                    :encode-key-fn protocol/encode-key}))

(defn parse-message [body]
  (j/read-value body object-mapper))

(defn ->json [v]
  (j/write-value-as-string v object-mapper))
```

After:

```clojure fragment
(defn parse-message [body]
  (protocol/decode-message (j/read-value body)))

(defn ->json [v]
  (j/write-value-as-string (protocol/encode-message v)))
```

### A `transform-keys` call on Node

Before:

```clojure fragment
(defn send-message [message]
  (js/process.stdout.write
   (-> (cske/transform-keys protocol/encode-key message)
       clj->js
       js/JSON.stringify
       (str "\n"))))

(defn parse-line [line]
  (->> (js->clj (js/JSON.parse line))
       (cske/transform-keys protocol/decode-key)))
```

After:

```clojure fragment
(defn send-message [message]
  (js/process.stdout.write
   (-> (protocol/encode-message message)
       clj->js
       js/JSON.stringify
       (str "\n"))))

(defn parse-line [line]
  (-> (js/JSON.parse line)
      js->clj
      protocol/decode-message))
```

Keep `js->clj` without `:keywordize-keys`. `decode-message` expects string keys, and keywordizing first destroys `_meta` and namespaced keys before the decoder sees them.

On Babashka the same shape works with cheshire: `(protocol/decode-message (json/parse-string s))` and `(json/generate-string (protocol/encode-message m))`. `jolt bb:smoke` round-trips both.

`encode-key` and `decode-key` are unchanged and still public. They convert one key, and the two message functions are built on them.

## What still converts

Three places can hold arbitrary JSON and still go through the old key rules, so a key you choose in them can be renamed.

- **`_meta` contents.** Keys that start with an underscore or contain a slash stay as written. Ordinary keys convert, because the library reads fields such as `progressToken` as kebab-case keywords.
- **`error.data`** in a JSON-RPC error. The library writes spec-defined fields into it, so treating it as opaque needs its own decision.
- **The `data` of a logging notification** (`notifications/message`).

If you put your own keys in any of these, spell them the way the library would read them back, or avoid relying on their casing. `ROADMAP.md` lists these as the remaining part of this fix.
