(ns ai.obney.orc.ontology.ev6-budget-reservation-validation-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cognitect.anomalies :as anom]))

(def sources [{:type :csv :path "fixtures/ev6-reservation-validation.csv"}])
(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})
(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(defn slow-child [_]
  (Thread/sleep 5000)
  {:child-finished true})

(defn marker-child [_]
  {:child-finished true})

(def reservation-precedence-release (atom nil))

(defn held-child [_]
  (let [release @reservation-precedence-release]
    (when-not release
      (throw (ex-info "Reservation precedence fixture is not armed" {})))
    @release
    {:child-finished true}))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-canonical-with-child! [ctx child-fn]
  (let [child-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/validated-stage@" (random-uuid))
           (orc/blackboard {:child-finished :boolean})
           (orc/code "stage-work" :fn child-fn
             :reads [] :writes [:child-finished])))
        _ (publish! ctx child-id "EV-6 reservation validation child")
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
             :child-finished :boolean})
           (orc/delegate "validated-stage"
             :target-sheet-id child-id
             :reads [] :writes [:child-finished]
             :timeout-ms 10000)))
        _ (publish! ctx parent-id "EV-6 reservation validation parent")]
    parent-id))

(defn- publish-canonical-with-two-held-children! [ctx]
  (let [child-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/held-stage@" (random-uuid))
           (orc/blackboard {:child-finished :boolean})
           (orc/code "held-stage-work"
             :fn "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/held-child"
             :reads [] :writes [:child-finished])))
        _ (publish! ctx child-id "EV-6 reservation precedence held child")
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
             :child-finished :boolean})
           (orc/parallel "held-focal-traces"
             (orc/delegate "held-focal-a"
               :target-sheet-id child-id
               :reads [] :writes [:child-finished]
               :timeout-ms 10000)
             (orc/delegate "held-focal-b"
               :target-sheet-id child-id
               :reads [] :writes [:child-finished]
               :timeout-ms 10000))))
        _ (publish! ctx parent-id "EV-6 reservation precedence parent")]
    parent-id))

(defn- publish-canonical-identity-wrapper! [ctx]
  (let [child-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/identity-stage@" (random-uuid))
           (orc/blackboard {:child-finished :boolean})
           (orc/code "identity-stage-work"
             :fn "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child"
             :reads [] :writes [:child-finished])))
        _ (publish! ctx child-id "EV-6 reservation identity child")
        wrapper-definition
        (ontology/evolution-budgeted-stage-workflow
         {:name (str "ontology-evolution/identity-wrapper@" (random-uuid))
          :target-sheet-id child-id
          :dimension :model-calls
          :amount 1
          :blackboard-schema {:child-finished :boolean}
          :reads []
          :writes [:child-finished]
          :timeout-ms 5000})
        reservation-node
        (some #(when (= "reserve-parent-evolution-budget" (:name %)) %)
              (tree-seq (comp seq :children)
                        :children
                        (:root-node wrapper-definition)))
        wrapper-declares-reservation-id?
        (= :uuid
           (get-in wrapper-definition
                   [:blackboard-schema :budget-reservation-id]))
        reservation-node-writes-id?
        (contains? (set (:writes reservation-node)) :budget-reservation-id)
        wrapper-id
        (orc/build-workflow! ctx wrapper-definition)
        _ (publish! ctx wrapper-id "EV-6 reservation identity wrapper")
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
             :budget-reservation-id :uuid
             :child-finished :boolean})
           (orc/delegate "identity-budget-wrapper"
             :target-sheet-id wrapper-id
             :reads [:evolution-run-id]
             :writes (cond-> [:child-finished]
                       (and wrapper-declares-reservation-id?
                            reservation-node-writes-id?)
                       (conj :budget-reservation-id))
             :timeout-ms 10000)))
        _ (publish! ctx parent-id "EV-6 reservation identity parent")]
    {:parent-id parent-id
     :wrapper-definition wrapper-definition
     :reservation-node reservation-node}))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-6 reservation validation " (random-uuid))
         :scope :custom})))

(defn- request [ontology-id run-id amount]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Validate parent reservation rejection"
   :sources sources
   :budget {:limits [{:dimension :model-calls
                      :amount amount
                      :enforcement :enforced}]}
   :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages})

(defn- child-trace-id [ctx root-trace-id]
  (some #(when (and (= :sheet/tree-tick-started (:event/type %))
                    (= root-trace-id (:parent-tick-id %)))
           (:tick-id %))
        (h/read-all-events ctx)))

