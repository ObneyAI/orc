(ns gm1-gate-b-runner
  "GM-1 ROUND 2 — GATE B (clean-source regression) bounded runner.

   Runs the 3-source (ipeds/crosswalk/onet) 2/2 in-memory build via the SAME
   production path EB12 uses, N times, and writes the concept/rel/dangling stats to
   a durable EDN file after EACH run (so `.halt` can never erase evidence). Bounded:
   future + deref-timeout + (.halt). NO monitor/polling.

   GATE B target: back to the ~447 concepts / ~338 rels / 0 dangling baseline
   (Round 1's over-reifying prompt inflated it to 701 / 992 / 0)."
  (:require [eb12-graph-b-central-evolver :as b]
            [clojure.pprint :as pp]))

(def results-edn "/tmp/gm1-gate-b-results.edn")

(defn- run-once [i]
  (println "\n\n########## GATE B RUN" (inc i) "##########")
  (let [t0 (System/currentTimeMillis)
        r (try (b/run! {:only [:ipeds :crosswalk :onet]
                        :max-containers 2 :max-windows 2
                        :store :in-memory
                        :evolver-config {:max-iterations 1}})
               (catch Throwable t
                 (println "GATE B RUN" (inc i) "FAILED:" (.getMessage t))
                 (.printStackTrace t)
                 {:status :run-error :error (.getMessage t) :stats {}}))
        s (:stats r)
        row {:run (inc i)
             :status (:status r)
             :elapsed-ms (- (System/currentTimeMillis) t0)
             :concept-count (:concept-count s)
             :relationship-count (:relationship-count s)
             :dangling-edge-count (:dangling-edge-count s)
             :concepts-by-kind (:concepts-by-kind s)
             :relationships-by-predicate (:relationships-by-predicate s)
             :earnings-or-wage-bearing (:earnings-or-wage-bearing-concepts s)
             :concepts-with-attributes (:concepts-with-attributes s)}]
    (println "  >>> RUN" (inc i) "concepts:" (:concept-count row)
             " rels:" (:relationship-count row)
             " dangling:" (:dangling-edge-count row)
             " status:" (:status row))
    row))

(defn -main [& args]
  (let [n (if-let [a (first args)] (Integer/parseInt a) 2)
        acc (atom [])
        persist! (fn [] (spit results-edn (pr-str @acc)) (.flush System/out) (.flush *out*))
        fut (future
              (try
                (doseq [i (range n)]
                  (swap! acc conj (run-once i))
                  (persist!))
                (println "\n\n================ GATE B ACROSS-RUN SUMMARY ================")
                (doseq [row @acc]
                  (println (format "RUN %d: status=%s concepts=%s rels=%s dangling=%s (%dms)"
                                   (:run row) (:status row) (:concept-count row)
                                   (:relationship-count row) (:dangling-edge-count row)
                                   (long (:elapsed-ms row)))))
                :done
                (catch Throwable t
                  (println "GATE B RUNNER FAILED:" (.getMessage t))
                  (.printStackTrace t) :error)))
        ;; n runs; each 3-source 2/2 build ~10-20 min → bound at ~22 min per run.
        result (deref fut (* n 22 60 1000) :timeout)]
    (println "\nGM-1 GATE B result:" result " (durable EDN:" results-edn ")")
    (persist!)
    (shutdown-agents)
    (.halt (Runtime/getRuntime) (if (= :done result) 0 1))))
