(ns ai.obney.orc.orc-service.ordinary-delegate-shared-llm-budget-contract-test
  "Propagated contract for the ordinary delegate shared LLM-call budget seam.

   Generated tests are contract: do not weaken them merely to make the
   implementation pass.

   Allium obligations:
   - rule-success.DelegateToWorkflow
   - rule-entity-creation.DelegateToWorkflow.1
   - WorkflowRuntime guarantee SharedLlmCallBudget"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx
   (h/make-publish-version-command sheet-id :description description)))

(deftest published-ordinary-delegate-inherits-and-exhausts-one-root-llm-budget
  (testing "a root budget identity crosses an ordinary delegate and prevents the next child provider call"
    (h/with-async-test-context
      [base-ctx]
      (let [ctx (assoc base-ctx :llm-provider :openrouter)
            child-id
            (orc/build-workflow!
             ctx
             (orc/workflow "budget-contract/ordinary-child@v1"
               (orc/blackboard {:first-answer :string
                                :second-answer :string})
               (orc/sequence "child-root"
                 (orc/llm "first-child-call"
                   :instruction "Return the first answer."
                   :reads []
                   :writes [:first-answer]
                   :options {:max-retries 0})
                 (orc/llm "second-child-call"
                   :instruction "Return the second answer."
                   :reads [:first-answer]
                   :writes [:second-answer]
                   :options {:max-retries 0}))))
            child-published (publish! ctx child-id "ordinary child budget contract")
            parent-id
            (orc/build-workflow!
             ctx
             (orc/workflow "budget-contract/ordinary-parent@v1"
               (orc/blackboard {:first-answer :string
                                :second-answer :string})
               (orc/delegate "ordinary-child"
                 :target-sheet-id child-id
                 :reads []
                 :writes [:first-answer :second-answer]
                 :timeout-ms 5000)))
            parent-published (publish! ctx parent-id "ordinary parent budget contract")
            root-tick-id (random-uuid)
            provider-calls (atom 0)]
        (is (not (h/is-anomaly? child-published)) (pr-str child-published))
        (is (not (h/is-anomaly? parent-published)) (pr-str parent-published))
        (with-redefs [llm/predict
                      (fn [& _]
                        (case (swap! provider-calls inc)
                          1 {:outputs {:first-answer "first"}
                             :usage {:prompt-tokens 1
                                     :completion-tokens 1
                                     :total-tokens 2}}
                          2 {:outputs {:second-answer "second"}
                             :usage {:prompt-tokens 1
                                     :completion-tokens 1
                                     :total-tokens 2}}
                          (throw (ex-info "unexpected provider call" {}))))]
          (let [result (orc/execute ctx parent-id {}
                                    :tick-id root-tick-id
                                    :use-version 1
                                    :timeout-ms 10000
                                    :llm-call-budget 1)
                all-events (h/read-all-events ctx)
                child-starts (filterv #(and (= :sheet/tree-tick-started
                                                (:event/type %))
                                            (= root-tick-id (:parent-tick-id %)))
                                      all-events)
                child-tick-id (:tick-id (first child-starts))
                root-context (orc/get-tick-execution-context ctx root-tick-id)
                child-context (when child-tick-id
                                (orc/get-tick-execution-context ctx child-tick-id))
                root-tick (orc/get-tick ctx root-tick-id)
                child-tick (when child-tick-id (orc/get-tick ctx child-tick-id))
                child-llm-node-ids
                (->> (orc/get-nodes-for-sheet ctx child-id)
                     (filter #(= :ai (:executor %)))
                     (map :id)
                     set)
                completed-provider-calls
                (filterv #(and (= :sheet/node-execution-completed (:event/type %))
                               (contains? child-llm-node-ids (:node-id %))
                               (= child-tick-id (:tick-id %)))
                         all-events)]
            (is (= 1 (count child-starts))
                "the published ordinary delegate creates exactly one linked child execution")
            (is (= {:llm-call-budget 1}
                   (select-keys (:options root-context) [:llm-call-budget])))
            (is (= {:llm-call-budget 1
                    :llm-budget-root-tick-id root-tick-id
                    :llm-budget-root-sheet-id parent-id}
                   (select-keys (:options child-context)
                                [:llm-call-budget
                                 :llm-budget-root-tick-id
                                 :llm-budget-root-sheet-id]))
                "the child projection retains the root allowance and its identity")
            (is (= 1 @provider-calls)
                "exhaustion rejects the second child invocation before the provider boundary")
            (is (= 1 (count completed-provider-calls))
                "exactly one provider-backed child completion lands durably")
            (is (true? (:cancelled? result)) (pr-str result))
            (is (= :cancelled (:status root-tick)) (pr-str root-tick))
            (is (= :cancelled (:status child-tick)) (pr-str child-tick))))))))
