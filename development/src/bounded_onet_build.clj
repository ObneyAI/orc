(ns bounded-onet-build
  "BOUNDED O*NET graph-B build (clean-baseline measurement for RB-1/RB-2/ME).
   Same harness + PRESERVE semantics as full-onet-build, but caps at 10
   containers / 5 windows so it COMPLETES (the uncapped run times out at
   extraction on the big excel source). Lands a real ~16k-concept graph so we
   can measure: RB-2a's effect on execution-traced, the ME-1/2/3 event-log
   shrink, and a fair RB-2b snapshot residual on drafts that actually land.

   USAGE (detached): OPENROUTER_API_KEY=… nohup clj -J-Xmx10g -M:dev:test \\
                       -m bounded-onet-build > /tmp/bounded-onet-build.log 2>&1 &"
  (:require [eb12-graph-b-central-evolver :as h]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [clojure.string :as str]
            [clojure.pprint :as pp]))

(defn -main [& _]
  (when-not (System/getenv "OPENROUTER_API_KEY")
    (throw (ex-info "OPENROUTER_API_KEY required (env only)" {})))
  (h/register-openrouter! h/default-model)
  (let [ctx     (#'h/make-ctx {:store :sqlite})
        oid     (random-uuid)
        db-file (:eb12-graph-b-central-evolver/db-file ctx)
        tenant  (:tenant-id ctx)
        onet    (first (filter #(= :onet (:name %)) (h/sources)))
        srcs    [(select-keys onet [:type :path])]
        budget  {:max-iterations 40 :total-budget-ms 1800000 :max-retries 3}]
    (println "=== BOUNDED O*NET GRAPH-B BUILD (10 containers / 5 windows, sqlite PRESERVED) ===")
    (println "oid    :" oid)
    (println "tenant :" tenant)
    (println "db-file:" db-file "  (PRESERVED for independent forensics)")
    (println "budget :" budget "  caps: 10/5  model:" h/default-model)
    (let [t0 (System/currentTimeMillis)
          result (ce/run-central-evolver!
                  ctx {:ontology-id oid :sources srcs :goal h/domain-goal
                       :model h/default-model :judge-fn h/real-llm-judge
                       :resilient? true :budget budget
                       :evolver-config {:max-iterations 3}
                       :max-containers 10 :max-windows 5})
          elapsed (- (System/currentTimeMillis) t0)]
      (println "\n=== CENTRAL EVOLVER DONE ===")
      (println "status:" (:status result) " mode:" (:mode result)
               " termination:" (get-in result [:cq-loop :termination-reason])
               " elapsed:" elapsed "ms")
      (when-not (= :complete (:status result))
        (println "!! NON-COMPLETE — diagnostics:")
        (pp/pprint (select-keys result [:status :mode :failed-at :error :failed-step
                                        :failed-source :branch-points])))
      (println "\n>>> graph-stats")
      (pp/pprint (try (h/graph-stats ctx oid) (catch Throwable t {:error (.getMessage t)})))
      (println "\n>>> connectivity-proof")
      (pp/pprint (try (h/connectivity-proof ctx oid) (catch Throwable t {:error (.getMessage t)})))
      (println "\n>>> cq-loop / verdict")
      (pp/pprint (select-keys result [:cq-verdict :graph-health]))
      (println "\n>>> warming the L2 read-model cache (concepts + relationships)…")
      (let [cw (System/currentTimeMillis)
            nc (count (rm/get-concepts ctx {}))
            nr (count (rm/get-relationships ctx))]
        (println "  cached concepts:" nc " relationships:" nr
                 " (" (- (System/currentTimeMillis) cw) "ms to project+cache)"))
      (let [cache-dir (when db-file (str/replace db-file #"-events\.db$" ""))
            manifest {:oid oid :tenant tenant :db-file db-file :cache-dir cache-dir
                      :status (:status result)}]
        (es/stop (:event-store ctx))
        (kv/stop (:cache ctx))
        (pubsub/stop (:event-pubsub ctx))
        (spit "/tmp/orc-onet-bounded.manifest.edn" (pr-str manifest))
        (println "\n=== BUILD COMPLETE — store + L2 cache PRESERVED ===")
        (println "OID:" oid)
        (println "TENANT:" tenant)
        (println "DB-FILE  :" db-file)
        (println "CACHE-DIR:" cache-dir)
        (println "MANIFEST :" "/tmp/orc-onet-bounded.manifest.edn")))
    (shutdown-agents)
    (System/exit 0)))
