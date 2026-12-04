(ns ai.obney.orc.orc-service.runtime-test
  "Tests for the execute API (dispatch + wait via async pipeline)."
  (:require [clojure.test :refer [deftest testing is]]
            [malli.core :as m]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.runtime :as runtime]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.interface.schemas :as schemas]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.event-store-v3.interface :as es])
  (:import [java.time Instant]))

;; =============================================================================
;; Test Functions for Code Executor
;; =============================================================================

(defn identity-fn
  "Returns the input as output."
  [{:keys [inputs]}]
  {:output (get inputs :input)})

(defn constant-output-fn [_]
  {:output "ok"})

(defn nested-map-output-fn
  [{:keys [inputs]}]
  {:output (:payload inputs)})

(defrecord RequestedExecutionPayload [alpha beta])

(defn record-payload-output-fn
  [{:keys [inputs]}]
  {:record-payload? (record? (:payload inputs))})

(defn map-entry-payload-output-fn
  [{:keys [inputs]}]
  {:map-entry-payload? (map-entry? (:payload inputs))})

(defn route-fn [_]
  {:route "slow-ai"})

(defn transform-fn
  "Transforms input by uppercasing."
  [{:keys [inputs]}]
  {:output (clojure.string/upper-case (get inputs :input))})

(defn multi-output-fn
  "Returns multiple outputs."
  [{:keys [inputs]}]
  (let [x (get inputs :x)]
    {:doubled (* x 2)
     :squared (* x x)}))

(defn slow-fn
  "Simulates slow operation."
  [{:keys [inputs]}]
  (Thread/sleep 2000)
  {:output "done"})

(deftest execution-request-excludes-process-local-options-test
  (testing "durable compatibility fingerprints caller intent, not clocks or tracing clients"
    (let [snapshot {:sheet-id (random-uuid)
                    :root-node-id (random-uuid)
                    :nodes-by-id {}
                    :blackboard-entries {}
                    :version-number 1}
          attrs {:options {:timeout-ms 3000
                           :execution-deadline-ms 1000
                           :langfuse-client (fn [])}
                 :tool-context {:workspace "/stable"}}
          retry-attrs (-> attrs
                          (assoc-in [:options :execution-deadline-ms] 2000)
                          (assoc-in [:options :langfuse-client] (fn [])))
          request (runtime/execution-request snapshot {:input "same"} attrs)]
      (is (= request
             (runtime/execution-request snapshot {:input "same"} retry-attrs)))
      (is (= {:timeout-ms 3000} (:options request)))
      (is (= {:workspace "/stable"} (:tool-context request))))))

(deftest requested-execution-retry-accepts-equal-maps-with-different-insertion-order
  (testing "one requested execution identity joins semantically equal nested map inputs"
    (h/with-async-test-context [ctx]
      (let [workflow (sheet/workflow "Canonical requested execution inputs"
                       (sheet/blackboard
                        {:payload [:map
                                   [:alpha :int]
                                   [:beta [:map [:left :string] [:right :string]]]
                                   [:labels [:set :keyword]]]
                         :output [:map
                                  [:alpha :int]
                                  [:beta [:map [:left :string] [:right :string]]]
                                  [:labels [:set :keyword]]]})
                       (sheet/code "return nested map"
                         :fn "ai.obney.orc.orc-service.runtime-test/nested-map-output-fn"
                         :reads [:payload]
                         :writes [:output]))
            sheet-id (sheet/build-workflow! ctx workflow)
            _ (h/run-and-apply!
               ctx
               (h/make-publish-version-command
                sheet-id :description "canonical requested inputs"))
            tick-id (random-uuid)
            accepted {:payload (array-map
                                :alpha 1
                                :beta (array-map :left "L" :right "R")
                                :labels (sorted-set :first :second))}
            reordered {"payload" (array-map
                                  :labels (hash-set :second :first)
                                  :beta (array-map :right "R" :left "L")
                                  :alpha 1)}
            first-result (sheet/execute ctx sheet-id accepted
                                        :tick-id tick-id
                                        :use-version 1
                                        :timeout-ms 3000)
            retry-result (sheet/execute ctx sheet-id reordered
                                        :tick-id tick-id
                                        :use-version 1
                                        :timeout-ms 3000)]
        (is (= :success (:status first-result)) (pr-str first-result))
        (is (= (dissoc first-result :duration-ms)
               (dissoc retry-result :duration-ms))
            (pr-str retry-result))))))

