(ns ai.obney.orc.orc-service.ev4q-researcher-default-judge-presence-inspection-test
  "Independent EV-4Q probe for the presence-sensitive researcher judge contract."
  (:require [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(defn- researcher-workflow [name]
  (orc/workflow name
    (orc/blackboard {:question :string :answer :string})
    (orc/repl-researcher "researcher"
      :instruction "Answer once."
      :reads [:question]
      :writes [:answer]
      :model "test/researcher"
      :max-iterations 1
      :rlm {:recursive? false})))

(defn- publish-and-execute! [ctx sheet-id]
  (let [published (h/run-and-apply!
                   ctx
                   (h/make-publish-version-command
                    sheet-id :description "judge-presence contract"))]
    (is (not (h/is-anomaly? published)) (str published))
    (with-redefs [llm/predict
                  (fn [_provider _module _inputs _options]
                    {:outputs {:code "(final! {:answer \"ok\"})"}})]
      (orc/execute ctx sheet-id {:question "question"}
                   :use-version 1 :timeout-ms 15000))))

(deftest published-researcher-distinguishes-absent-from-explicit-empty-judges
  (testing "published parsing does not turn absence into explicit default suppression"
    (h/with-async-test-context [ctx]
      (let [default-sheet-id
            (orc/build-workflow!
             ctx (researcher-workflow
                  "ev4q-inspection/published-default-judge-presence"))
            default-draft (orc/get-root-node ctx default-sheet-id)
            default-result (publish-and-execute! ctx default-sheet-id)
            default-context
            (orc/get-tick-execution-context ctx (:trace-id default-result))
            default-node
            (get-in default-context [:nodes-by-id (:root-node-id default-context)])

            empty-sheet-id
            (orc/build-workflow!
             ctx (researcher-workflow
                  "ev4q-inspection/published-empty-judge-presence"))
            empty-node-id (:id (orc/get-root-node ctx empty-sheet-id))
            attached (h/run-and-apply!
                      ctx
                      (h/make-set-node-judges-command
                       empty-sheet-id empty-node-id []))
            empty-result (publish-and-execute! ctx empty-sheet-id)
            empty-context
            (orc/get-tick-execution-context ctx (:trace-id empty-result))
            empty-node
            (get-in empty-context [:nodes-by-id (:root-node-id empty-context)])]
        (is (= :success (:status default-result)) (str default-result))
        (is (not (contains? default-draft :judges))
            "control: the unaffiliated draft leaves the judge field absent")
        (is (not (contains? default-node :judges))
            "absence must survive published parsing so opt-in defaults remain eligible")
        (is (not (h/is-anomaly? attached)) (str attached))
        (is (= :success (:status empty-result)) (str empty-result))
        (is (contains? empty-node :judges)
            "an explicit empty attachment must remain present")
        (is (= [] (:judges empty-node))
            "explicit empty is the intentional default-suppression value")))))
