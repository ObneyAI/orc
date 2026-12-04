(ns graph-inspect
  "Reliable graph inspection via the REAL read-model projection (rm/get-concepts),
   NOT a byte-regex over the Fressian event blobs. Built after a byte-regex
   mismeasurement manufactured a phantom 'first-char-strip corruption' bug (it was
   matching lowercase substrings INSIDE labels, e.g. \"Research/Scholarship\" ->
   \"esearch/Scholarship\", not real URI type-prefixes). ALWAYS inspect a store
   through this, not raw greps.

   USAGE (REPL or CLI):
     (require '[graph-inspect :as gi])
     (gi/inspect {:db-file \"/tmp/eb12-iso-wages-events.db\"
                  :cache-dir \"/tmp/eb12-iso-wages\"})   ; auto-detects tenant + oid
   or -m:
     clj -M:dev:test -m graph-inspect /tmp/eb12-iso-wages-events.db /tmp/eb12-iso-wages"
  (:require [eb12-graph-b-central-evolver :as b]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.dedup-cascade :as dc]
            [clojure.string :as str]
            [clojure.pprint :as pp]))

(defn- uri-prefix
  "The URI type-prefix = the segment BEFORE the first '/' of a concept's :uri.
   The RELIABLE type signal (from the projected concept, not a byte-regex)."
  [uri]
  (when (string? uri)
    (let [i (str/index-of uri "/")]
      (if i (subs uri 0 i) uri))))

(defn- near-dupe-prefixes
  "Detect naming-fragmentation candidates: type-prefixes that are near-duplicates
   of each other (a singular/plural pair, or one a prefix-stem of the other) —
   e.g. `occupationstatistic`/`occupationstatistics`, `prog`/`program`. Pure
   string comparison over the DISTINCT prefixes, so it can't be a decode artifact."
  [prefixes]
  (let [ps (vec (sort prefixes))]
    (for [a ps b ps
          :when (and (neg? (compare a b))                  ; ordered, no self/dup pairs
                     (or (= b (str a "s"))                  ; plural
                         (= b (str a "es"))
                         (and (>= (count a) 4)              ; stem-of (prog/program)
                              (str/starts-with? b a))))]
      [a b])))

(defn inspect
  "Reliable stats for the graph in `db-file`/`cache-dir`. Auto-detects the tenant
   and the graph oid (the ontology-id with the most concepts) unless given.
   Prints the projected concept count, the CORRECT type-prefix breakdown, the
   fragmentation report (graph-stats/graph-health + a near-duplicate-prefix scan),
   relationship count, and dangling-edge count. Returns the stats map."
  [{:keys [db-file cache-dir tenant oid]}]
  (let [ctx (#'b/make-ctx {:reuse (cond-> {:dir cache-dir :db-file db-file}
                                    tenant (assoc :tenant-id tenant))})
        tenant (or tenant (:tenant-id ctx))
        ;; find the oid with the most projected concepts if not given.
        oid (or oid
                (->> (rm/get-concepts ctx {})
                     (map :ontology-id)
                     (remove nil?)
                     frequencies
                     (sort-by (comp - val))
                     ffirst))
        concepts (rm/get-concepts ctx {:ontology-id oid})
        by-prefix (->> concepts (map (comp uri-prefix :uri)) frequencies
                       (sort-by (comp - val)))
        prefixes (set (map first by-prefix))
        near-dupes (vec (near-dupe-prefixes prefixes))
        stats (try (b/graph-stats ctx oid) (catch Throwable t {:error (.getMessage t)}))
        ;; URI-S3 — the HONEST scheme-fragmentation report over the REAL projection:
        ;; counts EVERY URI-type-prefix scheme that resolves to the same keying value
        ;; and flags identities spanning >1 scheme (the ipeds institution/ + unitid/ +
        ;; inst: split). Measurement only — reuses uri-type-prefix, no parallel regex.
        s3 (try (dc/scheme-fragmentation-report concepts)
                (catch Throwable t {:error (.getMessage t)}))]
    (println "\n================ GRAPH INSPECT (reliable projection) ================")
    (println "db-file :" db-file)
    (println "tenant  :" tenant)
    (println "oid     :" oid)
    (println "\n-- DISTINCT projected concepts:" (count concepts))
    (println "-- concept type-prefix breakdown (CORRECT — from projected :uri):")
    (doseq [[p n] by-prefix] (println (format "    %7d  %s" n p)))
    (println "\n-- NEAR-DUPLICATE type-prefixes (naming fragmentation, string-compare):")
    (if (seq near-dupes)
      (doseq [[a bb] near-dupes]
        (println (format "    FRAGMENT: %s  <->  %s   (counts %s / %s)"
                         a bb (get (into {} by-prefix) a) (get (into {} by-prefix) bb))))
      (println "    (none)"))
    (println "\n-- graph-stats/graph-health fragmentation (same identity, synonym schemes):")
    (pp/pprint (select-keys (:graph-health stats)
                            [:fragmented? :fragmented-identity-count]))
    (when-let [fr (seq (get-in stats [:graph-health :fragmented-identities]))]
      (println "    sample fragmented identities:")
      (doseq [f (take 8 fr)] (println "     " f)))
    (println "\n-- URI-S3 scheme-fragmentation-report (honest — all schemes per identity):")
    (println "    :fragmented?               " (:fragmented? s3))
    (println "    :fragmented-identity-count " (:fragmented-identity-count s3))
    (println "    :non-canonical-uri-count   " (:non-canonical-uri-count s3))
    (println "    scheme-histogram:")
    (doseq [[sc n] (sort-by (comp - val) (:scheme-histogram s3))]
      (println (format "      %7d  %s" n sc)))
    (when-let [fi (seq (:fragmented-identities s3))]
      (println "    sample fragmented identities (same value under >1 scheme):")
      (doseq [f (take 8 fi)] (println "     " f)))
    (println "\n-- relationships:" (:relationship-count stats)
             "| dangling edges:" (:dangling-edge-count stats))
    (println "=====================================================================\n")
    (assoc stats :scheme-fragmentation s3)))

(defn -main [& args]
  (let [[db-file cache-dir] args]
    (inspect {:db-file db-file :cache-dir cache-dir})
    (shutdown-agents)
    (System/exit 0)))
