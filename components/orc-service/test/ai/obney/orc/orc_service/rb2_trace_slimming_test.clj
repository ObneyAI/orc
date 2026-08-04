(ns ai.obney.orc.orc-service.rb2-trace-slimming-test
  "RB-2a: The stored :sheet/execution-traced event no longer inlines each
   node's full :inputs/:outputs — they carry the SHAPE only, with values
   durable in the granular [:tick tick-id] node-execution / value-written
   events. build-node-traces produces light-metadata entries; the summary
   screens stay slim.

   NOTE on supersession: the storage-amplification design adopted the
   size-profiles model as canonical. The :sheet/execution-traced schema now
   REQUIRES the trace-level :input-snapshot/:output-snapshot (size-profiled,
   stored on the event), so the retired RB-2b variant — omit the snapshots and
   reconstruct them on demand — no longer holds and its assertions were
   removed here (they live in git history at 300e9917). On-demand per-node
   I/O and the trace-assembly snapshot contract are covered canonically by
   trace_assembly_test and (for value-log rehydration fidelity)
   evaluation/trace_fidelity_test. What remains below pins the still-current
   facts: light node-traces carry no inline I/O, the summary screens are
   unchanged, back-compat stored snapshots are returned verbatim, and the
   public pure-fold blackboard reconstruction (used by library consumers that
   hold only events) is value-correct."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.todo-processors :as td]
            [ai.obney.orc.orc-service.core.tracing :as tracing]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

;; =============================================================================
;; Event fixtures — append real node-execution events to a real store
;; =============================================================================

(defn- append-started!
  [ctx sheet-id tick-id node-id inputs]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event
                        {:type :sheet/node-execution-started
                         :tags #{[:sheet sheet-id] [:node node-id] [:tick tick-id]}
                         :body {:sheet-id sheet-id
                                :tick-id tick-id
                                :node-id node-id
                                :inputs inputs}})]}))

(defn- append-completed!
  "Append a node-execution-completed event. :inputs carries the execution
   context (map-each keys) exactly as the real complete-node-execution command
   does (todo_processors.clj:1144) — this is what correlates it to the matching
   started event."
  [ctx sheet-id tick-id node-id status writes inputs]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event
                        {:type :sheet/node-execution-completed
                         :tags #{[:sheet sheet-id] [:node node-id] [:tick tick-id]}
                         :body (cond-> {:sheet-id sheet-id
                                        :tick-id tick-id
                                        :node-id node-id
                                        :status status}
                                 (seq writes) (assoc :writes writes)
                                 (seq inputs) (assoc :inputs inputs))})]}))

;; =============================================================================
;; Test 1 — reroute preserves the UI contract (full inputs/outputs, byte-identical)
;; =============================================================================

;; RB-2a's node-trace-detail-sources-inputs-outputs-from-granular-events was
;; retired: under the size-profiles design node-trace-detail keys off the
;; stored trace's node-traces (:read-keys/:write-keys) and resolves VALUES from
;; the tick's :sheet/execution-value-written log — it no longer reconstructs
;; from a bare started/completed pair with no stored trace. That contract is
;; covered canonically by trace_assembly_test (node-trace-detail) and
;; evaluation/trace_fidelity_test (value-log rehydration fidelity). The
;; not-found path below still holds.

(deftest node-trace-detail-not-found-when-no-events
  (testing "Unknown node-id / no granular events → not-found anomaly (path preserved)"
    (h/with-test-context [ctx]
      (let [result (h/run-query ctx {:query/name :sheet/node-trace-detail
                                     :query/id (random-uuid)
                                     :trace-id (random-uuid)
                                     :node-id (random-uuid)
                                     :auth-claims {:user "test"}})]
        (is (= ::anom/not-found (::anom/category result)))))))

;; =============================================================================
;; Test 2 — slimming: built node-traces carry NO :inputs/:outputs
;; =============================================================================

