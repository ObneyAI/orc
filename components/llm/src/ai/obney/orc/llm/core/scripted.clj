(ns ai.obney.orc.llm.core.scripted
  "A provider that answers from a script, for tests.

  It is a litellm provider like any other: ORC builds the request, the router
  hands it to this provider, and the reply it returns is parsed and validated
  by the same code that handles a real provider's reply. The provider renders
  each scripted reply, a map of output field to value, in the wire form the
  request asks for: a tool call when the request carries tools, marker blocks
  otherwise. Strict and paired-function requests are an OpenRouter feature, so a
  scripted provider answers marker and function-calling requests."
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [litellm.errors :as litellm-errors]
            [litellm.providers.core :as providers]))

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

(defn- message [request reply]
  (if (seq (:tools request))
    {:role "assistant"
     :content nil
     :tool_calls [{:id "scripted-call"
                   :type "function"
                   :function {:name "submit_response"
                              :arguments (json/write-str reply)}}]}
    {:role "assistant" :content (marker-content reply)}))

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