(deftest requested-execution-retry-does-not-normalize-nested-string-keys
  (testing "only public blackboard input keys alias strings to keywords"
    (h/with-async-test-context [ctx]
      (let [payload-schema [:map-of [:or :keyword :string] :string]
            workflow (sheet/workflow "Nested requested execution key identity"
                       (sheet/blackboard {:payload payload-schema
                                          :output payload-schema})
                       (sheet/code "return nested map"
                         :fn "ai.obney.orc.orc-service.runtime-test/nested-map-output-fn"
                         :reads [:payload]
                         :writes [:output]))
            sheet-id (sheet/build-workflow! ctx workflow)
            _ (h/run-and-apply!
               ctx
               (h/make-publish-version-command
                sheet-id :description "nested key identity"))
            tick-id (random-uuid)
            first-result (sheet/execute ctx sheet-id {:payload {:name "same"}}
                                        :tick-id tick-id
                                        :use-version 1
                                        :timeout-ms 3000)
            retry-result (sheet/execute ctx sheet-id {"payload" {"name" "same"}}
                                        :tick-id tick-id
                                        :use-version 1
                                        :timeout-ms 3000)]
        (is (= :success (:status first-result)) (pr-str first-result))
        (is (= :failure (:status retry-result)) (pr-str retry-result))
        (is (= "Requested execution identity conflicts with a different durable request"
               (:error retry-result)))))))

(deftest requested-execution-retry-preserves-record-value-type
  (testing "an equal record joins while an equal-entry plain map conflicts"
    (h/with-async-test-context [ctx]
      (let [workflow (sheet/workflow "Requested execution record identity"
                       (sheet/blackboard
                        {:payload [:map [:alpha :int] [:beta :string]]
                         :record-payload? :boolean})
                       (sheet/code "identify record payload"
                         :fn "ai.obney.orc.orc-service.runtime-test/record-payload-output-fn"
                         :reads [:payload]
                         :writes [:record-payload?]))
            sheet-id (sheet/build-workflow! ctx workflow)
            _ (h/run-and-apply!
               ctx
               (h/make-publish-version-command
                sheet-id :description "record value identity"))
            tick-id (random-uuid)
            accepted (->RequestedExecutionPayload 1 "same")
            first-result (sheet/execute ctx sheet-id {:payload accepted}
                                        :tick-id tick-id
                                        :use-version 1
                                        :timeout-ms 3000)
            record-retry (sheet/execute
                          ctx sheet-id
                          {:payload (->RequestedExecutionPayload 1 "same")}
                          :tick-id tick-id
                          :use-version 1
                          :timeout-ms 3000)
            map-retry (sheet/execute ctx sheet-id
                                     {:payload {:alpha 1 :beta "same"}}
                                     :tick-id tick-id
                                     :use-version 1
                                     :timeout-ms 3000)]
        (is (= :success (:status first-result)) (pr-str first-result))
        (is (true? (get-in first-result [:outputs :record-payload?])))
        (is (= (dissoc first-result :duration-ms)
               (dissoc record-retry :duration-ms))
            (pr-str record-retry))
        (is (= :failure (:status map-retry)) (pr-str map-retry))
        (is (= "Requested execution identity conflicts with a different durable request"
               (:error map-retry)))))))

(deftest requested-execution-retry-preserves-map-entry-value-type
  (testing "an equal map entry joins while an equal vector conflicts"
    (h/with-async-test-context [ctx]
      (let [workflow (sheet/workflow "Requested execution map-entry identity"
                       (sheet/blackboard {:payload [:tuple :keyword :int]
                                          :map-entry-payload? :boolean})
                       (sheet/code "identify map-entry payload"
                         :fn "ai.obney.orc.orc-service.runtime-test/map-entry-payload-output-fn"
                         :reads [:payload]
                         :writes [:map-entry-payload?]))
            sheet-id (sheet/build-workflow! ctx workflow)
            _ (h/run-and-apply!
               ctx
               (h/make-publish-version-command
                sheet-id :description "map-entry value identity"))
            tick-id (random-uuid)
            accepted (first (array-map :alpha 1))
            first-result (sheet/execute ctx sheet-id {:payload accepted}
                                        :tick-id tick-id
                                        :use-version 1
                                        :timeout-ms 3000)
            entry-retry (sheet/execute ctx sheet-id
                                       {:payload (first (array-map :alpha 1))}
                                       :tick-id tick-id
                                       :use-version 1
                                       :timeout-ms 3000)
            vector-retry (sheet/execute ctx sheet-id {:payload [:alpha 1]}
                                        :tick-id tick-id
                                        :use-version 1
                                        :timeout-ms 3000)]
        (is (= :success (:status first-result)) (pr-str first-result))
        (is (true? (get-in first-result [:outputs :map-entry-payload?])))
        (is (= (dissoc first-result :duration-ms)
               (dissoc entry-retry :duration-ms))
            (pr-str entry-retry))
        (is (= :failure (:status vector-retry)) (pr-str vector-retry))
        (is (= "Requested execution identity conflicts with a different durable request"
               (:error vector-retry)))))))

