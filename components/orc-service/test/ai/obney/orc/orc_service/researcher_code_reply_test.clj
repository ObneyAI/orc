(ns ai.obney.orc.orc-service.researcher-code-reply-test
  "The researcher's code-generation reply travels in marker mode, and a
   corrupt code reply comes back to the model with precise reader feedback.
   Every test drives the public researcher entry with only the HTTP boundary
   replaced."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [cheshire.core :as json]
            [hato.client :as http]
            [sio.core :as sio]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.orc-service.core.commands :as service-commands]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]))

(def provider :researcher-code-reply-test)

(defn- register! []
  (llm/register-provider! provider {:provider :openrouter :model "controlled/model"
                                    :config {:api-key "synthetic-not-sent"}}))

(defn- reply [content]
  {:id "r" :model "controlled/resolved"
   :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
   :choices [{:finish_reason "stop" :message {:role "assistant" :content content}}]})

(defn- wire-mode [request]
  (cond (get-in request [:response_format :json_schema]) :strict
        (seq (:tools request)) :function
        :else :marker))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(def blackboard
  {:question {:key :question :schema :string :value "q" :version 1}
   :answer {:key :answer :schema :string :value nil :version 0}})

(def researcher-node
  {:type :repl-researcher :name "researcher" :instruction "Find the answer"
   :reads [:question] :writes [:answer] :max-iterations 3 :model "controlled/model"
   :rlm {:recursive? true :checkpointed? false}})

(defn- marker-reply [code]
  (str "[[ ## reasoning ## ]]\nthinking\n\n[[ ## code ## ]]\n" code "\n\n[[ ## completed ## ]]"))

(defn- strict-reply [code]
  (json/generate-string {:reasoning "thinking" :code code}))

