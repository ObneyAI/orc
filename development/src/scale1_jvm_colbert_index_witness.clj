(ns scale1-jvm-colbert-index-witness
  "SCALE-1 Phase A — THROWAWAY witness script.

   Drives the REAL pure-JVM ColBERT engine directly through
   `ai.obney.orc.colbert.interface/create-index!` at 10k / 36k / 59k
   deterministic synthetic docs, measuring wall time + on-disk artifact size,
   then proves each index is REAL with planted-marker search sanity
   (interface/search top-3 per marker + one interface/search-batch call).

   No LLM, no network — the ONNX encoder checkpoint is cached at
   ~/.cache/orc/colbert/answerai-colbert-small-v1.

   Run ONE scale point per JVM, e.g.:
     clj -J-Xmx6g -J-Dcolbert.index.root=/some/scratch/dir \\
         -M:dev -m scale1-jvm-colbert-index-witness 36000

   Search read-model plumbing: interface/create-index! deliberately does NOT
   emit events (the :colbert/create-index defcommand does). To let
   interface/search resolve the index we seed the :colbert/index-created
   event with the REAL :index-id/:index-path from the create result — the
   colbert brick's own commands_test `seed-index!` idiom. Search still reads
   the real artifact from disk; the seed is registry plumbing only (we seed a
   tiny :documents placeholder rather than 59k docs — the read model only
   needs :index-path/:status for search)."
  (:require [ai.obney.orc.colbert.interface :as colbert]
            [ai.obney.orc.colbert.interface.schemas]
            [ai.obney.orc.grain-test-utils.interface :as tu]
            [ai.obney.grain.event-store-v3.interface :as es]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [cognitect.anomalies :as anom])
  (:import [java.util Random]))

;; =============================================================================
;; Deterministic synthetic corpus (concept-evidence-like, domain-agnostic)
;; =============================================================================

(def ^:private nouns
  ["assembly" "ledger" "conduit" "membrane" "protocol" "turbine" "archive"
   "lattice" "specimen" "manifest" "gradient" "throughput" "fixture" "catalog"
   "sequence" "terminal" "reservoir" "pipeline" "registry" "compound"
   "interval" "junction" "payload" "baseline" "framework" "inventory"
   "capacity" "workflow" "schema" "corridor"])

(def ^:private verbs
  ["coordinates" "measures" "transforms" "validates" "aggregates" "routes"
   "monitors" "calibrates" "indexes" "partitions" "reconciles" "schedules"
   "inspects" "encodes" "filters" "distributes" "archives" "samples"
   "normalizes" "tracks"])

(def ^:private adjectives
  ["durable" "modular" "periodic" "adjacent" "nominal" "composite" "isolated"
   "redundant" "adaptive" "granular" "synchronous" "latent" "auxiliary"
   "discrete" "uniform" "resilient" "portable" "canonical" "iterative"
   "structured"])

(def ^:private types
  ["Process" "Resource" "Role" "Artifact" "Measurement" "Event" "Location"
   "Agreement" "Capability" "Material"])

(defn- pick [^Random rng xs] (nth xs (.nextInt rng (count xs))))

(defn- sentence
  "One attribute sentence of ~8-14 words."
  [^Random rng]
  (str "The " (pick rng adjectives) " " (pick rng nouns) " "
       (pick rng verbs) " the " (pick rng adjectives) " "
       (pick rng nouns) " across the " (pick rng nouns)
       " during the " (pick rng adjectives) " " (pick rng nouns) "."))