;; =============================================================================
;; Execute API Tests
;; =============================================================================

(deftest execute-simple-sequence-test
  (testing "executes a sequence of code nodes"
    (h/with-async-test-context [ctx]
      ;; Create sheet
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "Simple Sequence"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)]

        ;; Declare blackboard
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :input :string))
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))

        ;; Create sequence with one leaf
        (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
              seq-id (-> seq-result :command-result/events first :node-id)
              leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
              leaf-id (-> leaf-result :command-result/events first :node-id)]

          (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code
                                  :fn "ai.obney.orc.orc-service.runtime-test/transform-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [:input] [:output]))

          ;; Execute
          (let [result (sheet/execute ctx sheet-id {:input "hello"})]
            (is (= :success (:status result)))
            (is (= "HELLO" (get-in result [:outputs :output])))))))))

(deftest execute-isolated-blackboard-test
  (testing "execution doesn't mutate sheet's stored blackboard"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "Isolation Test"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)]

        ;; Declare blackboard with initial value
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :input :string))
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))
        (h/run-and-apply! ctx (h/make-set-key-value-command sheet-id :input "original"))

        ;; Create leaf
        (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
              seq-id (-> seq-result :command-result/events first :node-id)
              leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
              leaf-id (-> leaf-result :command-result/events first :node-id)]

          (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code
                                  :fn "ai.obney.orc.orc-service.runtime-test/identity-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [:input] [:output]))

          ;; Execute with different input
          (let [result (sheet/execute ctx sheet-id {:input "overridden"})]
            (is (= :success (:status result)))
            (is (= "overridden" (get-in result [:outputs :output]))))

          ;; Verify original blackboard unchanged
          (let [bb (sheet/get-blackboard-by-key ctx sheet-id)]
            (is (= "original" (get-in bb [:input :value])))))))))

(deftest execute-timeout-test
  (testing "returns timeout status when execution exceeds limit"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "Timeout Test"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)]

        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))

        (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
              seq-id (-> seq-result :command-result/events first :node-id)
              leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
              leaf-id (-> leaf-result :command-result/events first :node-id)]

          (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code
                                  :fn "ai.obney.orc.orc-service.runtime-test/slow-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [] [:output]))

          ;; Execute with very short timeout
          (let [result (sheet/execute ctx sheet-id {} :timeout-ms 100)]
            (is (= :timeout (:status result)))
            (is (some? (:error result)))
            (let [trace (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                                [:query/result :trace])
                  traces (:node-traces trace)
                  active (some #(when (= leaf-id (:node-id %)) %) traces)
                  started (Instant/parse (:started-at trace))
                  completed (Instant/parse (:completed-at trace))
                  elapsed (- (.toEpochMilli completed) (.toEpochMilli started))]
              (is (= :timeout (:status trace)))
              (is (.isBefore started completed)
                  "timeout trace retains the durable start before cancellation")
              (is (= elapsed (:duration-ms trace))
                  "trace duration is derived from its recorded instants")
              (is (.endsWith ^String (:started-at trace) "Z"))
              (is (.endsWith ^String (:completed-at trace) "Z"))
              (is (seq traces) "timeout trace preserves durable node starts")
              (is (= :timeout (:status active)))
              (is (.isBefore (Instant/parse (:started-at active))
                             (Instant/parse (:completed-at active))))
              (is (= "Execution timed out" (:error active)))
              (is (pos-int? (:node-attempt active)))
              (is (pos-int? (:max-node-attempts active)))
              (is (number? (:execution-budget-remaining-ms active))))))))))

