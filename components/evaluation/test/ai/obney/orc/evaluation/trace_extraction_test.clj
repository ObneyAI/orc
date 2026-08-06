(ns ai.obney.orc.evaluation.trace-extraction-test
  "get-traces-raw is a PUBLIC library API that reads the raw
   :sheet/execution-traced events.

   Under the storage-amplification design the trace-level
   :input-snapshot/:output-snapshot are size-profiled but STORED on the
   :sheet/execution-traced event (the schema requires them), so get-traces-raw
   surfaces them straight off the event — it does not reconstruct them. These
   tests pin that surface: the stored snapshots come back verbatim, and
   :limit/:started-at ordering is preserved. Per-node I/O value fidelity (the
   value-log rehydration path) is covered canonically by trace-fidelity-test.

   (The retired RB-2b slim-trace variant — no snapshots on the event, hydrate
   on demand — is superseded by the size-profiles design and lives in git
   history at 300e9917.)"
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.evaluation.core.trace-extraction :as tx]
            ;; grain's event store rejects appends for event types with no
            ;; registered schema — load the :sheet/* event schemas.
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.grain.event-store-v3.interface :as es]
            [cognitect.anomalies :as anom]))

;; =============================================================================
;; Test context — a bare in-memory grain store (get-traces-raw needs only
;; :event-store + :tenant-id)
;; =============================================================================

(defmacro with-ctx
  [[ctx-sym] & body]
  `(let [store# (es/start {:conn {:type :in-memory}
                           :event-pubsub nil
                           :logger nil})
         ~ctx-sym {:event-store store# :tenant-id (random-uuid)}]
     (try
       ~@body
       (finally
         (es/stop store#)))))

(defn- append!
  "Append one event, failing LOUDLY on the store's anomaly-map returns so a
   broken fixture can't masquerade as an empty query result."
  [ctx type tags body]
  (let [evt (es/->event {:type type :tags tags :body body})]
    (when (::anom/category evt)
      (throw (ex-info "->event failed" evt)))
    (let [result (es/append (:event-store ctx)
                            {:tenant-id (:tenant-id ctx)
                             :events [evt]})]
      (when (::anom/category result)
        (throw (ex-info "append failed" result))))))

(defn- append-tick-events!
  "Seed the durable [:tick tick-id] events a real async execution leaves
   behind: a snapshot-based tree-tick-started, a value write, an intermediate
   :running completion (no outputs), and the final completion."
  [ctx sheet-id tick-id inputs final-outputs]
  (append! ctx :sheet/tree-tick-started
           #{[:sheet sheet-id] [:tick tick-id]}
           {:sheet-id sheet-id
            :tick-id tick-id
            :inputs inputs
            :execution-snapshot {:blackboard-entries {:draft {:sheet-id sheet-id
                                                              :key :draft
                                                              :schema :string
                                                              :value nil
                                                              :version 0}}
                                 :nodes-by-id {}
                                 :root-node-id (random-uuid)}})
  (append! ctx :sheet/execution-value-written
           #{[:sheet sheet-id] [:tick tick-id]}
           {:sheet-id sheet-id :tick-id tick-id
            :key :summary :value "a concise summary"})
  ;; ticks re-tick: an intermediate :running completion carries no :outputs
  (append! ctx :sheet/tree-tick-completed
           #{[:sheet sheet-id] [:tick tick-id]}
           {:sheet-id sheet-id :tick-id tick-id :root-status :running})
  (append! ctx :sheet/tree-tick-completed
           #{[:sheet sheet-id] [:tick tick-id]}
           {:sheet-id sheet-id :tick-id tick-id :root-status :success
            :outputs final-outputs}))

(defn- append-stored-trace!
  "A pre-RB-2b event that still CARRIES the snapshots."
  [ctx sheet-id trace-id started-at input-snapshot output-snapshot]
  (append! ctx :sheet/execution-traced
           #{[:sheet sheet-id] [:trace trace-id]}
           {:trace-id trace-id
            :sheet-id sheet-id
            ;; sweep-3: the execution-traced schema now REQUIRES the correlated-
            ;; tracing lineage fields; a standalone trace is its own root.
            :root-trace-id trace-id
            :child-trace-ids []
            :started-at started-at
            :completed-at started-at
            :duration-ms 500
            :status :success
            :input-snapshot input-snapshot
            :output-snapshot output-snapshot
            :node-traces []}))

;; =============================================================================
;; Tests
;; =============================================================================

(deftest get-traces-raw-surfaces-stored-snapshots
  (testing "get-traces-raw returns the trace-level :input-snapshot/:output-snapshot
            straight off the stored :sheet/execution-traced event, verbatim."
    (with-ctx [ctx]
      (let [sheet-id (random-uuid)
            tick-id  (random-uuid)
            ;; Snapshots are key -> size-profile maps (schema requires
            ;; [:map-of :keyword :map]).
            stored-input {:stored {:type :string :chars 5}}
            stored-output {:stored {:type :string :chars 6}}]
        ;; tick events exist alongside the trace event — they must not perturb
        ;; the snapshots, which come from the trace event itself.
        (append-tick-events! ctx sheet-id tick-id
                             {:document "unrelated"}
                             {:unrelated "output"})
        (append-stored-trace! ctx sheet-id tick-id "2026-07-09T10:00:00Z"
                              stored-input stored-output)
        (let [trace (first (tx/get-traces-raw ctx {:sheet-id sheet-id}))]
          (is (= stored-input (:input-snapshot trace)) "stored input-snapshot surfaced")
          (is (= stored-output (:output-snapshot trace)) "stored output-snapshot surfaced"))))))

(deftest get-traces-raw-limit-and-sort-preserved
  (testing ":limit still returns the NEWEST traces by :started-at (descending),
            each carrying its stored snapshots."
    (with-ctx [ctx]
      (let [sheet-id (random-uuid)
            old-tick (random-uuid)
            new-tick (random-uuid)]
        (append-stored-trace! ctx sheet-id old-tick "2026-07-08T10:00:00Z"
                              {:document {:tag :old}} {:document {:tag :old}})
        (append-stored-trace! ctx sheet-id new-tick "2026-07-09T10:00:00Z"
                              {:document {:tag :new}} {:document {:tag :new}})
        (let [traces (tx/get-traces-raw ctx {:sheet-id sheet-id :limit 1})]
          (is (= 1 (count traces)) "limit respected")
          (let [trace (first traces)]
            (is (= new-tick (:trace-id trace)) "newest trace returned (sort preserved)")
            (is (= {:document {:tag :new}} (:input-snapshot trace))
                "the returned trace carries its stored input-snapshot")
            (is (= {:document {:tag :new}} (:output-snapshot trace)))))))))
