(ns ai.obney.orc.ontology.cc28-failure-visibility-test
  "CC-28 — consolidation failure visibility (contract ClaimConsolidation,
   specs: orc-cc-sio 926f2bef).

   @invariant FailureIsVisible — a reflection call that fails (provider
   rejection, timeout, exhausted retries, unparseable output, caller
   interruption) leaves a durable failure record carrying the target, the
   reason class, and the attempt count. Asserted on the STORE, never on a
   return value. Every terminal exercised HERE is an evidenced one; the
   evidence-free caller-interruption class is pinned by
   sio4b-caller-interrupted-test.

   @invariant FailuresConsumeBudget — the hourly consolidation budget
   counts failed attempts alongside successes; a target whose every
   attempt dies must not retry unthrottled, and the budget read cannot
   report a dying target as idle.

   Motivating incident: a target taking 23.4% of all consolidation
   requests had its prompt rejected outright (1,571,414 tokens vs
   1,048,576), 0/3 after four retries each, leaving NO event —
   indistinguishable from health.

   The reflection LLM is STUBBED to fail deterministically. ONE terminal
   failure event per attempt-set — :attempts carries the count, never
   per-attempt events."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.commands :as commands]
            [clojure.test :refer [deftest is]]
            [hato.client :as http]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.file-store.interface.protocol :as files]
            [ai.obney.orc.orc-service.test-helpers :as orc-helpers]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/cc28-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        base-ctx {:event-store event-store :cache cache :tenant-id (random-uuid)
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                        :handler-fn handler-fn :context base-ctx})))
                              {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [es (:event-store ctx)] (es/stop es))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)] (try ~@body (finally (stop-context ~sym)))))

(defn- failure-events [ctx]
  (into [] (es/read (:event-store ctx)
                    {:types #{:living-description/consolidation-failed}
                     :tenant-id (:tenant-id ctx)})))

(def ^:private provider-rejection-message
  "prompt is too long: 1571414 tokens > 1048576 maximum")

