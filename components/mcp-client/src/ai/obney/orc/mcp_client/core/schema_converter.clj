(ns ai.obney.orc.mcp-client.core.schema-converter
  "Convert JSON Schema to Malli schema, preserving descriptions.

   Key features:
   - Preserves :description metadata for LLM prompt generation
   - Handles nested objects, arrays, and primitives
   - Marks optional fields appropriately
   - Generates ORC blackboard-compatible schemas"
  (:require [clojure.walk :as walk]))

(defn- stringify-keys
  "JSON Schema as MCP discovery returns it has keyword keys; the converter reads
   string keys. Every map key becomes its string name."
  [json-schema]
  (walk/postwalk
   (fn [value]
     (if (map? value)
       (into {} (map (fn [[k v]] [(if (keyword? k) (name k) k) v])) value)
       value))
   json-schema))

(def json-type->malli
  "Map JSON Schema types to Malli types."
  {"string" :string
   "number" :double
   "integer" :int
   "boolean" :boolean
   "null" :nil})

(defn- specificity-error
  [message schema]
  (throw (ex-info (str message "; provide the most specific schema possible for the value's intent")
                  {:json-schema schema})))

(defn- add-property
  "Add a property to a Malli schema's properties map."
  [malli-schema k v]
  (if (vector? malli-schema)
    (let [[type & rest] malli-schema]
      (if (and (seq rest) (map? (first rest)))
        (into [type (assoc (first rest) k v)] (clojure.core/rest rest))
        (into [type {k v}] rest)))
    [malli-schema {k v}]))

(defn- add-description
  "Add description metadata to a Malli schema if present."
  [malli-schema description]
  (if (and description (string? description) (seq description))
    (add-property malli-schema :description description)
    malli-schema))

(defn- add-default
  "Add the JSON Schema default to a Malli schema when the schema declares one."
  [malli-schema json-schema]
  (if (contains? json-schema "default")
    (add-property malli-schema :default (get json-schema "default"))
    malli-schema))

(defn- convert-primitive
  "Convert a JSON Schema primitive type to Malli."
  [{:strs [type description enum]}]
  (let [base-schema (cond
                      enum [:enum (vec enum)]
                      :else (or (get json-type->malli type)
                                (specificity-error "JSON Schema has no supported concrete type" {:type type})))]
    (add-description base-schema description)))

(defn- convert-array
  "Convert a JSON Schema array to Malli."
  [convert-child {:strs [items description] :as schema}]
  (let [item-schema (if items
                      (convert-child items)
                      (specificity-error "JSON array schema does not specify its items" schema))]
    (add-description [:vector item-schema] description)))

(defn- convert-object
  "Convert a JSON Schema object to Malli."
  [convert-child {:strs [properties required description additionalProperties] :as schema}]
  (if (and (not properties) additionalProperties)
    (let [value-schema (if (map? additionalProperties)
                         (convert-child additionalProperties)
                         (specificity-error "JSON object additionalProperties has no value schema" schema))]
      (add-description [:map-of :string value-schema] description))
    (let [_ (when (empty? properties)
              (specificity-error "JSON object schema does not specify properties" schema))
          required-set (set (or required []))
          prop-schemas (for [[prop-name prop-schema] properties
                             :let [converted (convert-child prop-schema)
                                   is-required (contains? required-set prop-name)]]
                         (if is-required
                           [(keyword prop-name) converted]
                           [(keyword prop-name) {:optional true} converted]))]
      (add-description (into [:map] prop-schemas) description))))

(defn convert-schema
  "Convert a JSON Schema to Malli.

   Handles:
   - Primitive types (string, number, integer, boolean)
   - Objects with properties
   - Arrays with items
   - Enums
   - Descriptions (preserved as metadata)
   - Required/optional fields"
  [{:strs [type] :as json-schema}]
  (when json-schema
    (add-default
     (case type
        "object" (convert-object convert-schema json-schema)
        "array" (convert-array convert-schema json-schema)
        ("string" "number" "integer" "boolean" "null") (convert-primitive json-schema)
        (cond
          (contains? json-schema "properties") (convert-object convert-schema json-schema)
          (contains? json-schema "items") (convert-array convert-schema json-schema)
          (contains? json-schema "enum") (convert-primitive json-schema)
          :else (specificity-error "JSON Schema is structurally unconstrained" json-schema)))
     json-schema)))

(defn json-schema->malli
  "Convert JSON Schema to Malli schema, preserving descriptions.

   Example input:
   {\"type\": \"object\",
    \"properties\": {
      \"query\": {\"type\": \"string\", \"description\": \"Search query\"},
      \"limit\": {\"type\": \"integer\", \"default\": 10}
    },
    \"required\": [\"query\"]}

   Example output:
   [:map
    [:query [:string {:description \"Search query\"}]]
    [:limit {:optional true} :int]]"
  [json-schema]
  (convert-schema (stringify-keys json-schema)))
