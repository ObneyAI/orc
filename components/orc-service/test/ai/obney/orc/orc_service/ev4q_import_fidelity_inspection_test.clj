(ns ai.obney.orc.orc-service.ev4q-import-fidelity-inspection-test
  "Independent EV-4Q export/import inventory probe."
  (:require [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(deftest exported-judge-declarations-and-attachments-survive-public-import
  (testing "portable import retains both a node attachment and its declaration"
    (h/with-async-test-context [source-ctx]
      (let [expected-judges {:quality {:type :grounding
                                       :criteria "Portable criteria."
                                       :weight 0}}
            workflow (orc/workflow
                      "ev4q/import-judge-fidelity"
                      (orc/blackboard {:question :string :answer :string})
                      (orc/judges expected-judges)
                      (orc/llm "answer"
                        :instruction "Answer."
                        :reads [:question]
                        :writes [:answer]
                        :judges ["quality"]))
            source-id (orc/build-workflow! source-ctx workflow)
            exported (orc/export-sheet source-ctx source-id)]
        (is (= expected-judges (:judges-schema exported)))
        (is (= ["quality"] (get-in exported [:nodes :judges])))
        (h/with-async-test-context [target-ctx]
          (let [target-id (orc/import-sheet target-ctx exported)
                round-tripped (orc/export-sheet target-ctx target-id)]
            (is (= expected-judges (:judges-schema round-tripped))
                "public import must recreate the exported declarations")
            (is (= ["quality"] (get-in round-tripped [:nodes :judges]))
                "public import must reattach the exported judge names")))))))
