(ns ai.obney.orc.ontology.ev6-cross-run-reservation-identity-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.ev6-budget-reservation-validation-test :as fixture]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cognitect.anomalies :as anom]))

(deftest one-reservation-command-identity-owns-one-tenant-wide-fact
  (testing "simultaneous cross-run reuse cannot append two reservation facts"
    (h/with-async-test-context [ctx]
      (#'fixture/publish-canonical-with-child!
       ctx
       "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (#'fixture/create-ontology! ctx)
            run-a (random-uuid)
            run-b (random-uuid)
            result-a (ontology/run-evolution!
                      ctx (#'fixture/request ontology-id run-a 2))
            result-b (ontology/run-evolution!
                      ctx (#'fixture/request ontology-id run-b 2))
            child-a (#'fixture/child-trace-id ctx (:trace-id result-a))
            child-b (#'fixture/child-trace-id ctx (:trace-id result-b))
            command-id (random-uuid)
            start (promise)
            reserve (fn [run-id trace-id]
                      @start
                      (ontology/reserve-evolution-budget!
                       ctx {:command/id command-id
                            :run-id run-id
                            :dimension :model-calls
                            :amount 1
                            :execution-trace-id trace-id}))
            left (future (reserve run-a child-a))
            right (future (reserve run-b child-b))]
        (deliver start true)
        (let [results [@left @right]
              accepted-index (first (keep-indexed
                                     #(when-not (::anom/category %2) %1)
                                     results))
              accepted-run (if (= 0 accepted-index) run-a run-b)
              accepted-trace (if (= 0 accepted-index) child-a child-b)
              retry (ontology/reserve-evolution-budget!
                     ctx {:command/id command-id
                          :run-id accepted-run
                          :dimension :model-calls
                          :amount 1
                          :execution-trace-id accepted-trace})
              reservations (concat
                            (ontology/get-budget-reservations ctx run-a)
                            (ontology/get-budget-reservations ctx run-b))
              identity-events
              (into []
                    (es/read (:event-store ctx)
                             {:tenant-id (:tenant-id ctx)
                              :types #{:ontology/evolution-budget-reserved}
                              :tags #{[:evolution-budget-reservation
                                       command-id]}}))]
          (is (= [:success :success] (mapv :status [result-a result-b])))
          (is (every? uuid? [child-a child-b]))
          (is (= 1 (count (remove ::anom/category results))) (pr-str results))
          (is (= 1 (count (filter #(= ::anom/conflict
                                     (::anom/category %))
                                  results)))
              (pr-str results))
          (is (= 1 (count reservations)) (pr-str reservations))
          (is (= 1 (count identity-events)) (pr-str identity-events))
          (is (empty? (:events retry)) (pr-str retry)))))))
