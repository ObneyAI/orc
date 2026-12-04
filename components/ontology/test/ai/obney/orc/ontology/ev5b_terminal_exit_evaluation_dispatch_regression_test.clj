(ns ai.obney.orc.ontology.ev5b-terminal-exit-evaluation-dispatch-regression-test
  "DET-E2E-225 propagated RED for EV-5B's terminal exit-evaluation dispatch.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligation:
   - rule-success.EvaluateEvolutionExitAfterExecutionTerminates"
  (:require [ai.obney.grain.event-store-v3.interface :as event-store]
            [ai.obney.grain.event-store-v3.interface.schemas :as event-store-schema]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m]))

(def sources [{:type :csv :path "fixtures/ev5b-terminal-dispatch.csv"}])

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(defn terminal-noop
  [_]
  {:exit-probe-complete true})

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
          (orc/code "complete-terminal-exit-probe"
            :fn "ai.obney.orc.ontology.ev5b-terminal-exit-evaluation-dispatch-regression-test/terminal-noop"
            :reads []
            :writes [:exit-probe-complete]))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx
     (h/make-publish-version-command
      sheet-id :description "EV-5B terminal-dispatch propagated fixture"))
    sheet-id))

(defn- request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Dispatch exit evaluation only after durable ORC terminality"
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
    ctx {:name (str "EV-5B terminal-dispatch fixture " (random-uuid))
         :scope :custom})))

(defn- run-events [ctx run-id]
  (into []
        (event-store/read
         (:event-store ctx)
         {:tenant-id (:tenant-id ctx)
          :tags #{[:evolution-run run-id]}})))

(defn- exit-evaluation-events [ctx run-id]
  (filterv #(= :ontology/evolution-exit-evaluated (:event/type %))
           (run-events ctx run-id)))

(deftest terminal-linked-trace-dispatches-one-server-derived-exit-evaluation
  (testing "the run-only boundary derives dispatch correlation from durable projections"
    (h/with-async-test-context [ctx]
      (publish-canonical! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            execution (ontology/run-evolution! ctx (request ontology-id run-id))
            before (ontology/get-evolver-run ctx run-id)
            trace-id (:execution-trace-id before)
            tick (orc/get-tick ctx trace-id)
            before-events (run-events ctx run-id)
            before-event-ids (into #{} (map :event/id) before-events)
            before-dispatch (exit-evaluation-events ctx run-id)
            result (ontology/evaluate-evolution-exit! ctx run-id)
            returned-dispatch
            (filterv #(= :ontology/evolution-exit-evaluated (:event/type %))
                     (:events result))
            after-events (run-events ctx run-id)
            new-run-events
            (filterv #(not (contains? before-event-ids (:event/id %)))
                     after-events)
            durable-dispatch
            (filterv #(= :ontology/evolution-exit-evaluated (:event/type %))
                     after-events)
            returned-event (first returned-dispatch)
            dispatch (first durable-dispatch)
            event-schema (get @schema-util/registry*
                              :ontology/evolution-exit-evaluated)
            after (ontology/get-evolver-run ctx run-id)]
        (is (= :success (:status execution))
            "the public producer completes the real published canonical workflow")
        (is (= :running (:lifecycle before))
            "normal ORC completion does not author a domain Terminal account")
        (is (uuid? trace-id)
            "the projected Evolution record owns the linked trace identity")
        (is (= :completed (:status tick))
            "the linked public ORC trace is durably terminal")
        (is (= :success (:root-status tick))
            "the terminal fixture completed rather than cancelling or failing")
        (is (empty? before-dispatch)
            "the workflow completion itself does not fabricate exit evaluation")
        (is (nil? (::anom/category result)) (pr-str result))
        (is (= {:returned-total-count 1
                :returned-dispatch-count 1
                :new-run-event-count 1
                :durable-count 1
                :returned-has-no-persistence-metadata true
                :returned-valid-domain-event true
                :durable-valid-grain-event true
                :durable-equals-returned-after-store-envelope true
                :new-run-events-equal-dispatch true
                :run-id run-id
                :execution-trace-id trace-id
                :run-tag true
                :tick-tag true
                :has-evaluated-at true}
               {:returned-total-count (count (:events result))
                :returned-dispatch-count (count returned-dispatch)
                :new-run-event-count (count new-run-events)
                :durable-count (count durable-dispatch)
                :returned-has-no-persistence-metadata
                (every? (fn [event]
                          (not-any? #(contains? event %)
                                    [:event/id :event/timestamp]))
                        (:events result))
                :returned-valid-domain-event
                (and (some? event-schema)
                     (every? #(m/validate event-schema %)
                             (:events result)))
                :durable-valid-grain-event
                (every? #(m/validate ::event-store-schema/event %)
                        durable-dispatch)
                :durable-equals-returned-after-store-envelope
                (= (:events result)
                   (mapv #(dissoc % :event/id :event/timestamp)
                         durable-dispatch))
                :new-run-events-equal-dispatch (= new-run-events
                                                  durable-dispatch)
                :run-id (:run-id dispatch)
                :execution-trace-id (:execution-trace-id dispatch)
                :run-tag (contains? (:event/tags dispatch)
                                    [:evolution-run run-id])
                :tick-tag (contains? (:event/tags dispatch) [:tick trace-id])
                :has-evaluated-at (string? (:evaluated-at dispatch))})
            "the returned appendable fact and Grain-enveloped durable fact derive their complete correlation from projections")
        (is (every? #(empty? (select-keys %
                                          [:outcome :termination-reason
                                           :failed-stage :question-pass-rate
                                           :question-unknown-rate
                                           :iterations-used :completed-stages
                                           :fragmentation-findings]))
                    [returned-event dispatch])
            "dispatch contains no caller- or model-authored classification")
        (is (= before after)
            "dispatch preserves the complete projected Evolution record")))))
