(ns ai.obney.orc.ontology.ev4-projection-visibility-test
  "EV-4 regression for a CAS loser whose accepted run projection is delayed."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.ev4-retry-safe-mutation-test :as retry-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest cas-loser-bounds-wait-for-the-durable-accepted-run-projection
  (testing "a temporarily stale projection does not turn an accepted retry into conflict"
    (h/with-async-test-context [ctx]
      (#'retry-test/publish-canonical! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name "EV-4 projection visibility fixture" :scope :custom}))
            run-id (random-uuid)
            request (#'retry-test/request ontology-id run-id)
            first-result (ontology/run-evolution! ctx request)
            original-get rm/get-evolver-run
            reads (atom 0)
            retry-result
            (with-redefs [rm/get-evolver-run
                          (fn [read-ctx requested-run-id]
                            (if (<= (swap! reads inc) 4)
                              nil
                              (original-get read-ctx requested-run-id)))]
              (ontology/run-evolution! ctx request))]
        (is (= :success (:status first-result)))
        (is (= :success (:status retry-result)) (str retry-result))
        (is (= (:trace-id first-result) (:trace-id retry-result)))
        (is (= 1 (count (ontology/get-source-passes ctx run-id))))))))
