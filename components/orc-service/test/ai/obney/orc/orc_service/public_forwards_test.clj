(ns ai.obney.orc.orc-service.public-forwards-test
  "Functions consumers need are reachable through the public interface and
   behave exactly as the internal functions do."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.core.logic :as logic]))

(def ^:private blackboard
  {:topic {:key :topic :schema :string :value "ontologies" :version 1}
   :summary {:key :summary :schema :string :version 1}
   :missing-value {:key :missing-value :schema :string :version 1}})

(def ^:private node
  {:name "summarize"
   :instruction "Summarize the topic."
   :reads [:topic :missing-value]
   :writes [:summary]})

(deftest sheet-and-node-ids-are-public
  (testing "ids derived from names match the internal functions"
    (is (= (logic/sheet-id-for-name "demo") (sheet/sheet-id-for-name "demo")))
    (let [sheet-id (sheet/sheet-id-for-name "demo")]
      (is (uuid? sheet-id))
      (is (= (logic/node-id-for-name sheet-id "root")
             (sheet/node-id-for-name sheet-id "root"))))))

(deftest exec-context-is-public
  (let [inputs {:ai.obney.orc.orc-service.core.todo-processors/map-each-index 2
                :unrelated 1}]
    (is (= (logic/exec-context inputs) (sheet/exec-context inputs)))
    (is (= {:ai.obney.orc.orc-service.core.todo-processors/map-each-index 2}
           (sheet/exec-context inputs)))
    (is (= {} (sheet/exec-context nil)))))

(deftest build-module-and-gather-inputs-are-public
  (testing "build-module"
    (let [module (sheet/build-module node blackboard)]
      (is (= (logic/build-module node blackboard) module))
      (is (= "Summarize the topic." (:instructions module)))
      (is (= 2 (count (:inputs module))))))
  (testing "gather-inputs skips declared entries that have no value"
    (is (= {:topic "ontologies"} (sheet/gather-inputs node blackboard)))
    (is (= (logic/gather-inputs node blackboard)
           (sheet/gather-inputs node blackboard)))))
