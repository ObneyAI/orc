(ns ai.obney.orc.ontology.bugb-type-canonicalization-test
  "BUG-B — kill singular/plural type-name fragmentation at the ROOT.

   Store evidence (wages greenfield, reliable projection): the SAME observation
   type was named `Occupation Statistic` by most Model passes but `Occupation
   Statistics` by a few CQ-loop focal re-extract passes — BOTH with the identical
   `:uri-keying-fields [\"soc_code\" \"area_title\"]` and `:kind \"observation\"`.
   Each pass minted under its own spelling → two URI schemes
   (`occupationstatistic/…` and `occupationstatistics/…`) → 744 pure-duplication
   identities. Root = (b) CROSS-PASS renaming (never two synonyms in ONE spec).

   The fix (deterministic, general, NO pluralization library): a newly-declared
   entity-type that is a near-INFLECTION (singular/plural stem variant) of an
   EXISTING type AND shares the same keying (the same normalized keying-FIELD SET
   when both expose fields, else the same keying ARITY) is CANONICALIZED to the
   existing spelling — its original spelling folded into `:aliases` so the
   author's drafts still resolve. The discriminator is same-keying (robust) +
   near-inflection-NAME (the guard against merging two genuinely-different types
   that share keying by coincidence). NO source/type names hardcoded."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.read-models :as orm]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.graph-context-snapshot :as gcs]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]))

;; ---------------------------------------------------------------------------
;; near-inflection? — the deterministic singular/plural stem predicate (guard)
;; ---------------------------------------------------------------------------

(deftest near-inflection-recognizes-plural-stems
  (testing "a trailing plural inflection (s / es-after-sibilant / y→ies) over the
            SAME stem reads as a near-inflection — normalized forms"
    (is (vb/near-inflection? "occupationstatistic" "occupationstatistics"))
    (is (vb/near-inflection? "occupationstatistics" "occupationstatistic"))
    (is (vb/near-inflection? "wage" "wages"))
    (is (vb/near-inflection? "box" "boxes"))
    (is (vb/near-inflection? "category" "categories"))))

(deftest near-inflection-rejects-non-inflections
  (testing "names that differ by a WHOLE word / stem (not a mere plural
            inflection) are NOT near — so a stem-prefix coincidence like
            `occupation` ⊂ `occupationstatistics` does NOT read as related"
    (is (not (vb/near-inflection? "occupation" "occupationstatistics")))
    (is (not (vb/near-inflection? "region" "product")))
    (is (not (vb/near-inflection? "occupationstatistic" "occupationstatistic"))
        "an EXACT match is not an inflection variant (nothing to canonicalize)")
    (is (not (vb/near-inflection? "" "s")))))

;; ---------------------------------------------------------------------------
;; Cycle 1 — two entity-types SAME keying-fields + near names → ONE canonical
;; ---------------------------------------------------------------------------