(defn- child-trace-ids [ctx root-trace-id]
  (->> (h/read-all-events ctx)
       (keep #(when (and (= :sheet/tree-tick-started (:event/type %))
                         (= root-trace-id (:parent-tick-id %)))
                (:tick-id %)))
       distinct
       (sort-by str)
       vec))

(defn- reservation-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/evolution-budget-reserved}
                  :tags #{[:evolution-run run-id]}})))

(deftest terminal-run-cannot-reserve-parent-budget
  (testing "a durable Terminal account closes the parent reservation ledger"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/slow-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            running-call (future (ontology/run-evolution!
                                  ctx (request ontology-id run-id 2)))]
        (try
          (is (h/settle-until!
               #(uuid? (:execution-trace-id
                        (ontology/get-evolver-run ctx run-id)))
               :timeout-ms 5000))
          (let [root-trace-id (:execution-trace-id
                               (ontology/get-evolver-run ctx run-id))]
            (is (h/settle-until! #(uuid? (child-trace-id ctx root-trace-id))
                                 :timeout-ms 5000))
            (let [trace-id (child-trace-id ctx root-trace-id)
                  cancelled (ontology/cancel-evolution-run!
                             ctx {:command/id (random-uuid) :run-id run-id})
                  rejected (ontology/reserve-evolution-budget!
                            ctx {:command/id (random-uuid)
                                 :run-id run-id
                                 :dimension :model-calls
                                 :amount 1
                                 :execution-trace-id trace-id})]
              (is (= :terminal
                     (:lifecycle (ontology/get-evolver-run ctx run-id)))
                  (pr-str cancelled))
              (is (= ::anom/conflict (::anom/category rejected))
                  (pr-str rejected))
              (is (empty? (reservation-events ctx run-id)))))
          (finally
            (future-cancel running-call)))))))

(deftest non-positive-parent-reservations-are-rejected
  (testing "zero and negative reservations cannot add ledger facts"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id 2))
            trace-id (child-trace-id ctx (:trace-id result))
            rejected
            (mapv (fn [amount]
                    (ontology/reserve-evolution-budget!
                     ctx {:command/id (random-uuid)
                          :run-id run-id
                          :dimension :model-calls
                          :amount amount
                          :execution-trace-id trace-id}))
                  [0 -1])]
        (is (= :success (:status result)) (pr-str result))
        (is (uuid? trace-id))
        (is (every? #(= ::anom/incorrect (::anom/category %)) rejected)
            (pr-str rejected))
        (is (empty? (reservation-events ctx run-id)))))))

(deftest simultaneous-callers-cannot-over-reserve-parent-budget
  (testing "the ledger CAS admits at most one of two last-unit callers"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id 1))
            trace-id (child-trace-id ctx (:trace-id result))
            start (promise)
            reserve (fn []
                      @start
                      (ontology/reserve-evolution-budget!
                       ctx {:command/id (random-uuid)
                            :run-id run-id
                            :dimension :model-calls
                            :amount 1
                            :execution-trace-id trace-id}))
            left (future (reserve))
            right (future (reserve))]
        (deliver start true)
        (let [results [@left @right]
              reservations (ontology/get-budget-reservations ctx run-id)]
          (is (= :success (:status result)) (pr-str result))
          (is (uuid? trace-id))
          (is (= 1 (count (remove ::anom/category results)))
              (pr-str results))
          (is (= 1 (count (filter #(= ::anom/conflict
                                     (::anom/category %))
                                  results)))
              (pr-str results))
          (is (= 1 (count reservations)))
          (is (= 1 (reduce + 0 (map :amount reservations)))))))))

(deftest unrelated-root-and-other-tenant-traces-fail-closed
  (testing "only a durable child in the linked tenant-scoped trace family may reserve"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-a (random-uuid)
            run-b (random-uuid)
            result-a (ontology/run-evolution! ctx (request ontology-id run-a 4))
            result-b (ontology/run-evolution! ctx (request ontology-id run-b 4))
            child-a (child-trace-id ctx (:trace-id result-a))
            child-b (child-trace-id ctx (:trace-id result-b))
            attempt (fn [attempt-ctx trace-id]
                      (ontology/reserve-evolution-budget!
                       attempt-ctx
                       {:command/id (random-uuid)
                        :run-id run-a
                        :dimension :model-calls
                        :amount 1
                        :execution-trace-id trace-id}))
            results [(attempt ctx child-b)
                     (attempt ctx (:trace-id result-a))
                     (attempt ctx (random-uuid))
                     (attempt (assoc ctx :tenant-id (random-uuid)) child-a)]]
        (is (= [:success :success] (mapv :status [result-a result-b])))
        (is (every? uuid? [child-a child-b]))
        (is (every? ::anom/category results) (pr-str results))
        (is (empty? (ontology/get-budget-reservations ctx run-a)))))))

