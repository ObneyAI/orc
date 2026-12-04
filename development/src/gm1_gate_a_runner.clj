(ns gm1-gate-a-runner
  "GM-1 ROUND 2 — GATE A (pseo win, preserved) bounded runner.

   Runs the 2-source ipeds→pseo 2/2 in-memory build via the production
   `run-central-evolver!`, wrapping the model-extract seam to CAPTURE the pseo
   model-spec (so we can confirm the Observation shape: an entity keyed on the
   grain, its dimensions edged to the EXISTING ipeds entities, measures as
   native-number attributes). Reads back the FULL graph stats (concept count,
   dangling, earnings-or-wage-bearing) via EB12's graph-stats.

   GATE A target: pseo authors the Observation shape (dump confirms) AND
   earnings-bearing > 0, sane concept count, 0 dangling. Run ≥2×.

   Bounded: future + deref-timeout + (.halt). Durable EDN after EACH run. NO
   monitor/polling."
  (:require [eb12-graph-b-central-evolver :as b]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.graph-context-snapshot :as gcs]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [clojure.pprint :as pp]))

(def ipeds-db "/Users/darylroberts/Downloads/output.db")
(def pseo-xlsx "/Users/darylroberts/Downloads/pseo_la.xlsx")
(def results-edn "/tmp/gm1-gate-a-results.edn")

(defn- summarize-model-spec [model-spec]
  (let [ets (:entity-types model-spec)
        ets (if (sequential? ets) ets [])]
    {:entity-type-count (count ets)
     :entity-types (mapv (fn [e] {:type (:type e)
                                  :uri-keying-fields (:uri-keying-fields e)
                                  :grain-strategy (:grain-strategy e)
                                  :n-keys (count (or (:uri-keying-fields e) []))
                                  :attribute-fields (:attribute-fields e)}) ets)
     :edges (mapv (fn [e] [(:source-type e) (:predicate e) (:target-type e)]) (:edges model-spec))}))

(defn- one-run! [model i]
  (b/register-openrouter! model)
  ;; make-ctx is private in eb12; use the same in-memory harness via the prototype's
  ;; construction path. We build our own minimal in-memory ctx by reusing eb12's run!
  ;; is not possible (no seam), so call run-central-evolver! directly with a ctx.
  (let [make-ctx (requiring-resolve 'gm1-graph-context-prototype/make-ctx)
        stop-ctx (requiring-resolve 'gm1-graph-context-prototype/stop-ctx)
        ctx (make-ctx)
        oid (random-uuid)
        captures (atom [])
        wrapping-mx (fn [c {:keys [source graph-context] :as args}]
                      (let [mx (ce/delegate-model-extract! c args)]
                        (swap! captures conj
                               {:source-type (:type source)
                                :graph-context-seen
                                {:concept-count (:concept-count graph-context)
                                 :entity-types (mapv (juxt :type :count) (:entity-types graph-context))}
                                :status (:status mx)
                                :model-spec-summary (summarize-model-spec (:model-spec mx))
                                :model-spec (:model-spec mx)
                                :concept-draft-count (count (:concept-drafts mx))
                                :relationship-draft-count (count (:relationship-drafts mx))})
                        mx))]
    (try
      (println "\n\n########## GATE A RUN" (inc i) "(ipeds -> pseo) ##########")
      (let [t0 (System/currentTimeMillis)
            result (ce/run-central-evolver!
                    ctx {:ontology-id oid
                         :sources [{:type :sql :path ipeds-db}
                                   {:type :excel :path pseo-xlsx}]
                         :goal b/domain-goal :model model
                         :judge-fn b/real-llm-judge :resilient? true
                         :budget {:max-iterations 4 :total-budget-ms 400000 :max-retries 2}
                         :evolver-config {:max-iterations 1}
                         :max-containers 2 :max-windows 2
                         :model-extract-fn wrapping-mx})
            stats (b/graph-stats ctx oid)
            pseo-cap (first (filter #(= :excel (:source-type %)) @captures))
            ipeds-cap (first (filter #(= :sql (:source-type %)) @captures))
            row {:run (inc i)
                 :status (:status result)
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
        (println "  >>> RUN" (inc i) "concepts:" (:concept-count row)
                 " rels:" (:relationship-count row)
                 " dangling:" (:dangling-edge-count row)
                 " earnings-bearing:" (:earnings-or-wage-bearing row)
                 " status:" (:status row))
        (println "  pseo model-spec entity-types + edges:")
        (pp/pprint (:pseo-model-spec-summary row))
        row)
      (catch Throwable t
        (println "GATE A RUN" (inc i) "FAILED:" (.getMessage t))
        (.printStackTrace t)
        {:run (inc i) :status :run-error :error (.getMessage t)})
      (finally (stop-ctx ctx)))))

(defn -main [& args]
  (let [model b/default-model
        n (if-let [a (first args)] (Integer/parseInt a) 2)
        acc (atom [])
        persist! (fn [] (spit results-edn (pr-str @acc)) (.flush System/out) (.flush *out*))
        fut (future
              (try
                (doseq [i (range n)]
                  (swap! acc conj (one-run! model i))
                  (persist!))
                (println "\n\n================ GATE A ACROSS-RUN SUMMARY ================")
                (doseq [row @acc]
                  (println (format "RUN %d: status=%s concepts=%s rels=%s dangling=%s earnings-bearing=%s | pseo types=%s"
                                   (:run row) (:status row) (:concept-count row)
                                   (:relationship-count row) (:dangling-edge-count row)
                                   (:earnings-or-wage-bearing row)
                                   (pr-str (map :type (:pseo-entity-types (:pseo-model-spec-summary row)))))))
                :done
                (catch Throwable t
                  (println "GATE A RUNNER FAILED:" (.getMessage t))
                  (.printStackTrace t) :error)))
        result (deref fut (* n 22 60 1000) :timeout)]
    (println "\nGM-1 GATE A result:" result " (durable EDN:" results-edn ")")
    (persist!)
    (shutdown-agents)
    (.halt (Runtime/getRuntime) (if (= :done result) 0 1))))
