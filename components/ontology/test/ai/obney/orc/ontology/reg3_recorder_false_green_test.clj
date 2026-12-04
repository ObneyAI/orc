(ns ai.obney.orc.ontology.reg3-recorder-false-green-test
  "REG-3 — a recorder must not report success when nothing landed.

   FOUND BY REF-1, in its own recorder, then traced to IK-4's landed
   `record-model-spec-revision!`:

     `cp/process-command` RETURNS anomalies. It does not throw them.

   An unknown command, a pre-handler Malli rejection and an event-store append
   failure all come back as `::anom/category` ON THE RESULT. So a recorder shaped
   as `(try (cp/process-command …) {:recorded? true} (catch Throwable …))`
   discards that result and reports success while NOTHING LANDED.

   This is the exact false-green class this arc exists to abolish — the same
   disease as a dead guard, a vacuous assertion, and a gate that reports zero
   namespaces as green. It was found INSIDE the slice built to abolish it.

   The claim it undermined was real but unsound: a live pseo build reported
   `:model-spec-revision {:recorded? true}` and the event genuinely DID land
   (verified in the store) — but the check that told us so would have said the
   same thing had the write been rejected.

   RED BY DESIGN. `record-model-spec-revision!` currently answers `:recorded?
   true` for a write the event store refused. Do not weaken this test."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

(defn- delete-dir-recursively [^String path]
  (let [file (java.io.File. path)]
    (when (.exists file)
      (when (.isDirectory file)
        (doseq [child (.listFiles file)]
          (delete-dir-recursively (.getPath child))))
      (.delete file))))

(defn- stop-context! [{:keys [event-pubsub event-store cache]
                       ::keys [cache-dir]}]
  ;; Stop the publisher before its dependencies, then release LMDB before
  ;; deleting this context's private directory. Attempt every cleanup even if
  ;; an earlier one fails, and preserve the first cleanup failure for the test.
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
    (attempt! #(when cache-dir (delete-dir-recursively cache-dir)))
    (when-let [t @failure]
      (throw t))))

(defn- base-context []
  (rmp/l1-clear!)
  (let [resources (volatile! {::cache-dir (str "/tmp/reg3-test-" (random-uuid))})]
    (try
      (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
            _ (vswap! resources assoc :event-pubsub ps)
            event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
            _ (vswap! resources assoc :event-store event-store)
            cache (kv/start (lmdb/->KV-Store-LMDB
                             {:storage-dir (::cache-dir @resources) :db-name "test"}))]
        (vswap! resources assoc :cache cache)
        @resources)
      (catch Throwable t
        (try
          (stop-context! @resources)
          (catch Throwable cleanup-failure
            (.addSuppressed t cleanup-failure)))
        (throw t)))))

(defmacro with-context [[ctx-sym] & body]
  `(let [~ctx-sym (base-context)]
     (try
       ~@body
       (finally
         (stop-context! ~ctx-sym)))))

(def ^:private spec
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}]})

(def ^:private source {:type :excel :path "/tmp/x.xlsx"})

(deftest a-refused-write-is-never-reported-as-recorded
  (testing "the event store REFUSES the append (no tenant), cp/process-command
            RETURNS that anomaly rather than throwing, and the recorder must NOT
            claim success"
    (with-context [ctx]                         ; deliberately no :tenant-id
      (let [out (ce/record-model-spec-revision! ctx (random-uuid) source spec)]
        (is (false? (:recorded? out))
            "a write the store refused is reported as NOT recorded — this is the bug")
        (is (some? (:reason out))
            "and the reason is surfaced, so the failure is diagnosable")))))

(deftest a-successful-write-is-still-reported-as-recorded
  (testing "REGRESSION GUARD — the honest success path is unchanged, and the claim
            is backed by the projection, not by the recorder's own say-so"
    (with-context [base-ctx]
      (let [ctx (assoc base-ctx :tenant-id (random-uuid))
            oid (random-uuid)
            out (ce/record-model-spec-revision! ctx oid source spec)]
        (is (true? (:recorded? out)))
        (is (some? (ontology/get-current-model-spec ctx oid (:source-id out)))
            "and the revision is genuinely readable from the projection")))))

(deftest reported-success-always-matches-the-projection
  (testing "the property that makes the flag trustworthy: :recorded? true implies
            a readable revision, and :recorded? false implies none. Without this,
            the flag is decoration"
    (doseq [[label tenant-id] [["no-tenant (refused)" nil]
                               ["with-tenant (ok)"    (random-uuid)]]]
      (with-context [base-ctx]
        (let [ctx (cond-> base-ctx tenant-id (assoc :tenant-id tenant-id))
              oid (random-uuid)
              out (ce/record-model-spec-revision! ctx oid source spec)
              readable? (some? (ontology/get-current-model-spec ctx oid (:source-id out)))]
          (is (= (boolean (:recorded? out)) readable?)
              (str label " — the reported outcome matches what is actually in the store")))))))
