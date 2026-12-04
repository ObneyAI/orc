(ns ai.obney.orc.orc-service.ev4q-judge-definition-inspection-test
  (:require [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(deftest published-workflow-preserves-the-declarations-behind-node-judge-names
  (testing "an immutable node attachment is backed by immutable judge definitions"
    (h/with-async-test-context [ctx]
      (let [expected {:quality-v1 {:type :grounding
                                   :criteria "Version one grounding criteria."
                                   :weight 0}
                      :quality-v2 {:type :instruction-following
                                   :criteria "A later draft alternative."
                                   :weight 1}}
            workflow (orc/workflow
                      "ev4q-inspection/versioned-judge-definitions"
                      (orc/blackboard {:question :string :answer :string})
                      (orc/judges expected)
                      (orc/llm "answer"
                        :instruction "Answer the question."
                        :reads [:question]
                        :writes [:answer]
                        :judges ["quality-v1"]))
            sheet-id (orc/build-workflow! ctx workflow)
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "judge definition v1"))
            exported (orc/export-sheet ctx sheet-id)
            immutable (orc/get-version ctx sheet-id 1)]
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= expected (:judges-schema exported))
            "export must carry the declarations referenced by exported nodes")
        (is (= expected (get-in immutable [:snapshot :judges-schema]))
            "published v1 must own the declarations needed to interpret its node attachments")
        (is (= ["quality-v1"]
               (get-in immutable [:snapshot :nodes :judges]))
            "the immutable attachment identifies the v1 declaration")))))
