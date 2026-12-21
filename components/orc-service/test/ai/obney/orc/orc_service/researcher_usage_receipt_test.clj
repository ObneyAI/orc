(ns ai.obney.orc.orc-service.researcher-usage-receipt-test
  "RICH-PROVIDER-USAGE: loopback HTTP/SIO, real Grain/SQLite; no hosted models."
  (:require [clojure.test :refer [deftest is testing]]
            [cheshire.core :as json]
            [litellm.router :as router]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.ordinary-transport-failure-e2e-test :as http])
  (:import [com.sun.net.httpserver HttpServer HttpHandler]
           [java.net InetSocketAddress]
           [java.nio.file Files]
           [java.util.concurrent Executors]))

(def wire-usage {:prompt_tokens 8 :completion_tokens 5 :total_tokens 13 :cost 0.125
                 :prompt_tokens_details {:cached_tokens 0 :opaque nil}
                 :completion_tokens_details {:reasoning_tokens 3}
                 :cost_details {:upstream_inference_cost 0.125} :is_byok false})
(def numeric-usage {:prompt-tokens 8 :completion-tokens 5 :total-tokens 13 :cost 0.125})
(def rich-usage (assoc numeric-usage
                 :prompt-tokens-details (:prompt_tokens_details wire-usage)
                 :completion-tokens-details (:completion_tokens_details wire-usage)
                 :cost-details (:cost_details wire-usage) :is-byok false))
(def proofs (atom []))
(defn response-for [body n]
  {:id (str "usage-fixture-" n) :model (:model body)
   :choices [{:index 0 :finish_reason "stop"
              :message {:role "assistant"
                        :content (json/generate-string
                                   {:reasoning "Exercise accounting through two actual turns."
                                    :code (if (odd? n) "(store! :memo \"retained\")"
                                              "(final! {:summary \"retained\"})")})}}]
   :usage wire-usage})
(defn start-server! []
  (let [requests (atom []) errors (atom []) executor (Executors/newFixedThreadPool 2)
        server (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)]
    (.setExecutor server executor)
    (.createContext server "/chat/completions"
      (reify HttpHandler
        (handle [_ exchange]
          (try
            (let [body (json/parse-string (slurp (.getRequestBody exchange)) true)
                  n (count (swap! requests conj body))
                  response (response-for body n)]
              (http/reply! exchange 200 "application/json" (json/generate-string response)))
            (catch Throwable e (swap! errors conj (ex-message e))
              (try (http/reply! exchange 500 "text/plain" "fixture failure") (catch Throwable _)))
            (finally (.close exchange))))))
    (.start server)
    {:server server :executor executor :requests requests :errors errors
     :url (str "http://127.0.0.1:" (.getPort (.getAddress server)))}))

(defn with-sqlite [provider f]
  (let [dir (str (Files/createTempDirectory "orc-usage-receipt-" (make-array java.nio.file.attribute.FileAttribute 0)))]
    (h/with-async-test-context [ctx {:event-store-conn {:type :sqlite :database-file (str dir "/events.sqlite") :maximum-pool-size 2}
                                    :context {:tenant-id (random-uuid) :auth-claims {} :llm-provider provider}}]
      (f ctx dir))))

