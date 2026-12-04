(ns iso-accretion-verify
  "CAPSTONE — the full 5-source accretion into ONE preserved store (spine-then-
   enrich order), then inspect fragmentation + connectivity + per-source outcomes.
   All 5 sources against the accumulating graph in one run-central-evolver!
   invocation. Delete this dev file after the capstone."
  (:require [eb12-graph-b-central-evolver :as b]
            [graph-inspect :as gi]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.read-models :as rm]))

(def dir "/tmp/eb12-accretion")
(def db-file "/tmp/eb12-accretion-events.db")

(defn -main [& _]
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (println "OPENROUTER_API_KEY required") (System/exit 2))
  (doseq [s ["" "-wal" "-shm"]]
    (let [f (java.io.File. (str db-file s))] (when (.exists f) (.delete f))))
  (let [d (java.io.File. dir)] (when (.exists d) (doseq [c (.listFiles d)] (.delete c))))
  (b/register-openrouter! b/default-model)
  (let [tenant (random-uuid)
        ctx (#'b/make-ctx {:reuse {:dir dir :db-file db-file :tenant-id tenant}})
        oid (random-uuid)
        ;; spine-then-enrich: entity-defining sources (ipeds/onet/crosswalk) first,
        ;; enrichment (wages/pseo) last. sources() order is ipeds,crosswalk,onet,wages,pseo.
        srcs (mapv #(select-keys % [:type :path]) (b/sources))
        _ (println "=== CAPSTONE: 5-source accretion ===")
        _ (println "sources (order):" (mapv :name (b/sources)))
        _ (println "store:" db-file "  tenant:" tenant "  oid:" oid)
        fut (future
              (ce/run-central-evolver!
               ctx {:ontology-id oid
                    :sources srcs
                    :goal b/domain-goal
                    :model b/default-model
                    :judge-fn b/real-llm-judge
                    :resilient? true
                    :budget {:max-iterations 40 :total-budget-ms 2400000 :max-retries 3}
                    :evolver-config {:max-iterations 3}}))
        result (deref fut 9000000 :ACCRETION-TIMEOUT)]  ; 150-min harness bound
    (println "\n=== ACCRETION DONE ===")
    (println "status:" (:status result) " mode:" (:mode result))
    (println "termination:" (get-in result [:cq-loop :termination-reason]))
    (when (map? result)
      (println "per-source outcomes:" (pr-str (:source-outcomes result)))
      (println "branch-points:" (pr-str (:branch-points result))))
    (println "\n--- inspect (fragmentation + type breakdown) ---")
    (try (gi/inspect {:db-file db-file :cache-dir dir :tenant tenant :oid oid})
         (catch Throwable t (println "inspect error:" (.getMessage t))))
    (println "\n--- connectivity proof ---")
    (try (let [conn (b/connectivity-proof ctx oid)]
           (println (if (:no-complete-chain conn) "NO COMPLETE CHAIN" "CHAIN FOUND"))
           (println (pr-str (select-keys conn [:no-complete-chain :chain :cross-source-links]))))
         (catch Throwable t (println "connectivity error:" (.getMessage t))))
    (shutdown-agents)
    (System/exit 0)))
