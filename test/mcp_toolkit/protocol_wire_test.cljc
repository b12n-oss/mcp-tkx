(ns mcp-toolkit.protocol-wire-test
  (:require
   [camel-snake-kebab.extras :as cske]
   [clojure.test :refer [deftest is]]
   [mcp-toolkit.protocol :as protocol]))

(deftest encode-schema-keeps-names-and-converts-keywords
  (is (= {"type" "object"
          "properties" {"file-path" {"type" "string" "maxLength" 10}
                        "user_id"   {"type" "string" "x-mcp-header" "User"}}
          "required" ["file-path" "user_id"]
          "additionalProperties" false}
         (protocol/encode-schema
          {:type "object"
           :properties {:file-path {:type "string" :max-length 10}
                        :user_id   {:type "string" :x-mcp-header "User"}}
           :required [:file-path "user_id"]
           :additional-properties false}))))

(deftest encode-schema-walks-nested-and-array-forms
  ;; Review Focus 4
  (is (= {"type" "array"
          "items" [{"type" "object"
                    "properties" {"a_b" {"type" "object"
                                         "properties" {"c-d" {"minItems" 1}}}}}]
          "anyOf" [{"$ref" "#/$defs/x_y"}]
          "$defs" {"x_y" {"type" "string"}}
          "enum" [{"k_1" 1}]
          "default" {"PATH_VAR" "x"}}
         (protocol/encode-schema
          {:type "array"
           :items [{:type "object"
                    :properties {:a_b {:type "object"
                                       :properties {:c-d {:min-items 1}}}}}]
           :any-of [{:$ref "#/$defs/x_y"}]
           :$defs {:x_y {:type "string"}}
           :enum [{:k_1 1}]
           :default {"PATH_VAR" "x"}}))))

(deftest decode-schema-mirrors-encode
  (is (= {:type "object"
          :properties {:file-path {:type "string" :max-length 10}
                       :user_id   {:type "string" :x-mcp-header "User"}}
          :required ["file-path" "user_id"]
          :additional-properties false
          :default {:PATH_VAR "x"}}
         (protocol/decode-schema
          {"type" "object"
           "properties" {"file-path" {"type" "string" "maxLength" 10}
                         "user_id"   {"type" "string" "x-mcp-header" "User"}}
           "required" ["file-path" "user_id"]
           "additionalProperties" false
           "default" {"PATH_VAR" "x"}}))))

(deftest encode-schema-leaves-unknown-keyword-values-alone
  (is (= {"description" "d" "someVendorThing" {"keep_me" 1}}
         (protocol/encode-schema {:description "d"
                                  :some-vendor-thing {"keep_me" 1}}))))

(def ^:private no-user-data-fixtures
  ;; Wire messages the library already handles, none carrying user data.
  [{"jsonrpc" "2.0" "id" 1 "method" "initialize"
    "params" {"protocolVersion" "2025-11-25"
              "capabilities" {"roots" {"listChanged" true}}
              "clientInfo" {"name" "c" "version" "1"}}}
   {"jsonrpc" "2.0" "method" "notifications/progress"
    "params" {"progressToken" "t" "progress" 1 "total" 3}}
   {"jsonrpc" "2.0" "id" 2 "method" "tools/list"
    "params" {"_meta" {"io.modelcontextprotocol/protocolVersion" "2026-07-28"
                       "io.modelcontextprotocol/clientInfo" {"name" "c" "version" "1"}}}}
   {"jsonrpc" "2.0" "id" 3
    "error" {"code" -32022 "message" "Unsupported protocol version"
             "data" {"supported" ["2026-07-28"] "requested" "1999-01-01"}}}
   {"jsonrpc" "2.0" "id" 4
    "result" {"resultType" "complete" "ttlMs" 60000 "cacheScope" "public"
              "prompts" [{"name" "p" "arguments" [{"name" "a_b" "required" true}]}]}}])

(deftest decode-message-matches-transform-keys-without-user-data
  ;; Review Focus 2: prompts/list `arguments` is an array, so it converts.
  (doseq [m no-user-data-fixtures]
    (is (= (cske/transform-keys protocol/decode-key m)
           (protocol/decode-message m)))))

(deftest encode-message-matches-transform-keys-without-user-data
  (doseq [m no-user-data-fixtures
          :let [lib (cske/transform-keys protocol/decode-key m)]]
    (is (= (cske/transform-keys protocol/encode-key lib)
           (protocol/encode-message lib)))))

(deftest tools-call-arguments-cross-verbatim
  ;; Review Focus 1 and 5
  (let [wire {"jsonrpc" "2.0" "id" 5 "method" "tools/call"
              "params" {"name" "t"
                        "arguments" {"file-path" "a" "user_id" 1 "maxResults" 2
                                     "env" {"PATH_VAR" "x"}
                                     "src/a.clj" 1 "a/b/c" 2 "" 3 "1" 4}}}
        lib (protocol/decode-message wire)]
    (is (= {:file-path "a" :user_id 1 :maxResults 2 :env {:PATH_VAR "x"}}
           (select-keys (-> lib :params :arguments)
                        [:file-path :user_id :maxResults :env])))
    (is (= wire (protocol/encode-message lib)))))

