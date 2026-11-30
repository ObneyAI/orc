(ns ai.obney.orc.orc-service.scripted-researcher-test
  "A REPL researcher runs against a scripted provider: its iteration reply is
   the code the researcher evaluates, and `final!` ends the campaign."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest a-researcher-iteration-is-answered-by-the-scripted-provider
  (sheet/register-provider! :scripted-researcher
                            {:provider :scripted
                             :replies [{:reasoning "The answer is known."
                                        :code "(final! {:answer \"42\"})"}]})
  (h/with-async-test-context [ctx {:context {:llm-provider :scripted-researcher}}]
    (let [workflow (sheet/workflow "scripted-researcher"
                     (sheet/blackboard {:question :string :answer :string})
                     (sheet/repl-researcher "researcher"
                       :instruction "Answer the question."
                       :reads [:question]
                       :writes [:answer]
                       :max-iterations 1
                       :rlm {:recursive? true :checkpointed? false}))
          result (sheet/execute ctx (sheet/build-workflow! ctx workflow) {:question "6 x 7?"}
                                :timeout-ms 30000)]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (= "42" (get-in result [:outputs :answer])))
      (is (= 1 (count (sheet/scripted-provider-requests :scripted-researcher)))))))
