(ns ai.obney.orc.orc-service.requested-execution-contract-test
  "Propagated EV-4R adversarial contract tests for requested execution identity.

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

(def effect-counts (atom {}))

(defn visible-effect [{:keys [inputs]}]
  (swap! effect-counts update (:marker inputs) (fnil inc 0))
  {:output (str (:input inputs) "-" (:marker inputs))})

(defn- published-workflow! [ctx name]
  (let [workflow (orc/workflow name
                   (orc/blackboard {:input :string
                                    :marker :string
                                    :output :string})
                   (orc/code "one visible effect"
                     :fn "ai.obney.orc.orc-service.requested-execution-contract-test/visible-effect"
                     :reads [:input :marker]
                     :writes [:output]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx
     (h/make-publish-version-command sheet-id :description "EV-4R contract"))
    sheet-id))

(defn- root-start-count [ctx tick-id]
  (count
   (into []
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :types #{:sheet/tree-tick-started}
                   :tags #{[:tick tick-id]}}))))

(deftest requested-identity-cannot-be-reused-for-a-different-workflow
  (testing "the accepted workflow remains authoritative and no second effect runs"
    (h/with-async-test-context [ctx]
      (reset! effect-counts {})
      (let [accepted-sheet (published-workflow! ctx "ev4r/workflow-a")
            rejected-sheet (published-workflow! ctx "ev4r/workflow-b")
            requested-id (random-uuid)
            accepted (orc/execute ctx accepted-sheet
                                  {:input "value" :marker "accepted"}
                                  :tick-id requested-id :use-version 1
                                  :timeout-ms 3000)
            rejected (orc/execute ctx rejected-sheet
                                  {:input "value" :marker "rejected"}
                                  :tick-id requested-id :use-version 1
                                  :timeout-ms 3000)
            recovered (orc/execute ctx accepted-sheet
                                   {:input "value" :marker "accepted"}
                                   :tick-id requested-id :use-version 1
                                   :timeout-ms 3000)]
        (is (= :success (:status accepted)) (str accepted))
        (is (= :failure (:status rejected)) (str rejected))
        (is (= (dissoc accepted :duration-ms)
               (dissoc recovered :duration-ms)))
        (is (= {"accepted" 1} @effect-counts))
        (is (= 1 (root-start-count ctx requested-id)))))))

(deftest requested-identity-cannot-be-reused-for-a-different-version
  (testing "the exact accepted version remains authoritative"
    (h/with-async-test-context [ctx]
      (reset! effect-counts {})
      (let [sheet-id (published-workflow! ctx "ev4r/version")
            _ (h/run-and-apply!
               ctx
               (h/make-publish-version-command sheet-id :description "EV-4R v2"))
            requested-id (random-uuid)
            accepted (orc/execute ctx sheet-id
                                  {:input "value" :marker "v1"}
                                  :tick-id requested-id :use-version 1
                                  :timeout-ms 3000)
            rejected (orc/execute ctx sheet-id
                                  {:input "value" :marker "v1"}
                                  :tick-id requested-id :use-version 2
                                  :timeout-ms 3000)
            recovered (orc/execute ctx sheet-id
                                   {:input "value" :marker "v1"}
                                   :tick-id requested-id :use-version 1
                                   :timeout-ms 3000)]
        (is (= :success (:status accepted)) (str accepted))
        (is (= 1 (:executed-version accepted)))
        (is (= :failure (:status rejected)) (str rejected))
        (is (= (dissoc accepted :duration-ms)
               (dissoc recovered :duration-ms)))
        (is (= {"v1" 1} @effect-counts))
        (is (= 1 (root-start-count ctx requested-id)))))))

(deftest requested-identity-cannot-be-reused-for-different-execution-options
  (testing "behavior-affecting options are part of durable compatibility"
    (h/with-async-test-context [ctx]
      (reset! effect-counts {})
      (let [sheet-id (published-workflow! ctx "ev4r/options")
            requested-id (random-uuid)
            accepted (orc/execute ctx sheet-id
                                  {:input "value" :marker "options"}
                                  :tick-id requested-id :use-version 1
                                  :timeout-ms 3000)
            rejected (orc/execute ctx sheet-id
                                  {:input "value" :marker "options"}
                                  :tick-id requested-id :use-version 1
                                  :timeout-ms 4000)
            recovered (orc/execute ctx sheet-id
                                   {:input "value" :marker "options"}
                                   :tick-id requested-id :use-version 1
                                   :timeout-ms 3000)]
        (is (= :success (:status accepted)) (str accepted))
        (is (= :failure (:status rejected)) (str rejected))
        (is (= (dissoc accepted :duration-ms)
               (dissoc recovered :duration-ms)))
        (is (= {"options" 1} @effect-counts))
        (is (= 1 (root-start-count ctx requested-id)))))))

(deftest requested-identity-does-not-cross-tenant-boundaries
  (testing "another tenant cannot join or mutate the accepted tenant's execution"
    (h/with-async-test-context [ctx]
      (reset! effect-counts {})
      (let [other-ctx (assoc ctx :tenant-id (random-uuid))
            sheet-id (published-workflow! ctx "ev4r/tenant")
            requested-id (random-uuid)
            accepted (orc/execute ctx sheet-id
                                  {:input "value" :marker "tenant-a"}
                                  :tick-id requested-id :use-version 1
                                  :timeout-ms 3000)
            rejected (orc/execute other-ctx sheet-id
                                  {:input "value" :marker "tenant-b"}
                                  :tick-id requested-id :use-version 1
                                  :timeout-ms 3000)
            recovered (orc/execute ctx sheet-id
                                   {:input "value" :marker "tenant-a"}
                                   :tick-id requested-id :use-version 1
                                   :timeout-ms 3000)]
        (is (= :success (:status accepted)) (str accepted))
        (is (= :failure (:status rejected)) (str rejected))
        (is (= (dissoc accepted :duration-ms)
               (dissoc recovered :duration-ms)))
        (is (= {"tenant-a" 1} @effect-counts))
        (is (= 1 (root-start-count ctx requested-id)))
        (is (= 0 (root-start-count other-ctx requested-id)))))))

(deftest requested-nonexistent-version-fails-before-root-or-effect
  (testing "an explicit version must exist and can never fall back to the draft"
    (h/with-async-test-context [ctx]
      (reset! effect-counts {})
      (let [sheet-id (published-workflow! ctx "ev4r/missing-version")
            requested-id (random-uuid)
            rejected (orc/execute ctx sheet-id
                                  {:input "value" :marker "must-not-run"}
                                  :tick-id requested-id :use-version 999
                                  :timeout-ms 3000)]
        (is (= :failure (:status rejected)) (str rejected))
        (is (= {} @effect-counts))
        (is (= 0 (root-start-count ctx requested-id)))))))
