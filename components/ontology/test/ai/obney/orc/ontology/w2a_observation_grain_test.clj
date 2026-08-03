(ns ai.obney.orc.ontology.w2a-observation-grain-test
  "W2a — the DECLARED observation-grain contract + a PIN on the emergent collapse.

   The pseo earnings sheet exploded to ~110k row-grain concepts because the
   observation's identity was minted from a 6-7-field row tuple. The fix (ADR-0003)
   is a DECLARED, DELIBERATE grain: the Model marks an entity-type `:kind
   \"observation\"` and its `:uri-keying-fields` ARE the coarse grain-tuple (the
   qualifier dimensions that identify ONE observation). `canonicalize-drafts`
   rebuilds every draft's canonical URI PURELY from the declared
   `:uri-keying-fields` VALUES recovered from `:attributes` — it NEVER parses the
   author's emitted URI — so a coarse declared grain makes the row-grain explosion
   STRUCTURALLY IMPOSSIBLE.

   W2a adds ONLY the contract marker (`:kind`), the prompt guidance to declare the
   grain coarse, and a tolerant reader (`observation-type?` / `observation-types`)
   that W2b/W2c consume. It changes NO minting logic — cycle 2 PINS the existing
   collapse on real row-grain fixture drafts so W2b/W2c can't regress it.

   PURE + hermetic (NO Grain, NO LLM). Synthetic, NO real-world column names
   (Discipline 12): the grain fields are OBS_A..OBS_D, the excluded qualifier
   dimensions are DIM_X/DIM_Y."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.identity-resolution :as idres]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [malli.core :as m]))

;; =============================================================================
;; Cycle 1 — the tolerant :kind reader: observation-type? / observation-types
;; read :kind across the keyword / string / C1-stringified forms; an ABSENT
;; :kind reads as an entity (NOT an observation) — behavior-preserving.
;; =============================================================================

(deftest cycle1-observation-type?-reads-kind-across-c1-stringify-forms
  (testing "observation-type? is true for :kind in keyword / string / \":stringified\"
            observation forms, and false for entity / absent / other"
    ;; the three tolerated OBSERVATION shapes (mirror wide-stats-container?)
    (is (true? (vb/observation-type? {:kind :observation}))
        "a bare keyword :observation reads as an observation")
    (is (true? (vb/observation-type? {:kind "observation"}))
        "a plain string \"observation\" reads as an observation")
    (is (true? (vb/observation-type? {:kind ":observation"}))
        "a C1-stringified \":observation\" (keyword stringified across the boundary)
         reads as an observation")
    ;; everything else is an ENTITY (the behavior-preserving default)
    (is (false? (vb/observation-type? {:kind "entity"}))
        "an explicit \"entity\" is NOT an observation")
    (is (false? (vb/observation-type? {:kind :entity}))
        "a keyword :entity is NOT an observation")
    (is (false? (vb/observation-type? {}))
        "an ABSENT :kind reads as an entity (behavior-preserving) — NOT an observation")
    (is (false? (vb/observation-type? {:kind "something-else"}))
        "an unrecognized :kind is NOT an observation")))

(deftest cycle1-observation-types-returns-the-set-of-observation-type-names
  (testing "observation-types returns the SET of canonical :type names marked
            :kind observation, tolerating the C1 stringify forms, and is empty
            when the spec declares no observation"
    (let [spec {:entity-types
                [{:type "Alpha Thing" :uri-keying-fields ["ALPHA_K"]}         ; entity (no :kind)
                 {:type "Obs One" :kind "observation" :uri-keying-fields ["OBS_A"]}
                 {:type "Obs Two" :kind :observation :uri-keying-fields ["OBS_B"]}
                 {:type "Obs Three" :kind ":observation" :uri-keying-fields ["OBS_C"]}
                 {:type "Beta Thing" :kind "entity" :uri-keying-fields ["BETA_K"]}]}]
      (is (= #{"Obs One" "Obs Two" "Obs Three"} (vb/observation-types spec))
          "exactly the three observation-marked types (all :kind forms), by :type name")
      (is (= #{} (vb/observation-types {:entity-types
                                        [{:type "Alpha Thing" :uri-keying-fields ["ALPHA_K"]}
                                         {:type "Beta Thing" :kind "entity"
                                          :uri-keying-fields ["BETA_K"]}]}))
          "a spec with NO observation type yields the empty set")
      (is (= #{} (vb/observation-types {}))
          "a spec with no :entity-types yields the empty set (total, never throws)"))))

;; =============================================================================
;; Cycle 2 (THE load-bearing test) — canonicalize-drafts collapses ROW-GRAIN
;; drafts to distinct-GRAIN-TUPLE canonical URIs.
;;
;; The observation type declares a COARSE 4-field :uri-keying-fields. The author
;; emitted a DISTINCT free-form :uri PER ROW (carrying the excluded qualifier
;; dimensions DIM_X/DIM_Y in the URI — the pseo explosion shape) BUT the 4 grain
;; field values are present in each draft's :attributes. Result: exactly
;; distinct(4-tuple) canonical URIs — N distinct grain tuples in → N URIs out,
;; NOT row-count — and every row URI collapses onto its grain URI.
;; =============================================================================

(def ^:private observation-spec
  "An OBSERVATION entity-type declaring a COARSE 4-field grain-tuple. DIM_X/DIM_Y
   are qualifier dimensions the author carried in the ROW URI but are DELIBERATELY
   NOT in the grain-tuple (they ride as attributes)."
  {:entity-types
   [{:type "Earnings Observation"
     :kind "observation"
     :uri-keying-fields ["OBS_A" "OBS_B" "OBS_C" "OBS_D"]}]})

(defn- row-draft
  "A ROW-GRAIN-authored observation draft: a per-row free-form :uri that mixes the
   4 grain values with the excluded qualifier dims (the pseo explosion shape), and
   an :attributes map carrying the 4 grain field VALUES (plus the qualifier dims as
   attributes). `a b c d` are the grain-tuple values; `x y` the excluded dims."
  [a b c d x y]
  {:uri (str "row/" a "/" b "/" c "/" d "/" x "/" y)   ; row-grain: grain + qualifiers in URI
   :label (str a " " b " " c " " d " [" x "/" y "]")
   :entity-type "Earnings Observation"
   :attributes {"OBS_A" a "OBS_B" b "OBS_C" c "OBS_D" d
                "DIM_X" x "DIM_Y" y}})

(deftest cycle2-row-grain-drafts-collapse-to-distinct-grain-tuple-uris
  (testing "row-grain-authored observation drafts (distinct per-row :uri, but the
            declared 4-field grain values present in :attributes) collapse to
            EXACTLY distinct(4-tuple) canonical URIs — NOT row count — and every
            row URI is rewritten onto its grain URI"
    (let [;; 3 DISTINCT grain tuples, each fanned across 4 rows by the excluded
          ;; qualifier dimensions DIM_X/DIM_Y → 12 ROW drafts, 3 grain tuples.
          grain-tuples [["inst1" "prog1" "lvl1" "coh1"]
                        ["inst1" "prog2" "lvl1" "coh1"]
                        ["inst2" "prog1" "lvl2" "coh2"]]
          qualifier-dims [["xA" "yA"] ["xA" "yB"] ["xB" "yA"] ["xB" "yB"]]
          drafts (for [[a b c d] grain-tuples
                       [x y] qualifier-dims]
                   (row-draft a b c d x y))
          _ (is (= 12 (count drafts)) "fixture sanity: 12 ROW drafts authored")
          result (extract/canonicalize-drafts observation-spec (vec drafts) [])
          out-uris (map :uri (:concept-drafts result))
          rewrite-map (:uri-rewrite-map result)]
      ;; THE collapse: 3 distinct grain tuples in → 3 canonical URIs out, NOT 12.
      (is (= 3 (count (distinct out-uris)))
          "12 ROW drafts across 3 distinct grain-tuples collapse to 3 canonical URIs
           (the declared coarse grain, NOT the row count)")
      ;; each canonical URI is minted PURELY from the 4 grain values (never the
      ;; author's row URI carrying the qualifier dims).
      (is (every? #(re-find #"^earningsobservation/" %) out-uris)
          "every canonical URI is <normalized-type>/<grain-values> — the declared
           grain, minted from :attributes, not the author's row URI")
      (is (not-any? #(re-find #"xA|xB|yA|yB" %) out-uris)
          "the EXCLUDED qualifier dimensions never appear in the canonical URI —
           they are NOT part of the declared grain-tuple")
      ;; the rewrite-map collapses the row URIs onto the grain URIs.
      (is (= 12 (count rewrite-map))
          "every one of the 12 row URIs is rewritten (none survives as identity)")
      (is (= 3 (count (distinct (vals rewrite-map))))
          "the 12 row URIs collapse onto exactly 3 grain-tuple canonical URIs")
      ;; NONE degraded — every grain value was recoverable from :attributes.
      (is (empty? (:degraded result))
          "no draft degrades — the 4 grain values are present in each :attributes")
      ;; concretely: the two rows sharing a grain tuple but differing on the
      ;; qualifier dims mint the IDENTICAL canonical URI.
      (let [same-grain-diff-dim [(row-draft "z1" "z2" "z3" "z4" "xA" "yA")
                                 (row-draft "z1" "z2" "z3" "z4" "xB" "yB")]
            r (extract/canonicalize-drafts observation-spec same-grain-diff-dim [])]
        (is (apply = (map :uri (:concept-drafts r)))
            "two rows with the SAME 4 grain values but DIFFERENT qualifier dims
             mint the byte-identical canonical URI")))))

;; =============================================================================
;; Cycle 3 — honest degrade: a draft MISSING a grain-field value in :attributes
;; keeps its row URI and is surfaced in :degraded with
;; :unrecoverable-keying-values (the path W2b's gate will catch — the explosion
;; recurs ONLY through this degrade, never through the collapse above).
;; =============================================================================

(deftest cycle3-missing-grain-value-degrades-honestly-with-unrecoverable-reason
  (testing "an observation draft missing ONE declared grain-field value in
            :attributes keeps its original row :uri and is surfaced in :degraded
            with :unrecoverable-keying-values (never a fabricated canonical URI)"
    (let [drafts [;; well-formed: all 4 grain values present → canonicalizes
                  (row-draft "i1" "p1" "l1" "c1" "xA" "yA")
                  ;; MISSING OBS_D in :attributes → cannot recover the full key
                  {:uri "row/orphan/no-obs-d"
                   :label "missing grain field"
                   :entity-type "Earnings Observation"
                   :attributes {"OBS_A" "i1" "OBS_B" "p1" "OBS_C" "l1"
                                "DIM_X" "xA" "DIM_Y" "yA"}}]
          result (extract/canonicalize-drafts observation-spec drafts [])
          by-label (into {} (map (juxt :label identity)) (:concept-drafts result))
          degraded (:degraded result)]
      (is (= "row/orphan/no-obs-d" (:uri (by-label "missing grain field")))
          "the draft missing a grain value keeps its ORIGINAL row :uri (the
           explosion path — never a fabricated coarse URI)")
      (is (= 1 (count degraded)) "exactly the one under-keyed draft degrades")
      (is (= "row/orphan/no-obs-d" (:uri (first degraded)))
          "the degraded draft is surfaced by its original URI")
      (is (= :unrecoverable-keying-values (:reason (first degraded)))
          "the honest reason is :unrecoverable-keying-values (W2b's gate reads this)")
      (is (re-find #"^earningsobservation/" (:uri (by-label "i1 p1 l1 c1 [xA/yA]")))
          "the well-formed sibling still mints its coarse canonical URI"))))

;; =============================================================================
;; Cycle 4 — the C1 contract: a model-spec carrying :kind "observation"
;; round-trips through normalize-model-spec / vb/canonical-types with :kind
;; intact + readable, and validates against the structured contract schema.
;; =============================================================================

(deftest cycle4-kind-round-trips-through-the-normalize-and-canonical-types-path
  (testing ":kind \"observation\" survives coerce-entity-types / normalize-model-spec
            and canonical-types read intact + readable via observation-type?"
    ;; the parsed-vector path (already-clojure data)
    (let [normalized (extract/normalize-model-spec observation-spec)
          et (first (:entity-types normalized))]
      (is (= "observation" (:kind et))
          ":kind survives normalize-model-spec on the parsed-vector path")
      (is (vb/observation-type? et)
          "the normalized entry reads as an observation"))
    ;; the C1 STRING path — the whole :entity-types arrived as an EDN STRING (the
    ;; intermittent :llm parse failure coerce-entity-types recovers)
    (let [string-spec {:entity-types
                       (pr-str [{:type "Earnings Observation"
                                 :kind "observation"
                                 :uri-keying-fields ["OBS_A" "OBS_B"]}])}
          types (vb/canonical-types string-spec)]
      (is (= 1 (count types)) "the string-form :entity-types is recovered to one entry")
      (is (= "observation" (:kind (first types)))
          ":kind survives the C1 string→vector coercion")
      (is (= #{"Earnings Observation"} (vb/observation-types string-spec))
          "observation-types reads it through the C1 string path"))))

(deftest cycle4-kind-marker-validates-against-the-contract-schema
  (testing "the model-spec contract schema ACCEPTS an entity-type carrying
            :kind (both enum values) and one WITHOUT :kind (optional, behavior-
            preserving); it REJECTS a non-enum :kind"
    (is (m/validate model/model-spec-contract-schema observation-spec)
        "a spec with :kind \"observation\" validates")
    (is (m/validate model/model-spec-contract-schema
                    {:entity-types [{:type "T" :kind "entity" :uri-keying-fields ["K"]}]})
        "a spec with :kind \"entity\" validates")
    (is (m/validate model/model-spec-contract-schema
                    {:entity-types [{:type "T" :uri-keying-fields ["K"]}]})
        "a spec WITHOUT :kind still validates (optional — behavior-preserving)")
    (is (not (m/validate model/model-spec-contract-schema
                         {:entity-types [{:type "T" :kind "not-a-kind"
                                          :uri-keying-fields ["K"]}]}))
        "a :kind outside the enum is rejected (C1-safe concrete string enum)")))

;; =============================================================================
;; K2 cycle 3 — POPULATION: canonicalize-drafts STAMPS the declared :kind + the
;; canonical :type onto EVERY known-type draft (entity AND observation) from the
;; SAME declared entity-type, in the SAME step. draft-light surfaces :kind so the
;; cross-kind guard reads it off the light concept. A no-entity-type draft is NOT
;; stamped (kind absent — the guard does not guess).
;; =============================================================================

(def ^:private mixed-kind-spec
  "One ENTITY type + one OBSERVATION type — the pseo shape (an institution entity
   and its outcome observation)."
  {:entity-types
   [{:type "Institution" :uri-keying-fields ["INST_ID"]}                 ; entity (no :kind)
    {:type "Earnings Observation" :kind "observation"
     :uri-keying-fields ["OBS_A" "OBS_B"]}]})

(deftest k2-cycle3-canonicalize-stamps-kind-and-type-on-drafts
  (testing "canonicalize-drafts stamps :kind \"observation\" + the canonical :type
            on an observation draft, :kind \"entity\" + :type on an entity draft,
            derived from the DECLARED entity-type (no model-spec mutation)"
    (let [entity-draft {:uri "author/inst1" :label "Harvard"
                        :entity-type "Institution"
                        :attributes {"INST_ID" "inst1"}}
          obs-draft {:uri "author/obs1" :label "Earnings 2011"
                     :entity-type "Earnings Observation"
                     :attributes {"OBS_A" "inst1" "OBS_B" "2011"}}
          result (extract/canonicalize-drafts mixed-kind-spec
                                              [entity-draft obs-draft] [])
          by-label (into {} (map (juxt :label identity)) (:concept-drafts result))
          e (by-label "Harvard")
          o (by-label "Earnings 2011")]
      ;; ENTITY draft — :kind "entity" + canonical :type name
      (is (= "entity" (:kind e)) "the entity draft is stamped :kind \"entity\"")
      (is (= "institution" (:type e))
          "the entity draft carries the canonical (normalized) :type name")
      ;; OBSERVATION draft — :kind "observation" + canonical :type name
      (is (= "observation" (:kind o)) "the observation draft is stamped :kind \"observation\"")
      (is (= "earningsobservation" (:type o))
          "the observation draft carries the canonical (normalized) :type name")
      ;; the observation routing markers are UNCHANGED (W2c) — additive, not replaced
      (is (true? (:grain/observation? o)) "observation routing marker preserved")
      (is (= #{"obsa" "obsb"} (:grain/fields o)) "grain fields preserved (normalized)")
      (is (not (contains? e :grain/observation?)) "entity carries no observation marker"))))

(deftest k2-cycle3-no-entity-type-draft-is-not-kind-stamped
  (testing "a draft with NO :entity-type gets NO :kind (the guard must not guess)"
    (let [no-type-draft {:uri "loose/1" :label "Loose"
                         :attributes {"X" "1"}}
          result (extract/canonicalize-drafts mixed-kind-spec [no-type-draft] [])
          d (first (:concept-drafts result))]
      (is (some? d) "the no-entity-type draft still lands (keeps its original URI)")
      (is (not (contains? d :kind))
          "a no-entity-type draft is NOT :kind-stamped (kind absent → no guess)"))))

(deftest k2-cycle3-draft-light-surfaces-kind
  (testing "draft-light carries :kind (and :type) so the cross-kind guard reads
            them off the light concept; a kind-less draft omits :kind (byte-parity
            with the landed light projection)"
    (let [obs-draft {:uri "earningsobservation/inst1/2011" :label "Earnings 2011"
                     :kind "observation" :type "earningsobservation"
                     :description "d"}
          light (idres/draft-light obs-draft)]
      (is (= "observation" (:kind light)) "draft-light surfaces :kind")
      (is (= "earningsobservation" (:type light)) "draft-light surfaces :type")
      ;; kind-less draft → :kind omitted (not nil-valued) so the light shape
      ;; stays byte-identical to a legacy concept's light projection.
      (is (not (contains? (idres/draft-light {:uri "x" :label "y"}) :kind))
          "a kind-less draft's light concept OMITS :kind (no phantom nil)"))))
