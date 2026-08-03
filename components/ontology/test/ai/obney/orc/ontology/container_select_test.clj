(ns ai.obney.orc.ontology.container-select-test
  "MT-2 — survey-driven relevance rank + bounded container selection. Pure +
   injectable: the sampler and the LLM rank are INJECTED capabilities, faked here,
   so every tracer unit-tests with NO live LLM and NO real source file. The LIVE
   proof (real O*NET selects the occupation-centric tables, junctions dropped, goal
   discriminates the rank order) is the /inspect-orc, not a unit test."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.container-select :as sel]
            [ai.obney.orc.ontology.core.container-shape :as cs]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]))

;; ---------------------------------------------------------------------------
;; A controlled 4-container source, addressed through the UNIFORM container
;; contract via a FAKE list-fn / sample-fn (no live source). Each container's
;; fake rows carry the REAL structural signal MT-1's classifier separates on:
;;   ent  — a unique NON-numeric key + attributes → :entity, kept
;;   long — a repeating key + element + numeric value → :long-form, kept
;;   brdg — two code-pair columns, NO measure, NO unique key → :bridge, dropped
;;   tiny — a small lookup dictionary (fewer rows than the over-sample limit) →
;;          :reference, dropped (the over-sample→row-count path catches it)
;; ---------------------------------------------------------------------------

(defn- rows
  "n sample rows from per-column generators (header col -> idx -> value)."
  [header n gens]
  (mapv (fn [i] (into {} (map (fn [h] [h ((gens h) i)]) header))) (range n)))

