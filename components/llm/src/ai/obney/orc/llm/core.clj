(ns ai.obney.orc.llm.core
  "Structured LLM prediction over SIO and litellm.router.

  SIO owns prompt rendering, response parsing, validation, multimodal message
  construction, and tool schemas. This namespace owns provider calls and ORC's
  typed streaming channel contract."
  (:require [clojure.core.async :as async :refer [<! >! chan close! go-loop]]
            [clojure.data.json :as json]
            [clojure.string :as str]
            [hato.client :as http]
            [litellm.errors :as litellm-errors]
            [litellm.router :as router]
            [litellm.streaming :as streaming]
            [ai.obney.orc.llm.core.partial-json :as partial-json]
            [ai.obney.orc.llm.core.scripted :as scripted]
            [malli.core :as m]
            [malli.transform :as mt]
            [sio.core :as sio]
            [sio.input-identity :as input-identity]
            [sio.structured-output :as structured-output]))

(defn register-provider!
  "Register a provider under a keyword name. A spec of
   {:provider :scripted :replies [{field value} ...]} registers a provider that
   answers each request with its next reply and keeps the requests it receives.
   {:provider :scripted :reply-fn (fn [request] {field value})} answers each
   request with the reply the function returns for it."
  [config-name provider-spec]
  (router/register! config-name (scripted/resolve-spec provider-spec)))

(defn scripted-provider-requests
  "The requests the scripted provider registered under `config-name` has received."
  [config-name]
  (scripted/requests (router/get-config config-name)))

(defn- openrouter-kind? [provider]
  (= :openrouter (scripted/provider-kind (router/get-config provider))))

(defn quick-setup! []
  (router/quick-setup!))

(defn list-providers []
  (router/list-providers))

(defn- request-options [options]
  (cond-> (dissoc options
                  :validate?
                  :with-metadata?
                  :with-provider-evidence?
                  :use-function-calling?
                  :force-tool-choice?
                  :prompt-cache?
                  :generic-tool-description?
                  :output-mode
                  :streaming?
                  :orc/default-request-mode
                  :orc/preferred-request-mode
                  :on-chunk
                  :debounce-ms
                  :timeout-ms)
    (:timeout-ms options) (assoc :timeout (:timeout-ms options))))


(defn- accepts-nil?
  "True when a Malli schema form validates `nil` — either because it already
   declares nullability (`[:maybe ...]`, `:any`, ...), or because dropping a
   null value at that position would be a no-op anyway."
  [form]
  (try (m/validate form nil) (catch Exception _ false)))

(defn- split-schema-props
  "Split a composite form's tail into its optional Malli properties map (or
   nil) and its remaining entries/branches/children."
  [more]
  (if (map? (first more)) [(first more) (rest more)] [nil more]))

(defn- descend
  "The single definition of which Malli schema shapes `nullable-optionals`
   and `drop-null-optionals` walk INTO, and how. Returns a descriptor map, or
   nil for a leaf shape neither side descends into (see the note above).

   :map     — entries carry per-entry :optional, the only shape with entry-
              level optionality.
   :multi   — a dispatch key selects one branch's schema.
   :maybe   — unwrap to the single child.
   :vector/:sequential/:set — one child schema governs every element.
   :tuple   — one child schema per position.
   :map-of  — only the VALUE child is descended; keys are untouched."
  [form]
  (when (vector? form)
    (let [[schema-type & more] form
          [props children] (split-schema-props more)]
      (case schema-type
        :map
        {:kind :map
         :props props
         :entries (for [[entry-key & r] children]
                    (let [[entry-props s] (if (map? (first r))
                                            [(first r) (second r)]
                                            [nil (first r)])]
                      {:key entry-key :props entry-props :schema s}))}

        :multi
        {:kind :multi
         :props props
         :dispatch (:dispatch props)
         :branches (for [[branch-tag s] children]
                     {:tag branch-tag :schema s})}

        :maybe
        {:kind :single :props props :schema (first children)}

        (:vector :sequential :set)
        {:kind :homogeneous :type schema-type :props props :schema (first children)}

        :tuple
        {:kind :tuple :props props :schemas (vec children)}

        :map-of
        {:kind :map-of :props props :key-schema (first children) :value-schema (second children)}

        nil))))

