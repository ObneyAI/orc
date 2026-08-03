(ns ai.obney.orc.ontology.core.dedup-cascade
  "S12 — Tiered, cheapest-first dedup cascade with a disjointness KEEP-guard
   as the FIRST gate, structured number/negation/entity KEEP rules, and a
   focused LLM merge/keep verdict ONLY for ambiguity-band pairs.

   Tier order (numbered so the verdict log is unambiguous):

     T1 :disjointness-guard       — concepts under disjoint classes never
                                    merge; the cascade STOPS here. The S07
                                    `:ontology/axioms` projection supplies
                                    the disjointness sets. ZERO LLM calls.
     T2 :number-guard             — labels differ in any numeric token →
                                    KEEP (`Model 3` vs `Model 30`,
                                    `ISO 9001` vs `ISO 9002`).
     T3 :negation-guard           — polarity-flip pair → KEEP. Either a
                                    negation-prefix flip (`approved` vs
                                    `unapproved`) or a canonical polarity-
                                    antonym pair (`present`/`absent`).
     T4 :entropy-gate             — very-short or stop-word-only label →
                                    :skip (too noisy to learn from).
     T5 :type-blocking            — concept type mismatch (`:class` vs
                                    `:property` vs `:individual`) →
                                    :distinct :reason :type-mismatch.
     T6 :exact-normalization      — labels equal after NFC + lowercase + ws
                                    collapse AND descriptions agree →
                                    :merge. When descriptions disagree,
                                    DEFER to the LLM tier (catches surface-
                                    form-distinct-entities like `Paris`
                                    city vs `Paris` person).
     T7 :lsh-blocking             — combined word-token + 3-shingle Jaccard
                                    below threshold → :skip (no merge).
     T8 :string-similarity        — Jaro-Winkler:
                                    - ≥ merge threshold AND descs agree →
                                      :merge
                                    - < ambiguity-lo → :distinct (:below-band)
                                    - else fall through to T9.
     T9 :llm-verdict              — focused merge/keep LLM call. ONLY for
                                    [ambiguity-lo, merge-threshold) pairs
                                    AND exact-normalization-equal-but-descs-
                                    disagree pairs. The prompt carries the
                                    LOAD-BEARING rule: differ in number /
                                    negation / entity → KEEP.

   Budget: when `:llm-budget` is exhausted the cascade surfaces remaining
   T9 pairs as `:verdict :requires-review` — NEVER silently merges, NEVER
   silently skips. The slice's hard rule (the round-2 grill's
   `:llm-budget` discipline).

   Pure functions ONLY in this namespace — no event store / no commands /
   no I/O. The `:ontology/run-dedup-cascade` defcommand wraps this with
   event emission; tests run the pure cascade for unit-level adversarial
   coverage and the defcommand path for the integration-level event-shape
   contract."
  (:require [clojure.set :as set]
            [clojure.string :as str]))

;; Forward declaration — `prefilter-verdict` (DTscale-1) reuses the T1
;; disjointness check defined later in the file.
(declare disjoint-under-axioms?)

