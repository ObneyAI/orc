(ns ai.obney.orc.orc-service.ev4q-inspection-test
  (:require [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(deftest published-llm-leaf-preserves-context-and-judge-attachments
  (testing "every public behavior-affecting leaf field crosses export and publish"
    (h/with-async-test-context [ctx]
      (let [expected {:context {:top-k 0
                                :include-patterns false}
                      :judges ["quality"]}
            workflow (orc/workflow
                      "ev4q-inspection/leaf-context-and-judges"
                      (orc/blackboard {:question :string :answer :string})
                      (orc/judges
                       {:quality {:type :grounding
                                  :criteria "The answer must be grounded."}})
                      (orc/llm "answer"
                        :instruction "Answer the question."
                        :reads [:question]
                        :writes [:answer]
                        :context (:context expected)
                        :judges (:judges expected)))
            sheet-id (orc/build-workflow! ctx workflow)
            draft (orc/get-root-node ctx sheet-id)
            exported (get-in (orc/export-sheet ctx sheet-id) [:nodes])
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "EV-4Q inspection"))
            immutable (get-in (orc/get-version ctx sheet-id 1)
                              [:snapshot :nodes])]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= expected (select-keys draft (keys expected)))
            "draft is the control: both authored fields landed")
        (is (= expected (select-keys exported (keys expected)))
            "export must retain both authored fields")
        (is (= expected (select-keys immutable (keys expected)))
            "immutable version must retain both authored fields")))))