(defn- doc-text
  "Concept-evidence-like text: label + type + attribute sentences.
   Length mix: 70% short (~30-80 words), 25% medium (~80-180), 5% long
   (~200-320 words — exercises :split-documents? at 256-token chunks)."
  [^Random rng i]
  (let [type* (pick rng types)
        roll (.nextInt rng 100)
        target-words (cond
                       (< roll 70) (+ 30 (.nextInt rng 50))
                       (< roll 95) (+ 80 (.nextInt rng 100))
                       :else (+ 200 (.nextInt rng 120)))
        header (str "LABEL: Synthetic Concept " i " — "
                    (str/capitalize (pick rng adjectives)) " "
                    (str/capitalize (pick rng nouns))
                    "\n\nCONCEPT TYPE: " type*
                    "\n\nATTRIBUTES: ")
        body (loop [acc [] words 0]
               (if (>= words target-words)
                 (str/join " " acc)
                 (let [s (sentence rng)]
                   (recur (conj acc s) (+ words (count (str/split s #"\s+")))))))]
    (str header body)))

(def markers
  "5 distinctive marker docs planted at known positions. The phrases use
   out-of-vocabulary tokens no generated doc can contain."
  [{:id "marker/zephyrquill" :phrase "zephyrquill marmalade acrobatics"}
   {:id "marker/cromulent"   :phrase "cromulent vexillology brouhaha"}
   {:id "marker/quixotic"    :phrase "quixotic snorkelwhistle bazaar"}
   {:id "marker/persnickety" :phrase "persnickety gobbledygook flotilla"}
   {:id "marker/wobbegong"   :phrase "wobbegong taffeta shenanigans"}])

(defn- marker-text [{:keys [phrase]}]
  (str "LABEL: Planted Marker Record\n\nCONCEPT TYPE: Artifact\n\n"
       "ATTRIBUTES: The distinctive signature phrase for this record is "
       phrase ". Retrieval sanity checks query for " phrase
       " and must find exactly this record."))

(defn- marker-positions [n]
  (mapv long [0 (quot n 4) (quot n 2) (quot (* 3 n) 4) (dec n)]))

(defn build-corpus
  "Deterministic corpus of n docs (seeded by n), with the 5 markers planted
   at positions [0, n/4, n/2, 3n/4, n-1]. Returns {:docs [..] :ids [..]}."
  [n]
  (let [rng (Random. (+ 42 (long n)))
        positions (zipmap (marker-positions n) markers)
        rows (mapv (fn [i]
                     (if-let [m (get positions (long i))]
                       {:id (:id m) :text (marker-text m)}
                       {:id (str "doc/" i) :text (doc-text rng i)}))
                   (range n))]
    {:docs (mapv :text rows)
     :ids (mapv :id rows)}))

;; =============================================================================
;; Helpers
;; =============================================================================

(defn- dir-size-bytes [^java.io.File dir]
  (if (.exists dir)
    (->> (file-seq dir) (filter #(.isFile ^java.io.File %))
         (map #(.length ^java.io.File %)) (reduce + 0))
    0))

(defn- delete-recursively! [^java.io.File f]
  (when (.isDirectory f)
    (doseq [c (.listFiles f)] (delete-recursively! c)))
  (.delete f))

(defn- seed-index-created!
  "Append the :colbert/index-created event with the REAL id/path from the
   create-index! result so read-models/get-index resolves it for search.
   (commands_test seed-index! idiom; tiny :documents placeholder — the read
   model only needs :index-path/:status for search)."
  [ctx {:keys [index-id index-path index-name num-passages document-count
               model-name config duration-ms]}]
  (let [r (es/append (:event-store ctx)
            {:tenant-id (:tenant-id ctx)
             :events [(es/->event
                       {:type :colbert/index-created
                        :tags #{[:index index-id]}
                        :body {:index-id index-id
                               :index-name index-name
                               :index-path index-path
                               :documents ["<seeded — source docs omitted for witness>"]
                               :document-ids ["<seeded>"]
                               :document-count document-count
                               :passage-count num-passages
                               :model-name model-name
                               :config config
                               :created-at "2026-07-09T00:00:00Z"
                               :duration-ms duration-ms}})]})]
    (when (::anom/category r)
      (throw (ex-info "seeding :colbert/index-created failed" r)))))

(defn- top3-hit? [results marker-id]
  (boolean (some #(= marker-id (:document_id %)) (take 3 results))))

;; =============================================================================
;; One scale point
;; =============================================================================

(defn run-scale! [n]
  (println (format "=== SCALE-1 witness: %,d docs ===" n))
  (println (format "JVM maxMemory: %.1f GiB | index root: %s"
                   (/ (.maxMemory (Runtime/getRuntime)) 1073741824.0)
                   (or (System/getProperty "colbert.index.root") ".orc-colbert-indexes (cwd!)")))
  (let [{:keys [docs ids]} (build-corpus n)
        _ (println (format "corpus built: %,d docs, ~%,d total words"
                           (count docs)
                           (reduce + (map #(count (str/split % #"\s+")) docs))))
        ctx (tu/create-test-context "scale1-witness")
        index-name (str "scale1-" n)
        t0 (System/nanoTime)
        result (colbert/create-index! ctx {:collection docs
                                           :document-ids ids
                                           :index-name index-name})
        wall-ms (long (/ (- (System/nanoTime) t0) 1000000))
        index-dir (io/file (:index-path result))
        artifact-bytes (dir-size-bytes index-dir)
        _ (println (format "index built: wall %.1f s | passages %d | artifact %.1f MiB @ %s"
                           (/ wall-ms 1000.0) (:num-passages result)
                           (/ artifact-bytes 1048576.0) (:index-path result)))
        _ (seed-index-created! ctx result)
        ;; --- search sanity: each planted marker in top-3 ---
        search-sanity
        (mapv (fn [{:keys [id phrase]}]
                (let [rs (colbert/search ctx {:query phrase
                                              :index-id (:index-id result)
                                              :k 3})]
                  {:marker id :phrase phrase
                   :top-3 (mapv (juxt :document_id :score) rs)
                   :hit? (top3-hit? rs id)}))
              markers)
        ;; --- one search-batch over all 5 marker phrases ---
        batch (colbert/search-batch ctx {:queries (mapv :phrase markers)
                                         :index-id (:index-id result)
                                         :k 3})
        batch-sanity (mapv (fn [{:keys [id]} rs] {:marker id :hit? (top3-hit? rs id)})
                           markers batch)
        all-pass? (and (every? :hit? search-sanity) (every? :hit? batch-sanity))
        summary {:scale n
                 :wall-ms wall-ms
                 :engine-duration-ms (:duration-ms result)
                 :num-passages (:num-passages result)
                 :artifact-bytes artifact-bytes
                 :artifact-mib (/ (Math/round (/ artifact-bytes 10485.76)) 100.0)
                 :search-sanity search-sanity
                 :batch-sanity batch-sanity
                 :all-pass? all-pass?}]
    (println "SUMMARY-EDN" (pr-str summary))
    ;; cleanup (sizes already reported)
    (colbert/stop-bridge!)
    (tu/stop-context ctx)
    (delete-recursively! index-dir)
    (println (format "cleaned up index dir: %s (exists now: %s)"
                     (:index-path result) (.exists index-dir)))
    summary))

(defn -main [& [scale]]
  (let [n (Long/parseLong (or scale "10000"))
        summary (try (run-scale! n)
                     (catch Throwable t
                       (println "WITNESS-FAILED" (pr-str {:scale n
                                                          :error (ex-message t)
                                                          :type (str (class t))}))
                       (.printStackTrace t)
                       nil))]
    (shutdown-agents)
    (System/exit (if (and summary (:all-pass? summary)) 0 1))))
