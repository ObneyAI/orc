(ns ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test
  "EV-7A propagated public contract for durable Container selection and one
   successful, trace-attributed extraction attempt.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.
   Stable obligations: the 33 IDs owned by EV-7A."
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def sources
  [{:type :csv :path "fixtures/ev7a-people.csv"}])

(def budget
  {:limits [{:dimension :model-calls
             :amount 1
             :enforcement :enforced}]})

(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(def selected-container
  {:name "people" :path "people.csv" :shape :table})

(def authored-draft
  {:uri "urn:ev7a:person:1" :entity-type "Person"})

(defn author-one-draft [_]
  {:concept-drafts [authored-draft]})

(defn prepare-fixture-container
  [{:keys [inputs] :as ctx}]
  {:source-pass-id
   (:pass-id (first (ontology/get-source-passes ctx (:evolution-run-id inputs))))
   :container-key "people"})

(defn record-fixture-selection
  [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        pass (first (ontology/get-source-passes ctx run-id))
        boundary (ns-resolve 'ai.obney.orc.ontology.interface
                             'record-container-selection!)
        result (when (and boundary pass)
                 (boundary ctx {:command/id
                                (java.util.UUID/nameUUIDFromBytes
                                 (.getBytes (str "ev7a-selection/" run-id)
                                            java.nio.charset.StandardCharsets/UTF_8))
                                :pass-id (:pass-id pass)
                                :selected-containers [selected-container]}))]
    {:selection-recorded (and (some? result)
                              (nil? (::anom/category result)))
     :source-pass-id (:pass-id pass)
     :container-key "people"}))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-canonical-fixture! [ctx suffix select-in-workflow?]
  (let [draft-schema
        [:vector [:map {:closed false}
                  [:uri :string]
                  [:entity-type :string]]]
        child-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7a-container@v1/" suffix)
           (orc/blackboard {:source-pass-id :uuid
                            :container-key :string
                            :concept-drafts draft-schema})
           (orc/code "author-one-draft"
             :fn "ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test/author-one-draft"
             :reads [:source-pass-id :container-key]
             :writes [:concept-drafts])))
        _ (publish! ctx child-id "EV-7A deterministic Container child")
        root-id
        (orc/build-workflow!
         ctx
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
             :selection-recorded :boolean
             :source-pass-id :uuid
             :container-key :string
             :concept-drafts draft-schema})
           (if select-in-workflow?
             (orc/sequence "select-then-extract"
               (orc/code "record-selected-Container-set"
                 :fn "ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test/record-fixture-selection"
                 :reads [:evolution-run-id]
                 :writes [:selection-recorded :source-pass-id :container-key])
               (orc/delegate "extract-people"
                 :target-sheet-id child-id
                 :reads [:source-pass-id :container-key]
                 :writes [:concept-drafts]
                 :timeout-ms 5000))
             (orc/sequence "prepare-then-extract"
               (orc/code "prepare-Container-key"
                 :fn "ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test/prepare-fixture-container"
                 :reads [:evolution-run-id]
                 :writes [:source-pass-id :container-key])
               (orc/delegate "extract-people"
                 :target-sheet-id child-id
                 :reads [:source-pass-id :container-key]
                 :writes [:concept-drafts]
                 :timeout-ms 5000)))))
        _ (publish! ctx root-id "EV-7A canonical attributed-extraction fixture")]
    {:root-id root-id :child-id child-id}))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-7A fixture " (random-uuid)) :scope :custom})))

(defn- run-request
  ([ontology-id run-id]
   (run-request ontology-id run-id {}))
  ([ontology-id run-id overrides]
   (merge {:command/id run-id
           :ontology-id ontology-id
           :goal "Record one real attributed Container extraction"
           :sources sources
           :budget budget
           :retrieval-profile retrieval-profile
           :mandatory-stages mandatory-stages}
          overrides)))

