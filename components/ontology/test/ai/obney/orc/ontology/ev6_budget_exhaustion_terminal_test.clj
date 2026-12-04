(ns ai.obney.orc.ontology.ev6-budget-exhaustion-terminal-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.ev6-budgeted-stage-wrapper-test :as wrapper]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cognitect.anomalies :as anom]))

(defn- run-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :tags #{[:evolution-run run-id]}})))

(deftest exhausted-wrapper-records-cause-before-one-immutable-terminal-account
  (testing "the rejected next child yields partial/evolution-budget-exhausted"
    (h/with-async-test-context [ctx]
      (reset! wrapper/stage-effects 0)
      (#'wrapper/publish-fixture! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 exhaustion " (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (#'wrapper/request ontology-id run-id))
            run (ontology/get-evolver-run ctx run-id)
            events (run-events ctx run-id)
            exhaustion-events
            (filterv #(= :ontology/evolution-budget-exhausted (:event/type %))
                     events)
            terminal-events
            (filterv #(= :ontology/evolution-run-terminal (:event/type %)) events)
            root-trace-id (:execution-trace-id run)
            wrapper-traces
            (mapv :tick-id
                  (filter #(and (= :sheet/tree-tick-started (:event/type %))
                                (= root-trace-id (:parent-tick-id %)))
                          (h/read-all-events ctx)))
            rejected-trace-id (last wrapper-traces)
            first-account
            (select-keys run [:lifecycle :outcome :termination-reason
                              :failed-stage :completed-at
                              :execution-trace-id])
            late-result
            (ontology/reserve-evolution-budget!
             ctx {:command/id (random-uuid)
                  :run-id run-id
                  :dimension :model-calls
                  :amount 1
                  :execution-trace-id rejected-trace-id})
            final-account
            (select-keys (ontology/get-evolver-run ctx run-id)
                         [:lifecycle :outcome :termination-reason
                          :failed-stage :completed-at
                          :execution-trace-id])
            final-events (run-events ctx run-id)]
        (is (= :failure (:status result)) (pr-str result))
        (is (= {:lifecycle :terminal
                :outcome :partial
                :termination-reason :evolution-budget-exhausted
                :failed-stage nil
                :execution-trace-id (:trace-id result)}
               (dissoc first-account :completed-at))
            (pr-str first-account))
        (is (string? (:completed-at first-account)))
        (is (= 1 (count exhaustion-events)) (pr-str events))
        (is (= 1 (count terminal-events)) (pr-str events))
        (is (< (.indexOf events (first exhaustion-events))
               (.indexOf events (first terminal-events)))
            "durable exhaustion evidence precedes the Terminal account")
        (is (= ::anom/conflict (::anom/category late-result))
            (pr-str late-result))
        (is (= first-account final-account)
            "late competing evidence cannot rewrite the first terminal account")
        (is (= 1 (count (filter #(= :ontology/evolution-run-terminal
                                    (:event/type %))
                                final-events))))
        (is (= 1 @wrapper/stage-effects)
            "the exhausted child never starts reusable work")))))