(deftest build-node-traces-omits-inputs-and-outputs
  (testing "build-node-traces produces light-metadata entries only — no
            :inputs / :outputs keys (they now live in the granular events)."
    (let [node-id (random-uuid)
          nodes-by-id {node-id {:name "Extract" :type :leaf :parent-id nil}}
          ts (time/now)
          started-events [{:event/type :sheet/node-execution-started
                           :event/timestamp ts
                           :node-id node-id
                           :inputs {:document "big text" ::td/map-each-index 0}}]
          completed-events [{:event/type :sheet/node-execution-completed
                             :event/timestamp ts
                             :node-id node-id
                             :status :success
                             :duration-ms 120
                             ;; execution context correlates it to the started event
                             :inputs {::td/map-each-index 0}
                             :writes {:concept-drafts [{:id 1} {:id 2}]}}]
          traces (td/build-node-traces nodes-by-id started-events completed-events)]
      (is (= 1 (count traces)))
      (let [t (first traces)]
        (is (not (contains? t :inputs)) "node trace must NOT carry :inputs")
        (is (not (contains? t :outputs)) "node trace must NOT carry :outputs")
        ;; light metadata preserved
        (is (= node-id (:node-id t)))
        (is (= "Extract" (:node-name t)))
        (is (= :leaf (:node-type t)))
        (is (= :success (:status t)))
        (is (= 120 (:duration-ms t)))))))

;; =============================================================================
;; Test 3 — summary path regression: run-detail-screen / runs-screen unaffected
;; =============================================================================

(defn- store-trace!
  [ctx sheet-id trace-id node-traces]
  (h/run-command ctx {:command/name :sheet/store-execution-trace
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :auth-claims {:user "test"}
                      :trace-id trace-id
                      :sheet-id sheet-id
                      :started-at (str (time/now))
                      :completed-at (str (time/now))
                      :duration-ms 500
                      :status :success
                      :input-snapshot {}
                      :output-snapshot {}
                      :node-traces node-traces}))

;; =============================================================================
;; RB-2b Test 1 — the stored event carries NO trace-level snapshots
;; =============================================================================

(defn- store-slim-trace!
  "Store a trace the way the RB-2b assembler now sends it: NO
   :input-snapshot/:output-snapshot on the command."
  [ctx sheet-id trace-id node-traces]
  (h/run-command ctx {:command/name :sheet/store-execution-trace
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :auth-claims {:user "test"}
                      :trace-id trace-id
                      :sheet-id sheet-id
                      :started-at (str (time/now))
                      :completed-at (str (time/now))
                      :duration-ms 500
                      :status :success
                      :node-traces node-traces}))

(defn- read-traced-event
  [ctx trace-id]
  (->> (into [] (es/read (:event-store ctx)
                         {:tags #{[:trace trace-id]}
                          :tenant-id (:tenant-id ctx)}))
       (filter #(= :sheet/execution-traced (:event/type %)))
       first))

;; RB-2b's stored-execution-traced-event-carries-no-snapshots was retired: the
;; size-profiles design makes :input-snapshot/:output-snapshot REQUIRED on the
;; :sheet/execution-traced schema (they are size-profiled, not omitted), so a
;; snapshot-less store-execution-trace is rejected by validation. The assembler
;; computing and storing the size-profiled snapshots is covered by
;; trace_assembly_test.

(defn- create-condition-workflow!
  "Minimal real workflow (sequence -> condition on a declared key), mirroring
   gepa-primitives-test's fixture. Returns sheet-id."
  [ctx]
  (let [sheet-result (h/run-and-apply! ctx (h/make-create-sheet-command :name "RB-2b"))
        sheet-id (-> sheet-result :command-result/events first :sheet-id)
        seq-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :sequence))
        seq-id (-> seq-result :command-result/events first :node-id)
        _ (h/run-and-apply! ctx (h/make-set-node-name-command sheet-id seq-id "Root"))
        _ (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :test-key :string))
        _ (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :other-key :string))
        cond-result (h/run-and-apply! ctx (h/make-create-node-command sheet-id :condition :parent-id seq-id))
        cond-id (-> cond-result :command-result/events first :node-id)
        _ (h/run-and-apply! ctx (h/make-set-node-name-command sheet-id cond-id "check-exists"))
        _ (h/run-and-apply! ctx (h/make-set-node-check-command sheet-id cond-id {:key :test-key :op :exists}))]
    sheet-id))