(deftest simultaneous-retry-of-one-command-cannot-fabricate-exhaustion
  (testing "a CAS loser with the winner's identity is a retry, not new spend"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id 1))
            trace-id (child-trace-id ctx (:trace-id result))
            command-id (random-uuid)
            start (promise)
            reserve (fn []
                      @start
                      (ontology/reserve-evolution-budget!
                       ctx {:command/id command-id
                            :run-id run-id
                            :dimension :model-calls
                            :amount 1
                            :execution-trace-id trace-id}))
            left (future (reserve))
            right (future (reserve))]
        (deliver start true)
        (let [results [@left @right]
              events (into []
                           (es/read (:event-store ctx)
                                    {:tenant-id (:tenant-id ctx)
                                     :tags #{[:evolution-run run-id]}}))]
          (is (every? #(nil? (::anom/category %)) results) (pr-str results))
          (is (= 1 (count (ontology/get-budget-reservations ctx run-id))))
          (is (empty? (filter #(= :ontology/evolution-budget-exhausted
                                  (:event/type %))
                              events))
              "the idempotent retry is not a rejected next reservation"))))))

(deftest command-identity-reuse-with-different-facts-conflicts
  (testing "idempotency never turns one UUID into authority over another run"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-a (random-uuid)
            run-b (random-uuid)
            result-a (ontology/run-evolution! ctx (request ontology-id run-a 2))
            result-b (ontology/run-evolution! ctx (request ontology-id run-b 2))
            child-a (child-trace-id ctx (:trace-id result-a))
            child-b (child-trace-id ctx (:trace-id result-b))
            command-id (random-uuid)
            reserve (fn [run-id trace-id]
                      (ontology/reserve-evolution-budget!
                       ctx {:command/id command-id
                            :run-id run-id
                            :dimension :model-calls
                            :amount 1
                            :execution-trace-id trace-id}))
            first-result (reserve run-a child-a)
            conflicting-result (reserve run-b child-b)
            run-b-events
            (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :tags #{[:evolution-run run-b]}}))]
        (is (nil? (::anom/category first-result)) (pr-str first-result))
        (is (= ::anom/conflict (::anom/category conflicting-result))
            (pr-str conflicting-result))
        (is (= 1 (count (ontology/get-budget-reservations ctx run-a))))
        (is (empty? (ontology/get-budget-reservations ctx run-b)))
        (is (empty? (filter #(= :ontology/evolution-budget-exhausted
                                (:event/type %))
                            run-b-events)))))))

(deftest reservation-requires-a-caller-owned-uuid-command-identity
  (testing "missing or malformed identity cannot be replaced by the public helper"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id 2))
            trace-id (child-trace-id ctx (:trace-id result))
            base {:run-id run-id
                  :dimension :model-calls
                  :amount 1
                  :execution-trace-id trace-id}
            rejected [(ontology/reserve-evolution-budget! ctx base)
                      (ontology/reserve-evolution-budget!
                       ctx (assoc base :command/id "not-a-uuid"))]]
        (is (every? #(= ::anom/incorrect (::anom/category %)) rejected)
            (pr-str rejected))
        (is (empty? (ontology/get-budget-reservations ctx run-id)))))))

