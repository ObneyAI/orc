(ns ai.obney.orc.llm.core.scripted
  "A provider that answers from a script, for tests.

  It is a litellm provider like any other: ORC builds the request, the router
  hands it to this provider, and the reply it returns is parsed and validated
  by the same code that handles a real provider's reply. A scripted provider
  stands in for a provider kind (:openrouter unless the registration says
  otherwise), so request-mode selection and strict compilation treat it as that
  kind. The provider renders each scripted reply, a map of output field to
  value, in the wire form the request asks for: JSON matching the strict schema
  for a strict request, a tool call for a function request, marker blocks
  otherwise."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [litellm.errors :as litellm-errors]
            [malli.core :as m]
            [litellm.providers.core :as providers]))

(defn provider-kind
  "The provider kind a registered configuration behaves as: the kind a scripted
   provider stands in for, otherwise the configuration's own provider."
  [config]
  (if (= :scripted (:provider config))
    (or (:stands-in-for config) :openrouter)
    (:provider config)))

(defn scripted-spec?
  [provider-spec]
  (= :scripted (:provider provider-spec)))

(defn resolve-spec
  "The registrable configuration for a scripted provider spec
   {:provider :scripted :replies [{field value} ...]} or
   {:provider :scripted :reply-fn (fn [request] {field value})}; any other spec
   is returned as given."
  [provider-spec]
  (if (scripted-spec? provider-spec)
    (let [replies (:replies provider-spec)
          reply-fn (:reply-fn provider-spec)
          has-replies? (contains? provider-spec :replies)
          has-reply-fn? (contains? provider-spec :reply-fn)]
      (when (and has-replies? has-reply-fn?)
        (throw (ex-info "A scripted provider takes :replies or :reply-fn, not both" {})))
      (when-not (or has-replies? has-reply-fn?)
        (throw (ex-info "A scripted provider needs :replies, a sequence of maps of output field to value, or :reply-fn, a function of the request" {})))
      (when (and has-reply-fn? (not (or (fn? reply-fn) (var? reply-fn))))
        (throw (ex-info "A scripted provider's :reply-fn must be a function of the request" {:reply-fn reply-fn})))
      (when (and has-replies? (not (and (sequential? replies) (every? map? replies))))
        (throw (ex-info "A scripted provider needs :replies, a sequence of maps of output field to value"
                        {:replies replies})))
      (-> (dissoc provider-spec :replies :reply-fn)
          (update :model #(or % "scripted"))
          (assoc :config {:script (atom (cond-> {:requests []}
                                          has-replies? (assoc :replies (vec replies))
                                          has-reply-fn? (assoc :reply-fn reply-fn)))})))
    provider-spec))

(defn requests
  "The requests a scripted provider has received, in order."
  [config]
  (if-let [script (get-in config [:config :script])]
    (:requests @script)
    (throw (ex-info "Not a scripted provider" {:config config}))))

(defn- reply-fn-failure [detail]
  (let [message (str "The scripted reply function failed: " detail)
        error (litellm-errors/provider-error "scripted" message)]
    (ex-info message (assoc (ex-data error) :provider-error {:message message}))))

(defn- take-scripted-reply!
  "Record the request and return the next scripted reply, or nil when the script
   is used up."
  [script request]
  (let [[_ after] (swap-vals! script
                              (fn [{:keys [replies requests] :as state}]
                                (let [position (count requests)]
                                  (assoc state
                                         :requests (conj requests request)
                                         :answered (when (< position (count replies))
                                                     (nth replies position))))))]
    (:answered after)))

(defn- take-reply!
  "Record the request and return the reply it is answered with, from the reply
   function or the script, or nil when the script is used up."
  [script request]
  (if-let [reply-fn (:reply-fn @script)]
    (do (swap! script update :requests conj request)
        (let [reply (try (reply-fn request)
                         (catch Exception e
                           (throw (reply-fn-failure (or (ex-message e) (str e))))))]
          (when-not (map? reply)
            (throw (reply-fn-failure (str "it returned " (pr-str reply) ", not a map of output field to value"))))
          reply))
    (take-scripted-reply! script request)))

(defn- marker-text [value]
  (cond
    (string? value) value
    (keyword? value) (subs (str value) 1)
    (or (number? value) (boolean? value)) (str value)
    :else (json/write-str value)))

(defn- marker-content [reply]
  (str (str/join "\n\n"
                 (for [[field value] reply]
                   (str "[[ ## " (name field) " ## ]]\n" (marker-text value))))
       "\n\n[[ ## completed ## ]]"))

(defn- wire-name [x]
  (if (keyword? x) (subs (str x) 1) x))

(def ^:dynamic *compiled*
  "The compiled strict contract of the request being answered. The request path
   binds it around the provider call for strict and paired requests, so the
   provider renders the reply with the inverse of the plan that decodes it."
  nil)

(def ^:dynamic *output-mapping*
  "The module's mapping from each flattened output field to the blackboard key
   (and nested key) it came from. A scripted reply names the step's output
   values by blackboard key; the provider flattens it to the fields the request
   asks for."
  nil)

(defn output-mapping
  "The flattened output fields of a module that came from a blackboard key,
   keyed by field name, with the key and nested key each came from."
  [spec]
  (into {}
        (comp (filter #(some? (:original-key %)))
              (map (juxt :name #(select-keys % [:original-key :nested-key :original-nested-key]))))
        (:outputs spec)))

(defn- lookup [m k]
  (let [n (wire-name k)]
    (cond (contains? m k) [true (get m k)]
          (contains? m n) [true (get m n)]
          (contains? m (keyword n)) [true (get m (keyword n))]
          :else [false nil])))

(defn- same-literal? [a b]
  (if (and (number? a) (number? b))
    (zero? (.compareTo (bigdec a) (bigdec b)))
    (= a b)))

(defn- literal-type [value]
  (cond (keyword? value) "keyword" (string? value) "string" (nil? value) "null"
        (boolean? value) "boolean" (number? value) "number"))

(defn- flatten-reply
  "The reply keyed by the flattened output fields of the request. A field is
   read from its blackboard key (and nested key) when the reply carries them,
   otherwise from the field's own name."
  [mapping reply]
  (if (empty? mapping)
    reply
    (let [nested-parents (into #{} (comp (filter (comp some? :nested-key val))
                                         (map (comp :original-key val)))
                               mapping)
          flat (into {}
                     (for [[field {:keys [original-key nested-key original-nested-key]}] mapping
                           :let [[found? value]
                                 (if (some? nested-key)
                                   (let [[parent? parent] (lookup reply original-key)]
                                     (if (and parent? (map? parent))
                                       (lookup parent (if (some? original-nested-key)
                                                        original-nested-key
                                                        nested-key))
                                       [false nil]))
                                   (lookup reply original-key))
                                 [found? value] (if found? [found? value] (lookup reply field))]
                           :when found?]
                       [field value]))]
      (merge (apply dissoc reply nested-parents) flat))))

(defn- encode-node
  "The wire form of `value` under one node of a compiled contract: the inverse
   of the decoder applied to the provider's reply."
  [node value]
  (letfn [(walk [node v]
            (case (:kind node)
              :typed-dictionary-key
              (or (some #(when (and (= (literal-type v) (get (:wire %) "type"))
                                    (same-literal? (wire-name (:value %)) (wire-name v)))
                           (:wire %))
                        (:entries node))
                  (throw (ex-info "The scripted reply has a dictionary key outside the contract"
                                  {:key v})))
              (:or :multi)
              (let [branch (or (some #(when (m/validate (:original %) v) %) (:branches node))
                               (first (:branches node)))]
                (walk branch v))
              :map
              (into {}
                    (for [{:keys [key wire-name optional node presence-encoding]} (:entries node)
                          :let [[present? entry] (lookup (if (map? v) v {}) key)]]
                      [wire-name (field node present? entry optional presence-encoding)]))
              :map-of
              (mapv (fn [[k val]]
                      {"key" (walk (:key-node node) k)
                       "value" (walk (:value-node node) val)})
                    v)
              :vector (if (sequential? v) (mapv #(walk (:child node) %) v) v)
              :maybe (when (some? v) (walk (:child node) v))
              (:enum :=) (if (keyword? v) (wire-name v) v)
              v))
          (field [node present? v optional presence?]
            (cond
              presence? (if present?
                          {"presence" "present" "value" (walk node v)}
                          {"presence" "absent"})
              (and optional (not present?)) nil
              :else (walk node v)))]
    (walk node value)))

(defn- encode
  "The wire object of a compiled contract for a reply map of output field to value."
  [compiled reply]
  (into {}
        (for [{:keys [name wire-name node optional presence-encoding]} (:fields compiled)
              :let [[present? value] (lookup reply name)]]
          [wire-name (letfn [(encode-field []
                               (cond
                                 presence-encoding
                                 (if present?
                                   {"presence" "present" "value" (encode-node node value)}
                                   {"presence" "absent"})
                                 (and optional (not present?)) nil
                                 :else (encode-node node value)))]
                       (encode-field))])))

(defn- strict-schema [request]
  (get-in request [:response-format :json_schema :schema]))

(defn- paired-tool [request]
  (let [tool (first (:tools request))]
    (when (true? (get-in tool [:function :strict])) tool)))

(defn- tool-message [arguments]
  {:role "assistant"
   :content nil
   :tool_calls [{:id "scripted-call"
                 :type "function"
                 :function {:name "submit_response"
                            :arguments (json/write-str arguments)}}]})

(defn- compiled-contract []
  (or *compiled*
      (throw (ex-info "A strict scripted reply needs the compiled contract of its request" {}))))

(defn- message [request reply]
  (cond
    (strict-schema request)
    {:role "assistant" :content (json/write-str (encode (compiled-contract) reply))}

    (paired-tool request)
    (tool-message (encode (compiled-contract) reply))

    (seq (:tools request)) (tool-message reply)
    :else {:role "assistant" :content (marker-content reply)}))

(defmethod providers/transform-request :scripted [_ request _] request)

(defmethod providers/make-request :scripted [_ request _ _ config]
  (let [reply (some->> (take-reply! (:script config) request)
                       (flatten-reply *output-mapping*))]
    (when (nil? reply)
      (throw (litellm-errors/provider-error "scripted" "The scripted provider has no reply left")))
    (future
      {:id "scripted"
       :model (or (:model request) "scripted")
       :choices [{:index 0
                  :finish_reason (if (seq (:tools request)) "tool_calls" "stop")
                  :message (message request reply)}]
       :usage {:prompt_tokens 0 :completion_tokens 0 :total_tokens 0}})))

(defmethod providers/transform-response :scripted [_ response] response)

(defmethod providers/supports-streaming? :scripted [_] false)

(defmethod providers/supports-function-calling? :scripted [_] true)
