(ns ai.obney.orc.ontology.core.container-select
  "MT-2 — survey-driven relevance rank + bounded container SELECTION. Replaces the
   blind `(take cap (list-source-containers source))` in the Extract orchestrator
   with a SELECTED, ranked container list:

     structural pre-filter (deterministic, MT-1) → LLM relevance rank (over the
     survivors) → bounded take — with an HONEST total-vs-selected report.

   This ns holds the PURE, INJECTABLE logic (no live LLM, no real source file in a
   test): the effects — sampling the source's containers and the LLM relevance rank
   — are INJECTED capabilities that DEFAULT to the real impl and are FAKED in tests.
   The deterministic pre-filter consumes MT-1's `classify-container-shape` verdict
   (do not re-derive it); the relevance rank is the central seam's delegated `:llm`
   sheet, passed in as `rank-fn`.

   Domain/format-agnostic (#12): it reaches the source ONLY through the uniform
   `container-contract` (`:list-containers` + `:sample-rows`) and reasons on
   structure + goal-relevance — it names NO domain column, entity, or table, and
   holds NO hardcoded table allow/deny list."
  (:require [ai.obney.orc.ontology.core.container-shape :as cs]))

(def default-sample-limit
  "The over-sample size handed to the container sampler. The uniform contract
   exposes NO row-count tool, so the tiny?-signal is recovered by OVER-sampling:
   ask for `limit` rows comfortably above MT-1's `tiny-row-count` (50). If FEWER
   than `limit` came back the container has exactly that many rows (a genuine tiny
   reference is caught); if `limit` came back it has >= limit rows (not tiny). The
   ~64-row sample also gives the classifier a fine distinct-ratio signal."
  64)

(def stats-ceiling
  "The maximum number of rows the EXACT-STATS pass (`exact-container-stats`) folds
   before it accepts BOUNDED evidence. The shape classifier's statistics must be
   computed over the WHOLE container, not the first 64 rows: on a SORTED sheet the
   first 64 rows of the sort key are all distinct (64/64 = 1.0 ≥ the 0.9 key
   threshold), so the sample path mis-declares an entity table keyed on a column that
   actually REPEATS across the full sheet (the 85k-row earnings-sheet graph explosion:
   one node per row). Folding the whole container sees the key repeat and the entity-key
   detection correctly fails.

   200000 covers a typical container fully (an 85k-row sheet folds whole and exactly);
   above it the verdict rests on the ceiling's rows and is FLAGGED via `:bounded-sample?`
   — never silently trusted. Chosen high enough that real-world entity/long-form sheets
   fold to exactness, low enough that a pathologically huge container can't unbound the
   one-time classify fold's heap/time."
  200000)

(def ^:private stats-window-size
  "Rows per `:stream-all` window the exact-stats fold REQUESTS. Pinned to the SMALLEST
   per-format window hard cap (sql `hard-max-rows` and csv `max-sample-rows` cap at 100
   rows/window; excel `max-rows-hard-cap` is 500). Requesting a window `<=` every format's
   cap means EVERY format returns UNIFORM `stats-window-size`-row windows in the single
   `stream-all` call — so the window-count → row-coverage arithmetic (`:max-windows`) is
   EXACT on all three formats, and the transient materialization is bounded to
   ~`stats-ceiling` rows (never 5× that from excel's larger native window)."
  100)

(def default-profile-max-rows
  "CQ-2 — the bounded PROFILING-SAMPLE budget: the number of leading rows the shape
   classifier folds as a CONTIGUOUS prefix before it switches to bounded deep-probe
   sampling. The W1a fix folded the WHOLE container up to `stats-ceiling` (200,000) —
   for a 72k-row pseo sheet that reads EVERY row via Excel POI (the O(n^2) window
   re-skip -> ~2 min, silent), the #2 cost of the pseo timeout and a 5x cost in the
   accretion.

   The shape verdict rests on the 0.9 distinct-ratio / numeric thresholds
   (`container-shape`); a few hundred rows already resolve those with margin. The
   /prototype measured this against the REAL sources (pseo Earnings/Flows, O*NET
   Occupation Data / Task Statements / Knowledge / Skills, IPEDS): the bounded verdict
   (shape + key-cols) is IDENTICAL to the all-rows verdict at every container — a
   genuine unique key (Occupation SOC, O*NET Element ID, Task) is DETECTED and a
   repeating key (long-form / bridge / pseo earnings) is REJECTED, both at 2000 rows
   with generous headroom. This is a GENERAL profiling budget, NOT tuned to any
   source's row count (pseo's sheets are 17k / 72k rows; 2000 is unrelated); it is
   runner-overridable via `:max-rows` and the `:bounded-sample?` flag always marks a
   truncated fold, never a silently-trusted one."
  2000)

(def default-sample-windows
  "CQ-2 — the number of EVENLY-SPREAD windows the bounded sampler reads across a container
   that EXCEEDS `default-profile-max-rows`. Each window is `stats-window-size` rows read at
   an offset spaced uniformly over [0, total) — offset 0, total/N, 2*total/N, ... including
   the very END — so NO single region dominates the distinct-ratio. This is what makes the
   bound STARVATION-PROOF: a key that is unique across one region (e.g. a sorted head) but
   REPEATS elsewhere is seen repeating in the spread, because the head only contributes its
   proportional 1/N share — it is not mis-declared a unique entity key (the graph-explosion
   failure the W1a all-rows fold guarded against). Even placement needs the true row-count
   (the cheap `:count-rows` contract op) and bounds the excel deep-skip cost to ~O(total *
   N/2), never the O(n^2) all-rows re-skip. 12 windows x `stats-window-size` (100) = ~1200
   sampled rows — ample to resolve the 0.9 distinct-ratio / numeric thresholds, whose
   entity/non-entity gap is wide (container-shape). Runner-overridable via `:sample-windows`."
  12)

(def default-coverage-slack
  "Bounded headroom above `cap` the CQ-coverage guarantee may PROMOTE into. Absolute
   ceiling = min(count survivors, cap + slack) — promotion adds at most `slack` extra
   per-container child ticks downstream; extract concurrency + window caps untouched, so
   the memory/time envelope is unchanged (#2/#5)."
  8)

(def default-reference-signature-cap
  "The maximum number of DISTINCT values retained per column as an EXACT value set for
   the cross-container reference signal. A column with at most this many distinct values
   keeps its complete set (exact overlap math); a column exceeding it falls back to a
   BOTTOM-k signature (a MinHash-family bottom-k sketch: the `cap` values whose hashes are
   smallest, plus the horizon hash). This is a general MEMORY bound, NOT a tuned per-corpus
   constant — retention per source is bounded to ~`cap` values × columns × containers, and
   the sketch preserves overlap estimation in bounded memory for a pathologically wide key.
   4096 holds a typical entity catalog's key exactly (an entity catalog is on the order of
   10^3 rows) while bounding a runaway column; runner-overridable via `:signature-cap`."
  4096)

(def default-reference-overlap-threshold
  "A column of container B REFERENCES container A when at/above this fraction of B's
   (distinct, non-nil) values are members of A's entity-key value set. A GENERAL statistical
   fraction in the SAME family as the shape classifier's `unique-key-threshold` (0.9) — the
   value-overlap must be near-total to read as a foreign-key reference, so partial/dirty
   overlap below it is NOT a reference (no false positive). NOT tuned to any source; the
   corpus FK overlaps are empirically ~100%, comfortably above this floor. Runner-overridable
   via `:overlap-threshold`."
  0.9)

(defn- value-hash
  "A deterministic, non-negative 64-bit hash of a value, used ONLY to select each column's
   bottom-k signature and to compare against a signature's horizon. Values are normalized
   through `str` so the hash is stable across the equal string/number renderings a
   per-format sample can present. Pure."
  ^long [v]
  (let [h (unchecked-long (hash (str v)))
        x (unchecked-multiply (bit-xor h (unsigned-bit-shift-right h 33))
                              (unchecked-long 0xff51afd7ed558ccd))
        x (bit-xor x (unsigned-bit-shift-right x 33))]
    (bit-and x 0x7fffffffffffffff)))

(defn- build-signature
  "Reduce a column's DISTINCT value set (already held by the exact-stats fold — no new scan)
   into a bounded reference signature. At most `cap` values are retained:
     - `{:complete? true  :values #{v …}}` when the set fits the cap — membership is EXACT.
     - `{:complete? false :values #{v …} :horizon <long>}` otherwise — a MinHash-family
       BOTTOM-k sketch: the `cap` values whose `value-hash` is smallest, plus `:horizon`
       (the largest retained hash). Every value of the set whose hash is `<= :horizon` is
       present in `:values`, so within that hash region membership is authoritative — the
       basis for a consistent (coordinated) overlap estimate against another signature."
  [distinct-values cap]
  (let [ds (vec distinct-values)]
    (if (<= (count ds) cap)
      {:complete? true :values (set ds)}
      (let [kept (->> ds
                      (map (fn [v] [(value-hash v) v]))
                      (sort-by first)
                      (take cap)
                      vec)]
        {:complete? false
         :values (set (map second kept))
         :horizon (first (peek kept))}))))

(defn- overlap-fraction
  "The measured fraction of CHILD's values that are members of PARENT's value set — the
   containment used to detect a foreign-key reference. Unifies the exact and sketched paths
   via a shared hash HORIZON `tau` (the region where BOTH signatures have complete
   information): both complete → exact set containment; either sketched → a consistent
   bottom-k estimate over the child's values whose hash `<= tau` (authoritative membership
   in that region). Returns 0.0 when the child has no comparable value in the shared region.
   Pure."
  ^double [child parent]
  (let [tau (cond
              (and (:complete? child) (:complete? parent)) nil
              (:complete? parent) (:horizon child)
              (:complete? child)  (:horizon parent)
              :else               (min (long (:horizon child)) (long (:horizon parent))))
        region (if (nil? tau)
                 (:values child)
                 (filter #(<= (value-hash %) (long tau)) (:values child)))
        parent-vals (:values parent)]
    (if (empty? region)
      0.0
      (/ (double (count (filter parent-vals region)))
         (double (count region))))))

(def selected-containers-schema
  "The STRUCTURED shape of the `:selected-containers` list threaded from the central
   selection seam to the Extract orchestrator. Each entry is the ORIGINAL container
   map (carrying the medium-specific `:name`/`:path`/`:sheet` addressing the
   per-container child tick needs) MERGED with MT-1's `:shape` + `:roles` tags
   (carried forward for MT-3). `{:closed false}` tolerates extra per-medium
   addressing fields while the shared fields remain concrete."
  [:vector [:map {:closed false}
            [:name {:optional true} :string]
            [:shape {:optional true} :keyword]
            [:roles {:optional true}
             [:map {:closed false}
              [:key {:optional true} :string]]]]])

;; ---------------------------------------------------------------------------
;; The INJECTED capabilities — default to the uniform container contract, faked in
;; tests. Resolved via requiring-resolve so this pure ns keeps no hard brick edge
;; to orc-service (the same discipline `list-source-containers` uses).
;; ---------------------------------------------------------------------------

(defn- container-contract-for [source]
  (let [f (requiring-resolve
           'ai.obney.orc.orc-service.core.source-tools/container-contract)]
    (try (f {:type (:type source) :format (:format source) :path (:path source)})
         (catch Throwable _ nil))))

(defn default-list-fn
  "Default `:list-fn` — enumerate the source's containers via the uniform contract's
   `:list-containers` (always `[{:name …}]`). `[]` when the source exposes none."
  [source]
  (let [cc (container-contract-for source)]
    (if (and (map? cc) (fn? (:list-containers cc)))
      (vec (try ((:list-containers cc)) (catch Throwable _ nil)))
      [])))

(defn normalize-sample-result
  "Normalize a uniform-contract `:sample-rows` RESULT to a bare vector of keyed
   row-maps (what `classify-source-containers` consumes). The real contract WRAPS
   its rows: the excel/sql/csv `:sample-rows` return `{:rows [{col val} …]
   :row-count N …}` (excel also carries `:header`), NOT a bare vector — so unwrap
   `:rows` when the result is that wrapper map, accept a bare sequential as-is, and
   keep only the map rows. A `{:error …}` marker (no `:rows`) or a nil result → `[]`
   (surfaced downstream as an unreadable → dropped container, #5). Pure + total."
  [res]
  (let [rows (cond
               (map? res)        (:rows res)   ; the real {:rows … :row-count …} wrapper
               (sequential? res) res           ; already a bare vector of row-maps
               :else             nil)]
    (vec (filter map? rows))))

(defn default-sample-fn
  "Default `:sample-fn` — over-sample ONE container's rows via the uniform contract's
   `:sample-rows`, NORMALIZED (`normalize-sample-result`) to the bare vector of keyed
   row-maps `classify-source-containers` consumes. `[]` when the source exposes no
   contract or the read throws."
  [source container opts]
  (let [cc (container-contract-for source)]
    (if (and (map? cc) (fn? (:sample-rows cc)))
      (normalize-sample-result (try ((:sample-rows cc) container opts)
                                    (catch Throwable _ nil)))
      [])))

(defn default-stream-fn
  "Default `:stream-fn` — page ONE container's FULL rows via the uniform contract's
   `:stream-all` (`(container opts)` → a vector of per-format WINDOW maps, each with the
   window's row-maps under `:rows` + `:next-offset`/`:exhausted?`; `opts` carries
   `:offset`/`:max-windows`/`:window`). `[]` when the source exposes no contract or the
   read throws. The exact-stats fold DISCARDS each window after folding, so heap stays
   bounded regardless of container size."
  [source container opts]
  (let [cc (container-contract-for source)]
    (if (and (map? cc) (fn? (:stream-all cc)))
      (let [ws (try ((:stream-all cc) container opts) (catch Throwable _ nil))]
        (if (sequential? ws) (vec ws) []))
      [])))

(defn default-count-fn
  "Default `:count-fn` — the cheap TRUE row-count of ONE container via the uniform
   contract's `:count-rows` (a COUNT(*) for sql, a line-count for csv, a <row>-element
   count for excel — no data load). Returns the container's total row cardinality as a
   long, or nil when the source exposes no count op or the count throws (the sampler
   falls back to a bounded contiguous read). This is the count the bounded shape sampler
   needs to place an evenly-spread, starvation-proof stratified sample AND to report an
   honest cardinality (`:row-count`) to the cross-container reference signal."
  [source container]
  (let [cc (container-contract-for source)]
    (when (and (map? cc) (fn? (:count-rows cc)))
      (let [res (try ((:count-rows cc) container) (catch Throwable _ nil))
            n   (cond (map? res) (:row-count res)
                      (number? res) res
                      :else nil)]
        (when (number? n) (long n))))))

(defn- window-rows
  "The keyed row-maps for ONE `:stream-all` window: rows under `:rows` (csv/sql/excel);
   a bare-vector window passes through; anything else → []. Mirrors rlm-discovery's
   `normalize-window-rows`."
  [window]
  (cond
    (map? window)        (vec (or (:rows window) []))
    (sequential? window) (vec window)
    :else                []))

(defn- finalize-exact-stats
  "Turn the fold accumulators into the `column-stats` output shape (byte-identical
   fields) + the sampler metadata. `header` is the distinct column keys in first-seen
   order; `acc` is `col -> {:distinct #{v…} :numeric n :nonnil n}`; `sample-size` is the
   number of rows actually FOLDED (the distinct-ratio denominator, matching `column-stats`'
   sample size); `row-count` is the container's reported cardinality (the TRUE total when a
   count is available — the honest cardinality the reference signal reads — else the folded
   count); `bounded?` flags a sampled (not whole-container) fold."
  [header acc sample-size row-count bounded?]
  (let [n (max 1 sample-size)]
    {:stats (mapv (fn [h]
                    (let [{:keys [distinct numeric nonnil]} (get acc h)]
                      {:col h
                       :distinct-ratio (/ (count distinct) (double n))
                       :numeric-frac (if (pos? (long nonnil))
                                       (/ numeric (double nonnil))
                                       0.0)}))
                  header)
     :header (vec header)
     :row-count row-count
     :bounded-sample? bounded?}))

(defn- fold-column-stats
  "Fold a row seq into `{:header [col …] :acc {col {:distinct #{v…} :numeric n :nonnil n}}}`
   — the per-column distinct set + numeric/nonnil tallies `finalize-exact-stats` turns into
   the `column-stats` output shape. Header is the distinct column keys in first-seen order."
  [rows]
  (reduce
   (fn [st row]
     (reduce
      (fn [st [k v]]
        (let [st (if (contains? (:acc st) k)
                   st
                   (-> st
                       (update :header conj k)
                       (assoc-in [:acc k] {:distinct #{} :numeric 0 :nonnil 0})))]
          (if (nil? v)
            st
            (cond-> (-> st
                        (update-in [:acc k :distinct] conj v)
                        (update-in [:acc k :nonnil] inc))
              (cs/numeric-like? v) (update-in [:acc k :numeric] inc)))))
      st row))
   {:header [] :acc {}}
   rows))

(defn- read-window-rows
  "Read ONE `:stream-all` window of `window-size` rows at `offset` via `stream-fn`, returned
   as the bare row-maps. `[]` on any read failure."
  [stream-fn source container window-size offset]
  (let [ws (try (stream-fn source container {:window window-size :max-windows 1 :offset offset})
                (catch Throwable _ nil))]
    (into [] (mapcat window-rows) (if (sequential? ws) ws []))))

(defn exact-container-stats
  "Fold a BOUNDED, STARVATION-PROOF profiling sample of a container into per-column
   statistics — the SAME `{:col :distinct-ratio :numeric-frac}` shape
   `container-shape/column-stats` produces. This is the W1a fix made BOUNDED (CQ-2): the
   W1a fold read EVERY row up to `stats-ceiling` (200,000) — for a 72k-row pseo sheet that
   is every row via Excel POI (the O(n^2) window re-skip, ~2 min, silent), the #2 cost of
   the pseo timeout. CQ-2 folds a bounded sample that resolves the SAME shape verdict
   (shape + key-cols) at a small fraction of the cost, PROVEN identical to the all-rows
   verdict on the real pseo / O*NET / IPEDS sources.

   The container's TRUE row-count is read first via `count-fn` (the cheap `:count-rows`
   contract op — COUNT(*) / line-count / <row>-count, no data load), then:

   1. SMALL container (`total <= max-rows`, or `count-fn` unavailable) — read a CONTIGUOUS
      prefix of up to `max-rows` rows in ONE `stream-fn` call and fold ALL of it. This is
      byte-identical to the old whole-container fold for a container that fits the budget;
      `:bounded-sample?` is false (`:row-count` is the exact folded/true count). When the
      count is unavailable AND the surprise container overflows the prefix, the fold is
      truncated to `max-rows` and `:bounded-sample?` is true (a graceful degrade).

   2. LARGE container (`total > max-rows`) — an EVENLY-SPREAD stratified sample: `sample-
      windows` windows of `stats-window-size` rows each, read at offsets spaced uniformly
      over [0, total) (including the very END). This is what makes the bound STARVATION-
      PROOF: a key that is unique across one region (a sorted head) but REPEATS elsewhere
      contributes only its proportional 1/N share, so the repeat is SEEN and the entity-key
      detection correctly fails (the graph-explosion the W1a all-rows fold guarded against).
      `:distinct-ratio` is over the SAMPLED rows; `:row-count` is the TRUE `total` (the
      honest cardinality the reference signal reads); `:bounded-sample?` is true. Windows
      step by `:offset` only — never the excel-only `:next-offset`/`:exhausted?` cursor
      keys — so no format double-counts.

   `stream-fn` / `count-fn` are injected (defaults `default-stream-fn` / `default-count-fn`);
   `max-rows` defaults to `default-profile-max-rows` (`:ceiling` is honored as an alias);
   `sample-windows` defaults to `default-sample-windows`. Heap stays bounded to the sampled
   transient rows + the per-column distinct SETS.

   Returns `{:stats [{:col :distinct-ratio :numeric-frac} …] :header [col …]
   :row-count <true-total-or-folded> :bounded-sample? boolean}`. Pure + total given pure
   injected `stream-fn`/`count-fn`."
  [source container {:keys [stream-fn count-fn ceiling window capture-signatures? signature-cap
                            max-rows sample-windows]}]
  (let [stream-fn    (or stream-fn default-stream-fn)
        count-fn     (or count-fn default-count-fn)
        max-rows     (long (or max-rows ceiling default-profile-max-rows))
        n-windows    (max 1 (long (or sample-windows default-sample-windows)))
        ;; pin the requested window to the universal-min per-format cap so EVERY format
        ;; returns uniform windows (a caller may request SMALLER, never larger — a larger
        ;; request would be clamped by csv/sql to 100 and break the coverage arithmetic).
        window-size  (min (long (or window stats-window-size)) stats-window-size)
        total        (let [t (try (count-fn source container) (catch Throwable _ nil))]
                       (when (and (number? t) (pos? (long t))) (long t)))
        [folded sample-size row-count bounded?]
        (if (or (nil? total) (<= (long total) max-rows))
          ;; SMALL / count-unavailable — CONTIGUOUS exact fold of up to max-rows rows in one
          ;; call (fetch one row beyond the budget so an overflow is detectable). We fold
          ;; EVERY row here, so `:row-count` is the EXACT folded data-row count — byte-
          ;; identical to the old whole-container fold, preserving the `tiny?` (<=50) boundary
          ;; and every downstream cardinality for a small container (NOT the count-op's total,
          ;; which for excel includes header/title rows).
          (let [prefix-windows (long (Math/ceil (/ (double (inc max-rows)) window-size)))
                ws   (try (stream-fn source container {:window window-size
                                                       :max-windows prefix-windows})
                          (catch Throwable _ nil))
                rows (into [] (mapcat window-rows) (if (sequential? ws) ws []))
                n    (count rows)
                over? (> n max-rows)                     ; count unknown AND container > budget
                kept (if over? (subvec rows 0 max-rows) rows)
                ksize (count kept)]
            [kept ksize ksize (boolean over?)])
          ;; LARGE — EVENLY-SPREAD stratified sample; :row-count is the TRUE total.
          (let [span    (max 0 (- (long total) window-size))
                offsets (distinct
                         (map (fn [i] (long (Math/floor (* (/ (double i) (double (max 1 (dec n-windows))))
                                                           (double span)))))
                              (range n-windows)))
                rows    (into [] (mapcat #(read-window-rows stream-fn source container
                                                            window-size %))
                              offsets)]
            [rows (count rows) (long total) true]))
        {:keys [header acc]} (fold-column-stats folded)
        base (finalize-exact-stats header acc sample-size row-count bounded?)]
    ;; SL-A1 — OPT-IN capture of each column's bounded reference SIGNATURE, built from the
    ;; distinct sets the fold ALREADY holds (no second pass over the container's rows). Off by
    ;; default so the exact-stats output shape is byte-identical for existing callers/tests;
    ;; the classify pass turns it on to feed the cross-container reference signal.
    (if capture-signatures?
      (let [cap (long (or signature-cap default-reference-signature-cap))]
        (assoc base :signatures
               (into {} (map (fn [h] [h (build-signature (get-in acc [h :distinct]) cap)]))
                     header)))
      base)))

;; ---------------------------------------------------------------------------
;; TRACER 1 — classify EVERY container structurally (MT-1), via the injected stream
;; ---------------------------------------------------------------------------

(defn classify-source-containers
  "Structurally classify every container in `source` (MT-1), via the INJECTED
   stream. `list-fn`/`stream-fn` default to the uniform container contract; tests inject
   fakes. For each container: fold the WHOLE container's rows (bounded by `stats-ceiling`)
   into EXACT per-column statistics via `exact-container-stats`, then classify from those
   exact stats via `container-shape/classify-from-stats`, and carry its
   `:shape`/`:keep?`/`:roles` forward alongside the ORIGINAL container map. Classifying
   from the whole container (not a 64-row sample) means a SORTED sheet's repeating key is
   SEEN repeating, so it is no longer mis-declared an entity (the W1a fix).

   Returns `[{:name :container :shape :keep? :roles :header :row-count :bounded-sample?
   :stats} …]` (one per container, in list order). A container whose stream is
   empty/unreadable is tagged `:unreadable` + `:keep? false` (structural noise, dropped)
   — surfaced honestly, never silently swallowed (#5). Pure + total given a pure injected
   `stream-fn`."
  [source {:keys [list-fn stream-fn count-fn signature-cap max-rows sample-windows window]}]
  (let [list-fn (or list-fn default-list-fn)
        stream-fn (or stream-fn default-stream-fn)
        containers (vec (list-fn source))]
    (mapv
     (fn [container]
       (let [{:keys [stats header row-count bounded-sample? signatures]}
             (try (exact-container-stats source container
                                         {:stream-fn stream-fn
                                          :count-fn count-fn
                                          :capture-signatures? true
                                          :signature-cap signature-cap
                                          :max-rows max-rows
                                          :sample-windows sample-windows
                                          :window window})
                  (catch Throwable _ nil))]
         (if (and stats (pos? (long (or row-count 0))))
           (let [verdict (cs/classify-from-stats {:stats stats :row-count row-count})]
             {:name (:name container)
              :container container
              :shape (:shape verdict)
              :keep? (:keep? verdict)
              :roles (:roles verdict)
              :header header
              :row-count row-count
              :bounded-sample? bounded-sample?
              :stats stats
              ;; SL-A1 — the per-column bounded reference signatures (col -> signature),
              ;; captured on the SAME fold; consumed by `reference-signal` at the seam.
              :signatures signatures})
           {:name (:name container)
            :container container
            :shape :unreadable
            :keep? false
            :roles nil
            :header []
            :row-count 0
            :bounded-sample? false
            :stats []
            :signatures {}})))
     containers)))

;; ---------------------------------------------------------------------------
;; SL-A1 — the REFERENCE SIGNAL: a deterministic, domain-agnostic, CROSS-container
;; extension of the single-container shape verdict. It measures which containers'
;; rows REFERENCE another container's entity (a foreign-key value-overlap), and
;; derives a per-container ROLE + measured hints. Pure over the source's classified
;; candidates — NO live LLM, NO whole-graph read, NO new scan over container rows
;; (it rides the signatures the classify fold already captured).
;; ---------------------------------------------------------------------------

(defn- key-distinct-ratio
  "The distinct-ratio of CANDIDATE's NOMINAL entity-key column (`:roles :key`); nil when it
   has no key column. Reported as the cardinality half of the signal (HOW entity-like the
   nominal key is)."
  [candidate]
  (let [key-col (get-in candidate [:roles :key])]
    (some #(when (= key-col (:col %)) (:distinct-ratio %)) (:stats candidate))))

(defn- entity-key-anchors
  "Every ENTITY-KEY-like column of CANDIDATE — each a potential reference TARGET. A
   container's identity, and the target of a foreign key, can be ANY unique non-numeric
   column, not only the classifier's nominal `:roles :key` (a catalog often carries several
   unique columns — a code AND a title — and details reference whichever is the shared
   identifier). A column qualifies by the SAME test the shape classifier uses for a key:
   distinct-ratio >= `unique-key-threshold` and numeric-frac < `numeric-threshold`
   (non-numeric — a numeric near-unique column is a measure, not an identifier), and it must
   have a captured signature. Returns a vector of
   `{:container <name> :col <col> :key-sig <sig> :card <distinct-count> :primary? <bool>}`;
   `:card` = distinct-ratio × row-count (the cardinality that directs a shared key-space);
   `:primary?` marks the container's nominal `:roles :key` (a tie-breaker only)."
  [candidate]
  (let [n (or (:row-count candidate) 0)
        sigs (:signatures candidate)
        primary-col (get-in candidate [:roles :key])]
    (vec (for [{:keys [col distinct-ratio numeric-frac]} (:stats candidate)
               :when (and (>= (double distinct-ratio) cs/unique-key-threshold)
                          (< (double numeric-frac) cs/numeric-threshold)
                          (get sigs col))]
           {:container (:name candidate) :col col :key-sig (get sigs col)
            :card (long (Math/round (* (double distinct-ratio) (double n))))
            :primary? (= col primary-col)}))))

(def default-numeric-fk-min-distinct
  "SL-B7 — the SMALL-CATEGORICAL ceiling below which a numeric column's values are an
   ENUMERATION / flag / lookup, not a surrogate-key foreign key. A repeating numeric column
   with only a HANDFUL of distinct values (a status flag, a 1/2 category, a control code)
   will coincidentally fall inside another column's numeric range — a DENSE small-integer
   containment that is a statistical accident, not a reference. A genuine surrogate FK
   exercises MANY distinct keys (institutions, CIP codes — hundreds to thousands). This is
   the SAME order as `container-shape`'s lookup-dictionary boundary (a container at/below a
   few-dozen rows is a lookup, not an entity set) — a general corpus notion, not a
   per-source constant. Runner-overridable via `:numeric-fk-min-distinct`."
  50)

(defn- distinct-count
  "The estimated DISTINCT-value count of a candidate's column `col`: its sampled
   `:distinct-ratio` x the container's folded `:row-count` (the same product
   `entity-key-anchors` uses for `:card`). 0 when absent. Pure."
  [candidate col]
  (let [n (or (:row-count candidate) 0)
        dr (some #(when (= col (:col %)) (:distinct-ratio %)) (:stats candidate))]
    (long (Math/round (* (double (or dr 0)) (double n))))))

(defn- numeric-key-anchors
  "SL-B7 — the NUMERIC surrogate-key anchors `entity-key-anchors` deliberately excludes,
   admitted ONLY under FK-shape proof. A real relational source (IPEDS, any SQL export)
   keys its entities on NUMERIC ids (UNITID, CIPCODE); a fact table's foreign keys into
   those dimensions are themselves numeric. `entity-key-anchors` drops every numeric
   near-unique column (`numeric-frac >= numeric-threshold`) on the heuristic \"a numeric
   near-unique column is a MEASURE, not an identifier\" — correct for a lone measurements
   sheet, but it makes a numeric-keyed dimension an invisible reference TARGET, so the fact
   table looks :standalone and the subordination grain-floor never runs on it.

   A numeric near-unique column of container `P` (its `:card` distinct values) is admitted
   as an anchor ONLY when some OTHER container has a REPEATING (non-near-unique) column that
   is a genuine foreign key into it — the fact→dimension FK shape (the FK REPEATS at the fact
   table, one dimension row per key). To separate a REAL numeric identifier from the dense
   small-integer coincidences a blanket admission causes (a status flag / count column whose
   handful of values happen to fall inside a small numeric ordinal — the live-ipeds
   `MAJORNUM→FileNumber`, `PDOCRS→FileNumber` false positives), the FK column must:
     (1) be a high-fraction (>= `threshold`) subset of the anchor's values (real containment);
     (2) have MORE than `default-numeric-fk-min-distinct` distinct values — a genuine
         surrogate FK exercises many keys, a categorical/flag does not (G2); AND
     (3) have a distinct count NOT EXCEEDING the anchor's `:card` — a TRUE subset cannot be
         larger than its superset, so a child with more distinct values than the anchor is a
         dense-range / sketch-estimate coincidence, never a real FK (G1).
   That FK-shape evidence also excludes a coincidentally-near-unique numeric MEASURE (nothing
   repeating references a measure). Same anchor shape `entity-key-anchors` returns, plus
   `:numeric? true` so the key-space canonical selection can prefer a NAMED entity over a
   numeric-only flags/index file. Pure + total."
  [cands threshold]
  (let [;; every near-unique NUMERIC column across all containers is a CANDIDATE target.
        numeric-candidates (for [c cands
                                 {:keys [col distinct-ratio numeric-frac]} (:stats c)
                                 :when (and (>= (double distinct-ratio) cs/unique-key-threshold)
                                            (>= (double numeric-frac) cs/numeric-threshold)
                                            (get (:signatures c) col))]
                             {:container (:name c) :col col :key-sig (get (:signatures c) col)
                              :card (long (Math/round (* (double distinct-ratio)
                                                         (double (or (:row-count c) 0)))))
                              :primary? (= col (get-in c [:roles :key]))
                              :numeric? true})
        ;; the REPEATING numeric columns (the fact-table FK shape: below the unique-key
        ;; threshold, so many rows per value) that are NOT a small categorical/flag (G2 —
        ;; > the small-categorical ceiling). Restricted to numeric — an FK into a numeric key
        ;; is itself numeric — which also bounds the cross-product below.
        repeating-cols (for [c cands
                             {:keys [col distinct-ratio numeric-frac]} (:stats c)
                             :when (and (< (double distinct-ratio) cs/unique-key-threshold)
                                        (>= (double numeric-frac) cs/numeric-threshold)
                                        (> (distinct-count c col) default-numeric-fk-min-distinct)
                                        (get (:signatures c) col))]
                         {:container (:name c) :sig (get (:signatures c) col)
                          :distinct (distinct-count c col)})]
    (vec (filter (fn [a]
                   (some (fn [rc]
                           (and (not= (:container rc) (:container a))
                                (<= (long (:distinct rc)) (long (:card a)))          ; G1 — true-subset size
                                (>= (overlap-fraction (:sig rc) (:key-sig a)) (double threshold))))
                         repeating-cols))
                 numeric-candidates))))

(defn- mutual-anchor-overlap?
  "Do two entity-key ANCHORS occupy the SAME value space? True iff each anchor's values are
   a high-fraction (>= `threshold`) subset of the other's — the symmetric-overlap signature
   of two columns keyed on the same identifier set (as opposed to one being a genuine
   subset-detail of the other, which is an asymmetric, directional reference)."
  [a b threshold]
  (and (>= (overlap-fraction (:key-sig a) (:key-sig b)) (double threshold))
       (>= (overlap-fraction (:key-sig b) (:key-sig a)) (double threshold))))

(defn- cluster-anchor-spaces
  "Cluster entity-key ANCHORS (keyed by `[container col]`) into KEY-SPACES by MUTUAL overlap
   (transitive: A~B, B~C ⇒ one space). The CANONICAL anchor of a space is chosen by, in
   order: largest cardinality (the more-complete catalog is the entity); then (SL-B7) a
   container that is a NAMED ENTITY — one carrying a non-numeric identity column, in
   `named-entity-containers` — over a numeric-only flags/index file (so the institution
   DIRECTORY wins the shared UNITID space over an equal-cardinality FLAGS file, rather than
   losing an arbitrary name tiebreak); then a nominal primary key over an incidental unique
   column (a foreign key that is coincidentally unique never outranks the real key it points
   at); then the smallest `[container col]` (deterministic — a genuine equal-cardinality tie
   resolves to one direction, never a spurious bidirectional subordinate pair). Returns
   `{[container col] -> {:members #{keys} :canonical [container col]}}`."
  [anchors threshold named-entity-containers]
  (let [named? (set named-entity-containers)
        by-key (into {} (map (fn [a] [[(:container a) (:col a)] a])) anchors)
        keys*  (mapv (fn [a] [(:container a) (:col a)]) anchors)
        adj    (into {} (for [a anchors]
                          [[(:container a) (:col a)]
                           (set (for [b anchors
                                      :let [ak [(:container a) (:col a)]
                                            bk [(:container b) (:col b)]]
                                      :when (and (not= ak bk)
                                                 (mutual-anchor-overlap? a b threshold))]
                                  bk))]))
        comps  (loop [remaining (set keys*) comps []]
                 (if (empty? remaining)
                   comps
                   (let [start (first remaining)
                         comp  (loop [stack [start] seen #{}]
                                 (if (empty? stack)
                                   seen
                                   (let [x (peek stack)]
                                     (if (seen x)
                                       (recur (pop stack) seen)
                                       (recur (into (pop stack) (get adj x)) (conj seen x))))))]
                     (recur (reduce disj remaining comp) (conj comps comp)))))]
    (into {}
          (for [comp comps
                :let [canonical (first (sort-by
                                        (fn [ak] (let [a (get by-key ak)]
                                                   [(- (long (:card a)))
                                                    (if (named? (:container a)) 0 1)
                                                    (if (:primary? a) 0 1)
                                                    (mapv str ak)]))
                                        (vec comp)))]
                ak comp]
            [ak {:members comp :canonical canonical}]))))

(defn- has-measures?
  "Does CANDIDATE carry >= 1 numeric MEASURE column? Reuses the shape classifier's
   `numeric-threshold` — the identical notion the wide-stats/long-form verdicts use."
  [candidate]
  (boolean (some #(>= (double (:numeric-frac %)) cs/numeric-threshold) (:stats candidate))))

(defn- outgoing-references
  "The outgoing foreign-key references of CHILD, one per referenced KEY-SPACE, each pointing
   at that space's CANONICAL container: `{:via <child col> :to <canonical parent> :fraction
   <f>}`. For each CHILD column whose values are a high-fraction subset (>= `threshold`) of
   some OTHER container's entity-key anchor, a reference is recorded — EXCEPT when the CHILD
   column is itself an anchor in the SAME key-space AND CHILD is that space's canonical (the
   larger catalog is the entity, never subordinate to a smaller same-space key). Hits into
   one key-space collapse to a single reference (strongest fraction); `:to` is always the
   canonical container, so `fk-arity` (distinct `:to`) counts distinct referenced entities.

   SL-B7 — an edge into a NUMERIC anchor (`:numeric? a`) additionally requires the CHILD
   column to be a SIGNIFICANT foreign key, not a dense small-integer coincidence: the child
   must have MORE than `default-numeric-fk-min-distinct` distinct values (G2 — a status
   flag / 1-2 category is not an FK) AND a distinct count NOT EXCEEDING the anchor's `:card`
   (G1 — a true subset cannot be larger than its superset). This is what stops a fact's
   `MAJORNUM`/`PDOCRS`/flag columns from spuriously referencing a small numeric metadata
   ordinal they happen to fall inside. Edges into NON-numeric anchors are unguarded
   (string tokens do not coincidentally contain) — behavior-preserving."
  [child anchors anchor-key-set spaces threshold]
  (let [child-name (:name child)
        child-sigs (:signatures child)
        child-distinct (into {} (map (fn [{:keys [col]}] [col (distinct-count child col)])
                                     (:stats child)))]
    (->> (for [[col sig] child-sigs
               a anchors
               :when (and sig (not= (:container a) child-name))
               ;; SL-B7 — numeric-anchor edges must be a SIGNIFICANT FK (G1 + G2); numeric
               ;; here means a numeric surrogate-key anchor (never a coincidental low-card hit).
               :when (or (not (:numeric? a))
                         (let [d (long (or (get child-distinct col) 0))]
                           (and (> d default-numeric-fk-min-distinct)
                                (<= d (long (:card a))))))
               :let [f (overlap-fraction sig (:key-sig a))]
               :when (>= f (double threshold))
               :let [ak         [(:container a) (:col a)]
                     space      (get spaces ak)
                     canon      (:canonical space)
                     canon-ctr  (first canon)
                     c-ak       [child-name col]
                     ;; is CHILD's overlapping column itself an anchor sharing THIS space?
                     c-in-space? (and (contains? anchor-key-set c-ak)
                                      (contains? (:members space) c-ak))]
               ;; shared key-space via CHILD's own key: only when CHILD is not the canonical.
               :when (if c-in-space? (not= canon-ctr child-name) true)]
           {:via col :to canon-ctr :fraction f})
         ;; collapse to ONE reference per target KEY-SPACE (its canonical container).
         (group-by :to)
         (vals)
         (map (fn [hits] (apply max-key :fraction hits)))
         (sort-by (juxt :to :via))
         vec)))

(defn reference-signal
  "Compute the deterministic REFERENCE SIGNAL for a source's classified container
   `candidates` (as `classify-source-containers` produces — each carrying `:roles`,
   `:row-count`, `:stats`, and the bounded per-column `:signatures`). Pure + total: names
   no domain field, reads no store, opens no container (it rides the signatures the classify
   fold already captured). `overlap-threshold` / the general default is documented on
   `default-reference-overlap-threshold`.

   Returns a MAP `container-name -> signal`, where each signal is:

     {:cardinality   {:row-count <n> :key-distinct-ratio <r|nil>}
      :references     [{:via <this container's col> :to <parent name> :fraction <f>} …]
      :referenced-by  [<name of a container that references THIS one> …]
      :has-measures?  <boolean>          ;; >= 1 numeric measure column
      :role           :subordinate | :referenced | :standalone
      :parents        [<canonical parent name> …]  ;; distinct :to of :references (subordinate only)
      :hints          {:fk-arity <count of distinct KEY-SPACES referenced>
                       :has-measures? <boolean>}}

   Each `:references` entry points at the referenced KEY-SPACE's CANONICAL (largest) parent,
   and references into one identifier space are collapsed to one — so `:fk-arity` counts
   distinct key-spaces (a container keyed on the same space as two catalogs contributes one
   FK, not two; a container spanning two independent spaces contributes two). DIRECTION on a
   shared key-space is cardinality-directed: the larger catalog is the canonical entity and
   is never subordinate to a smaller same-space one (a tie breaks to the smallest name,
   deterministically — never a spurious bidirectional subordinate pair).

   ROLE is derived from the MEASURED facts only (never from names or volume):
     - references >= 1 other container          -> :subordinate (its rows reference a parent
                                                    entity; A2 decides the treatment/grain);
     - references none but referenced-by >= 1    -> :referenced (an entity or vocabulary other
                                                    containers point at — the entity/vocabulary
                                                    split is A2's call, NOT decided here);
     - references none and referenced-by none    -> :standalone.
   `:hints` carries the measured facts A2 turns into a treatment proposal — it emits NO
   treatment here."
  ([candidates] (reference-signal candidates nil))
  ([candidates {:keys [overlap-threshold]}]
   (let [threshold (double (or overlap-threshold default-reference-overlap-threshold))
         cands (vec candidates)
         ;; every entity-key-like column across all containers is a potential reference
         ;; TARGET (ANCHOR) — a container's identity can be any unique non-numeric column,
         ;; PLUS (SL-B7) a numeric surrogate key proven by an FK-shaped repeating reference
         ;; (so a numeric-keyed dimension is a visible reference target, not invisible).
         non-numeric-anchors (vec (mapcat entity-key-anchors cands))
         anchors (into non-numeric-anchors (numeric-key-anchors cands threshold))
         anchor-key-set (set (map (fn [a] [(:container a) (:col a)]) anchors))
         ;; SL-B7 — the NAMED-ENTITY containers: those carrying >= 1 NON-numeric identity
         ;; anchor (a real name/label). A shared NUMERIC key-space prefers such a container as
         ;; its canonical over a numeric-only flags/index file (so the institution directory,
         ;; not an equal-cardinality FLAGS file, is the referenced entity).
         named-entity-containers (set (map :container non-numeric-anchors))
         ;; cluster anchors into KEY-SPACES (mutual-overlap identifier spaces): the canonical
         ;; per space is the largest catalog, so references collapse per space and direction
         ;; is cardinality-directed (the bigger key is the entity, never the smaller one).
         spaces (cluster-anchor-spaces anchors threshold named-entity-containers)
         ;; outgoing references per container (measured value-overlap into a parent anchor).
         refs-by-name (into {} (map (fn [c] [(:name c)
                                             (outgoing-references c anchors anchor-key-set
                                                                  spaces threshold)])
                                    cands))
         ;; invert to referenced-by: parent name -> [child names] (list order, de-duped).
         referenced-by (reduce (fn [m [child refs]]
                                 (reduce (fn [m {:keys [to]}]
                                           (update m to (fnil conj []) child))
                                         m refs))
                               {} refs-by-name)]
     (into {}
           (map (fn [c]
                  (let [nm (:name c)
                        refs (get refs-by-name nm [])
                        rby (vec (distinct (get referenced-by nm [])))
                        parents-of (vec (distinct (map :to refs)))
                        measures? (has-measures? c)
                        role (cond
                               (seq refs) :subordinate
                               (seq rby)  :referenced
                               :else      :standalone)]
                    [nm (cond-> {:cardinality {:row-count (:row-count c)
                                               :key-distinct-ratio (key-distinct-ratio c)}
                                 :references refs
                                 :referenced-by rby
                                 :has-measures? measures?
                                 :role role
                                 :hints {:fk-arity (count parents-of)
                                         :has-measures? measures?}}
                          (seq parents-of) (assoc :parents parents-of))])))
           cands))))

;; ---------------------------------------------------------------------------
;; TRACER 2/3 — select: structural PRE-FILTER → relevance RANK (reconciled) → BOUND
;; ---------------------------------------------------------------------------

(defn- selected-entry
  "The threaded `:selected-containers` entry for a survivor candidate: the ORIGINAL
   container map (medium-specific `:name`/`:path`/`:sheet` addressing) MERGED with
   MT-1's `:shape` + `:roles` tags (carried forward for MT-3). SL-A1 — also carries
   forward the per-container CARDINALITY evidence (`:row-count` / `:stats` / `:header`)
   the classify pass computed but this projection previously DROPPED, so downstream
   (the reference signal, and A2's Model inputs) can read it from a selected container.
   Additive: existing consumers read the same keys as before."
  [c]
  (merge (:container c)
         {:name (:name c) :shape (:shape c) :roles (:roles c)
          :row-count (:row-count c) :stats (:stats c) :header (:header c)}))

(defn- coerce-rank-entry
  "Normalize ONE ranker output element into a `{:name :serves-cqs}` coverage entry,
   tolerating BOTH ranker output shapes: the SLICE-2 coverage MAP element
   `{:name … :serves-cqs [<int> …] …}`, and the OLD flat NAME element (a bare
   string/keyword survivor name) → `{:name <name> :serves-cqs []}`. Nothing is
   invented — `:serves-cqs` defaults empty (no coverage signal)."
  [x]
  (if (map? x)
    {:name (:name x) :serves-cqs (or (:serves-cqs x) [])}
    {:name x :serves-cqs []}))

;; ---------------------------------------------------------------------------
;; SL-A3 — ROLE-AWARE budget + subordinate RIDE-ALONG. The count budget (`cap`)
;; is an ENTITY/VOCABULARY budget (`:referenced`/`:standalone` containers, and
;; every container when no reference-signal is threaded — the byte-identical
;; back-compat path). A `:subordinate` container does NOT consume an entity slot:
;; it RIDES ALONG with a selected parent entity — in THIS source's selected set,
;; OR resolvable as an existing entity in the accreted graph via the injected
;; `parent-in-graph?` capability (the CROSS-SOURCE seam; faked in tests). A
;; subordinate that is still goal-RELEVANT but whose parent is neither selected
;; here nor known in the graph is SURFACED as `:orphan-subordinate` (never a
;; silent drop, #5); a goal-IRRELEVANT subordinate is dropped by the SAME
;; relevance/CQ gate as any container (ride-along changes budget ACCOUNTING, it
;; does not force-select every subordinate of a selected parent).
;; ---------------------------------------------------------------------------

(defn- select-window
  "The BASE-TAKE + bounded CQ-coverage PROMOTION over an ordered `pool` of
   `{:name :serves-cqs}` entries. Extracted VERBATIM from the historical inline
   selection logic so it can run over the full survivor pool (the relevance/CQ
   gate) OR the entity-only pool (the protected entity budget) — identical math
   either way. Returns `{:selected [<entry> …] :promoted [{:name :for-cqs} …]}`.
   `base = take cap pool`; `ceiling = min(count pool, cap + slack)`; each
   still-uncovered CQ (index order) promotes the highest-ranked unselected pool
   entry serving it, HARD-bounded at `ceiling`. `cap` nil → whole pool, no bound."
  [pool cap coverage-slack n-cqs]
  (let [serves-of (fn [e] (set (:serves-cqs e)))
        covered-by (fn [sel] (reduce into #{} (map serves-of sel)))
        base (if cap (vec (take cap pool)) (vec pool))
        ceiling (if cap
                  (min (count pool) (+ cap (or coverage-slack default-coverage-slack)))
                  (count pool))]
    (loop [selected base
           promoted []]
      (let [covered (covered-by selected)
            sel-names (set (map :name selected))
            pick (first (for [cq (remove covered (range n-cqs))
                              :let [cand (first (filter
                                                 (fn [e] (and (not (sel-names (:name e)))
                                                              (contains? (serves-of e) cq)))
                                                 pool))]
                              :when cand]
                          {:cq cq :cand cand :covered covered}))]
        (if (or (nil? pick) (>= (count selected) ceiling))
          {:selected selected :promoted promoted}
          (recur (conj selected (:cand pick))
                 (conj promoted
                       {:name (:name (:cand pick))
                        :for-cqs (vec (sort (remove (:covered pick)
                                                    (serves-of (:cand pick)))))})))))))

(defn- parent-satisfied?
  "Is at least one of a subordinate's `parents` (canonical parent CONTAINER names
   from SL-A1's reference-signal) SATISFIED — i.e. selected in THIS source's entity
   set (`entity-selected-names`, same-source ride-along), OR resolvable as an
   existing entity in the accreted graph via the injected `parent-in-graph?`
   capability (cross-source ride-along)? `parent-in-graph?` is a pure
   `(fn [parent] -> boolean)` (nil when no graph-context is threaded → same-source
   only). Pure over its inputs."
  [parents entity-selected-names parent-in-graph?]
  (boolean (some (fn [p]
                   (or (contains? entity-selected-names p)
                       (and (ifn? parent-in-graph?) (boolean (parent-in-graph? p)))))
                 parents)))

(defn select-containers
  "Turn classified candidates into a SELECTED, ranked, bounded, CQ-COVERAGE-AWARE
   container list.

   1. DETERMINISTIC PRE-FILTER — drop every `:keep? false` candidate (structural
      noise: bridge/reference/unreadable), the drop `:reason` = its `:shape`.
   2. RELEVANCE RANK + RECONCILE — `rank-fn` (injected; the real one is the delegated
      `:llm` coverage sheet) orders the SURVIVORS by relevance to `goal`. It may return
      (a) a coverage MAP `[{:name … :serves-cqs [<int> …] :relevance …} …]` (vector
      order = relevance rank), (b) the OLD flat NAME vector `[\"name\" …]` (each →
      `:serves-cqs []`), or (c) nil / throw (honest degrade). RECONCILE against the
      KNOWN survivor names: keep only known names (an LLM-invented name is IGNORED —
      never an invented identity), first-occurrence order, `:serves-cqs` CLAMPED to the
      valid index range `[0,(count cqs))` + de-duped, then APPEND any omitted survivor
      at the END with `:serves-cqs []` (never a silent drop, #5). Result = `ordered`.
   3. BASE TAKE — `base = take cap ordered` (nil cap → all survivors). Today's behavior.
   4. COVERAGE CHECK — `covered = ⋃ :serves-cqs over base`; `uncovered = CQ indices −
      covered`.
   5. BOUNDED PROMOTION — `ceiling = min(count ordered, cap + (coverage-slack |
      default-coverage-slack))`. For each still-uncovered CQ (index order) promote the
      highest-ranked not-yet-selected `ordered` entry serving it. HARD BOUND — selected
      NEVER exceeds `ceiling`, even if CQs remain uncovered; a CQ no survivor serves is
      honestly uncoverable. `cqs` nil/empty → `uncovered` empty → NO promotion → base
      == today's take-cap (back-compat).

   SL-A3 — when a `reference-signal` (SL-A1's per-container role map,
   `name -> {:role :subordinate|:referenced|:standalone :parents […] …}`) is
   threaded in, selection becomes ROLE-AWARE: the `cap` budget applies to
   ENTITY/VOCABULARY containers (`:referenced`/`:standalone`) only; a
   `:subordinate` container does NOT consume an entity slot but RIDES ALONG when a
   parent entity is selected here OR resolves in the accreted graph (the injected
   `parent-in-graph?` capability — the cross-source seam). A relevant subordinate
   whose parent is unmet is SURFACED as `:orphan-subordinate` (never a silent
   drop). WITHOUT a reference-signal the path is BYTE-IDENTICAL to the historical
   take-cap+coverage behavior (every survivor is an entity-role candidate).

   Returns `{:selected [<container+shape+roles> …] :dropped [{:name :shape :reason}]
             :report {…}}`. The report is the total-vs-selected honesty signal (no
   false-green, #4): on top of `:containers-total :survivors :selected :dropped` it
   carries `:containers-truncated?`, `:over-cap-dropped` (every cut survivor, with
   `:rank`), `:promoted` (every over-cap lift, with `:for-cqs`), `:cq-coverage`
   (`:total-cqs :covered :uncovered :complete?`), and — only when non-empty (so the
   no-signal report stays byte-identical) — `:orphan-subordinate` (each relevant
   subordinate whose parent is unmet, with `:unmet-parents`). Pure + total."
  [candidates {:keys [goal cqs cap coverage-slack rank-fn reference-signal parent-in-graph?]}]
  (let [candidates (vec candidates)
        survivors (filterv :keep? candidates)
        dropped (mapv (fn [c] {:name (:name c) :shape (:shape c) :reason (:shape c)})
                      (remove :keep? candidates))
        survivor-names (mapv :name survivors)
        survivor-name-set (set survivor-names)
        survivor-by-name (into {} (map (juxt :name identity)) survivors)
        n-cqs (count cqs)
        clamp-cqs (fn [idxs]
                    (->> idxs
                         (filter integer?)
                         (filter #(and (<= 0 %) (< % n-cqs)))
                         (distinct)
                         (vec)))
        ;; the ranker's output, RECONCILED — known-only, de-duped, order-stable,
        ;; carrying each survivor's clamped :serves-cqs coverage.
        ranked (when rank-fn
                 (try (rank-fn goal survivors) (catch Throwable _ nil)))
        ;; DEFENSIVE — only a SEQUENTIAL rank output is iterated. A degraded string
        ;; (e.g. an unparsed `:delegate`-crossing coverage map) is NOT char-iterated
        ;; into bogus per-char entries; it is treated as no-rank → honest list order.
        ;; (The production seam also coerces the read-back, MT-12; this is the pure
        ;; fn's own guard so a direct caller/test can't trip the char-iteration bug.)
        ranked (when (sequential? ranked) ranked)
        known (->> (or ranked [])
                   (map coerce-rank-entry)
                   (filter #(survivor-name-set (:name %)))
                   (reduce (fn [acc e]
                             (if (contains? (:seen acc) (:name e))
                               acc
                               (-> acc
                                   (update :seen conj (:name e))
                                   (update :order conj {:name (:name e)
                                                        :serves-cqs (clamp-cqs (:serves-cqs e))}))))
                           {:seen #{} :order []})
                   :order)
        known-name-set (set (map :name known))
        ;; survivors the ranker OMITTED (or dropped by a nil/failed rank) → appended
        ;; at the END in their original list order with NO coverage (never lost, #5).
        omitted (->> survivor-names
                     (remove known-name-set)
                     (mapv (fn [n] {:name n :serves-cqs []})))
        ordered (into (vec known) omitted)
        serves-of (fn [entry] (set (:serves-cqs entry)))
        covered-by (fn [sel] (reduce into #{} (map serves-of sel)))
        ;; SL-A3 — the role of a survivor per SL-A1's reference-signal; a survivor
        ;; with NO signal entry defaults to :standalone (an entity-role candidate),
        ;; so the no-signal path treats every survivor as entity-role → byte-identical.
        role-of (fn [nm] (get-in reference-signal [nm :role] :standalone))
        parents-of (fn [nm] (vec (get-in reference-signal [nm :parents] [])))
        subordinate? (fn [nm] (= :subordinate (role-of nm)))
        signalled? (boolean (seq reference-signal))
        ;; SELECTION. Two paths that share the SAME select-window math:
        ;;  - no-signal → the historical single take-cap+coverage over `ordered`;
        ;;  - role-aware → the `cap` budget over the ENTITY-ONLY pool (protected so a
        ;;    subordinate can never crowd out an entity), then subordinate RIDE-ALONG /
        ;;    ORPHAN classification against a relevance/CQ gate + parent satisfaction.
        {:keys [selected promoted orphan-subs]}
        (if-not signalled?
          (let [{:keys [selected promoted]} (select-window ordered cap coverage-slack n-cqs)]
            {:selected selected :promoted promoted :orphan-subs []})
          (let [entity-ordered (filterv #(not (subordinate? (:name %))) ordered)
                sub-ordered    (filterv #(subordinate? (:name %)) ordered)
                ;; the PROTECTED entity budget — cap + coverage over entities ONLY.
                {entity-sel :selected entity-prom :promoted}
                (select-window entity-ordered cap coverage-slack n-cqs)
                entity-names (set (map :name entity-sel))
                ;; the RELEVANCE/CQ gate for subordinates: the SAME cap+coverage window
                ;; over the FULL ordered pool decides which containers are goal-relevant.
                ;; A subordinate outside this window is goal-IRRELEVANT (dropped as
                ;; over-cap, surfaced) — ride-along never force-selects it (#4).
                {rel-sel :selected} (select-window ordered cap coverage-slack n-cqs)
                rel-names (set (map :name rel-sel))
                {:keys [ride orphans]}
                (reduce (fn [acc sub]
                          (let [nm (:name sub)]
                            (cond
                              ;; goal-irrelevant → not a ride-along; falls to over-cap.
                              (not (rel-names nm)) acc
                              ;; relevant + parent satisfied → rides along (no entity slot).
                              (parent-satisfied? (parents-of nm) entity-names parent-in-graph?)
                              (update acc :ride conj sub)
                              ;; relevant but parent unmet → SURFACED as orphan (never lost).
                              :else
                              (update acc :orphans conj
                                      {:name nm
                                       :shape (:shape (survivor-by-name nm))
                                       :unmet-parents (parents-of nm)
                                       :reason :orphan-subordinate}))))
                        {:ride [] :orphans []}
                        sub-ordered)]
            ;; final = protected entities (base++promoted order) THEN ride-along subs.
            {:selected (into entity-sel ride) :promoted entity-prom :orphan-subs orphans}))
        selected-names (set (map :name selected))
        orphan-names (set (map :name orphan-subs))
        final-covered (covered-by selected)
        final-uncovered (vec (remove final-covered (range n-cqs)))
        ;; over-cap = ordered entries neither selected nor orphaned (orphans get
        ;; their own key). No-signal → no orphans → identical to the historical set.
        over-cap-dropped (->> ordered
                              (map-indexed (fn [idx e] (assoc e :rank idx)))
                              (remove #(or (selected-names (:name %))
                                           (orphan-names (:name %))))
                              (mapv (fn [e]
                                      {:name (:name e)
                                       :shape (:shape (survivor-by-name (:name e)))
                                       :reason :over-cap
                                       :rank (:rank e)})))
        selected-out (mapv (fn [e] (selected-entry (survivor-by-name (:name e)))) selected)]
    {:selected selected-out
     :dropped dropped
     :report (cond-> {:containers-total (count candidates)
                      :survivors (count survivors)
                      :selected (count selected-out)
                      :dropped dropped
                      :containers-truncated? (> (count ordered) (count selected))
                      :over-cap-dropped over-cap-dropped
                      :promoted promoted
                      :cq-coverage {:total-cqs n-cqs
                                    :covered (vec (sort final-covered))
                                    :uncovered final-uncovered
                                    :complete? (empty? final-uncovered)}}
               ;; SL-A3 — surface orphan subordinates ONLY when present, so the
               ;; no-signal / no-orphan report stays byte-identical (#5).
               (seq orphan-subs) (assoc :orphan-subordinate orphan-subs))}))
