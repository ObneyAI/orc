(ns ai.obney.orc.orc-service.published-node-configuration-contract-test
  "Propagated EV-4Q contract for immutable published-node configuration.

   Generated tests are contract. Do not weaken them merely to make the
   implementation pass.

   Allium obligations:
   - entity-fields.NodeConfiguration
   - entity-fields.WorkflowVersion
   - rule-success.PublishWorkflow
   - rule-success.StartWorkflowExecution
   - rule-success.ReplResearcherEmitsTree"
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def researcher-fields
  [:instruction :reads :writes :model :mcp-tools :browser-tools
   :max-iterations :rlm :context :timeout-ms :options])

(deftest published-recursive-researcher-retains-configuration-and-executes-v1
  (testing "the immutable snapshot and exact-version runtime share the authored researcher contract"
    (h/with-async-test-context [ctx]
      (let [expected {:instruction "Research the supplied question and finalize the answer."
                      :reads [:question]
                      :writes [:answer]
                      :model "test/researcher"
                      :mcp-tools ["memory/search"]
                      :browser-tools ["snapshot"]
                      :max-iterations 2
                      :rlm {:recursive? false
                            :auto-classify? false
                            :debug? false
                            :available-code-nodes ""}
                      :context {:tree-id "published-researcher"
                                :top-k 0}
                      :timeout-ms 4321
                      :options {:temperature 0
                                :validate? false}}
            workflow
            (orc/workflow "published-node-configuration/researcher"
              (orc/blackboard {:question :string :answer :string})
              (orc/repl-researcher "researcher"
                :instruction (:instruction expected)
                :reads (:reads expected)
                :writes (:writes expected)
                :model (:model expected)
                :mcp-tools (:mcp-tools expected)
                :browser-tools (:browser-tools expected)
                :max-iterations (:max-iterations expected)
                :rlm (:rlm expected)
                :context (:context expected)
                :timeout-ms (:timeout-ms expected)
                :options (:options expected)))
            sheet-id (orc/build-workflow! ctx workflow)
            publish-result
            (h/run-and-apply!
             ctx
             (h/make-publish-version-command
              sheet-id :description "EV-4Q researcher configuration"))
            version (orc/get-version ctx sheet-id 1)
            snapshot-node (get-in version [:snapshot :nodes])]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= expected (select-keys snapshot-node researcher-fields))
            "the public immutable version retains every authored field")
        (with-redefs [llm/predict
                      (fn [_provider _module _inputs _options]
                        {:outputs {:code "(final! {:answer \"published-v1\"})"}
                         :usage {:prompt-tokens 1
                                 :completion-tokens 1
                                 :total-tokens 2}})]
          (let [result (orc/execute ctx sheet-id {:question "What survives publish?"}
                                    :use-version 1 :timeout-ms 15000)
                family (get-in
                        (h/run-query ctx {:query/name :sheet/get-trace-family
                                          :trace-id (:trace-id result)})
                        [:query/result :traces])
                trace (get-in
                       (h/run-query ctx {:query/name :sheet/get-trace
                                         :trace-id (:trace-id result)})
                       [:query/result :trace])]
            (is (= :success (:status result)) (str result))
            (is (= 1 (:executed-version result)))
            (is (= "published-v1" (get-in result [:outputs :answer])))
            (is (uuid? (:trace-id result)))
            (is (= 1 (count family)))
            (is (= 1 (:version-number trace)))))))))
