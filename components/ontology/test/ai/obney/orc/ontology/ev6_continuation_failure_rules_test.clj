(ns ai.obney.orc.ontology.ev6-continuation-failure-rules-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev5a-linked-terminal-contract-test :as terminal-fixture]
            [ai.obney.orc.ontology.ev6-budgeted-stage-wrapper-test :as budget-fixture]
            [ai.obney.orc.ontology.ev6-native-cq-retick-test :as cq-fixture]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def domain-bound-effects (atom 0))

(defn record-domain-bound-intervention [_]
  {:domain-bound-effects (swap! domain-bound-effects inc)})

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- evolution-request [ontology-id run-id cq-limit]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Stop a failed CQ continuation at its domain bound"
   :sources [{:type :csv :path "fixtures/ev6-continuation-failures.csv"}]
   :budget {:limits [{:dimension :model-calls
                      :amount 2
                      :enforcement :enforced}
                     {:dimension :cq-interventions
                      :amount cq-limit
                      :enforcement :enforced}]}
   :retrieval-profile
   {:name "default"
    :signals [{:signal :graph-bfs :requirement :mandatory}]}
   :mandatory-stages
   #{:survey :requirements :vocabulary :model :extraction :reconcile
     :axiom-tbox :validation :cq-evaluation :fragmentation-check :export}})

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-6 continuation failures " (random-uuid))
         :scope :custom})))