(defn- nullable-optionals
  "Rewrite a Malli schema FORM so every OPTIONAL `:map` entry, at any depth
   `descend` walks into, admits `null`. Required entries are left exactly as
   declared. Operates on the schema form (a vector), before `sio` renders it
   as JSON Schema or prompt text."
  [form]
  (if-let [d (descend form)]
    (case (:kind d)
      :map
      (into (if (:props d) [:map (:props d)] [:map])
            (for [{:keys [key props schema]} (:entries d)]
              (let [s' (nullable-optionals schema)
                    s'' (if (and (:optional props) (not (accepts-nil? s'))) [:maybe s'] s')]
                (if props [key props s''] [key s'']))))

      :multi
      (into (if (:props d) [:multi (:props d)] [:multi])
            (for [{:keys [tag schema]} (:branches d)]
              [tag (nullable-optionals schema)]))

      :single
      (into (if (:props d) [:maybe (:props d)] [:maybe]) [(nullable-optionals (:schema d))])

      :homogeneous
      (into (if (:props d) [(:type d) (:props d)] [(:type d)]) [(nullable-optionals (:schema d))])

      :tuple
      (into (if (:props d) [:tuple (:props d)] [:tuple]) (map nullable-optionals (:schemas d)))

      :map-of
      (into (if (:props d) [:map-of (:props d)] [:map-of])
            [(:key-schema d) (nullable-optionals (:value-schema d))]))
    form))

(defn close-reply-maps
  "A reply-contract schema with every `:map` closed, at any depth: a reply
   map means exactly its declared keys whether or not the author wrote
   `{:closed true}`. Every other schema property is preserved. Accepts a
   schema form or a Malli schema object and returns a schema form."
  [schema]
  (m/form
   (m/walk (m/schema schema)
           (m/schema-walker
            (fn [s] (if (= :map (m/type s)) (m/-update-properties s assoc :closed true) s))))))

(defn close-unmarked-reply-maps
  "The reply-contract schema as it is checked on arrival: every `:map` that
   carries no `:closed` property is closed, at any depth. A map the author
   explicitly marked `{:closed false}` stays open so its consumer can judge
   each item. Every other schema property is preserved. Accepts a schema form
   or a Malli schema object and returns a schema form."
  [schema]
  (m/form
   (m/walk (m/schema schema)
           (m/schema-walker
            (fn [s] (if (and (= :map (m/type s)) (not (contains? (m/properties s) :closed)))
                      (m/-update-properties s assoc :closed true)
                      s))))))

(def ^:private plain-base-types
  {'int? :int 'pos-int? :int 'nat-int? :int 'neg-int? :int 'integer? :int
   'string? :string 'boolean? :boolean 'double? :double 'float? :double 'number? :double
   'keyword? :string 'uuid? :string
   :keyword :string :qualified-keyword :string :simple-keyword :string :uuid :string
   :re :string})

(def ^:private wire-property-keys
  {:string #{:description :min :max} :int #{:description :min :max}
   :double #{:description :min :max} :vector #{:description :min :max}
   :map-of #{:description :min :max} :map #{:description :closed}
   :multi #{:description :dispatch}
   :enum #{:description :descriptions :ordered-bands}})

(defn- wire-properties [schema-type props]
  (select-keys props (get wire-property-keys schema-type #{:description})))

(defn- plain-node
  "One schema node, children already converted, rewritten to its plain JSON
   form. A shape with no exact plain form (`:fn`, `:tuple`, anything unknown)
   is returned as declared so the strict compiler still refuses it."
  [schema]
  (let [schema-type (m/type schema)
        props (m/properties schema)
        children (m/children schema)
        retype (fn [form-type]
                 (let [kept (wire-properties form-type props)]
                   (m/schema (if (seq kept) [form-type kept] form-type))))]
    (cond
      (contains? plain-base-types schema-type) (retype (get plain-base-types schema-type))
      (contains? #{:set :sequential} schema-type)
      (let [kept (wire-properties :vector props)]
        (m/schema (if (seq kept)
                    [:vector kept (m/form (first children))]
                    [:vector (m/form (first children))])))
      (= :and schema-type)
      (let [base (first children)
            described (select-keys props [:description])]
        (if (and (seq described) (not (:description (m/properties base))))
          (m/-update-properties base merge described)
          base))
      (= :map schema-type)
      (m/schema (into (if (seq (wire-properties :map props)) [:map (wire-properties :map props)] [:map])
                      (for [[k entry child] children]
                        (let [kept (select-keys entry [:optional :description])]
                          (if (seq kept) [k kept (m/form child)] [k (m/form child)])))))
      (contains? wire-property-keys schema-type)
      (let [kept (wire-properties schema-type props)]
        (if (= kept props)
          schema
          (m/-update-properties schema (constantly (not-empty kept)))))
      :else schema)))

(defn plain-json-reply-form
  "A reply-contract schema with every type that has a plain JSON form replaced
   by it: keywords and UUIDs as text, sets and sequences as lists, and a
   constrained value as its base type, dropping only the schema properties the
   strict compiler cannot take. Declared checks are not lost: the reply is
   still decoded and validated against the declared schema on arrival. Accepts
   a schema form or object and returns a form."
  [schema]
  (m/form (m/walk (m/schema schema)
                  (m/schema-walker plain-node))))

(defn- close-field-spec [field]
  (cond-> field (some? (:spec field)) (update :spec close-unmarked-reply-maps)))

(defn- wire-contract-field [field]
  (cond-> (cond-> field (some? (:spec field)) (update :spec close-reply-maps))
    (some? (:spec field)) (update :spec plain-json-reply-form)))

(defn- wire-output
  "A flattened top-level output field, as it will be offered to the
   provider: an :optional field's own spec admits `null` too (unless it
   already does), and its nested optional entries follow
   `nullable-optionals`."
  [{:keys [spec optional] :as field}]
  (let [s (nullable-optionals spec)]
    (assoc field :spec (if (and optional (not (accepts-nil? s))) [:maybe s] s))))

(defn- wire-spec-outputs
  "The spec offered to the provider: every declared output run through
   `wire-output`. Inputs are untouched — only outputs carry the presence
   contract a provider needs to be told about."
  [spec]
  (update spec :outputs #(mapv wire-output %)))

(defn- request-input-contract
  "Keep the declared shape of unobserved children. Where values were supplied,
   describe the union alternatives those values can actually represent."
  [schema observed]
  (if (or (empty? observed) (not (vector? schema)))
    schema
    (let [[kind & tail] schema
          [props children] (split-schema-props tail)
          entries (fn [values-for]
                    (mapv (fn [entry]
                            (update entry (dec (count entry)) request-input-contract
                                    (values-for (first entry))))
                          children))
          narrowed
          (case kind
            :map (entries (fn [k] (map val (keep #(find % k) (filter map? observed)))))
            (:vector :sequential :list :set)
            [(request-input-contract (first children) (mapcat seq (filter coll? observed)))]
            :map-of [(first children)
                     (request-input-contract (second children) (mapcat vals (filter map? observed)))]
            :maybe [(request-input-contract (first children) (remove nil? observed))]
            :tuple (map-indexed (fn [i child]
                                  (request-input-contract child
                                    (map #(nth % i) (filter #(< i (count %)) (filter sequential? observed)))))
                                children)
            :and (map #(request-input-contract % observed) children)
            :or (let [applicable (keep (fn [child]
                                         (let [matches (filter (m/validator child) observed)]
                                           (when (seq matches)
                                             (request-input-contract child matches))))
                                       children)]
                  (or (seq applicable) children))
            :multi (let [by-tag (group-by (:dispatch props) observed)
                         tags (set (map first children))
                         fallback (mapcat val (remove #(contains? tags (key %)) by-tag))
                         applicable (keep (fn [entry]
                                            (let [tag (first entry)
                                                  values (if (= tag :malli.core/default) fallback (get by-tag tag))]
                                              (when (seq values)
                                                (update entry (dec (count entry)) request-input-contract values))))
                                          children)]
                     (or (seq applicable) children))
            children)]
      (into (cond-> [kind] props (conj props)) narrowed))))

(defn- json-text-scalar
  "The text a durable scalar that JSON cannot write renders as, or nil when the
   scalar needs no text. These are the classes ORC's durable-value check admits
   that `clojure.data.json` refuses: java.time.OffsetDateTime (ISO-8601 text),
   java.net.URI, Character, a flagless regex Pattern (its source) and a
   non-finite Float or Double (NaN, Infinity, -Infinity). `str` gives each its
   canonical text, so the rendering is deterministic."
  [value]
  (when (or (instance? java.time.OffsetDateTime value)
            (instance? java.net.URI value)
            (instance? Character value)
            (instance? java.util.regex.Pattern value)
            (and (instance? Float value) (not (Float/isFinite value)))
            (and (instance? Double value) (not (Double/isFinite value))))
    (str value)))

(defn- json-writable-input
  "One input value with every scalar inside a collection that JSON cannot write
   replaced by its text. Keys and collection shapes are kept (a list stays a
   list), so the lossless
   input identity sees the same structure; a top-level scalar is left alone
   because the request renders it with `str`. SIO's input identity serializes
   collections with `clojure.data.json`, so this runs before it."
  [value]
  (letfn [(walk [v]
            (cond
              (map? v) (reduce-kv (fn [m k child] (assoc m k (walk child))) (empty v) v)
              (set? v) (into (empty v) (map walk) v)
              (list? v) (apply list (map walk v))
              (or (sequential? v) (seq? v)) (mapv walk v)
              (coll? v) v
              :else (or (json-text-scalar v) v)))]
    (if (coll? value) (walk value) value)))

(defn- prepare-request-inputs [fields inputs]
  (let [inputs (some-> inputs (update-vals json-writable-input))
        {:keys [native-values] :as view} (input-identity/prepare-inputs fields inputs)]
    (update view :inputs
            (fn [prepared]
              (mapv (fn [{:keys [name type] :as field}]
                      (if (and (not= type :image) (contains? native-values name))
                        (update field :spec request-input-contract [(get native-values name)])
                        field))
                    prepared)))))

(defn unrepresentable-input
  "Why the model call cannot carry `value` as one input of declared `schema`, or
   nil when it can. The rule is the model call's own: `prepare-request-inputs`,
   the lossless input identity every call applies to its inputs, so a map keyed
   by a uuid, a number or a vector, or two spellings of one key, are refused
   here exactly as the call would refuse them. Returns {:reason :path} for such
   a value; any other failure propagates."
  [schema value]
  (try
    (prepare-request-inputs [{:name :input :spec schema}] {:input value})
    nil
    (catch clojure.lang.ExceptionInfo e
      (let [data (ex-data e)]
        (if (= :unsupported-input-identity (:failure-kind data))
          (select-keys data [:reason :path])
          (throw e))))))

(defn- input-value-text
  "Render native text inputs once, after the guide has inspected their values.
   Explicit null stays distinct from an empty string; images bypass this path."
  [value]
  (cond
    (nil? value) "null"
    (coll? value) (json/write-str value)
    :else value))

(defn- input-section [spec inputs marker?]
  (let [image-names (set (map :name (filter #(= :image (:type %)) (:inputs spec))))]
    (str/join
     "\n\n"
     (for [{:keys [name]} (:inputs spec)
           :when (not (image-names name))]
       (str (when marker? (str "[[ ## " (clojure.core/name name) " ## ]]\n"))
            (when-not marker? (str (clojure.core/name name) ": "))
            (input-value-text (get inputs name)))))))

(defn- shown-inputs
  "The spec restricted to the input fields this request carries -- present in
   `inputs`, with a value or without. These are the top-level inputs SIO's
   marker prompt names, so the values section names the same ones."
  [spec inputs]
  (update spec :inputs (fn [fields] (filterv #(contains? inputs (:name %)) fields))))


(def ^:private cache-marker {:type "ephemeral"})

(defn- message-content
  "The user message content. With `:prompt-cache?` and an instruction, a vector
   of parts: the instruction (marked for caching), then the rest of the prompt
   and any images. Otherwise exactly what SIO builds for the whole prompt."
  [spec inputs instructions after prompt options]
  (if (and (:prompt-cache? options) (not (str/blank? instructions)))
    (let [built (sio/build-message-content spec after inputs)]
      (into [{:type "text" :text instructions :cache_control cache-marker}]
            (if (string? built) [{:type "text" :text built}] built)))
    (sio/build-message-content spec prompt inputs)))

(defn- function-tool
  "The submit_response tool, shaped by the opt-in request options."
  [spec options]
  (cond-> (sio/outputs->tool-definition (wire-spec-outputs spec))
    (:generic-tool-description? options)
    (assoc-in [:function :description] "Submit the structured response")
    (:prompt-cache? options)
    (assoc :cache_control cache-marker)))

(defn- marker-request
  "A marker or streaming request: the interaction format, the input values, then
   the output requirements the interaction format's output markers set out."
  [spec inputs options]
  (let [wire-spec (wire-spec-outputs spec)
        prompt (str (sio/spec->prompt wire-spec inputs)
                    "\n\n"
                    (input-section (shown-inputs spec inputs) inputs true)
                    (when-let [requirements (sio/marker-output-requirements wire-spec)]
                      (str "\n\n" requirements)))]
    (merge {:messages [{:role :user
                        :content (sio/build-message-content spec prompt inputs)}]}
           (request-options options))))

(defn- function-request [spec inputs options]
  (let [
        shown-spec (update spec :inputs (fn [declared]
                                          (filterv #(contains? inputs (:name %)) declared)))
        instructions (:instructions spec)
        after (str (when-let [guide (sio/input-request-guide (:inputs spec) inputs)]
                     (str guide "\n\n"))
                   "Given the following inputs:\n"
                   (input-section shown-spec inputs false)
                   "\n\nCall the submit_response function with your answer.")
        prompt (str (when instructions (str instructions "\n\n")) after)]
    (merge (cond-> {:messages [{:role :user
                                :content (message-content spec inputs instructions after prompt options)}]
                    :tools [(function-tool spec options)]}
             (:force-tool-choice? options)
             (assoc :tool-choice {:type "function"
                                  :function {:name "submit_response"}}))
           (request-options options))))

(defn- json-schema-request [spec inputs options compiled]
  (let [instructions (:instructions spec)
        after (str (sio/input-request-guide (:inputs spec) inputs) "\n\n"
                   "Given the following inputs:\n"
                   (input-section (shown-inputs spec inputs) inputs false)
                   "\n\n" (structured-output/output-guide compiled))
        prompt (str instructions "\n\n" after)]
    (-> (request-options options)
        (assoc :messages [{:role :user
                           :content (message-content spec inputs instructions after prompt options)}]
               :response-format {:type "json_schema"
                                 :json_schema {:name "response" :strict true
                                               :schema (:schema compiled)}})
        (update-in [:extra-body :provider] #(assoc (or % {}) :require_parameters true)))))

(defn- paired-function-request [spec inputs options compiled]
  (let [instructions (:instructions spec)
        after (str (sio/input-request-guide (:inputs spec) inputs) "\n\n"
                   "Given the following inputs:\n"
                   (input-section (shown-inputs spec inputs) inputs false)
                   "\n\nResponse function argument contract (JSON Schema):\n"
                   (json/write-str (:schema compiled))
                   "\nCall submit_response with one argument object conforming to this contract. Follow its field descriptions; use null only where the contract permits it.")
        prompt (str instructions "\n\n" after)]
    (-> (assoc (request-options options)
           :messages [{:role :user
                       :content (message-content spec inputs instructions after prompt options)}]
           :tools [(cond-> {:type "function"
                            :function {:name "submit_response"
                                       :description "Submit the structured response"
                                       :strict true
                                       :parameters (:schema compiled)}}
                     (:prompt-cache? options) (assoc :cache_control cache-marker))]
           :tool-choice (if (:force-tool-choice? options)
                          {:type "function" :function {:name "submit_response"}}
                          "auto"))
        (update-in [:extra-body :provider] #(assoc (or % {}) :require_parameters true)))))


(def ^:private declared-string-key-transformer
  (mt/transformer
   {:decoders
    {:map
     {:compile
      (fn [schema _]
        (let [declared-keys (set (map first (m/children schema)))
              string-keys (into #{} (filter string?) declared-keys)]
          (fn [x]
            (if (map? x)
              (reduce-kv (fn [m k v]
                           (assoc m
                                  (cond
                                    (contains? declared-keys k) k
                                    (and (string? k) (not (contains? string-keys k)))
                                    (keyword k)
                                    (and (keyword? k) (nil? (namespace k))
                                         (contains? string-keys (name k)))
                                    (name k)
                                    :else k)
                                  v))
                         {}
                         x)
              x))))}}}))

(defn- preserve-valid-values
  "Wrap Malli's per-schema interceptors; Malli still owns recursive traversal.
   Canonical children of a partly raw parent must not be coerced a second time."
  [transformer]
  (reify m/Transformer
    (-transformer-chain [_] (m/-transformer-chain transformer))
    (-value-transformer [_ schema method options]
      (when-let [interceptor (m/-value-transformer transformer schema method options)]
        (let [valid? (m/validator schema)]
          (reduce-kv (fn [result phase transform]
                       (assoc result phase
                              (fn [value]
                                (if (valid? value) value (transform value)))))
                     {} interceptor))))))

(def ^:private provider-json-transformer
  (preserve-valid-values
    (mt/transformer
     declared-string-key-transformer
     (mt/json-transformer))))

(defn- map-entry-value [value key]
  (when (map? value)
    (cond
      (contains? value key) [key (get value key)]
      (and (keyword? key) (contains? value (name key)))
      [(name key) (get value (name key))])))

(defn- prepare-map-children [prepare-child schema value]
  (if-not (map? value)
    value
    (reduce
     (fn [result [key _ child-schema]]
       (if-let [[actual-key child-value] (map-entry-value result key)]
         (assoc result actual-key
                (prepare-child child-schema child-value))
         result))
     value
     (m/children schema))))

(defn- matching-multi-branch [schema dispatch-value]
  (some (fn [[branch-value _ branch-schema]]
          (when (or (= branch-value dispatch-value)
                    (and (keyword? branch-value)
                         (string? dispatch-value)
                         (= (subs (str branch-value) 1) dispatch-value)))
            [branch-value branch-schema]))
        (m/children schema)))

(defn- prepare-multi [prepare-child schema value]
  (let [dispatch (:dispatch (m/properties schema))]
    (if (and (keyword? dispatch) (map? value))
      (if-let [[actual-key dispatch-value] (map-entry-value value dispatch)]
        (if-let [[branch-value branch-schema]
                 (matching-multi-branch schema dispatch-value)]
          (prepare-child branch-schema
                         (-> value
                             (dissoc actual-key)
                             (assoc dispatch branch-value)))
          value)
        value)
      value)))

(defn- prepare-multi-dispatches
  "Normalize keyword-valued :multi dispatches before Malli chooses a branch.
   Malli's ordinary JSON transformer handles the remaining schema-directed
   decoding, but branch selection necessarily happens before child decoders."
  [schema value]
  (let [schema (m/schema schema)
        children (m/children schema)]
    (case (m/type schema)
      :map (prepare-map-children prepare-multi-dispatches schema value)
      :multi (prepare-multi prepare-multi-dispatches schema value)
      (:vector :sequential :list :set)
      (if (sequential? value)
        (mapv #(prepare-multi-dispatches (first children) %) value)
        value)
      :tuple
      (if (sequential? value)
        (mapv (fn [child-schema child-value]
                (prepare-multi-dispatches child-schema child-value))
              children value)
        value)
      :map-of
      (if (map? value)
        (into (empty value)
              (map (fn [[key child-value]]
                     [key (prepare-multi-dispatches (second children)
                                                    child-value)]))
              value)
        value)
      (:or :and)
      (reduce (fn [result child-schema]
                (prepare-multi-dispatches child-schema result))
              value children)
      :orn
      (reduce (fn [result [_ _ child-schema]]
                (prepare-multi-dispatches child-schema result))
              value children)
      (:maybe :schema)
      (if-let [child-schema (first children)]
        (prepare-multi-dispatches child-schema value)
        value)
      value)))

(defn decode-provider-value
  "Decode one parsed provider JSON value through its declared Malli schema.
   Canonical JSON keyword spellings become keywords; string enums and numeric
   strings retain their declared semantics."
  [schema value]
  (if (m/validate schema value)
    value
    (m/decode schema
              (prepare-multi-dispatches schema value)
              provider-json-transformer)))

(defn- drop-null-optionals
  "The decode mirror of `nullable-optionals`, reading the SAME `descend`
   table: walk `value` against its ORIGINAL declared schema `form` (never
   the wire-transformed one — decoding must check what the field actually
   promises) and remove an OPTIONAL entry whose value came back `null`, at
   any depth `descend` walks into, because that null is the provider's way
   of saying absent. An entry whose own schema already accepts nil keeps its
   null — that is the author's declared meaning, not a filler default.
   Required entries are never touched: a null there is left in place so
   `validate-outputs` still rejects it. A shape `descend` does not recognize
   is a leaf: the value passes through unwalked, exactly as `nullable-
   optionals` left its schema unrewritten."
  [form value]
  (cond
    (nil? value) nil
    :else
    (if-let [d (descend form)]
      (case (:kind d)
        :map
        (if-not (map? value)
          value
          (reduce (fn [v {:keys [key props schema]}]
                    (cond
                      (not (contains? v key)) v

                      (and (:optional props) (nil? (get v key)) (not (accepts-nil? schema)))
                      (dissoc v key)

                      :else
                      (update v key #(drop-null-optionals schema %))))
                  value (:entries d)))

        :multi
        (let [dispatch-key (:dispatch d)
              dispatch-value (when (and (keyword? dispatch-key) (map? value))
                                (get value dispatch-key))
              branch (some (fn [{:keys [tag schema]}]
                             (when (or (= tag dispatch-value)
                                       (and (keyword? tag)
                                            (string? dispatch-value)
                                            (= (subs (str tag) 1) dispatch-value)))
                               schema))
                           (:branches d))]
          (if branch (drop-null-optionals branch value) value))

        :single
        (drop-null-optionals (:schema d) value)

        :homogeneous
        (case (:type d)
          :set (if (set? value)
                 (into #{} (map #(drop-null-optionals (:schema d) %)) value)
                 value)
          (if (sequential? value)
            (mapv #(drop-null-optionals (:schema d) %) value)
            value))

        :tuple
        (if (and (sequential? value) (= (count (:schemas d)) (count value)))
          (mapv drop-null-optionals (:schemas d) value)
          value)

        :map-of
        (if (map? value)
          (into (empty value)
                (map (fn [[k v]] [k (drop-null-optionals (:value-schema d) v)]))
                value)
          value))
      value)))

(defn- drop-null-optional-outputs
  "Top-level mirror of `drop-null-optionals`: a flattened OPTIONAL output
   field that came back `null` is absent, unless its own declared spec
   already accepts nil. Runs against the ORIGINAL declared `fields` — never
   the wire-transformed spec — and always before `validate-outputs`, so a
   required field's null is untouched and still fails validation."
  [fields outputs]
  (reduce (fn [acc {:keys [name spec optional]}]
            (cond
              (not (contains? acc name)) acc

              (and optional (nil? (get acc name)) (not (accepts-nil? spec)))
              (dissoc acc name)

              :else
              (update acc name #(drop-null-optionals spec %))))
          outputs fields))

(defn- validate-outputs [fields outputs]
  (reduce
   (fn [decoded {:keys [name spec optional] :as field}]
     (let [field (close-field-spec field)
           spec (:spec field)]
       (when (and (not optional) (not (contains? decoded name)))
         (throw (ex-info (str "Missing required output field " name)
                         {:field name :missing? true})))
       (if (and spec (contains? decoded name))
         (let [value (decode-provider-value spec (get decoded name))]
           (sio/validate-field field value)
           (assoc decoded name value))
         decoded)))
   outputs
   fields))

(defn- provider-name [provider]
  (if (keyword? provider) (name provider) (str provider)))

(defn- diagnostic-string [value]
  (cond
    (nil? value) nil
    (keyword? value) (name value)
    :else (str value)))

(defn- response-tool-calls [response]
  (let [message (-> response :choices first :message)]
    (or (:tool-calls message) (:tool_calls message))))

(defn- provider-evidence
  "Return the deliberately small, provider-neutral diagnostic allowlist.
   Tool arguments and arbitrary response/provider metadata never enter it."
  [provider response]
  (let [choice (-> response :choices first)
        tool-calls (response-tool-calls response)
        finish-reason (or (:finish-reason choice) (:finish_reason choice))
        native-finish-reason (diagnostic-string
                              (or (:native-finish-reason choice)
                                  (:native_finish_reason choice)))]
    (cond->
     {:provider (provider-name provider)
     :model (diagnostic-string (:model response))
     :response-id (diagnostic-string (:id response))
     :finish-reason (diagnostic-string finish-reason)
     :tool-call-present? (boolean (seq tool-calls))
     :tool-call-name (diagnostic-string
                      (or (get-in tool-calls [0 :function :name])
                          (get-in tool-calls [0 :name])))
     :usage (:usage response)
     :output-truncated? (contains? #{"length" :length "max_tokens" :max_tokens}
                                   finish-reason)}
      native-finish-reason (assoc :native-finish-reason native-finish-reason))))

(defn- provider-finish-error?
  "True when the provider itself reports the first choice finished with an
   error (finish_reason \"error\"), whatever the request asked for."
  [response]
  (let [choice (-> response :choices first)
        finish-reason (or (:finish-reason choice) (:finish_reason choice))]
    (= "error" (diagnostic-string finish-reason))))

(defn- provider-observations
  "Allowlisted normalized provider observations, separate from authored outputs.
   Copy by presence; never decode opaque details or infer absent evidence."
  [provider response]
  (cond-> (merge {:provider (provider-name provider)}
                (select-keys response [:model :usage]))
    (contains? response :id) (assoc :response-id (:id response))
    (contains? response :choices)
    (assoc :choices
           (mapv (fn [choice]
                   (merge (select-keys choice [:index :finish-reason])
                          (select-keys (:message choice)
                                       [:reasoning-content :reasoning-details :refusal])))
                 (:choices response)))))

(defn- structured-failure [message failure-kind evidence & [cause]]
  (ex-info message
           {:failure-kind failure-kind
            :provider-evidence evidence}
           cause))

(defn- reasoning-token-count [usage]
  (let [details (or (:completion-tokens-details usage) (:completion_tokens_details usage))]
    (or (:reasoning-tokens details) (:reasoning_tokens details))))

(defn- reply-truncated-failure
  "A reply that ended at the provider's length limit before any declared output
   field was produced. The evidence names the limit asked for and any hidden
   reasoning the provider reported, so the caller can raise :max-tokens."
  [options evidence cause]
  (let [limit (:max-tokens options)
        reasoning (reasoning-token-count (:usage evidence))
        completion (get-in evidence [:usage :completion-tokens])]
    (structured-failure
     (str "Reply was cut off at the provider's length limit before any output field was produced"
          (cond limit (str " (:max-tokens " limit ")")
                completion (str " (" completion " completion tokens)"))
          (when reasoning (str "; hidden reasoning used " reasoning " tokens"))
          ". Raise :max-tokens.")
     :reply-truncated
     (cond-> evidence
       limit (assoc :max-tokens limit)
       reasoning (assoc :reasoning-tokens reasoning))
     cause)))

(defn- no-field-produced? [parsed]
  (or (nil? parsed) (not (map? parsed)) (every? nil? (vals parsed))))

(defn- provider-finish-failure
  "The failure of a reply the provider itself reports as finished with an error."
  [evidence]
  (structured-failure
   (str "Provider finished with an error"
        (when-let [detail (:native-finish-reason evidence)]
          (str ": " detail)))
   :provider-finish-error evidence))

(defn- truncated-open-value
  "The value of a marker or function-call reply cut off at the length limit: what
   `parse` yields when it yields a field, else a truncated reply."
  [options evidence parse]
  (let [attempt (try {:value (parse)} (catch Exception e {:error e}))]
    (if (or (:error attempt) (no-field-produced? (:value attempt)))
      (throw (reply-truncated-failure options evidence (:error attempt)))
      (:value attempt))))

(defn- strict-terminal-value
  "The decoded value of a strict or paired reply that has ended, under the
   terminal rules every such reply follows, streamed or not. A reply cut off at
   the length limit never admits its value: with no field produced it is a
   truncated reply, otherwise an incomplete strict response. A refusal or a
   content_filter ending is an incomplete strict response. Any other ending is
   decoded by `parse`, and a failure of `parse` is passed through
   `on-parse-failure` when one is given."
  [response evidence options parse on-parse-failure]
  (cond
    (:output-truncated? evidence)
    (let [attempt (try {:value (parse)} (catch Exception e {:error e}))]
      (if (or (:error attempt) (no-field-produced? (:value attempt)))
        (throw (reply-truncated-failure options evidence (:error attempt)))
        (throw (structured-failure "Provider did not complete the strict response"
                                   :schema-validation-failed evidence))))

    (or (some? (get-in response [:choices 0 :message :refusal]))
        (= "content_filter" (:finish-reason evidence)))
    (throw (structured-failure "Provider did not complete the strict response"
                               :schema-validation-failed evidence))

    on-parse-failure
    (try (parse) (catch Exception error (throw (on-parse-failure error))))

    :else (parse)))

(defn- provider-not-configured?
  "True when the router refused the call because no configuration is registered
   under the provider's name. The router reports it structurally: the thrown
   ex-info carries the missing :config-name beside the :available ones."
  [^Exception e]
  (let [data (ex-data e)]
    (and (contains? data :config-name) (contains? data :available))))

(def ^:private transport-error-types
  #{:litellm/invalid-request :litellm/invalid-config
    :litellm/authentication-error :litellm/authorization-error
    :litellm/provider-not-found :litellm/model-not-found
    :litellm/unsupported-feature :litellm/quota-exceeded
    :litellm/rate-limit :litellm/timeout :litellm/connection-error
    :litellm/server-error :litellm/provider-error
    :litellm/invalid-response :litellm/streaming-error :litellm/content-filter
    :litellm/internal-error :litellm/resource-exhausted})

(defn transport-timeout?
  "Recognize a provider deadline from exception types, normalized transport
   evidence or a durable provider timeout marker, never prose or HTTP status.
   Explicit failure and transport categories take precedence over the marker
   and nested causes. The cause walk is cycle guarded."
  [throwable]
  (loop [e throwable seen #{}]
    (if (or (nil? e) (contains? seen e))
      false
      (let [data (ex-data e)
            normalized-type (get-in data [:provider-evidence :transport :type])]
        (cond
          (and (:failure-kind data) (not= :transport-failure (:failure-kind data))) false
          (some? (:type data)) (= :litellm/timeout (:type data))
          (some? normalized-type) (= :litellm/timeout normalized-type)
          (= :provider (:timeout-kind data)) true
          (or (instance? java.net.http.HttpTimeoutException e)
              (instance? java.net.SocketTimeoutException e)
              (instance? java.util.concurrent.TimeoutException e)) true
          :else (recur (.getCause ^Throwable e) (conj seen e)))))))

(def ^:private provider-error-keys
  [:message :failed-routing-step :provider-name :upstream-message])

(def ^:private provider-error-string-cap 500)

(defn- provider-error-evidence
  "The provider's stated reason for a refusal, from the sanitized
   :provider-error map the provider layer attaches: only its four reason keys,
   strings capped. The raw response body is never read."
  [data]
  (let [reason (:provider-error data)]
    (when (map? reason)
      (not-empty
       (reduce (fn [acc k]
                 (let [v (get reason k)]
                   (if (and (string? v) (not (str/blank? v)))
                     (assoc acc k (subs v 0 (min (count v) provider-error-string-cap)))
                     acc)))
               {}
               provider-error-keys)))))

(defn- transport-evidence [^Exception e]
  (let [data (ex-data e)
        {:keys [type]} data
        http-status (:http-status data)
        provider-error (provider-error-evidence data)]
    (not-empty
     (cond-> {}
       (contains? transport-error-types type) (assoc :type type)
       (and (nil? type) (transport-timeout? e)) (assoc :type :litellm/timeout)
       (and (integer? http-status) (<= 100 http-status 599))
       (assoc :http-status http-status)
       provider-error (assoc :provider-error provider-error)))))

(def ^:private strict-mode-hint-types
  #{:litellm/model-not-found :litellm/invalid-request})

(def ^:private marker-remedy
  "use a model that accepts this reply contract, or set :output-mode :marker for this node or provider.")

(defn- call-failure
  "The failure of one provider invocation. A provider that was never configured
   is its own kind, so a caller can say how to configure one; every other
   failure of the call is a transport failure. When the provider states why it
   refused the request, the message carries that reason (its upstream message,
   else its own), and a strict request adds the remedy: use a model that
   accepts the reply contract, or set :output-mode :marker. A routing filter
   that found no endpoint reads as the model having no endpoint that supports
   the requested parameters. Without a stated reason, a strict request names
   the marker override as one of two possible causes."
  [provider ^Exception e & [request-mode]]
  (let [evidence {:provider (provider-name provider)}]
    (if (provider-not-configured? e)
      (structured-failure "LLM provider is not configured; register it, or declare a model the runtime can reach"
                          :provider-not-configured evidence)
      (let [{:keys [type http-status provider-error] :as transport} (transport-evidence e)
            strict-hint? (and (= :json-schema request-mode)
                              (contains? strict-mode-hint-types type))
            reason (some-> (or (:upstream-message provider-error) (:message provider-error))
                           (str/replace #"[\s.]+$" ""))
            routing-filter? (and reason (= "Filter by Parameters" (:failed-routing-step provider-error)))]
        (structured-failure
         (str "LLM provider call failed"
              (when type (str " [" (name type) "]"))
              (when http-status (str " (HTTP " http-status ")"))
              (cond
                reason
                (str ": "
                     (if routing-filter?
                       (str "this model has no endpoint that supports the requested parameters (" reason ")")
                       reason)
                     (when strict-hint? (str ". To proceed, " marker-remedy)))
                strict-hint?
                (str " in strict mode. If this model has no provider endpoint that supports strict structured"
                     " replies, or the provider rejects this output contract, set :output-mode :marker"
                     " for this node or provider.")))
         :transport-failure
         (cond-> evidence
           transport (assoc :transport transport)
           strict-hint? (assoc :request-mode request-mode)))))))

(defn- selected-output-mode [provider options]
  (let [mode (or (:output-mode options) (:output-mode (router/get-config provider)))]
    (when-not (contains? #{nil :marker :json-schema :function-calling} mode)
      (throw (structured-failure "Unsupported output mode"
                                 :schema-validation-failed {:provider (provider-name provider)})))
    mode))

(defn- add-output-group-meanings
  "Attach authored aggregate meanings to their original typed output groups.
   This changes only description metadata in the paired compiled wire schema."
  [compiled groups]
  (if (seq groups)
    (update-in compiled [:schema :description]
               (fn [existing]
                 (str/join "\n"
                           (remove str/blank?
                                   (cons existing
                                         (map (fn [{:keys [path fields description]}]
                                                (str "Original output group " (pr-str path)
                                                     " (wire fields " (pr-str fields) "):\n"
                                                     description)) groups))))))
    compiled))

(defn- compile-paired-output [provider spec]
    (try (add-output-group-meanings
          (structured-output/compile-contract
           (update spec :outputs
                  (fn [fields]
                    (mapv (fn [field]
                            (if (contains? field :orc/strict-description)
                              (let [description (:orc/strict-description field)]
                                (cond-> (dissoc field :description :orc/strict-description)
                                  (some? description) (assoc :description description)))
                              field)) (mapv wire-contract-field fields)))))
          (:orc/output-groups spec))
         (catch Exception error
           (throw (structured-failure
                    (str "Unsupported strict output contract "
                         (pr-str (select-keys (ex-data error) [:reason :path])))
                    :schema-validation-failed {:provider (provider-name provider)} error)))))

(defn- compile-strict-output [provider spec options]
  (let [raw (:extra-body options)
        protected #{:response_format :response-format :tools :tool_choice :tool-choice :stream
                    "response_format" "response-format" "tools" "tool_choice" "tool-choice"
                    "stream" "provider"}
        provider-options (:provider raw)]
    (when-not (openrouter-kind? provider)
      (throw (structured-failure "Strict JSON output is implemented for the OpenRouter adapter only"
                                 :schema-validation-failed {:provider (provider-name provider)})))
    (when (or (some #(contains? options %) [:tools :tool-choice :response-format])
              (:force-tool-choice? options)
              (:stream options)
              (some #(contains? raw %) protected)
              (false? (:require_parameters provider-options))
              (contains? provider-options "require_parameters"))
      (throw (structured-failure "Conflicting strict output controls"
                                 :schema-validation-failed {:provider (provider-name provider)})))
    (compile-paired-output provider spec)))

(defn- compile-function-output [provider spec options]
  (let [raw (:extra-body options)
        protected #{:response_format :response-format :tools :tool_choice :tool-choice :stream
                    "response_format" "response-format" "tools" "tool_choice" "tool-choice"
                    "stream" "provider"}
        provider-options (:provider raw)]
    (when-not (openrouter-kind? provider)
      (throw (structured-failure "Paired function output is implemented for the OpenRouter adapter only"
                                 :schema-validation-failed {:provider (provider-name provider)})))
    (when (or (some #(contains? options %) [:tools :tool-choice :response-format])
              (:stream options)
              (some #(contains? raw %) protected)
              (false? (:require_parameters provider-options))
              (contains? provider-options "require_parameters"))
      (throw (structured-failure "Conflicting paired function output controls"
                                 :schema-validation-failed {:provider (provider-name provider)})))
    (compile-paired-output provider spec)))

(defn- parse-paired-function [compiled response evidence force-tool-choice?]
  (let [calls (get-in response [:choices 0 :message :tool-calls])
        call (first calls)
        arguments (get-in call [:function :arguments])]
    (when (empty? (:choices response))
      (throw (structured-failure "Provider returned an empty structured response"
                                 :empty-provider-response evidence)))
    (when (and (= 1 (count (:choices response))) (empty? calls))
      (throw (structured-failure (if force-tool-choice?
                                  "Forced tool choice returned no tool call"
                                  "Provider returned no structured response function call")
                                 (if force-tool-choice?
                                   :missing-forced-tool-call
                                   :tool-call-parsing-failed)
                                 evidence)))
    (when-not (and (= 1 (count (:choices response)))
                   (= 1 (count calls))
                   (= "function" (:type call))
                   (= "submit_response" (get-in call [:function :name]))
                   (string? arguments))
      (throw (structured-failure "Expected exactly one submit_response function argument string"
                                 :tool-call-parsing-failed evidence)))
    (try (structured-output/parse-output compiled arguments)
         (catch Exception error
           (let [{:keys [phase reason]} (ex-data error)
                 malformed? (and (= :parse phase)
                                 (contains? #{:invalid-json :trailing-data} reason))]
             (throw (structured-failure
                      (if malformed? "Function arguments are not complete JSON"
                          "Function arguments violate the output contract")
                      (if malformed? :tool-call-parsing-failed :schema-validation-failed)
                      evidence error)))))))


(def ^:private default-decisions-url "https://openrouter.ai/api/alpha/decisions")

(def ^:private decision-tolerance 1e-6)

(def ^:private default-reported-resolution 0.01)

(defn- registered-config [provider]
  (when (keyword? provider)
    (try (router/get-config provider) (catch Exception _ nil))))

(defn- decision-provider? [config]
  (= :decision (:protocol config)))

(defn- decision-route
  "The decision provider a call reaches, or nil for a conversational call.
   A per-call :model that NAMES a registered decision provider selects it (so
   one workflow can mix decision and conversational nodes); otherwise the
   call's own provider decides. A decision model's identity used as :model on
   a conversational provider is not a provider name and stays conversational.
   Returns [provider-name config options] with options adjusted so the
   selected provider's own model is requested."
  [provider options]
  (let [named (when (string? (:model options))
                (let [k (keyword (:model options))
                      c (registered-config k)]
                  (when (decision-provider? c) [k c])))]
    (cond
      named (let [[k c] named] [k c (dissoc options :model)])
      (decision-provider? (registered-config provider))
      [provider (registered-config provider) options]
      :else nil)))

(defn- wire-id
  "String identity of an option / key, verbatim (keywords by name, with their
   namespace, so JSON-keywordized keys round-trip)."
  [x]
  (cond (keyword? x) (subs (str x) 1)
        (string? x) x
        :else (str x)))

(defn- field
  "Read `k` from a decoded JSON map whose keys may be strings or keywords."
  [m k]
  (when (map? m)
    (let [n (name k)]
      (cond (some? (get m n)) (get m n)
            :else (get m (keyword n))))))

(defn- output-kind
  "Return {:kind :boolean} / {:kind :enum :members [..] :descriptions {..}} for
   a finite output spec, or nil when the output cannot be decided. An enum
   whose properties carry `:ordered-bands true` is an ORDERED band question
   (`:kind :band`): its members, in declaration order, are the described levels
   of a rubric and are asked as a score."
  [spec]
  (try
    (let [schema (m/schema spec)]
      (case (m/type schema)
        :boolean {:kind :boolean}
        :enum {:kind (if (true? (:ordered-bands (m/properties schema))) :band :enum)
               :members (vec (m/children schema))
               :descriptions (into {} (map (fn [[k v]] [(wire-id k) v]))
                                   (:descriptions (m/properties schema)))}
        nil))
    (catch Exception _ nil)))

(defn- decision-instructions
  "A question's instruction text: the node instruction and the output's
   description, then the input field guide (`guide`, nil when the request shows
   no text input). The guide follows, so the text without it stays a stable
   prefix."
  [spec output guide]
  (str/join "\n\n"
            (remove str/blank?
                    [(str/join "\n" (remove str/blank? [(:instructions spec) (:description output)]))
                     guide])))

(defn- decision-question [spec {:keys [description] :as output} {:keys [kind members descriptions]} guide]
  (let [instructions (decision-instructions spec output guide)]
    (case kind
      :boolean
      {:type "noul"
       :instructions instructions
       :criteria {"true" (str "The following holds: " (or description (name (:name output))))
                  "false" (str "The following does not hold: " (or description (name (:name output))))}}
      :band
      {:type "score"
       :instructions instructions
       :criteria (mapv (fn [member]
                         (let [id (wire-id member)]
                           (or (get descriptions id) id)))
                       members)}
      {:type "choice"
       :instructions instructions
       :criteria (into {} (map (fn [member]
                                 (let [id (wire-id member)]
                                   [id (or (get descriptions id) id)])))
                       members)})))

(defn- decision-request [model spec inputs kinds]
  (let [guide (sio/input-request-guide (:inputs spec) inputs)]
    {:model model
     :state (select-keys inputs (map :name (:inputs spec)))
     :questions (into {} (map (fn [output]
                                [(name (:name output))
                                 (decision-question spec output (get kinds (:name output)) guide)]))
                      (:outputs spec))}))

(defn- default-decision-transport [config options]
  (fn [request]
    (let [response (http/post (or (:decisions-url config) default-decisions-url)
                              (cond-> {:headers {"Authorization" (str "Bearer " (:api-key config))
                                                 "Content-Type" "application/json"}
                                       :content-type :json
                                       :form-params request
                                       :as :json-string-keys}
                                (:timeout-ms options) (assoc :timeout (:timeout-ms options))))]
      (:body response))))

(defn- finite-prob? [x]
  (and (number? x) (not (Double/isNaN (double x))) (not (Double/isInfinite (double x)))
       (<= 0.0 (double x) 1.0)))

(defn- invalid! [qname problem evidence]
  (throw (structured-failure (str "Decision answer for " qname " is invalid: " problem)
                             :schema-validation-failed evidence)))

(defn- validate-choice
  "Validate a choice answer; return {:value member :evidence {...}}.
   `resolution` is the provider's reported rounding step: sums, maxima and the
   confidence definition are held to within what that rounding can explain."
  [qname answer {:keys [members]} evidence resolution]
  (let [ids (into {} (map (fn [member] [(wire-id member) member])) members)
        choice (field answer :choice)
        probs-raw (field answer :probabilities)
        conf (field answer :confidence)]
    (when-not (and (string? choice) (contains? ids choice))
      (invalid! qname "choice is not an offered option" evidence))
    (let [probs (when (some? probs-raw)
                  (when-not (map? probs-raw)
                    (invalid! qname "probabilities is not a map" evidence))
                  (into {} (map (fn [[k v]] [(wire-id k) v])) probs-raw))]
      (when probs
        (when-not (= (set (keys ids)) (set (keys probs)))
          (invalid! qname "distribution does not cover exactly the offered options" evidence))
        (when-not (every? finite-prob? (vals probs))
          (invalid! qname "distribution holds a non-finite or out-of-range probability" evidence))
        (when (> (Math/abs (- (reduce + 0.0 (map double (vals probs))) 1.0))
                 (+ (* (count probs) (/ resolution 2.0)) decision-tolerance))
          (invalid! qname "distribution does not sum to one" evidence))
        (let [pmax (apply max (map double (vals probs)))]
          (when (< (double (get probs choice)) (- pmax resolution decision-tolerance))
            (invalid! qname "selected option is not the most probable option" evidence))))
      (when (some? conf)
        (when-not (finite-prob? conf)
          (invalid! qname "confidence is non-finite or out of range" evidence))
        (when probs
          (let [n (count probs)
                pmax (apply max (map double (vals probs)))
                expected (if (= 1 n) 1.0 (/ (- pmax (/ 1.0 n)) (- 1.0 (/ 1.0 n))))]
            (when (> (Math/abs (- (double conf) expected))
                     (+ (if (= 1 n) 0.0 (/ (/ resolution 2.0) (- 1.0 (/ 1.0 n))))
                        (/ resolution 2.0)
                        decision-tolerance))
              (invalid! qname "confidence disagrees with the reported distribution" evidence)))))
      {:value (get ids choice)
       :evidence (cond-> {:primitive :choice :answer answer}
                   probs (assoc :probabilities probs)
                   (some? conf) (assoc :confidence conf))})))

(defn- validate-score
  "Validate a score answer over an ordered band set; return
   {:value member :evidence {...}}. Level i of the submitted criteria is the
   i-th member (0-indexed). The selected band is the UNIQUELY most probable
   level; an exact tie for the maximum selects no band and fails with the
   stable kind :undecided, carrying the distribution. The reported expected
   position (`score`) and confidence are kept exactly as reported: nothing is
   renormalised and the position is never rounded into a band."
  [qname answer {:keys [members descriptions]} evidence resolution]
  (let [n (count members)
        index-keys (mapv str (range n))
        score (field answer :score)
        probs-raw (field answer :probabilities)
        legend (field answer :legend)
        conf (field answer :confidence)]
    (when-not (map? probs-raw)
      (invalid! qname "no per-level probabilities were reported" evidence))
    (let [probs (into {} (map (fn [[k v]] [(wire-id k) v])) probs-raw)]
      (when-not (= (set index-keys) (set (keys probs)))
        (invalid! qname "distribution does not cover exactly the offered levels" evidence))
      (when-not (every? finite-prob? (vals probs))
        (invalid! qname "distribution holds a non-finite or out-of-range probability" evidence))
      (when (> (Math/abs (- (reduce + 0.0 (map double (vals probs))) 1.0))
               (+ (* n (/ resolution 2.0)) decision-tolerance))
        (invalid! qname "distribution does not sum to one" evidence))
      (when-not (and (number? score)
                     (not (Double/isNaN (double score)))
                     (not (Double/isInfinite (double score)))
                     (<= (- decision-tolerance) (double score) (+ (dec n) decision-tolerance)))
        (invalid! qname "expected position is non-finite or outside the offered levels" evidence))
      (when (some? conf)
        (when-not (finite-prob? conf)
          (invalid! qname "confidence is non-finite or out of range" evidence)))
      (when (some? legend)
        (let [legend (when (map? legend) (into {} (map (fn [[k v]] [(wire-id k) v])) legend))
              submitted (into {} (map-indexed
                                  (fn [i member]
                                    (let [id (wire-id member)]
                                      [(str i) (or (get descriptions id) id)])))
                              members)]
          (when-not (= submitted legend)
            (invalid! qname "returned legend does not match the submitted level descriptions"
                      evidence))))
      (let [pmax (apply max (map double (vals probs)))
            top (filterv #(== pmax (double (get probs %))) index-keys)
            distribution (cond-> {:probabilities probs :expected-position score}
                           (some? conf) (assoc :confidence conf))]
        (when (> (count top) 1)
          (throw (structured-failure
                  (str "Decision answer for " qname " is undecided: levels "
                       (str/join ", " top) " tie for most probable")
                  :undecided
                  (assoc evidence :band-distribution distribution))))
        {:value (nth members (Long/parseLong (first top)))
         :evidence (cond-> {:primitive :score
                            :probabilities probs
                            :expected-position score
                            :answer answer}
                     (some? conf) (assoc :confidence conf))}))))

(defn- validate-noul [qname answer evidence]
  (let [p (field answer :noul)]
    (when-not (finite-prob? p)
      (invalid! qname "noul probability is non-finite or out of range" evidence))
    (when (== 0.5 (double p))
      (invalid! qname "noul probability 0.5 is undecided" evidence))
    {:value (> (double p) 0.5)
     :evidence {:primitive :noul :answer answer :probability p}}))

(defn- validate-decision-answers [spec kinds answers evidence resolution]
  (reduce
   (fn [acc {oname :name}]
     (let [qname (name oname)
           answer (field answers oname)
           {:keys [kind] :as k} (get kinds oname)
           expected-type (case kind :boolean "noul" :band "score" "choice")]
       (when-not (map? answer)
         (invalid! qname "no answer was returned" evidence))
       (when-not (= expected-type (some-> (field answer :type) wire-id))
         (invalid! qname (str "answered with the wrong primitive; asked as " expected-type) evidence))
       (let [{:keys [value] :as r}
             (case kind
               :boolean (validate-noul qname answer evidence)
               :band (validate-score qname answer k evidence resolution)
               (validate-choice qname answer k evidence resolution))]
         (-> acc
             (assoc-in [:outputs oname] value)
             (assoc-in [:decisions oname] (:evidence r))))))
   {:outputs {} :decisions {}}
   (:outputs spec)))

(defn- decision-usage [usage]
  (let [in (field usage :input_tokens)
        out (field usage :output_tokens)
        cost (field usage :cost)]
    (cond-> {}
      (some? in) (assoc :prompt_tokens in)
      (some? out) (assoc :completion_tokens out)
      (and (some? in) (some? out)) (assoc :total_tokens (+ in out))
      (some? cost) (assoc :cost cost))))

(defn- status-transport-type
  "The failure type litellm gives an HTTP status on a chat call. Only the status
   and the body (for the quota reading of a 429) are passed in; the error's
   message, provider and cause are not read."
  [status body]
  (let [type (:type (ex-data (litellm-errors/http-status->error
                              status "decision-transport" "decision-transport" :body body)))]
    (when (transport-error-types type) type)))

(defn- caused-by-io-exception?
  "True when an IOException appears anywhere in the cause chain. Cycle guarded."
  [^Throwable throwable]
  (loop [e throwable seen #{}]
    (cond
      (or (nil? e) (contains? seen e)) false
      (instance? java.io.IOException e) true
      :else (recur (.getCause e) (conj seen e)))))

(defn- decision-call-failure
  "A decision transport failure with the same typed evidence a chat call's has:
   an explicit litellm type, else a deadline, else the type of the HTTP status,
   else a connection error for an IOException in the cause chain, else untyped.
   No exception text, body or cause is carried."
  [base-evidence ^Throwable e]
  (let [data (ex-data e)
        raw-status (or (:http-status data) (:status data))
        status (when (and (integer? raw-status) (<= 100 raw-status 599)) raw-status)
        type (cond
               (transport-error-types (:type data)) (:type data)
               (and (nil? (:type data)) (transport-timeout? e)) :litellm/timeout
               status (status-transport-type status (:body data))
               (caused-by-io-exception? e) :litellm/connection-error)
        transport (cond-> {}
                    type (assoc :type type)
                    status (assoc :http-status status))]
    (structured-failure
     (str "Decision transport failed" (when status (str " (HTTP " status ")")))
     :transport-failure
     (cond-> base-evidence (seq transport) (assoc :transport transport)))))

(defn- predict-decision [provider config spec inputs options]
  (let [validate? (get options :validate? true)
        inputs (if validate? (sio/validate-inputs (:inputs spec) inputs) inputs)
        base-evidence {:provider (provider-name provider)}
        kinds (into {} (map (fn [o] [(:name o) (output-kind (:spec o))])) (:outputs spec))
        undecidable (->> (:outputs spec) (filter #(nil? (get kinds (:name %)))) (map :name))]
    (when (seq undecidable)
      (throw (structured-failure
              (str "Decision models answer only boolean or finite-option outputs; cannot decide: "
                   (str/join ", " (map name undecidable)))
              :schema-validation-failed base-evidence)))
    (let [transport (or (:decision-transport (:config config))
                        (default-decision-transport (:config config) options))
          view (prepare-request-inputs (:inputs spec) inputs)
          request (decision-request (or (:model options) (:model config))
                                    (assoc spec :inputs (:inputs view)) (:native-values view) kinds)
          response (try (transport request)
                        (catch Exception e
                          (throw (decision-call-failure base-evidence e))))
          evidence (assoc base-evidence
                          :model (diagnostic-string (field response :model))
                          :response-id (diagnostic-string (field response :id))
                          :usage (decision-usage (field response :usage)))
          answers (field response :answers)
          {:keys [outputs decisions]}
          (validate-decision-answers spec kinds answers evidence
                                     (double (get (:config config) :reported-resolution
                                                  default-reported-resolution)))
          outputs (if validate?
                    (try (validate-outputs (:outputs spec) outputs)
                         (catch Exception e
                           (throw (structured-failure (.getMessage e)
                                                      :schema-validation-failed evidence e))))
                    outputs)]
      (if (:with-metadata? options)
        (cond-> {:outputs outputs
                 :usage (decision-usage (field response :usage))
                 :model (field response :model)
                 :raw-response (pr-str answers)
                 :decisions decisions}
          (:with-provider-evidence? options) (assoc :provider-evidence evidence))
        outputs))))

(defn- strict-contract
  "The compiled strict contract, or nil when this provider or contract cannot
   use strict mode. Used only to choose a default; a mode the caller named is
   compiled directly and its rejection is reported."
  [provider spec options]
  (try
    (when (openrouter-kind? provider)
      (compile-strict-output provider spec options))
    (catch Exception _ nil)))

(def ^:dynamic *strict-by-default?*
  "Whether a request that names no mode uses strict mode when it can. ADR 0010
   makes this true."
  true)

(defn- caller-default-mode
  "The mode a caller used before strict mode became the default, for requests
   where strict does not apply. The ORC step runner and researcher name marker
   through :orc/default-request-mode. A direct predict asks the router whether
   the name it was given supports function calling, and uses function calling
   when it does, marker otherwise. A name registered through register-provider!
   is a configuration alias, not a provider kind, so the router reports no
   function calling for it and a direct predict on a registered alias uses
   marker. This is a default, never an explicit setting."
  [provider options]
  (or (:orc/default-request-mode options)
      (if (try (router/supports-function-calling? provider) (catch Exception _ false))
        :function
        :marker)))

(defn- resolve-request-mode
  "Choose the request mode once, before the request is sent. A mode named on the
   request or the provider wins, including :marker; so does an explicit
   :use-function-calling?. A caller may declare a preference for marker mode
   through :orc/preferred-request-mode; it beats the strict default and yields
   to anything named. With none named, every request, streamed or not,
   uses strict mode when the provider is OpenRouter and the contract compiles,
   marker mode otherwise.
   Returns {:mode :json-schema|:function-calling|:function|:marker
            :source :explicit|:default :compiled _}."
  [provider spec options]
  (let [named (selected-output-mode provider options)]
    (cond
      (= :marker named) {:mode :marker :source :explicit}
      named {:mode named :source :explicit}
      (contains? options :use-function-calling?)
      {:mode (if (:use-function-calling? options) :function :marker) :source :explicit}
      (= :marker (:orc/preferred-request-mode options)) {:mode :marker :source :default}
      :else (if-let [compiled (when *strict-by-default?* (strict-contract provider spec options))]
              {:mode :json-schema :source :default :compiled compiled}
              {:mode (caller-default-mode provider options) :source :default}))))

(defn- predict-chat
  "Perform one structured provider invocation.

  Returns parsed outputs directly, or when :with-metadata? is true returns
  {:outputs :usage :model :raw-response :provider-observations}. Observations
  also accompany post-response failures; transport failures have no returned
  observation. The caller owns retries and budget accounting."
  [provider spec inputs & [options]]
  (let [options (or options {})
        validate? (get options :validate? true)
        inputs (if validate? (sio/validate-inputs (:inputs spec) inputs) inputs)
        view (prepare-request-inputs (:inputs spec) inputs)
        request-spec (assoc spec :inputs (:inputs view))
        {:keys [mode] default-compiled :compiled} (resolve-request-mode provider spec options)
        strict? (= :json-schema mode)
        paired-function? (= :function-calling mode)
        compiled (cond strict? (or default-compiled (compile-strict-output provider spec options))
                       paired-function? (compile-function-output provider spec options))
        function-calling? (= :function mode)
        response (try
                   (binding [scripted/*compiled* compiled
                             scripted/*output-mapping* (scripted/output-mapping spec)]
                    (router/completion
                    provider
                    (cond strict? (json-schema-request request-spec (:values view) options compiled)
                          paired-function? (paired-function-request request-spec (:values view) options compiled)
                          function-calling? (function-request request-spec (:values view) options)
                          :else (marker-request request-spec (:values view) options))))
                   (catch Exception e
                     (throw (call-failure provider e mode))))
        evidence (provider-evidence provider response)
        observations (provider-observations provider response)]
    (try
      (let [
        parse-response (let [message (-> response :choices first :message)]
                         (if (and (:tool_calls message)
                                  (not (:tool-calls message)))
                           (assoc-in response [:choices 0 :message :tool-calls]
                                     (:tool_calls message))
                           response))
        raw-response (-> response :choices first :message :content)
        parse-open (fn []
               (cond
                 (and function-calling? (empty? (:choices response)))
                 (throw (structured-failure "Provider returned an empty structured response"
                                            :empty-provider-response evidence))

                 (and function-calling?
                      (:force-tool-choice? options)
                      (not (:tool-call-present? evidence)))
                 (throw (structured-failure "Forced tool choice returned no tool call"
                                            :missing-forced-tool-call evidence))

                 function-calling?
                 (try
                   (sio/parse-tool-call-response parse-response (:outputs spec))
                   (catch Exception e
                     (throw (structured-failure (.getMessage e)
                                                :tool-call-parsing-failed evidence e))))

                 :else
                 (sio/parse-output raw-response (wire-spec-outputs spec))))
        parsed-result (cond
                 (provider-finish-error? response)
                 (throw (provider-finish-failure evidence))

                 (or strict? paired-function?)
                 (strict-terminal-value
                  response evidence options
                  (if paired-function?
                    #(parse-paired-function compiled parse-response evidence
                                            (:force-tool-choice? options))
                    #(structured-output/parse-output compiled raw-response))
                  (when strict?
                    #(structured-failure "Strict response violates the output contract"
                                         :schema-validation-failed evidence %)))

                 (:output-truncated? evidence)
                 (truncated-open-value options evidence parse-open)

                 :else (parse-open))
        parsed (if (and function-calling?
                        (:tool-call-present? evidence)
                        (seq (-> parse-response :choices first :message :tool-calls))
                        (nil? parsed-result))
                 (throw (structured-failure "Tool call arguments could not be decoded"
                                            :tool-call-parsing-failed evidence))
                 parsed-result)
        normalized (if paired-function? parsed (drop-null-optional-outputs (:outputs spec) parsed))
        outputs (if validate?
                  (try
                    (validate-outputs (:outputs spec) normalized)
                    (catch Exception e
                      (throw (structured-failure (.getMessage e)
                                                 :schema-validation-failed evidence e))))
                  normalized)]
    (if (:with-metadata? options)
      (cond-> {:outputs outputs
               :usage (:usage response)
               :model (:model response)
               :raw-response raw-response
               :provider-observations observations}
        (:with-provider-evidence? options)
        (assoc :provider-evidence evidence))
      outputs))
      (catch Exception error
        (throw (ex-info (.getMessage error)
                        (assoc (or (ex-data error) {})
                               :provider-observations observations)
                        error))))))

(defn preflight-provider!
  "Resolve a candidate and validate its structured contract without network I/O.
   Does not certify remote model availability or semantic quality."
  [provider spec options]
  (let [explicit-provider? (:orc/explicit-provider? options)
        options (dissoc (or options {}) :orc/explicit-provider?)
        route (decision-route provider options)
        [selected config resolved-options]
        (or route [provider (registered-config provider) options])]
    (when (and explicit-provider? route (not= selected provider))
      (throw (structured-failure "Explicit provider conflicts with native model alias"
                                 :configuration-error {:provider (provider-name provider)})))
    (when-not config
      (throw (structured-failure "LLM provider is not configured"
                                 :provider-not-configured
                                 {:provider (provider-name selected)})))
    (let [{:keys [mode compiled source]} (when-not route (resolve-request-mode selected spec resolved-options))
          output-mode (when (contains? #{:json-schema :function-calling} mode) mode)
          options (case mode
                    :json-schema (assoc resolved-options :output-mode :json-schema)
                    :marker (-> resolved-options (dissoc :output-mode) (assoc :use-function-calling? false))
                    :function (assoc resolved-options :use-function-calling? true)
                    resolved-options)]
      (if route
        (when (some #(nil? (output-kind (:spec %))) (:outputs spec))
          (throw (structured-failure "Decision provider cannot satisfy the output contract"
                                     :schema-validation-failed
                                     {:provider (provider-name selected)})))
        (case mode
          :json-schema (or compiled (compile-strict-output selected spec resolved-options))
          :function-calling (compile-function-output selected spec resolved-options)
          nil))
      {:provider selected :model (or (:model options) (:model config))
       :protocol (if route :decision :chat) :output-mode output-mode :mode-source source :options options})))

(defn predict
  "Perform one structured provider invocation.

  A provider registered with :protocol :decision is a native decision model and
  is answered through the decision protocol; every other provider is
  conversational. Returns parsed outputs directly, or when :with-metadata? is
  true returns {:outputs :usage :model :raw-response}. Blocking conversational
  results also include :provider-observations; post-response exceptions preserve
  that envelope in ex-data. Decision providers also
  return :decisions, the per-question evidence as reported."
  [provider spec inputs & [options]]
  (if-let [[decision-provider config options] (decision-route provider (or options {}))]
    (predict-decision decision-provider config spec inputs options)
    (predict-chat provider spec inputs options)))

(defn- accumulate-stream-usage [acc usage]
  (reduce-kv (fn [result key value]
               (if (some? value) (assoc result key value) result))
             (or acc {})
             usage))

(defn- finalize-stream-usage [{:keys [prompt-tokens completion-tokens] :as usage}]
  (if (and prompt-tokens completion-tokens)
    (assoc usage :total-tokens (+ prompt-tokens completion-tokens))
    usage))

(defn- safe-stream-failure [provider chunk & [request-mode]]
  (let [type (or (:error-type chunk) (:type chunk))
        status (:http-status chunk)
        transport (cond-> {}
                    (transport-error-types type) (assoc :type type)
                    (and (integer? status) (<= 100 status 599)) (assoc :http-status status))
        strict-hint? (and (= :json-schema request-mode)
                          (contains? strict-mode-hint-types (:type transport)))]
    (structured-failure (str "LLM streaming transport failed"
                             (when strict-hint?
                               (str " in strict mode. If this model has no provider endpoint that supports"
                                    " strict structured replies, or the provider rejects this output"
                                    " contract, set :output-mode :marker for this node or provider.")))
                        :transport-failure
                        (cond-> {:provider (provider-name provider)}
                          (seq transport) (assoc :transport transport)
                          strict-hint? (assoc :request-mode request-mode)))))

(defn- error-event [error]
  {:orc/event :error
   :error (if (instance? Throwable error)
            (let [{:keys [failure-kind provider-evidence]} (ex-data error)]
              (cond-> {:message (.getMessage ^Throwable error)
                       :class (str (class error))}
                failure-kind (assoc :failure-kind failure-kind)
                provider-evidence (assoc :provider-evidence provider-evidence)))
            error)})

(defn- predict-decision-stream
  "A decision model answers in one response; it has no token stream. Emit its
   single :final (or :error) terminal so a streaming caller reaches the same
   decision protocol as a blocking one, never a conversational completion."
  [provider config spec inputs options]
  (let [output-ch (chan 1)]
    (async/thread
      (let [terminal
            (try
              (let [{:keys [outputs usage model raw-response decisions]}
                    (predict-decision provider config spec inputs
                                      (assoc options
                                             :validate? (get options :validate? false)
                                             :with-metadata? true))]
                {:orc/event :final
                 :outputs outputs
                 :usage usage
                 :model model
                 :raw-response raw-response
                 :decisions decisions})
              (catch Throwable error
                (error-event error)))]
        (async/>!! output-ch terminal)
        (close! output-ch)))
    output-ch))

(defn- entries-as-map
  "A map-of field's wire entries as the map they describe, each value passed
   through `structure-value`. An entry whose value has not started has not
   finished its key, so it is left out."
  [entries structure-value]
  (when (sequential? entries)
    (into {}
          (keep (fn [entry]
                  (when (and (map? entry) (contains? entry :key) (contains? entry :value))
                    (let [k (:key entry)]
                      [(if (and (map? k) (contains? k :value)) (:value k) k)
                       (structure-value (:value entry))]))))
          entries)))

(defn- union-branch
  "The one branch of a compiled union that can hold a partial value of this
   shape, or nil when the shape does not choose exactly one."
  [node value]
  (let [fits? (fn [branch]
                (cond
                  (map? value) (and (= :map (:kind branch))
                                    (every? (set (map (comp keyword :wire-name) (:entries branch)))
                                            (keys value)))
                  (sequential? value) (contains? #{:vector :map-of} (:kind branch))
                  :else false))
        fitting (filter fits? (:branches node))]
    (when (= 1 (count fitting)) (first fitting))))

(defn- structure-partial
  "A partial reply value read against its compiled node: every map-of at any
   depth is the map its wire entries describe. Values are otherwise as they
   arrived, and a part the node cannot place is left as it is."
  [node value]
  (cond
    (nil? node) value
    (= :entries-v1 (:map-encoding node))
    (or (entries-as-map value #(structure-partial (:value-node node) %)) value)
    (and (= :vector (:kind node)) (sequential? value))
    (mapv #(structure-partial (:child node) %) value)
    (= :maybe (:kind node)) (when (some? value) (structure-partial (:child node) value))
    (and (= :map (:kind node)) (map? value))
    (reduce (fn [acc {:keys [key wire-name node presence-encoding]}]
              (if-let [[_ raw] (find value (keyword wire-name))]
                (let [inner (if presence-encoding
                              (when (and (map? raw) (= "present" (:presence raw)))
                                (:value raw))
                              raw)]
                  (if (some? inner)
                    (assoc acc key (structure-partial node inner))
                    acc))
                acc))
            {} (:entries node))
    (contains? #{:or :multi} (:kind node))
    (if-let [branch (union-branch node value)]
      (structure-partial branch value)
      value)
    :else value))

(defn- strict-stream-fields
  "The values of a strict reply so far, from its unfinished JSON text: each
   declared output that has started, under its output name. Values are as they
   arrived and are not decoded, except that every list and map is a structured
   value, a map-of included, at any depth. A null value is not yet a value."
  [compiled text]
  (let [partial-value (partial-json/read-partial text)]
    (when (map? partial-value)
      (into {}
            (keep (fn [{:keys [name wire-name presence-encoding node]}]
                    (when-let [[_ raw] (find partial-value (keyword wire-name))]
                      (let [value (if presence-encoding
                                    (when (and (map? raw) (= "present" (:presence raw)))
                                      (:value raw))
                                    raw)]
                        (when (some? value)
                          [name (structure-partial node value)])))))
            (:fields compiled)))))

(defn- structured-wire-kind
  "Whether a wire output is a list or a map, as :list or :map, else nil."
  [wire-spec]
  (try
    (let [schema (m/schema wire-spec)
          schema (if (= :maybe (m/type schema)) (first (m/children schema)) schema)]
      (case (m/type schema)
        (:vector :sequential :set :tuple) :list
        (:map :map-of) :map
        nil))
    (catch Exception _ nil)))

(defn- marker-field-text
  "The text of one field's marker block so far, or nil before its marker."
  [text field-name]
  (get (sio/parse-output text {:outputs [{:name field-name :spec :string}
                                         {:name ::no-such-field :spec :string}]})
       field-name))

(defn- marker-stream-fields
  "The values of a marker reply so far. A list or map field is the structured
   value read from its own text, never a fragment of raw text."
  [text wire-spec]
  (reduce (fn [fields {:keys [name spec]}]
            (if-let [kind (structured-wire-kind spec)]
              (let [value (some-> (marker-field-text text name) partial-json/read-partial)
                    value (if (and (= :list kind) (some? value) (not (sequential? value)))
                            [value]
                            value)]
                (cond (some? value) (assoc fields name value)
                      (contains? fields name) (assoc fields name nil)
                      :else fields))
              fields))
          (sio/parse-streaming-output text wire-spec)
          (:outputs wire-spec)))

(defn- predict-chat-stream
  [provider spec inputs & [options]]
  (let [options (or options {})
        validate? (get options :validate? false)
        output-ch (chan)]
    (try
      (let [{:keys [mode source] default-compiled :compiled} (resolve-request-mode provider spec options)]
        (when (or (= :function-calling mode)
                  (and (= :function mode) (= :explicit source)))
          (throw (structured-failure
                  "Function-call replies do not stream; use strict or marker mode for a streamed reply"
                  :schema-validation-failed {:provider (provider-name provider)})))
        (let [strict? (= :json-schema mode)
              compiled (when strict? (or default-compiled (compile-strict-output provider spec options)))
              inputs (if validate? (sio/validate-inputs (:inputs spec) inputs) inputs)
              view (prepare-request-inputs (:inputs spec) inputs)
              request-spec (assoc spec :inputs (:inputs view))
              request (if strict?
                        (json-schema-request request-spec (:values view) options compiled)
                        (marker-request request-spec (:values view) options))
              stream-ch (try (router/completion provider (assoc request :stream true))
                             (catch Exception e (throw (call-failure provider e mode))))
              debounce-ms (get options :debounce-ms 50)
              wire-spec (wire-spec-outputs spec)
              accumulated (atom "")
              usage (atom nil)
              model (atom nil)
              response-id (atom nil)
              finish (atom nil)
              refusal (atom "")
              last-fields-at (atom 0)]
          (go-loop []
            (if-let [chunk (<! stream-ch)]
              (if (streaming/is-error-chunk? chunk)
                (do
                  (>! output-ch (error-event (safe-stream-failure provider chunk mode)))
                  (close! stream-ch)
                  (close! output-ch))
                (do
                  (when-let [chunk-usage (:usage chunk)]
                    (swap! usage accumulate-stream-usage chunk-usage))
                  (when-let [chunk-model (:model chunk)]
                    (reset! model chunk-model))
                  (when-let [chunk-id (:id chunk)]
                    (reset! response-id chunk-id))
                  (when-let [choice (-> chunk :choices first)]
                    (when-let [reason (or (:finish-reason choice) (:finish_reason choice))]
                      (reset! finish {:choice choice}))
                    (when-let [refused (get-in choice [:delta :refusal])]
                      (when (string? refused) (swap! refusal str refused))))
                  (when-let [delta (streaming/extract-content chunk)]
                    (swap! accumulated str delta)
                    (>! output-ch {:orc/event :delta :text delta})
                    (let [now (System/currentTimeMillis)]
                      (when (>= (- now @last-fields-at) debounce-ms)
                        (let [fields (if strict?
                                       (strict-stream-fields compiled @accumulated)
                                       (marker-stream-fields @accumulated wire-spec))]
                          (when (and (seq fields) (some some? (vals fields)))
                            (>! output-ch {:orc/event :fields :fields fields}))
                          (reset! last-fields-at now)))))
                  (recur)))
              (try
                (let [response {:id @response-id :model @model
                                :usage (some-> @usage finalize-stream-usage)
                                :choices (if-let [choice (:choice @finish)]
                                           [(cond-> choice
                                              (seq @refusal) (assoc :message {:refusal @refusal}))]
                                           [])}
                      evidence (provider-evidence provider response)
                      _ (when (provider-finish-error? response)
                          (throw (provider-finish-failure evidence)))
                      parsed (if strict?
                               (strict-terminal-value
                                response evidence options
                                #(structured-output/parse-output compiled @accumulated)
                                #(structured-failure "Strict response violates the output contract"
                                                     :schema-validation-failed evidence %))
                               (let [parse #(sio/parse-output @accumulated wire-spec)]
                                 (if (:output-truncated? evidence)
                                   (truncated-open-value options evidence parse)
                                   (parse))))
                      normalized (drop-null-optional-outputs (:outputs spec) parsed)
                      outputs (if validate?
                                (if strict?
                                  (try (validate-outputs (:outputs spec) normalized)
                                       (catch Exception e
                                         (throw (structured-failure (.getMessage e)
                                                                    :schema-validation-failed evidence e))))
                                  (validate-outputs (:outputs spec) normalized))
                                normalized)]
                  (>! output-ch {:orc/event :final
                                 :outputs outputs
                                 :usage (:usage response)
                                 :model @model
                                 :raw-response @accumulated}))
                (catch Throwable error
                  (>! output-ch (error-event error)))
                (finally
                  (close! output-ch)))))))
      (catch Throwable error
        (async/put! output-ch (error-event error)
                    (fn [_] (close! output-ch)))))
    output-ch))

(defn predict-stream-v2
  "Return a core.async channel of typed ORC events.

  The channel emits :delta and debounced :fields events, then exactly one
  :final or :error terminal event before closing. A provider registered with
  :protocol :decision emits only its single terminal event."
  [provider spec inputs & [options]]
  (if-let [[decision-provider config options] (decision-route provider (or options {}))]
    (predict-decision-stream decision-provider config spec inputs options)
    (predict-chat-stream provider spec inputs options)))