(defn- public-var [sym]
  (ns-resolve 'ai.obney.orc.ontology.interface sym))

(defn- record-selection! [ctx params]
  (if-let [f (public-var 'record-container-selection!)]
    (f ctx params)
    {::anom/category ::anom/unavailable
     ::anom/message "Missing public record-container-selection! boundary"
     :events []}))

(defn- reconcile-attempt! [ctx params]
  (if-let [f (public-var 'reconcile-container-extraction-attempt!)]
    (f ctx params)
    {::anom/category ::anom/unavailable
     ::anom/message "Missing public reconcile-container-extraction-attempt! boundary"
     :events []}))

(defn- source-pass [ctx run-id]
  (first (ontology/get-source-passes ctx run-id)))

(defn- child-trace-id [ctx root-trace-id]
  (:tick-id
   (first
    (filter #(and (= :sheet/tree-tick-started (:event/type %))
                  (= root-trace-id (:parent-tick-id %)))
            (h/read-all-events ctx)))))

(defn- event-schema-valid? [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (m/validate schema event)))

(deftest one-real-container-child-becomes-one-durable-attributed-attempt
  (testing "selection lands before one server-derived attempt and both read back publicly"
    (h/with-async-test-context [ctx]
      (publish-canonical-fixture! ctx (str (random-uuid)) true)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run-result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            root-trace-id (:trace-id run-result)
            child-id (child-trace-id ctx root-trace-id)
            _ (h/settle-until!
               #(= 1 (count (:extraction-attempts (source-pass ctx run-id))))
               5000)
            run (ontology/get-evolver-run ctx run-id)
            pass (source-pass ctx run-id)
            pass-id (:pass-id pass)
            attempts (vec (:extraction-attempts pass))
            attempt (first attempts)
            child-tick (orc/get-tick ctx child-id)
            child-bb (orc/get-tick-blackboard ctx child-id)
            child-values
            (orc/value-log-resolve-values
             (:event-store ctx) (:tenant-id ctx) child-id child-bb
             [:source-pass-id :container-key :concept-drafts])
            fact-events
            (filterv #(contains? #{:ontology/container-selection-recorded
                                   :ontology/container-extraction-attempt-recorded}
                                 (:event/type %))
                     (h/read-all-events ctx))
            all-events (vec (h/read-all-events ctx))
            selection-index
            (first (keep-indexed #(when (= :ontology/container-selection-recorded
                                            (:event/type %2)) %1)
                                 all-events))
            child-start-index
            (first (keep-indexed #(when (and (= :sheet/tree-tick-started
                                                (:event/type %2))
                                             (= child-id (:tick-id %2))) %1)
                                 all-events))]
        (is (= :success (:status run-result)) (pr-str run-result))
        (is (= 2 (:max-container-extraction-attempts run))
            "the accepted run owns the positive immutable default bound")
        (is (uuid? child-id) "the attempted work is a real descendant child tick")
        (is (= :completed (:status child-tick)) (pr-str child-tick))
        (is (= "people" (:container-key child-values))
            "the durable child input binds the exact accepted Container key")
        (is (= pass-id (:source-pass-id child-values))
            "the durable child input binds the exact producer-owned Source pass")
        (is (= [authored-draft]
               (:concept-drafts child-values))
            "draft count is grounded in the durable child value log")
        (is (some? (public-var 'record-container-selection!)))
        (is (some? (public-var 'reconcile-container-extraction-attempt!)))
        (is (= true (:selection-recorded pass)))
        (is (= ["people"] (:selected-containers pass)))
        (is (= 1 (count attempts)) (pr-str attempts))
        (is (= {:run-id run-id
                :pass-id pass-id
                :container-key "people"
                :execution-trace-id child-id
                :outcome :succeeded
                :drafts-produced 1
                :failure-reason nil}
               (select-keys attempt
                            [:run-id :pass-id :container-key :execution-trace-id
                             :outcome :drafts-produced :failure-reason])))
        (is (string? (:started-at attempt)))
        (is (string? (:completed-at attempt)))
        (is (= [:ontology/container-selection-recorded
                :ontology/container-extraction-attempt-recorded]
               (mapv :event/type fact-events)))
        (is (every? event-schema-valid? fact-events)
            (str "every landed domain fact is schema-valid: " fact-events))
        (is (and (int? selection-index)
                 (int? child-start-index)
                 (< selection-index child-start-index))
            (str "selection must land before child work: "
                 {:selection-index selection-index
                  :child-start-index child-start-index}))
        (is (h/settle-until!
             #(= #{root-trace-id child-id}
                 (set
                  (map :trace-id
                       (get-in
                        (h/run-query ctx {:query/name :sheet/get-trace-family
                                          :trace-id root-trace-id})
                        [:query/result :traces])))))
            "the public trace family exposes the exact root/child lineage")))))

(deftest selection-and-attempt-ownership-fail-closed
  (testing "invalid keys, tenants, pass ownership and child lineage create no facts"
    (h/with-async-test-context [ctx]
      (publish-canonical-fixture! ctx (str (random-uuid)) false)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (source-pass ctx run-id))
            child-id (child-trace-id ctx (:trace-id result))
            cases
            [(record-selection! ctx {:command/id (random-uuid)
                                     :pass-id pass-id
                                     :selected-containers [{:path "missing-name.csv"}]})
             (record-selection! ctx {:command/id (random-uuid)
                                     :pass-id pass-id
                                     :selected-containers [selected-container
                                                           selected-container]})
             (record-selection! (assoc ctx :tenant-id (random-uuid))
                                {:command/id (random-uuid)
                                 :pass-id pass-id
                                 :selected-containers [selected-container]})
             (reconcile-attempt! ctx {:command/id (random-uuid)
                                      :pass-id pass-id
                                      :container-key "not-selected"
                                      :execution-trace-id child-id})
             (reconcile-attempt! ctx {:command/id (random-uuid)
                                      :pass-id pass-id
                                      :container-key "people"
                                      :execution-trace-id (random-uuid)})]
            pass (source-pass ctx run-id)]
        (is (every? #(some? (::anom/category %)) cases) (pr-str cases))
        (is (= false (:selection-recorded pass)))
        (is (= [] (:selected-containers pass)))
        (is (= [] (:extraction-attempts pass)))))))

