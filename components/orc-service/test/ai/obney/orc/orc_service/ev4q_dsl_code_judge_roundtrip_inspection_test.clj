(ns ai.obney.orc.orc-service.ev4q-dsl-code-judge-roundtrip-inspection-test
  "Independent EV-4Q generated-DSL portability contract."
  (:require [ai.obney.orc.orc-service.core.dsl :as dsl]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(deftest generated-dsl-retains-judge-declarations-and-leaf-attachments
  (testing "DSL code rebuilds equivalent behavior under a fresh workflow identity"
    (h/with-test-context [ctx]
      (let [workflow
            (dsl/workflow
             "ev4q/dsl-judges-source"
             (dsl/blackboard {:question :string :answer :string})
             (dsl/judges {:quality {:type :grounding
                                    :criteria "The answer must be grounded."
                                    :weight 0}})
             (dsl/llm "answer"
               :instruction "Answer the question."
               :reads [:question]
               :writes [:answer]
               :judges ["quality"]))
            source-id (dsl/build-workflow! ctx workflow)
            before (dsl/export-sheet ctx source-id)
            generated-source (dsl/export-to-dsl before :pretty? false)
            regenerated
            (-> (binding [*ns* (find-ns 'ai.obney.orc.orc-service.core.dsl)]
                  (eval (read-string generated-source)))
                (assoc :workflow-name "ev4q/dsl-judges-target"))
            target-id (dsl/build-workflow! ctx regenerated)
            after (dsl/export-sheet ctx target-id)]
        (is (= (:judges-schema before) (:judges-schema after))
            generated-source)
        (is (= (get-in before [:nodes :judges])
               (get-in after [:nodes :judges]))
            generated-source)
        (is (= {:blackboard-schema (:blackboard-schema before)
                :judges-schema (:judges-schema before)
                :node (dissoc (:nodes before) :id)}
               {:blackboard-schema (:blackboard-schema after)
                :judges-schema (:judges-schema after)
                :node (dissoc (:nodes after) :id)})
            generated-source)))))
