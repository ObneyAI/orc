(ns ai.obney.orc.ontology.embedding-matrix-hoist-test
  "Hoist the embedding scan out of the per-probe loop (reconcile check-before-mint).

   The reconcile probe pass calls `hybrid-search` per candidate draft; its
   embedding signal used to re-stream + Fressian-decode the ENTIRE
   concept-embedding event log for EVERY probe query (O(probes x store) — a live
   run burned 461s CPU inside cosine-similarity before dying of OOM). The fix is
   an EXPLICIT-LIFETIME embedding matrix: `load-embedding-matrix` folds
   `reduce-concept-embeddings` ONCE into a compact primitive structure (one
   float-array row per streamed embedding + precomputed norms), and the matrix is
   threaded through `hybrid-search` -> `semantic-search-concepts` ->
   `stream-top-k-concept-similarities` so each probe scores against the in-memory
   rows instead of re-streaming the store. No process-global cache, no TTL — the
   matrix's lifetime is the probe pass that built it.

   Numerics note: production embedding values are DJL float[]s widened to double
   (`embed-text` / `embed-texts-batch` coerce via `mapv double`), so the
   double->float->double round-trip of the matrix rows is LOSSLESS and matrix
   similarities are numerically identical to the streaming path. The fixtures
   here use exactly-float-representable (dyadic) components so the same
   byte-identity holds in-test."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.embedding :as embedding]
            [ai.obney.orc.ontology.core.retrieval :as retrieval]
            [ai.obney.orc.ontology.core.concept-stream :as cs]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as recon]
            [ai.obney.orc.ontology.test-helpers :as h]))

;; =============================================================================
;; Fixture landing helpers (same event shape as the real embed-concept command:
;; tags only [:concept id], :ontology-id in the body)
;; =============================================================================

(defn- land-embedding!
  [ctx ont-id uri vector]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event
                        {:type :ontology/concept-embedded
                         :tags #{[:concept (random-uuid)]}
                         :body {:uri uri
                                :ontology-id ont-id
                                :text-embedded (str "text for " uri)
                                :field-source "label+description"
                                :embedding vector
                                :model-id "test-model"
                                :embedded-at "2026-01-01T00:00:00Z"}})]}))

;; Query + concept vectors with EXACTLY-float-representable (dyadic) components,
;; chosen to cover: distinct similarities, an exact tie (zeta/zero both 0.0),
;; and the zero-norm guard row.
(def ^:private query-vec [1.0 0.0 0.0 0.0])
(def ^:private concept-vecs
  [["concept:alpha" [1.0 0.0 0.0 0.0]]     ;; sim 1.0
   ["concept:beta"  [0.75 0.25 0.0 0.0]]   ;; sim ~0.9487
   ["concept:gamma" [0.5 0.5 0.5 0.5]]     ;; sim 0.5
   ["concept:delta" [0.25 0.75 0.0 0.0]]   ;; sim ~0.3162
   ["concept:zeta"  [0.0 1.0 0.0 0.0]]     ;; sim 0.0 (ties with :zero)
   ["concept:zero"  [0.0 0.0 0.0 0.0]]])   ;; zero-norm row -> guard -> sim 0.0

(defn- seed-embeddings!
  [ctx ont-id]
  (doseq [[uri v] concept-vecs]
    (land-embedding! ctx ont-id uri v))
  ont-id)

;; =============================================================================
;; Cycle 1 — load-embedding-matrix folds the stream ONCE into a compact
;; primitive structure whose rows + norms match the streamed content.
;; =============================================================================

(deftest load-embedding-matrix-rows-match-streamed-content
  (testing "load-embedding-matrix returns one row per streamed (uri, vector) in
            stream order, rows round-trip the original values, norms match
            embedding/magnitude, and scoping by ontology-id is honored"
    (h/with-test-context [ctx]
      (let [ont-id (seed-embeddings! ctx (random-uuid))
            other  (random-uuid)]
        ;; an out-of-scope embedding must NOT appear in the matrix
        (land-embedding! ctx other "concept:intruder" [1.0 0.0 0.0 0.0])
        (let [m (retrieval/load-embedding-matrix ctx [ont-id])
              uris (:uris m)
              ^objects vecs (:vecs m)
              ^doubles norms (:norms m)]
          (is (= (count concept-vecs) (:seen m))
              "one row per streamed embedding (scoped; intruder excluded)")
          (is (= (mapv first concept-vecs) (vec uris))
              "row URIs in stream (append) order")
          (doseq [[i [uri v]] (map-indexed vector concept-vecs)]
            (is (= (mapv double v) (mapv double (vec ^floats (aget vecs i))))
                (str uri " row round-trips the streamed vector exactly"))
            (is (= (embedding/magnitude v) (aget norms i))
                (str uri " precomputed norm == embedding/magnitude"))))))))

