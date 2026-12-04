(ns ai.obney.orc.orc-service.ev4q-leaf-tools-roundtrip-inspection-test
  "Independent EV-4Q public tools export/import contract."
  (:require [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(deftest command-authored-leaf-tools-survive-export-publish-and-import
  (testing "a supported executor tool list is portable and immutable"
    (h/with-async-test-context [source-ctx]
      (let [workflow (orc/workflow
                      "ev4q/leaf-tools-roundtrip"
                      (orc/blackboard {:question :string :answer :string})
                      (orc/llm "answer"
                        :instruction "Answer with the configured tool."
                        :reads [:question]
                        :writes [:answer]))
            sheet-id (orc/build-workflow! source-ctx workflow)
            node-id (:id (orc/get-root-node source-ctx sheet-id))
            configure-result
            (h/run-and-apply!
             source-ctx
             (h/make-set-node-executor-command
              sheet-id node-id :ai :tools [:search]))
            draft (orc/get-root-node source-ctx sheet-id)
            exported (orc/export-sheet source-ctx sheet-id)
            publish-result
            (h/run-and-apply!
             source-ctx
             (h/make-publish-version-command
              sheet-id :description "EV-4Q leaf tools"))
            immutable (get-in (orc/get-version source-ctx sheet-id 1)
                              [:snapshot :nodes])]
        (is (nil? (:cognitect.anomalies/category configure-result))
            (str configure-result))
        (is (= [:search] (:tools draft)))
        (is (= [:search] (get-in exported [:nodes :tools])))
        (is (nil? (:cognitect.anomalies/category publish-result))
            (str publish-result))
        (is (= [:search] (:tools immutable)))
        (h/with-async-test-context [target-ctx]
          (let [target-id (orc/import-sheet target-ctx exported)
                round-tripped (orc/get-root-node target-ctx target-id)]
            (is (= [:search] (:tools round-tripped)))))))))
