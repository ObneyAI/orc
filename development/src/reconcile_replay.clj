(ns reconcile-replay
  "TEMP — REPRESENTATIVE disk reconcile replay: feed a baseline store's concepts
   back as drafts through resolve-then-commit! (S1+S2+S2b current code) with a
   FORCED small window-size to reproduce the many-window ramp, into a fresh sqlite
   store; report total + per-window interval curve (flat vs ramp)."
  (:require [eb12-graph-b-central-evolver :as b]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as recon]
            [ai.obney.grain.event-store-v3.interface :as es]))

(def rdir "/tmp/eb12-replay-s2b")
(def rdb  "/tmp/eb12-replay-s2b-events.db")

(defn -main [& [baseline-db baseline-dir tenant-str wsize-str]]
  (let [tenant (java.util.UUID/fromString tenant-str)
        wsize (Integer/parseInt (or wsize-str "700"))
        src (#'b/make-ctx {:reuse {:dir baseline-dir :db-file baseline-db :tenant-id tenant}})
        oid (->> (rm/get-concepts src {}) (map :ontology-id) (remove nil?) frequencies
                 (sort-by (comp - val)) ffirst)
        drafts (mapv #(select-keys % [:uri :label :description :type :kind :broader])
                     (rm/get-concepts src {:ontology-id oid}))]
    (println (format "=== REPRESENTATIVE REPLAY (S1+S2+S2b) drafts=%d window-size=%d ===" (count drafts) wsize))
    (doseq [s ["" "-wal" "-shm"]] (let [f (java.io.File. (str rdb s))] (when (.exists f) (.delete f))))
    (let [d (java.io.File. rdir)] (when (.exists d) (doseq [c (.listFiles d)] (.delete c))))
    (let [rt (random-uuid)
          ctx (#'b/make-ctx {:reuse {:dir rdir :db-file rdb :tenant-id rt}})
          roid (random-uuid)
          t0 (System/currentTimeMillis)
          fut (future (recon/resolve-then-commit!
                       ctx {:ontology-id roid :concept-drafts drafts
                            :relationship-drafts [] :source-uri-sets [] :window-size wsize}))
          result (deref fut 1500000 :TIMEOUT)
          elapsed (- (System/currentTimeMillis) t0)
          landed (count (rm/get-concepts ctx {:ontology-id roid}))
          wt (->> (es/read (:event-store ctx) {:tenant-id rt :types #{:ontology/reconcile-window-committed}})
                  (#(if (sequential? %) % (:events %)))
                  (map :committed-at) (remove nil?) sort)]
      (println (format "STATUS=%s TOTAL=%.1fs (%.1fmin) landed=%d windows=%d"
                       (if (map? result) (:status result) result)
                       (/ elapsed 1000.0) (/ elapsed 60000.0) landed (count wt)))
      (println "window-committed times (for interval curve):")
      (doseq [t wt] (println "  " t))
      (shutdown-agents) (System/exit 0))))