;; Forward declaration — `candidate-pairs-from-buckets` (W5, TP1-S1 pre-block)
;; skips same-canonical-scheme pairs via `same-canonical-scheme?`, which is
;; defined later (it depends on `uri-type-prefix`, the keying-guard's input).
(declare same-canonical-scheme?)

;; =============================================================================
;; Normalization + entropy
;; =============================================================================

(defn normalize-label
  "Unicode NFC + lowercase + whitespace collapse + trim. Returns nil for nil
   input so the caller can guard against nil labels without a special case."
  [^String s]
  (when s
    (-> (java.text.Normalizer/normalize s java.text.Normalizer$Form/NFC)
        str/lower-case
        str/trim
        (str/replace #"\s+" " "))))

(def stopwords
  "Stop-word-only labels are skipped by the entropy gate — they carry too
   little information to learn from on either side of a merge verdict."
  #{"a" "an" "the" "of" "to" "and" "or" "in" "on" "for" "at" "by" "is" "as"})

(defn low-info-label?
  "Entropy gate: TRUE for labels shorter than 3 chars after normalization
   or labels whose every token is a stop word."
  [s]
  (let [n (normalize-label s)]
    (or (nil? n)
        (< (count n) 3)
        (every? stopwords (str/split n #"\s+")))))

;; =============================================================================
;; Number + negation guards
;; =============================================================================

(defn number-difference?
  "TRUE when the two labels differ in their NUMERIC token set. Used by the
   T2 number-guard to KEEP pairs like `Model 3` vs `Model 30`."
  [a b]
  (let [a-nums (set (re-seq #"\d+" (or a "")))
        b-nums (set (re-seq #"\d+" (or b "")))]
    (and (or (seq a-nums) (seq b-nums))
         (not= a-nums b-nums))))

(def ^:private negation-prefix-re
  "Negation prefixes recognized by the negation-guard. `un`, `in`, and `dis`
   are reasonable English defaults; `non` and `anti` extend to common
   ontology surface forms (`non-public`, `anti-pattern`)."
  #"^(no|not|non|un|in|dis|anti)[- ]")

(def polarity-antonym-pairs
  "Canonical polarity antonym pairs. The T3 negation-guard KEEPs any pair
   whose normalized labels match one of these (in either order). The LLM
   prompt also carries this set so the model can extend it semantically —
   the deterministic set is a FLOOR not a ceiling, not a silent quality
   gate that hardcodes domain vocabulary into Clojure."
  #{#{"approved" "rejected"}
    #{"present" "absent"}
    #{"authorized" "unauthorized"}
    #{"valid" "invalid"}
    #{"active" "inactive"}
    #{"complete" "incomplete"}
    #{"public" "private"}
    #{"open" "closed"}
    #{"true" "false"}
    #{"success" "failure"}})

(defn negation-difference?
  "TRUE when the two labels are a polarity-flip pair — either via a
   negation prefix on one side OR via the canonical polarity-antonym set."
  [a b]
  (let [an (normalize-label a) bn (normalize-label b)]
    (when (and an bn)
      (let [a-bare (str/replace an negation-prefix-re "")
            b-bare (str/replace bn negation-prefix-re "")
            a-neg? (not= an a-bare)
            b-neg? (not= bn b-bare)]
        (or (and (not= a-neg? b-neg?) (= a-bare b-bare))
            (and (not= an bn)
                 (contains? polarity-antonym-pairs (set [an bn]))))))))

(defn descriptions-disagree?
  "TRUE when both descriptions are non-empty and normalize-different —
   the T6 / T8 merge tiers DEFER to the LLM when this is TRUE so surface-
   form-equal pairs with divergent descriptions reach a verdict via the
   LLM's entity-disambiguation step."
  [a b]
  (let [an (normalize-label a) bn (normalize-label b)]
    (and (seq an) (seq bn) (not= an bn))))

;; =============================================================================
;; Blocking (LSH proxy via combined word-token + 3-shingle Jaccard)
;; =============================================================================

(defn- shingles
  "k-shingles of the normalized text."
  [s k]
  (let [n (or (normalize-label s) "")]
    (if (< (count n) k)
      (when (seq n) #{n})
      (set (map #(subs n % (+ % k))
                (range (- (count n) k -1)))))))

(defn word-tokens
  "Word tokens of a label honoring whitespace AND camelCase / under_score /
   slash boundaries. CamelCase splitting happens BEFORE lowercasing so the
   boundary signal survives (the prototype caught this bug: lowercasing
   first collapsed `hasAuthor` to `hasauthor` and erased the token boundary
   the Jaccard signal needs for `hasAuthor` vs `hasWriter`)."
  [s]
  (if (str/blank? s)
    #{}
    (-> s
        (java.text.Normalizer/normalize java.text.Normalizer$Form/NFC)
        (str/replace #"([a-z])([A-Z])" "$1 $2")
        (str/replace #"[_/]" " ")
        str/lower-case
        str/trim
        (str/split #"\s+")
        (->> (remove str/blank?))
        set)))

(defn blocking-jaccard
  "Max of word-token Jaccard and 3-shingle Jaccard. The word-token signal
   handles camelCase / underscore composite identifiers (`hasAuthor` and
   `hasWriter` share the `has` token); the 3-shingle signal handles
   substring overlap on single-word labels."
  [s1 s2]
  (let [w1 (word-tokens s1) w2 (word-tokens s2)
        sh1 (shingles s1 3) sh2 (shingles s2 3)
        word-jacc (if (or (empty? w1) (empty? w2))
                    0.0
                    (/ (double (count (set/intersection w1 w2)))
                       (count (set/union w1 w2))))
        shingle-jacc (if (or (empty? sh1) (empty? sh2))
                       0.0
                       (/ (double (count (set/intersection sh1 sh2)))
                          (count (set/union sh1 sh2))))]
    (max word-jacc shingle-jacc)))

;; =============================================================================
;; MinHash / LSH banding — pair generation at scale
;; =============================================================================
;;
;; The skeleton's old `candidate-pairs` enumerated EVERY pair sharing a single
;; label token, which is near-O(n^2) on a graph of thousands of similar-labeled
;; concepts (the crosswalk hot-loop root cause). Real LSH replaces that: each
;; concept gets a MinHash signature over its label features, the signature is
;; cut into bands, and ONLY concepts colliding in at least one band become a
;; candidate pair. The pair set collapses to the genuinely-similar
;; neighborhoods — sub-quadratic in concept count.
;;
;; The signature features REUSE the same machinery the Jaccard blocking tier
;; uses (`word-tokens` ∪ 3-`shingles`), so the LSH neighborhood and the T7
;; Jaccard gate measure the SAME similarity — a pair the T7 gate would keep
;; will (with high probability) collide in a band, and a pair T7 would skip
;; (no shared shingles) will not. No new similarity notion is introduced.

(def ^:private minhash-default-perms
  "MinHash signature length per feature-space. 64 perms cut into 32 bands of
   2 rows tunes the LSH S-curve so pairs whose Jaccard is at/above the T7
   floor (0.30) collide with high probability — at s=0.30,
   1-(1-0.30^2)^32 ≈ 0.94 — while token-disjoint pairs (Jaccard 0) never
   collide. The blocker is deliberately RECALL-biased (it may admit a few
   below-floor pairs, which the exact T7 Jaccard gate then skips): it must
   never DROP a genuine candidate, only over-admit a little."
  64)

(def ^:private minhash-default-bands 32)

(defn- hash-seeds
  "`n` deterministic odd multiplier/adder pairs for the universal-hash family
   used to simulate `n` independent permutations. Pure + deterministic so the
   signature of a given label is stable across runs."
  [n]
  (mapv (fn [i]
          [(unchecked-int (+ (* (inc i) 0x9E3779B1) 1))      ; odd multiplier
           (unchecked-int (+ (* (inc i) 0x85EBCA77) 1))])    ; adder
        (range n)))

(def ^:private default-seeds (hash-seeds minhash-default-perms))

(defn- minhash-of
  "MinHash signature of a feature SET under `seeds`. nil for an empty set."
  [features seeds]
  (when (seq features)
    (let [bases (mapv #(unchecked-int (hash %)) features)]
      (mapv (fn [[m a]]
              (reduce (fn [mn base]
                        (let [h (unchecked-int
                                 (bit-xor (unchecked-multiply base m) a))]
                          (if (< h mn) h mn)))
                      Integer/MAX_VALUE
                      bases))
            seeds))))

(defn minhash-signature
  "MinHash signature of a label's combined word-token ∪ 3-shingle feature set.
   Returns nil for a feature-less label. Pure / deterministic.

   (Convenience accessor over the combined feature space; `lsh-candidate-pairs`
   signs the word-token and shingle spaces SEPARATELY so a collision in either
   admits the pair — mirroring `blocking-jaccard`'s `max` semantics.)"
  ([label] (minhash-signature label default-seeds))
  ([label seeds]
   (minhash-of (set/union (word-tokens label) (shingles label 3)) seeds)))

(defn- band-keys
  "Split a MinHash signature into `bands` contiguous bands; return one bucket
   key per band, tagged by `space` so word-token bands and shingle bands never
   collide with each other. Concepts sharing ANY tagged band key are
   LSH-candidates."
  [space signature bands]
  (let [rows (quot (count signature) bands)]
    (when (pos? rows)
      (mapv (fn [b]
              [space b (subvec signature (* b rows) (* (inc b) rows))])
            (range bands)))))

(defn concept-band-keys
  "The SET of LSH band keys a concept's `:label` lands in — the EXACT per-concept
   banding `lsh-candidate-pairs` computes at its `signed`/`buckets` build
   (word-token space ∪ 3-shingle space, each tagged `:w` / `:s` so the two spaces
   never collide). Promoted callable (W5) so an event-folded blocking index can
   reproduce `lsh-candidate-pairs`' bucket membership by CALLING this primitive
   rather than reimplementing it — a reimplementation would silently drift and
   the blocking-index invariant (byte-for-byte identical candidate pairs) is
   load-bearing.

   Returns `#{}` for a concept with no `:label`, or a label whose word-token AND
   3-shingle feature sets are both empty (a feature-less label) — EXACTLY the
   pairs `lsh-candidate-pairs` excludes via its `(filter :label)` + `(keep …)`
   `(when (or wsig ssig) …)` guard, so such a concept contributes to no bucket.

   The 1-arity uses the SAME `default-seeds` and `minhash-default-bands` that
   `lsh-candidate-pairs`' default (perms=64, bands=32) call uses; the 3-arity
   threads explicit seeds/bands for parity when a caller overrode `:perms` /
   `:bands`."
  ([concept] (concept-band-keys concept default-seeds minhash-default-bands))
  ([concept seeds bands]
   (if-not (:label concept)
     #{}
     (let [wsig (minhash-of (word-tokens (:label concept)) seeds)
           ssig (minhash-of (shingles (:label concept) 3) seeds)]
       (if (or wsig ssig)
         (into #{} (concat (when wsig (band-keys :w wsig bands))
                           (when ssig (band-keys :s ssig bands))))
         #{})))))

;; MT-7e — bounded blocking (comprehensive-scale OOM guard). The comprehensive
;; O*NET build reaches this blocker over a very large draft set (52,910 fine-grain
;; concepts). Element labels repeat across occupations (`deductive reasoning` ×273,
;; …), so an LSH bucket fills with same-label-different-occupation concepts and the
;; O(k^2) within-bucket ordered-pair enumeration accumulates into ONE candidate-pair
;; vector → OOM. This is the SAME missing-bound family as GC-2 (bounded cross-
;; container relating): the fix is a per-bucket ordered-pair CAP plus a total
;; candidate-pairs CEILING, dropping the provably-wasted excess DETERMINISTICALLY
;; and surfacing the truncation HONESTLY (never a silent top-N). A huge same-
;; signature bucket is a low-information label collision (same label, different
;; occupation), NOT a duplicate cluster — every one of those k^2 comparisons
;; resolves :distinct downstream — so bounding it loses NO genuine merge. A genuine
;; near-duplicate neighborhood is SMALL (a handful of surface variants), so the cap
;; never bites a normal-scale graph (proven by the recall-preservation test).
(def default-max-pairs-per-bucket
  "Per-bucket ordered-pair enumeration cap. Within one LSH bucket, at most this
   many ordered pairs (`a-uri < b-uri`, in the members' stable order) are
   enumerated; the excess is DROPPED. 1000 ordered pairs ≈ a 45-member fully-
   paired bucket — a genuine near-duplicate cluster is far smaller, so this admits
   every real neighborhood while cutting the same-label collision blow-up (the
   O*NET `deductive reasoning` ×273 bucket = 37,128 ordered pairs collapses to
   1000). Domain-agnostic: a structural pair-count bound naming no field."
  1000)

(def default-max-candidate-pairs
  "Total candidate-pair ceiling across ALL buckets. Defensive against many
   moderate buckets summing large: once the `out` vector reaches this size no
   further pair is admitted and the truncation is surfaced (`:total-cap-hit?`).
   2,000,000 is far above the genuine-neighborhood pair count of any real graph
   at this concept scale, so it is a safety ceiling, not a routine cap."
  2000000)

(defn candidate-pairs-truncation
  "Read the HONEST truncation report attached (as metadata) to a
   `lsh-candidate-pairs` result. Returns a map
     {:buckets-capped        <int>   ;; buckets that hit the per-bucket cap
      :pairs-dropped          <int>   ;; ordered-pair enumerations dropped by the
                                      ;;   per-bucket cap + total ceiling (a work-
                                      ;;   dropped signal; over-counts unique pairs
                                      ;;   when identical-signature concepts share
                                      ;;   multiple bands — the flags below are the
                                      ;;   unambiguous signals)
      :total-cap-hit?         <bool>  ;; the total candidate-pairs ceiling was hit
      :max-pairs-per-bucket   <int>   ;; the EFFECTIVE per-bucket bound applied
      :max-candidate-pairs    <int>}  ;; the EFFECTIVE total ceiling applied
   or nil when the argument carries no truncation metadata. The pair vector itself
   keeps the `[a b]` contract callers consume; this accessor exposes the bound so
   it is OBSERVABLE (mirrors GC-2's `:truncated-relations`), never a silent top-N."
  [candidate-pairs]
  (::truncated (meta candidate-pairs)))

(defn candidate-pairs-from-buckets
  "Bounded ordered-pair enumeration over PRE-BUILT LSH buckets — the shared core
   of `lsh-candidate-pairs` and the persisted `:ontology/blocking-index` accessor
   (W5), so both derive the SAME candidate-pair SET / ORDER / caps from the SAME
   buckets rather than each reimplementing the enumeration (which would silently
   diverge — the load-bearing invariant).

   Arguments:
     `buckets` — `{<band-key> <member-vector>}`, each member a URI STRING in the
                 graph's SIGNED order (the order concepts were signed / appear in
                 the source concept seq). Order matters ONLY once a cap bites: the
                 per-bucket cap keeps the first `max-pairs-per-bucket` ordered
                 pairs in iteration order.
     `by-uri`  — `{<uri> <light-concept (+ optional ::wsig/::ssig)>}`; resolves a
                 member URI back to the light concept emitted in each pair. The
                 sigs are `dissoc`'d on emit, so a sig-free `by-uri` (the index's)
                 works identically to `lsh-candidate-pairs`' sig-bearing one.

   Buckets are processed in `(sort-by key)` order; within a bucket ordered pairs
   `(neg? (compare a b))` are enumerated, deduped via a seen-set, bounded by
   `max-pairs-per-bucket` (per bucket) and `max-candidate-pairs` (total). The
   dropped excess rides as `::truncated` metadata. This IS the tail of
   `lsh-candidate-pairs`, extracted verbatim — no behavior change."
  ([buckets by-uri] (candidate-pairs-from-buckets buckets by-uri {}))
  ([buckets by-uri
    {:keys [max-pairs-per-bucket max-candidate-pairs]
     :or {max-pairs-per-bucket default-max-pairs-per-bucket
          max-candidate-pairs default-max-candidate-pairs}}]
   (let [seen (java.util.HashSet.)
         out (transient [])
         buckets-capped (volatile! 0)
         pairs-dropped  (volatile! 0)
         total-cap-hit? (volatile! false)]
     (doseq [[_ members] (sort-by key buckets)
             :when (and (> (count members) 1) (not @total-cap-hit?))]
       (let [bucket-taken   (volatile! 0)
             bucket-capped? (volatile! false)]
         (doseq [a members
                 b members
                 ;; TP1-S1 pre-block: skip a same-canonical-scheme ordered pair —
                 ;; the W3 keying-guard would terminally KEEP it `:distinct`, so it
                 ;; is never enqueued as a candidate (cost-not-outcome). A
                 ;; different-/nil-prefix pair still enumerates, preserving
                 ;; cross-source merging. Placed in the `:when` so a skipped pair
                 ;; consumes no per-bucket / total cap budget.
                 :when (and (neg? (compare a b))
                            (not (same-canonical-scheme? a b))
                            (not @total-cap-hit?))]
           (if (>= @bucket-taken max-pairs-per-bucket)
             (do (vreset! bucket-capped? true)
                 (vswap! pairs-dropped inc))
             (let [k [a b]]
               (vswap! bucket-taken inc)
               (when-not (.contains seen k)
                 (.add seen k)
                 (if (>= (count out) max-candidate-pairs)
                   (do (vreset! total-cap-hit? true)
                       (vswap! pairs-dropped inc))
                   (conj! out [(dissoc (by-uri a) ::wsig ::ssig)
                               (dissoc (by-uri b) ::wsig ::ssig)]))))))
         (when @bucket-capped? (vswap! buckets-capped inc))))
     (with-meta (persistent! out)
       {::truncated {:buckets-capped @buckets-capped
                     :pairs-dropped  @pairs-dropped
                     :total-cap-hit? @total-cap-hit?
                     :max-pairs-per-bucket max-pairs-per-bucket
                     :max-candidate-pairs max-candidate-pairs}}))))

(defn lsh-candidate-pairs
  "Real LSH/MinHash blocking. Each concept is MinHash-signed over TWO feature
   spaces — its word-tokens (handles camelCase / underscore composites, e.g.
   `hasAuthor` vs `hasWriter` sharing `has`) and its 3-shingles (handles
   substring overlap on single words, e.g. `Organization` vs `Organisation`).
   Each signature is cut into bands; concepts colliding in ANY band of EITHER
   space become a candidate pair. This mirrors `blocking-jaccard`'s `max`
   semantics, so the LSH neighborhood matches the T7 Jaccard gate — and prunes
   the O(n^2) all-pairs set down to the genuinely-similar neighborhoods
   (sub-quadratic in concept count).

   RECALL-biased by design: it may over-admit a few below-floor pairs (the
   exact T7 Jaccard gate then skips them) but must NEVER drop a genuine
   candidate. Each pair is `[a b]` with `a-uri < b-uri`, emitted once even on
   multi-band collision. Concepts with a missing / feature-less label are
   excluded.

   MT-7e — BOUNDED (comprehensive-scale OOM guard). Within a bucket at most
   `max-pairs-per-bucket` ordered pairs are enumerated (a huge same-signature
   bucket is a low-information label collision, not a duplicate cluster — the
   excess resolves :distinct downstream, so dropping it loses no genuine merge);
   the overall `out` vector is bounded by `max-candidate-pairs`. Buckets are
   processed in a deterministic key order so the total-ceiling truncation is
   reproducible. The dropped excess is surfaced HONESTLY as metadata on the
   returned vector — read it with `candidate-pairs-truncation` — never a silent
   top-N. On a normal-scale graph the bounds do not bite, so the pair SET is
   identical to the pre-bound result (recall preserved).

   The return keeps the `[a b]` pair contract: a vector of `[a b]` concept pairs.
   The truncation report rides as metadata (`::truncated`) so existing callers
   iterating `[a b]` are unaffected.

   Pure function — no I/O. Options:
     :perms                signature length per space   (default 64)
     :bands                bands per space              (default 32 → 2 rows)
     :max-pairs-per-bucket per-bucket ordered-pair cap  (default
                           `default-max-pairs-per-bucket`)
     :max-candidate-pairs  total candidate-pairs ceiling (default
                           `default-max-candidate-pairs`)"
  ([concepts] (lsh-candidate-pairs concepts {}))
  ([concepts {:keys [perms bands max-pairs-per-bucket max-candidate-pairs]
              :or {perms minhash-default-perms bands minhash-default-bands
                   max-pairs-per-bucket default-max-pairs-per-bucket
                   max-candidate-pairs default-max-candidate-pairs}}]
   (let [seeds (if (= perms minhash-default-perms) default-seeds (hash-seeds perms))
         ;; Sign every labeled concept once, in both feature spaces. STREAM
         ;; Slice 4 — the signed value is a LIGHT concept + sigs: only the
         ;; fields the cascade READS off a candidate (`run-cascade`:
         ;; :uri/:label/:description/:type; `prefilter-verdict` + the
         ;; `run-dedup-cascade` command's disjoint-pair-fn: :broader for the T1
         ;; disjointness guard). Heavy non-cascade fields (:attributes …) are
         ;; dropped here so neither the URI side map nor an emitted pair carries
         ;; them. Dropping any of these five would flip a verdict; dropping the
         ;; heavy fields flips none (the memory win).
         signed (->> concepts
                     (filter :label)
                     (keep (fn [c]
                             (let [wsig (minhash-of (word-tokens (:label c)) seeds)
                                   ssig (minhash-of (shingles (:label c) 3) seeds)]
                               (when (or wsig ssig)
                                 (assoc (select-keys c [:uri :label :description :type :kind :broader])
                                        ::wsig wsig ::ssig ssig))))))
         ;; STREAM Slice 4 — {uri -> light-concept + sigs}, ONE entry per concept
         ;; (NOT one per band). The buckets below hold the URI STRING; this side
         ;; map resolves it back at pair-emit. Together they cut bucket memory
         ;; from O(n × bands × concept-size) full-map COPIES to
         ;; O(n × bands × uri-size) URI strings + the O(n) side map — the
         ;; O(n × bands) full-copy blow-up that OOM'd the comprehensive build.
         by-uri (persistent!
                 (reduce (fn [m c] (assoc! m (:uri c) c)) (transient {}) signed))
         ;; Bucket by tagged band key across both spaces — storing the URI STRING
         ;; (`(:uri c)`), not the concept map. Same band keys, same member order
         ;; (signed order) as before — only WHAT the bucket holds changed.
         buckets (reduce
                  (fn [acc c]
                    (let [uri (:uri c)]
                      (reduce (fn [a k] (update a k (fnil conj []) uri))
                              acc
                              (concat (when (::wsig c) (band-keys :w (::wsig c) bands))
                                      (when (::ssig c) (band-keys :s (::ssig c) bands))))))
                  {}
                  signed)]
     ;; Within each bucket, enumerate ordered pairs (a-uri < b-uri), deduped +
     ;; BOUNDED (MT-7e). Delegated to `candidate-pairs-from-buckets` (W5) so the
     ;; persisted blocking index reproduces this SAME enumeration from its stored
     ;; buckets. STREAM Slice 4 — `members` are URI STRINGS; the emitted pair
     ;; resolves each back to its LIGHT concept via `by-uri` (still dissoc-ing the
     ;; sigs) — pair SET, ORDER, caps, and emitted cascade-read fields unchanged.
     (candidate-pairs-from-buckets
      buckets by-uri
      {:max-pairs-per-bucket max-pairs-per-bucket
       :max-candidate-pairs max-candidate-pairs}))))

;; =============================================================================
;; String similarity (Jaro-Winkler)
;; =============================================================================

(defn jaro-similarity
  "Jaro similarity ∈ [0,1]. Classical implementation; no external dep."
  [^String s1 ^String s2]
  (cond
    (= s1 s2) 1.0
    (or (empty? s1) (empty? s2)) 0.0
    :else
    (let [l1 (count s1)
          l2 (count s2)
          match-distance (max 0 (dec (quot (max l1 l2) 2)))
          s1-matches (boolean-array l1)
          s2-matches (boolean-array l2)
          matches (volatile! 0)
          _ (dotimes [i l1]
              (let [lo (max 0 (- i match-distance))
                    hi (min (dec l2) (+ i match-distance))]
                (loop [j lo]
                  (when (<= j hi)
                    (cond
                      (aget s2-matches j) (recur (inc j))
                      (= (.charAt s1 i) (.charAt s2 j))
                      (do (aset s1-matches i true)
                          (aset s2-matches j true)
                          (vswap! matches inc))
                      :else (recur (inc j)))))))
          m @matches]
      (if (zero? m)
        0.0
        (let [k (volatile! 0)
              t (volatile! 0)
              _ (dotimes [i l1]
                  (when (aget s1-matches i)
                    (loop [j @k]
                      (if (aget s2-matches j)
                        (do
                          (when (not= (.charAt s1 i) (.charAt s2 j))
                            (vswap! t inc))
                          (vreset! k (inc j)))
                        (recur (inc j))))))
              m-d (double m)]
          (/ (+ (/ m-d l1)
                (/ m-d l2)
                (/ (- m-d (/ @t 2.0)) m-d))
             3.0))))))

(defn jaro-winkler-similarity
  "Jaro-Winkler ∈ [0,1] — boosts agreement on common prefix up to 4 chars."
  [s1 s2]
  (let [jaro (jaro-similarity s1 s2)
        prefix (loop [i 0]
                 (if (and (< i 4) (< i (count s1)) (< i (count s2))
                          (= (.charAt ^String s1 i) (.charAt ^String s2 i)))
                   (recur (inc i))
                   i))]
    (+ jaro (* prefix 0.1 (- 1 jaro)))))

;; =============================================================================
;; LLM tier — prompt (production string) + verdict parser
;; =============================================================================

(def llm-keep-rule-prompt
  "The production LLM prompt for the cascade's T9 merge/keep verdict. The
   load-bearing rules (number / negation / entity → KEEP) are EXPLICITLY
   articulated in the prompt body — the cascade also fires structured
   guards for these cases at T2/T3, but the prompt carries the rules so
   the model handles edge cases the deterministic guards can't cover
   (compound numeric mentions, multi-language negation, semantic entity-
   class disagreement) without surprising the user.

   The prompt is a `format` template — substitute label-a / desc-a /
   label-b / desc-b at runtime."
  "You are deciding whether two ontology concept labels refer to the SAME
underlying entity (MERGE) or to DISTINCT entities (KEEP). Read both labels
plus their short descriptions. Apply these load-bearing rules in order:

  1. If the labels differ in any NUMBER (e.g. 'Model 3' vs 'Model 30'), the
     answer is KEEP — numbers identify distinct things even when the surface
     form looks similar.
  2. If the labels differ in NEGATION or POLARITY (e.g. 'approved' vs
     'not approved', 'present' vs 'absent', 'authorized' vs 'unauthorized'),
     the answer is KEEP — the entities are opposites, not synonyms.
  3. If the labels refer to DIFFERENT ENTITIES that happen to share a surface
     form (e.g. 'Paris' the city vs 'Paris' the person; the descriptions
     disambiguate), the answer is KEEP.
  4. Otherwise — when the labels are aliases, case/whitespace variants,
     well-known equivalent terms, or rephrasings of the same concept —
     answer MERGE.

When MERGE, also classify the KIND:
  - same-as            (the SAME individual)
  - equivalent-class   (the SAME class)
  - equivalent-property (the SAME predicate)

Return EDN of exactly this shape:
  {:verdict :merge  :kind :same-as|:equivalent-class|:equivalent-property
   :reason \"...\"}
  or
  {:verdict :distinct :reason :number|:negation|:entity|:other
   :detail \"...\"}

Pair under review:
  A: label=%s description=%s
  B: label=%s description=%s")

(defn render-llm-prompt
  "Render the LLM prompt for the given pair."
  [{:keys [a-label a-desc b-label b-desc]}]
  (format llm-keep-rule-prompt
          (pr-str a-label) (pr-str (or a-desc ""))
          (pr-str b-label) (pr-str (or b-desc ""))))

(defn mock-llm-verdict
  "Deterministic mock encoding the prompt's KEEP rule. A TEST tool ONLY —
   injected EXPLICITLY via the `:llm-fn` argument on `run-cascade` (it is NOT a
   silent default: K1 removed that so a real run with no judge KEEPs the pair as
   :requires-review rather than merging on a mock). Real LLM calls plug in via
   the same `:llm-fn` seam."
  [{:keys [a-label a-desc b-label b-desc kind-hint]}]
  (let [a-nums (re-seq #"\d+" (or a-label ""))
        b-nums (re-seq #"\d+" (or b-label ""))]
    (cond
      (not= (set a-nums) (set b-nums))
      {:verdict :distinct :reason :number
       :detail (str "labels differ in numbers: " (pr-str a-nums) " vs " (pr-str b-nums))}

      (negation-difference? a-label b-label)
      {:verdict :distinct :reason :negation
       :detail (str "polarity differs: " (pr-str a-label) " vs " (pr-str b-label))}

      (let [classify (fn [d]
                       (cond
                         (re-find #"(?i)city|capital|country|place|town" d) :place
                         (re-find #"(?i)person|author|inventor|wrote|painted|memoir|writer" d) :person
                         (re-find #"(?i)company|corporation|firm|electronics|consumer" d) :organization
                         (re-find #"(?i)fruit|plant|tree|vegetable|grown" d) :fruit
                         (re-find #"(?i)the act of|action of|activity|process of" d) :activity
                         :else :other))
            a-class (classify (or a-desc ""))
            b-class (classify (or b-desc ""))]
        (and (not= :other a-class) (not= :other b-class) (not= a-class b-class)))
      {:verdict :distinct :reason :entity
       :detail "descriptions place the labels in disjoint reference classes"}

      :else
      {:verdict :merge :kind (or kind-hint :equivalent-class)
       :reason "labels and descriptions describe the same concept"})))

;; =============================================================================
;; Canonical keying-scheme signal — the same-scheme identity KEEP-guard's input
;; =============================================================================

(defn uri-type-prefix
  "The canonical keying scheme's TYPE-PREFIX segment of a URI: the substring
   before the FIRST `/`. A canonical URI has the form
   `<normalized-type>/<key-values>` (`mint-canonical-uri`,
   extract_subbehavior.clj), so the type-prefix IS the normalized entity-type,
   and two URIs are under the SAME canonical keying scheme iff they share it.

   Returns nil for a nil/blank URI, or one with no `/` (NOT a canonical-scheme
   URI — e.g. a legacy/free-form or colon-only URI). A nil prefix makes the
   identity KEEP-guard fall through (never fires), which is exactly the boundary
   that preserves cross-source / different-scheme merging."
  [uri]
  (when (some? uri)
    (let [s (str uri)]
      (when-not (str/blank? s)
        (let [slash (.indexOf s "/")]
          (when-not (neg? slash)
            (subs s 0 slash)))))))

(defn same-canonical-scheme?
  "TP1-S1 pre-block predicate — TRUE iff two URIs are under the SAME canonical
   keying scheme: they share a NON-NIL `uri-type-prefix` AND are DIFFERENT URIs.

   This is EXACTLY the W3 identity keying-guard's fire condition (`run-cascade` /
   `prefilter-verdict` T-identity tier: `(and (seq pa) (= pa pb) (not= a-uri
   b-uri))`), lifted to a pure two-URI predicate. The guard proves such a pair
   `:distinct` (`:reason :identity-values`) FROM THE URI ALONE — same scheme,
   different key values = different identities — BEFORE any merge tier. So the
   candidate generators can SKIP the pair at blocking-time instead of scoring it
   only to terminally KEEP it: identical graph, wasted scoring gone
   (cost-not-outcome).

   Boundary (preserves cross-source merging): a NIL prefix on either side (a
   legacy / colon / slash-less URI) → FALSE → the pair is KEPT as a candidate, so
   a different-scheme cross-source merge is never pre-blocked. A same URI → FALSE
   (the exact-URI fast path handles identity). The `tp1s1-grain-preblock-test`
   property test pins this predicate to the keying-guard verdict so they cannot
   drift."
  [a-uri b-uri]
  (let [pa (uri-type-prefix a-uri)
        pb (uri-type-prefix b-uri)]
    (boolean (and (seq pa) (= pa pb) (not= a-uri b-uri)))))

;; =============================================================================
;; URI-S3 — HONEST fragmentation measurement (count ALL identity schemes)
;; =============================================================================

(defn- uri-scheme+key
  "Split a URI into its canonical `[scheme keying-value]` using `uri-type-prefix`
   as the SOLE scheme extractor (invariant: no parallel scheme regex). The scheme
   is the type-prefix (before the FIRST `/`); the keying-value is the COMPLEMENT
   at that SAME split point — everything after the first `/` (the mint-canonical
   `<type>/<key-1>[/<key-2>…]` payload). Returns nil for a URI with NO canonical
   scheme (`uri-type-prefix` → nil: a nil/blank or slash-less/colon-only legacy
   URI): such a URI is NOT under any canonical keying scheme, so it cannot be tied
   to a slash-scheme identity without a parallel colon parser — which S3 refuses.
   Those are surfaced separately (`:non-canonical-uri-count`), never matched."
  [uri]
  (when-let [scheme (uri-type-prefix uri)]
    [scheme (subs (str uri) (inc (count scheme)))]))

(defn scheme-fragmentation-report
  "URI-S3 — the HONEST fragmentation MEASUREMENT over a concept collection.

   The prior measure UNDER-COUNTED: it did not flag that the SAME identity keyed
   under multiple DISTINCT URI-type-prefix schemes (e.g. an institution split as
   `institution/u1` + `unitid/u1` + a third scheme) is fragmentation. This report
   counts EVERY distinct scheme — via `uri-type-prefix`, the single source of
   truth for scheme extraction (`uri-scheme+key`), NEVER a parallel regex — that
   resolves to the SAME keying VALUE, and flags each identity spanning >1 scheme.

   MEASUREMENT ONLY: this reads `concepts` (maps carrying a `:uri`); it merges,
   mutates, or drops NOTHING (the collapse itself is S-1/S-2's job). It counts
   ALL schemes including the cross-source linking-key spine — a spine code-node
   (`unitid/u1`) sharing a keying value with its carrier (`institution/u1`) is
   exactly the split S-1/S-2 unify, so S3 does NOT exclude it (that is the honest
   over the GC-11c spine-blind view).

   Returns:
     {:scheme-histogram          {<scheme> <concept-count> …}  ; canonical-scheme concepts
      :fragmented-identities      [{:identity <keying-value>
                                    :schemes  #{<scheme> …}      ; the >1 distinct schemes
                                    :count    <concept-count>}   ; concepts under that identity
                                   …]                            ; sorted, most concepts first
      :fragmented-identity-count  <count of the above>
      :non-canonical-uri-count    <concepts whose URI has NO canonical scheme>
      :fragmented?                (boolean any identity spans >1 scheme)}

   A clean single-scheme-per-identity graph flags nothing (`:fragmented? false`).
   A genuinely-distinct identity under ONE scheme is never flagged (no false
   fragmentation). Domain-agnostic — no baked field names or entity literals."
  [concepts]
  (let [schemed       (keep (fn [c] (when-let [[scheme k] (uri-scheme+key (:uri c))]
                                      {:scheme scheme :identity k}))
                            concepts)
        non-canonical (- (count concepts) (count schemed))
        histogram     (frequencies (map :scheme schemed))
        fragmented    (->> (group-by :identity schemed)
                           (keep (fn [[ident entries]]
                                   (let [schemes (into #{} (map :scheme) entries)]
                                     (when (> (count schemes) 1)
                                       {:identity ident
                                        :schemes  schemes
                                        :count    (count entries)}))))
                           (sort-by (comp - :count))
                           vec)]
    {:scheme-histogram          histogram
     :fragmented-identities     fragmented
     :fragmented-identity-count (count fragmented)
     :non-canonical-uri-count   non-canonical
     :fragmented?               (boolean (seq fragmented))}))

;; =============================================================================
;; Cross-`:kind` signal — the category-error KEEP-guard's input (K2)
;; =============================================================================

(defn cross-kind-incompatible?
  "K2 (ADR-0003) — true iff the two concepts declare INCOMPATIBLE `:kind`s (one an
   \"entity\", one an \"observation\"). An entity may NEVER be equivalence-merged
   to an observation — a category error, independent of any shared key (100% of
   the pseo incident: an institution entity merged to its outcome observations).

   Keyed PURELY on the declared `:kind` values — NO hardcoded type-name pairs.
   Fires ONLY when BOTH sides expose a `:kind` AND they differ; when `:kind` is
   ABSENT on either side it returns false (the guard falls through — it does NOT
   guess a kind). The `:kind` is stamped onto a draft/concept from its declared
   entity-type (`extract/canonicalize-drafts`); a plain entity-type omits it and
   is treated as absent HERE (no default) so a kind-less legacy pair is
   behavior-preserving."
  [a b]
  (let [ka (:kind a) kb (:kind b)]
    (boolean (and (some? ka) (some? kb) (not= ka kb)))))

;; =============================================================================
;; The cascade
;; =============================================================================

(defn run-cascade
  "Run one candidate pair through the cascade. Pure function — returns a
   verdict map carrying the tier that closed the verdict, the verdict
   (:merge / :distinct / :skip / :requires-review), the equivalence
   :kind (when :merge), and a structured :reason for adversarial review.

   Options:
     :string-merge-threshold     JW ≥ this → MERGE without LLM (default 0.95)
     :string-ambiguity-lo        JW < this → :below-band :distinct (default 0.78)
     :lsh-jaccard-min            Jaccard < this → :skip via LSH (default 0.30)
     :llm-fn                     1-arg fn taking the {a-label / a-desc / b-label
                                 / b-desc / kind-hint} map; the REAL judge. K1:
                                 defaults to `nil` (NO silent mock) — with no
                                 judge T9 surfaces :requires-review, never merges.
                                 `mock-llm-verdict` is injected explicitly in tests.
     :llm-budget                 max LLM calls; when 0 / non-positive / exhausted,
                                 T9 surfaces :requires-review (never silently merges)
     :llm-counter                atom holding LLM-call count for cost discipline
     :disjoint-pair-fn           (a-uri b-uri) → boolean — the T1 guard's
                                 disjointness check (closed over the S07
                                 `:ontology/axioms` projection by the caller)

   Returns a map with at least:
     {:tier <tier-keyword>
      :verdict :merge|:distinct|:skip|:requires-review
      :kind   <equiv-kind>   (when :merge)
      :reason <reason-keyword>}"
  [{:keys [a b
           string-merge-threshold string-ambiguity-lo lsh-jaccard-min
           llm-fn llm-budget llm-counter disjoint-pair-fn]
    :or {string-merge-threshold 0.95
         string-ambiguity-lo 0.78
         lsh-jaccard-min 0.30
         ;; K1 — NO silent mock default. A T9 MERGE is possible ONLY when a REAL
         ;; judge is EXPLICITLY injected via `:llm-fn` (the mock is a TEST tool,
         ;; injected explicitly). With no judge, T9 KEEPs the pair as
         ;; :requires-review — the cascade never merges via a default mock.
         llm-fn nil
         disjoint-pair-fn (constantly false)}}]
  (let [a-uri (:uri a) b-uri (:uri b)
        a-lab (:label a) b-lab (:label b)
        a-desc (:description a) b-desc (:description b)
        a-type (:type a) b-type (:type b)
        descs-disagree? (descriptions-disagree? a-desc b-desc)]
    (cond
      ;; T1 — Disjointness KEEP-guard. FIRST gate. NEVER calls the LLM.
      (disjoint-pair-fn a-uri b-uri)
      {:tier :disjointness-guard :verdict :distinct :reason :disjointness-guard
       :detail "concepts under disjoint classes — KEEP without further tiers"}

      ;; T-cross-kind — the STRUCTURAL category-error KEEP-guard (K2). An entity
      ;; may NEVER be equivalence-merged to an observation. Placed with the other
      ;; structural KEEP-guards, BEFORE T5 type-blocking AND any LLM tier, so a
      ;; cross-kind pair is KEPT (deciding-tier :cross-kind-guard) regardless of
      ;; any shared key / equal label. Fires ONLY when BOTH sides declare a
      ;; `:kind` and they are incompatible; kind-absent on either side falls
      ;; through (no guess — see `cross-kind-incompatible?`).
      (cross-kind-incompatible? a b)
      {:tier :cross-kind-guard :verdict :distinct :kind :keep
       :reason :kind-mismatch
       :detail (str "incompatible declared kinds — one entity, one observation; "
                    "an entity may never be equivalence-merged to an observation: "
                    (pr-str (:kind a)) " vs " (pr-str (:kind b)))}

      ;; T2 — Number guard
      (number-difference? a-lab b-lab)
      {:tier :number-guard :verdict :distinct :reason :number-difference
       :detail (str "labels carry different numeric tokens: "
                    (pr-str (re-seq #"\d+" a-lab)) " vs "
                    (pr-str (re-seq #"\d+" b-lab)))}

      ;; T3 — Negation guard
      (negation-difference? a-lab b-lab)
      {:tier :negation-guard :verdict :distinct :reason :negation-difference
       :detail "labels are a polarity-flip pair"}

      ;; T4 — Entropy gate
      (or (low-info-label? a-lab) (low-info-label? b-lab))
      {:tier :entropy-gate :verdict :skip :reason :low-information
       :detail "label too short or stop-word-only"}

      ;; T5 — Type-based blocking
      (and a-type b-type (not= a-type b-type))
      {:tier :type-blocking :verdict :distinct :reason :type-mismatch
       :detail (str "types differ: " (pr-str a-type) " vs " (pr-str b-type))}

      ;; T-identity — same-scheme identity KEEP-guard. Same canonical keying
      ;; scheme (shared URI type-prefix) + DIFFERENT canonical URIs = distinct
      ;; key values = distinct identities → KEEP. Fixes the cohort-year blind
      ;; spot (identical labels; the discriminating value lives in the URI,
      ;; unseen by T2/T6). No LLM. Fires ONLY on a shared type-prefix, so a
      ;; different-scheme cross-source pair falls through to the real tiers
      ;; below (the boundary that preserves legitimate cross-source merges).
      (let [pa (uri-type-prefix a-uri) pb (uri-type-prefix b-uri)]
        (and (seq pa) (= pa pb) (not= a-uri b-uri)))
      {:tier :identity-keying-guard :verdict :distinct :kind :keep
       :reason :identity-values
       :detail "same canonical keying scheme (shared URI type-prefix), different key values — distinct identities"}

      ;; T6 — Exact normalization (with desc agreement)
      (and (= (normalize-label a-lab) (normalize-label b-lab))
           (not descs-disagree?))
      {:tier :exact-normalization :verdict :merge
       :kind (or (:kind-hint a) (:kind-hint b) :same-as)
       :reason :exact-normalization
       :detail "labels equal after NFC + lowercase + ws collapse; descs agree"}

      :else
      (let [jacc (blocking-jaccard a-lab b-lab)
            norm-equal? (= (normalize-label a-lab) (normalize-label b-lab))]
        (if (and (not norm-equal?) (< jacc lsh-jaccard-min))
          ;; T7 — LSH blocking
          {:tier :lsh-blocking :verdict :skip :reason :no-shared-shingles
           :detail (format "Jaccard %.3f below %.3f" jacc lsh-jaccard-min)}

          (let [jw (jaro-winkler-similarity (normalize-label a-lab)
                                            (normalize-label b-lab))]
            (cond
              ;; T8a — string-similarity-high
              (and (>= jw string-merge-threshold) (not descs-disagree?))
              {:tier :string-similarity-high :verdict :merge
               :kind (or (:kind-hint a) (:kind-hint b) :equivalent-class)
               :reason :string-similarity-high
               :detail (format "JW %.3f ≥ merge threshold %.3f" jw string-merge-threshold)}

              ;; T8b — string-similarity-low
              (< jw string-ambiguity-lo)
              {:tier :string-similarity-low :verdict :distinct :reason :below-band
               :detail (format "JW %.3f below ambiguity band %.3f" jw string-ambiguity-lo)}

              :else
              ;; T9 — LLM verdict (the only LLM tier). K1: a MERGE here is
              ;; possible ONLY when a REAL judge (`:llm-fn`) is injected AND
              ;; budget remains. Otherwise the pair is KEPT and surfaced as
              ;; :requires-review — NEVER merged by a silent default mock (the
              ;; pseo incident: 138 entity→observation merges decided by a mock
              ;; at budget 0). The KEEP condition is WIDENED to cover: (a) no
              ;; real judge, (b) a zero / non-positive budget, (c) an exhausted
              ;; budget. Only a real judge WITH remaining budget increments the
              ;; counter (creating one if absent) and calls the judge.
              (let [budget-ok? (or (nil? llm-budget)          ; unbounded
                                   (and (pos? llm-budget)      ; positive budget
                                        (or (nil? llm-counter)
                                            (< @llm-counter llm-budget))))]
                (cond
                  ;; zero / non-positive / exhausted budget → KEEP (:budget)
                  (not budget-ok?)
                  {:tier :llm-budget-exhausted :verdict :requires-review
                   :reason :budget :detail "LLM budget exhausted"}

                  ;; no real judge injected → KEEP (:no-judge). NEVER the mock.
                  (nil? llm-fn)
                  {:tier :requires-review :verdict :requires-review
                   :reason :no-judge
                   :detail "no real LLM judge supplied — T9 pair KEPT for review"}

                  ;; real judge + remaining budget → the ONLY merge-capable path
                  :else
                  (let [counter (or llm-counter (atom 0))
                        _ (swap! counter inc)
                        llm (llm-fn {:a-label a-lab :a-desc a-desc
                                     :b-label b-lab :b-desc b-desc
                                     :kind-hint (or (:kind-hint a) (:kind-hint b))})]
                    (assoc llm :tier :llm-verdict)))))))))))

;; =============================================================================
;; Slice I — verdict → STRUCTURED evidence (root-traceable observability)
;; =============================================================================
;;
;; A recorded equivalence must explain WHY it merged FROM THE STORE ALONE (no
;; concept replay). This PURE fn projects a cascade verdict + the compared
;; endpoints into the structured `:evidence` map both emission sites (the
;; reconcile `record-window-equivalences!` path AND the `run-dedup-cascade`
;; command) attach to `:ontology/equivalence-recorded`. Additive observability
;; only — it reads the verdict, it does NOT decide anything.

(defn verdict->evidence
  "Build the STRUCTURED equivalence `:evidence` map from a cascade `verdict` + the
   compared endpoints. Carries the deciding `:tier`, the `:kind`, the `:verdict`,
   the structured `:reason`, the human-readable `:detail` (scores/labels ride
   here), an optional numeric `:score`, and the `:compared` endpoints (uris +
   best-effort labels). Pure; label args are nil-safe."
  [verdict {:keys [source-uri target-uri source-label target-label]}]
  {:deciding-tier (:tier verdict)
   :kind          (:kind verdict)
   :verdict       (:verdict verdict)
   :reason        (:reason verdict)
   :detail        (:detail verdict)
   :score         (:score verdict)
   :compared      {:source-uri   source-uri
                   :target-uri   target-uri
                   :source-label source-label
                   :target-label target-label}})

;; =============================================================================
;; Pure pre-filter — the cheap, projection-independent tiers as a PURE fn
;; =============================================================================
;;
;; DTscale-1: at scale the dominant dedup cost was dispatching a COMMAND per
;; blocked pair, each re-projecting `:ontology/axioms`. The cheap tiers (T1
;; disjointness, T2 number, T3 negation, T4 entropy, T5 type, T7 LSH-jaccard)
;; decide the vast majority of blocked pairs and need NO LLM and NO event-store
;; write to do so. This fn lifts EXACTLY those tiers out of the command path so
;; the stage can resolve them with no command / no projection / no events.
;;
;; It returns a TERMINAL verdict map (the same shape `run-cascade` returns for
;; those tiers — same `:tier`/`:verdict`/`:reason`) for a pair the cheap tiers
;; decide, or `nil` when the pair SURVIVES to the full cascade. A `nil`
;; (surviving) pair is exactly the set the cascade resolves at T6 (exact-norm
;; MERGE), T8 (string-similarity), or T9 (LLM) — the tiers that emit events or
;; cost an LLM call. The verdict for a surviving pair is therefore UNCHANGED
;; from the pre-fix cascade: the survivor runs the full `run-cascade`, whose
;; T1–T5/T7 gates are no-ops for it (the pre-filter already confirmed none
;; fire) and which then reaches the SAME T6/T8/T9 verdict it always did.
;;
;; Verdict-invariance with the full cascade is the load-bearing property:
;;   - T1 disjointness is honored HERE too (when the caller threads the
;;     projected `:disjointness-map`), so a disjoint pair never leaks past as
;;     a survivor and never gets a different tier than the cascade's T1.
;;   - The cascade evaluates T1→T7 in order; this fn evaluates the SAME
;;     predicates in the SAME order, so the deciding tier matches.

(defn prefilter-verdict
  "PURE pre-filter over a candidate pair. Decides the projection-independent
   cheap tiers (T1 disjointness — when a `:disjointness-map` is supplied — plus
   T2 number, T3 negation, T4 entropy, T5 type, T7 LSH-jaccard) with NO I/O,
   returning the terminal verdict map. Returns `nil` when the pair SURVIVES —
   i.e. it must go to the full `run-cascade` (T6 merge / T8 similarity / T9
   LLM), where events/LLM cost live.

   Options:
     :a / :b              the candidate concept maps (`:uri :label :description
                          :type :broader`)
     :disjointness-map    OPTIONAL per-section disjointness map (the stage
                          projects `:ontology/axioms` ONCE and threads it). When
                          present, the T1 guard fires here; when absent, T1 is
                          deferred to the full cascade for surviving pairs.
     :lsh-jaccard-min     T7 floor (default 0.30 — matches `run-cascade`)"
  [{:keys [a b disjointness-map lsh-jaccard-min]
    :or {lsh-jaccard-min 0.30}}]
  (let [a-lab (:label a) b-lab (:label b)
        a-type (:type a) b-type (:type b)
        a-uri (:uri a) b-uri (:uri b)]
    (cond
      ;; T1 — disjointness (only when the stage threaded the projected map)
      (and disjointness-map
           (disjoint-under-axioms? disjointness-map
                                   (:broader a []) (:broader b [])))
      {:tier :disjointness-guard :verdict :distinct :reason :disjointness-guard
       :detail "concepts under disjoint classes — KEEP without further tiers"}

      ;; T-cross-kind — mirrors run-cascade's category-error KEEP-guard (K2) at
      ;; the SAME position so the prefilter/cascade verdict-invariance holds: a
      ;; cross-kind pair is KEPT HERE (never SURVIVES as nil to the cascade's
      ;; merge tiers). Fires ONLY when BOTH sides declare an incompatible `:kind`.
      (cross-kind-incompatible? a b)
      {:tier :cross-kind-guard :verdict :distinct :kind :keep
       :reason :kind-mismatch
       :detail (str "incompatible declared kinds — one entity, one observation; "
                    "an entity may never be equivalence-merged to an observation: "
                    (pr-str (:kind a)) " vs " (pr-str (:kind b)))}

      ;; T2 — number guard
      (number-difference? a-lab b-lab)
      {:tier :number-guard :verdict :distinct :reason :number-difference
       :detail (str "labels carry different numeric tokens: "
                    (pr-str (re-seq #"\d+" a-lab)) " vs "
                    (pr-str (re-seq #"\d+" b-lab)))}

      ;; T3 — negation guard
      (negation-difference? a-lab b-lab)
      {:tier :negation-guard :verdict :distinct :reason :negation-difference
       :detail "labels are a polarity-flip pair"}

      ;; T4 — entropy gate
      (or (low-info-label? a-lab) (low-info-label? b-lab))
      {:tier :entropy-gate :verdict :skip :reason :low-information
       :detail "label too short or stop-word-only"}

      ;; T5 — type-based blocking
      (and a-type b-type (not= a-type b-type))
      {:tier :type-blocking :verdict :distinct :reason :type-mismatch
       :detail (str "types differ: " (pr-str a-type) " vs " (pr-str b-type))}

      ;; T-identity — same-scheme identity KEEP-guard (mirrors run-cascade,
      ;; placed AFTER T5 and BEFORE the exact-normalization survivor path). A
      ;; same-scheme different-URI pair is KEPT here instead of surviving to the
      ;; full cascade's T6 merge. Fires ONLY on a shared type-prefix, so a
      ;; different-scheme pair still survives to the real tiers (the boundary).
      (let [pa (uri-type-prefix a-uri) pb (uri-type-prefix b-uri)]
        (and (seq pa) (= pa pb) (not= a-uri b-uri)))
      {:tier :identity-keying-guard :verdict :distinct :kind :keep
       :reason :identity-values
       :detail "same canonical keying scheme (shared URI type-prefix), different key values — distinct identities"}

      ;; T7 — LSH jaccard floor. ONLY when the labels are NOT exact-normalize-
      ;; equal (an exact-norm-equal pair is a T6 candidate that MUST survive to
      ;; the cascade even if its Jaccard somehow dipped — mirrors run-cascade's
      ;; `(and (not norm-equal?) (< jacc ...))` ordering).
      (let [norm-equal? (= (normalize-label a-lab) (normalize-label b-lab))]
        (and (not norm-equal?)
             (< (blocking-jaccard a-lab b-lab) lsh-jaccard-min)))
      {:tier :lsh-blocking :verdict :skip :reason :no-shared-shingles
       :detail (format "Jaccard %.3f below %.3f"
                       (blocking-jaccard a-lab b-lab) lsh-jaccard-min)}

      ;; SURVIVES — T6 / T8 / T9 candidate; the full cascade decides it.
      :else nil)))

;; =============================================================================
;; Disjointness lookup helper — used by the defcommand to wire S07 axioms in
;; =============================================================================

(defn disjoint-under-axioms?
  "Given the S07 axioms map for an ontology-id and the two candidates'
   `:broader` URI vectors, return TRUE when the cascade's T1 guard should
   fire — i.e. ANY pair of broader URIs across the two candidates is in
   the disjointness projection.

   Pure — caller projects the axioms map ahead of time, passes it in."
  [disjointness-map a-broader b-broader]
  (boolean
   (some (fn [ab]
           (some (fn [bb]
                   (when-let [siblings (get disjointness-map ab)]
                     (contains? siblings bb)))
                 b-broader))
         a-broader)))