(defn- wait-for-traced-event
  "Poll the store for the async-assembled :sheet/execution-traced event."
  [ctx trace-id & {:keys [max-attempts delay-ms] :or {max-attempts 40 delay-ms 50}}]
  (loop [attempt 0]
    (or (read-traced-event ctx trace-id)
        (when (< attempt max-attempts)
          (Thread/sleep delay-ms)
          (recur (inc attempt))))))

;; RB-2b's assembler-stores-slim-trace-live was retired: under the
;; size-profiles design the assembler DOES compute and store the (size-profiled)
;; :input-snapshot/:output-snapshot on the :sheet/execution-traced event. The
;; live assembler contract is covered by trace_assembly_test.

(defn- append-tick-started!
  "Append a snapshot-based :sheet/tree-tick-started (the async path) so the
   tick-execution-contexts read model stores a context for this tick —
   exactly what the assembler's input-snapshot reconstruction reads."
  [ctx sheet-id tick-id inputs blackboard-entries]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event
                        {:type :sheet/tree-tick-started
                         :tags #{[:sheet sheet-id] [:tick tick-id]}
                         :body {:sheet-id sheet-id
                                :tick-id tick-id
                                :inputs inputs
                                :execution-snapshot {:blackboard-entries blackboard-entries
                                                     :nodes-by-id {}
                                                     :root-node-id (random-uuid)}}})]}))

(defn- append-value-written!
  [ctx sheet-id tick-id k v]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event
                        {:type :sheet/execution-value-written
                         :tags #{[:sheet sheet-id] [:tick tick-id]}
                         :body {:sheet-id sheet-id
                                :tick-id tick-id
                                :key k
                                :value v}})]}))

(defn- append-tick-completed!
  [ctx sheet-id tick-id root-status outputs]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event
                        {:type :sheet/tree-tick-completed
                         :tags #{[:sheet sheet-id] [:tick tick-id]}
                         :body (cond-> {:sheet-id sheet-id
                                        :tick-id tick-id
                                        :root-status root-status}
                                 outputs (assoc :outputs outputs))})]}))

;; RB-2b's detail-queries-hydrate-snapshots-from-durable-events was retired:
;; under the size-profiles design store-execution-trace REQUIRES the snapshots
;; (a slim store is schema-rejected), and the detail queries return the stored
;; snapshots rather than reconstructing them from a snapshot-less trace. The
;; stored-snapshots contract is exercised by stored-snapshots-win-for-older-events
;; below and by trace_assembly_test.

;; =============================================================================
;; The public pure event-fold blackboard reconstruction
;; =============================================================================

(deftest blackboard-snapshot-from-events-is-value-correct
  (testing "tracing/blackboard-snapshot-from-events (a PURE fold over the
            [:tick tick-id] events — the public API for library consumers that
            hold only events, no read-model ctx) reconstructs the ACCUMULATED
            tick blackboard: seed inputs merged with all writes, string keys
            keywordized, overwrite wins, nil values dropped.

            NOTE: this no longer asserts equivalence to
            tracing/blackboard-snapshot over the tick-execution-contexts read
            model — under the size-profiles design that read model is metadata
            only (no :value), so blackboard-snapshot over it is empty. The pure
            fold keeps its own values and is the authoritative reconstruction."
    (h/with-test-context [ctx]
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)          ;; trace-id == tick-id
            ;; Seed inputs: a keyword key AND a string key (runtime/execute
            ;; sends string keys; the read model keywordizes them).
            inputs {:document "the source text"
                    "threshold" 0.75}
            ;; One declared-but-unwritten entry (nil value, must be dropped)
            bb-entries {:draft {:sheet-id sheet-id :key :draft
                                :schema :string :value nil :version 0}}]
        (append-tick-started! ctx sheet-id tick-id inputs bb-entries)
        ;; several value-writes: an overwrite, a nil write to an existing
        ;; entry, and a nil write that CREATES a key.
        (append-value-written! ctx sheet-id tick-id :summary "first draft")
        (append-value-written! ctx sheet-id tick-id :summary "a concise summary")
        (append-value-written! ctx sheet-id tick-id :draft nil)
        (append-value-written! ctx sheet-id tick-id :scratch nil)
        (let [tick-events (into [] (es/read (:event-store ctx)
                                            {:tags #{[:tick tick-id]}
                                             :tenant-id (:tenant-id ctx)}))
              from-events (tracing/blackboard-snapshot-from-events tick-events)]
          (is (= {:document "the source text"
                  :threshold 0.75
                  :summary "a concise summary"}
                 from-events)
              "accumulated blackboard: string keys keywordized, overwrite wins, nil values dropped"))))))

