(ns ai.obney.orc.ontology.uri-s2a-no-entity-type-stamp-test
  "URI-S2a — close the no-entity-type escape (pre-GC-1 entity-type stamp).

   A concept-draft with NO `:entity-type` took the `:no-entity-type` branch in
   `canonicalize-drafts` and LANDED with its free-form author URI (the ipeds
   `inst:<unitid>` fragmentation) — the SAME institution another draft lands as
   `institution/<unitid>` (GC-1's canonical scheme). URI-S2a closes that escape at
   the GC-1 chokepoint: BEFORE the classify `cond`, when a no-entity-type draft
   carries an attribute whose NORMALIZED key is a SINGLE-FIELD entity keying field,
   its `:entity-type` is STAMPED (REUSING URI-S1's `single-field-keying-index` — the
   SAME correspondence the linking-key spine uses) so the `:else` branch mints
   `<entity-type>/<value>`.

   These cycles exercise the PURE `canonicalize-drafts` through its public interface
   — NO Grain, NO LLM. Synthetic specs; NO domain rules baked into the code
   (Discipline 12). The stamp is derived from the DECLARED entity-types (no
   model-spec mutation) and fires ONLY on the no-type escape — a no-type draft
   matching no single-field entity key stays no-type + degrades honestly."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]))

;; =============================================================================
;; Cycle 1 — the ipeds root case. A model-spec declares entity-type `institution`
;; keyed by the SINGLE field `unitid`. A draft with NO `:entity-type` but an
;; `:attributes {"unitid" "u1"}` is STAMPED `institution` and GC-1 mints
;; `institution/u1` — NOT its free-form `inst:u1` URI, and it is NOT in
;; `:degraded :no-entity-type`. (Today it degrades, keeping `inst:u1`.)
;; =============================================================================

(deftest cycle1-no-type-draft-with-single-field-keying-attr-mints-canonical
  (testing "a no-entity-type draft carrying a single-field entity keying attribute
            is stamped -> GC-1 mints `<entity-type>/<value>`, NOT the free-form URI,
            and it is NOT surfaced as :no-entity-type"
    (let [spec {:entity-types
                [{:type "institution" :uri-keying-fields ["unitid"]}]}
          ;; the OM* shape: free-form author URI `inst:u1`, NO :entity-type, but the
          ;; `unitid` attribute IS institution's single-field keying value.
          drafts [{:uri "inst:u1" :label "Institution u1 (outcome measures)"
                   :attributes {"unitid" "u1"}}]
          result (extract/canonicalize-drafts spec drafts [])
          out-uris (map :uri (:concept-drafts result))
          degraded-reasons (into {} (map (juxt :uri :reason)) (:degraded result))]
      (is (= ["institution/u1"] out-uris)
          "the stamped draft mints the canonical `institution/u1` URI")
      (is (not (some #{"inst:u1"} out-uris))
          "the free-form `inst:u1` URI does NOT survive as identity")
      (is (nil? (degraded-reasons "inst:u1"))
          "the draft is NOT surfaced as a :no-entity-type degrade")
      (is (empty? (:degraded result))
          "nothing degrades -- the escape is closed")
      (is (= "u1" (get-in (first (:concept-drafts result)) [:attributes "unitid"]))
          "the draft's attributes are untouched (only :entity-type is stamped)"))))

;; =============================================================================
;; Cycle 2 (invariant 2) — a no-entity-type draft whose attributes match NO
;; single-field entity keying field is NOT stamped: it stays `:no-entity-type`,
;; keeps its ORIGINAL URI, lands, and is SURFACED. The fix does NOT fabricate a
;; type for a genuinely-typeless draft.
;; =============================================================================

(deftest cycle2-no-type-draft-with-no-matching-key-degrades-honestly
  (testing "a no-entity-type draft carrying only NON-keying attributes stays
            :no-entity-type, keeps its original URI, lands, and is surfaced (no
            fabrication)"
    (let [spec {:entity-types
                [{:type "institution" :uri-keying-fields ["unitid"]}]}
          ;; carries `something_else`, which is NOT any entity's keying field.
          drafts [{:uri "orphan:x" :label "Genuinely typeless"
                   :attributes {"something_else" "v"}}]
          result (extract/canonicalize-drafts spec drafts [])
          by-label (into {} (map (juxt :label identity)) (:concept-drafts result))
          degraded-reasons (into {} (map (juxt :uri :reason)) (:degraded result))]
      (is (= :no-entity-type (degraded-reasons "orphan:x"))
          "the unmatched no-type draft is surfaced as :no-entity-type (honest)")
      (is (= "orphan:x" (:uri (by-label "Genuinely typeless")))
          "it keeps its original URI and still lands")
      (is (nil? (:entity-type (by-label "Genuinely typeless")))
          "NO :entity-type is fabricated on it"))))

;; =============================================================================
;; Cycle 3 (invariant 5, composite) — a COMPOSITE-keyed entity contributes NO
;; single-field entry to URI-S1's index, so a no-type draft carrying only ONE of the
;; component fields is NOT stamped → it degrades honestly (the composite entity is
;; not collapsed onto a single value).
;; =============================================================================

(deftest cycle3-composite-keyed-entity-does-not-stamp-single-component-field
  (testing "an entity keyed by TWO fields yields an EMPTY single-field index for
            those fields; a no-type draft carrying only `unitid` is NOT stamped and
            degrades honestly"
    (let [spec {:entity-types
                [{:type "program" :uri-keying-fields ["unitid" "cipcode"]}]}
          drafts [{:uri "inst:u1" :label "Only one component field"
                   :attributes {"unitid" "u1"}}]
          result (extract/canonicalize-drafts spec drafts [])
          degraded-reasons (into {} (map (juxt :uri :reason)) (:degraded result))
          out-uris (map :uri (:concept-drafts result))]
      (is (empty? (extract/single-field-keying-index [spec]))
          "a composite-only spec yields an EMPTY single-field index (nothing stamps)")
      (is (= :no-entity-type (degraded-reasons "inst:u1"))
          "the no-type draft is NOT stamped by a composite component field")
      (is (= ["inst:u1"] out-uris)
          "it keeps its original URI (no fabricated `program/u1`)"))))

;; =============================================================================
;; Cycle 3b (invariant 5, ambiguity) — a keying field claimed by ≥2 DIFFERENT
;; entity-types is AMBIGUOUS: URI-S1's index already EXCLUDES it, so a no-type draft
;; carrying it inherits that safety and is NOT stamped (we cannot know which entity a
;; value belongs to) → degrades honestly.
;; =============================================================================

(deftest cycle3b-ambiguous-single-field-key-is-not-stamped
  (testing "a single field claimed by TWO entity-types is excluded from the index →
            a no-type draft carrying it is NOT stamped (no fabrication of either type)"
    (let [spec {:entity-types
                [{:type "alpha" :uri-keying-fields ["shared_k"]}
                 {:type "beta"  :uri-keying-fields ["shared_k"]}]}
          drafts [{:uri "amb:v" :label "Ambiguous key"
                   :attributes {"shared_k" "v"}}]
          result (extract/canonicalize-drafts spec drafts [])
          degraded-reasons (into {} (map (juxt :uri :reason)) (:degraded result))]
      (is (empty? (extract/single-field-keying-index [spec]))
          "a field claimed by 2 entity-types is excluded from the index")
      (is (= :no-entity-type (degraded-reasons "amb:v"))
          "the ambiguous no-type draft is NOT stamped — it degrades honestly"))))

;; =============================================================================
;; Cycle 4 (invariants 3 & 4, regression) — the KNOWN-type, `:unknown-entity-type`,
;; and `:unrecoverable-keying-values` branches are UNCHANGED. A no-type draft that
;; DOES match a single-field key is stamped alongside; the SL-B3 exclusion of the
;; freelanced type still holds.
;; =============================================================================

(deftest cycle4-other-branches-unchanged-alongside-stamp
  (testing "known-type still mints; unknown (freelanced) type still EXCLUDED from
            landing (SL-B3); a known-type draft with an unrecoverable keying value
            still degrades; the stamped no-type draft mints its canonical URI"
    (let [spec {:entity-types
                [{:type "institution" :uri-keying-fields ["unitid"]}]}
          drafts [;; (a) already-typed, well-formed → canonical (UNCHANGED)
                  {:uri "inst:a" :label "Known typed"
                   :entity-type "institution" :attributes {"unitid" "a"}}
                  ;; (b) freelanced/unknown type → EXCLUDED from landing (SL-B3)
                  {:uri "freelanced/x" :label "Freelanced type"
                   :entity-type "esearch" :attributes {"unitid" "b"}}
                  ;; (c) known type but keying value absent → degrades (UNCHANGED)
                  {:uri "inst:c" :label "Known but no key value"
                   :entity-type "institution" :attributes {"other" "c"}}
                  ;; (d) no-type but matches single-field key → STAMPED → canonical
                  {:uri "inst:d" :label "No type but keyed"
                   :attributes {"unitid" "d"}}]
          result (extract/canonicalize-drafts spec drafts [])
          by-label (into {} (map (juxt :label identity)) (:concept-drafts result))
          landed-uris (set (map :uri (:concept-drafts result)))
          degraded-reasons (into {} (map (juxt :uri :reason)) (:degraded result))]
      ;; (a) known typed still mints canonical (invariant 4)
      (is (= "institution/a" (:uri (by-label "Known typed")))
          "an already-typed draft still mints its canonical URI (unchanged)")
      ;; (b) freelanced/unknown type still EXCLUDED from landing (invariant 3 / SL-B3)
      (is (nil? (by-label "Freelanced type"))
          "an unknown (freelanced) :entity-type is still EXCLUDED from landing")
      (is (= :unknown-entity-type (degraded-reasons "freelanced/x"))
          "the freelanced draft is still surfaced :unknown-entity-type (SL-B3 intact)")
      ;; (c) known type, unrecoverable value → still degrades (UNCHANGED)
      (is (= "inst:c" (:uri (by-label "Known but no key value")))
          "a known-type draft with an unrecoverable key value keeps its URI + lands")
      (is (= :unrecoverable-keying-values (degraded-reasons "inst:c"))
          "and is surfaced :unrecoverable-keying-values (unchanged)")
      ;; (d) the URI-S2a stamp fires alongside
      (is (= "institution/d" (:uri (by-label "No type but keyed")))
          "the no-type-but-keyed draft is stamped and mints its canonical URI")
      (is (contains? landed-uris "institution/a")
          "known-typed institution/a landed")
      (is (not (contains? landed-uris "freelanced/x"))
          "the freelanced URI never landed"))))
