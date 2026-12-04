(ns ai.obney.orc.ontology.ev4-canonical-evolution-run-test
  "EV-4 propagated contract — one authorized canonical Evolution start creates
   one Evolver-run record, one pending Source pass per requested Source, and one
   linked execution of an already-published ORC workflow.

   Generated tests are contract: do not weaken them to make implementation pass.

   Allium obligations:
   - entity-fields.EvolverRun
   - entity-fields.SourcePass
   - entity-optional.SourcePass.model_spec
   - entity-optional.SourcePass.refusal_reason
   - entity-relationship.SourcePass.windows
   - entity-relationship.SourcePass.refusals
   - entity-relationship.SourcePass.extraction_attempts
   - rule-success.StartCanonicalEvolutionRun
   - rule-failure.StartCanonicalEvolutionRun.1
   - rule-failure.StartCanonicalEvolutionRun.2
   - rule-failure.StartCanonicalEvolutionRun.3
   - rule-failure.StartCanonicalEvolutionRun.4
   - rule-entity-creation.StartCanonicalEvolutionRun.1
   - rule-success.LinkEvolutionRunToExecutionTrace
   - rule-failure.LinkEvolutionRunToExecutionTrace.1
   - rule-failure.LinkEvolutionRunToExecutionTrace.2
   - rule-success.RecordCompletedEvolutionStage
   - rule-failure.RecordCompletedEvolutionStage.1"
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def canonical-workflow-name "ontology-evolution/canonical@v1")

(def sources
  [{:type :csv :path "fixtures/source-a.csv"}
   {:type :sql :path "fixtures/source-b.sqlite"}])

(def budget
  {:limits [{:dimension :model-calls :amount 12 :enforcement :enforced}
            {:dimension :elapsed-milliseconds :amount 30000
             :enforcement :observational}]})

(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}
             {:signal :lexical :requirement :optional}]})

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check})

(defn canonical-noop [_] {})

(defn increment-iteration [{:keys [inputs]}]
  {:iterations-used (inc (:iterations-used inputs))})

(defn fail-second-iteration [{:keys [inputs]}]
  (if (= 1 (:iterations-used inputs))
    (throw (ex-info "delegated intervention failed" {:iterations-used 1}))
    (increment-iteration {:inputs inputs})))

(defn record-gate-pass [_]
  {:workflow-termination-reason "gate-passed"})

(defn- build-and-publish-canonical! [ctx]
  (let [workflow
        (orc/workflow canonical-workflow-name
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
            :mandatory-stages [:set :keyword]})
          (orc/code "canonical-noop"
            :fn "ai.obney.orc.ontology.ev4-canonical-evolution-run-test/canonical-noop"
            :reads [] :writes []))
        sheet-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply! ctx
                      (h/make-publish-version-command
                       sheet-id :description "EV-4 propagated fixture"))
    sheet-id))

(defn- build-and-publish-composed-canonical! [ctx intervention-fn]
  (let [child
        (orc/workflow (str canonical-workflow-name "/intervention")
          (orc/blackboard {:iterations-used :int})
          (orc/code "intervene"
            :fn intervention-fn
            :reads [:iterations-used]
            :writes [:iterations-used]))
        child-id (orc/build-workflow! ctx child)
        parent
        (orc/workflow canonical-workflow-name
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
            :iterations-used :int
            :workflow-termination-reason :string})
          (orc/fallback "route"
            (orc/sequence "done"
              (orc/condition "gate-passed?"
                :check {:key :iterations-used :op :equals :value 2})
              (orc/code "record-gate-pass"
                :fn "ai.obney.orc.ontology.ev4-canonical-evolution-run-test/record-gate-pass"
                :reads [] :writes [:workflow-termination-reason]))
            (orc/sequence "continue"
              (orc/delegate "intervention"
                :target-sheet-id child-id
                :reads [:iterations-used]
                :writes [:iterations-used])
              (orc/condition "request-root-retick"
                :check {:key :iterations-used :op :equals :value -1
                        :on-fail :running}))))
        parent-id (orc/build-workflow! ctx parent)]
    (h/run-and-apply! ctx
                      (h/make-publish-version-command
                       child-id :description "EV-4 composed child"))
    (h/run-and-apply! ctx
                      (h/make-publish-version-command
                       parent-id :description "EV-4 composed root"))
    parent-id))

