(ns ai.obney.orc.ontology.core.identity-resolution
  "SL-B1 (ADR-0005) — RESOLVE identity IN MEMORY, before any landing event.

   The accretion path used to LAND a source's drafts and only THEN reconcile the
   landed delta (`reconcile-drafts!` PROBE→GATE→LAND→RECONCILE). That leaves a
   window — a crash / failure after LAND but before RECONCILE strands physically-
   landed, un-reconciled concepts. ADR-0005 inverts it: each draft's identity is
   RESOLVED in memory — blocked against the persisted blocking index (which
   reflects the whole accreted graph) AND against the other drafts already
   resolved in this batch — and only the resolved result is committed. Nothing
   un-reconciled is ever visible.

   This namespace is the RESOLVER — the pure, chunk-ready core. It emits NO
   events; it reads the persisted blocking index (a projection) + the in-memory
   drafts and returns per-draft identity decisions. `reconcile_subbehavior.clj`'s
   `resolve-then-commit!` drives it and commits the resolved result by REUSING the
   proven landing + equivalence machinery (no fork).

   ## Reuse, not fork (Discipline #8)
   - `dedup/concept-band-keys` computes a draft's blocking bands (the SAME pure fn
     the persisted index fold calls per landed concept) — so an UN-landed draft's
     neighborhood is its computed bands looked up in the persisted index buckets.
   - `dedup/prefilter-verdict` + `dedup/run-cascade` adjudicate a draft-vs-landed
     (or draft-vs-draft) pair — already pure over the light-concept shape
     `{:uri :label :description :type :broader}`, which a draft map satisfies. The
     SL-B1 spike proved a draft-vs-landed verdict is byte-identical to the
     landed-vs-landed verdict the post-land cascade computes.
   - Verdict semantics are UNCHANGED here.

   ## Chunk-ready for SL-B2 (windows + resume)
   The batch is resolved in a DETERMINISTIC order (by draft `:uri`) and each
   draft's resolved light concept is threaded forward as `batch-resolved`, so a
   later draft can merge into an earlier same-batch mint (intra-batch dedup). B2
   chunks this by carrying `batch-resolved` across windows; the order key makes a
   chunked run reproduce an un-chunked one."
  (:require [ai.obney.orc.ontology.core.dedup-cascade :as dedup]
            [clojure.set :as set]
            [clojure.string]))

