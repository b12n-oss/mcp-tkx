(ns mcp-toolkit.protocol
  "Protocol version constants and the wire vocabulary shared by the client
   and the server.

   Two protocol families are supported. The 2025 family negotiates a version
   once, during `initialize`, and keeps it on the session. The 2026-07-28
   family is stateless: every request carries its own protocol version and
   client capabilities inside `_meta`, and there is no handshake at all."
  (:require
   [camel-snake-kebab.core :as csk]
   [clojure.string :as str]))

(def latest-protocol-version
  "The newest protocol revision this library implements."
  "2026-07-28")

(def supported-protocol-versions
  "Every protocol revision this fork implements except the original
   `2024-11-05`.

   This is NOT the list of revisions the library speaks, and nothing in
   `src/` reads it. A session's own supported list is built by
   `mcp-toolkit.server/create-session`, which picks one of three lists
   depending on whether the session is plain, stateless or dual-era. That
   is the list `initialize` negotiates against. In particular `2024-11-05`
   is absent here but is spoken by every handshake session."
  ["2025-03-26" "2025-06-18" "2025-11-25" "2026-07-28"])

(def stateless-protocol-versions
  "Revisions that have no initialize handshake and no protocol-level session."
  #{"2026-07-28"})

(defn stateless?
  "Returns true when the given protocol version drops the handshake and the
   session, which is what 2026-07-28 did.

   Args:
     protocol-version - A protocol version string

   Returns:
     true for a stateless revision, false otherwise."
  [protocol-version]
  (contains? stateless-protocol-versions protocol-version))

;; ---------------------------------------------------------------------------
;; _meta keys
;;
;; These are namespaced strings on the wire and they stay strings inside the
;; library too. They must NOT become keywords: camel-snake-kebab drops the
;; namespace when it re-encodes a namespaced keyword, so
;; :io.modelcontextprotocol/protocol-version would go out as "protocolVersion"
;; and no client would recognise it. See `mcp-toolkit.impl.mrtr` for the same
;; rule applied to multi round-trip correlation keys.
;; ---------------------------------------------------------------------------

(def log-level->importance
  "The eight logging levels the spec defines, ordered by severity.

   Shared rather than private, because the server API filters notifications
   against it and the handshake handler has to reject a level that is not in
   it. A level outside this map is not a quieter level, it is a protocol
   error."
  {"debug"     0
   "info"      1
   "notice"    2
   "warning"   3
   "error"     4
   "critical"  5
   "alert"     6
   "emergency" 7})

(def meta-protocol-version "io.modelcontextprotocol/protocolVersion")
(def meta-client-capabilities "io.modelcontextprotocol/clientCapabilities")
(def meta-client-info "io.modelcontextprotocol/clientInfo")
(def meta-log-level "io.modelcontextprotocol/logLevel")
(def meta-server-info "io.modelcontextprotocol/serverInfo")
(def meta-subscription-id "io.modelcontextprotocol/subscriptionId")

(defn- key->string
  "Renders a key as its full wire string.

   `name` alone is not enough: it drops the namespace of a namespaced keyword,
   which is exactly the data these functions exist to protect."
  [k]
  (if (and (keyword? k) (some? (namespace k)))
    (str (namespace k) "/" (name k))
    (name k)))

(defn opaque-wire-key?
  "Returns true when a wire key must survive the JSON boundary verbatim
   rather than being converted to a kebab-case keyword.

   Two kinds of key qualify. Anything starting with an underscore is a
   protocol-defined field such as `_meta`. Anything containing a slash is a
   namespaced extension key, which covers every 2026-07-28 `_meta` key and
   every multi round-trip correlation key.

   Transports need this. A transport that converts these keys silently
   corrupts them, and the failure is invisible until a client ignores a
   field it should have understood.

   Args:
     k - A key, as a string or as something `name` accepts

   Returns:
     true when the key must be preserved verbatim."
  [k]
  (let [s (key->string k)]
    (or (str/starts-with? s "_")
        (str/includes? s "/"))))

;; ---------------------------------------------------------------------------
;; Error codes
;;
;; 2026-07-28 partitions the JSON-RPC server-error range. -32000 to -32019 is
;; implementation-defined, and -32020 to -32099 belongs to the specification.
;; The three MCP codes were renumbered into that block when it was defined.
;; ---------------------------------------------------------------------------

(def header-mismatch-code -32020)
(def missing-required-client-capability-code -32021)
(def unsupported-protocol-version-code -32022)

(def invalid-params-code
  "2026-07-28 reports a missing resource as Invalid Params, aligning with
   JSON-RPC. Earlier revisions used the MCP-specific -32002."
  -32602)

(def legacy-resource-not-found-code
  "The code earlier revisions use for a missing resource."
  -32002)

;; ---------------------------------------------------------------------------
;; JSON key conversion
;;
;; MCP is camelCase on the wire and this library is kebab-case inside, so a
;; transport has to convert in both directions. Doing that with a plain
;; camel-snake-kebab call is wrong in two ways that fail silently, which is
;; why these live here rather than in each transport.
;; ---------------------------------------------------------------------------

(defn decode-key
  "Converts one inbound JSON key.

   Ordinary protocol fields become kebab-case keywords. Two kinds of key do
   not. A leading underscore marks a protocol-defined field, so `_meta`
   becomes :_meta rather than losing its underscore. A key containing a slash
   is a namespaced extension key and stays a string, because turning it into a
   keyword would lose the namespace on the way back out.

   Args:
     k - The key as it appeared in the JSON

   Returns:
     A keyword for ordinary and underscore-prefixed keys, the original string
     for namespaced ones."
  [k]
  (let [s (key->string k)]
    (cond
      (str/starts-with? s "_") (keyword s)
      (str/includes? s "/")    s
      :else (csk/->kebab-case-keyword s))))

(defn encode-key
  "Converts one outbound key to its JSON form.

   Args:
     k - A keyword or string key

   Returns:
     The camelCase string for ordinary keys, and the key verbatim for
     underscore-prefixed and namespaced ones."
  [k]
  (let [s (key->string k)]
    (if (opaque-wire-key? s)
      s
      (csk/->camelCaseString k))))

;; ---------------------------------------------------------------------------
;; JSON Schema keys
;;
;; A JSON Schema mixes two kinds of key. The keywords (`maxLength`, `items`)
;; belong to the protocol and convert like any other field. The names inside
;; `properties` and friends belong to the schema's author, and a tool called
;; `user_id` must still say `user_id` on the wire. These walks tell the two
;; apart by position.
;; ---------------------------------------------------------------------------

(defn- verbatim->wire
  "Walks user data on its way out: every map key becomes its full name as a
   string, nothing is case-converted. Vectors and other sequentials map
   element-wise, scalars pass through."
  [x]
  (cond
    (map? x)        (persistent!
                     (reduce-kv (fn [m k v] (assoc! m (key->string k) (verbatim->wire v)))
                                (transient {})
                                x))
    (sequential? x) (mapv verbatim->wire x)
    :else           x))

(defn- wire->verbatim
  "Walks user data on its way in: every string map key becomes a keyword with
   the same spelling, nothing is case-converted. Vectors map element-wise."
  [x]
  (cond
    (map? x)        (persistent!
                     (reduce-kv (fn [m k v] (assoc! m (keyword (key->string k)) (wire->verbatim v)))
                                (transient {})
                                x))
    (sequential? x) (mapv wire->verbatim x)
    :else           x))

(def ^:private schema-name-maps
  #{"properties" "patternProperties" "$defs" "definitions" "dependentSchemas"})

(def ^:private schema-subschemas
  #{"items" "prefixItems" "additionalProperties" "unevaluatedProperties"
    "unevaluatedItems" "contains" "propertyNames" "not" "if" "then" "else"
    "anyOf" "oneOf" "allOf"})

(def ^:private schema-data-keywords
  #{"enum" "const" "default" "examples"})

(defn- schema-passthrough-key?
  "True for `$`-prefixed and `x-`-prefixed keys, which keep their spelling."
  [s]
  (or (str/starts-with? s "$") (str/starts-with? s "x-")))

(defn- schema-key-kind
  "Classifies a schema keyword by its wire spelling. Returns the keyword's
   kind (:name-map, :dependent-required, :required, :subschema, :data or
   :other) and the wire string itself."
  [k]
  (let [full (key->string k)
        wire (cond
               (schema-passthrough-key? full) full
               (keyword? k)                   (encode-key k)
               :else                          full)]
    [(cond
       (schema-name-maps wire)      :name-map
       (= "dependentRequired" wire) :dependent-required
       (= "required" wire)          :required
       (schema-subschemas wire)     :subschema
       (schema-data-keywords wire)  :data
       :else                        :other)
     wire]))

(defn- name-map-out
  [f m]
  (if (map? m)
    (persistent!
     (reduce-kv (fn [acc k v] (assoc! acc (key->string k) (f v)))
                (transient {})
                m))
    m))

(defn- name-map-in
  [f m]
  (if (map? m)
    (persistent!
     (reduce-kv (fn [acc k v] (assoc! acc (keyword (key->string k)) (f v)))
                (transient {})
                m))
    m))

(defn ^:no-doc encode-schema
  "Converts a JSON Schema from its library form to its wire form.

   Schema keywords convert with `encode-key`, except `$`-prefixed and
   `x-`-prefixed ones, which keep their spelling. Names the schema's author
   chose (the keys of `properties`, `$defs` and the like, and the entries of
   `required`) go out as their full names, unconverted. Subschemas are
   walked the same way, element-wise when given as an array. The values of
   `enum`, `const`, `default` and `examples` are user data and go out with
   only their keys turned into strings.

   Args:
     schema - A schema, or any JSON value: maps, vectors, booleans, scalars

   Returns:
     The schema with string keys, safe to write as JSON with no key function."
  [schema]
  (cond
    (map? schema)
    (persistent!
     (reduce-kv
      (fn [acc k v]
        (let [[kind wire] (schema-key-kind k)
              out-key     (if (schema-passthrough-key? wire) wire (encode-key k))]
          (assoc! acc out-key
                  (case kind
                    :name-map           (name-map-out encode-schema v)
                    :dependent-required (name-map-out
                                         (fn [names]
                                           (if (sequential? names)
                                             (mapv #(if (or (keyword? %) (string? %)) (key->string %) %) names)
                                             names))
                                         v)
                    :required           (if (sequential? v)
                                          (mapv #(if (keyword? %) (key->string %) %) v)
                                          v)
                    :subschema          (encode-schema v)
                    (:data :other)      (verbatim->wire v)))))
      (transient {})
      schema))

    (sequential? schema) (mapv encode-schema schema)
    :else                schema))

(defn ^:no-doc decode-schema
  "Converts a JSON Schema from its wire form to its library form.

   The mirror of `encode-schema`. Schema keywords convert with `decode-key`,
   except `$`-prefixed and `x-`-prefixed ones, which become keywords with the
   same spelling. Author names (keys of `properties` and the like) become
   keywords with the same spelling, unconverted, and the entries of
   `required` stay strings. The values of `enum`, `const`, `default` and
   `examples` are user data and have their keys turned into keywords.

   Args:
     schema - A schema as parsed from JSON with string keys, or any JSON value

   Returns:
     The schema with keyword keys."
  [schema]
  (cond
    (map? schema)
    (persistent!
     (reduce-kv
      (fn [acc k v]
        (let [[kind wire] (schema-key-kind k)
              out-key     (if (schema-passthrough-key? wire)
                            (keyword wire)
                            (decode-key wire))]
          (assoc! acc out-key
                  (case kind
                    :name-map           (name-map-in decode-schema v)
                    :dependent-required (name-map-in identity v)
                    :required           v
                    :subschema          (decode-schema v)
                    (:data :other)      (wire->verbatim v)))))
      (transient {})
      schema))

    (sequential? schema) (mapv decode-schema schema)
    :else                schema))