(deftest reconciliation-is-idempotent-and-bounded-by-the-accepted-run
  (testing "one accepted child tuple cannot be duplicated and an override is immutable"
    (h/with-async-test-context [ctx]
      (publish-canonical-fixture! ctx (str (random-uuid)) false)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (run-request ontology-id run-id
                                     {:max-container-extraction-attempts 1}))
            pass-id (:pass-id (source-pass ctx run-id))
            child-id (child-trace-id ctx (:trace-id result))
            selection-command-id (random-uuid)
            attempt-command-id (random-uuid)
            selection (record-selection!
                       ctx {:command/id selection-command-id
                            :pass-id pass-id
                            :selected-containers [selected-container]})
            selection-retry (record-selection!
                             ctx {:command/id selection-command-id
                                  :pass-id pass-id
                                  :selected-containers [selected-container]})
            attempt (reconcile-attempt!
                     ctx {:command/id attempt-command-id
                          :pass-id pass-id
                          :container-key "people"
                          :execution-trace-id child-id})
            attempt-retry (reconcile-attempt!
                           ctx {:command/id attempt-command-id
                                :pass-id pass-id
                                :container-key "people"
                                :execution-trace-id child-id})
            duplicate-tuple (reconcile-attempt!
                             ctx {:command/id (random-uuid)
                                  :pass-id pass-id
                                  :container-key "people"
                                  :execution-trace-id child-id})
            run (ontology/get-evolver-run ctx run-id)
            pass (source-pass ctx run-id)]
        (is (= :success (:status result)) (pr-str result))
        (is (= 1 (:max-container-extraction-attempts run)))
        (is (= 1 (count (:events selection))))
        (is (empty? (:events selection-retry)))
        (is (= 1 (count (:events attempt))))
        (is (empty? (:events attempt-retry)))
        (is (some? (::anom/category duplicate-tuple)) (pr-str duplicate-tuple))
        (is (= 1 (count (:extraction-attempts pass))))))))
