(ns ai.obney.orc.orc-service.ordinary-delegate-nested-shared-llm-budget-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx
   (h/make-publish-version-command sheet-id :description description)))

(deftest nested-ordinary-delegates-retain-the-original-root-budget-identity
  (testing "a grandchild consumes the original root allowance instead of starting a new budget"
    (h/with-async-test-context
      [base-ctx]
      (let [ctx (assoc base-ctx :llm-provider :openrouter)
            grandchild-id
            (orc/build-workflow!
             ctx
             (orc/workflow "budget-contract/nested-grandchild@v1"
               (orc/blackboard {:first-answer :string
                                :second-answer :string})
               (orc/sequence "grandchild-root"
                 (orc/llm "first-grandchild-call"
                   :instruction "Return the first answer."
                   :reads []
                   :writes [:first-answer]
                   :options {:max-retries 0})
                 (orc/llm "second-grandchild-call"
                   :instruction "Return the second answer."
                   :reads [:first-answer]
                   :writes [:second-answer]
                   :options {:max-retries 0}))))
            _ (publish! ctx grandchild-id "nested grandchild budget contract")
            child-id
            (orc/build-workflow!
             ctx
             (orc/workflow "budget-contract/nested-child@v1"
               (orc/blackboard {:first-answer :string
                                :second-answer :string})
               (orc/delegate "grandchild"
                 :target-sheet-id grandchild-id
                 :reads []
                 :writes [:first-answer :second-answer]
                 :timeout-ms 5000)))
            _ (publish! ctx child-id "nested child budget contract")
            parent-id
            (orc/build-workflow!
             ctx
             (orc/workflow "budget-contract/nested-parent@v1"
               (orc/blackboard {:first-answer :string
                                :second-answer :string})
               (orc/delegate "child"
                 :target-sheet-id child-id
                 :reads []
                 :writes [:first-answer :second-answer]
                 :timeout-ms 5000)))
            _ (publish! ctx parent-id "nested parent budget contract")
            root-tick-id (random-uuid)
            provider-calls (atom 0)]
        (with-redefs [llm/predict
                      (fn [& _]
                        (case (swap! provider-calls inc)
                          1 {:outputs {:first-answer "first"}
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
                child-start (first (filter #(and (= :sheet/tree-tick-started
                                                       (:event/type %))
                                                  (= root-tick-id (:parent-tick-id %)))
                                           all-events))
                child-tick-id (:tick-id child-start)
                grandchild-start (first (filter #(and (= :sheet/tree-tick-started
                                                            (:event/type %))
                                                       (= child-tick-id (:parent-tick-id %)))
                                                all-events))
                grandchild-tick-id (:tick-id grandchild-start)
                expected-options {:llm-call-budget 1
                                  :llm-budget-root-tick-id root-tick-id
                                  :llm-budget-root-sheet-id parent-id}
                budget-options #(select-keys
                                 (:options (orc/get-tick-execution-context ctx %))
                                 (keys expected-options))]
            (is (= expected-options (budget-options child-tick-id)))
            (is (= expected-options (budget-options grandchild-tick-id)))
            (is (= 1 @provider-calls))
            (is (true? (:cancelled? result)) (pr-str result))
            (is (h/settle-until!
                 #(= [:cancelled :cancelled :cancelled]
                     (mapv (fn [id] (-> (orc/get-tick ctx id) :status))
                           [root-tick-id child-tick-id grandchild-tick-id]))
                 :timeout-ms 7000)
                "every started execution eventually owns a durable cancellation")
            (is (= [:cancelled :cancelled :cancelled]
                   (mapv #(-> (orc/get-tick ctx %) :status)
                         [root-tick-id child-tick-id grandchild-tick-id])))))))))

(deftest parallel-ordinary-delegates-share-one-atomic-root-allowance
  (testing "parallel children cannot each spend the root's single allowance"
    (h/with-async-test-context
      [base-ctx]
      (let [ctx (assoc base-ctx :llm-provider :openrouter)
            build-child
            (fn [name answer-key]
              (let [id (orc/build-workflow!
                        ctx
                        (orc/workflow name
                          (orc/blackboard {answer-key :string})
                          (orc/llm "one-call"
                            :instruction "Return one answer."
                            :reads []
                            :writes [answer-key]
                            :options {:max-retries 0})))]
                (publish! ctx id (str name " budget contract"))
                id))
            left-id (build-child "budget-contract/parallel-left@v1" :left-answer)
            right-id (build-child "budget-contract/parallel-right@v1" :right-answer)
            parent-id
            (orc/build-workflow!
             ctx
             (orc/workflow "budget-contract/parallel-parent@v1"
               (orc/blackboard {:left-answer :string
                                :right-answer :string})
               (orc/parallel "parallel-delegates"
                 {:success-policy :all :failure-policy :any}
                 (orc/delegate "left"
                   :target-sheet-id left-id
                   :reads []
                   :writes [:left-answer]
                   :timeout-ms 3000)
                 (orc/delegate "right"
                   :target-sheet-id right-id
                   :reads []
                   :writes [:right-answer]
                   :timeout-ms 3000))))
            _ (publish! ctx parent-id "parallel parent budget contract")
            root-tick-id (random-uuid)
            provider-calls (atom 0)]
        (with-redefs [llm/predict
                      (fn [& _]
                        (swap! provider-calls inc)
                        (Thread/sleep 100)
                        {:outputs {:left-answer "left"
                                   :right-answer "right"}
                         :usage {:prompt-tokens 1
                                 :completion-tokens 1
                                 :total-tokens 2}})]
          (let [result (orc/execute ctx parent-id {}
                                    :tick-id root-tick-id
                                    :use-version 1
                                    :timeout-ms 10000
                                    :llm-call-budget 1)
                child-starts (filterv #(and (= :sheet/tree-tick-started
                                                (:event/type %))
                                            (= root-tick-id (:parent-tick-id %)))
                                      (h/read-all-events ctx))
                child-tick-ids (mapv :tick-id child-starts)
                expected-options {:llm-call-budget 1
                                  :llm-budget-root-tick-id root-tick-id
                                  :llm-budget-root-sheet-id parent-id}]
            (is (= 2 (count child-tick-ids)))
            (is (every? #(= expected-options
                            (select-keys
                             (:options (orc/get-tick-execution-context ctx %))
                             (keys expected-options)))
                        child-tick-ids))
            (is (= 1 @provider-calls))
            (is (true? (:cancelled? result)) (pr-str result))
            (is (h/settle-until!
                 #(every? (fn [id]
                            (contains? #{:completed :cancelled}
                                       (:status (orc/get-tick ctx id))))
                          child-tick-ids)
                 :timeout-ms 5000))
            (let [all-events (h/read-all-events ctx)
                  terminal-count
                  (fn [id]
                    (count (filter #(and (= id (:tick-id %))
                                         (contains? #{:sheet/tree-tick-completed
                                                      :sheet/tick-cancelled}
                                                    (:event/type %)))
                                   all-events)))]
              (is (= 1 (terminal-count root-tick-id)))
              (is (every? #(= 1 (terminal-count %)) child-tick-ids)))))))))