(defn- run-researcher
  "Run the researcher, answering each model request with the next scripted code
   string, in the wire format the request asked for. Returns the result and the
   parsed requests."
  [node codes]
  (let [requests (atom [])
        remaining (atom codes)
        result (with-redefs [http/post
                             (fn [_ request]
                               (let [body (json/parse-string (:body request) true)
                                     code (or (first @remaining) "(final! {:answer \"done\"})")]
                                 (swap! requests conj body)
                                 (swap! remaining rest)
                                 (future {:status 200
                                          :body (reply (if (= :strict (wire-mode body))
                                                         (strict-reply code)
                                                         (marker-reply code)))})))]
                 (processors/execute-repl-researcher
                  (update node :options #(merge {:max-retries 0} %)) blackboard provider
                  {:llm-provider provider}))]
    {:result result :requests @requests}))

(def ^:private requirements
  (sio/marker-output-requirements
   {:outputs [{:name :reasoning :spec :string} {:name :code :spec :string}]}))

(deftest the-researchers-code-reply-is-requested-in-marker-mode
  (register!)
  (let [{:keys [requests]} (run-researcher researcher-node ["(final! {:answer \"done\"})"])
        text (request-text (first requests))]
    (testing "the researcher names no mode and still gets marker mode"
      (is (= :marker (wire-mode (first requests)))))
    (testing "the request ends with its output requirements"
      (is (true? (str/ends-with? text (str "\n\n" requirements)))
          (pr-str (subs text (max 0 (- (count text) 160))))))))

(deftest a-node-can-still-name-another-mode-for-the-researcher
  (register!)
  (let [{:keys [requests]} (run-researcher
                            (assoc researcher-node :options {:output-mode :json-schema})
                            ["(final! {:answer \"done\"})"])]
    (is (= :strict (wire-mode (first requests))))))

(deftest a-provider-registration-can-name-another-mode-for-the-researcher
  (llm/register-provider! :researcher-code-reply-strict-provider
                          {:provider :openrouter :model "controlled/model" :output-mode :json-schema
                           :config {:api-key "synthetic-not-sent"}})
  (with-redefs [provider :researcher-code-reply-strict-provider]
    (let [{:keys [requests]} (run-researcher researcher-node ["(final! {:answer \"done\"})"])]
      (is (= :strict (wire-mode (first requests)))))))

(deftest every-other-structured-reply-stays-strict
  (register!)
  (let [requests (atom [])
        result (with-redefs [http/post
                             (fn [_ request]
                               (swap! requests conj (json/parse-string (:body request) true))
                               (future {:status 200 :body (reply "{\"answer\":\"ok\"}")}))]
                 (processors/execute-ai
                  {:type :llm :name "step" :instruction "Answer" :reads [:question]
                   :writes [:answer] :model "controlled/model"}
                  blackboard provider :options {:max-retries 0}))]
    (is (= :success (:status result)) (pr-str result))
    (is (= [:strict] (mapv wire-mode @requests)))))

(defn- with-loopback-provider
  "Answer every request over loopback HTTP with the next scripted code string, in
   the wire format the request asked for. f receives the provider and the parsed
   requests."
  [codes f]
  (let [requests (atom []) remaining (atom codes)
        provider (keyword (str "researcher-code-reply-" (random-uuid)))
        server (com.sun.net.httpserver.HttpServer/create (java.net.InetSocketAddress. "127.0.0.1" 0) 0)]
    (.createContext server "/v1/chat/completions"
      (reify com.sun.net.httpserver.HttpHandler
        (handle [_ exchange]
          (try
            (let [body (json/parse-string (slurp (.getRequestBody exchange)) true)
                  code (or (first @remaining) "(final! {:answer \"done\"})")
                  _ (swap! requests conj body)
                  _ (swap! remaining rest)
                  content (if (= :strict (wire-mode body)) (strict-reply code) (marker-reply code))
                  bytes (.getBytes (json/generate-string (reply content)) "UTF-8")]
              (.add (.getResponseHeaders exchange) "Content-Type" "application/json")
              (.sendResponseHeaders exchange 200 (alength bytes))
              (with-open [out (.getResponseBody exchange)] (.write out bytes)))
            (finally (.close exchange))))))
    (.start server)
    (try
      (llm/register-provider! provider {:provider :openrouter :model "controlled/model"
                                        :config {:api-key "synthetic-not-sent" :timeout 30000
                                                 :api-base (str "http://127.0.0.1:" (.getPort (.getAddress server)) "/v1")}})
      (f provider requests)
      (finally (.stop server 0)))))

(def ^:private valid-tree-code
  (str "(emit-tree! (quote [:sequence "
       "[:code {:fn (fn [_] {:answer \"from the tree\"}) :reads [] :writes [:answer]}] "
       "[:final {:keys [:answer]}]]))"))

(defn- run-durable
  "Run a checkpointed researcher through the public workflow entry, answering
   with the scripted code strings. Returns the result, the execution family and
   the parsed requests."
  [codes]
  (with-loopback-provider codes
    (fn [provider requests]
      (h/with-async-test-context
        [ctx {:event-store-conn {:type :sqlite
                                 :database-file (str "/tmp/researcher-code-reply-" (random-uuid) ".db")
                                 :maximum-pool-size 2}
              :context {:llm-provider provider}}]
        (let [built (orc/build-workflow! ctx
                      (orc/workflow (str "researcher-code-reply-" (random-uuid))
                        (orc/blackboard {:question :string :answer :string})
                        (orc/repl-researcher "research" :model "controlled/model"
                          :reads [:question] :writes [:answer]
                          :options {:max-retries 0 :timeout-ms 30000}
                          :instruction "Answer the question."
                          :max-iterations 3
                          :rlm {:recursive? true :checkpointed? true})))
              root (random-uuid)
              _ (orc/execute ctx built {:question "q"} :tick-id root :timeout-ms 60000 :max-ticks 4 :llm-call-budget 6)]
          {:result (orc/get-execution-result ctx root)
           :family (orc/get-execution-family ctx root)
           :requests @requests})))))

(deftest a-marker-reply-with-a-valid-tree-parses-executes-and-finalises
  (let [{:keys [result requests]} (run-durable [valid-tree-code "(final! {:answer (get-var :answer)})"])]
    (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
    (is (= "from the tree" (get-in result [:outputs :answer])) (pr-str (:outputs result)))
    (is (= [:marker] (distinct (map wire-mode requests))))))

(def ^:private extra-brace-code
  (str "(emit-tree! (quote [:sequence\n"
       "  [:code {:fn (fn [_] {:answer \"x\"}) :reads [] :writes [:answer]}]\n"
       "  [:final {:keys [:answer]}}]))"))

(defn- has?
  "A boolean, so a failure prints the sought text and not the whole request."
  [text sought] (str/includes? text sought))

(defn- feedback-request
  "The text of the second model request: what the model sees after its first
   reply failed."
  [first-code]
  (let [{:keys [requests]} (run-researcher researcher-node [first-code "(final! {:answer \"done\"})"])]
    (request-text (second requests))))

(deftest an-extra-closing-brace-gets-precise-reader-feedback
  (register!)
  (let [text (feedback-request extra-brace-code)]
    (testing "the harness: the failed code and the reader's own message reached the model"
      (is (has? text "Unmatched delimiter")))
    (testing "the unexpected character, by line, column and character offset"
      (is (has? text "Unexpected `}` at line 3, column 28 (character offset "))
      (is (has? text (str "(character offset " (inc (str/index-of extra-brace-code "}}]))")) ")"))
          "the offset counts characters from the start of the code, zero-based"))
    (testing "the delimiter the reader expected, and the form it closes"
      (is (has? text "expected `]` to close the `[` opened at line 3, column 3")))
    (testing "the open delimiters, outermost first, with their positions"
      (is (has? text "`(` at 1:1, `(` at 1:13, `[` at 1:20, `[` at 3:3")))
    (testing "the closing sequence the code before that character needs"
      (is (has? text "needs this closing sequence: `]]))`")))))

(def ^:private stray-word-code
  (str "(emit-tree! (quote [:sequence\n"
       "  [:code {:fn (fn [_] {:answer \"x\"}) :reads [] :writes [:answer]}]\n"
       "  [:final {:keys [:answer]}]Slice]))"))

(deftest a-stray-word-in-a-tree-gets-invalid-tree-feedback
  (register!)
  (let [text (feedback-request stray-word-code)]
    (testing "the harness: the failed code reached the model, which read cleanly"
      (is (has? text "Slice]))"))
      (is (not (has? text "Reader feedback"))))
    (testing "the path, the offending value, its type and its position"
      (is (has? text "Tree feedback"))
      (is (has? text "Invalid emitted tree at [3]: expected a node vector"))
      (is (has? text "The offending value is `Slice` (type clojure.lang.Symbol), at line 3, column 29.")))))

(deftest a-rejected-node-is-reported-with-its-own-location
  (let [code "(emit-tree! (quote [:sequence\n  [:bogus {:a 1}]]))"
        out (logic/build-iteration-history
             [{:iteration-index 0 :status :failure :code code :error-class "clojure.lang.ExceptionInfo"
               :error-excerpt "Unknown node type: :bogus" :variable-delta {}}])]
    (is (has? out "Unknown node type: :bogus; Invalid emitted tree at [1]: expected a recognized node tag"))
    (is (has? out "The offending value is `[:bogus {:a 1}]` (type clojure.lang.PersistentVector), at line 2, column 3."))))

(def ^:private valid-code-with-brackets-in-strings
  (str "(let [note \"(e.g., a bracket ] or a brace } inside a string\"] ;; a ) in a comment\n"
       "  (emit-tree! (quote [:sequence\n"
       "    [:llm {:instruction \"Summarise (e.g., the key points) of [the text]\" :reads [:question] :writes [:answer]}]\n"
       "    [:final {:keys [:answer]}]])))"))

(deftest valid-code-with-brackets-in-strings-gets-no-false-feedback
  (testing "the code reads and its tree is valid, so a failure elsewhere adds no reader or tree feedback"
    (doseq [entry [{:iteration-index 0 :status :failure :code valid-code-with-brackets-in-strings
                    :error-class "clojure.lang.ExceptionInfo" :error-excerpt "Could not resolve symbol: x"
                    :variable-delta {}}
                   {:code valid-code-with-brackets-in-strings :error "Could not resolve symbol: x"
                    :result nil :vars-created []}]]
      (let [out (logic/build-iteration-history [entry])]
        (is (has? out "Could not resolve symbol: x"))
        (is (not (has? out "Reader feedback")))
        (is (not (has? out "Tree feedback")))))))

(deftest an-iteration-without-an-error-gets-no-feedback
  (let [out (logic/build-iteration-history
             [{:iteration-index 0 :status :success :code "(foo [1 2}" :variable-delta {}}])]
    (is (not (has? out "Reader feedback")))))

(deftest the-durable-iteration-record-keeps-its-shape-and-bound
  (let [{:keys [family requests]} (run-durable [extra-brace-code "(final! {:answer \"done\"})"])
        iterations (mapcat #(get-in % [:outputs :iterations]) (filter #(= :repl-researcher (:node-type %)) family))
        failed (first (filter #(= :failure (:status %)) iterations))]
    (is (some? failed) "the corrupt reply produced a failed durable record")
    (testing "the record's keys are the ones it has always had; no feedback or error data is stored"
      (is (= #{:attempt-ordinal :code :completed-at :duration-ms :emitted-tree-recorded? :error-class
               :error-excerpt :generated-code-recorded? :iteration-index :reasoning :started-at :status
               :stdout-profile :variable-delta}
             (set (keys failed)))))
    (testing "the code is stored verbatim and the error excerpt keeps its bound"
      (is (= extra-brace-code (:code failed)))
      (is (<= (count (:error-excerpt failed)) logic/error-excerpt-max-chars))
      (is (not (has? (:error-excerpt failed) "Reader feedback"))))
    (testing "the feedback reached the model's next request all the same"
      (is (has? (request-text (second requests)) "Reader feedback")))))

(defn- resume-across-the-mode-change
  "Run a checkpointed researcher whose first iteration is recorded before the
   request-mode preference existed, stop the process at the researcher's second
   dispatch, then resume it with the preference in force. Returns the wire modes
   of the requests the provider saw and the terminal result."
  [node-extra]
  (with-loopback-provider [valid-tree-code "(final! {:answer (get-var :answer)})"]
    (fn [provider requests]
      (let [store {:type :sqlite :database-file (str "/tmp/researcher-code-reply-" (random-uuid) ".db")
                   :maximum-pool-size 2}
            context {:llm-provider provider}
            tick (random-uuid) held (promise) dispatches (atom 0)
            original processors/execute-repl-researcher-node
            ctx (h/create-async-test-context {:event-store-conn store :context context})
            sheet (orc/build-workflow! ctx
                    (orc/workflow (str "researcher-resume-" (random-uuid))
                      (orc/blackboard {:question :string :answer :string})
                      (apply orc/repl-researcher "research" :model "controlled/model"
                             :reads [:question] :writes [:answer]
                             :options {:max-retries 0 :timeout-ms 30000}
                             :instruction "Answer the question."
                             :max-iterations 3
                             :rlm {:recursive? true :checkpointed? true}
                             node-extra)))
            fresh (atom nil)]
        (try
          (with-redefs [processors/execute-repl-researcher-node
                        (fn [c] (if (= 2 (swap! dispatches inc))
                                  (do (deliver held (:event c)) nil)
                                  (original c)))]
            (with-redefs [processors/researcher-code-reply-request-options {}]
              (h/run-and-apply! ctx {:command/id (random-uuid) :command/timestamp (time/now)
                                     :command/name :sheet/tick-tree :sheet-id sheet :tick-id tick
                                     :inputs {:question "q"} :options {:timeout-ms 60000 :llm-call-budget 6}})
              (when (= ::timeout (deref held 30000 ::timeout))
                (throw (ex-info "second dispatch not reached" {}))))
            (h/stop-async-context ctx)
            (let [clock (.plusSeconds (java.time.Instant/now) 3600)
                  ctx2 (h/create-async-test-context {:event-store-conn store :context context})]
              (reset! fresh ctx2)
              (orc/resume-in-progress! (assoc ctx2 :orc/clock-fn (constantly clock)))
              (is (true? (h/settle-until! #(some? (service-commands/durable-terminal-result ctx2 tick)) :timeout-ms 30000)))
              {:modes (mapv wire-mode @requests)
               :result (service-commands/durable-terminal-result ctx2 tick)}))
          (finally (when-let [c @fresh] (h/stop-async-context c))))))))

(deftest a-run-recorded-before-the-mode-change-resumes-and-finishes
  (testing "without fallback models there is no retained plan: the call made after the change is marker"
    (let [{:keys [modes result]} (resume-across-the-mode-change [])]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (= [:strict :marker] modes))))
  (testing "with fallback models the run's retained plan keeps the mode it was recorded in"
    (let [{:keys [modes result]} (resume-across-the-mode-change [:fallback-models [{:model "controlled/backup"}]])]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (= [:strict :strict] modes)))))

(def ^:private identity-call
  {:tick-id (random-uuid) :node-id (random-uuid) :iteration-index 1 :provider :p :model "m"
   :module {:instructions "i"} :inputs {:task "t"}})

(deftest the-request-mode-preference-is-not-part-of-a-calls-identity
  (let [options {:validate? false :orc/default-request-mode :marker :output-mode :json-schema}]
    (testing "the identity of a provider call covers what is sent, so a preference that sends nothing does not change it"
      (is (= (logic/provider-logical-action-identity (assoc identity-call :options options))
             (logic/provider-logical-action-identity
              (assoc identity-call :options (assoc options :orc/preferred-request-mode :marker))))))
    (testing "a mode that is sent still does"
      (is (not= (logic/provider-logical-action-identity (assoc identity-call :options options))
                (logic/provider-logical-action-identity
                 (assoc identity-call :options (assoc options :output-mode :marker))))))))

(deftest the-model-configuration-identity-leaves-the-preference-out-too
  (let [candidate {:provider :p :model "m" :options {:output-mode :json-schema :max-retries 0}}
        with-preference (assoc-in candidate [:options :orc/preferred-request-mode] :marker)]
    (is (= (logic/configuration-id [candidate] :temporary-transport)
           (logic/configuration-id [with-preference] :temporary-transport)))))

(defn- feedback-for [code error]
  (logic/build-iteration-history
   [{:iteration-index 0 :status :failure :code code :error-class "clojure.lang.ExceptionInfo"
     :error-excerpt error :variable-delta {}}]))

(deftest a-stray-top-level-closer-names-no-delimiter-to-match
  (let [out (feedback-for "(foo 1))" "Unmatched delimiter: )")]
    (is (has? out "Unexpected `)` at line 1, column 8 (character offset 7). No delimiter is open there, so the character is extra."))
    (is (has? out "No delimiter is open before that point."))
    (is (not (has? out "expected `` to close")))
    (is (not (has? out "closing sequence")))))

(deftest an-odd-map-literal-reports-where-the-reader-stopped
  (let [out (feedback-for "(foo {:a})" "The map literal starting with :a contains 1 form(s)")]
    (is (has? out "The reader stopped at `{` at line 1, column 6 (character offset 5)."))
    (is (has? out "Open delimiters before that point, outermost first: `(` at 1:1"))
    (is (not (has? out "Unexpected `{`")))))