(deftest blackboard-snapshot-from-events-ignores-legacy-ticks
  (testing "A tick whose tree-tick-started carries NO :execution-snapshot
            (legacy UI tick) stores no context in the read model, and its
            value-written events are ignored — the pure fold must mirror
            that exactly: {} on both paths."
    (h/with-test-context [ctx]
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)]
        ;; legacy started event: no :execution-snapshot
        (es/append (:event-store ctx)
                   {:tenant-id (:tenant-id ctx)
                    :events [(es/->event
                              {:type :sheet/tree-tick-started
                               :tags #{[:sheet sheet-id] [:tick tick-id]}
                               :body {:sheet-id sheet-id
                                      :tick-id tick-id
                                      :inputs {:document "ignored"}}})]})
        (append-value-written! ctx sheet-id tick-id :summary "also ignored")
        (let [tick-events (into [] (es/read (:event-store ctx)
                                            {:tags #{[:tick tick-id]}
                                             :tenant-id (:tenant-id ctx)}))
              from-events (tracing/blackboard-snapshot-from-events tick-events)
              from-read-model (tracing/blackboard-snapshot
                               (:blackboard (rm/get-tick-execution-context ctx tick-id)))]
          (is (= from-read-model from-events) "both paths agree on legacy ticks")
          (is (= {} from-events) "no snapshot context → empty snapshot"))))))

(deftest stored-snapshots-win-for-older-events
  (testing "Back-compat: a trace whose stored event still carries snapshots
            (pre-RB-2b events) returns the STORED values verbatim — hydration
            must not clobber them (even when no tick events exist)."
    (h/with-test-context [ctx]
      (let [sheet-id (random-uuid)
            trace-id (random-uuid)]
        (store-trace! ctx sheet-id trace-id [])   ;; stores {} snapshots
        (let [detail (-> (h/run-query ctx {:query/name :sheet/run-detail-screen
                                           :query/id (random-uuid)
                                           :trace-id trace-id
                                           :auth-claims {:user "test"}})
                         :query/result :trace)]
          (is (= {} (:input-snapshot detail)) "stored {} preserved verbatim")
          (is (= {} (:output-snapshot detail)) "stored {} preserved verbatim"))))))

(deftest summary-screens-unchanged-with-slim-node-traces
  (testing "run-detail-screen + runs-screen still return their light summaries
            (node-count, metadata) when node-traces carry no inputs/outputs."
    (h/with-test-context [ctx]
      (let [sheet-id (random-uuid)
            trace-id (random-uuid)
            n1 (random-uuid)
            n2 (random-uuid)
            slim-node-traces [{:node-id n1 :node-name "A" :node-type :leaf
                               :status :success :started-at (str (time/now))}
                              {:node-id n2 :node-name "B" :node-type :leaf
                               :status :success :started-at (str (time/now))}]]
        (store-trace! ctx sheet-id trace-id slim-node-traces)
        (let [detail (-> (h/run-query ctx {:query/name :sheet/run-detail-screen
                                           :query/id (random-uuid)
                                           :trace-id trace-id
                                           :auth-claims {:user "test"}})
                         :query/result :trace)]
          (is (= trace-id (:trace-id detail)))
          (is (= 2 (count (:node-traces detail))) "both node traces present")
          (is (every? #(and (not (contains? % :inputs))
                            (not (contains? % :outputs)))
                      (:node-traces detail))
              "summary node-traces carry no inputs/outputs"))
        (let [runs (-> (h/run-query ctx {:query/name :sheet/runs-screen
                                         :query/id (random-uuid)
                                         :auth-claims {:user "test"}})
                       :query/result)]
          (is (>= (:total runs) 1))
          (let [row (first (filter #(= trace-id (:trace-id %)) (:traces runs)))]
            (is (some? row) "our trace appears in the runs list")
            (is (= 2 (:node-count row)) "node-count still derived from node-traces")))))))
