(ns gm1-gate-b-lean
  "GM-1 ROUND 2 — GATE B (clean-source regression), LEAN measurement.

   Measures EXACTLY what GATE B asks — the landed concept/relationship graph for the
   3-source (ipeds/crosswalk/onet) 2/2 in-memory build — via the REAL production path
   (survey → derive-CQs → synth-vocab → per-source Model→Extract→Reconcile→spine),
   but STUBS the expensive/OOM-prone tail (embed DJL, ColBERT index in build!, and the
   CQ-gate) with NON-ERRORING no-ops. The concepts + relationships are landed by
   Reconcile + the deterministic spine BEFORE the tail, so `graph-stats` over the
   projection yields the SAME concept/rel/dangling counts the full build would — while
   avoiding the ColBERT/embed crashes that killed the full runs.

   Stubs (verified non-erroring): embed-fn/axiom pass-through {:status :success};
   build-fn {:status :complete}; gate-fn returns a PASSING cq-verdict so the CQ loop
   terminates at iteration 1 (no focal re-extract → no extra concepts), matching the
   {:max-iterations 1} intent. Survey/derive/synth-vocab/model-extract/reconcile are
   the REAL production delegates (the graph-determining path).

   Bounded: future + deref-timeout + (.halt). Durable EDN per run. NO monitor/poll."
  (:require [eb12-graph-b-central-evolver :as b]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [clojure.pprint :as pp]))

(def ipeds-db "/Users/darylroberts/Downloads/output.db")
(def crosswalk-csv "/Users/darylroberts/Downloads/cip_soc_crosswalk.csv")
(def onet-dir "/Users/darylroberts/Downloads/db_30_1_excel")
(def results-edn "/tmp/gm1-gate-b-lean-results.edn")

(defn- one-run [make-ctx stop-ctx model i]
  (b/register-openrouter! model)
  (let [ctx (make-ctx)
        oid (random-uuid)]
    (try
      (println "\n\n########## GATE B LEAN RUN" (inc i) "(ipeds/crosswalk/onet, tail stubbed) ##########")
      (let [t0 (System/currentTimeMillis)
            result (ce/run-central-evolver!
                    ctx {:ontology-id oid
                         :sources [{:type :sql :path ipeds-db}
                                   {:type :csv :path crosswalk-csv}
                                   {:type :excel :path onet-dir}]
                         :goal b/domain-goal :model model
                         :resilient? true
                         :budget {:max-iterations 4 :total-budget-ms 400000 :max-retries 2}
                         :evolver-config {:max-iterations 1}
                         :max-containers 2 :max-windows 2
                         ;; REAL graph-determining path is the default (survey/derive/
                         ;; synth-vocab/model-extract/reconcile). Stub ONLY the tail:
                         :embed-fn (fn [_ _] {:status :success})
                         :build-fn (fn [_ _] {:status :complete})
                         :gate-fn (fn [_ _]
                                    {:graph-health {:pass-rate 1.0 :unknown-rate 0.0}
                                     :evaluated [{:cq-text "Q" :verdict :pass}]
                                     :cq-verdict [{:cq-text "Q" :verdict :pass}]})})
            stats (b/graph-stats ctx oid)
            row {:run (inc i)
                 :status (:status result)
                 :elapsed-ms (- (System/currentTimeMillis) t0)
                 :concept-count (:concept-count stats)
                 :relationship-count (:relationship-count stats)
                 :dangling-edge-count (:dangling-edge-count stats)
                 :earnings-or-wage-bearing (:earnings-or-wage-bearing-concepts stats)
                 :concepts-by-kind (:concepts-by-kind stats)
                 :relationships-by-predicate (:relationships-by-predicate stats)
                 :cross-source-links (:cross-source-links stats)}]
        (println "  >>> RUN" (inc i) "concepts:" (:concept-count row)
                 " rels:" (:relationship-count row)
                 " dangling:" (:dangling-edge-count row)
                 " status:" (:status row))
        (println "  concepts-by-kind:") (pp/pprint (:concepts-by-kind row))
        (println "  rels-by-predicate:") (pp/pprint (:relationships-by-predicate row))
        row)
      (catch Throwable t
        (println "GATE B LEAN RUN" (inc i) "FAILED:" (.getMessage t))
        (.printStackTrace t)
        {:run (inc i) :status :run-error :error (.getMessage t)})
      (finally (stop-ctx ctx)))))

(defn -main [& args]
  (let [n (if-let [a (first args)] (Integer/parseInt a) 3)
        model b/default-model
        make-ctx (requiring-resolve 'gm1-graph-context-prototype/make-ctx)
        stop-ctx (requiring-resolve 'gm1-graph-context-prototype/stop-ctx)
        acc (atom [])
        persist! (fn [] (spit results-edn (pr-str @acc)) (.flush System/out) (.flush *out*))
        fut (future
              (try
                (doseq [i (range n)]
                  (swap! acc conj (one-run make-ctx stop-ctx model i))
                  (persist!))
                (println "\n\n================ GATE B LEAN SUMMARY ================")
                (doseq [row @acc]
                  (println (format "RUN %d: status=%s concepts=%s rels=%s dangling=%s (%sms)"
                                   (:run row) (:status row) (:concept-count row)
                                   (:relationship-count row) (:dangling-edge-count row)
                                   (:elapsed-ms row))))
                :done
                (catch Throwable t
                  (println "GATE B LEAN RUNNER FAILED:" (.getMessage t))
                  (.printStackTrace t) :error)))
        result (deref fut (* n 12 60 1000) :timeout)]
    (println "\nGM-1 GATE B LEAN result:" result " (durable EDN:" results-edn ")")
    (persist!)
    (shutdown-agents)
    (.halt (Runtime/getRuntime) (if (= :done result) 0 1))))