(defn- publish-domain-bound-loop! [ctx]
  (let [stage-id
        (orc/build-workflow!
         ctx
         (orc/workflow "ontology-evolution/domain-bound-intervention@v1"
           (orc/blackboard {:domain-bound-effects :int})
           (orc/code "record-domain-bound-intervention"
             :fn "ai.obney.orc.ontology.ev6-continuation-failure-rules-test/record-domain-bound-intervention"
             :reads [] :writes [:domain-bound-effects])))
        _ (publish! ctx stage-id "EV-6 domain-bound intervention")
        wrapper-id
        (orc/build-workflow!
         ctx
         (ontology/evolution-budgeted-stage-workflow
          {:name "ontology-evolution/domain-bound-wrapper@v1"
           :target-sheet-id stage-id
           :dimension :cq-interventions
           :amount 1
           :blackboard-schema {:domain-bound-effects :int}
           :reads []
           :writes [:domain-bound-effects]
           :timeout-ms 5000}))
        _ (publish! ctx wrapper-id "EV-6 domain-bound wrapper")
        parent-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map [:limits [:vector [:map
                                              [:dimension :keyword]
                                              [:amount :int]
                                              [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map [:name :string]
              [:signals [:vector [:map
                                  [:signal :keyword]
                                  [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :iterations-used :int
             :domain-bound-effects :int})
           (orc/fallback "failed-cq-domain-loop"
             (orc/sequence "continue-below-domain-bound"
               (orc/condition "below-one-domain-iteration"
                 :check {:key :iterations-used :op :not-equals :value 1})
               (orc/delegate "bounded-cq-intervention"
                 :target-sheet-id wrapper-id
                 :reads [:evolution-run-id]
                 :writes [:iterations-used :domain-bound-effects]
                 :timeout-ms 5000)
               (orc/condition "request-bounded-root-retick"
                 :check {:key :iterations-used :op :equals :value -1
                         :on-fail :running}))
             (orc/sequence "stop-failed-cq-at-domain-bound"
               (orc/condition "at-one-domain-iteration"
                 :check {:key :iterations-used :op :equals :value 1})
               (orc/condition "fail-without-another-retick"
                 :check {:key :iterations-used :op :equals :value -1})))))
        _ (publish! ctx parent-id "EV-6 failed CQ domain-bound loop")]
    parent-id))

(defn- root-start-count [ctx trace-id]
  (count
   (filter #(and (= :sheet/tree-tick-started (:event/type %))
                 (= trace-id (:tick-id %)))
           (h/read-all-events ctx))))

(deftest terminal-evolution-run-cannot-request-a-continuation-retick
  (testing "the running precondition protects iterations, reservations, and root identity"
    (h/with-async-test-context [ctx]
      (#'terminal-fixture/publish-canonical!
       ctx
       "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [ontology-id (#'terminal-fixture/create-ontology! ctx)
            run-id (random-uuid)
            params (#'terminal-fixture/request ontology-id run-id)
            running-call (future (ontology/run-evolution! ctx params))
            linked (#'terminal-fixture/wait-for-linked-run ctx run-id)
            trace-id (:execution-trace-id linked)]
        (try
          (let [cancelled (ontology/cancel-evolution-run!
                           ctx {:command/id (random-uuid) :run-id run-id})
                before (ontology/get-evolver-run ctx run-id)
                starts-before (root-start-count ctx trace-id)
                retry (ontology/run-evolution! ctx params)
                after (ontology/get-evolver-run ctx run-id)
                starts-after (root-start-count ctx trace-id)]
            (is (= :terminal (:lifecycle before)) (pr-str cancelled))
            (is (= :cancelled (:outcome before)))
            (is (= :cancelled-by-caller (:termination-reason before)))
            (is (= 0 (:iterations-used before)))
            (is (empty? (ontology/get-budget-reservations ctx run-id)))
            (is (= starts-before starts-after)
                "retry joins the existing terminal root without another start")
            (is (= trace-id (:trace-id retry)))
            (is (= (select-keys before [:lifecycle :outcome :termination-reason
                                        :iterations-used :completed-at])
                   (select-keys after [:lifecycle :outcome :termination-reason
                                       :iterations-used :completed-at])))
            (is (not= :running (:status (orc/get-tick ctx trace-id)))))
          (finally
            (future-cancel running-call)))))))

(deftest failed-cq-at-domain-bound-does-not-reserve-or-retick-again
  (testing "the iteration bound blocks continuation while CQ capacity remains"
    (h/with-async-test-context [ctx]
      (reset! domain-bound-effects 0)
      (publish-domain-bound-loop! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (evolution-request ontology-id run-id 2))
            run (ontology/get-evolver-run ctx run-id)
            reservations
            (filterv #(= :cq-interventions (:dimension %))
                     (ontology/get-budget-reservations ctx run-id))
            root-starts
            (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                           (= (:trace-id result) (:tick-id %)))
                     (h/read-all-events ctx))
            exhaustion-events
            (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :types #{:ontology/evolution-budget-exhausted}
                            :tags #{[:evolution-run run-id]}}))]
        (is (= :failure (:status result)) (pr-str result))
        (is (= 1 @domain-bound-effects))
        (is (= 1 (:iterations-used run)) (pr-str run))
        (is (= 1 (count reservations)) (pr-str reservations))
        (is (= [1 2] (mapv #(or (:iteration %) 1) root-starts)))
        (is (= {:status :completed :root-status :failure :iteration 2}
               (select-keys (orc/get-tick ctx (:trace-id result))
                            [:status :root-status :iteration])))
        (is (= 3 (get-in (orc/get-tick-execution-context
                          ctx (:trace-id result))
                         [:options :max-ticks])))
        (is (empty? exhaustion-events)
            "domain bound, not remaining budget, stopped continuation")
        (is (= :running (:lifecycle run))
            "terminal classification for domain CQ exhaustion is outside EV-6")))))

(deftest failed-cq-with-no-remaining-intervention-budget-exhausts-without-retick
  (testing "remaining CQ capacity is required before another whole-root tick"
    (h/with-async-test-context [ctx]
      (reset! cq-fixture/intervention-effects 0)
      (#'cq-fixture/publish-cq-loop! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            params
            (assoc (#'cq-fixture/request ontology-id run-id)
                   :budget {:limits [{:dimension :model-calls
                                      :amount 4
                                      :enforcement :enforced}
                                     {:dimension :cq-interventions
                                      :amount 1
                                      :enforcement :enforced}]})
            result (ontology/run-evolution! ctx params)
            run (ontology/get-evolver-run ctx run-id)
            reservations
            (filterv #(= :cq-interventions (:dimension %))
                     (ontology/get-budget-reservations ctx run-id))
            events (vec (h/read-all-events ctx))
            root-starts
            (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                           (= (:trace-id result) (:tick-id %)))
                     events)
            exhaustion-events
            (filterv #(and (= :ontology/evolution-budget-exhausted
                              (:event/type %))
                           (= run-id (:run-id %)))
                     events)
            terminal-events
            (filterv #(and (= :ontology/evolution-run-terminal
                              (:event/type %))
                           (= run-id (:run-id %)))
                     events)]
        (is (= :failure (:status result)) (pr-str result))
        (is (= 1 @cq-fixture/intervention-effects))
        (is (= 1 (:iterations-used run)) (pr-str run))
        (is (= 1 (count reservations)) (pr-str reservations))
        (is (= [1 2] (mapv #(or (:iteration %) 1) root-starts)))
        (is (= 1 (count exhaustion-events)) (pr-str exhaustion-events))
        (is (= 1 (count terminal-events)) (pr-str terminal-events))
        (is (= {:lifecycle :terminal
                :outcome :partial
                :termination-reason :evolution-budget-exhausted}
               (select-keys run [:lifecycle :outcome :termination-reason])))
        (is (= :failure (:root-status
                         (orc/get-tick ctx (:trace-id result)))))))))

(deftest late-safety-cap-finalization-cannot-rewrite-a-prior-terminal-account
  (testing "the first terminal account wins before competing safety evidence"
    (h/with-async-test-context [ctx]
      (reset! budget-fixture/stage-effects 0)
      (#'budget-fixture/publish-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (#'budget-fixture/request ontology-id run-id))
            trace-id (:trace-id result)
            before
            (select-keys (ontology/get-evolver-run ctx run-id)
                         [:lifecycle :outcome :termination-reason
                          :failed-stage :completed-at :execution-trace-id])
            late-safety
            (cp/process-command
             (assoc ctx :command
                    {:command/id (random-uuid)
                     :command/timestamp (time/now)
                     :command/name :ontology/finalize-evolution-terminal
                     :run-id run-id
                     :execution-trace-id trace-id
                     :cause :execution-safety-cap}))
            after
            (select-keys (ontology/get-evolver-run ctx run-id)
                         [:lifecycle :outcome :termination-reason
                          :failed-stage :completed-at :execution-trace-id])
            terminals
            (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :types #{:ontology/evolution-run-terminal}
                            :tags #{[:evolution-run run-id]}}))]
        (is (= :failure (:status result)) (pr-str result))
        (is (= {:lifecycle :terminal
                :outcome :partial
                :termination-reason :evolution-budget-exhausted
                :failed-stage nil
                :execution-trace-id trace-id}
               (dissoc before :completed-at)))
        (is (string? (:completed-at before)))
        (is (empty? (:events late-safety)) (pr-str late-safety))
        (is (= before after)
            "late safety-cap observation cannot rewrite first terminal bytes")
        (is (= 1 (count terminals)) (pr-str terminals))))))
