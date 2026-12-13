(ns mcp-toolkit.protocol-wire-test
  (:require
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
