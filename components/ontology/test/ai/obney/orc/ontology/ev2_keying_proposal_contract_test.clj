(ns ai.obney.orc.ontology.ev2-keying-proposal-contract-test
  "EV-2 propagated contract — an explicit justified Keying proposal is a
   tenant-scoped, Source-pass-owned fact. It is recorded and surfaced; it does
   not silently authorize a mismatching Model-spec.

   Generated tests are contract: do not weaken them to make implementation pass.

   Allium obligations:
   - value-equality.KeyingProposal
   - entity-fields.KeyingProposal
   - rule-success.RecordKeyingProposal"
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

(def ^:private sources
  [{:type :csv :path "fixtures/source-a.csv"}
   {:type :csv :path "fixtures/source-b.csv"}])

(def ^:private cache-dir-key ::cache-dir)

(defn- delete-dir-recursively! [^java.io.File file]
  (when (.exists file)
    (when (.isDirectory file)
      (doseq [child (.listFiles file)]
        (delete-dir-recursively! child)))
    (.delete file)))

(defn- stop-context! [{:keys [event-pubsub event-store cache]
                       ::keys [cache-dir]}]
  (let [failure (volatile! nil)
        attempt! (fn [f]
                   (try
                     (f)
                     (catch Throwable t
                       (if-let [first-failure @failure]
                         (.addSuppressed ^Throwable first-failure t)
                         (vreset! failure t)))))]
    (attempt! #(when event-pubsub (pubsub/stop event-pubsub)))
    (attempt! #(rmp/l1-clear!))
    (attempt! #(when event-store (es/stop event-store)))
    (attempt! #(when cache (kv/stop cache)))
    (attempt! #(when cache-dir (delete-dir-recursively! (java.io.File. cache-dir))))
    (when-let [t @failure]
      (throw t))))

(defn- create-context []
  (rmp/l1-clear!)
  (let [owned (volatile! {cache-dir-key
                          (str "/tmp/ev2-keying-proposal-" (random-uuid))})]
    (try
      (let [event-pubsub (pubsub/start {:type :core-async :topic-fn :event/type})
            _ (vswap! owned assoc :event-pubsub event-pubsub)
            event-store (es/start {:conn {:type :in-memory}
                                   :event-pubsub event-pubsub
                                   :logger nil})
            _ (vswap! owned assoc :event-store event-store)
            cache (kv/start
                   (lmdb/->KV-Store-LMDB
                    {:storage-dir (cache-dir-key @owned)
                     :db-name "test"}))]
        (vswap! owned assoc :cache cache :tenant-id (random-uuid))
        @owned)
      (catch Throwable t
        (try
          (stop-context! @owned)
          (catch Throwable cleanup-failure
            (.addSuppressed t cleanup-failure)))
        (throw t)))))

(defn- start-run! [ctx ontology-id]
  (let [run-id (random-uuid)
        result
        (cp/process-command
         (assoc ctx
                :ontology/public-api? true
                :command
                {:command/name :ontology/start-evolution-run
                 :command/id run-id
                 :command/timestamp (time/now)
                 :ontology-id ontology-id
                 :goal "Unify two sources"
                 :sources sources
                 :budget {:limits [{:dimension :model-calls
                                    :amount 8
                                    :enforcement :enforced}]}
                 :retrieval-profile
                 {:name "default"
                  :signals [{:signal :graph-bfs :requirement :mandatory}]}
                 :mandatory-stages #{:survey :model :extraction :reconcile}}))]
    (is (nil? (::anom/category result)) (str "Source-pass setup must land: " result))
    run-id))

(defn- public-record! [ctx params]
  (if-let [record! (ns-resolve 'ai.obney.orc.ontology.interface
                               'record-keying-proposal!)]
    (record! ctx params)
    {:ev2/missing-public-boundary? true}))

(defn- fixture [ctx]
  (let [ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:name (str "EV-2 fixture " (random-uuid)) :scope :custom}))
        run-id (start-run! ctx ontology-id)
        passes (ontology/get-source-passes ctx run-id)]
    {:ctx ctx :ontology-id ontology-id :run-id run-id :passes passes}))

(defmacro ^:private with-fixture [[fixture-sym] & body]
  `(let [ctx# (create-context)]
     (try
       (let [~fixture-sym (fixture ctx#)]
         ~@body)
       (finally
         (stop-context! ctx#)))))

(deftest explicit-justified-proposal-is-recorded-on-exact-source-pass
  (testing "the public command records and surfaces one complete proposal without touching sibling passes"
    (with-fixture [fx]
      (let [{:keys [ctx ontology-id run-id passes]} fx
          target (second passes)
          proposal {:entity-type "Account"
                    :proposed-keying
                    {:entity-type "Account"
                     :keying-fields #{"tenant id" "account id"}}
                    :justification
                    "The source declares account identifiers only within a tenant."}
          result (public-record! ctx {:pass-id (:pass-id target)
                                      :proposal proposal})
          projected (ontology/get-source-passes ctx run-id)
          untouched (first projected)
          recorded (-> projected second :keying-proposals first)
          event (first (:events result))]
      (is (some? (ns-resolve 'ai.obney.orc.ontology.interface
                             'record-keying-proposal!))
          "the proposal has an authorized public command boundary")
      (is (nil? (::anom/category result)) (str "explicit proposal must land: " result))
      (is (= [] (:keying-proposals untouched)) "the sibling Source pass is unchanged")
      (is (= (:pass-id target) (:pass-id (second projected))))
      (is (= proposal (dissoc recorded :surfaced)))
      (is (true? (:surfaced recorded)) "projection explicitly says the proposal was surfaced")
      (is (= proposal
             (dissoc (assoc-in recorded
                               [:proposed-keying :keying-fields]
                               (into #{} ["account id" "tenant id"]))
                     :surfaced))
          "keying-field declaration order does not create a different proposal")
      (is (= :ontology/keying-proposal-recorded (:event/type event)))
      (is (contains? (:event/tags event) [:ontology ontology-id]))
      (is (contains? (:event/tags event) [:evolution-run run-id]))
      (is (contains? (:event/tags event) [:source-pass (:pass-id target)]))
      (is (true? (:surfaced event)))
      (is (= proposal (:proposal event)))
      (let [schema (get @schema-util/registry* (:event/type event))]
        (is (some? schema) "the durable proposal event has a registered schema")
        (is (and schema (m/validate schema event))
            (str "the durable event is schema-valid: " event)))))))

(deftest bare-disagreement-cannot-fabricate-a-keying-proposal
  (testing "fields resembling a mismatch are not an explicit justified proposal"
    (with-fixture [fx]
      (let [{:keys [ctx run-id passes]} fx
          target (first passes)
          result (public-record! ctx {:pass-id (:pass-id target)
                                      :entity-type "Account"
                                      :proposed-keying
                                      {:entity-type "Account"
                                       :keying-fields #{"account id"}}})]
      (is (some? (::anom/category result)) (str "a bare mismatch must be rejected: " result))
      (is (= [] (:keying-proposals
                 (first (ontology/get-source-passes ctx run-id))))
          "rejection records no inferred, fuzzy-matched, or fabricated proposal")))))
