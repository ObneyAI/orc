(ns ai.obney.orc.ontology.ev6-default-safety-cap-inspection-test
  "Inspection regression: an accepted Evolution run without an enforced
   CQ-intervention limit still reaches ORC's default safety cap. That durable
   root failure must produce the same immutable Evolution safety-cap Terminal
   account as an explicitly configured cap."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.ev6-execution-safety-cap-test :as fixture]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest default-execution-safety-cap-produces-a-domain-terminal-account
  (testing "the default ORC cap remains cause-shaped when CQ budget is absent"
    (h/with-async-test-context [ctx]
      (reset! fixture/safety-ticks 0)
      (#'fixture/publish-capped-loop! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 default safety-cap inspection "
                              (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            request
            (assoc (#'fixture/request ontology-id run-id)
                   :budget {:limits [{:dimension :model-calls
                                      :amount 3
                                      :enforcement :enforced}]})
            result (ontology/run-evolution! ctx request)
            run (ontology/get-evolver-run ctx run-id)
            tick (orc/get-tick ctx (:trace-id result))
            terminals
            (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :types #{:ontology/evolution-run-terminal}
                            :tags #{[:evolution-run run-id]}}))]
        (is (= :failure (:status result)) (pr-str result))
        (is (= {:status :completed :root-status :failure :iteration 10}
               (select-keys tick [:status :root-status :iteration]))
            "the real ORC default cap is the durable execution cause")
        (is (= {:lifecycle :terminal
                :outcome :failed
                :termination-reason :execution-safety-cap-reached}
               (select-keys run [:lifecycle :outcome :termination-reason]))
            (pr-str run))
        (is (string? (:completed-at run)))
        (is (= 1 (count terminals)) (pr-str terminals))))))
