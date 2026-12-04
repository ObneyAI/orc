(ns ai.obney.orc.ontology.ev5b-terminal-exit-evaluation-dispatch-inspection-test
  "Adversarial inspection probes for DET-E2E-225's event and CAS seams."
  (:require [ai.obney.grain.event-store-v3.interface :as event-store]
            [ai.obney.grain.event-store-v3.interface.schemas :as event-store-schema]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.orc.ontology.ev5b-terminal-exit-evaluation-dispatch-regression-test :as terminal]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m]))

(def ^:private cancellation-gate (atom nil))

(defn block-until-cancelled [_]
  (let [{:keys [entered release]} @cancellation-gate]
    (deliver entered true)
    @release
    {:exit-probe-complete true}))

(defn- run-request [ontology-id run-id]
  (#'terminal/request ontology-id run-id))

(defn- create-ontology! [ctx]
  (#'terminal/create-ontology! ctx))

(defn- dispatch-events [ctx run-id]
  (into []
        (event-store/read
         (:event-store ctx)
         {:tenant-id (:tenant-id ctx)
          :types #{:ontology/evolution-exit-evaluated}
          :tags #{[:evolution-run run-id]}})))

(defn- completed-run! [ctx]
  (#'terminal/publish-canonical! ctx)
  (let [ontology-id (create-ontology! ctx)
        run-id (random-uuid)
        execution (ontology/run-evolution! ctx (run-request ontology-id run-id))
        trace-id (:execution-trace-id (ontology/get-evolver-run ctx run-id))]
    (is (= :success (:status execution)))
    (is (= :completed (:status (orc/get-tick ctx trace-id))))
    {:run-id run-id :trace-id trace-id}))

(deftest dispatch-event-schema-is-closed-and-valid
  (testing "the landed dispatch validates and classification fields are rejected"
    (h/with-async-test-context [ctx]
      (let [{:keys [run-id]} (completed-run! ctx)
            result (ontology/evaluate-evolution-exit! ctx run-id)
            returned-event (first (:events result))
            durable-events (dispatch-events ctx run-id)
            durable-event (first durable-events)
            appendable-durable-event
            (dissoc durable-event :event/id :event/timestamp)
            schema (get @schema-util/registry*
                        :ontology/evolution-exit-evaluated)]
        (is (some? schema))
        (is (= 1 (count durable-events)))
        (is (not-any? #(contains? returned-event %)
                      [:event/id :event/timestamp]))
        (is (m/validate schema returned-event)
            (pr-str (m/explain schema returned-event)))
        (is (m/validate ::event-store-schema/event durable-event)
            (pr-str (m/explain ::event-store-schema/event durable-event)))
        (is (= returned-event appendable-durable-event))
        (is (m/validate schema appendable-durable-event)
            (pr-str (m/explain schema appendable-durable-event)))
        (doseq [field [:outcome :termination-reason :failed-stage
                       :question-pass-rate :iterations-used
                       :completed-stages :fragmentation-findings]]
          (is (false? (m/validate schema
                                  (assoc returned-event field :forged)))
              (str "closed schema rejects " field)))))))

(deftest duplicate-and-concurrent-dispatches-cannot-masquerade-as-new-success
  (testing "tenant/run/tick CAS lands one fact and losing calls return conflict"
    (h/with-async-test-context [ctx]
      (let [{:keys [run-id trace-id]} (completed-run! ctx)
            gate (promise)
            calls (mapv (fn [_]
                          (future @gate
                                  (ontology/evaluate-evolution-exit! ctx run-id)))
                        (range 2))
            _ (deliver gate true)
            results (mapv #(deref % 5000 ::timeout) calls)
            facts (dispatch-events ctx run-id)
            success (filterv #(nil? (::anom/category %)) results)
            conflicts (filterv #(= ::anom/conflict (::anom/category %)) results)
            duplicate (ontology/evaluate-evolution-exit! ctx run-id)]
        (is (= 1 (count success)) (pr-str results))
        (is (= 1 (count conflicts)) (pr-str results))
        (is (= "CAS failed" (::anom/message (first conflicts))))
        (is (= 1 (count facts)))
        (is (= trace-id (:execution-trace-id (first facts))))
        (is (= ::anom/conflict (::anom/category duplicate)))
        (is (nil? (:events duplicate))
            "a stale durable fact does not masquerade as a new success")))))

(deftest cancelled-linked-trace-is-terminal-for-dispatch
  (testing "the second established ORC terminal status dispatches without classification"
    (h/with-async-test-context [ctx]
      (let [entered (promise)
            release (promise)
            _ (reset! cancellation-gate {:entered entered :release release})
            workflow
            (orc/workflow ontology/canonical-evolution-workflow-name
              (orc/blackboard
               {:evolution-run-id :uuid :ontology-id :uuid :goal :string
                :sources [:vector [:map [:type :keyword] [:path :string]]]
                :budget [:map [:limits [:vector [:map
                                                 [:dimension :keyword]
                                                 [:amount :int]
                                                 [:enforcement :keyword]]]]]
                :retrieval-profile [:map [:name :string]
                                    [:signals [:vector [:map
                                                       [:signal :keyword]
                                                       [:requirement :keyword]]]]]
                :mandatory-stages [:set :keyword]
                :exit-probe-complete :boolean})
              (orc/code "cancel-terminal-exit-probe"
                :fn "ai.obney.orc.ontology.ev5b-terminal-exit-evaluation-dispatch-inspection-test/block-until-cancelled"
                :reads [] :writes [:exit-probe-complete]))
            sheet-id (orc/build-workflow! ctx workflow)
            _ (h/run-and-apply!
               ctx (h/make-publish-version-command
                    sheet-id :description "EV-5B cancelled terminal inspection"))
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            running (future (ontology/run-evolution!
                             ctx (run-request ontology-id run-id)))]
        (try
          (is (true? (deref entered 5000 false)))
          (is (h/settle-until!
               #(uuid? (:execution-trace-id
                        (ontology/get-evolver-run ctx run-id)))
               :timeout-ms 5000))
          (let [trace-id (:execution-trace-id
                          (ontology/get-evolver-run ctx run-id))]
            (is (= [trace-id] (:cancelled (orc/cancel! ctx trace-id))))
            (is (h/settle-until!
                 #(= :cancelled (:status (orc/get-tick ctx trace-id)))
                 :timeout-ms 5000))
            (let [before (ontology/get-evolver-run ctx run-id)
                  result (ontology/evaluate-evolution-exit! ctx run-id)
                  event (first (:events result))
                  after (ontology/get-evolver-run ctx run-id)]
              (is (nil? (::anom/category result)) (pr-str result))
              (is (= 1 (count (:events result))))
              (is (= trace-id (:execution-trace-id event)))
              (is (= before after))
              (is (empty? (select-keys event
                                       [:outcome :termination-reason
                                        :failed-stage])))))
          (finally
            (deliver release true)
            (deref running 5000 nil)
            (reset! cancellation-gate nil)))))))