(defn execute! [ctx rlm]
  (let [sheet (orc/build-workflow! ctx
                (orc/workflow (str "rich-usage-" (random-uuid))
                  (orc/blackboard {:summary [:string {:description "Retained fixture summary."}]})
                  (orc/repl-researcher "researcher" :instruction "Store the fixture intermediate, then return it."
                    :writes [:summary] :max-iterations 3 :fallback-models []
                    :options {:output-mode :json-schema :max-retries 0 :max-tokens 4096}
                    :rlm (merge {:timeouts {:provider-ms 15000 :iteration-ms 30000 :campaign-ms 60000}} rlm))))
        result (orc/execute ctx sheet {} :timeout-ms 60000 :max-ticks 1 :llm-call-budget 3)
        events (h/read-all-events ctx)
        node (first (filter #(= :repl-researcher (:type %)) (orc/get-nodes-for-sheet ctx sheet)))]
    {:result result :events events
     :records (rm/get-researcher-iteration-records ctx sheet (:trace-id result) (:id node))
     :family (orc/get-execution-family ctx (:trace-id result))}))

(deftest rich-provider-usage-crosses-the-public-researcher-boundary
  (let [server (start-server!) provider (keyword (str "usage-" (random-uuid)))]
    (try
      (llm/register-provider! provider {:provider :openrouter :model "fixture/usage"
                                       :config {:api-base (:url server) :api-key "FIXTURE-NOT-A-CREDENTIAL" :timeout 15000}})
      (with-sqlite provider
        (fn [ctx dir]
          (let [{:keys [result events records] :as proof} (execute! ctx {:checkpointed? true})
                receipts (filterv #(and (= :sheet/model-request-recorded (:event/type %))
                                         (= :completed (get-in % [:request :phase]))) events)
                outcomes (mapv #(get-in % [:request :outcome]) receipts)
                candidates (filterv #(= :sheet/model-candidate-recorded (:event/type %)) events)]
            (swap! proofs conj (assoc proof :directory dir :requests @(:requests server)))
            (is (empty? @(:errors server)))
            (is (= :success (:status result)))
            (is (= "retained" (get-in result [:outputs :summary])))
            (is (= 2 (count @(:requests server))))
            (is (= 2 (count receipts)))
            (is (= [numeric-usage numeric-usage] (mapv :usage outcomes)))
            (is (= [rich-usage rich-usage] (mapv #(get-in % [:result :provider-observations :usage]) outcomes)))
            (is (= [numeric-usage numeric-usage] (mapv #(get-in % [:entry :outcome :usage]) candidates)))
            (is (= {:prompt-tokens 16 :completion-tokens 10 :total-tokens 26}
                   (select-keys (:usage result) [:prompt-tokens :completion-tokens :total-tokens])))
            (is (= {:prompt-tokens 16 :completion-tokens 10 :total-tokens 26 :cost 0.25}
                   (:usage (last (filter #(= :sheet/node-execution-completed (:event/type %)) events)))))
            (is (= 2 (count records)))
            (is (every? #(every? number? (vals (:provider-usage %))) records))) ))
      (finally (router/unregister! provider) (http/stop-server! server)))))

(defn with-provider [f]
  (let [server (start-server!) provider (keyword (str "usage-" (random-uuid)))]
    (try
      (llm/register-provider! provider {:provider :openrouter :model "fixture/usage"
                                       :config {:api-base (:url server) :api-key "FIXTURE-NOT-A-CREDENTIAL" :timeout 15000}})
      (with-sqlite provider #(f %1 %2 server))
      (finally (router/unregister! provider) (http/stop-server! server)))))

(defn completed-requests [events]
  (mapv :request (filter #(and (= :sheet/model-request-recorded (:event/type %))
                               (= :completed (get-in % [:request :phase]))) events)))

(deftest absent-usage-is-not-a-reported-zero
  (with-redefs [wire-usage nil]
    (with-provider
      (fn [ctx dir server]
        (let [{:keys [result events] :as proof} (execute! ctx {:checkpointed? true})
              requests (completed-requests events)]
          (swap! proofs conj (assoc proof :directory dir :kind :nil-usage))
          (is (= :success (:status result)))
          (is (= 2 (count requests)))
          (is (every? #(nil? (get-in % [:outcome :usage])) requests))
          (is (every? #(nil? (get-in % [:outcome :result :usage])) requests))
          (is (= 2 (count @(:requests server)))))))))

(deftest invalid-task-output-retains-received-provider-observations
  (let [original response-for]
    (with-redefs [response-for (fn [body n] (assoc-in (original body n) [:choices 0 :message :content] "{"))]
      (with-provider
        (fn [ctx dir server]
          (let [{:keys [result events] :as proof} (execute! ctx {:checkpointed? true})
                requests (completed-requests events)
                outcome (:outcome (first requests))]
            (swap! proofs conj (assoc proof :directory dir :kind :invalid-output))
            (is (= :failure (:status result)))
            (is (= 1 (count @(:requests server))))
            (is (= 1 (count requests)))
            (is (= :failure (:status outcome)))
            (is (= numeric-usage (:usage outcome)))
            (is (= rich-usage (get-in outcome [:provider-observations :usage])))
            (is (= rich-usage (get-in outcome [:provider-evidence :usage])))
            (is (not (clojure.string/includes? (str (:error result)) "Completion rejected")))))))))

(deftest schema-refused-receipt-records-a-typed-public-failure
  (let [original processors/callbacks]
    (with-redefs [processors/callbacks
                  (fn [& args]
                    (let [cb (apply original args) record! (:record-request! cb)]
                      (assoc cb :record-request!
                             (fn [request]
                               (record! (cond-> request (= :completed (:phase request))
                                          (assoc :request-id "invalid-uuid")))))))]
      (with-provider
        (fn [ctx dir server]
          (let [{:keys [result events family] :as proof} (execute! ctx {:checkpointed? true})
                completion (last (filter #(= :sheet/node-execution-completed (:event/type %)) events))]
            (swap! proofs conj (assoc proof :directory dir :kind :schema-refusal))
            (is (= 1 (count @(:requests server))))
            (is (= :failure (:status result)))
            (is (empty? (completed-requests events)))
            (is (= :observation-persistence-failed (:failure-kind completion)))
            (is (= "Model request receipt could not be persisted" (:error completion)))
            (is (not (clojure.string/includes? (str (:error result)) "Completion rejected")))
            (is (= :failure (:status (first family))))
            (is (= :observation-persistence-failed (get-in (first family) [:failure :kind])))))))))

(deftest accounting-projection-preserves-reported-coordinate-presence
  (is (nil? (logic/accounting-usage nil)))
  (is (= {} (logic/accounting-usage {})))
  (is (= {:cost 0} (logic/accounting-usage {:cost 0 :is-byok false})))
  (is (= {:prompt-tokens 0} (logic/accounting-usage {:prompt_tokens 0})))
  (is (= {} (logic/accounting-usage {:prompt-tokens nil :prompt_tokens 4})))
  (is (= {} (logic/accounting-usage {:total-tokens "4"}))))

(deftest optout-and-terminal-modes-use-the-same-numeric-receipt-boundary
  (doseq [rlm [{:checkpointed? false} {:recursive? false}]]
    (testing (pr-str rlm)
      (with-provider
        (fn [ctx dir server]
          (let [{:keys [result events] :as proof} (execute! ctx rlm)
                requests (completed-requests events)]
            (swap! proofs conj (assoc proof :directory dir :kind rlm))
            (is (= :success (:status result)))
            (is (= 2 (count @(:requests server))))
            (is (= [numeric-usage numeric-usage] (mapv #(get-in % [:outcome :usage]) requests)))
            (is (= [rich-usage rich-usage] (mapv #(get-in % [:outcome :result :provider-observations :usage]) requests)))))))))

(defn- delivery-settled?
  "The result can arrive before the trace and the optional evaluator's
   checkpoint. Both belong to the original execution, before receipt replay."
  [{:keys [event-store tenant-id processors]} tick-id]
  (let [events (into [] (es/read event-store
                          {:tenant-id tenant-id
                           :types #{:sheet/node-execution-completed :sheet/execution-traced
                                    :grain/todo-processor-checkpoint}}))
        evaluator :evaluation/on-node-execution-completed
        completion-id (some #(when (and (= :sheet/node-execution-completed (:event/type %))
                                        (= tick-id (:tick-id %)))
                               (:event/id %)) events)]
    (and completion-id
         (some #(and (= :sheet/execution-traced (:event/type %))
                     (= tick-id (:trace-id %))) events)
         (or (not (contains? processors evaluator))
             (some #(and (= :grain/todo-processor-checkpoint (:event/type %))
                         (= evaluator (:processor/name %))
                         (= completion-id (:triggered-by %))) events)))))

(deftest retained-completed-receipt-incorporates-without-another-dispatch
  (with-provider
    (fn [ctx dir server]
      (let [{:keys [result] :as proof} (execute! ctx {:checkpointed? true})
            history (:query/result (h/run-query ctx {:query/name :sheet/model-candidate-history
                                                     :tick-id (:trace-id result)}))
            request-event (last (filter #(and (= :sheet/model-request-recorded (:event/type %))
                                               (= :completed (get-in % [:request :phase]))) history))
            request (:request request-event)
            retained (last (filter #(= :sheet/model-plan-retained (:event/type %)) history))
            candidates (get-in retained [:plan :candidates])
            _ (is (h/settle-until! #(delivery-settled? ctx (:trace-id result))))
            before-events (h/read-all-events ctx)
            before-http (count @(:requests server))
            replay-context {:prepared-prime-model-call {:replay-only? true :candidates candidates
                                                         :callbacks {:request-receipts [request]}}}
            replay (processors/predict {} (:provider request) {} {} {:with-metadata? true}
                                       replay-context :prime (:logical-action-id request-event))]
        (swap! proofs conj (assoc proof :directory dir :kind :receipt-incorporation :history history :replay replay))
        (is (= :success (:status result)))
        (is (some? request))
        (is (= 2 before-http (count @(:requests server))))
        (is (= before-events (h/read-all-events ctx)))
        (is (= (get-in request [:outcome :result :outputs]) (:outputs replay)))
        (is (= numeric-usage (:usage replay)))
        (is (= rich-usage (get-in replay [:provider-observations :usage])))))))