(def ^:private ent-rows
  (rows ["ent-key" "ent-title" "ent-desc"] 64
        {"ent-key"   #(str "E-" %)              ; unique per row → key
         "ent-title" #(str "title-" (mod % 10))
         "ent-desc"  #(str "desc-" (mod % 7))}))

(def ^:private long-rows
  (rows ["long-key" "long-elem" "long-scale" "long-value" "long-err"] 64
        {"long-key"   (fn [_] "K-1")            ; near-constant repeating key
         "long-elem"  #(str "elem-" (mod % 15))
         "long-scale" #(if (even? %) "IM" "LV")
         "long-value" #(str (+ 1.0 (* 0.13 %))) ; numeric ~unique → the value
         "long-err"   #(str (* 0.01 %))}))

(def ^:private bridge-rows
  (rows ["a-id" "a-name" "b-id" "b-name"] 64
        {"a-id"   #(str "A-" (mod % 3))
         "a-name" #(str "a-" (mod % 3))
         "b-id"   #(str "B-" (mod % 24))
         "b-name" #(str "b-" (mod % 24))}))

(def ^:private tiny-rows
  ;; a genuine tiny lookup dictionary: only 32 rows exist (fewer than the 64-row
  ;; over-sample), so the sampler returns them ALL → row-count 32 → :reference.
  (rows ["tiny-code" "tiny-label"] 32
        {"tiny-code"  #(str "S-" %)             ; unique but tiny
         "tiny-label" #(str "scale-" %)}))

(def ^:private fake-containers
  [{:name "ent"}  {:name "long"} {:name "brdg"} {:name "tiny"}])

(def ^:private fake-samples
  {"ent" ent-rows "long" long-rows "brdg" bridge-rows "tiny" tiny-rows})

(defn- fake-list-fn [_source] fake-containers)

(defn- paged-windows
  "Page `all-rows` into `:stream-all`-shaped window maps honoring `:offset`/`:max-windows`
   /`:window` exactly as the real contract does — each window carries its `:rows` +
   `:next-offset` + `:exhausted?` (true on the window that reaches the end). When
   `counter` (an atom) is given, tally `:calls` (paging fetches) and `:rows` emitted, so a
   test can WITNESS bounded paging (the fold must not drain past the ceiling)."
  [all-rows {:keys [offset max-windows window]} counter]
  (when counter (swap! counter update :calls (fnil inc 0)))
  (let [all-rows (vec all-rows)
        total (count all-rows)
        offset (or offset 0)
        window (or window 100)
        max-windows (or max-windows 1000000)]
    (loop [o offset, wins [], nwin 0]
      (if (or (>= nwin max-windows) (>= o total))
        wins
        (let [end (min total (+ o window))
              rows (subvec all-rows o end)]
          (when counter (swap! counter update :rows (fnil + 0) (count rows)))
          (recur end
                 (conj wins {:rows rows :next-offset end :exhausted? (>= end total)})
                 (inc nwin)))))))

(defn- make-stream-fn
  "A fake `:stream-fn` over a single full row vector (optionally counting via `counter`)."
  ([all-rows] (make-stream-fn all-rows nil))
  ([all-rows counter]
   (fn [_source _container opts] (paged-windows all-rows opts counter))))

(defn- fake-stream-fn
  "A fake `:stream-fn` over the 4-container `fake-samples` fixture — pages each
   container's full rows as `:stream-all` windows (the exact-stats fold folds them ALL)."
  [_source container opts]
  (paged-windows (get fake-samples (:name container)) opts nil))

(defn- count-fn-of
  "A fake `:count-fn` reporting a container's TRUE row-count (what the real `:count-rows`
   contract op gives cheaply). Injected so the bounded sampler can place its stratified
   windows and report an honest cardinality without a live source."
  [rows] (fn [_source _container] (count rows)))

(defn- csv-sql-windows
  "Page `all-rows` into CSV/SQL-shaped windows — `{:rows … :offset … :capped?}` with
   NO `:next-offset` and NO `:exhausted?` (the EXCEL-only keys). This is the real shape
   the csv (`{:rows :offset :capped?}`) and sql (`{:table :rows :row-count :offset}`)
   `stream-all` return; the fold must cover every row exactly once via the single call +
   `:max-windows`, WITHOUT relying on the excel-only cursor keys. Iterates internally up
   to `:max-windows` and short-lists on exhaustion, exactly like the real contract."
  [all-rows {:keys [offset max-windows window]}]
  (let [all-rows (vec all-rows)
        total (count all-rows)
        offset (or offset 0)
        window (or window 100)
        max-windows (or max-windows 1000000)]
    (loop [o offset, wins [], nwin 0]
      (if (or (>= nwin max-windows) (>= o total))
        wins
        (let [end (min total (+ o window))]
          (recur end
                 (conj wins {:rows (subvec all-rows o end) :offset o :capped? (< end total)})
                 (inc nwin)))))))

(deftest classify-source-containers-tags-each-shape-via-injected-sampler-test
  (testing "classify-source-containers folds each container's FULL rows via the injected
            stream, builds the header from the row keys, and carries MT-1's
            :shape/:keep?/:roles verdict — meaningful shapes kept, noise dropped"
    (let [out (sel/classify-source-containers
               {:type :excel :path "/does/not/matter"}
               {:list-fn fake-list-fn :stream-fn fake-stream-fn})
          by-name (into {} (map (juxt :name identity) out))]
      (is (= 4 (count out)) "every container in the source is classified")
      ;; entity — a unique non-numeric key → :entity, KEPT, key role identified
      (let [e (by-name "ent")]
        (is (= :entity (:shape e)))
        (is (true? (:keep? e)) "a real entity table is kept")
        (is (= "ent-key" (get-in e [:roles :key])) "the unique key column is the role"))
      ;; long-form — repeating key + numeric value → :long-form, KEPT
      (let [l (by-name "long")]
        (is (= :long-form (:shape l)))
        (is (true? (:keep? l)))
        (is (= "long-key" (get-in l [:roles :key])) "the repeating key is the entity key")
        (is (some? (get-in l [:roles :value])) "a numeric value column is identified"))
      ;; bridge — no key, no measure → :bridge, DROPPED
      (let [b (by-name "brdg")]
        (is (= :bridge (:shape b)))
        (is (false? (:keep? b)) "a junction bridge is structural noise — dropped"))
      ;; tiny reference — the over-sample→row-count path caught the small dictionary
      (let [t (by-name "tiny")]
        (is (= 32 (:row-count t))
            "the over-sample returned FEWER than the limit → the exact tiny count")
        (is (= :reference (:shape t)))
        (is (false? (:keep? t)) "a tiny lookup dictionary is dropped"))
      ;; the ORIGINAL container map is carried forward (for the orchestrator's
      ;; medium-specific addressing + MT-3's shape tag).
      (is (= {:name "ent"} (:container (by-name "ent")))
          "the original container map is carried on :container"))))

;; ===========================================================================
;; W1a — EXACT-STATS container shape classification. The sample path reads only the
;; FIRST 64 rows: on a SORTED sheet the sort key's first 64 values are all distinct
;; (64/64 = 1.0 ≥ the 0.9 key threshold), so the classifier mis-declares an ENTITY
;; keyed on a column that actually REPEATS across the full sheet → one node per row
;; (the 85k-row earnings-sheet graph explosion). Folding the WHOLE container sees the
;; key repeat and the entity-key detection correctly fails.
;; ===========================================================================

(def ^:private sorted-synthetic-rows
  ;; ~1000 rows. The "sort-key" column is DISTINCT in the first 64 rows (mod 200 of
  ;; 0..63 = 0..63, all distinct → a 64-row sample reads 64/64 = 1.0 ≥ the 0.9 key
  ;; threshold → the classifier declares an :entity keyed on it) but REPEATS across the
  ;; full sheet (200 distinct values / 1000 rows = 0.2 distinct-ratio, well below 0.9).
  ;; Three numeric measure columns (< the 5 wide-stats threshold) keep the 64-row window
  ;; verdict at :entity (the exact Context defect) — once the repeating key is correctly
  ;; rejected by the full fold, the numeric measures make it :long-form.
  (vec (for [i (range 1000)]
         {"sort-key" (str "K-" (mod i 200))       ; non-numeric repeating key
          "m0" (str (* 1.0 i))  "m1" (str (* 2.0 i))  "m2" (str (* 3.0 i))})))

(deftest exact-container-stats-folds-full-container-distinct-ratio-test
  (testing "W1a Cycle 2: exact-container-stats folds the FULL container's stream — the
            sort-key's exact distinct-ratio is the true distinct/total (0.2), NOT the
            1.0 a 64-row window reads; the container is below the ceiling so the fold is
            fully exact (:bounded-sample? false), row-count is every row"
    (let [out (sel/exact-container-stats
               {:type :excel} {:name "sorted"}
               {:stream-fn (make-stream-fn sorted-synthetic-rows) :window 100})
          key-stat (first (filter #(= "sort-key" (:col %)) (:stats out)))]
      (is (= 1000 (:row-count out)) "every row was folded")
      (is (false? (:bounded-sample? out)) "below the ceiling → fully exact, not bounded")
      (is (== (/ 200.0 1000) (:distinct-ratio key-stat))
          "the exact distinct-ratio is the true distinct/total (0.2) — the repeating key
           is SEEN repeating, not the 1.0 a 64-row window would read")
      ;; a numeric measure column reads a full numeric-frac (matching column-stats' notion).
      (is (== 1.0 (:numeric-frac (first (filter #(= "m0" (:col %)) (:stats out)))))
          "a numeric measure column reads numeric-frac 1.0"))))

(deftest classify-source-containers-sorted-sheet-is-not-entity-test
  (testing "W1a Cycle 3 (LOAD-BEARING): a SORTED container whose sort key repeats across
            the full sheet classifies NON-:entity (the 64-row window would have said
            :entity). The whole-container fold rejects the repeating key → long-form/
            wide-stats; :bounded-sample? is false (below ceiling → fully exact)"
    ;; witness the BUG the fix repairs: a 64-row window over this exact data says :entity.
    (let [window-64 (cs/classify-container-shape
                     {:header ["sort-key" "m0" "m1" "m2"]
                      :sample (vec (take 64 sorted-synthetic-rows)) :row-count 64})]
      (is (= :entity (:shape window-64))
          "SANITY: the OLD 64-row-window path mis-declares :entity on this sorted sheet"))
    ;; the FIX: classify-source-containers folds the whole container → NOT :entity.
    (let [out (sel/classify-source-containers
               {:type :excel :path "/x"}
               {:list-fn (constantly [{:name "sorted"}])
                :stream-fn (fn [_s _c opts] (paged-windows sorted-synthetic-rows opts nil))})
          v (first out)]
      (is (= 1 (count out)))
      (is (not= :entity (:shape v))
          "the whole-container fold rejects the repeating key — NOT the mis-verdict :entity")
      (is (contains? #{:long-form :wide-stats} (:shape v))
          "a repeating key + numeric measures → long-form/wide-stats")
      (is (false? (:bounded-sample? v)) "the 1000-row container is below the ceiling → exact")
      (is (some? (:stats v)) "the exact per-column stats are carried forward"))))

(deftest exact-container-stats-bounded-by-ceiling-does-not-drain-test
  (testing "CQ-2 (was W1a Cycle 4): a container LARGER than the budget (`:ceiling` alias
            for `:max-rows`) reads only a BOUNDED stratified sample (witnessed by the fake's
            paging counter — the stream is not drained), flags :bounded-sample? true, and
            reports the TRUE row-count"
    (let [big (vec (for [i (range 100000)]
                     {"k" (str "K-" (mod i 500)) "m0" (str i)}))
          counter (atom {})
          out (sel/exact-container-stats
               {:type :excel} {:name "big"}
               {:stream-fn (make-stream-fn big counter) :count-fn (count-fn-of big)
                :ceiling 1000 :window 100})]
      (is (true? (:bounded-sample? out)) "a container beyond the budget is a BOUNDED sample")
      (is (= 100000 (:row-count out)) "the reported row-count is the container's TRUE total")
      (is (<= (:rows @counter) (* sel/default-sample-windows 100))
          "only the bounded stratified sample is read — never the whole container")
      (is (< (:rows @counter) 100000)
          "the stream is NOT drained — far fewer than the 100k rows are read")
      (is (<= (:calls @counter) sel/default-sample-windows)
          "one read per stratified window — a bounded number of reads, never a full walk")
      ;; the bounded-sample distinct-ratio is over the sampled rows, never the full sheet.
      (is (<= (:distinct-ratio (first (filter #(= "k" (:col %)) (:stats out)))) 1.0)))))

(deftest exact-container-stats-retains-no-row-payload-test
  (testing "W1a Cycle 5: the exact-stats fold reduces the single call's windows into
            per-column summaries — the returned map is stats/metadata ONLY, never a
            retained row payload (the bounded-heap memory proxy)"
    (let [rows (vec (for [i (range 500)] {"a" (str i) "b" (str (mod i 3))}))
          out (sel/exact-container-stats
               {:type :excel} {:name "x"}
               {:stream-fn (make-stream-fn rows) :window 50})]
      (is (= #{:stats :header :row-count :bounded-sample?} (set (keys out)))
          "the result carries stats + metadata ONLY — no accumulated rows")
      (is (not (contains? out :rows)) "no row payload is retained in the fold result")
      (is (= 500 (:row-count out)) "all rows folded")
      (is (every? map? (:stats out)) "the stats are per-column summaries, not rows"))))

(deftest exact-container-stats-covers-csv-sql-windows-without-cursor-keys-test
  (testing "CQ-2 cross-format REGRESSION: the bounded stratified sampler over CSV/SQL-shaped
            windows (`{:rows … :offset … :capped?}` — NO :next-offset, NO :exhausted?). Each
            stratified window steps by :offset ONLY (never the excel-only :next-offset/
            :exhausted? cursor keys), so no csv/sql window is re-read or spun and a unique
            column is never double-counted. ipeds is SQL and crosswalk/wages are CSV."
    (let [n 6000                                   ; > the default budget → a bounded sample
          rows (vec (for [i (range n)]
                      {"key" (str "K-" (mod i 250))   ; 250 distinct → a repeating key
                       "m0"  (str i)}))               ; unique numeric per row
          out (sel/exact-container-stats
               {:type :csv} {:name "csv-container"}
               {:stream-fn (fn [_s _c opts] (csv-sql-windows rows opts))
                :count-fn (count-fn-of rows) :window 100})
          by-col (into {} (map (juxt :col identity)) (:stats out))]
      (is (true? (:bounded-sample? out)) "6000 > the budget → a bounded sample")
      (is (= n (:row-count out)) "the reported row-count is the TRUE total (cardinality kept)")
      ;; the repeating key is SEEN repeating in the bounded sample (250 distinct << rows).
      (is (< (:distinct-ratio (by-col "key")) cs/unique-key-threshold)
          "the repeating key's distinct-ratio is well below the key threshold — SEEN repeating")
      ;; a unique numeric column reads distinct-ratio 1.0 ONLY if no row was double-counted
      ;; across the offset-stepped stratified windows (a double-count would inflate the
      ;; sampled-row denominator while distinct kept pace → ratio < 1.0).
      (is (== 1.0 (:distinct-ratio (by-col "m0")))
          "unique column distinct-ratio 1.0 proves no csv/sql window was folded twice")
      (is (== 1.0 (:numeric-frac (by-col "m0"))) "the numeric column reads full numeric-frac"))))

;; ===========================================================================
;; CQ-2 — BOUNDED, STARVATION-PROOF profiling sample. The W1a fix folded the WHOLE
;; container (up to a 200,000-row ceiling) — for a 72k-row pseo sheet that reads every
;; row via Excel POI (~2 min, the O(n²) window re-skip), silently. CQ-2 reads the cheap
;; TRUE row-count first (`:count-fn`), then: a container that FITS the budget is folded
;; EXACTLY (a contiguous prefix, byte-identical to the old fold); a LARGER container is
;; sampled by EVENLY-SPREAD stratified windows across [0,total) — so a key unique in one
;; region (a sorted head) but repeating elsewhere contributes only its proportional share
;; and is SEEN repeating (starvation-proof). `:row-count` stays the TRUE total (the honest
;; cardinality the reference signal reads). The prototype proved the bounded verdict
;; (shape + key-cols) is IDENTICAL to all-rows on the real pseo / O*NET / IPEDS sources at
;; a small fraction of the cost.
;; ===========================================================================

(defn- shape+keys
  "The load-bearing SHAPE VERDICT of a bounded-stats output: the container :shape plus the
   detected entity KEY-COLS (non-numeric near-unique columns). This is the parity contract
   — the sample only has to resolve these, not the exact ratio."
  [stats-out]
  (let [v (cs/classify-from-stats {:stats (:stats stats-out) :row-count (:row-count stats-out)})]
    [(:shape v)
     (vec (map :col (filter #(and (>= (:distinct-ratio %) cs/unique-key-threshold)
                                  (< (:numeric-frac %) cs/numeric-threshold))
                            (:stats v))))]))

(def ^:private R sel/default-profile-max-rows)      ; the bounded-prefix budget (general)

(defn- big-rows
  "A LARGE (>> the bounded prefix) synthetic container from per-column generators."
  [n gens]
  (let [header (vec (keys gens))]
    (mapv (fn [i] (into {} (map (fn [h] [h ((gens h) i)]) header))) (range n))))

;; --- Cycle 3 (drives the BOUND): a container far larger than the budget SAMPLES a bounded
;;     number of rows (a counted-read seam proves it does NOT drain the whole container),
;;     flags :bounded-sample?, and reports the TRUE row-count. --------------------------
(deftest cq2-bounded-sampler-does-not-drain-large-container-test
  (testing "CQ-2 Cycle 3: profiling a container MUCH larger than the budget READS only a
            bounded stratified sample (never the whole container — a counted-read seam
            proves it), flags :bounded-sample? true, and reports the TRUE row-count"
    (let [n 40000
          rows (big-rows n {"k" #(str "K-" (mod % 500)) "m0" #(str %)})
          counter (atom {})
          out (sel/exact-container-stats
               {:type :excel} {:name "big"}
               {:stream-fn (make-stream-fn rows counter) :count-fn (count-fn-of rows)
                :window 100})]
      (is (true? (:bounded-sample? out)) "a container beyond the budget is a BOUNDED sample")
      (is (= n (:row-count out)) "the reported row-count is the container's TRUE total")
      ;; the counted-read seam: the stream is NOT drained — only the stratified sample is read.
      (is (<= (:rows @counter) (* sel/default-sample-windows 100))
          "only the bounded stratified sample is read — the stream is not drained")
      (is (< (:rows @counter) n)
          "far fewer rows are read than the container holds")
      (is (<= (:calls @counter) sel/default-sample-windows)
          "one read per stratified window — a bounded number of reads, never a full walk"))))

;; --- Cycle 1 (LOAD-BEARING starvation-proofing): a key UNIQUE across the whole budget-
;;     sized head but DENSELY REPEATING in the tail. A bounded CONTIGUOUS prefix would read
;;     only the unique head (ratio 1.0) and mis-declare an entity key (the graph explosion).
;;     The evenly-spread sample sees the repeating tail so the repeat is SEEN. ------------
(deftest cq2-bounded-sampler-catches-late-repeating-key-test
  (testing "CQ-2 Cycle 1: a key that is UNIQUE across the entire budget-sized head but
            repeats in the tail is caught by the evenly-spread stratified sample — distinct-
            ratio well below the key threshold, so it is NOT detected as an entity key
            (starvation-proof, the graph-explosion guard)"
    (let [n 40000
          ;; unique across a head far larger than the budget; then a dense repeat (mod 40).
          rows (big-rows n {"key" #(if (< % (* 3 R)) (str "U-" %) (str "R-" (mod % 40)))
                            "attr" #(str "a-" (mod % 7))})
          out (sel/exact-container-stats
               {:type :excel} {:name "sorted-late"}
               {:stream-fn (make-stream-fn rows) :count-fn (count-fn-of rows) :window 100})
          key-stat (first (filter #(= "key" (:col %)) (:stats out)))]
      (is (true? (:bounded-sample? out)) "a large container is a bounded sample")
      (is (< (:distinct-ratio key-stat) cs/unique-key-threshold)
          "the spread sample SEES the tail repeat → distinct-ratio below the key threshold")
      (is (empty? (second (shape+keys out)))
          "no entity key is detected — the late-repeating key is NOT mis-declared a key")
      (is (not= :entity (first (shape+keys out)))
          "the container is NOT mis-classified as an entity (no per-row node explosion)"))))

;; --- Cycle 2 (guard): a genuinely UNIQUE key across the WHOLE file is still DETECTED
;;     under sampling — the spread must not falsely dilute a real key. -------------------
(deftest cq2-bounded-sampler-detects-genuine-unique-key-test
  (testing "CQ-2 Cycle 2: a key that is genuinely unique across the whole container is
            still DETECTED as an entity key under the bounded stratified sample (every
            sampled window contributes unique values, keeping distinct-ratio at 1.0)"
    (let [n 40000
          rows (big-rows n {"id" #(str "OCC-" %) "title" #(str "t-" (mod % 800))})
          out (sel/exact-container-stats
               {:type :excel} {:name "entity"}
               {:stream-fn (make-stream-fn rows) :count-fn (count-fn-of rows) :window 100})]
      (is (true? (:bounded-sample? out)) "a large container is a bounded sample")
      (is (>= (:distinct-ratio (first (filter #(= "id" (:col %)) (:stats out))))
              cs/unique-key-threshold)
          "the genuine unique key stays at/above the key threshold under sampling")
      (is (= :entity (first (shape+keys out))) "a genuine entity is still classified :entity")
      (is (contains? (set (second (shape+keys out))) "id") "the unique key is detected"))))

;; --- Cycle 4 (SHAPE-VERDICT byte-parity): for each fixture shape, the BOUNDED verdict
;;     (shape + key-cols) equals the ALL-ROWS verdict (max-rows raised above the row count
;;     folds the whole container). --------------------------------------------------------
(deftest cq2-bounded-verdict-matches-all-rows-verdict-test
  (testing "CQ-2 Cycle 4: the bounded sampler's SHAPE VERDICT (shape + key-cols) is
            byte-identical to the all-rows verdict on a set of fixture shapes — unique key,
            densely-repeating key, numeric measure, low-cardinality vocabulary"
    (let [n 30000
          fixtures
          {:unique-key   (big-rows n {"id" #(str "E-" %) "name" #(str "n-" (mod % 300))})
           :repeating    (big-rows n {"gk" #(str "G-" (mod % 25))       ; repeating key
                                      "elem" #(str "el-" (mod % 900))    ; varying element
                                      "val" #(str (* 1.5 %))})           ; numeric value
           :numeric-meas (big-rows n {"id" #(str "W-" %)                 ; unique key
                                      "m0" #(str (* 1.0 %)) "m1" #(str (* 2.0 %))
                                      "m2" #(str (* 3.0 %)) "m3" #(str (* 4.0 %))
                                      "m4" #(str (* 5.0 %)) "m5" #(str (* 6.0 %))})
           :low-card     (big-rows n {"cat" #(str "C-" (mod % 6))        ; low-card vocab
                                      "sub" #(str "s-" (mod % 3))})}]
      (doseq [[label rows] fixtures]
        (let [all-rows (sel/exact-container-stats
                        {:type :excel} {:name (name label)}
                        {:stream-fn (make-stream-fn rows) :count-fn (count-fn-of rows)
                         :window 100 :max-rows (+ n 1000)})
              bounded  (sel/exact-container-stats
                        {:type :excel} {:name (name label)}
                        {:stream-fn (make-stream-fn rows) :count-fn (count-fn-of rows)
                         :window 100})]
          (is (false? (:bounded-sample? all-rows))
              (str label ": the max-rows override folds the whole container (not bounded)"))
          (is (true? (:bounded-sample? bounded))
              (str label ": the default sample is bounded on this large container"))
          (is (= n (:row-count all-rows) (:row-count bounded))
              (str label ": both report the TRUE row-count (bounded preserves cardinality)"))
          (is (= (shape+keys all-rows) (shape+keys bounded))
              (str label ": bounded verdict must equal all-rows verdict — got bounded="
                   (pr-str (shape+keys bounded)) " all-rows=" (pr-str (shape+keys all-rows)))))))))

;; ---------------------------------------------------------------------------
;; REGRESSION (live-caught) — the real uniform `:sample-rows` returns a WRAPPER map
;; `{:rows [{col val} …] :row-count N …}`, NOT a bare vector. `normalize-sample-result`
;; must unwrap `:rows`; a bare vector passes through; a `{:error …}`/nil → []. This is
;; the shape the /inspect-orc live run hit (ClassCastException calling `keys` on a
;; MapEntry) — guarded here so it can never silently regress.
;; ---------------------------------------------------------------------------

(deftest normalize-sample-result-unwraps-the-real-contract-wrapper-test
  (testing "the real {:rows … :row-count …} wrapper is unwrapped to its row-maps; a
            bare vector passes through; an error/nil result degrades to []"
    ;; the REAL excel/sql/csv shape — rows nested under :rows, alongside :row-count/:header.
    (is (= [{"a" 1} {"a" 2}]
           (sel/normalize-sample-result {:rows [{"a" 1} {"a" 2}] :row-count 2 :header ["a"]}))
        "the wrapper's :rows is unwrapped to the bare row-map vector")
    ;; a bare vector of row-maps (a compliant injected fake) passes through unchanged.
    (is (= [{"a" 1}] (sel/normalize-sample-result [{"a" 1}]))
        "a bare vector of row-maps passes through")
    ;; an {:error …} marker (no :rows) and nil both degrade to [] (unreadable → dropped).
    (is (= [] (sel/normalize-sample-result {:error "boom" :row-count 0})))
    (is (= [] (sel/normalize-sample-result nil)))
    ;; any stray non-map element is filtered out (defensive — never a keys-on-keyword crash).
    (is (= [{"a" 1}] (sel/normalize-sample-result {:rows [{"a" 1} :stray nil]})))))

;; ---------------------------------------------------------------------------
;; TRACER 2 — select-containers PRE-FILTER (drop noise with reasons) + BOUND (take
;; cap), with a fake rank-fn that keeps the survivors in list order (identity).
;; ---------------------------------------------------------------------------

(defn- candidate
  "A classify-source-containers-shaped candidate (as tracer 1 produces)."
  [name shape keep? & [roles]]
  {:name name :container {:name name :path "/wb" :sheet name}
   :shape shape :keep? keep? :roles roles :header [] :row-count 100})

(def ^:private mixed-candidates
  [(candidate "ent-a"  :entity     true  {:key "k"})
   (candidate "brdg"   :bridge     false)
   (candidate "long-b" :long-form  true  {:key "k" :value "v"})
   (candidate "tiny"   :reference  false)
   (candidate "ent-c"  :entity     true  {:key "k"})])

(defn- identity-rank-fn
  "A stand-in for the LLM rank that returns the survivor NAMES in list order (the
   honest degrade order) — so tracer 2 isolates the pre-filter + bound, not the rank."
  [_goal survivors]
  (mapv :name survivors))

(deftest select-containers-string-rank-output-degrades-to-list-order-not-char-iterated-test
  (testing "a rank-fn that returns a STRING (a degraded :delegate-crossing coverage map
            that reached the pure fn unparsed) is NOT char-iterated into bogus per-
            character entries — the sequential? guard treats it as no-rank → honest
            survivor list order + take-cap. (The production seam also coerces the read-
            back; this guards the pure fn against a direct string.)"
    (let [string-rank-fn (fn [_g _s] "[{:name \"ent-a\" :serves-cqs [0]}]")
          out (sel/select-containers mixed-candidates
                                     {:goal "g" :cqs ["cq0"] :cap 2 :rank-fn string-rank-fn})
          names (mapv :name (:selected out))]
      (is (= 2 (count names)) "bounded to cap")
      (is (every? #{"ent-a" "long-b" "ent-c"} names)
          "selected are REAL survivor names in list order — NOT single-character names
           from iterating the string")
      (is (= {:total-cqs 1 :covered [] :uncovered [0] :complete? false}
             (get-in out [:report :cq-coverage]))
          "no coverage from a degraded string — honestly uncovered, not faked"))))

;; ---------------------------------------------------------------------------
;; CONNECT-1 (the LOAD-BEARING tracer) — the coverage RANKING must survive the C1
;; `:delegate`-crossing key mangling. When the ranker's coverage map crosses
;; `:delegate` its keyword keys arrive as `(keyword ":name")` (prints `::name`);
;; `(:name entry)` then reads nil, so select-containers' name-reconciliation drops
;; the ENTIRE ranking and containers fall back to survivor/alphabetical list order
;; — the occupation-connecting sheets (Task Statements/Skills/Knowledge) never make
;; the budget cut → disconnected graph. Feeding the mangled coverage map through
;; the PRODUCTION normalization (vb/keywordize-entry-keys — the ONE shared fix)
;; must restore RELEVANCE order: a high-relevance LATE-alphabet name ranks ABOVE
;; an early-alphabet low one, NOT alphabetical.
;; ---------------------------------------------------------------------------

(defn- mangle-keys
  "Reproduce the C1 crossing shape on a coverage-map entry: every key's NAME
   gets a literal leading colon, so `:name` → `(keyword \":name\")`."
  [m]
  (into {} (map (fn [[k v]] [(keyword (str ":" (name k))) v])) m))

(def ^:private ranking-candidates
  ;; two kept survivors in ALPHABETICAL (list) order — the order select-containers
  ;; falls back to when the ranking is dropped.
  [(candidate "Alpha Sheet"     :entity true {:key "k"})
   (candidate "Task Statements" :entity true {:key "k"})])

(deftest select-containers-coverage-ranking-survives-delegate-crossing-key-mangling-test
  (testing "CONNECT-1 LOAD-BEARING: a coverage map whose keys crossed as
            `(keyword \":name\")`/`(keyword \":serves-cqs\")`/`(keyword \":relevance\")`,
            normalized through the PRODUCTION path (vb/keywordize-entry-keys), yields
            select-containers' RELEVANCE order — Task Statements (high relevance,
            LATE alphabet) ranks ABOVE Alpha Sheet (low, early alphabet) — NOT the
            alphabetical/survivor-list order the dropped-ranking bug produces"
    (let [;; relevance-ranked coverage (vector order = relevance): the connecting
          ;; sheet FIRST, the low-relevance early-alphabet sheet second.
          clean-coverage [{:name "Task Statements" :serves-cqs [0] :relevance "high"}
                          {:name "Alpha Sheet"     :serves-cqs []  :relevance "low"}]
          ;; the C1 crossing shape, then repaired by the SHARED normalizer (exactly
          ;; the production seam's coverage read-back).
          crossed-coverage (mapv (comp #'vb/keywordize-entry-keys mangle-keys) clean-coverage)
          rank-fn (fn [_g _survivors] crossed-coverage)
          out (sel/select-containers ranking-candidates
                                     {:goal "connect occupations to skills/tasks"
                                      :cqs ["cq0"] :cap 25 :rank-fn rank-fn})
          names (mapv :name (:selected out))]
      (is (= ["Task Statements" "Alpha Sheet"] names)
          "the coverage map's RELEVANCE order survives the (keyword \":name\") crossing —
           the connecting sheet ranks first, the ranking was NOT dropped")
      (is (not= (vec (sort names)) names)
          "and the order is NOT alphabetical (the dropped-ranking failure signature)"))))

(deftest select-containers-prefilters-noise-and-bounds-honestly-test
  (testing "select-containers drops :keep? false containers (with the shape as the
            reason), keeps the survivors with their shape tags, applies the cap, and
            reports total-vs-survivors-vs-selected honestly"
    (let [out (sel/select-containers mixed-candidates
                                     {:goal "g" :cap 2 :rank-fn identity-rank-fn})
          selected (:selected out)
          dropped (:dropped out)
          report (:report out)]
      ;; PRE-FILTER — the two noise containers are dropped with the shape as reason.
      (is (= #{"brdg" "tiny"} (set (map :name dropped))) "both noise shapes dropped")
      (is (= :bridge (:reason (first (filter #(= "brdg" (:name %)) dropped))))
          "the drop reason is the structural shape (bridge)")
      (is (= :reference (:reason (first (filter #(= "tiny" (:name %)) dropped))))
          "the tiny reference's drop reason is its shape")
      ;; BOUND — cap 2 over 3 survivors → exactly 2 selected, in list order.
      (is (= 2 (count selected)) "the cap bounds the selected count")
      (is (= ["ent-a" "long-b"] (mapv :name selected))
          "the first cap survivors (list order via identity rank) are selected")
      ;; the selected entries carry the SHAPE tag (MT-3) + the medium addressing.
      (is (= :entity (:shape (first selected))) "the shape tag is carried forward")
      (is (= "/wb" (:path (first selected)))
          "the original container addressing (:path/:sheet) is carried for the child tick")
      (is (= {:key "k" :value "v"} (:roles (second selected)))
          "the roles are carried forward for MT-3")
      ;; HONEST report — no silent truncation.
      (is (= 5 (:containers-total report)) "the report counts ALL candidates")
      (is (= 3 (:survivors report)) "3 survived the structural pre-filter")
      (is (= 2 (:selected report)) "2 were selected under the cap")
      (is (= 2 (count (:dropped report))) "the dropped-with-reasons list is surfaced"))))

;; ---------------------------------------------------------------------------
;; TRACER 3 (the adversarial heart) — rank RECONCILIATION. The fake ranker REORDERS,
;; DROPS a real survivor, and INVENTS a name that is no survivor. Reconciliation must
;; keep only KNOWN names (invented ignored — no LLM-invented identity), preserve the
;; ranker's order for the names it did return, and APPEND the omitted survivor at the
;; END (never a silent drop).
;; ---------------------------------------------------------------------------

(def ^:private survivors-only
  [(candidate "s1" :entity    true {:key "k"})
   (candidate "s2" :long-form true {:key "k" :value "v"})
   (candidate "s3" :entity    true {:key "k"})
   (candidate "s4" :entity    true {:key "k"})])

(defn- adversarial-rank-fn
  "Returns names REORDERED (s3 before s1), OMITS s4 entirely, and INVENTS `ghost`
   (a name no survivor has). Honest reconciliation must survive all three."
  [_goal _survivors]
  ["s3" "ghost" "s1" "s2"])

(deftest select-containers-reconciles-rank-no-invented-identity-no-silent-drop-test
  (testing "the ranker's order is honored for KNOWN names, an INVENTED name is
            ignored (no LLM-fabricated container), and a survivor the ranker OMITTED
            is appended at the END (never silently dropped)"
    (let [out (sel/select-containers survivors-only
                                     {:goal "g" :cap 10 :rank-fn adversarial-rank-fn})
          names (mapv :name (:selected out))]
      ;; ghost is NOT a survivor → it must never appear (no invented identity).
      (is (not (some #{"ghost"} names)) "an LLM-invented name is IGNORED, never selected")
      ;; every real survivor is present exactly once (no silent drop, no duplication).
      (is (= #{"s1" "s2" "s3" "s4"} (set names)) "every survivor is present exactly once")
      (is (= (count names) (count (distinct names))) "no survivor is duplicated")
      ;; the ranker's order holds for the names it returned; the omitted s4 lands LAST.
      (is (= ["s3" "s1" "s2" "s4"] names)
          "ranked order for known names, then the omitted survivor appended at the END")
      (is (= "s4" (last names)) "the survivor the ranker omitted is appended, not dropped")
      (is (= 4 (:survivors (:report out))) "the report still counts all 4 survivors honestly"))))

;; A NIL / failed rank degrades HONESTLY to list order (the surfaced-reason path the
;; central seam takes when the rank :delegate fails — no silent scramble).
(deftest select-containers-nil-rank-degrades-to-list-order-test
  (testing "a nil rank-fn (or one that returns nothing) keeps the survivors in their
            original list order — the honest degrade, not a silent reshuffle"
    (let [out (sel/select-containers survivors-only {:goal "g" :cap 10 :rank-fn nil})]
      (is (= ["s1" "s2" "s3" "s4"] (mapv :name (:selected out)))
          "list order is preserved when there is no ranker"))))

;; ===========================================================================
;; MT-12 — CQ-COVERAGE-AWARE selection: bounded promotion over a coverage map.
;; A larger survivor pool c0..c7 (runtime names only, NO domain literals) and a
;; coverage-map rank-fn (the SLICE-2 output shape): a vector of
;; {:name … :serves-cqs [<idx> …] :relevance …}, vector order = relevance rank.
;; ===========================================================================

(defn- cov-candidate
  "A survivor candidate (all :keep? true) named by its runtime id — no domain name."
  [name]
  {:name name :container {:name name :path "/wb" :sheet name}
   :shape :entity :keep? true :roles {:key "k"} :header [] :row-count 100})

(def ^:private eight-survivors
  (mapv cov-candidate ["c0" "c1" "c2" "c3" "c4" "c5" "c6" "c7"]))

;; Five generic competency questions (runtime strings; the code reasons on INDICES).
(def ^:private five-cqs
  ["cq-0" "cq-1" "cq-2" "cq-3" "cq-4"])

(defn- coverage-rank-fn
  "Returns a coverage MAP (the SLICE-2 shape): each survivor mapped to the CQ indices
   it serves, in a fixed relevance order = the given `cov-spec` order. `cov-spec` is
   [[name [cq-idx …]] …]."
  [cov-spec]
  (fn [_goal _survivors]
    (mapv (fn [[nm idxs]] {:name nm :serves-cqs (vec idxs) :relevance "high"}) cov-spec)))

(deftest select-containers-promotes-a-starved-facet-cq-into-selection-test
  (testing "at cap=6 the base take starves the only container serving CQ 3 (ranked
            7th), but bounded promotion over the coverage map LIFTS it into
            :selected; :promoted records it :for-cqs [3]; coverage is complete; and
            the selected count never exceeds the ceiling"
    (let [;; base c0..c5 covers CQs {0,1,2,4}; ONLY c6 (rank idx 6, beyond cap) serves CQ 3.
          cov-spec [["c0" [0]] ["c1" [1]] ["c2" [2]] ["c3" [0]]
                    ["c4" [1]] ["c5" [2 4]] ["c6" [3]] ["c7" [0]]]
          out (sel/select-containers eight-survivors
                                     {:goal "g" :cqs five-cqs :cap 6 :coverage-slack 8
                                      :rank-fn (coverage-rank-fn cov-spec)})
          names (mapv :name (:selected out))
          report (:report out)
          coverage (:cq-coverage report)]
      ;; the starved facet container is PROMOTED into the selection.
      (is (some #{"c6"} names) "the only container serving CQ 3 is promoted into :selected")
      ;; :promoted records the promotion honestly, with the facet CQ it was pulled for.
      (is (= [{:name "c6" :for-cqs [3]}] (:promoted report))
          "the promotion is surfaced with :for-cqs recording the uncovered CQ it served")
      ;; coverage is now COMPLETE — every CQ has a serving container in the selection.
      (is (true? (:complete? coverage)) "all five CQs are covered after promotion")
      (is (= [] (:uncovered coverage)) "no CQ is left uncovered")
      (is (= [0 1 2 3 4] (:covered coverage)) "every CQ index is covered")
      (is (= 5 (:total-cqs coverage)) "the CQ total is reported")
      ;; the HARD BOUND — selected never exceeds cap + slack.
      (is (<= (count names) (+ 6 8)) "selected count never exceeds cap + slack (the ceiling)")
      (is (= 7 (count names)) "base 6 + exactly one promotion for the single starved CQ"))))

(deftest select-containers-promotion-is-bounded-by-cap-plus-slack-test
  (testing "when MANY uncovered CQs are each served only by a distinct low-ranked
            container, promotion stops HARD at cap + slack; the still-uncovered CQs
            are SURFACED in :uncovered with :complete? false — never silently swallowed"
    (let [;; 8 survivors. base c0 (cap=1) covers CQ 0. CQs 1..4 are each served ONLY by
          ;; a distinct later container (c1→1, c2→2, c3→3, c4→4). slack=2 → ceiling=3 →
          ;; only TWO promotions possible; CQs 3 and 4 must remain uncovered.
          cov-spec [["c0" [0]] ["c1" [1]] ["c2" [2]] ["c3" [3]]
                    ["c4" [4]] ["c5" []] ["c6" []] ["c7" []]]
          out (sel/select-containers eight-survivors
                                     {:goal "g" :cqs five-cqs :cap 1 :coverage-slack 2
                                      :rank-fn (coverage-rank-fn cov-spec)})
          names (mapv :name (:selected out))
          report (:report out)
          coverage (:cq-coverage report)]
      ;; the HARD BOUND — selected is EXACTLY cap + slack, never more.
      (is (= (+ 1 2) (count names)) "selected count == cap + slack exactly (the ceiling)")
      (is (<= (count names) (+ 1 2)) "selected count never exceeds cap + slack")
      ;; two promotions were made (c1, c2), lifting CQs 1 and 2.
      (is (= 2 (count (:promoted report))) "exactly slack-many promotions, no more")
      ;; the CQs promotion could NOT reach are surfaced honestly — not swallowed.
      (is (false? (:complete? coverage)) "coverage is honestly INCOMPLETE, not faked")
      (is (= [3 4] (:uncovered coverage)) "the unreachable CQs are surfaced in :uncovered")
      (is (= [0 1 2] (:covered coverage)) "only the reachable CQs are marked covered"))))

(deftest select-containers-honest-truncation-surfaces-over-cap-drops-test
  (testing "with more survivors than cap and every CQ already covered by the base take,
            NOTHING is promoted, the surplus survivors are TRUNCATED, and each cut is
            surfaced in :over-cap-dropped with :reason :over-cap + its 0-based :rank"
    (let [;; base c0..c3 (cap=4) already covers all five CQs; c4..c7 are surplus.
          cov-spec [["c0" [0 1]] ["c1" [2]] ["c2" [3]] ["c3" [4]]
                    ["c4" [0]] ["c5" [1]] ["c6" [2]] ["c7" [3]]]
          out (sel/select-containers eight-survivors
                                     {:goal "g" :cqs five-cqs :cap 4 :coverage-slack 8
                                      :rank-fn (coverage-rank-fn cov-spec)})
          names (mapv :name (:selected out))
          report (:report out)
          over (:over-cap-dropped report)]
      ;; base already covers every CQ → NO promotion.
      (is (= [] (:promoted report)) "nothing is promoted — the base already covers all CQs")
      (is (true? (:complete? (:cq-coverage report))) "coverage complete from the base alone")
      ;; the cap truncates — only 4 selected, honestly flagged.
      (is (= 4 (count names)) "the cap bounds the selection to 4")
      (is (true? (:containers-truncated? report)) "truncation is honestly flagged")
      ;; every surplus survivor is surfaced with its reason + rank (no silent drop).
      (is (= #{"c4" "c5" "c6" "c7"} (set (map :name over))) "all four surplus survivors surfaced")
      (is (every? #(= :over-cap (:reason %)) over) "each cut's reason is :over-cap")
      (is (= #{4 5 6 7} (set (map :rank over))) "each cut carries its 0-based rank in the ordering")
      (is (= :entity (:shape (first over))) "the cut survivor's shape is carried for the record"))))

(deftest select-containers-reconciles-coverage-map-invented-omitted-out-of-range-test
  (testing "a coverage map is reconciled against known survivors: an INVENTED name is
            ignored, an OMITTED survivor is appended at the END with :serves-cqs [],
            and an OUT-OF-RANGE :serves-cqs index is dropped (never invents a CQ)"
    (let [survivors (mapv cov-candidate ["c0" "c1" "c2"])
          ;; c1 carries an out-of-range CQ index (9, valid range is [0,3)) + a valid 2.
          ;; "ghost" is no survivor. c2 is OMITTED entirely by the ranker.
          rank-fn (fn [_goal _survivors]
                    [{:name "c1" :serves-cqs [0 9 2] :relevance "high"}
                     {:name "ghost" :serves-cqs [1] :relevance "high"}
                     {:name "c0" :serves-cqs [1] :relevance "medium"}])
          out (sel/select-containers survivors
                                     {:goal "g" :cqs ["cq-0" "cq-1" "cq-2"] :cap 10
                                      :coverage-slack 8 :rank-fn rank-fn})
          names (mapv :name (:selected out))
          coverage (:cq-coverage (:report out))]
      ;; the invented name never appears; every real survivor is present exactly once.
      (is (not (some #{"ghost"} names)) "the invented name is ignored — no fabricated identity")
      (is (= #{"c0" "c1" "c2"} (set names)) "every survivor present exactly once")
      ;; ranker order for known names (c1, c0), then the omitted c2 appended at the END.
      (is (= ["c1" "c0" "c2"] names) "known order preserved; the omitted survivor appended last")
      ;; the out-of-range index 9 is DROPPED; only valid CQ indices remain covered.
      ;; covered = c1{0,2} ∪ c0{1} ∪ c2{} = {0,1,2}; index 9 never leaks in.
      (is (= [0 1 2] (:covered coverage)) "only valid CQ indices are covered — the out-of-range 9 dropped")
      (is (not (some #{9} (:covered coverage))) "the out-of-range index never leaks into coverage")
      (is (true? (:complete? coverage)) "the three valid CQs are fully covered"))))

(deftest select-containers-back-compat-no-cqs-is-exactly-take-cap-test
  (testing "the no-CQ / old-caller path is EXACTLY today's take-cap behavior: nil cqs
            → no promotion, selected = take cap, :cq-coverage :total-cqs 0 :complete?
            true; a flat NAME vector ranker is tolerated (each :serves-cqs []); a nil
            ranker degrades to list order — all with no coverage signal"
    ;; (a) nil cqs, coverage-map ranker present but IGNORED for promotion → pure take-cap.
    (let [cov-spec [["c0" [0]] ["c1" [1]] ["c2" [2]] ["c3" [3]]
                    ["c4" [4]] ["c5" [0]] ["c6" [1]] ["c7" [2]]]
          out (sel/select-containers eight-survivors
                                     {:goal "g" :cqs nil :cap 6
                                      :rank-fn (coverage-rank-fn cov-spec)})
          coverage (:cq-coverage (:report out))]
      (is (= 6 (count (:selected out))) "nil cqs → selected = take cap (today's behavior)")
      (is (= ["c0" "c1" "c2" "c3" "c4" "c5"] (mapv :name (:selected out)))
          "the first cap survivors in rank order — no promotion pulls a later one")
      (is (= [] (:promoted (:report out))) "no CQs → nothing promoted")
      (is (= 0 (:total-cqs coverage)) ":cq-coverage :total-cqs is 0 with no CQs")
      (is (true? (:complete? coverage)) "vacuously complete when there are no CQs"))
    ;; (b) a flat NAME-vector ranker (the OLD output) is tolerated → take-cap.
    (let [flat-rank (fn [_goal survivors] (mapv :name survivors))
          out (sel/select-containers eight-survivors
                                     {:goal "g" :cqs five-cqs :cap 3 :rank-fn flat-rank})]
      (is (= ["c0" "c1" "c2"] (mapv :name (:selected out)))
          "a flat name vector is tolerated (each :serves-cqs []) → take-cap")
      (is (= [] (:promoted (:report out))) "no coverage signal from a flat vector → no promotion"))
    ;; (c) a nil ranker degrades to list order, take-cap.
    (let [out (sel/select-containers eight-survivors
                                     {:goal "g" :cqs five-cqs :cap 3 :rank-fn nil})]
      (is (= ["c0" "c1" "c2"] (mapv :name (:selected out)))
          "a nil ranker keeps survivors in list order, take-cap"))))

;; ===========================================================================
;; SL-A3 — ROLE-AWARE budget + subordinate RIDE-ALONG. The `cap` budget applies
;; to ENTITY/VOCABULARY containers; a :subordinate rides along with a selected
;; parent (this source OR the accreted graph) WITHOUT consuming an entity slot; a
;; relevant-but-parentless subordinate is SURFACED as :orphan-subordinate; a
;; goal-irrelevant subordinate is still dropped; and the no-signal path is
;; byte-identical. Runtime names only, no domain literals; roles come from an
;; injected reference-signal, cross-source resolution from an injected
;; parent-in-graph? capability (both faked here — no live graph, no LLM).
;; ===========================================================================

(defn- role-candidate
  "A kept (`:keep? true`) survivor named by its runtime id — SL-A3 selection reads
   its ROLE from the injected reference-signal, not from the candidate itself."
  [name]
  {:name name :container {:name name :path "/wb" :sheet name}
   :shape :entity :keep? true :roles {:key "k"} :header [] :row-count 100})

(defn- name-order-rank-fn
  "A rank-fn pinning the RELEVANCE order to `names` (a flat name vector → each
   :serves-cqs []). Isolates the role-aware budget from the ranker."
  [names]
  (fn [_goal _survivors] (vec names)))

;; --- Cycle 1: CROWDING-OUT — the load-bearing invariant. cap=2, TWO subordinate
;; detail containers rank ABOVE a genuine entity container. Today's take-cap picks
;; the two subordinates and DROPS the entity (#26). Role-aware: the entity is
;; SELECTED (its slot is protected) and the subordinates RIDE ALONG. ---
(deftest select-containers-subordinate-crowding-out-protects-the-entity-test
  (testing "cap=2 with two subordinate containers ranked above one entity container:
            the entity is NOT crowded out (protected entity budget) and the two
            subordinates ride along without consuming its slot"
    (let [candidates (mapv role-candidate ["sub1" "sub2" "ent"])
          ref-signal {"sub1" {:role :subordinate :parents ["ent"]}
                      "sub2" {:role :subordinate :parents ["ent"]}
                      "ent"  {:role :referenced :parents []}}
          ;; today's take-cap (NO reference-signal) proves the crowding-out bug.
          today (sel/select-containers candidates
                                       {:goal "g" :cap 2
                                        :rank-fn (name-order-rank-fn ["sub1" "sub2" "ent"])})
          out (sel/select-containers candidates
                                     {:goal "g" :cap 2 :reference-signal ref-signal
                                      :rank-fn (name-order-rank-fn ["sub1" "sub2" "ent"])})
          names (set (map :name (:selected out)))]
      ;; RED baseline — without role-awareness the entity is crowded out at cap 2.
      (is (not (contains? (set (map :name (:selected today))) "ent"))
          "today's blind take-cap DROPS the entity (the crowding-out bug)")
      ;; GREEN — role-aware protects the entity and rides the subordinates along.
      (is (contains? names "ent") "the entity container is SELECTED, never crowded out")
      (is (= #{"sub1" "sub2" "ent"} names) "both subordinates ride along with the entity")
      (is (= 3 (count (:selected out))) "selected exceeds cap — subs did NOT consume entity slots")
      (is (nil? (get-in out [:report :orphan-subordinate]))
          "no orphan — both subordinates found their selected parent"))))

;; --- Cycle 2: RIDE-ALONG same-source — a subordinate whose parent entity is
;; selected in THIS source rides along, not counted against the cap. ---
(deftest select-containers-subordinate-rides-along-same-source-parent-test
  (testing "cap=1: a subordinate ranked first + its parent entity — the entity fills
            the (single) entity slot and the subordinate RIDES ALONG, so selected = 2"
    (let [candidates (mapv role-candidate ["sub" "ent"])
          ref-signal {"sub" {:role :subordinate :parents ["ent"]}
                      "ent" {:role :referenced :parents []}}
          out (sel/select-containers candidates
                                     {:goal "g" :cap 1 :reference-signal ref-signal
                                      :rank-fn (name-order-rank-fn ["sub" "ent"])})
          names (set (map :name (:selected out)))]
      (is (= #{"ent" "sub"} names) "the entity is selected and the subordinate rides along")
      (is (= 2 (count (:selected out))) "selected = 2 with cap 1 — the ride-along is not counted")
      (is (nil? (get-in out [:report :orphan-subordinate])) "parent selected here → no orphan"))))

;; --- Cycle 3: RIDE-ALONG cross-source — a subordinate whose parent is NOT in this
;; source but IS an existing entity in the (faked) graph rides along via the
;; injected parent-in-graph? capability. ---
(deftest select-containers-subordinate-rides-along-cross-source-parent-test
  (testing "a lone subordinate whose parent is absent from this source but present in
            the accreted graph (parent-in-graph? true) RIDES ALONG — cross-source"
    (let [candidates [(role-candidate "sub")]
          ref-signal {"sub" {:role :subordinate :parents ["ExternalEntity"]}}
          ;; the cross-source seam, faked: the parent resolves in the accreted graph.
          in-graph? #{"ExternalEntity"}
          out (sel/select-containers candidates
                                     {:goal "g" :cap 5 :reference-signal ref-signal
                                      :parent-in-graph? in-graph?
                                      :rank-fn (name-order-rank-fn ["sub"])})]
      (is (= ["sub"] (mapv :name (:selected out))) "the subordinate rides along on a graph-resolved parent")
      (is (nil? (get-in out [:report :orphan-subordinate])) "a graph-resolved parent is NOT an orphan")
      ;; and with NO graph resolver the SAME subordinate becomes an orphan (contrast).
      (let [orphaned (sel/select-containers candidates
                                            {:goal "g" :cap 5 :reference-signal ref-signal
                                             :parent-in-graph? nil
                                             :rank-fn (name-order-rank-fn ["sub"])})]
        (is (empty? (:selected orphaned)) "without the graph resolver the parent is unmet")
        (is (seq (get-in orphaned [:report :orphan-subordinate])) "→ surfaced as orphan, not ridden along")))))

;; --- Cycle 4: ORPHAN — a relevant subordinate whose parent is neither selected here
;; nor known in the graph is SURFACED (:orphan-subordinate), never silently dropped. ---
(deftest select-containers-orphan-subordinate-is-surfaced-not-dropped-test
  (testing "a relevant subordinate with no selected same-source parent and no
            graph-resolved parent is SURFACED in :orphan-subordinate with its unmet
            parent — never silently dropped, never miscounted as over-cap"
    (let [candidates [(role-candidate "sub")]
          ref-signal {"sub" {:role :subordinate :parents ["MissingParent"]}}
          out (sel/select-containers candidates
                                     {:goal "g" :cap 5 :reference-signal ref-signal
                                      :parent-in-graph? (constantly false)
                                      :rank-fn (name-order-rank-fn ["sub"])})
          orphans (get-in out [:report :orphan-subordinate])]
      (is (empty? (:selected out)) "the orphan subordinate is NOT selected")
      (is (= 1 (count orphans)) "exactly one orphan is surfaced")
      (is (= "sub" (:name (first orphans))) "the orphan carries the container name")
      (is (= ["MissingParent"] (:unmet-parents (first orphans))) "and its unmet parent")
      (is (= :orphan-subordinate (:reason (first orphans))) "with an explicit reason")
      (is (not (some #{"sub"} (map :name (get-in out [:report :over-cap-dropped]))))
          "an orphan is NOT double-counted as an over-cap drop — it has its own key"))))

;; --- Cycle 5: RELEVANCE preserved — ride-along changes budget ACCOUNTING, it does
;; not force-select every subordinate of a selected parent. A high-rank subordinate
;; rides along; a low-rank one serving no CQ is dropped for IRRELEVANCE even though
;; its parent is selected. ---
(deftest select-containers-ride-along-is-not-force-select-all-test
  (testing "with the SAME selected parent, a high-rank subordinate rides along but a
            low-rank subordinate outside the relevance window is DROPPED (surfaced as
            over-cap), never force-selected"
    (let [candidates (mapv role-candidate ["sub-hi" "ent" "sub-lo"])
          ref-signal {"sub-hi" {:role :subordinate :parents ["ent"]}
                      "sub-lo" {:role :subordinate :parents ["ent"]}
                      "ent"    {:role :referenced :parents []}}
          out (sel/select-containers candidates
                                     {:goal "g" :cap 1 :coverage-slack 0
                                      :reference-signal ref-signal
                                      :rank-fn (name-order-rank-fn ["sub-hi" "ent" "sub-lo"])})
          names (set (map :name (:selected out)))]
      (is (contains? names "ent") "the entity is selected (protected budget)")
      (is (contains? names "sub-hi") "the high-rank subordinate rides along")
      (is (not (contains? names "sub-lo"))
          "the low-rank subordinate is DROPPED for irrelevance despite its parent being selected")
      (is (some #{"sub-lo"} (map :name (get-in out [:report :over-cap-dropped])))
          "the dropped subordinate is SURFACED as over-cap, not silently swallowed")
      (is (nil? (get-in out [:report :orphan-subordinate]))
          "sub-lo is irrelevant, NOT an orphan (its parent was available)"))))

;; --- Cycle 6: no-signal path is BYTE-IDENTICAL to today's select-containers. ---
(deftest select-containers-no-reference-signal-is-byte-identical-test
  (testing "with no reference-signal (or an explicit nil), selection is EXACTLY the
            historical take-cap+coverage behavior, and the report carries NO
            :orphan-subordinate key"
    (let [cov-spec [["c0" [0]] ["c1" [1]] ["c2" [2]] ["c3" [0]]
                    ["c4" [1]] ["c5" [2 4]] ["c6" [3]] ["c7" [0]]]
          opts {:goal "g" :cqs five-cqs :cap 6 :coverage-slack 8
                :rank-fn (coverage-rank-fn cov-spec)}
          absent (sel/select-containers eight-survivors opts)
          explicit-nil (sel/select-containers eight-survivors (assoc opts :reference-signal nil))]
      ;; identical whether the key is absent or explicitly nil.
      (is (= absent explicit-nil) "reference-signal absent == explicit nil (additive)")
      ;; the historical promotion outcome is unchanged (pins byte-identity to today).
      (is (some #{"c6"} (map :name (:selected absent))) "the starved-CQ container is still promoted")
      (is (= [{:name "c6" :for-cqs [3]}] (get-in absent [:report :promoted]))
          "the promotion diagnostics are unchanged")
      (is (true? (get-in absent [:report :cq-coverage :complete?])) "coverage still complete")
      (is (= 7 (count (:selected absent))) "base 6 + one promotion — exactly today's count")
      ;; NO new report key leaks into the no-signal path.
      (is (not (contains? (:report absent) :orphan-subordinate))
          "the no-signal report has NO :orphan-subordinate key"))))
