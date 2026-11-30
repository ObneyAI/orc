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
   {:provider :scripted :replies [{field value} ...]}; any other spec is
   returned as given."
  [provider-spec]
  (if (scripted-spec? provider-spec)
    (let [replies (:replies provider-spec)]
      (when-not (and (sequential? replies) (every? map? replies))
        (throw (ex-info "A scripted provider needs :replies, a sequence of maps of output field to value"
                        {:replies replies})))
      (-> (dissoc provider-spec :replies)
          (update :model #(or % "scripted"))
          (assoc :config {:script (atom {:replies (vec replies) :requests []})})))
    provider-spec))

(defn requests
  "The requests a scripted provider has received, in order."
  [config]
  (if-let [script (get-in config [:config :script])]
    (:requests @script)
    (throw (ex-info "Not a scripted provider" {:config config}))))

(defn- take-reply!
  "Record the request and return the reply it is answered with, or nil when the
   script is used up."
  [script request]
  (let [[_ after] (swap-vals! script
                              (fn [{:keys [replies requests] :as state}]
                                (let [position (count requests)]
                                  (assoc state
                                         :requests (conj requests request)
                                         :answered (when (< position (count replies))
                                                     (nth replies position))))))]
    (:answered after)))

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

(defn- lookup [m k]
  (let [n (wire-name k)]
    (cond (contains? m n) [true (get m n)]
          (contains? m (keyword n)) [true (get m (keyword n))]
          :else [false nil])))

(defn- null-branch? [branch] (= "null" (:type branch)))

(defn- presence-schema? [schema]
  (and (= "object" (:type schema)) (contains? (:properties schema) "presence")))

(defn- entries-schema? [schema]
  (let [item (:items schema)]
    (and (= "array" (:type schema))
         (= #{"key" "value"} (set (keys (:properties item)))))))

(defn- encode
  "The reply value in the wire form a compiled strict schema describes."
  [schema value]
  (letfn [(property [property-schema [present? v]]
            (if (presence-schema? property-schema)
              (if present?
                {"presence" "present" "value" (walk (get (:properties property-schema) "value") v)}
                {"presence" "absent"})
              (walk property-schema v)))
          (walk [schema v]
            (cond
              (:anyOf schema)
              (when (some? v)
                (walk (first (remove null-branch? (:anyOf schema))) v))

              (= "object" (:type schema))
              (into {}
                    (for [[name property-schema] (:properties schema)]
                      [name (property property-schema (lookup (or v {}) name))]))

              (and (entries-schema? schema) (map? v))
              (mapv (fn [[k val]]
                      {"key" (walk (get-in schema [:items :properties "key"]) k)
                       "value" (walk (get-in schema [:items :properties "value"]) val)})
                    v)

              (= "array" (:type schema))
              (mapv #(walk (:items schema) %) v)

              (keyword? v) (wire-name v)
              :else v))]
    (walk schema value)))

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

(defn- message [request reply]
  (cond
    (strict-schema request)
    {:role "assistant" :content (json/write-str (encode (strict-schema request) reply))}

    (paired-tool request)
    (tool-message (encode (get-in (paired-tool request) [:function :parameters]) reply))

    (seq (:tools request)) (tool-message reply)
    :else {:role "assistant" :content (marker-content reply)}))

(defmethod providers/transform-request :scripted [_ request _] request)

(defmethod providers/make-request :scripted [_ request _ _ config]
  (let [reply (take-reply! (:script config) request)]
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