(deftest reservation-ledger-has-an-authorized-grain-query-boundary
  (testing "the public projection wrapper agrees with the registered tenant-scoped query"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id 2))
            trace-id (child-trace-id ctx (:trace-id result))
            reservation
            (ontology/reserve-evolution-budget!
             ctx {:command/id (random-uuid)
                  :run-id run-id
                  :dimension :model-calls
                  :amount 1
                  :execution-trace-id trace-id})
            query {:query/name :ontology/get-budget-reservations
                   :query/id (random-uuid)
                   :query/timestamp (time/now)
                   :run-id run-id}
            query-result (qp/process-query (assoc ctx :query query))
            other-tenant-result
            (qp/process-query
             (assoc ctx :tenant-id (random-uuid) :query query))
            malformed-result
            (qp/process-query
             (assoc ctx :query (assoc query :run-id "not-a-uuid")))
            public-result (ontology/get-budget-reservations ctx run-id)
            authorized? (get-in ctx [:query-registry
                                     :ontology/get-budget-reservations
                                     :authorized?])]
        (is (= :success (:status result)) (pr-str result))
        (is (uuid? trace-id))
        (is (nil? (::anom/category reservation)) (pr-str reservation))
        (is (= public-result (:query/result query-result))
            (pr-str query-result))
        (is (= #{:reservation-id :run-id :dimension :amount
                 :execution-trace-id :reserved-at}
               (set (keys (first (:query/result query-result))))))
        (is (and (fn? authorized?)
                 (authorized? ctx)
                 (not (authorized? (dissoc ctx :tenant-id))))
            "the adapter registry carries an explicit deny-by-default predicate")
        (is (= [] (:query/result other-tenant-result))
            "the producer projection cannot cross tenant boundaries")
        (is (= ::anom/incorrect (::anom/category malformed-result))
            "the Grain query UUID schema rejects malformed run identity")))))

(deftest parent-capacity-is-independent-for-each-budget-dimension
  (testing "model-call spend cannot consume the CQ-intervention allowance"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            params
            (assoc (request ontology-id run-id 1)
                   :budget {:limits [{:dimension :model-calls
                                      :amount 1
                                      :enforcement :enforced}
                                     {:dimension :cq-interventions
                                      :amount 1
                                      :enforcement :enforced}]})
            result (ontology/run-evolution! ctx params)
            trace-id (child-trace-id ctx (:trace-id result))
            reserve
            (fn [dimension]
              (ontology/reserve-evolution-budget!
               ctx {:command/id (random-uuid)
                    :run-id run-id
                    :dimension dimension
                    :amount 1
                    :execution-trace-id trace-id}))
            model-result (reserve :model-calls)
            cq-result (reserve :cq-interventions)
            reservations (ontology/get-budget-reservations ctx run-id)]
        (is (= :success (:status result)) (pr-str result))
        (is (nil? (::anom/category model-result)) (pr-str model-result))
        (is (nil? (::anom/category cq-result)) (pr-str cq-result))
        (is (= {:model-calls 1 :cq-interventions 1}
               (reduce (fn [totals {:keys [dimension amount]}]
                         (update totals dimension (fnil + 0) amount))
                       {}
                       reservations)))))))

(deftest cq-domain-iteration-count-excludes-other-budget-dimensions
  (testing "the CQ wrapper returns only durable CQ-intervention spend"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            params
            (assoc (request ontology-id run-id 2)
                   :budget {:limits [{:dimension :model-calls
                                      :amount 2
                                      :enforcement :enforced}
                                     {:dimension :cq-interventions
                                      :amount 2
                                      :enforcement :enforced}]})
            result (ontology/run-evolution! ctx params)
            trace-id (child-trace-id ctx (:trace-id result))
            model-result
            (ontology/reserve-evolution-budget!
             ctx {:command/id (random-uuid)
                  :run-id run-id
                  :dimension :model-calls
                  :amount 1
                  :execution-trace-id trace-id})
            expected-cq-reservation-id
            (java.util.UUID/nameUUIDFromBytes
             (.getBytes
              (str "evolution-budget-reservation/" run-id "/" trace-id
                   "/" :cq-interventions "/" 1)
              java.nio.charset.StandardCharsets/UTF_8))
            cq-result
            (ontology/reserve-parent-evolution-budget-node
             (assoc ctx
                    :inputs {:evolution-run-id run-id}
                    :tick-id trace-id
                    :node {:options
                           {:evolution-budget/dimension :cq-interventions
                            :evolution-budget/amount 1}}))]
        (is (= :success (:status result)) (pr-str result))
        (is (nil? (::anom/category model-result)) (pr-str model-result))
        (is (= {:budget-reserved true
                :budget-reservation-id expected-cq-reservation-id
                :iterations-used 1}
               cq-result)
            (pr-str cq-result))
        (is (= 1 (:iterations-used (ontology/get-evolver-run ctx run-id))))))))

