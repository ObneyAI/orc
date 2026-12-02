(ns ai.obney.orc.ontology.consolidation-trigger-test
  "Tests for C-2a-3a: threshold-tracking processor + the
   :ontology/consolidation-requested event + on-demand command.

   This sub-slice ships ONLY the trigger plumbing — no LLM call, no
   :*-description-updated emission. The LLM reflection step lands in
   C-2a-3b; the anti-recency safeguards in C-2a-3c."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.commands :as commands]
            [clojure.test :refer [deftest testing is use-fixtures]]
            [ai.obney.orc.llm.interface :as llm]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

(defn- stub-predict-fixture [f]
  (with-redefs [llm/predict
                (fn [_provider _module _inputs _options]
                  {:outputs {:capabilities ["x"]
                             :strengths [{:trait "x" :good-when "x"
                                          :recommended-pattern "x"
                                          :confidence 1.0
                                          :evidence-count 1
                                          :first-observed-at "2026-06-08T00:00:00Z"
                                          :last-reinforced-at "2026-06-08T00:00:00Z"}]
                             :weaknesses []
                             :representative-uses ["x"]
                             :avoid-when []
                             :summary "trigger-test stub"}
                   :usage {:total-tokens 1}
                   :model "stub"})]
    (f)))

(use-fixtures :each stub-predict-fixture)

;; =============================================================================
;; Test context helpers
;; =============================================================================

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/c2a3a-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        tenant-id (random-uuid)
        base-ctx {:event-store event-store
                  :cache cache
                  :tenant-id tenant-id
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        processors (reduce-kv
                     (fn [acc proc-name {:keys [handler-fn topics]}]
                       (assoc acc proc-name
                              (tp/start {:event-pubsub ps :topics topics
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
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)]
     (try ~@body (finally (stop-context ~sym)))))

(defn- eventually
  "The value of `f` once it equals `expected`, or its last value when ten
   seconds pass first. Processors run asynchronously, so a fixed wait fails
   on a loaded machine."
  [expected f]
  (let [deadline (+ (System/currentTimeMillis) 10000)]
    (loop []
      (let [value (f)]
        (if (or (= expected value) (> (System/currentTimeMillis) deadline))
          value
          (do (Thread/sleep 25) (recur)))))))

(defn- enable-learning!
  "Switch the tenant's learning setting on: nothing counts toward a
   consolidation while it is off."
  [ctx]
  (cp/process-command
    (assoc ctx :command
           {:command/name :ontology/set-living-description-enabled
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :enabled? true}))
  (Thread/sleep 100))


(deftest consolidation-requested-event-schema-validates
  (testing "A well-formed :ontology/consolidation-requested event passes its schema"
    (let [event {:target-type :node-type
                 :target-id :llm
                 :on-demand? false
                 :requested-at "2026-05-26T00:00:00Z"}
          schema (get @schema-util/registry* :ontology/consolidation-requested)]
      (is (some? schema)
          ":ontology/consolidation-requested schema should be registered")
      (is (m/validate schema event)
          (str "Event should validate. Explanation: "
               (when schema (pr-str (m/explain schema event))))))))


(deftest request-consolidation-command-emits-event
  (testing "Dispatching :ontology/request-consolidation emits :ontology/consolidation-requested with on-demand? true"
    (with-test-ctx [ctx]
      (let [cmd {:command/name :ontology/request-consolidation
                 :command/id (random-uuid)
                 :command/timestamp (time/now)
                 :target-type :node-type
                 :target-id :llm
                 :on-demand? true}
            result (cp/process-command (assoc ctx :command cmd))
            event (first (:command-result/events result))]
        (is (= :ontology/consolidation-requested (:event/type event))
            "Event type is :ontology/consolidation-requested")
        (is (= :node-type (:target-type event))
            "Event carries target-type")
        (is (= :llm (:target-id event))
            "Event carries target-id")
        (is (true? (:on-demand? event))
            "Event carries on-demand? flag")
        (is (string? (:requested-at event))
            "Event stamps :requested-at")))))


(deftest threshold-config-defaults-to-10-when-unset
  (testing "get-consolidation-threshold returns the default 10 when no threshold has been set"
    (with-test-ctx [ctx]
      (is (= 10 (ontology/get-consolidation-threshold ctx :node-type))
          "Default threshold is 10 for unset target-types"))))

(deftest set-consolidation-threshold-command-updates-config
  (testing "After :ontology/set-consolidation-threshold sets node-type → 5, get-consolidation-threshold returns 5"
    (with-test-ctx [ctx]
      (cp/process-command
        (assoc ctx :command
               {:command/name :ontology/set-consolidation-threshold
                :command/id (random-uuid)
                :command/timestamp (time/now)
                :target-type :node-type
                :threshold 5}))
      (Thread/sleep 100)
      (is (= 5 (ontology/get-consolidation-threshold ctx :node-type))
          "Threshold lookup returns the set value")
      (is (= 10 (ontology/get-consolidation-threshold ctx :tree-fingerprint))
          "Other target-types remain at default 10"))))


(defn- complete-node! [ctx sheet-id tick-id node-id node-type status]
  (cp/process-command
    (assoc ctx :command
           {:command/name :sheet/complete-node-execution
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :sheet-id sheet-id
            :tick-id tick-id
            :node-id node-id
            :node-type node-type
            :status status
            :writes {}
            :duration-ms 100})))

(defn- complete-tree! [ctx sheet-id tick-id tree-fingerprint status]
  (cp/process-command
    (assoc ctx :command
           {:command/name :sheet/record-rlm-tree-execution-completion
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :sheet-id sheet-id
            :tick-id tick-id
            :trajectory []
            :total-usage {:total-tokens 0}
            :tree-fingerprint tree-fingerprint
            :status status
            :duration-ms 100})))

(deftest delta-counter-ticks-on-researcher-node-execution-completed
  (testing "After 3 repl-researcher completions with the learning setting on, the counter for [:node-type :repl-researcher] is 3"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)]
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :failure)
        (is (= 3 (eventually 3 #(ontology/get-consolidation-delta ctx :node-type :repl-researcher)))
            "Counter ticks once per researcher completion")))))

