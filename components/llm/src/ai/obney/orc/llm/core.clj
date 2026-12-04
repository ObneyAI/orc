(ns ai.obney.orc.llm.core
  "Structured LLM prediction over SIO and litellm.router.

  SIO owns prompt rendering, response parsing, validation, multimodal message
  construction, and tool schemas. This namespace owns provider calls and ORC's
  typed streaming channel contract."
  (:require [clojure.core.async :as async :refer [<! >! chan close! go-loop]]
            [clojure.string :as str]
            [litellm.router :as router]
            [litellm.streaming :as streaming]
            [sio.core :as sio]))

(defn register-provider! [config-name provider-spec]
  (router/register! config-name provider-spec))

(defn quick-setup! []
  (router/quick-setup!))

(defn list-providers []
  (router/list-providers))

(defn- request-options [options]
  (dissoc options
          :validate?
          :with-metadata?
          :with-provider-evidence?
          :use-function-calling?
          :force-tool-choice?
          :on-chunk
          :debounce-ms))

(defn- input-section [spec inputs marker?]
  (let [image-names (set (map :name (filter #(= :image (:type %)) (:inputs spec))))]
    (str/join
     "\n\n"
     (for [{:keys [name]} (:inputs spec)
           :when (not (image-names name))]
       (str (when marker? (str "[[ ## " (clojure.core/name name) " ## ]]\n"))
            (when-not marker? (str (clojure.core/name name) ": "))
            (get inputs name ""))))))

(defn- marker-request [spec inputs options]
  (let [prompt (str (sio/spec->prompt spec)
                    "\n\n"
                    (input-section spec inputs true))]
    (merge {:messages [{:role :user
                        :content (sio/build-message-content spec prompt inputs)}]}
           (request-options options))))

(defn- function-request [spec inputs options]
  (let [prompt (str (when-let [instructions (:instructions spec)]
                      (str instructions "\n\n"))
                    "Given the following inputs:\n"
                    (input-section spec inputs false)
                    "\n\nCall the submit_response function with your answer.")]
    (merge (cond-> {:messages [{:role :user
                                :content (sio/build-message-content spec prompt inputs)}]
                    :tools [(sio/outputs->tool-definition spec)]}
             ;; OPT-IN, default OFF. See below — forcing this is not safe for every
             ;; tool schema, and every workload built on ORC to date has run without it.
             (:force-tool-choice? options)
             (assoc :tool-choice {:type "function"
                                  :function {:name "submit_response"}}))
           (request-options options))))

;; --------------------------------------------------------------------------- ;;
;; Why the forced tool call is opt-in
;; --------------------------------------------------------------------------- ;;
;; This request previously carried :tool_choice (underscore) while litellm's provider
;; layer reads (:tool-choice request) (hyphen). Different Clojure keywords, so the key
;; never matched and tool_choice never reached the wire: the forced submit_response
;; call has been advisory for the entire life of the library.
;;
;; Correcting the key to :tool-choice makes the force real — and that BREAKS real
;; workloads. Measured against the BRYC recommendation engine on
;; google/gemini-3-flash-preview via OpenRouter, identical student and code, the only
;; difference being this key:
;;
;;   forced      -> :failure, "LLM output unparseable for keys [:preference-weights]
;;                   — no raw response text was returned by the provider" (8/8 students,
;;                   32/40 node executions)
;;   not forced  -> :success, preference-weights returned correctly
;;
;; The trigger is a `[:map-of ...]` output schema, which renders as
;; `additionalProperties` in the tool schema. Consumers use :map-of deliberately —
;; ORC's own executor does NOT flatten it, unlike [:map ...] — so "just use an explicit
;; map" changes their output contract rather than being a free swap.
;;
;; Default OFF therefore preserves the only behaviour any consumer has ever run on.
;; Callers whose tool schemas are free of additionalProperties can opt in per node with
;; {:force-tool-choice? true}.

(defn- output-marker-present? [response field-name]
  (and (string? response)
       (re-find (re-pattern
                 (str "\\[\\[\\s*##\\s*"
                      (java.util.regex.Pattern/quote (name field-name))
                      "\\s*##\\s*\\]\\]"))
                response)))

(defn- validate-outputs [fields outputs & [marker-response]]
  ;; SIO's public collection validator intentionally validates only values that
  ;; are present. ORC's prediction boundary additionally requires every
  ;; declared output to be present unless its Malli schema itself accepts nil.
  (doseq [{:keys [name spec] :as field} fields
          :when spec]
    ;; SIO's useful one-string fallback turns unmarked prose into that output.
    ;; A completion-only response is nonblank before SIO strips its marker,
    ;; though, so the same fallback produces "" without the provider authoring
    ;; the field. Preserve real unmarked prose and explicitly marker-authored
    ;; empty strings; reject only that synthetic empty fallback.
    (when (and (some? marker-response)
               (= "" (get outputs name))
               (not (output-marker-present? marker-response name)))
      (throw (ex-info (str "Missing required output: " name)
                      {:field name})))
    (sio/validate-field field (get outputs name)))
  outputs)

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

(defn- canonical-usage [usage]
  (when (map? usage)
    (let [prompt-tokens (or (:prompt-tokens usage) (:prompt_tokens usage))
          completion-tokens (or (:completion-tokens usage) (:completion_tokens usage))
          total-tokens (or (:total-tokens usage) (:total_tokens usage))]
      (cond-> {}
        (some? prompt-tokens) (assoc :prompt-tokens prompt-tokens)
        (some? completion-tokens) (assoc :completion-tokens completion-tokens)
        (some? total-tokens) (assoc :total-tokens total-tokens)))))

(defn- provider-evidence
  "Return the deliberately small, provider-neutral diagnostic allowlist.
   Tool arguments and arbitrary response/provider metadata never enter it."
  [provider response]
  (let [choice (-> response :choices first)
        tool-calls (response-tool-calls response)
        finish-reason (or (:finish-reason choice) (:finish_reason choice))]
    {:provider (provider-name provider)
     :model (diagnostic-string (:model response))
     :response-id (diagnostic-string (:id response))
     :finish-reason (diagnostic-string finish-reason)
     :tool-call-present? (boolean (seq tool-calls))
     :tool-call-name (diagnostic-string
                      (or (get-in tool-calls [0 :function :name])
                          (get-in tool-calls [0 :name])))
     :usage (canonical-usage (:usage response))
     :output-truncated? (contains? #{"length" :length "max_tokens" :max_tokens}
                                   finish-reason)}))

(defn- structured-failure [message failure-kind evidence & [cause]]
  (ex-info message
           {:failure-kind failure-kind
            :provider-evidence evidence}
           cause))

(defn predict
  "Perform one structured provider invocation.

  Returns parsed outputs directly, or when :with-metadata? is true returns
  {:outputs :usage :model :raw-response}. Provider and validation failures are
  allowed to propagate so the caller owns retries and budget accounting."
  [provider spec inputs & [options]]
  (let [options (or options {})
        validate? (get options :validate? true)
        inputs (if validate? (sio/validate-inputs (:inputs spec) inputs) inputs)
        function-calling?
        (if (contains? options :use-function-calling?)
          (:use-function-calling? options)
          (try
            (router/supports-function-calling? provider)
            (catch Exception _ false)))
        response (try
                   (router/completion
                    provider
                    (if function-calling?
                      (function-request spec inputs options)
                      (marker-request spec inputs options)))
                   (catch Exception e
                     (throw (structured-failure (.getMessage e)
                                                :transport-failure
                                                {:provider (provider-name provider)}
                                                e))))
        evidence (provider-evidence provider response)
        ;; SIO consumes Clojure's kebab-case response vocabulary. Some provider
        ;; adapters expose the wire spelling instead; normalize only this known
        ;; structural key while retaining the original response for evidence.
        parse-response (let [message (-> response :choices first :message)]
                         (if (and (:tool_calls message)
                                  (not (:tool-calls message)))
                           (assoc-in response [:choices 0 :message :tool-calls]
                                     (:tool_calls message))
                           response))
        raw-response (-> response :choices first :message :content)
        parsed-result (cond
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
                 (sio/parse-output raw-response spec))
        parsed (if (and function-calling?
                        (:tool-call-present? evidence)
                        (seq (-> parse-response :choices first :message :tool-calls))
                        (nil? parsed-result))
                 (throw (structured-failure "Tool call arguments could not be decoded"
                                            :tool-call-parsing-failed evidence))
                 parsed-result)
        outputs (if validate?
                  (try
                    (validate-outputs (:outputs spec) parsed raw-response)
                    (catch Exception e
                      (throw (structured-failure (.getMessage e)
                                                 :schema-validation-failed evidence e))))
                  parsed)]
    (if (:with-metadata? options)
      (cond-> {:outputs outputs
               :usage (:usage response)
               :model (:model response)
               :raw-response raw-response}
        (:with-provider-evidence? options)
        (assoc :provider-evidence evidence))
      outputs)))

(defn- accumulate-stream-usage [acc usage]
  (reduce-kv (fn [result key value]
               (if (some? value) (assoc result key value) result))
             (or acc {})
             usage))

(defn- finalize-stream-usage [{:keys [prompt-tokens completion-tokens] :as usage}]
  (if (and prompt-tokens completion-tokens)
    (assoc usage :total-tokens (+ prompt-tokens completion-tokens))
    usage))

(defn- error-event [error]
  {:orc/event :error
   :error (if (instance? Throwable error)
            {:message (.getMessage ^Throwable error)
             :class (str (class error))}
            error)})

(defn predict-stream-v2
  "Return a core.async channel of typed ORC events.

  The channel emits :delta and debounced :fields events, then exactly one
  :final or :error terminal event before closing."
  [provider spec inputs & [options]]
  (let [options (or options {})
        validate? (get options :validate? false)
        output-ch (chan)]
    (try
      (let [inputs (if validate? (sio/validate-inputs (:inputs spec) inputs) inputs)
            stream-ch (router/completion
                       provider
                       (assoc (marker-request spec inputs options) :stream true))
            debounce-ms (get options :debounce-ms 50)
            accumulated (atom "")
            usage (atom nil)
            model (atom nil)
            last-fields-at (atom 0)]
        (go-loop []
          (if-let [chunk (<! stream-ch)]
            (if (streaming/is-error-chunk? chunk)
              (do
                (>! output-ch (error-event (dissoc chunk :type)))
                (close! stream-ch)
                (close! output-ch))
              (do
                (when-let [chunk-usage (:usage chunk)]
                  (swap! usage accumulate-stream-usage chunk-usage))
                (when-let [chunk-model (:model chunk)]
                  (reset! model chunk-model))
                (when-let [delta (streaming/extract-content chunk)]
                  (swap! accumulated str delta)
                  (>! output-ch {:orc/event :delta :text delta})
                  (let [now (System/currentTimeMillis)]
                    (when (>= (- now @last-fields-at) debounce-ms)
                      (let [fields (sio/parse-streaming-output @accumulated spec)]
                        (when (and (seq fields) (some some? (vals fields)))
                          (>! output-ch {:orc/event :fields :fields fields}))
                        (reset! last-fields-at now)))))
                (recur)))
            (try
              (let [parsed (sio/parse-streaming-output @accumulated spec)
                    outputs (if validate?
                              (validate-outputs (:outputs spec) parsed @accumulated)
                              parsed)]
                (>! output-ch {:orc/event :final
                               :outputs outputs
                               :usage (some-> @usage finalize-stream-usage)
                               :model @model
                               :raw-response @accumulated}))
              (catch Throwable error
                (>! output-ch (error-event error)))
              (finally
                (close! output-ch))))))
      (catch Throwable error
        (async/put! output-ch (error-event error)
                    (fn [_] (close! output-ch)))))
    output-ch))