(defn- public-var [symbol]
  (ns-resolve 'ai.obney.orc.ontology.interface symbol))

(defn- invoke-run! [ctx params]
  (if-let [run! (public-var 'run-evolution!)]
    (run! ctx params)
    {:ev4/missing-public-boundary? true}))

(defn- get-run [ctx run-id]
  (when-let [f (public-var 'get-evolver-run)]
    (f ctx run-id)))

(defn- get-passes [ctx run-id]
  (when-let [f (public-var 'get-source-passes)]
    (f ctx run-id)))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-4 fixture " (random-uuid)) :scope :custom})))

(defn- valid-request [ontology-id command-id]
  {:command/id command-id
   :ontology-id ontology-id
   :goal "Build a connected test ontology"
   :sources sources
   :budget budget
   :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages})

(defn- anomaly? [result]
  (some? (::anom/category result)))

(deftest canonical-start-creates-run-source-passes-and-linked-trace
  (testing "the successful rule creates and projects its complete entity graph"
    (h/with-async-test-context [ctx]
      (build-and-publish-canonical! ctx)
      (let [ontology-id (create-ontology! ctx)
            result (invoke-run! ctx (valid-request ontology-id (random-uuid)))
            run-id (:run-id result)
            run (get-run ctx run-id)
            passes (get-passes ctx run-id)
            events (:events result)]
        (is (some? (public-var 'run-evolution!)) "the canonical public operation exists")
        (is (some? (public-var 'get-evolver-run)) "the run projection has a public read")
        (is (some? (public-var 'get-source-passes)) "Source passes have a public read")
        (is (uuid? run-id) (str "a successful request returns one run identity: " result))
        (is (= ontology-id (:ontology-id run)))
        (is (= "Build a connected test ontology" (:goal run)))
        (is (= sources (:sources run)))
        (is (= :running (:lifecycle run)))
        (is (nil? (:outcome run)))
        (is (nil? (:termination-reason run)))
        (is (uuid? (:execution-trace-id run)) "the Grain record links to one ORC trace")
        (is (= (:trace-id result) (:execution-trace-id run)))
        ;; ORC's trace-id is its durable tick/execution identity. The runtime
        ;; intentionally returns no second, parallel :execution-id.
        (is (= (:trace-id result) (:execution-id run)))
        (is (= budget (:budget run)))
        (is (= retrieval-profile (:retrieval-profile run)))
        (is (= mandatory-stages (:mandatory-stages run)))
        (is (= #{} (:completed-stages run)))
        (is (= #{} (:degraded-signals run)))
        (is (= 0 (:iterations-used run)))
        (is (= sources (mapv :source passes)))
        (is (every? #(= run-id (:run-id %)) passes))
        (is (every? #(= {:model-spec nil
                         :selected-containers []
                         :outcome :pending
                         :drafts-extracted 0
                         :concepts-committed 0
                         :keying-proposals []
                         :windows []
                         :refusals []
                         :extraction-attempts []
                         :refusal-reason nil}
                        (select-keys % [:model-spec :selected-containers :outcome
                                        :drafts-extracted :concepts-committed
                                        :keying-proposals :windows :refusals
                                        :extraction-attempts :refusal-reason]))
                    passes))
        (is (seq events) "the public result exposes the actual domain events")
        (doseq [event events]
          (let [schema (get @schema-util/registry* (:event/type event))]
            (is (some? schema) (str "event schema is registered: " (:event/type event)))
            (is (m/validate schema event) (str "event is schema-valid: " event))))))))

(deftest invalid-canonical-starts-fail-closed-before-execution
  (testing "each StartCanonicalEvolutionRun precondition rejects without a run"
    (h/with-async-test-context [ctx]
      (build-and-publish-canonical! ctx)
      (let [ontology-id (create-ontology! ctx)
            base (valid-request ontology-id (random-uuid))
            cases [{:name :no-sources :request (assoc base :command/id (random-uuid) :sources [])}
                   {:name :no-graph-bfs
                    :request (assoc base :command/id (random-uuid)
                                    :retrieval-profile {:name "bad"
                                                        :signals [{:signal :lexical
                                                                   :requirement :mandatory}]})}
                   {:name :nonpositive-budget
                    :request (assoc base :command/id (random-uuid)
                                    :budget {:limits [{:dimension :model-calls
                                                      :amount 0
                                                      :enforcement :enforced}]})}
                   {:name :unsupported-enforced-budget
                    :request (assoc base :command/id (random-uuid)
                                    :budget {:limits [{:dimension :tokens
                                                      :amount 10
                                                      :enforcement :enforced}]})}]]
        (is (some? (public-var 'run-evolution!)) "the public operation exists")
        (doseq [{:keys [name request]} cases]
          (let [result (invoke-run! ctx request)]
            (is (anomaly? result) (str name " must reject: " result))
            (is (nil? (:run-id result)) (str name " must create no run"))))))))

(deftest authorization-tenant-and-publication-are-hard-start-boundaries
  (testing "authorization, tenant ownership, and a published canonical workflow are required"
    (h/with-async-test-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            request (valid-request ontology-id (random-uuid))
            missing-publication (invoke-run! ctx request)
            unauthorized (invoke-run! (dissoc ctx :tenant-id)
                                      (assoc request :command/id (random-uuid)))
            cross-tenant (invoke-run! (assoc ctx :tenant-id (random-uuid))
                                      (assoc request :command/id (random-uuid)))]
        (is (some? (public-var 'run-evolution!)) "the public operation exists")
        (is (anomaly? missing-publication) "a missing published root is loud")
        (is (anomaly? unauthorized) "a tenant-less caller is denied")
        (is (anomaly? cross-tenant) "another tenant cannot run this Ontology")
        (is (every? nil? (map :run-id [missing-publication unauthorized cross-tenant])))))))

(deftest command-retry-and-late-trace-link-cannot-fork-run-identity
  (testing "one request identity owns one Evolver run and one immutable trace link"
    (h/with-async-test-context [ctx]
      (build-and-publish-canonical! ctx)
      (let [ontology-id (create-ontology! ctx)
            command-id (random-uuid)
            request (valid-request ontology-id command-id)
            first-result (invoke-run! ctx request)
            retry-result (invoke-run! ctx request)
            run-id (:run-id first-result)
            original-trace (:execution-trace-id (get-run ctx run-id))
            late-result
            (cp/process-command
             (assoc ctx :command
                    {:command/name :ontology/link-evolution-execution
                     :command/id (random-uuid)
                     :command/timestamp (time/now)
                     :run-id run-id
                     :execution-trace-id (random-uuid)
                     :execution-id (random-uuid)}))]
        (is (uuid? run-id) (str "first start succeeds: " first-result))
        (is (= run-id (:run-id retry-result)) "command retry returns the original run")
        (is (= (:trace-id first-result) (:trace-id retry-result))
            "retry cannot start a second ORC Execution")
        (is (anomaly? late-result) "a conflicting late trace link is rejected")
        (is (= original-trace (:execution-trace-id (get-run ctx run-id))))))))

(deftest completed-stage-recording-is-idempotent-and-run-scoped
  (testing "a completed stage is a durable set fact and a terminal/unknown run cannot accept it"
    (h/with-async-test-context [ctx]
      (build-and-publish-canonical! ctx)
      (let [ontology-id (create-ontology! ctx)
            result (invoke-run! ctx (valid-request ontology-id (random-uuid)))
            run-id (:run-id result)
            command-id (random-uuid)
            command {:command/name :ontology/record-evolution-stage
                     :command/id command-id
                     :command/timestamp (time/now)
                     :run-id run-id
                     :stage :survey}
            first-record (cp/process-command (assoc ctx :command command))
            retry-record (cp/process-command (assoc ctx :command command))
            unknown-record (cp/process-command
                            (assoc ctx :command
                                   (assoc command :command/id (random-uuid)
                                                  :run-id (random-uuid))))]
        (is (uuid? run-id) (str "fixture run starts: " result))
        (is (nil? (::anom/category first-record)) (str "stage records: " first-record))
        (is (empty? (:command-result/events retry-record)) "same command is append-idempotent")
        (is (= #{:survey} (:completed-stages (get-run ctx run-id))))
        (is (anomaly? unknown-record) "an unknown run cannot acquire a stage fact")))))

(deftest det-e2e-133-composed-delegate-reticks-under-one-canonical-execution
  (testing "the canonical public run preserves delegate writes across one root execution"
    (h/with-async-test-context [ctx]
      (build-and-publish-composed-canonical!
       ctx "ai.obney.orc.ontology.ev4-canonical-evolution-run-test/increment-iteration")
      (let [ontology-id (create-ontology! ctx)
            result (invoke-run! ctx (valid-request ontology-id (random-uuid)))
            run (get-run ctx (:run-id result))
            trace-id (:trace-id result)]
        (is (some? (public-var 'run-evolution!)) "the canonical public operation exists")
        (is (= :success (:status result)) (str "domain branch terminates before safety cap: " result))
        (is (= 2 (get-in result [:outputs :iterations-used])))
        (is (= "gate-passed" (get-in result [:outputs :workflow-termination-reason])))
        (is (= trace-id (:execution-trace-id run)))
        (is (uuid? trace-id))
        (when (uuid? trace-id)
          (is (h/settle-until!
               #(= 3
                   (count (get-in (h/run-query ctx {:query/name :sheet/get-trace-family
                                                     :trace-id trace-id})
                                  [:query/result :traces]))))
              "one root trace and two delegated child traces settle"))))))

(deftest det-e2e-133-hard-delegate-failure-is-not-domain-exhaustion
  (testing "a delegated failure remains failure and cannot fabricate a domain reason"
    (h/with-async-test-context [ctx]
      (build-and-publish-composed-canonical!
       ctx "ai.obney.orc.ontology.ev4-canonical-evolution-run-test/fail-second-iteration")
      (let [ontology-id (create-ontology! ctx)
            result (invoke-run! ctx (valid-request ontology-id (random-uuid)))
            run (get-run ctx (:run-id result))]
        (is (some? (public-var 'run-evolution!)) "the canonical public operation exists")
        (is (= :failure (:status result)) (str "hard child failure stays failure: " result))
        (is (= 1 (get-in result [:outputs :iterations-used])))
        (is (nil? (get-in result [:outputs :workflow-termination-reason])))
        (is (= (:trace-id result) (:execution-trace-id run)))))))