(deftest delta-counter-ignores-completions-of-other-node-types
  (testing "Completions of an :llm node never advance a counter, even with the learning setting on"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)]
        (complete-node! ctx sheet-id tick-id (random-uuid) :llm :success)
        (complete-node! ctx sheet-id tick-id (random-uuid) :llm :success)
        (Thread/sleep 300)
        (is (= 0 (ontology/get-consolidation-delta ctx :node-type :llm)))))))

(deftest delta-counter-ticks-on-rlm-tree-execution-completed
  (testing "After 2 rlm-tree-execution-completed events for fp 'abc' with the learning setting on, the counter for [:tree-fingerprint 'abc'] is 2"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (let [sheet-id (random-uuid)
            fp "fp-abc-shape"]
        (complete-tree! ctx sheet-id (random-uuid) fp :success)
        (complete-tree! ctx sheet-id (random-uuid) fp :success)
        (is (= 2 (eventually 2 #(ontology/get-consolidation-delta ctx :tree-fingerprint fp)))
            "Counter ticks once per rlm-tree-execution-completed with matching fingerprint")))))

(deftest delta-counter-resets-on-consolidation-requested
  (testing "After a :ontology/consolidation-requested lands, the target's counter is reset to 0"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)]
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (is (= 3 (eventually 3 #(ontology/get-consolidation-delta ctx :node-type :repl-researcher)))
            "Pre-reset counter is 3")
        (cp/process-command
          (assoc ctx :command
                 {:command/name :ontology/request-consolidation
                  :command/id (random-uuid)
                  :command/timestamp (time/now)
                  :target-type :node-type
                  :target-id :repl-researcher
                  :on-demand? true}))
        (is (= 0 (eventually 0 #(ontology/get-consolidation-delta ctx :node-type :repl-researcher)))
            "Counter resets to 0 after consolidation-requested for that target")))))


(defn- count-consolidation-requested-events [ctx target-type target-id]
  (->> (into [] (es/read (:event-store ctx)
                          {:types #{:ontology/consolidation-requested}
                           :tenant-id (:tenant-id ctx)}))
       (filter #(and (= target-type (:target-type %))
                     (= target-id   (:target-id %))))
       count))

