(ns ai.obney.orc.orc-service.ev4q-researcher-judge-attachment-inspection-test
  "Independent EV-4Q probe for command-authored researcher judge fidelity."
  (:require [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(deftest command-authored-researcher-judge-attachment-survives-publish
  (testing "a supported researcher attachment has the same export and immutable representations"
    (h/with-async-test-context [ctx]
      (let [workflow (orc/workflow
                      "ev4q-inspection/researcher-judge-attachment"
                      (orc/blackboard {:question :string :answer :string})
                      (orc/judges
                       {:quality {:type :grounding
                                  :criteria "Research must remain grounded."}})
                      (orc/repl-researcher "researcher"
                        :instruction "Research and answer."
                        :reads [:question]
                        :writes [:answer]
                        :model "test/researcher"
                        :rlm {:recursive? true}))
            sheet-id (orc/build-workflow! ctx workflow)
            node-id (:id (orc/get-root-node ctx sheet-id))
            attach-result (h/run-and-apply!
                           ctx
                           (h/make-set-node-judges-command
                            sheet-id node-id ["quality"]))
            exported (orc/export-sheet ctx sheet-id)
            publish-result (h/run-and-apply!
                            ctx
                            (h/make-publish-version-command
                             sheet-id :description "researcher judge fidelity"))
            immutable (orc/get-version ctx sheet-id 1)]
        (is (not (h/is-anomaly? attach-result)) (str attach-result))
        (is (= ["quality"] (:judges (orc/get-root-node ctx sheet-id)))
            "control: the public command landed the researcher attachment")
        (is (= ["quality"] (get-in exported [:nodes :judges]))
            "portable export retains the command-authored attachment")
        (is (not (h/is-anomaly? publish-result)) (str publish-result))
        (is (= ["quality"] (get-in immutable [:snapshot :nodes :judges]))
            "immutable v1 must retain the same supported attachment")))))