(deftest tool-list-result-schema-and-structured-content
  (let [lib {:jsonrpc "2.0" :id 6
             :result {:tools [{:name "t"
                               :input-schema {:type "object"
                                              :properties {:file-path {:type "string"}}
                                              :required [:file-path]}}]
                      :structured-content {"README.md" 1 :user_id 2}}}
        wire (protocol/encode-message lib)]
    (is (= {"type" "object" "properties" {"file-path" {"type" "string"}}
            "required" ["file-path"]}
           (-> wire (get "result") (get "tools") first (get "inputSchema"))))
    (is (= {"README.md" 1 "user_id" 2}
           (-> wire (get "result") (get "structuredContent"))))))

(deftest elicit-content-only-with-action
  ;; Review Focus 3: a sampling result's content has no action sibling.
  (is (= {:action "accept" :content {:user_name "Al"}}
         (-> (protocol/decode-message
              {"jsonrpc" "2.0" "id" 7
               "result" {"action" "accept" "content" {"user_name" "Al"}}})
             :result)))
  (is (= {:type "image" :mime-type "image/png" :data "x"}
         (-> (protocol/decode-message
              {"jsonrpc" "2.0" "id" 8
               "result" {"role" "assistant" "model" "m"
                         "content" {"type" "image" "mimeType" "image/png" "data" "x"}}})
             :result :content))))

(deftest tool-use-input-experimental-metadata-verbatim
  (let [wire {"jsonrpc" "2.0" "id" 9 "method" "sampling/createMessage"
              "params" {"maxTokens" 5
                        "metadata" {"trace_id" "x"}
                        "messages" [{"role" "assistant"
                                     "content" {"type" "tool_use" "id" "u" "name" "t"
                                                "input" {"file_path" "a"}}}]
                        "tools" [{"name" "t"
                                  "inputSchema" {"type" "object"
                                                 "properties" {"file_path" {"maxLength" 3}}}}]}}
        lib (protocol/decode-message wire)]
    (is (= {:trace_id "x"} (-> lib :params :metadata)))
    (is (= {:file_path "a"} (-> lib :params :messages first :content :input)))
    (is (= {:file_path {:max-length 3}}
           (-> lib :params :tools first :input-schema :properties)))
    (is (= wire (protocol/encode-message lib))))
  (is (= {"experimental" {"my_feature" {"on" true}}}
         (-> (protocol/encode-message
              {:jsonrpc "2.0" :id 10
               :result {:capabilities {:experimental {:my_feature {:on true}}}}})
             (get "result") (get "capabilities")))))

(deftest input-responses-keys-stay-strings
  (let [wire {"jsonrpc" "2.0" "id" 11 "method" "tools/call"
              "params" {"name" "t" "arguments" {}
                        "inputResponses" {"mcp-toolkit/step/one"
                                          {"action" "accept" "content" {"a_b" 1}}}}}
        lib (protocol/decode-message wire)]
    (is (= {"mcp-toolkit/step/one" {:action "accept" :content {:a_b 1}}}
           (-> lib :params :input-responses)))
    (is (= wire (protocol/encode-message lib)))))

(deftest schema-walks-additional-items-content-schema-dependencies
  (let [lib  {:additional-items {:max-length 3}
              :content-schema {:min-length 1}
              :dependencies {:a {:max-length 2} :b [:c]}}
        wire {"additionalItems" {"maxLength" 3}
              "contentSchema" {"minLength" 1}
              "dependencies" {"a" {"maxLength" 2} "b" ["c"]}}]
    (is (= wire (protocol/encode-schema lib)))
    (is (= {:additional-items {:max-length 3}
            :content-schema {:min-length 1}
            :dependencies {:a {:max-length 2} :b ["c"]}}
           (protocol/decode-schema wire)))))

(deftest schema-string-keywords-classify-by-wire-spelling
  (is (= {"anyOf" [{"maxLength" 3}]}
         (protocol/encode-schema {"any-of" [{:max-length 3}]}))))

(deftest sets-are-walked-as-collections
  (is (= {"jsonrpc" "2.0" "id" 1 "result" {"tags" [{"mimeType" "x"}]}}
         (protocol/encode-message
          {:jsonrpc "2.0" :id 1 :result {:tags #{{:mime-type "x"}}}})))
  (is (= {"arguments" {"xs" [{"a_b" 1}]}}
         (protocol/encode-message {:arguments {:xs #{{:a_b 1}}}})))
  (is (= {:arguments {:xs [{:a_b 1}]}}
         (protocol/decode-message {"arguments" {"xs" #{{"a_b" 1}}}}))))

(deftest tool-use-input-with-keyword-type-is-verbatim
  (is (= {"file_path" "a"}
         (get (protocol/encode-message {:type :tool_use :input {:file_path "a"}})
              "input"))))
