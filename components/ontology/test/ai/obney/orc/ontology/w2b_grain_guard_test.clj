(ns ai.obney.orc.ontology.w2b-grain-guard-test
  "W2b — the observation grain-conformance gate (composite-tuple over-reification).

   W2a made the observation grain a DECLARED contract (`:kind \"observation\"` +
   the grain-tuple as `:uri-keying-fields`). W2b adds the deterministic,
   per-container, PRE-canonicalize gate that catches an author who OVER-REIFIES —
   mints far more distinct observation URIs than the declared grain-TUPLE has
   distinct values — and RE-ASKS (never mutates the model-spec; ADR-0003).

   The sound rule GENERALIZES the wide-stats single-key guard to the COMPOSITE
   declared grain-tuple:

     distinct(author observation URIs)
        <= distinct(declared grain-TUPLE over the stream) x distinct-types x slack

   - Over-reification: author mints ~one URI per ROW while the declared grain-tuple
     has far fewer distinct values → LHS >> RHS → FIRES → re-ask.
   - Clean already-at-grain: author mints one URI per grain-tuple → LHS = RHS →
     PASSES. No false positive.

   The UNSOUND \"distinct-tuples ~ rows\" rule is surfaced only as an ADVISORY
   (`:grain-equals-row?`) — it false-fires on clean at-grain sources, so it NEVER
   affects `:extraction-sane` / never triggers a re-ask.

   Tested through the PUBLIC seams:
     - `rlm-discovery/apply-extraction-transform!` — the `:count-distinct-col`
       COMPOSITE (vector) key accumulation.
     - `extract-subbehavior/apply-transform-for-container-code` — the observation
       branch → the `:grain-guard` report entry + the `:extraction-sane` flat gate.

   Fixtures are domain-agnostic (abstract grain/qualifier/measure columns). Real
   temp CSV streamed via the REAL source tools; transforms are REAL Clojure source
   eval'd in the sandbox."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.java.io :as io]
            [ai.obney.orc.ontology.core.rlm-discovery :as rlm-discovery]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]))

;; =============================================================================
;; Fixtures
;; =============================================================================