(deftest threshold-processor-fires-at-default-10
  (testing "After 10 repl-researcher completions with the learning setting on, one :ontology/consolidation-requested fires"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)]
        (dotimes [_ 10]
          (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success))
        (is (= 1 (eventually 1 #(count-consolidation-requested-events ctx :node-type :repl-researcher)))
            "Exactly one consolidation-requested fires after the 10th event")
        (is (= 0 (eventually 0 #(ontology/get-consolidation-delta ctx :node-type :repl-researcher)))
            "After the trigger fires, the counter is reset to 0")))))


(deftest per-target-type-threshold-override
  (testing "After setting :tree-fingerprint threshold to 5, tree completions fire at 5 while node-type still fires at 10"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (cp/process-command
        (assoc ctx :command
               {:command/name :ontology/set-consolidation-threshold
                :command/id (random-uuid)
                :command/timestamp (time/now)
                :target-type :tree-fingerprint
                :threshold 5}))
      (Thread/sleep 100)

      (let [fp "fp-test-override"
            sheet-id (random-uuid)]
        (dotimes [_ 5]
          (complete-tree! ctx sheet-id (random-uuid) fp :success))
        (is (= 1 (eventually 1 #(count-consolidation-requested-events ctx :tree-fingerprint fp)))
            "Tree consolidation-requested fires after the 5th tree completion (override active)"))

      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)]
        (dotimes [_ 9]
          (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success))
        (Thread/sleep 300)
        (is (= 0 (count-consolidation-requested-events ctx :node-type :repl-researcher))
            ":repl-researcher node-type still uses default threshold 10 — no fire yet at 9")))))