(deftest cycle1-same-keying-near-name-collapses-to-one-canonical-type
  (testing "within a single spec, two entity-types with the SAME normalized
            keying-field set AND near-inflection names collapse to ONE canonical
            type (first-wins), the variant spelling folded into :aliases"
    (let [ ;; two synonym declarations of the same observation (singular + plural)
          ets [{:type "Sale Fact"  :uri-keying-fields ["region_code" "period"]
                :kind "observation"}
               {:type "Sale Facts" :uri-keying-fields ["region_code" "period"]
                :kind "observation"}]
          canon (vb/canonicalize-entity-types ets [])]
      (is (= 1 (count canon)) "the two synonym declarations collapse to ONE type")
      (is (= "Sale Fact" (:type (first canon)))
          "the FIRST declaration's spelling wins (deterministic)")
      (is (some #(= "salefacts" (vb/normalize-name %)) (:aliases (first canon)))
          "the variant spelling is preserved as an alias so drafts still resolve"))))

(deftest cycle1-collapsed-vocab-mints-one-uri-scheme
  (testing "behaviorally: after canonicalization a draft typed with the VARIANT
            spelling snaps to the canonical type and mints the SAME URI scheme as
            a draft typed with the canonical spelling — exact-collapse, one node"
    (let [ets   [{:type "Sale Fact"  :uri-keying-fields ["region_code" "period"]
                  :kind "observation"}
                 {:type "Sale Facts" :uri-keying-fields ["region_code" "period"]
                  :kind "observation"}]
          spec  {:entity-types (vb/canonicalize-entity-types ets [])}
          vocab (vb/canonical-types spec)
          ;; the two author drafts, one typed each spelling, SAME real entity
          d-sing {:uri "x1" :label "R1/2020" :entity-type "Sale Fact"
                  :attributes {"region_code" "R1" "period" "2020"}}
          d-plur {:uri "x2" :label "R1/2020" :entity-type "Sale Facts"
                  :attributes {"region_code" "R1" "period" "2020"}}
          ;; bind snaps each draft's :entity-type to the canonical spelling…
          bound  (:drafts (vb/bind-draft-types vocab [d-sing d-plur]))
          ;; …then GC-1 mints the canonical URI from the (now identical) type
          minted (:concept-drafts (extract/canonicalize-drafts spec bound []))
          uris   (set (map :uri minted))]
      (is (= 1 (count uris))
          "both drafts mint the byte-IDENTICAL canonical URI (exact-collapse)")
      (is (every? #(= "salefact" (subs % 0 (.indexOf ^String % "/"))) uris)
          "the ONE URI scheme is the canonical (singular) type prefix"))))

;; ---------------------------------------------------------------------------
;; Cycle 2 — SAME keying but UNRELATED names → NOT merged (the name guard)
;; ---------------------------------------------------------------------------

(deftest cycle2-same-keying-unrelated-names-not-merged
  (testing "two genuinely-different types that SHARE a keying field-set by
            coincidence but have UNRELATED names are NOT merged — the near-
            inflection-name requirement guards against false over-merge"
    (let [ets [{:type "Region"  :uri-keying-fields ["geo_id"]}
               {:type "Product" :uri-keying-fields ["geo_id"]}]
          canon (vb/canonicalize-entity-types ets [])]
      (is (= 2 (count canon)) "the two distinct types are BOTH kept (never merged)")
      (is (= #{"Region" "Product"} (set (map :type canon)))
          "both spellings survive untouched"))))

;; ---------------------------------------------------------------------------
;; Cycle 3 — ROOT (b): a later pass's variant snaps to the EXISTING landed type
;; (the graph-context carry — the cross-pass authority that has only URI samples)
;; ---------------------------------------------------------------------------

(deftest cycle3-cross-pass-variant-snaps-to-existing-landed-scheme
  (testing "a focal re-extract spec that names the observation `Occupation
            Statistics` snaps to the greenfield-LANDED `occupationstatistic`
            scheme (same keying arity from the existing URI sample + near-
            inflection name) — the GC-6 completion for cross-pass consistency"
    (let [ ;; the graph-context existing type carries ONLY a URI sample (no field
          ;; names) — exactly what the landed graph exposes; arity 2.
          existing [{:type "occupationstatistic"
                     :uri-keying-sample ["occupationstatistic/25-1054/louisiana"]}]
          ;; the later pass's freshly-declared observation (PLURAL spelling)
          new-ets  [{:type "Occupation Statistics"
                     :uri-keying-fields ["soc_code" "area_title"]
                     :kind "observation"}]
          canon    (vb/canonicalize-entity-types new-ets existing)]
      (is (= 1 (count canon)))
      (is (= "occupationstatistic" (:type (first canon)))
          "the variant :type is snapped to the EXISTING landed spelling")
      (is (= "observation" (:kind (first canon)))
          "the observation :kind (and keying fields) are preserved")
      (is (some #(= "occupationstatistics" (vb/normalize-name %))
                (:aliases (first canon)))
          "the pass's own spelling is kept as an alias so its drafts resolve")
      ;; behaviorally — a draft the pass authored (typed the PLURAL) now mints the
      ;; SAME scheme as the greenfield-landed nodes → exact-collapse, one node.
      (let [spec   {:entity-types canon}
            vocab  (vb/canonical-types spec)
            draft  {:uri "y1" :label "25-1054/louisiana"
                    :entity-type "Occupation Statistics"
                    :attributes {"soc_code" "25-1054" "area_title" "louisiana"}}
            bound  (:drafts (vb/bind-draft-types vocab [draft]))
            minted (:concept-drafts (extract/canonicalize-drafts spec bound []))
            uri    (:uri (first minted))]
        (is (= "occupationstatistic/25-1054/louisiana" uri)
            "the plural pass mints the SINGULAR landed scheme — collapses")))))

;; ---------------------------------------------------------------------------
;; Cycle 4 — distinct types with DIFFERENT keying → untouched (no false snap)
;; ---------------------------------------------------------------------------

(deftest cycle4-different-keying-is-untouched
  (testing "a new type is NOT snapped to an existing type when their keying
            differs — even a stem-prefix name coincidence (`Occupation` under an
            `occupationstatistic` graph) is left alone (arity 1 vs 2)"
    (let [existing [{:type "occupationstatistic"
                     :uri-keying-sample ["occupationstatistic/25-1054/louisiana"]}]
          new-ets  [{:type "Occupation"          :uri-keying-fields ["soc_code"]}
                    {:type "Occupation Statistics" ; near-name of existing…
                     :uri-keying-fields ["soc_code"]}] ; …but WRONG arity (1, not 2)
          canon    (vb/canonicalize-entity-types new-ets existing)]
      (is (= 2 (count canon)) "both new types are kept")
      (is (= "Occupation" (:type (first canon)))
          "the arity-1 `Occupation` is untouched (not a near-inflection anyway)")
      (is (= "Occupation Statistics" (:type (second canon)))
          "the arity-MISMATCHED near-name is NOT snapped to the arity-2 existing type"))))

;; ---------------------------------------------------------------------------
;; The pipeline seam — canonicalize a whole model-spec against a graph-context
;; ---------------------------------------------------------------------------

(deftest model-spec-canonicalized-against-graph-context
  (testing "the model-spec-level seam rewrites :entity-types against the graph-
            context's landed types; an EMPTY graph-context is a behavior-
            preserving no-op (the greenfield first-pass path)"
    (let [spec {:entity-types [{:type "Occupation" :uri-keying-fields ["soc_code"]}
                               {:type "Occupation Statistics"
                                :uri-keying-fields ["soc_code" "area_title"]
                                :kind "observation"}]
                :scope-filter nil}
          gctx {:entity-types
                [{:type "occupationstatistic" :count 744
                  :uri-keying-sample ["occupationstatistic/25-1054/louisiana"]}
                 {:type "occupation" :count 700
                  :uri-keying-sample ["occupation/25-1054"]}]}]
      ;; populated graph-context → the plural observation snaps to the landed scheme
      (let [out (vb/canonicalize-model-spec spec gctx)
            obs (first (filter #(= "observation" (:kind %)) (:entity-types out)))]
        (is (= "occupationstatistic" (:type obs))
            "the observation snaps to the landed scheme")
        (is (= "Occupation" (:type (first (:entity-types out))))
            "the arity-1 Occupation entity is untouched")
        (is (= nil (:scope-filter out)) "non-entity-type keys are preserved"))
      ;; empty graph-context (first source) → no-op passthrough
      (let [out (vb/canonicalize-model-spec spec {:entity-types []})]
        (is (= (:entity-types spec) (:entity-types out))
            "an empty graph-context leaves the spec entity-types UNCHANGED"))
      ;; nil graph-context → no-op passthrough
      (is (= (:entity-types spec) (:entity-types (vb/canonicalize-model-spec spec nil)))
          "a nil graph-context leaves the spec entity-types UNCHANGED"))))

;; ---------------------------------------------------------------------------
;; Wiring — the canonicalization :code node is IN the pipeline (Model → HERE →
;; Extract), reading :model-spec + :graph-context and writing :model-spec back
;; ---------------------------------------------------------------------------

(deftest pipeline-wires-the-canonicalize-node-between-model-and-extract
  (testing "the fixed Model→Extract pipeline carries a deterministic :code
            canonicalization node that reads the Model's :model-spec + the
            threaded :graph-context and re-writes :model-spec for Extract"
    (h/with-async-test-context [ctx]
      (let [{:keys [pipeline-sheet-id]} (ce/register-pipeline-sheets! ctx {})
            nodes (vals (orm/get-nodes-by-id ctx pipeline-sheet-id))
            code-node (first (filter #(and (= :leaf (:type %))
                                           (= :code (:executor %))
                                           (= "ai.obney.orc.ontology.core.central-evolver/canonicalize-model-spec-node"
                                              (:fn %)))
                                     nodes))]
        (is (some? code-node) "a :code node lives on the pipeline (the canonicalizer)")
        (is (= "ai.obney.orc.ontology.core.central-evolver/canonicalize-model-spec-node"
               (:fn code-node))
            "it points at the BUG-B canonicalization fn")
        (is (= #{:model-spec gcs/graph-context-key} (set (:reads code-node)))
            "it reads the Model's :model-spec + the threaded graph-context")
        (is (= [:model-spec] (:writes code-node))
            "it writes the canonicalized :model-spec back for Extract to read")
        ;; the two :delegate composition nodes are UNCHANGED (still exactly two)
        (is (= 2 (count (filter #(= :delegate (:type %)) nodes)))
            "the Model + Extract delegates are still the only :delegate nodes")))))