;; An OBSERVATION-shaped CSV: a 2-field grain-tuple (G1,G2), a qualifier
;; dimension (DIM) that fans MANY rows per grain-tuple, and one measure (M1).
;; 20 distinct (G1,G2) grain-tuples x 30 DIM values = 600 rows (crosses the
;; guard's 500-row floor with FEW grain-tuples).
(def ^:private obs-rows 600)
(def ^:private obs-grain-tuples 20)   ; 5 G1 x 4 G2

(defn- write-observation-csv!
  "Write a temp observation CSV; returns the absolute path. 20 distinct (G1,G2)
   grain-tuples, fanned across 30 DIM values → 600 rows."
  []
  (let [f (java.io.File/createTempFile "w2b-obs" ".csv")
        path (.getAbsolutePath f)]
    (.deleteOnExit f)
    (with-open [w (io/writer f)]
      (.write w "G1,G2,DIM,M1\n")
      (doseq [i (range obs-rows)]
        (let [t (mod i obs-grain-tuples)]
          (.write w (str "G" (mod t 5) ","
                         "H" (quot t 5) ","
                         "D" (quot i obs-grain-tuples) ","
                         (* i 2) "\n")))))
    path))

;; A ROW-grain (OVER-REIFYING) observation transform: the URI mixes the grain-tuple
;; with the qualifier DIM → one distinct URI per ROW (the incident shape).
(def ^:private over-reify-transform
  "(fn [row]
     {:concept-drafts
      [{:uri (str \"obs:\" (get row \"G1\") \"-\" (get row \"G2\") \"-\" (get row \"DIM\"))
        :label (str (get row \"G1\") \" \" (get row \"G2\") \" \" (get row \"DIM\"))
        :entity-type \"Earnings Observation\"
        :attributes {\"G1\" (get row \"G1\") \"G2\" (get row \"G2\")
                     \"DIM\" (get row \"DIM\") \"M1\" (get row \"M1\")}}]
      :relationship-drafts []})")

;; A GRAIN-grain (CORRECT) observation transform: the URI is a function of the
;; declared grain-tuple ONLY; the qualifier DIM + measure ride as attributes.
(def ^:private at-grain-transform
  "(fn [row]
     {:concept-drafts
      [{:uri (str \"obs:\" (get row \"G1\") \"-\" (get row \"G2\"))
        :label (str (get row \"G1\") \" \" (get row \"G2\"))
        :entity-type \"Earnings Observation\"
        :attributes {\"G1\" (get row \"G1\") \"G2\" (get row \"G2\")
                     \"DIM\" (get row \"DIM\") \"M1\" (get row \"M1\")}}]
      :relationship-drafts []})")

(def ^:private observation-spec
  "A model-spec declaring ONE observation entity-type with a COARSE 2-field
   grain-tuple (G1,G2)."
  {:entity-types
   [{:type "Earnings Observation"
     :kind "observation"
     :uri-keying-fields ["G1" "G2"]}]})

;; An observation container: MT-1 :wide-stats-shaped (to also exercise the
;; precedence rule — observation subsumes the single-key wide-stats guard) AND
;; carrying the source columns as :header so the grain-tuple resolves.
(def ^:private observation-container
  {:name nil
   :shape :wide-stats
   :roles {:key "G1"}
   :header ["G1" "G2" "DIM" "M1"]})

;; =============================================================================
;; Cycle 1 — `apply-extraction-transform!` `:count-distinct-col` COMPOSITE (vector)
;; =============================================================================

(deftest cycle1-count-distinct-col-vector-counts-distinct-tuples-test
  (testing "with a VECTOR :count-distinct-col, the streaming apply accumulates the
            distinct COMPOSITE tuple of the named columns' values and returns
            :distinct-key-count = distinct (G1,G2) TUPLES (NOT rows, NOT per-column)"
    (let [path (write-observation-csv!)
          result (rlm-discovery/apply-extraction-transform!
                  {:descriptor {:type :csv :path path}
                   :transform-source at-grain-transform
                   :count-distinct-col ["G1" "G2"]})]
      (is (= obs-rows (:rows-streamed result)) "the full fixture streams")
      (is (= obs-grain-tuples (:distinct-key-count result))
          "distinct-key-count is the number of distinct (G1,G2) TUPLES"))))

(deftest cycle1-count-distinct-col-string-form-unchanged-test
  (testing "the SINGLE-STRING :count-distinct-col form is byte-identical to before —
            it counts distinct values of the ONE named column (back-compat)"
    (let [path (write-observation-csv!)
          result (rlm-discovery/apply-extraction-transform!
                  {:descriptor {:type :csv :path path}
                   :transform-source at-grain-transform
                   :count-distinct-col "G1"})]
      (is (= obs-rows (:rows-streamed result)))
      (is (= 5 (:distinct-key-count result))
          "G1 alone has 5 distinct values — the single-column count is unchanged")))
  (testing "absent :count-distinct-col → NO :distinct-key-count key (unchanged)"
    (let [path (write-observation-csv!)
          result (rlm-discovery/apply-extraction-transform!
                  {:descriptor {:type :csv :path path}
                   :transform-source at-grain-transform})]
      (is (not (contains? result :distinct-key-count))))))

;; =============================================================================
;; Cycle 2 (load-bearing) — the observation branch fires the SOUND composite-tuple
;; rule: OVER-reification explodes, at-grain PASSES. Precedence: the observation
;; grain-guard SUBSUMES the single-key wide-stats guard (no :wide-stats-guard).
;; =============================================================================

(deftest cycle2-over-reified-observation-explodes-test
  (testing "an OVER-REIFYING observation transform (one URI per ROW = 600 distinct
            URIs) against a declared 2-field grain-tuple with only 20 distinct
            values → :grain-guard {:exploded? true} + :extraction-sane false"
    (let [path (write-observation-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            :transform-source over-reify-transform
                            :container observation-container
                            :model-spec observation-spec}})
          guard (get-in result [:extraction-report :grain-guard])]
      (is (map? guard) "the grain-guard entry is present (evidence the check ran)")
      (is (= obs-rows (:distinct-uris guard))
          "row-grain minting yields one distinct URI per row")
      (is (= obs-grain-tuples (:distinct-grain-tuples guard))
          "the COMPOSITE (G1,G2) grain-tuple has 20 distinct values")
      (is (= 1 (:distinct-types guard)))
      (is (true? (:exploded? guard))
          "600 URIs > 20 grain-tuples x 1 type x slack(2) → explosion")
      (is (false? (:extraction-sane result))
          "the flat gate key is false — the resilience gate must reject this")
      (is (not (contains? (:extraction-report result) :wide-stats-guard))
          "precedence: the observation grain-guard SUBSUMES the single-key
           wide-stats guard for observation drafts (no double-count)"))))

(deftest cycle2-at-grain-observation-passes-test
  (testing "a CORRECT observation transform (one URI per declared grain-tuple = 20
            distinct URIs) → :grain-guard {:exploded? false} + :extraction-sane true —
            NO false positive on already-at-grain authoring"
    (let [path (write-observation-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            :transform-source at-grain-transform
                            ;; the C1-stringified shape arrival form is tolerated
                            :container {:shape "wide-stats"
                                        :roles {:key "G1"}
                                        :header ["G1" "G2" "DIM" "M1"]}
                            :model-spec observation-spec}})
          guard (get-in result [:extraction-report :grain-guard])]
      (is (map? guard)
          "the grain-guard is PRESENT with :exploded? false — evidence it ran")
      (is (= obs-grain-tuples (:distinct-uris guard))
          "grain-grain minting yields one distinct URI per grain-tuple")
      (is (= obs-grain-tuples (:distinct-grain-tuples guard)))
      (is (false? (:exploded? guard)))
      (is (true? (:extraction-sane result))))))

;; =============================================================================
;; Cycle 3 — the resilient per-container unit's :gate fires the robust re-author
;; when :extraction-sane is false (the SAME structural gate the wide-stats guard
;; feeds; an over-reified observation drives it false via cycle 2).
;; =============================================================================

(defn- all-maps [form]
  (filter map? (tree-seq coll? seq form)))

(deftest cycle3-resilient-unit-gate-checks-extraction-sane-test
  (testing "the resilient per-container unit's sanity gate is the structural
            {:key :extraction-sane :op :equals :value true} check — the SAME gate
            an over-reified observation drives false (no NEW gate seam)"
    (let [def* (extract/extract-per-container-def {:resilient? true})
          checks (keep :check (all-maps def*))]
      (is (some #(= {:key :extraction-sane :op :equals :value true
                     :on-fail :failure}
                    %)
                checks)
          "the gate checks the flat :extraction-sane boolean the grain-guard folds into"))))

;; =============================================================================
;; Cycle 4 — a NON-observation wide-stats container still uses the single-key
;; wide-stats guard unchanged (the observation branch is not taken).
;; =============================================================================

(deftest cycle4-non-observation-wide-stats-uses-single-key-guard-test
  (testing "with NO observation type declared (or no model-spec), a wide-stats
            container keeps the single-key :wide-stats-guard and carries NO
            :grain-guard — the W1 behavior is unchanged"
    (let [path (write-observation-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            :transform-source over-reify-transform
                            :container {:name nil :shape :wide-stats
                                        :roles {:key "G1"}}}})]
      (is (contains? (:extraction-report result) :wide-stats-guard)
          "the single-key wide-stats guard still runs (observation branch not taken)")
      (is (not (contains? (:extraction-report result) :grain-guard))
          "no grain-guard without a declared observation type")
      (is (true? (get-in result [:extraction-report :wide-stats-guard :exploded?]))
          "600 URIs > 5 distinct G1 keys x 1 type x slack(2) → single-key explosion")
      (is (false? (:extraction-sane result))))))

;; =============================================================================
;; Cycle 5 — the :grain-equals-row? ADVISORY is surfaced but NEVER gates: a clean
;; already-at-grain observation (distinct grain-tuples = rows) is :extraction-sane
;; TRUE (advisory != gate — proves no false-positive re-ask).
;; =============================================================================

(defn- write-at-grain-observation-csv!
  "An observation CSV whose (G1,G2) grain-tuple is UNIQUE per row (600 rows → 600
   distinct grain-tuples). A clean source ALREADY at grain — the advisory's
   false-positive case."
  []
  (let [f (java.io.File/createTempFile "w2b-atgrain" ".csv")
        path (.getAbsolutePath f)]
    (.deleteOnExit f)
    (with-open [w (io/writer f)]
      (.write w "G1,G2,DIM,M1\n")
      (doseq [i (range obs-rows)]
        (.write w (str "G" i "," "H" i "," "D" (mod i 3) "," (* i 2) "\n"))))
    path))

(deftest cycle5-grain-equals-row-advisory-does-not-gate-test
  (testing "a clean already-at-grain observation (distinct grain-tuples = rows) has
            :grain-equals-row? TRUE (advisory surfaced) yet :exploded? false and
            :extraction-sane TRUE — the advisory is observability, NEVER a re-ask"
    (let [path (write-at-grain-observation-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            :transform-source at-grain-transform
                            :container observation-container
                            :model-spec observation-spec}})
          guard (get-in result [:extraction-report :grain-guard])]
      (is (map? guard))
      (is (= obs-rows (:distinct-grain-tuples guard))
          "every row is its own grain-tuple — 600 distinct tuples")
      (is (true? (:grain-equals-row? guard))
          "the advisory FIRES (distinct tuples ~= rows) — the modeling-judgment signal")
      (is (false? (:exploded? guard))
          "600 URIs !> 600 grain-tuples x slack → the SOUND gate does NOT fire")
      (is (true? (:extraction-sane result))
          "the advisory NEVER affects :extraction-sane — no false-positive re-ask"))))
