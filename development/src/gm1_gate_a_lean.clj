(ns gm1-gate-a-lean
  "GM-1 ROUND 2 — GATE A (pseo win preserved), LEAN measurement.

   Runs ipeds→pseo via the REAL production path (survey/derive/synth-vocab/model-
   extract/reconcile), STUBBING the embed/build/gate tail (non-erroring no-ops) so the
   OOM-prone ColBERT/embed stage can't kill the run. Wraps the model-extract seam to
   CAPTURE the pseo model-spec (to confirm the Observation shape: an entity keyed on
   the grain, dimensions edged to the EXISTING ipeds entities). Reads earnings-or-wage-
   bearing + concept/rel/dangling from the landed projection (they land in Reconcile,
   before the tail).

   GATE A target: pseo authors the Observation shape AND earnings-bearing > 0, sane
   concept count, 0 dangling. Run ≥2×. Bounded: future + deref + (.halt); durable EDN."
  (:require [eb12-graph-b-central-evolver :as b]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [clojure.pprint :as pp]))

(def ipeds-db "/Users/darylroberts/Downloads/output.db")
(def pseo-xlsx "/Users/darylroberts/Downloads/pseo_la.xlsx")
(def results-edn "/tmp/gm1-gate-a-lean-results.edn")

(defn- summarize-model-spec [ms]
  (let [ets (if (sequential? (:entity-types ms)) (:entity-types ms) [])]
    {:entity-type-count (count ets)
     :entity-types (mapv (fn [e] {:type (:type e)
                                  :uri-keying-fields (:uri-keying-fields e)
                                  :grain-strategy (:grain-strategy e)
                                  :n-keys (count (or (:uri-keying-fields e) []))}) ets)
     :edges (mapv (fn [e] [(:source-type e) (:predicate e) (:target-type e)]) (:edges ms))}))

(defn- one-run [make-ctx stop-ctx model i]
  (b/register-openrouter! model)
  (let [ctx (make-ctx)
        oid (random-uuid)
        caps (atom [])
        wrap-mx (fn [c {:keys [source graph-context] :as args}]
                  (let [mx (ce/delegate-model-extract! c args)]
                    (swap! caps conj
                           {:source-type (:type source)
                            :graph-context-seen {:concept-count (:concept-count graph-context)
                                                 :entity-types (mapv (juxt :type :count) (:entity-types graph-context))}
                            :status (:status mx)
                            :model-spec-summary (summarize-model-spec (:model-spec mx))
                            :model-spec (:model-spec mx)
                            :concept-draft-count (count (:concept-drafts mx))
                            :relationship-draft-count (count (:relationship-drafts mx))})
                    mx))]
    (try
      (println "\n\n########## GATE A LEAN RUN" (inc i) "(ipeds -> pseo, tail stubbed) ##########")
      (let [t0 (System/currentTimeMillis)
            result (ce/run-central-evolver!
                    ctx {:ontology-id oid
                         :sources [{:type :sql :path ipeds-db}
                                   {:type :excel :path pseo-xlsx}]
                         :goal b/domain-goal :model model :resilient? true
                         :budget {:max-iterations 4 :total-budget-ms 400000 :max-retries 2}
                         :evolver-config {:max-iterations 1}
                         :max-containers 2 :max-windows 2
                         :model-extract-fn wrap-mx
                         :embed-fn (fn [_ _] {:status :success})
                         :build-fn (fn [_ _] {:status :complete})
                         :gate-fn (fn [_ _]
                                    {:graph-health {:pass-rate 1.0 :unknown-rate 0.0}
                                     :evaluated [{:cq-text "Q" :verdict :pass}]
                                     :cq-verdict [{:cq-text "Q" :verdict :pass}]})})
            stats (b/graph-stats ctx oid)
            pseo-cap (first (filter #(= :excel (:source-type %)) @caps))
            ipeds-cap (first (filter #(= :sql (:source-type %)) @caps))
            row {:run (inc i) :status (:status result)
                 :elapsed-ms (- (System/currentTimeMillis) t0)
                 :concept-count (:concept-count stats)
                 :relationship-count (:relationship-count stats)
                 :dangling-edge-count (:dangling-edge-count stats)
                 :earnings-or-wage-bearing (:earnings-or-wage-bearing-concepts stats)
                 :concepts-by-kind (:concepts-by-kind stats)
                 :cross-source-links (:cross-source-links stats)
                 :ipeds-entity-types (get-in ipeds-cap [:model-spec-summary :entity-types])
                 :pseo-graph-context-seen (:graph-context-seen pseo-cap)
                 :pseo-model-spec-summary (:model-spec-summary pseo-cap)
                 :pseo-model-spec (:model-spec pseo-cap)
                 :pseo-concept-drafts (:concept-draft-count pseo-cap)
                 :pseo-rel-drafts (:relationship-draft-count pseo-cap)}]
        (println "  >>> RUN" (inc i) "concepts:" (:concept-count row) " rels:" (:relationship-count row)
                 " dangling:" (:dangling-edge-count row) " earnings-bearing:" (:earnings-or-wage-bearing row)
                 " status:" (:status row))
        (println "  PSEO model-spec entity-types + edges:")
        (pp/pprint (:pseo-model-spec-summary row))
        (println "  concepts-by-kind:") (pp/pprint (:concepts-by-kind row))
        row)
      (catch Throwable t
        (println "GATE A LEAN RUN" (inc i) "FAILED:" (.getMessage t)) (.printStackTrace t)
        {:run (inc i) :status :run-error :error (.getMessage t)})
      (finally (stop-ctx ctx)))))

(defn -main [& args]
  (let [n (if-let [a (first args)] (Integer/parseInt a) 2)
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
                (println "\n\n================ GATE A LEAN SUMMARY ================")
                (doseq [row @acc]
                  (println (format "RUN %d: status=%s concepts=%s dangling=%s earnings-bearing=%s | pseo types=%s"
                                   (:run row) (:status row) (:concept-count row) (:dangling-edge-count row)
                                   (:earnings-or-wage-bearing row)
                                   (pr-str (map :type (:entity-types (:pseo-model-spec-summary row)))))))
                :done
                (catch Throwable t (println "GATE A LEAN RUNNER FAILED:" (.getMessage t))
                       (.printStackTrace t) :error)))
        result (deref fut (* n 12 60 1000) :timeout)]
    (println "\nGM-1 GATE A LEAN result:" result " (durable EDN:" results-edn ")")
    (persist!)
    (shutdown-agents)
    (.halt (Runtime/getRuntime) (if (= :done result) 0 1))))