;; =============================================================================
;; Cycle 2 — the matrix-backed top-K fold is byte-identical to the streaming one:
;; same {:top :seen}, including ties, min-similarity filtering, and the
;; zero-vector guard.
;; =============================================================================

(deftest matrix-topk-equals-streaming-topk
  (testing "stream-top-k-concept-similarities with a matrix returns EXACTLY the
            streaming path's {:top :seen} across limits/min-sims (ties + the
            zero-norm row included)"
    (h/with-test-context [ctx]
      (let [ont-id (seed-embeddings! ctx (random-uuid))
            top-k @#'retrieval/stream-top-k-concept-similarities
            matrix (retrieval/load-embedding-matrix ctx [ont-id])]
        (doseq [[limit min-sim] [[3 0.5] [10 0.0] [2 0.6] [10 0.99] [10 -1.0] [1 0.0]]]
          (let [streamed (top-k ctx query-vec [ont-id] limit min-sim)
                matrixed (top-k ctx query-vec [ont-id] limit min-sim matrix)]
            (is (= streamed matrixed)
                (str "matrix top-K must be BYTE-IDENTICAL to the streamed fold "
                     "(limit " limit ", min-sim " min-sim "): streamed="
                     (pr-str streamed) " matrixed=" (pr-str matrixed)))))
        ;; min-sim -1.0 admits the tied 0.0 rows (zeta + the zero-norm guard row)
        (let [{:keys [top seen]} (top-k ctx query-vec [ont-id] 10 -1.0 matrix)]
          (is (= (count concept-vecs) seen) ":seen = rows visited")
          (is (= #{"concept:zeta" "concept:zero"}
                 (set (map :uri (filter #(= 0.0 (:similarity %)) top))))
              "the zero-vector row scores 0.0 (guard) and ties with zeta — both retained"))))))

;; =============================================================================
;; Cycle 3 — :embedding-matrix threads through semantic-search-concepts and
;; hybrid-search: identical results, and the event-log stream is NOT touched.
;; =============================================================================

(deftest semantic-search-with-matrix-identical-and-streamless
  (testing "semantic-search-concepts with :embedding-matrix returns results
            IDENTICAL to the streaming baseline, and reduce-concept-embeddings
            is NOT invoked when the matrix is supplied"
    (h/with-test-context [ctx]
      (let [ont-id (seed-embeddings! ctx (random-uuid))
            matrix (retrieval/load-embedding-matrix ctx [ont-id])
            baseline (retrieval/semantic-search-concepts
                      ctx "q" :ontology-id ont-id
                      :limit 10 :min-similarity 0.0
                      :query-embedding query-vec)
            with-matrix (with-redefs [cs/reduce-concept-embeddings
                                      (fn [& _]
                                        (throw (ex-info "the stream must NOT run when :embedding-matrix is supplied" {})))]
                          (retrieval/semantic-search-concepts
                           ctx "q" :ontology-id ont-id
                           :limit 10 :min-similarity 0.0
                           :query-embedding query-vec
                           :embedding-matrix matrix))]
        (is (seq baseline) "the baseline finds the seeded concepts")
        (is (= baseline with-matrix)
            "matrix-backed search is byte-identical; and the stream was never invoked (it throws)")))))

(deftest hybrid-search-with-matrix-identical-and-streamless
  (testing "hybrid-search forwards :embedding-matrix to the embedding signal:
            identical output to the no-matrix call, zero stream invocations"
    (h/with-test-context [ctx]
      (let [ont-id (seed-embeddings! ctx (random-uuid))
            matrix (retrieval/load-embedding-matrix ctx [ont-id])
            opts {:query-text "q"
                  :ontology-id ont-id
                  :limit 5
                  :min-similarity 0.0
                  :signals #{:embedding}
                  :query-embedding query-vec}
            baseline (retrieval/hybrid-search ctx opts)
            stream-calls (atom 0)
            orig cs/reduce-concept-embeddings
            with-matrix (with-redefs [cs/reduce-concept-embeddings
                                      (fn [& args] (swap! stream-calls inc) (apply orig args))]
                          (retrieval/hybrid-search ctx (assoc opts :embedding-matrix matrix)))]
        (is (seq (:results baseline)) "the baseline finds the seeded concepts")
        (is (= baseline with-matrix) "matrix-backed hybrid-search is byte-identical")
        (is (zero? @stream-calls)
            "the embedding event log is NOT streamed when the matrix is supplied")))))

(defn- counting-stream-fold
  "Wrap cs/reduce-concept-embeddings counting LOGICAL folds. The 4-arity
   delegates to the 5-arity THROUGH THE VAR, so a redef'd wrapper sees each
   logical fold twice — count only the terminal 5-arg invocations."
  [calls orig]
  (fn [& args]
    (when (= 5 (count args)) (swap! calls inc))
    (apply orig args)))

;; =============================================================================
;; Cycle 4 — the reconcile check-before-mint probe pass builds the matrix ONCE:
;; reduce-concept-embeddings runs at most once regardless of candidate count,
;; probe outcomes are unchanged, and ZERO streams when no probe will run.
;; =============================================================================

(deftest probe-pass-streams-embedding-log-at-most-once
  (testing "the check-before-mint probe invokes reduce-concept-embeddings at most
            ONCE for a multi-candidate pass (was: once PER candidate), and the
            per-draft probe outcomes equal the direct no-matrix hybrid-search"
    (h/with-test-context [ctx]
      (let [oid (seed-embeddings! ctx (random-uuid))
            drafts [{:uri "new:1" :label "N1" :description "one"}
                    {:uri "new:2" :label "N2" :description "two"}
                    {:uri "new:3" :label "N3" :description "three"}]
            stream-calls (atom 0)
            orig cs/reduce-concept-embeddings
            ;; every probe text embeds to the SAME known query vector (hermetic —
            ;; no DJL); the embedding signal then scores the seeded rows.
            probe (with-redefs [embedding/embed-texts-batch
                                (fn [texts & _] (mapv (constantly query-vec) texts))
                                cs/reduce-concept-embeddings
                                (counting-stream-fold stream-calls orig)]
                    (recon/check-before-mint-probe
                     ctx {:ontology-id oid
                          :concept-drafts drafts
                          :pre-existing-uris #{}
                          :signals #{:embedding}}))]
        (is (= 3 (get-in probe [:probe-coverage :hybrid-probed]))
            "all three candidates got the full hybrid probe")
        (is (= 1 @stream-calls)
            (str "the embedding event log is folded at most ONCE for the whole "
                 "probe pass (got " @stream-calls " folds for 3 candidates)"))
        ;; probe outcomes unchanged: each entry equals the direct (no-matrix)
        ;; hybrid-search over the same store with the same query vector.
        (let [oracle-hits (->> (retrieval/hybrid-search
                                ctx {:query-text "irrelevant (embedding uses :query-embedding)"
                                     :query-embedding query-vec
                                     :ontology-id oid
                                     :limit 5
                                     :min-similarity 0.3
                                     :signals #{:embedding}})
                               :results)
              best (first oracle-hits)]
          (is (seq oracle-hits) "the oracle search finds the seeded concepts")
          (doseq [entry (:entries probe)]
            (is (true? (:match? entry)) (str (:uri entry) " found a match"))
            (is (= (:uri best) (:existing-uri entry))
                (str (:uri entry) "'s best match equals the no-matrix oracle's"))
            (is (= (:score best) (:score entry))
                (str (:uri entry) "'s match score equals the no-matrix oracle's"))))))))

(deftest probe-pass-skips-matrix-when-no-probe-will-run
  (testing "when the exact-URI fast path resolves every draft (zero hybrid
            probes), the matrix is never built — zero reduce-concept-embeddings
            invocations (don't pay a full stream for zero probes)"
    (h/with-test-context [ctx]
      (let [oid (seed-embeddings! ctx (random-uuid))
            drafts [{:uri "pre:1" :label "P1" :description "pre"}
                    {:uri "pre:2" :label "P2" :description "pre"}]
            stream-calls (atom 0)
            orig cs/reduce-concept-embeddings
            probe (with-redefs [embedding/embed-texts-batch
                                (fn [texts & _] (mapv (constantly query-vec) texts))
                                cs/reduce-concept-embeddings
                                (counting-stream-fold stream-calls orig)]
                    (recon/check-before-mint-probe
                     ctx {:ontology-id oid
                          :concept-drafts drafts
                          :pre-existing-uris #{"pre:1" "pre:2"}}))]
        (is (= 0 (get-in probe [:probe-coverage :hybrid-probed]))
            "every draft took the exact-URI fast path")
        (is (= 0 @stream-calls)
            "no hybrid probe ran -> the embedding matrix was never built")))))

(deftest load-embedding-matrix-keeps-duplicate-uri-rows
  (testing "a URI streamed twice keeps BOTH rows (each streamed occurrence is
            scored independently, exactly like the streaming path)"
    (h/with-test-context [ctx]
      (let [ont-id (random-uuid)]
        (land-embedding! ctx ont-id "concept:dup" [1.0 0.0 0.0 0.0])
        (land-embedding! ctx ont-id "concept:dup" [0.5 0.5 0.5 0.5])
        (let [m (retrieval/load-embedding-matrix ctx [ont-id])]
          (is (= 2 (:seen m)) "both occurrences are rows")
          (is (= ["concept:dup" "concept:dup"] (vec (:uris m)))))))))

;; =============================================================================
;; Probe default signals — ColBERT is opt-in for probes. Exact MaxSim is
;; O(index) PER QUERY by design; inside the ~2000-candidate probe loop that is
;; the O(probes x store) disease on a third organ (live conviction: 361s CPU in
;; maxsim before OOM, run 12). Duplicate detection is served by exact-URI +
;; embedding + graph; a caller that wants late-interaction probes passes
;; :signals explicitly.
;; =============================================================================

(deftest probe-pass-defaults-exclude-colbert
  (testing "a probe pass WITHOUT :signals never invokes the ColBERT signal
            (per-probe exact MaxSim over the whole index), and still probes
            with the embedding signal (matrix, one fold)"
    (h/with-test-context [ctx]
      (let [oid (seed-embeddings! ctx (random-uuid))
            drafts [{:uri "new:1" :label "N1" :description "one"}
                    {:uri "new:2" :label "N2" :description "two"}]
            colbert-calls (atom 0)
            ;; a REGISTERED index id — the colbert branch requires one, and the
            ;; production reconcile pass supplies it; without it the signal
            ;; short-circuits and this test would pass vacuously.
            index-id (random-uuid)
            run-probe (fn [extra]
                        (with-redefs [embedding/embed-texts-batch
                                      (fn [texts & _] (mapv (constantly query-vec) texts))
                                      retrieval/colbert-search-concepts
                                      (fn [& _] (swap! colbert-calls inc) nil)]
                          (recon/check-before-mint-probe
                           ctx (merge {:ontology-id oid
                                       :concept-drafts drafts
                                       :pre-existing-uris #{}
                                       :colbert-index-id index-id}
                                      extra))))
            probe (run-probe {})]
        (is (= 2 (get-in probe [:probe-coverage :hybrid-probed]))
            "both candidates got the hybrid probe")
        (is (= 0 @colbert-calls)
            "the default probe signal set excludes :colbert (O(index) MaxSim
             per query — opt-in only via an explicit :signals)")
        (is (every? :match? (:entries probe))
            "the embedding signal still finds the seeded matches")
        ;; opt-in preserved: an EXPLICIT :signals containing :colbert reaches it.
        (reset! colbert-calls 0)
        (run-probe {:signals #{:embedding :colbert}})
        (is (pos? @colbert-calls)
            "explicit :signals with :colbert still reaches the colbert signal")))))