(deftest only-the-first-budget-exhaustion-cause-can-land-for-a-run
  (testing "sequential exhausted dimensions cannot create sibling terminal causes"
    (h/with-async-test-context [ctx]
      (let [release (promise)]
        (reset! reservation-precedence-release release)
        (publish-canonical-with-two-held-children! ctx)
        (let [ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              params
              (assoc (request ontology-id run-id 1)
                     :budget {:limits [{:dimension :model-calls
                                        :amount 1
                                        :enforcement :enforced}
                                       {:dimension :cq-interventions
                                        :amount 1
                                        :enforcement :enforced}]})
              running-call (future (ontology/run-evolution! ctx params))]
          (try
            (is (h/settle-until!
                 #(uuid? (:execution-trace-id
                          (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000))
            (let [root-trace-id (:execution-trace-id
                                 (ontology/get-evolver-run ctx run-id))]
              (is (h/settle-until!
                   #(= 2 (count (child-trace-ids ctx root-trace-id)))
                   :timeout-ms 5000))
              (let [[trace-a trace-b] (child-trace-ids ctx root-trace-id)
                    reserve
                    (fn [dimension trace-id]
                      (ontology/reserve-evolution-budget!
                       ctx {:command/id (random-uuid)
                            :run-id run-id
                            :dimension dimension
                            :amount 1
                            :execution-trace-id trace-id}))
                    initial-results [(reserve :model-calls trace-a)
                                     (reserve :cq-interventions trace-a)]
                    exhausted-results [(reserve :model-calls trace-b)
                                       (reserve :cq-interventions trace-b)]
                    exhaustion-events
                    (filterv #(= :ontology/evolution-budget-exhausted
                                 (:event/type %))
                             (into []
                                   (es/read (:event-store ctx)
                                            {:tenant-id (:tenant-id ctx)
                                             :tags #{[:evolution-run run-id]}})))
                    _released (deliver release true)
                    result (deref running-call 10000 ::timed-out)]
                (is (= :success (:status result)) (pr-str result))
                (is (every? #(nil? (::anom/category %)) initial-results)
                    (pr-str initial-results))
                (is (= [{::anom/category ::anom/conflict
                         :ontology/reservation-conflict :capacity-exhausted}
                        {::anom/category ::anom/conflict
                         :ontology/reservation-conflict :capacity-exhausted}]
                       (mapv #(select-keys % [::anom/category
                                              :ontology/reservation-conflict])
                             exhausted-results))
                    (pr-str exhausted-results))
                (is (= 1 (count exhaustion-events)) (pr-str exhaustion-events))
                (is (= :model-calls (:dimension (first exhaustion-events)))
                    "the first sequential durable cause remains authoritative")))
            (finally
              (when-not (realized? release)
                (deliver release true))
              (reset! reservation-precedence-release nil)
              (future-cancel running-call))))))))

(deftest undeclared-observational-budget-dimensions-fail-the-closed-schema
  (testing "observational is not an escape hatch from the BudgetDimension enum"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result
            (ontology/run-evolution!
             ctx (assoc (request ontology-id run-id 1)
                        :budget {:limits [{:dimension :undeclared-dimension
                                           :amount 1
                                           :enforcement :observational}]}))]
        (is (= ::anom/incorrect (::anom/category result)) (pr-str result))
        (is (nil? (ontology/get-evolver-run ctx run-id))
            "schema rejection precedes every durable run fact")))))

(deftest reservation-boundary-cannot-be-confused-into-another-command
  (testing "caller metadata cannot override the public boundary's fixed command"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (request ontology-id run-id 1))
            trace-id (child-trace-id ctx (:trace-id result))
            reservation
            (ontology/reserve-evolution-budget!
             ctx {:command/id (random-uuid)
                  :command/name :ontology/create-ontology
                  :run-id run-id
                  :dimension :model-calls
                  :amount 1
                  :execution-trace-id trace-id})]
        (is (= :success (:status result)) (pr-str result))
        (is (nil? (::anom/category reservation)) (pr-str reservation))
        (is (= 1 (count (ontology/get-budget-reservations ctx run-id)))
            "the wrapper cannot dispatch a caller-selected command")))))

