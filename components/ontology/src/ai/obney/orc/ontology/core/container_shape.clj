(ns ai.obney.orc.ontology.core.container-shape
  "MT-1 — deterministic, domain/format-agnostic structural shape classification of
   a source CONTAINER (a table/sheet). Reads ONLY structure — the header, a small
   REAL sample, and the row count — and names no column. Separates the MEANINGFUL
   shapes (entity / long-form / wide-stats) from the NOISE shapes (bridge /
   reference) so container selection (MT-2) keeps the meaningful containers and
   drops the noise, replacing the blind first-N-alphabetical take.

   Thresholds + the key/element/value role heuristics are grounded in the real
   O*NET signal separation measured in the MT-1 prototype:
     - entity keys read distinct-ratio ~1.0 (Occupation Data SOC = 1.0);
     - long-form/bridge keys read <=0.8 (Knowledge SOC = 0.03) — a wide gap;
     - a NUMERIC near-unique column (Standard Error, Data Value) is a MEASURE, not
       a key — so key detection excludes numeric columns;
     - a bridge (Abilities to Work Activities) has no unique key AND no measure;
     - a tiny table (Scales Reference = 32 rows) is a lookup/reference dictionary.
   An entity-SHAPED reference (Content Model Reference: unique id + name + desc,
   not tiny) is structurally indistinguishable from a real entity, so it is KEPT
   as :entity and left for MT-2's relevance rank to drop — NOT dropped here."
  (:require [clojure.string :as str]))

(def unique-key-threshold
  "A NON-numeric column whose sampled distinct-ratio is at/above this is a unique
   identifier (one row per entity). The entity/non-entity gap is wide, so 0.9 is a
   safe separator. PUBLIC so the CROSS-container reference signal (container-select)
   reuses the SAME notion of an entity-key column — one definition, no drift between
   the single-container shape verdict and the cross-container overlap analysis." 0.9)

(def numeric-threshold
  "A column at/above this numeric fraction is a numeric measure/value column. PUBLIC
   so the reference signal's measure-column count (container-select) reads measures
   with the IDENTICAL threshold the shape classifier uses — one definition, no drift." 0.9)

(def ^:private tiny-row-count
  "At/below this row count a container is a lookup/reference dictionary, not a real
   entity set." 50)

(def ^:private wide-stats-min-measures
  "An entity-shaped container carrying at least this many numeric measure columns is
   wide-stats (many measures for one subject) rather than a plain entity." 5)

(defn numeric-like?
  "Is `v` a number, or a string that is entirely a (optionally signed/decimal)
   numeral? The numeric-fraction predicate the shape thresholds read. PUBLIC so the
   exact-stats fold (container-select) shares the EXACT same notion — one definition,
   no drift between the sample path and the whole-container fold."
  [v]
  (or (number? v)
      (and (string? v) (re-matches #"\s*-?\d+(?:\.\d+)?\s*" v) true)))

(defn- column-stats
  "Per-column {:col :distinct-ratio :numeric-frac} over the sample (distinct-ratio
   is distinct-nonnil / sample-size; numeric-frac is over non-nil values)."
  [header sample]
  (let [n (max 1 (count sample))]
    (mapv (fn [h]
            (let [vals (remove nil? (map #(get % h) sample))
                  c (count vals)]
              {:col h
               :distinct-ratio (/ (count (distinct vals)) (double n))
               :numeric-frac (if (pos? c)
                               (/ (count (filter numeric-like? vals)) (double c))
                               0.0)}))
          header)))

(defn classify-from-stats
  "The DECISION rules — classify a container from its per-column `:stats` (the
   `column-stats`/`exact-container-stats` shape: a vector of
   `{:col :distinct-ratio :numeric-frac}`) + its `:row-count`. This is the body of
   `classify-container-shape` that runs AFTER the statistics are computed, exposed as
   a `:stats`-consuming entry point so the WHOLE-container exact-stats path
   (container-select) reuses the IDENTICAL rules (no duplication, byte-identical
   verdicts for the same stats+row-count). Returns
   `{:shape :entity|:long-form|:wide-stats|:bridge|:reference
     :keep? boolean
     :roles {…}          ;; :key for entity/wide-stats; :key/:element/:value for long-form
     :stats [col-stat …]}`. Pure + total — never throws; empty stats → :bridge, dropped."
  [{:keys [stats row-count]}]
  (let [;; a KEY is a NON-numeric near-unique column (a numeric near-unique column
        ;; — a measure — is NOT a key; the MT-1 prototype nuance).
        key-cols (filter #(and (>= (:distinct-ratio %) unique-key-threshold)
                               (< (:numeric-frac %) numeric-threshold))
                         stats)
        measure-cols (filter #(>= (:numeric-frac %) numeric-threshold) stats)
        non-numeric (remove #(>= (:numeric-frac %) numeric-threshold) stats)
        has-key? (seq key-cols)
        has-measure? (seq measure-cols)
        tiny? (and row-count (<= row-count tiny-row-count))
        result
        (cond
          ;; entity-shaped: a unique non-numeric key present
          has-key?
          (cond
            tiny? {:shape :reference :keep? false}
            (>= (count measure-cols) wide-stats-min-measures)
            {:shape :wide-stats :keep? true :roles {:key (:col (first key-cols))}}
            :else {:shape :entity :keep? true :roles {:key (:col (first key-cols))}})
          ;; no unique key but a numeric value → long-form (repeating key × element → value)
          has-measure?
          (let [ranked (sort-by :distinct-ratio non-numeric)]
            {:shape :long-form :keep? true
             :roles {:key (:col (first ranked))       ; repeats most → the entity key
                     :element (:col (last ranked))    ; varies most → the element/label
                     :value (:col (first measure-cols))}})
          ;; no key, no measure → a pairing/bridge (an EDGE, not an entity table)
          :else {:shape :bridge :keep? false})]
    (assoc result :stats stats)))

(defn classify-container-shape
  "Classify a container from its structural facts
   `{:header [col …] :sample [{col val} …] :row-count n}`. Computes `column-stats`
   over the sample then defers to `classify-from-stats`. Returns
   `{:shape :entity|:long-form|:wide-stats|:bridge|:reference
     :keep? boolean
     :roles {…}          ;; :key for entity/wide-stats; :key/:element/:value for long-form
     :stats [col-stat …]}`. Pure + total — never throws; an empty/degenerate
   container classifies as :bridge (nothing to extract), dropped."
  [{:keys [header sample row-count]}]
  (classify-from-stats {:stats (column-stats header sample) :row-count row-count}))
