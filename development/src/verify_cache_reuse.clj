(ns verify-cache-reuse
  "VERIFY the read-model caching invariant on a PRESERVED graph-B build: a FRESH
   process pointing at the preserved sqlite event store + an LMDB L2 cache serves the
   graph projection from the cache (replaying only events past the watermark), not by
   re-folding the whole event log (ARCHITECTURE-ONTOLOGY invariant #1).

   Run as TWO separate processes sharing one cache-dir:
     1) COLD   — a FRESH empty cache → the projection re-folds the whole concept log
                 AND writes the materialized projection + watermark into the cache.
     2) REUSE  — a NEW process on the SAME cache → served from L2 (incremental).
   REUSE ≪ COLD proves the cached projection is doing the work.

   USAGE: clj -J-Xmx8g -M:dev:test -m verify-cache-reuse <db-file> <tenant> <cache-dir> <label>"
  (:require [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

(defn -main [& [db-file tenant-str cache-dir label]]
  (rmp/l1-clear!)  ;; ensure the L1 in-process cache is cold — we measure L2/replay only
  (let [tenant (java.util.UUID/fromString tenant-str)
        store (es/start {:conn {:type :sqlite :database-file db-file :maximum-pool-size 2}
                         :logger nil})
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "graph-b"
                                               :map-size (* 4 1024 1024 1024)}))
        ctx {:event-store store :cache cache :tenant-id tenant}]
    (try
      (let [t0 (System/currentTimeMillis)
            nc (count (rm/get-concepts ctx {}))
            ms (- (System/currentTimeMillis) t0)]
        (println (format "[%s] get-concepts → %d concepts in %d ms (project from %s cache)"
                         label nc ms cache-dir)))
      (finally (es/stop store) (kv/stop cache)))
    (shutdown-agents)
    (System/exit 0)))
