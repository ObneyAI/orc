(ns ai.obney.orc.evaluation.scripted-judge-test
  "A node with an attached built-in score-only judge runs against a scripted
   provider: the first reply answers the node, the second answers the judge, and
   the assessment records the scripted band."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private rubric
  {:criterion "Is the category the one a support agent would choose?"
   :stance "Be strict."
   :bands {1 "Wrong category."
           2 "Defensible, but not the best category."
           3 "The category a support agent would choose."}
   :feedback :none})

(def ^:private workflow
  (sheet/workflow "scripted-judged-triage"
    (sheet/blackboard {:ticket-message :string :category :string})
    (sheet/judges {:category-check {:type :instruction-following
                                    :rubric rubric
                                    :purposes #{:monitoring}}})
    (sheet/llm "classify"
      :instruction "Classify the ticket into one category."
      :reads [:ticket-message]
      :writes [:category]
      :judges ["category-check"])))

(deftest an-attached-score-only-judge-is-answered-by-the-scripted-provider
  (sheet/register-provider! :scripted-judge
                            {:provider :scripted :replies [{:category "billing"} {:band "2"}]})
  (h/with-async-test-context [ctx {:context {:llm-provider :scripted-judge}}]
    (let [sheet-id (sheet/build-workflow! ctx workflow)
          result (sheet/execute ctx sheet-id {:ticket-message "URGENT: billing error."})
          settled? #(seq (filter (fn [a] (not= :pending (:status a)))
                                 (evaluation/get-assessments ctx {:sheet-id sheet-id})))]
      (is (= "billing" (get-in result [:outputs :category])))
      (is (h/settle-until! settled? :timeout-ms 60000))
      (let [[assessment] (evaluation/get-assessments ctx {:sheet-id sheet-id :status :scored})]
        (is (= :scored (:status assessment)) (pr-str assessment))
        (is (= 2 (:band assessment)))
        (is (= 0.5 (:score assessment)))
        (is (= 2 (count (sheet/scripted-provider-requests :scripted-judge))))))))
