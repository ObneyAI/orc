(ns iso-source-verify
  "TEMP verification harness (BUG-B + accretion): build ONE source alone into a
   FIXED persistent store (kept, NOT deleted), under the churny CQ-loop budget,
   then inspect via the REAL projection to confirm :fragmented? false and a clean
   type breakdown. Usage:  clj -M:dev:test -m iso-source-verify <source-name>
   Delete this dev file after verification."
  (:require [eb12-graph-b-central-evolver :as b]
            [graph-inspect :as gi]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(defn -main [& [src-name]]
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (println "OPENROUTER_API_KEY required") (System/exit 2))
  (let [src-kw (keyword (or src-name "wages"))
        dir (str "/tmp/eb12-iso-" (name src-kw))
        db-file (str dir "-events.db")]
    (doseq [s ["" "-wal" "-shm"]]
      (let [f (java.io.File. (str db-file s))] (when (.exists f) (.delete f))))
    (let [d (java.io.File. dir)]
      (when (.exists d) (doseq [c (.listFiles d)] (.delete c))))
    (b/register-openrouter! b/default-model)
    (let [tenant (random-uuid)
          ctx (#'b/make-ctx {:reuse {:dir dir :db-file db-file :tenant-id tenant}})
          oid (random-uuid)
          src (->> (b/sources) (filter #(= src-kw (:name %))) first
                   ((fn [s] (select-keys s [:type :path]))))
          _ (when-not (:path src)
              (println "unknown source" src-kw) (System/exit 3))
          _ (println "=== ISO BUILD" src-kw "===  store:" db-file)
          fut (future
                (ce/run-central-evolver!
                 ctx {:ontology-id oid
                      :sources [src]
                      :goal b/domain-goal
                      :model b/default-model
                      :judge-fn b/real-llm-judge
                      :resilient? true
                      :budget {:max-iterations 40 :total-budget-ms 2400000 :max-retries 3}
                      :evolver-config {:max-iterations 3}}))
          result (deref fut 2340000 :ISO-TIMEOUT)]
      (println "\n=== ISO" src-kw "BUILD DONE ===")
      (println "tenant:" tenant "  oid:" oid)
      (println "status:" (:status result)
               " termination:" (get-in result [:cq-loop :termination-reason]))
      ;; The failure REASON travels on the returned envelope and is emitted as no
      ;; event, so a run that dies is otherwise undiagnosable without re-running
      ;; it. Printing it here is the difference between "it failed" and knowing
      ;; why. (Three separate diagnoses this session had to be reconstructed from
      ;; sheet-layer events because this line did not exist.)
      (when-let [err (:error result)]
        (println "\n--- FAILURE REASON (envelope :error) ---")
        (println (pr-str err)))
      (when-let [fs (:failed-source result)]
        (println "failed-source:" (pr-str fs)))
      (when-let [reports (:source-reports result)]
        (println "\n--- per-source reports ---")
        (doseq [r reports] (println "  " (pr-str r))))
      (println "\n--- inspecting via REAL projection ---")
      (try (gi/inspect {:db-file db-file :cache-dir dir :tenant tenant :oid oid})
           (catch Throwable t (println "inspect error:" (.getMessage t))))
      (shutdown-agents)
      (System/exit 0))))