(defmacro with-throwing-reflection
  "Stub the reflection LLM to THROW on every attempt."
  [msg & body]
  `(with-redefs [llm/predict (fn [& _#] (throw (ex-info ~msg {})))]
     ~@body))

(deftest a-thrown-reflection-leaves-a-durable-failure-event-on-the-claim-path
  (with-test-ctx [ctx]
    (let [target (random-uuid)]
      (with-throwing-reflection provider-rejection-message
        (processors/consolidate! ctx :tree-class target))
      (let [evs (failure-events ctx)
            ev (first evs)]
        (is (= 1 (count evs))
            "ONE terminal failure event per attempt-set — never per-attempt;
             'never answered' becomes a recorded fact instead of silence")
        (is (= :tree-class (:granularity ev)) "the target's granularity is carried")
        (is (= target (:target-identifier ev)) "the target's identity is carried")
        (is (= :provider-rejected (:reason ev))
            "an outright prompt rejection is classified as :provider-rejected —
             a different fact from 'produced no trustworthy knowledge'")
        (is (= 4 (:attempts ev))
            ":attempts carries the whole attempt-set — the reflection's
             :max-retries 3 budget means 4 provider attempts were consumed")))))

(deftest a-thrown-reflection-leaves-a-durable-failure-event-on-the-body-path
  (with-test-ctx [ctx]
    (with-throwing-reflection "connection reset by peer"
      (processors/consolidate! ctx :node-type :llm))
    (let [evs (failure-events ctx)
          ev (first evs)]
      (is (= 1 (count evs))
          "the legacy body path records its death exactly as the claim path does")
      (is (= :node-type (:granularity ev)))
      (is (= :llm (:target-identifier ev))
          "a node-type target's KEYWORD identity survives into the record")
      (is (= :retries-exhausted (:reason ev))
          "a transient-looking error that dies anyway is :retries-exhausted")
      (is (= 4 (:attempts ev))))))

(deftest failures-consume-the-hourly-budget-and-throttle-a-dying-target
  (with-test-ctx [ctx]
    (let [target (random-uuid)
          calls (atom 0)]
      (cp/process-command
        (assoc ctx :command
               {:command/name :living-description/set-consolidation-budget
                :command/id (random-uuid) :command/timestamp (time/now)
                :target-type :tree-class :budget 2}))
      (with-redefs [llm/predict (fn [& _]
                                  (swap! calls inc)
                                  (throw (ex-info provider-rejection-message {})))]
        (processors/consolidate! ctx :tree-class target)
        (processors/consolidate! ctx :tree-class target)
        (is (= 2 (ontology/get-recent-consolidation-count ctx :tree-class))
            "the budget read counts the failed attempt-sets — a dying target
             cannot be reported as idle")
        (let [calls-after-two @calls]
          (processors/consolidate! ctx :tree-class target)
          (is (= calls-after-two @calls)
              "the third consolidation is THROTTLED: budget exhausted by the
               failures, so no further LLM attempt fires until the hour rolls")))
      (is (= 2 (count (failure-events ctx)))
          "exactly one failure event per EXECUTED attempt-set; the throttled
           request adds none — a skip is not a failure"))))

(deftest a-failure-recorded-before-any-success-still-folds-and-counts
  (with-test-ctx [ctx]
    (let [target (random-uuid)]
      (with-throwing-reflection provider-rejection-message
        (processors/consolidate! ctx :tree-class target))
      (is (= 1 (ontology/get-recent-consolidation-count ctx :tree-class))
          "a store whose FIRST consolidation fact is a failure produces a
           well-formed budget count — no empty-state blowup, no misclassification")
      (is (nil? (ontology/get-description ctx :tree-class target))
          "and the failure wrote no description — 'never answered' stays a
           distinct fact from knowledge"))))

(def ^:private refusal-messages
  ["LLM provider call failed [invalid-request] (HTTP 400): Schemas contains too many parameters with union types (20 parameters with type arrays or anyOf). Reduce the number of nullable or union-typed parameters (limit: 16 parameters with unions). To proceed, use a model that accepts this reply contract, or set :output-mode :marker for this node or provider."
   "LLM provider call failed [model-not-found] (HTTP 404): this model has no endpoint that supports the requested parameters (No endpoints found that can handle the requested parameters). To proceed, use a model that accepts this reply contract, or set :output-mode :marker for this node or provider."])

(deftest a-permanent-provider-refusal-is-provider-rejected-with-the-one-attempt-made
  (doseq [transport [{:type :litellm/invalid-request :http-status 400}
                     {:type :litellm/model-not-found :http-status 404}
                     {:type :litellm/authentication-error :http-status 401}
                     {:type :litellm/authorization-error :http-status 403}
                     {:type :litellm/quota-exceeded :http-status 429}
                     {:type :litellm/content-filter}]
          error refusal-messages]
    (is (= {:reason :provider-rejected :attempts 1}
           (logic/classify-reflection-failure
            {:status :failure :failure-kind :transport-failure :error error
             :provider-evidence {:transport transport}}))
        (pr-str transport))))

(deftest the-transport-evidence-decides-never-the-message
  (let [full (inc @#'logic/reflection-max-retries)]
    (doseq [transport [{:type :litellm/server-error :http-status 503}
                       {:type :litellm/rate-limit :http-status 429}
                       {:type :litellm/timeout}
                       {:type :litellm/connection-error}]
            error refusal-messages]
      (is (= {:reason :retries-exhausted :attempts full}
             (logic/classify-reflection-failure
              {:status :failure :failure-kind :transport-failure :error error
               :provider-evidence {:transport transport}}))
          "a temporary failure was retried, so the message wording cannot make it a refusal"))
    (doseq [error refusal-messages]
      (is (= {:reason :retries-exhausted :attempts full}
             (logic/classify-reflection-failure
              {:status :failure :failure-kind :transport-failure :error error}))
          "without transport evidence the reason text does not move the class"))))

(deftest a-failed-reflection-terminal-carries-the-failed-nodes-provider-evidence
  (orc-helpers/with-async-test-context [ctx {:processor-namespaces #{}}]
    (let [tid #uuid "00000000-0000-0000-0000-000000000001"
          sid (random-uuid)
          evidence {:provider "test" :transport {:type :litellm/invalid-request :http-status 400}}
          other {:provider "test" :transport {:type :litellm/timeout}}
          completion (fn [tick-id status cause]
                       (es/->event {:type :sheet/node-execution-completed :tags #{[:tick tid]}
                                    :body (cond-> {:tick-id tick-id :sheet-id sid :node-id (random-uuid)
                                                   :status status}
                                            cause (assoc :failure-kind :transport-failure
                                                         :provider-evidence cause))}))
          history [(completion tid :failure other)
                   (completion tid :failure evidence)
                   (completion tid :success nil)
                   (completion tid :failure nil)
                   (completion (random-uuid) :failure other)]
          appended (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events history})
          _ (is (not (orc-helpers/is-anomaly? appended)) (pr-str appended))
          fetched (atom [])
          read! es/read
          terminal (with-redefs [orc/execute (fn [& _] {:status :failure :error "refused" :trace-id tid})
                                 es/read (fn [store q]
                                           (is (= #{[:tick tid]} (:tags q)))
                                           (eduction (map #(do (swap! fetched conj (:tick-id %)) %))
                                                     (read! store q)))]
                     (logic/execute-reflection ctx sid {}))]
      (is (= evidence (:provider-evidence terminal)))
      (is (= 4 (count @fetched)) "Stop at the latest owned refusal")
      (is (= {:reason :provider-rejected :attempts 1}
             (logic/classify-reflection-failure terminal))))))

(deftest a-refusal-does-not-depend-on-a-saved-input-file
  (llm/register-provider! :cc28-files {:provider :openrouter :model "controlled/model"
                                       :config {:api-key "synthetic-api-key-not-sent"}})
  (let [requests (atom 0)
        objects (atom {})
        reads (atom [])
        caller (Thread/currentThread)
        store (reify files/FileStore
                (start [this] this)
                (stop [this] this)
                (put-file [_ {:keys [file-id file-contents]}]
                  (swap! objects assoc file-id file-contents)
                  {})
                (get-file [_ {:keys [file-id]}]
                  (when (= caller (Thread/currentThread)) (swap! reads conj file-id))
                  (get @objects file-id))
                (locate-file [_ {:keys [file-id]}] {:file-id file-id}))]
    (try
      (with-redefs [http/post (fn [_ _]
                                (swap! requests inc)
                                (future {:status 400 :body "{\"error\":{\"message\":\"refused\"}}"}))]
        (orc-helpers/with-async-test-context
          [ctx {:context {:llm-provider :cc28-files :tenant-id (random-uuid)
                          :orc/value-storage {:type :file-store} :orc/file-store store}}]
          (let [sid (orc/build-workflow! ctx
                      (orc/workflow "refused-with-external-input" (orc/blackboard {:q :string :a :string})
                        (orc/llm "answer" :model "controlled/model" :instruction "Answer."
                          :reads [:q] :writes [:a]
                          :options {:max-retries @#'logic/reflection-max-retries :retry-delay-ms 1})))
                run (orc/execute ctx sid {:q "hi"})
                tid (:trace-id run)
                _ (is (orc-helpers/settle-until! #(orc-helpers/trace-stored? ctx tid)))
                events (orc-helpers/read-tick-events ctx tid)
                key (some #(get-in % [:value-reference :file-id]) events)
                read! es/read
                queries (atom [])]
            (is (= :failure (:status run)))
            (is (= 1 @requests))
            (is (some :provider-evidence events))
            (is (contains? @objects key))
            (swap! objects dissoc key)
            (reset! reads [])
            (is (not (contains? @objects key)) "Replay the refusal after the input file is gone")
            (let [result (with-redefs [orc/execute (fn [& _] run)
                                       es/read (fn [db q]
                                                 (when (= caller (Thread/currentThread))
                                                   (swap! queries conj q))
                                                 (read! db q))]
                           (logic/execute-reflection ctx sid {:q "hi"}))]
              (is (= {:reason :provider-rejected :attempts 1}
                     (logic/classify-reflection-failure result)))
              (is (empty? @reads))
              (is (= [{:tenant-id (:tenant-id ctx) :tags #{[:tick tid]}
                       :types #{:sheet/node-execution-completed} :reverse? true}] @queries))
              (is (= 1 @requests))))))
      (finally (litellm.router/unregister! :cc28-files)))))

(deftest a-real-refused-reflection-call-is-sent-once-and-recorded-with-the-one-attempt
  (llm/register-provider! :cc28-refusal {:provider :openrouter :model "controlled/model"
                                         :config {:api-key "synthetic-api-key-not-sent"}})
  (let [requests (atom 0)]
    (try
      (with-redefs [http/post (fn [_ _]
                                (swap! requests inc)
                                (future {:status 400 :body "{\"error\":{\"message\":\"refused\"}}"}))]
        (orc-helpers/with-async-test-context
          [ctx {:context {:llm-provider :cc28-refusal :tenant-id (random-uuid)}}]
          (let [sheet-id (orc/build-workflow! ctx
                           (orc/workflow "refusal" (orc/blackboard {:q :string :a :string})
                             (orc/llm "a" :model "controlled/model" :instruction "Answer."
                               :reads [:q] :writes [:a]
                               :options {:max-retries @#'logic/reflection-max-retries
                                         :retry-delay-ms 1})))
                terminal (logic/execute-reflection ctx sheet-id {:q "hi"})]
            (is (= 1 @requests))
            (is (= {:reason :provider-rejected :attempts 1}
                   (logic/classify-reflection-failure terminal))))))
      (finally (litellm.router/unregister! :cc28-refusal)))))

(deftest structured-failure-kinds-classify-exactly
  (let [c logic/classify-reflection-failure
        full (inc @#'logic/reflection-max-retries)]
    (is (= {:reason :unparseable :attempts full}
           (c {:status :failure :error "irrelevant text" :failure-kind :tool-call-parsing-failed}))
        "parse failure: the provider ANSWERED; the kind, not the string, decides")
    (is (= {:reason :unparseable :attempts full}
           (c {:status :failure :error "x" :failure-kind :missing-forced-tool-call})))
    (is (= {:reason :unparseable :attempts full}
           (c {:status :failure :error "x" :failure-kind :schema-validation-failed})))
    (is (= {:reason :unparseable :attempts full}
           (c {:status :failure :error "x" :failure-kind :reply-truncated}))
        "a reply cut off at the length limit was unparseable before :reply-truncated existed")
    (is (= {:reason :provider-rejected :attempts full}
           (c {:status :failure :error "x" :failure-kind :empty-provider-response})))
    (is (= {:reason :provider-rejected :attempts full}
           (c {:status :failure :failure-kind :transport-failure
               :error "prompt is too long: 1571414 tokens > 1048576 maximum"}))
        "transport failures keep the string check: a context-length rejection
         travels as an HTTP error")
    (is (= {:reason :retries-exhausted :attempts full}
           (c {:status :failure :failure-kind :transport-failure :error "connection reset"})))
    (is (= {:reason :retries-exhausted :attempts full}
           (c {:status :failure :error "x" :failure-kind :some-future-kind}))
        "an unknown kind maps to the honest superclass, never a minted class")
    (is (= {:reason :retries-exhausted :attempts full}
           (c {:status :failure :error "connection reset by peer"}))
        "legacy string-only shapes classify exactly as before the refit")
    (is (= {:reason :timeout :attempts 1}
           (c {:status :timeout :failure-kind :transport-failure}))
        "a deadline :status wins over any kind — the executor's own terminal")))

(deftest execute-reflection-carries-structured-ex-data
  (let [execute-reflection @#'logic/execute-reflection
        terminal (with-redefs [ai.obney.orc.orc-service.interface/execute
                               (fn [& _]
                                 (throw (ex-info "Tool call arguments could not be decoded"
                                                 {:failure-kind :tool-call-parsing-failed
                                                  :provider-evidence {:tool-call-present? true
                                                                      :finish-reason "stop"}})))]
                   (execute-reflection {} (random-uuid) {}))]
    (is (= :failure (:status terminal)))
    (is (= :tool-call-parsing-failed (:failure-kind terminal))
        "the structured kind survives the catch")
    (is (= {:tool-call-present? true :finish-reason "stop"}
           (:provider-evidence terminal))
        "the provider evidence survives the catch")
    (is (= {:reason :unparseable :attempts (inc @#'logic/reflection-max-retries)}
           (logic/classify-reflection-failure terminal))
        "and the classifier reads the kind, not the message string")))