;; Protected Allium propagation for exactly:
;; - rule-failure.ReserveSharedEvolutionBudget.5
;; - rule-failure.ReserveSharedEvolutionBudget.6
;; - rule-success.ReplaySharedEvolutionBudgetReservation
;; - rule-failure.ReplaySharedEvolutionBudgetReservation.1
;; - rule-failure.ReplaySharedEvolutionBudgetReservation.2
;; - invariant.BudgetReservationIdentityAndFocalSpendAreReplayStable
(deftest reservation-identity-replay-and-focal-spend-are-stable
  (testing "caller identity is durable, exact replay is free, and focal spend is unique"
    (h/with-async-test-context [ctx]
      (publish-canonical-with-child!
       ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run-request
            (assoc (request ontology-id run-id 5)
                   :budget {:limits [{:dimension :model-calls
                                      :amount 5
                                      :enforcement :enforced}
                                     {:dimension :cq-interventions
                                      :amount 5
                                      :enforcement :enforced}]})
            run-result (ontology/run-evolution! ctx run-request)
            trace-id (child-trace-id ctx (:trace-id run-result))
            reservation-id (random-uuid)
            reservation-request {:command/id reservation-id
                                 :run-id run-id
                                 :dimension :model-calls
                                 :amount 1
                                 :execution-trace-id trace-id}
            first-result
            (ontology/reserve-evolution-budget! ctx reservation-request)
            first-event (first (reservation-events ctx run-id))
            first-projection (first (ontology/get-budget-reservations ctx run-id))
            exact-replay
            (ontology/reserve-evolution-budget! ctx reservation-request)
            events-after-exact-replay (reservation-events ctx run-id)
            projection-after-exact-replay
            (ontology/get-budget-reservations ctx run-id)
            _exact-replay-proof
            (do
              (is (= [] (:events exact-replay))
                  "an exact replay explicitly returns no appended events")
              (is (= [{:reservation-id reservation-id
                       :run-id run-id
                       :dimension :model-calls
                       :amount 1
                       :execution-trace-id trace-id}]
                     (mapv #(select-keys % [:reservation-id :run-id :dimension
                                            :amount :execution-trace-id])
                           events-after-exact-replay))
                  "exact replay leaves exactly one matching durable event")
              (is (= [{:reservation-id reservation-id
                       :run-id run-id
                       :dimension :model-calls
                       :amount 1
                       :execution-trace-id trace-id}]
                     (mapv #(select-keys % [:reservation-id :run-id :dimension
                                            :amount :execution-trace-id])
                           projection-after-exact-replay))
                  "exact replay leaves exactly one matching projected fact"))
            changed-facts
            (ontology/reserve-evolution-budget!
             ctx (assoc reservation-request :amount 2))
            duplicate-focal-id (random-uuid)
            duplicate-focal
            (ontology/reserve-evolution-budget!
             ctx (assoc reservation-request :command/id duplicate-focal-id))
            other-dimension-id (random-uuid)
            other-dimension
            (ontology/reserve-evolution-budget!
             ctx (assoc reservation-request
                        :command/id other-dimension-id
                        :dimension :cq-interventions))
            reservations (ontology/get-budget-reservations ctx run-id)]
        (is (= :success (:status run-result)) (pr-str run-result))
        (is (uuid? trace-id))
        (is (= reservation-id (:reservation-id first-result))
            "the public command result preserves the caller-owned UUID")
        (is (= reservation-id (:reservation-id first-event))
            "the durable event body preserves the caller-owned UUID")
        (is (= reservation-id (:reservation-id first-projection))
            "the public projection preserves the caller-owned UUID")
        (is (= reservation-id (:reservation-id exact-replay))
            "an exact replay returns the already-landed reservation identity")
        (is (= ::anom/conflict (::anom/category changed-facts))
            "one reservation UUID cannot authorize changed facts")
        (is (= :identity-facts-mismatch
               (:ontology/reservation-conflict changed-facts))
            "changed facts are classified without matching anomaly prose")
        (is (= ::anom/conflict (::anom/category duplicate-focal))
            "a second UUID cannot reserve the same run/dimension/focal trace")
        (is (= :focal-spend-already-reserved
               (:ontology/reservation-conflict duplicate-focal))
            "a distinct identity on an owned focal coordinate is classified")
        (is (nil? (::anom/category other-dimension)) (pr-str other-dimension))
        (is (= other-dimension-id (:reservation-id other-dimension))
            "the same focal trace may spend a distinct declared dimension")
        (is (= #{[reservation-id :model-calls trace-id]
                 [other-dimension-id :cq-interventions trace-id]}
               (set (map (juxt :reservation-id :dimension :execution-trace-id)
                         reservations)))
            "projection readback has one identity per focal spend"))

      (let [wrapper-evidence (publish-canonical-identity-wrapper! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run-result (ontology/run-evolution! ctx (request ontology-id run-id 2))
            root-blackboard (orc/get-tick-blackboard ctx (:trace-id run-result))
            blackboard-reservation-id
            (get-in root-blackboard [:budget-reservation-id :value])
            wrapper-reservation (first (ontology/get-budget-reservations ctx run-id))]
        (is (= :uuid
               (get-in wrapper-evidence
                       [:wrapper-definition :blackboard-schema
                        :budget-reservation-id]))
            "the public wrapper builder itself declares reservation identity")
        (is (contains? (set (get-in wrapper-evidence
                                    [:reservation-node :writes]))
                       :budget-reservation-id)
            "the public wrapper's reservation code node writes the identity")
        (is (= :success (:status run-result)) (pr-str run-result))
        (is (uuid? blackboard-reservation-id)
            "the real wrapper lands a durable UUID on the ORC blackboard")
        (is (= (:reservation-id wrapper-reservation)
               blackboard-reservation-id
               (get-in run-result [:outputs :budget-reservation-id]))
            "the real wrapper returns and projects the exact blackboard identity"))

      (let [_ (publish-canonical-with-child!
               ctx "ai.obney.orc.ontology.ev6-budget-reservation-validation-test/marker-child")
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run-result (ontology/run-evolution! ctx (request ontology-id run-id 4))
            trace-id (child-trace-id ctx (:trace-id run-result))
            reservation-id (random-uuid)
            exact-request {:command/id reservation-id
                           :run-id run-id
                           :dimension :model-calls
                           :amount 1
                           :execution-trace-id trace-id}
            conflicting-request (assoc exact-request :amount 2)
            start (promise)
            deliver-reservation
            (fn [reservation]
              @start
              [reservation
               (ontology/reserve-evolution-budget! ctx reservation)])
            deliveries [(future (deliver-reservation exact-request))
                        (future (deliver-reservation exact-request))
                        (future (deliver-reservation conflicting-request))]]
        (deliver start true)
        (let [results (mapv deref deliveries)
              reservations (ontology/get-budget-reservations ctx run-id)
              events (reservation-events ctx run-id)
              durable (first reservations)
              durable-facts (select-keys durable
                                         [:run-id :dimension :amount
                                          :execution-trace-id])]
          (is (= 1 (count events)) (pr-str events))
          (is (= 1 (count reservations)) (pr-str reservations))
          (is (= reservation-id (:reservation-id (first events))))
          (is (= reservation-id (:reservation-id durable)))
          (doseq [[attempt result] results]
            (is (= (= durable-facts
                      (select-keys attempt [:run-id :dimension :amount
                                            :execution-trace-id]))
                   (nil? (::anom/category result)))
                (str "CAS delivery must agree with the single durable winner: "
                     {:attempt attempt :result result :durable durable})))
          (is (nil? (::anom/category
                     (ontology/reserve-evolution-budget!
                      ctx (assoc durable-facts :command/id reservation-id))))
              "the concurrent winner remains exactly replayable")
          (is (= ::anom/conflict
                 (::anom/category
                  (ontology/reserve-evolution-budget!
                   ctx (assoc (if (= 1 (:amount durable))
                                conflicting-request
                                exact-request)
                              :command/id reservation-id))))
              "the losing facts remain conflicting after CAS convergence")))

      ;; Additional adversarial coverage for only
      ;; rule-failure.ReserveSharedEvolutionBudget.6 and
      ;; invariant.BudgetReservationIdentityAndFocalSpendAreReplayStable:
      ;; focal identity must win before capacity/exhaustion classification.
      (let [release (promise)]
        (reset! reservation-precedence-release release)
        (publish-canonical-with-two-held-children! ctx)
        (let [ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              run-request
              (assoc (request ontology-id run-id 1)
                     :budget {:limits [{:dimension :cq-interventions
                                        :amount 5
                                        :enforcement :enforced}]})
              running-call (future (ontology/run-evolution! ctx run-request))]
          (try
            (is (h/settle-until!
                 #(uuid? (:execution-trace-id
                          (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000))
            (let [root-trace-id (:execution-trace-id
                                 (ontology/get-evolver-run ctx run-id))]
              (is (h/settle-until! #(= 2 (count (child-trace-ids ctx root-trace-id)))
                                   :timeout-ms 5000))
              (let [[trace-a trace-b] (child-trace-ids ctx root-trace-id)
                    reservation-a-id (random-uuid)
                    reservation-b-id (random-uuid)
                    capacity-reservation-id (random-uuid)
                    reservation-a-request
                    {:command/id reservation-a-id
                     :run-id run-id
                     :dimension :cq-interventions
                     :amount 5
                     :execution-trace-id trace-a}
                    reservation-a
                    (ontology/reserve-evolution-budget!
                     ctx reservation-a-request)
                    reservation-b
                    (ontology/reserve-evolution-budget!
                     ctx (assoc reservation-a-request
                                :command/id reservation-b-id
                                :amount 1))
                    reservations-after-b
                    (ontology/get-budget-reservations ctx run-id)
                    events-after-b
                    (into []
                          (es/read (:event-store ctx)
                                   {:tenant-id (:tenant-id ctx)
                                    :tags #{[:evolution-run run-id]}}))
                    run-after-b (ontology/get-evolver-run ctx run-id)
                    capacity-reservation
                    (ontology/reserve-evolution-budget!
                     ctx (assoc reservation-a-request
                                :command/id capacity-reservation-id
                                :amount 1
                                :execution-trace-id trace-b))
                    events-after-capacity
                    (into []
                          (es/read (:event-store ctx)
                                   {:tenant-id (:tenant-id ctx)
                                    :tags #{[:evolution-run run-id]}}))
                    run-after-capacity (ontology/get-evolver-run ctx run-id)
                    exhaustion-events
                    (filterv #(= :ontology/evolution-budget-exhausted
                                 (:event/type %))
                             events-after-capacity)]
                (is (and (uuid? trace-a) (uuid? trace-b) (not= trace-a trace-b))
                    "capacity is attempted from a distinct unowned focal trace")
                (is (= reservation-a-id (:reservation-id reservation-a))
                    "reservation A fills the remaining CQ-intervention budget")
                (is (= {::anom/category ::anom/conflict}
                       (select-keys reservation-b [::anom/category]))
                    "reservation B returns a structured conflict without message matching")
                (is (= :focal-spend-already-reserved
                       (:ontology/reservation-conflict reservation-b))
                    "owned focal coordinate wins classification before capacity")
                (is (= [{:reservation-id reservation-a-id
                         :dimension :cq-interventions
                         :amount 5
                         :execution-trace-id trace-a}]
                       (mapv #(select-keys % [:reservation-id :dimension :amount
                                              :execution-trace-id])
                             reservations-after-b))
                    "the public projection contains A and no reservation B")
                (is (empty?
                     (filter #(and (= :ontology/evolution-budget-reserved
                                      (:event/type %))
                                   (contains? (:event/tags %)
                                              [:evolution-budget-reservation
                                               reservation-b-id]))
                             events-after-b))
                    "the over-capacity focal conflict appends no reservation B")
                (is (empty?
                     (filter #(= :ontology/evolution-budget-exhausted
                                 (:event/type %))
                             events-after-b))
                    "focal-coordinate identity conflict takes precedence over capacity")
                (is (empty?
                     (filter #(= :ontology/evolution-run-terminal
                                 (:event/type %))
                             events-after-b))
                    "identity conflict cannot synthesize a terminal event")
                (is (= {:lifecycle :running
                        :budget-exhaustion nil
                        :termination-reason nil}
                       (select-keys run-after-b
                                    [:lifecycle :budget-exhaustion
                                     :termination-reason]))
                    "the public run projection remains running without exhaustion")
                (is (= {::anom/category ::anom/conflict
                        :ontology/reservation-conflict :capacity-exhausted}
                       (select-keys capacity-reservation
                                    [::anom/category
                                     :ontology/reservation-conflict]))
                    "only an unowned focal coordinate receives capacity classification")
                (is (empty?
                     (filter #(and (= :ontology/evolution-budget-reserved
                                      (:event/type %))
                                   (contains? (:event/tags %)
                                              [:evolution-budget-reservation
                                               capacity-reservation-id]))
                             events-after-capacity))
                    "capacity exhaustion appends no reservation")
                (is (= 1 (count exhaustion-events))
                    "only genuine capacity exhaustion produces exhaustion evidence")
                (is (= {:dimension :cq-interventions
                        :attempted-amount 1
                        :execution-trace-id trace-b}
                       (select-keys (first exhaustion-events)
                                    [:dimension :attempted-amount
                                     :execution-trace-id])))
                (is (= {:dimension :cq-interventions
                        :attempted-amount 1
                        :execution-trace-id trace-b}
                       (select-keys (:budget-exhaustion run-after-capacity)
                                    [:dimension :attempted-amount
                                     :execution-trace-id]))
                    "the public run projection attributes exhaustion to capacity")))
            (finally
              (deliver release true)
              (deref running-call 10000 ::timed-out)
              (reset! reservation-precedence-release nil))))))))
