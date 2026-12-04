(ns ai.obney.orc.ontology.ev5b-exit-evaluation-not-ready-regression-test
  "DET-E2E-224 propagated RED for EV-5B's unlinked and in-flight exit
   evaluation readiness contract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligations:
   - rule-success.RejectUnlinkedEvolutionExitEvaluation
   - rule-success.RejectInFlightEvolutionExitEvaluation"
  (:require [ai.obney.grain.event-store-v3.interface :as event-store]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(def sources [{:type :csv :path "fixtures/ev5b-not-ready.csv"}])

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(def ^:private in-flight-gate (atom nil))

(defn block-until-released
  [_]
  (let [{:keys [entered release]} @in-flight-gate]
    (deliver entered true)
    @release
    {:exit-probe-complete true}))

(defn- publish-canonical! [ctx]
  (let [workflow
        (orc/workflow ontology/canonical-evolution-workflow-name
          (orc/blackboard
           {:evolution-run-id :uuid
            :ontology-id :uuid
            :goal :string
            :sources [:vector [:map [:type :keyword] [:path :string]]]
            :budget [:map
                     [:limits [:vector
                               [:map
                                [:dimension :keyword]
                                [:amount :int]
                                [:enforcement :keyword]]]]]
            :retrieval-profile
            [:map
             [:name :string]
             [:signals [:vector
                        [:map
                         [:signal :keyword]
                         [:requirement :keyword]]]]]
            :mandatory-stages [:set :keyword]
            :exit-probe-complete :boolean})
          (orc/code "hold-exit-probe-in-flight"
            :fn "ai.obney.orc.ontology.ev5b-exit-evaluation-not-ready-regression-test/block-until-released"
            :reads []
            :writes [:exit-probe-complete]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx
     (h/make-publish-version-command
      sheet-id :description "EV-5B not-ready propagated fixture"))
    sheet-id))

(defn- request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Prove exit evaluation readiness is projection-derived"
   :sources sources
   :budget {:limits [{:dimension :model-calls
                      :amount 2
                      :enforcement :enforced}]}
   :retrieval-profile {:name "default"
                       :signals [{:signal :graph-bfs
                                  :requirement :mandatory}]}
   :mandatory-stages mandatory-stages})

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-5B not-ready fixture " (random-uuid))
         :scope :custom})))

(defn- raw-state [ctx run-id]
  (let [events (vec (h/read-all-events ctx))
        ontology-events
        (filterv #(= "ontology" (namespace (:event/type %))) events)
        event-by-id (into {} (map (juxt :event/id identity)) events)
        domain-transactions
        (filterv
         (fn [tx]
           (and (= :grain/tx (:event/type tx))
                (or (empty? (:event-ids tx))
                    (some #(= "ontology"
                              (namespace (:event/type (event-by-id %))))
                          (:event-ids tx)))))
         events)
        run (ontology/get-evolver-run ctx run-id)
        trace-id (:execution-trace-id run)]
    {:ontology-events ontology-events
     :domain-transactions domain-transactions
     :run run
     :linked-tick (when trace-id (orc/get-tick ctx trace-id))
     :linked-tick-events
     (when trace-id
       (filterv #(contains? (:event/tags %) [:tick trace-id]) events))}))

(defn- finish-in-flight! [ctx running-call trace-id release]
  (deliver release true)
  (when (= ::caller-timeout (deref running-call 5000 ::caller-timeout))
    (when-let [tick (orc/get-tick ctx trace-id)]
      (when-not (contains? #{:completed :cancelled} (:status tick))
        (orc/cancel! ctx trace-id)))
    (future-cancel running-call)))

(deftest unlinked-and-linked-in-flight-exit-evaluations-are-retryable-and-effect-free
  (testing "the cause-shaped public boundary derives exact not-ready reasons"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id (create-ontology! ctx)
            unlinked-id (random-uuid)
            crash-ctx
            (assoc ctx :ontology/evolution-dispatch-fn
                   (fn [& _]
                     (throw (ex-info "EV-5B interruption before ORC dispatch" {}))))
            interrupted?
            (try
              (ontology/run-evolution! crash-ctx
                                       (request ontology-id unlinked-id))
              false
              (catch clojure.lang.ExceptionInfo _ true))
            unlinked-before (raw-state ctx unlinked-id)
            unlinked-result
            (ontology/evaluate-evolution-exit! ctx unlinked-id)
            unlinked-after (raw-state ctx unlinked-id)
            entered (promise)
            release (promise)
            _ (reset! in-flight-gate {:entered entered :release release})
            in-flight-id (random-uuid)
            running-call
            (future
              (ontology/run-evolution! ctx
                                       (request ontology-id in-flight-id)))]
        (try
          (is interrupted?
              "the public run producer reaches the durable pre-dispatch crash window")
          (is (= :running (get-in unlinked-before [:run :lifecycle])))
          (is (nil? (get-in unlinked-before [:run :execution-trace-id])))
          (is (= {:run-id unlinked-id
                  :reason :execution-not-linked
                  :events []}
                 unlinked-result)
              "an unlinked running record is exactly retryable, not terminal")
          (is (= unlinked-before unlinked-after)
              "unlinked rejection appends no domain fact or transaction and changes no projection")

          (is (true? (deref entered 5000 false))
              "the real published ORC root has entered its blocking code node")
          (is (h/settle-until!
               #(some? (:execution-trace-id
                        (ontology/get-evolver-run ctx in-flight-id)))
               :timeout-ms 5000)
              "the public Evolution record durably links to the running ORC trace")
          (let [in-flight-before (raw-state ctx in-flight-id)
                trace-id (get-in in-flight-before [:run :execution-trace-id])
                in-flight-result
                (ontology/evaluate-evolution-exit! ctx in-flight-id)
                in-flight-after (raw-state ctx in-flight-id)]
            (is (= :running (get-in in-flight-before [:run :lifecycle])))
            (is (uuid? trace-id))
            (is (not (contains? #{:completed :cancelled}
                                (get-in in-flight-before
                                        [:linked-tick :status]))))
            (is (= {:run-id in-flight-id
                    :reason :execution-still-running
                    :events []}
                   in-flight-result)
                "a linked nonterminal trace is exactly retryable, not terminal")
            (is (= in-flight-before in-flight-after)
                "in-flight rejection preserves raw facts, transactions, run, and linked tick")
            (finish-in-flight! ctx running-call trace-id release))
          (finally
            (deliver release true)
            (reset! in-flight-gate nil)))))))
