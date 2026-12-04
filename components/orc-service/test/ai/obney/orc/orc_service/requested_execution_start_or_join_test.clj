(ns ai.obney.orc.orc-service.requested-execution-start-or-join-test
  "Propagated EV-4R contract for durable requested-execution start-or-join.

   Generated tests are contract. Do not weaken them merely to make the
   implementation pass.

   Allium obligations:
   - value-equality.ExecutionOptions
   - entity-fields.ExecutionOptions
   - entity-fields.WorkflowExecution
   - rule-success.StartWorkflowExecution
   - rule-failure.StartWorkflowExecution.1
   - rule-failure.StartWorkflowExecution.2
   - rule-failure.StartWorkflowExecution.3
   - invariant.RequestedExecutionIdentifiersAreUnique"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def effect-count (atom 0))
(def leaf-entered (atom nil))
(def release-leaf (atom nil))

(defn one-visible-effect [{:keys [inputs]}]
  (swap! effect-count inc)
  (deliver @leaf-entered true)
  (deref @release-leaf 5000 ::release-timeout)
  {:output (str (:input inputs) "-done")})

(defn- reset-effect! []
  (reset! effect-count 0)
  (reset! leaf-entered (promise))
  (reset! release-leaf (promise)))

(defn- published-workflow! [ctx name]
  (let [workflow (orc/workflow name
                   (orc/blackboard {:input :string :output :string})
                   (orc/code "one visible effect"
                     :fn "ai.obney.orc.orc-service.requested-execution-start-or-join-test/one-visible-effect"
                     :reads [:input]
                     :writes [:output]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx
     (h/make-publish-version-command sheet-id :description "EV-4R requested execution"))
    sheet-id))

(defn- tick-events [ctx tick-id event-type]
  (into []
        (filter #(= event-type (:event/type %)))
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :tags #{[:tick tick-id]}})))

(deftest simultaneous-compatible-starts-join-one-root-execution
  (testing "two callers obtain one result, one initial root, and one leaf effect"
    (h/with-async-test-context [ctx]
      (reset-effect!)
      (let [sheet-id (published-workflow! ctx "ev4r/simultaneous-start")
            requested-id (random-uuid)
            first (orc/execute-stream ctx sheet-id {:input "same"}
                                      :tick-id requested-id
                                      :use-version 1
                                      :timeout-ms 3000)
            _ (is (= true (deref @leaf-entered 3000 ::leaf-timeout))
                  "the accepted execution reaches its effect before the retry")
            second (orc/execute-stream ctx sheet-id {:input "same"}
                                       :tick-id requested-id
                                       :use-version 1
                                       :timeout-ms 3000)]
        (deliver @release-leaf true)
        (let [first-result (deref (:result first) 5000 ::caller-timeout)
              second-result (deref (:result second) 5000 ::caller-timeout)]
          ((:close! first))
          ((:close! second))
          (is (= :success (:status first-result)) (str first-result))
          (is (= (dissoc first-result :duration-ms)
                 (dissoc second-result :duration-ms)))
          (is (= requested-id (:trace-id first-result)))
          (is (= "same-done" (get-in first-result [:outputs :output])))
          (is (= 1 @effect-count) "the joined retry does not repeat the leaf effect")
          (is (= 1 (count (tick-events ctx requested-id :sheet/tree-tick-started)))
              "the requested identity owns one initial root-start event"))))))

(deftest completed-compatible-retry-reads-the-durable-result
  (testing "a caller without the original local waiter reconstructs completion"
    (h/with-async-test-context [ctx]
      (reset-effect!)
      (let [sheet-id (published-workflow! ctx "ev4r/completed-retry")
            requested-id (random-uuid)
            first (orc/execute-stream ctx sheet-id {:input "stable"}
                                      :tick-id requested-id :use-version 1
                                      :timeout-ms 3000)]
        (is (= true (deref @leaf-entered 3000 ::leaf-timeout)))
        (deliver @release-leaf true)
        (let [first-result (deref (:result first) 5000 ::caller-timeout)
              second-result (orc/execute ctx sheet-id {:input "stable"}
                                         :tick-id requested-id :use-version 1
                                         :timeout-ms 3000)]
          ((:close! first))
          (is (= :success (:status first-result)))
          (is (= (dissoc first-result :duration-ms)
                 (dissoc second-result :duration-ms)))
          (is (= 1 @effect-count))
          (is (= 1 (count (tick-events ctx requested-id :sheet/tree-tick-started)))))))))

(deftest incompatible-requested-identity-reuse-fails-without-mutation
  (testing "different inputs cannot claim an accepted execution identity"
    (h/with-async-test-context [ctx]
      (reset-effect!)
      (let [sheet-id (published-workflow! ctx "ev4r/incompatible-reuse")
            requested-id (random-uuid)
            first (orc/execute-stream ctx sheet-id {:input "accepted"}
                                      :tick-id requested-id :use-version 1
                                      :timeout-ms 3000)]
        (is (= true (deref @leaf-entered 3000 ::leaf-timeout)))
        (deliver @release-leaf true)
        (let [first-result (deref (:result first) 5000 ::caller-timeout)
              rejected (orc/execute ctx sheet-id {:input "different"}
                                    :tick-id requested-id :use-version 1
                                    :timeout-ms 3000)]
          ((:close! first))
          (is (= :success (:status first-result)))
          (is (not= :success (:status rejected)) (str rejected))
          (is (= 1 @effect-count))
          (is (= 1 (count (tick-events ctx requested-id :sheet/tree-tick-started)))))))))