(deftest on-demand-command-bypasses-threshold
  (testing "Request-consolidation with on-demand? true fires regardless of counter state"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)]
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (complete-node! ctx sheet-id tick-id (random-uuid) :repl-researcher :success)
        (is (= 3 (eventually 3 #(ontology/get-consolidation-delta ctx :node-type :repl-researcher)))
            "Pre-request delta is 3, well below default 10")
        (is (= 0 (count-consolidation-requested-events ctx :node-type :repl-researcher))
            "No threshold-driven fire yet at delta 3")

        (cp/process-command
          (assoc ctx :command
                 {:command/name :ontology/request-consolidation
                  :command/id (random-uuid)
                  :command/timestamp (time/now)
                  :target-type :node-type
                  :target-id :repl-researcher
                  :on-demand? true}))
        (is (= 1 (eventually 1 #(count-consolidation-requested-events ctx :node-type :repl-researcher)))
            "On-demand request emits consolidation-requested regardless of delta")
        (is (= 0 (eventually 0 #(ontology/get-consolidation-delta ctx :node-type :repl-researcher)))
            "After the on-demand fire, the counter is reset to 0")))))


(defn- assign-task-class! [ctx assigned-tree-id]
  (cp/process-command
    (assoc ctx :command
           {:command/name :ontology/assign-task-class
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :source-sheet-id (random-uuid)
            :source-tick-id (random-uuid)
            :source-node-id (random-uuid)
            :assigned-tree-id assigned-tree-id
            :confidence 0.95
            :top-candidates []
            :reasoning "test"
            :was-fresh-mint? false})))

(defn- record-tree-class-occurrence! [ctx assigned-tree-id verdict]
  (let [tick-id (random-uuid)]
    (es/append
     (:event-store ctx)
     {:tenant-id (:tenant-id ctx)
      :events [(es/->event
                {:type :ontology/tree-class-occurrence-recorded
                 :tags #{[:tick tick-id]
                         [:description-target assigned-tree-id]}
                 :body {:source-sheet-id (random-uuid)
                        :source-tick-id tick-id
                        :source-node-id (random-uuid)
                        :source-completion-event-id (random-uuid)
                        :assigned-tree-id assigned-tree-id
                        :verdict verdict
                        :recorded-at (str (time/now))}})]})))

(deftest delta-counter-ticks-on-verdict-occurrence-for-tree-class
  (testing "Three verdict-qualified occurrences advance the tree-class counter; classifications do not"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (let [tree-class-id (random-uuid)]
        (assign-task-class! ctx tree-class-id)
        (record-tree-class-occurrence! ctx tree-class-id :success)
        (record-tree-class-occurrence! ctx tree-class-id :failure)
        (record-tree-class-occurrence! ctx tree-class-id :timeout)
        (is (= 3 (eventually 3 #(ontology/get-consolidation-delta ctx :tree-class tree-class-id)))
            "Counter ticks once per verdict occurrence, not classification intent")))))


(deftest living-description-enabled-defaults-false-when-unset
  (testing "get-living-description-enabled? returns false when no opt-in event has been emitted"
    (with-test-ctx [ctx]
      (is (false? (ontology/get-living-description-enabled? ctx))
          "Default is false (opt-in only)"))))

(deftest set-living-description-enabled-true-then-query-returns-true
  (testing "After :ontology/set-living-description-enabled true, the query returns true"
    (with-test-ctx [ctx]
      (cp/process-command
        (assoc ctx :command
               {:command/name :ontology/set-living-description-enabled
                :command/id (random-uuid)
                :command/timestamp (time/now)
                :enabled? true}))
      (Thread/sleep 100)
      (is (true? (ontology/get-living-description-enabled? ctx))
          "Query reflects the set value"))))

(deftest set-living-description-enabled-false-after-true-flips-it-off
  (testing "Setting false after true flips the flag back off"
    (with-test-ctx [ctx]
      (cp/process-command
        (assoc ctx :command
               {:command/name :ontology/set-living-description-enabled
                :command/id (random-uuid)
                :command/timestamp (time/now)
                :enabled? true}))
      (Thread/sleep 100)
      (cp/process-command
        (assoc ctx :command
               {:command/name :ontology/set-living-description-enabled
                :command/id (random-uuid)
                :command/timestamp (time/now)
                :enabled? false}))
      (Thread/sleep 100)
      (is (false? (ontology/get-living-description-enabled? ctx))
          "After flip-back, query returns false"))))

(deftest threshold-processor-fires-on-verdict-occurrence-for-tree-class
  (testing "Classification does not fire the threshold; threshold-N verdict occurrences do"
    (with-test-ctx [ctx]
      (enable-learning! ctx)
      (cp/process-command
        (assoc ctx :command
               {:command/name :ontology/set-consolidation-threshold
                :command/id (random-uuid)
                :command/timestamp (time/now)
                :target-type :tree-class
                :threshold 3}))
      (Thread/sleep 100)
      (let [tree-class-id (random-uuid)]
        (assign-task-class! ctx tree-class-id)
        (Thread/sleep 100)
        (is (= 0 (count-consolidation-requested-events ctx :tree-class tree-class-id)))
        (record-tree-class-occurrence! ctx tree-class-id :success)
        (record-tree-class-occurrence! ctx tree-class-id :failure)
        (record-tree-class-occurrence! ctx tree-class-id :timeout)
        (is (= 1 (eventually 1 #(count-consolidation-requested-events ctx :tree-class tree-class-id)))
            "Exactly one consolidation-requested fires after threshold is crossed")
        (is (= 0 (eventually 0 #(ontology/get-consolidation-delta ctx :tree-class tree-class-id)))
            "Counter resets to 0 after the trigger fires")))))