(deftest ai-timeout-preserves-active-attempt-and-bounds-provider-request
  (testing "timeout trace identifies the in-flight AI attempt and its bounded request timeout"
    (h/with-async-test-context [base-ctx]
      (let [ctx (assoc base-ctx :llm-provider :openrouter)
            seen-options (promise)
            wf (sheet/workflow "AI timeout evidence"
                 (sheet/blackboard {:route :string :answer :string})
                 (sheet/sequence "root"
                   (sheet/code "route"
                     :fn "ai.obney.orc.orc-service.runtime-test/route-fn"
                     :reads [] :writes [:route])
                   (sheet/llm "slow-ai"
                     :instruction "Answer slowly."
                     :reads [:route]
                     :writes [:answer]
                     :retry {:max-attempts 3 :backoff-ms [10 20]}
                     :options {:max-retries 1 :timeout-ms 120000})))
            sheet-id (sheet/build-workflow! ctx wf)]
        (with-redefs [llm/predict
                      (fn [_ _ _ options]
                        (deliver seen-options options)
                        (Thread/sleep 2000)
                        {:outputs {:answer "late"}})]
          (let [result (sheet/execute ctx sheet-id {} :timeout-ms 150)
                trace (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                              [:query/result :trace])
                active (some #(when (= "slow-ai" (:node-name %)) %) (:node-traces trace))
                route (some #(when (= "route" (:node-name %)) %) (:node-traces trace))
                provider-options (deref seen-options 1000 nil)]
            (is (= :timeout (:status result)))
            (is (= :timeout (:status trace)))
            (is (= :timeout (:status active)))
            (is (= :success (:status route)) "completed routing history is preserved")
            (is (= 1 (:provider-attempt active)))
            (is (= 2 (:max-provider-attempts active)))
            (is (= 1 (:node-attempt active)))
            (is (= 3 (:max-node-attempts active)))
            (is (<= 1 (:timeout-ms provider-options) 150))
            (is (number? (:execution-budget-remaining-ms active)))))))))

(deftest ai-provider-and-node-retries-share-root-call-budget
  (testing "a public workflow cannot multiply provider calls past the root budget"
    (h/with-async-test-context [base-ctx]
      (let [ctx (assoc base-ctx :llm-provider :openrouter)
            calls (atom 0)
            wf (sheet/workflow "AI shared retry budget"
                 (sheet/blackboard {:answer :string})
                 (sheet/llm "retrying-ai"
                   :instruction "Answer."
                   :reads [] :writes [:answer]
                   :retry {:max-attempts 3 :backoff-ms [1 1]}
                   :options {:max-retries 1 :retry-delay-ms 1}))
            sheet-id (sheet/build-workflow! ctx wf)]
        (with-redefs [llm/predict
                      (fn [& _]
                        (swap! calls inc)
                        (throw (ex-info "recoverable provider failure" {})))]
          (let [result (sheet/execute ctx sheet-id {}
                                      :timeout-ms 2000
                                      :llm-call-budget 3)]
            (is (true? (:cancelled? result)))
            (is (= 3 @calls))))))))

(deftest execute-multi-output-test
  (testing "captures multiple outputs from a node"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "Multi Output"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)]

        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :x :int))
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :doubled :int))
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :squared :int))

        (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
              seq-id (-> seq-result :command-result/events first :node-id)
              leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
              leaf-id (-> leaf-result :command-result/events first :node-id)]

          (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code
                                  :fn "ai.obney.orc.orc-service.runtime-test/multi-output-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [:x] [:doubled :squared]))

          (let [result (sheet/execute ctx sheet-id {:x 5})]
            (is (= :success (:status result)))
            (is (= 10 (get-in result [:outputs :doubled])))
            (is (= 25 (get-in result [:outputs :squared])))))))))

;; =============================================================================
;; Event Pipeline Tests
;; =============================================================================

(defn- read-events-by-type
  "Read events from event store filtering by type."
  [event-store type]
  (->> (es/read event-store {:types #{type} :tenant-id #uuid "00000000-0000-0000-0000-000000000000"})
       (filterv #(not= :grain/tx (:event/type %)))))

(deftest execute-emits-tick-started-event-test
  (testing "execute emits :sheet/tree-tick-started event through command pipeline"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "Event Test"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)]

        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :input :string))
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))

        (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
              seq-id (-> seq-result :command-result/events first :node-id)
              leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
              leaf-id (-> leaf-result :command-result/events first :node-id)]

          (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code
                                  :fn "ai.obney.orc.orc-service.runtime-test/identity-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [:input] [:output]))

          (sheet/execute ctx sheet-id {:input "test"})

          (let [tick-started-events (read-events-by-type (:event-store ctx) :sheet/tree-tick-started)]
            (is (= 1 (count tick-started-events)))
            (is (= sheet-id (:sheet-id (first tick-started-events))))))))))