;; ---------------------------------------------------------------------------
;; Edge-sourced :broader fold (the spike's flagged risk)
;; ---------------------------------------------------------------------------

(def ^:private broader-predicates
  "Relationship predicates that denote a taxonomic broader (skos:broader). The T1
   disjointness guard reads a concept's `:broader`; when a draft's broader arrives
   as an in-batch RELATIONSHIP-draft (not yet landed, so not on the light
   concept's `:broader`), the T1 verdict would DIVERGE from the whole-graph path
   (where the concepts projection folds the edge into `:broader`). Folding the
   in-batch broader edges into the draft's `:broader` BEFORE resolving restores
   parity. Matched case-insensitively on the predicate's local name so both
   `\"skos:broader\"` and `\"broader\"` count; names no domain."
  #{"skos:broader" "broader"})

(defn- broader-edge?
  [predicate]
  (when predicate
    (let [p (clojure.string/lower-case (str predicate))
          local (last (clojure.string/split p #"[:/#]"))]
      (contains? broader-predicates (or local p)))))

(defn fold-in-batch-broader
  "Fold each draft's OWN in-batch `skos:broader` relationship-drafts into its
   `:broader` set — the risk the SL-B1 spike flagged. A relationship-draft
   `{:source-uri d :predicate \"skos:broader\" :target-uri parent}` means `d`'s
   broader is `parent`; if `parent` has not landed yet it is not on `d`'s light
   concept, so T1 (which reads `:broader`) would read a DIFFERENT broader set than
   the whole-graph path. Returns the concept-drafts with `:broader` unioned from
   both the draft's existing `:broader` and its in-batch broader edges. Pure."
  [concept-drafts relationship-drafts]
  (let [by-source (reduce (fn [m {:keys [source-uri target-uri predicate]}]
                            (if (and (broader-edge? predicate) source-uri target-uri)
                              (update m source-uri (fnil conj #{}) target-uri)
                              m))
                          {}
                          (or relationship-drafts []))]
    (mapv (fn [d]
            (let [edge-broader (get by-source (:uri d))]
              (if (seq edge-broader)
                (assoc d :broader (set/union (set (:broader d)) edge-broader))
                d)))
          concept-drafts)))

;; ---------------------------------------------------------------------------
;; Neighborhood of an UN-landed draft in the persisted index
;; ---------------------------------------------------------------------------

(defn draft-light
  "Coerce a draft to the cascade's light-concept shape — BYTE-IDENTICAL to
   `read_models/blocking-index-coerce-light` and `current-graph-concepts` (so a
   draft-vs-landed comparison feeds the cascade the same shapes a landed-vs-landed
   comparison does). `:broader` is vectorized only when present."
  [draft]
  ;; K2 — `:kind` (+ `:type`) ride the light concept so the cross-kind KEEP-guard
  ;; reads them off both draft-vs-draft and draft-vs-landed comparisons. `select-keys`
  ;; OMITS an absent `:kind`, so a kind-less draft's light shape stays byte-identical
  ;; to a legacy concept's — the guard falls through (no phantom nil).
  (cond-> (select-keys draft [:uri :label :description :type :kind])
    (seq (:broader draft)) (assoc :broader (vec (:broader draft)))))

(defn draft-neighbors-in-index
  "The set of LANDED light concepts an un-landed `draft` would be compared against:
   compute the draft's band-keys in memory (`dedup/concept-band-keys`, the SAME fn
   the index fold calls) and union the bucket occupants across those bands from the
   PERSISTED `index`, resolved to their light concepts via `:by-uri`, dropping the
   draft's own URI echo. This reproduces `rm/candidate-neighborhood` for a URI that
   is not yet in the store."
  [index ontology-id draft]
  (let [{:keys [buckets by-uri]} (get index ontology-id)
        draft-uri (:uri draft)
        bands (dedup/concept-band-keys (select-keys draft [:uri :label]))]
    (into #{}
          ;; TP1-S1 pre-block: after the self-URI drop and BEFORE `keep by-uri`,
          ;; drop every same-canonical-scheme occupant. Such a pair is exactly
          ;; what the W3 keying-guard would terminally KEEP `:distinct` — so it is
          ;; never resolved to a light concept nor scored (cost-not-outcome). A
          ;; different-/nil-prefix occupant survives, preserving cross-source
          ;; merging.
          (comp (mapcat #(get buckets %))
                (remove #(= draft-uri %))
                (remove #(dedup/same-canonical-scheme? draft-uri %))
                (keep by-uri))
          bands)))

;; ---------------------------------------------------------------------------
;; Resolve ONE draft
;; ---------------------------------------------------------------------------

(defn resolve-draft
  "Resolve ONE in-memory `draft`'s identity against (the persisted `index` +
   `batch-resolved`, the light concepts of the drafts already resolved in this
   batch). Emits NO events.

   Blocks the draft against `(index-neighbors ∪ batch-resolved)`, runs the cheap
   `prefilter-verdict` (a terminal :distinct/:skip short-circuits without the full
   cascade) and, for survivors, the full `run-cascade` (`:llm-budget` 0 —
   deterministic). Collects EVERY candidate the cascade adjudged `:merge` (not
   just the first) so the committed equivalence set matches the whole-graph
   cascade's, which records an equivalence for each merging pair.

   Returns:
     {:uri <draft-uri>
      :decision :merge-into | :mint-new
      :merges [{:target-uri <uri> :verdict <cascade-verdict>} ...]   ; [] on mint
      :requires-review [{:target-uri <uri> :verdict <cascade-verdict>} ...]}
   `:decision` is `:merge-into` when ≥1 merge candidate was found, else
   `:mint-new`. The merges are ordered by candidate `:uri` for determinism.

   K1 — the cascade runs with `:llm-budget 0` and NO judge, so a T9 (LLM-tier)
   pair is KEPT as `:requires-review` (never merged by a mock). Such KEPT pairs
   are collected on `:requires-review` and SURFACED (counted up by
   `resolve-then-commit!`), never silently dropped — the draft still lands
   distinct (it is not on `:merges`, so no equivalence is recorded)."
  [index ontology-id draft batch-resolved disjointness]
  (let [neighbors (draft-neighbors-in-index index ontology-id draft)
        candidates (->> (concat neighbors batch-resolved)
                        (remove #(= (:uri draft) (:uri %)))
                        (distinct)
                        (sort-by :uri))
        light (draft-light draft)
        adjudged (mapv (fn [cand]
                         (let [pf (dedup/prefilter-verdict
                                   {:a light :b cand :disjointness-map disjointness})
                               v (if pf
                                   pf
                                   (dedup/run-cascade {:a light :b cand :llm-budget 0}))]
                           {:target-uri (:uri cand) :verdict v}))
                       candidates)
        merges (filterv #(= :merge (:verdict (:verdict %))) adjudged)
        requires-review (filterv #(= :requires-review (:verdict (:verdict %))) adjudged)]
    {:uri (:uri draft)
     :decision (if (seq merges) :merge-into :mint-new)
     :merges merges
     :requires-review requires-review}))

;; ---------------------------------------------------------------------------
;; Resolve the WHOLE batch (deterministic, chunk-ready)
;; ---------------------------------------------------------------------------

(defn resolve-batch
  "Resolve a whole source's `concept-drafts` against the persisted `index` in ONE
   batch (SL-B1; SL-B2 windows this). Deterministic order (by draft `:uri`) so a
   later draft can merge into an earlier same-batch mint AND so a chunked B2 run
   reproduces this un-chunked run. Each resolved draft's light concept is threaded
   forward as `batch-resolved`.

   `pre-existing-uris` marks which draft URIs already resolve in the graph (an
   exact-URI re-mint — a cross-source canonical collision). An exact-URI draft is
   NOT equivalence-eligible: at commit it collapses onto the existing node via the
   landing union-fold (its URI is not in the landing-delta, so the whole-graph
   reconcile would not re-block it either) — so its `:merges` are cleared. Only a
   genuinely-NEW draft (URI absent from the pre-existing graph) contributes
   equivalences, mirroring the whole-graph reconcile's `delta = new URIs`.

   `concept-drafts` are expected already broader-folded (`fold-in-batch-broader`).

   Returns:
     {:decisions [<resolve-draft result> ...]   ; in resolved (uri-sorted) order
      :order     [<uri> ...]                     ; the deterministic resolution order
      :mint-count <int>
      :merge-count <int>}"
  [index ontology-id concept-drafts pre-existing-uris disjointness]
  (let [pre (set pre-existing-uris)
        ordered (sort-by :uri (or concept-drafts []))]
    ;; SL-B4 — the intra-batch neighborhood is a BUCKETED lookup, mirroring the
    ;; persisted index's band-key buckets, NOT a flat scan of every prior draft.
    ;; `batch-buckets` maps each band key to the light concepts of the already-
    ;; resolved drafts landing in it; a draft's in-batch candidates are the union
    ;; of its OWN band buckets. This makes intra-batch resolution O(draft-bands ×
    ;; bucket) instead of O(batch-size) per draft (the SL-B2 windowing regression:
    ;; a large window's O(window^2) flat scan dominated reconcile at ~95% — SL-B4
    ;; benchmark). It is byte-identical to the flat scan: a merge candidate MUST
    ;; share a band key (the LSH blocking premise every other path — the persisted
    ;; index neighbors, the retired whole-graph `lsh-candidate-pairs` — already
    ;; relies on), so the band-disjoint drafts the flat scan also visited never
    ;; yielded a merge. This mirrors, in-batch, exactly what `draft-neighbors-in-
    ;; index` does against the committed index (so a window-of-1 run — where the
    ;; batch is empty and ALL dedup flows through the committed index — and an
    ;; un-chunked run resolve the SAME neighborhoods; the chunk-invariance gate).
    (loop [[d & more] ordered
           batch-buckets {}
           decisions []]
      (if (nil? d)
        (let [decisions (vec decisions)]
          {:decisions decisions
           :order (mapv :uri decisions)
           :mint-count (count (filter #(= :mint-new (:decision %)) decisions))
           :merge-count (count (filter #(= :merge-into (:decision %)) decisions))})
        (let [d-bands (dedup/concept-band-keys (select-keys d [:uri :label]))
              ;; the in-batch neighborhood: the light concepts of already-resolved
              ;; drafts sharing ANY band key with `d` (deduped; resolve-draft
              ;; re-sorts + removes the self echo).
              batch-neighbors (into [] (comp (mapcat #(get batch-buckets %)) (distinct))
                                    d-bands)
              raw (resolve-draft index ontology-id d batch-neighbors disjointness)
              ;; exact-URI re-mints collapse at land (not in the landing-delta) →
              ;; not equivalence-eligible; clear their merges + mark the decision.
              exact? (contains? pre (:uri d))
              decision (if exact?
                         {:uri (:uri d) :decision :mint-new :merges [] :exact-uri? true}
                         raw)
              d-light (draft-light d)]
          (recur more
                 ;; add `d` to each of its band buckets so a LATER band-sharing
                 ;; draft finds it (a feature-less label yields no bands → it joins
                 ;; no bucket, exactly as the persisted index excludes it).
                 (reduce (fn [bb bk] (update bb bk (fnil conj []) d-light))
                         batch-buckets d-bands)
                 (conj decisions decision)))))))
