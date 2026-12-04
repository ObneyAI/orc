(ns ai.obney.orc.ontology.reg1-gate-declared-writes-test
  "REG-1 — the CQ gate must honour its own declared-writes contract.

   MEASURED REGRESSION. The pseo isolation build dies in ~37s at
   `:failed-at-derive-cqs` with 0 concepts, never reaching Model, the keying gate
   or reconcile. Bisected by clean-worktree control runs: WORKS at the URI-spine
   checkpoint, sweep-2 and sweep-3; BROKEN from sweep-4 onward.

   Root cause, read from the failing run's own store:
     - the `gate` node declares `:writes [:cq-verdict :graph-health]`
     - `get-graph-health` returns nil when no CQ has ever been evaluated — its
       documented and correct contract
     - `gate-code` passed that nil straight through as a DECLARED write
     - sweep-4 (`85ec5fbd`, \"enforce deterministic workflow and ontology
       contracts\") made a nil declared write a HARD FAILURE, where it had
       previously been tolerated

   So the executor's tightening is CORRECT and this is our latent defect: a node
   promising a write must produce one. The fix belongs at the NODE boundary —
   neither the executor's contract nor the read-model's honest nil should bend.

   A zero-state metric is the right value: 0 evaluated CQs means a pass-rate of
   0.0, so the exit gate still correctly refuses to pass such a build. It is the
   difference between \"the graph is unhealthy\" and \"we have no idea\", and the
   latter must not read as a missing write."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.validate-cq-subbehavior :as vcq]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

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

(defn- create-context
  "A real in-memory context — the gate reads the projection, so a bare map
   cannot exercise it (that would test the fixture, not the contract)."
  []
  (rmp/l1-clear!)
  (let [owned (volatile! {cache-dir-key (str "/tmp/reg1-test-" (random-uuid))})]
    (try
      (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
            _ (vswap! owned assoc :event-pubsub ps)
            event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
            _ (vswap! owned assoc :event-store event-store)
            cache (kv/start (lmdb/->KV-Store-LMDB
                             {:storage-dir (cache-dir-key @owned) :db-name "test"}))]
        (vswap! owned assoc :cache cache :tenant-id (random-uuid))
        @owned)
      (catch Throwable t
        (try
          (stop-context! @owned)
          (catch Throwable cleanup-failure
            (.addSuppressed t cleanup-failure)))
        (throw t)))))

(defmacro ^:private with-context [[ctx-sym] & body]
  `(let [~ctx-sym (create-context)]
     (try
       ~@body
       (finally
         (stop-context! ~ctx-sym)))))

(deftest gate-code-never-returns-a-nil-declared-write
  (testing "with NO CQs evaluated, gate-code still produces BOTH declared writes —
            a nil would fail the node under the executor's declared-writes
            contract and kill the whole build"
    (with-context [ctx]
      (let [out (vcq/gate-code (assoc ctx
                                      :inputs {:ontology-id (random-uuid)
                                               :judge-fn nil}))]
        (is (contains? out vcq/graph-health-key)
            "the graph-health write is present")
        (is (some? (get out vcq/graph-health-key))
            "and is NOT nil — this is the exact regression")
        (is (contains? out vcq/cq-verdict-key)
            "the cq-verdict write is present")
        (is (some? (get out vcq/cq-verdict-key))
            "and is NOT nil")))))

(deftest zero-state-graph-health-cannot-pass-the-exit-gate
  (testing "the zero-state is honest: no evaluated CQs must NOT look healthy.
            Pass-rate 0.0 keeps the exit criterion refusing the build"
    (with-context [ctx]
      (let [out (vcq/gate-code (assoc ctx
                                      :inputs {:ontology-id (random-uuid) :judge-fn nil}))
            gh (get out vcq/graph-health-key)]
        (is (zero? (:total-cqs gh)) "zero CQs evaluated is reported as zero")
        (is (zero? (:pass-rate gh))
            "pass-rate 0.0 — the exit gate (>= 0.8) still refuses this build")
        (is (not (pos? (:unknown-rate gh)))
            "and it does not fabricate an unknown-rate either")))))