(deftest execute-accepts-caller-supplied-tick-id-test
  (testing "execute uses caller supplied tick id for progress correlation"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "Tick Correlation"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)
            tick-id (random-uuid)]

        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :input :string))
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))

        (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
              seq-id (-> seq-result :command-result/events first :node-id)
              leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
              leaf-id (-> leaf-result :command-result/events first :node-id)]

          (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code
                                  :fn "ai.obney.orc.orc-service.runtime-test/identity-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [:input] [:output]))

          (let [result (sheet/execute ctx sheet-id {:input "test"} :tick-id tick-id)
                tick-started-events (read-events-by-type (:event-store ctx)
                                                         :sheet/tree-tick-started)]
            (is (= :success (:status result)))
            (is (= tick-id (:trace-id result)))
            (is (= [tick-id] (mapv :tick-id tick-started-events)))))))))

(deftest execute-emits-tick-completed-event-test
  (testing "execute emits :sheet/tree-tick-completed event with correct status"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "Completion Event Test"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)]

        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :input :string))
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))

        (let [seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
              seq-id (-> seq-result :command-result/events first :node-id)
              leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf :parent-id seq-id))
              leaf-id (-> leaf-result :command-result/events first :node-id)]

          (h/run-and-apply! ctx (h/make-set-node-executor-command sheet-id leaf-id :code
                                  :fn "ai.obney.orc.orc-service.runtime-test/identity-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [:input] [:output]))

          (sheet/execute ctx sheet-id {:input "test"})

          (let [tick-completed-events (read-events-by-type (:event-store ctx) :sheet/tree-tick-completed)]
            (is (= 1 (count tick-completed-events)))
            (is (= sheet-id (:sheet-id (first tick-completed-events))))
            (is (= :success (:root-status (first tick-completed-events))))))))))

(deftest execute-correlation-id-test
  (testing "an explicit correlation UUID overrides the context default"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command
                                                :name "Operation Correlation"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)
            context-correlation (random-uuid)
            explicit-correlation (random-uuid)]
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))
        (let [leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf))
              leaf-id (-> leaf-result :command-result/events first :node-id)]
          (h/run-and-apply! ctx (h/make-set-node-executor-command
                                 sheet-id leaf-id :code
                                 :fn "ai.obney.orc.orc-service.runtime-test/constant-output-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [] [:output]))
          (is (= :success
                 (:status (sheet/execute (assoc ctx :orc/correlation-id context-correlation)
                                         sheet-id {}
                                         :correlation-id explicit-correlation))))
          (let [started (first (read-events-by-type (:event-store ctx)
                                                    :sheet/tree-tick-started))]
            (is (= explicit-correlation (:correlation-id started)))
            (is (contains? (:event/tags started)
                           [:correlation explicit-correlation])))))))
  (testing "command and query schemas require UUIDs"
    (is (m/validate (schemas/commands :sheet/tick-tree)
                    {:sheet-id (random-uuid)
                     :correlation-id (random-uuid)}))
    (is (not (m/validate (schemas/commands :sheet/tick-tree)
                         {:sheet-id (random-uuid)
                          :correlation-id "not-a-uuid"})))
    (is (not (m/validate (schemas/queries :sheet/get-correlated-traces)
                         {:correlation-id "not-a-uuid"})))))

(deftest execute-stream-correlation-id-test
  (testing "streamed execution uses the same context-level correlation contract"
    (h/with-async-test-context [ctx]
      (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command
                                                :name "Stream Correlation"))
            sheet-id (-> sheet-result :command-result/events first :sheet-id)
            correlation-id (random-uuid)]
        (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :output :string))
        (let [leaf-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :leaf))
              leaf-id (-> leaf-result :command-result/events first :node-id)]
          (h/run-and-apply! ctx (h/make-set-node-executor-command
                                 sheet-id leaf-id :code
                                 :fn "ai.obney.orc.orc-service.runtime-test/constant-output-fn"))
          (h/run-and-apply! ctx (h/make-set-node-io-command sheet-id leaf-id [] [:output]))
          (let [stream (sheet/execute-stream (assoc ctx :orc/correlation-id correlation-id)
                                             sheet-id {} :timeout-ms 20000)
                result (deref (:result stream) 25000 ::timeout)
                started (first (read-events-by-type (:event-store ctx)
                                                    :sheet/tree-tick-started))]
            ((:close! stream))
            (is (not= ::timeout result))
            (is (= :success (:status result)))
            (is (= correlation-id (:correlation-id started)))
            (is (contains? (:event/tags started)
                           [:correlation correlation-id]))))))))
