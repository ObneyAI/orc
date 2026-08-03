(ns ai.obney.orc.ontology.uri-s1-entity-key-spine-test
  "URI-S1 — the ENTITY-KEY-AWARE linking-key spine.

   The GC-11b spine minted a SEPARATE junction node `<normalized-linking-key>/
   <value>` for EVERY linking-key. When the linking-key IS an entity's own
   single-field keying field (e.g. `unitid` is institution's keying field), that
   minted a `unitid/<v>` node DUPLICATING the entity concept `institution/<v>`
   (GC-1's canonical scheme) — the SAME entity in two schemes → fragmentation.

   URI-S1 threads the model-specs' entity-types → `:uri-keying-fields` into the
   spine as a `{normalized-single-field-keying-field -> normalized-entity-type}`
   correspondence. When a linking-key normalizes to a single-field entity keying
   field, the spine REUSES the entity's canonical URI `<entity-type>/<value>`
   (mint-canonical-uri's scheme) instead of minting `<key>/<value>`, attaches the
   foreign carriers via `identified-by`, and DROPS the degenerate self-edge when a
   carrier's OWN URI already IS that entity URI.

   These cycles exercise the PURE `linking-key-relationship-drafts` +
   `single-field-keying-index` through their public interfaces — NO Grain, NO LLM.
   Synthetic specs; NO domain rules baked into the code (Discipline 12)."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]))

(defn- by-predicate [drafts pred]
  (filter #(= pred (:predicate %)) drafts))

;; =============================================================================
;; Cycle 1 — the linking-key IS an entity's single-field keying field → the spine
;; REUSES `<entity-type>/<value>`, mints NO `<key>/<value>` node, and the foreign
;; carrier is identified-by the entity URI (the self-edge from the entity itself is
;; dropped). This is the ipeds `unitid` fragmentation root fix.
;; =============================================================================

(deftest cycle1-linking-key-that-is-an-entity-single-field-key-reuses-entity-uri
  (testing "a linking-key that normalizes to a single-field entity keying field →
            NO `<key>/<value>` code node; foreign carriers identified-by
            `<entity-type>/<value>`; the entity's own self-edge dropped"
    (let [model-specs [{:entity-types
                        [{:type "institution" :uri-keying-fields ["unitid"]}]}]
          idx (extract/single-field-keying-index model-specs)
          ;; the institution entity itself (GC-1 canonical URI institution/u1) AND a
          ;; foreign-source carrier both carry unitid=u1.
          concepts [{:uri "institution/u1" :attributes {"unitid" "u1"}}
                    {:uri "crosswalk/c9"   :attributes {"unitid" "u1"}}]
          result (extract/linking-key-relationship-drafts
                  concepts ["UnitID"] extract/default-max-attach-per-code idx)
          code-nodes (:concept-drafts result)
          edges (by-predicate (:relationship-drafts result) "identified-by")]
      (is (empty? (filter #(str/starts-with? (str (:uri %)) "unitid/") code-nodes))
          "NO `unitid/<v>` junction node minted (the fragmenting scheme is gone)")
      (is (empty? code-nodes)
          "the reused entity node is NOT re-minted — GC-1 already created it")
      (is (= [{:source-uri "crosswalk/c9"
               :target-uri "institution/u1"
               :predicate "identified-by"}]
             edges)
          "the foreign carrier is identified-by the canonical entity URI")
      (is (not-any? #(= "institution/u1" (:source-uri %)) edges)
          "the entity's degenerate self-identified-by edge is dropped"))))

;; =============================================================================
;; Cycle 2 — a linking-key that is NOT any entity's keying field → plain code node
;; UNCHANGED (invariant 1: CIP/SOC classification junctions preserved). Same
;; correspondence map as cycle 1, but the linking-key doesn't resolve into it.
;; =============================================================================

(deftest cycle2-non-entity-linking-key-mints-plain-code-node-unchanged
  (testing "a linking-key that does NOT normalize to any entity keying field →
            plain `<key>/<value>` code node + both carriers identified-by it,
            EXACTLY as the GC-11b spine did (CIP/SOC junctions preserved)"
    (let [model-specs [{:entity-types
                        [{:type "institution" :uri-keying-fields ["unitid"]}]}]
          idx (extract/single-field-keying-index model-specs)
          ;; `widget_code` is a genuine cross-source classification code — NOT any
          ;; entity's keying field — so the map does not touch it.
          concepts [{:uri "program/p1"   :attributes {"widget_code" "WX-7"}}
                    {:uri "crosswalk/c9" :attributes {"widget_code" "WX-7"}}]
          result (extract/linking-key-relationship-drafts
                  concepts ["widget_code"] extract/default-max-attach-per-code idx)
          code-nodes (:concept-drafts result)
          edges (by-predicate (:relationship-drafts result) "identified-by")]
      (is (= 1 (count code-nodes))
          "the plain code node is still minted (unchanged)")
      (is (= "widgetcode/wx-7" (:uri (first code-nodes)))
          "the plain code node keeps the `<normalized-key>/<value>` scheme")
      (is (= #{"program/p1" "crosswalk/c9"} (set (map :source-uri edges)))
          "both carriers attach to the plain code node")
      (is (= #{"widgetcode/wx-7"} (set (map :target-uri edges)))
          "both edges target the plain code node (no entity reuse)"))))

;; =============================================================================
;; Cycle 3 — a COMPOSITE (multi-field) entity key is NOT collapsed by a single
;; linking-key. An entity keyed by TWO fields has NO single-field entry in the
;; correspondence map, so NEITHER of its component fields (used as a linking-key)
;; reuses the entity URI — each stays a plain code node (invariant 3/4).
;; =============================================================================

(deftest cycle3-composite-entity-key-not-collapsed-by-single-linking-key
  (testing "an entity whose keying is COMPOSITE ([unitid cipcode]) contributes NO
            single-field entry → a single linking-key `unitid` does NOT reuse the
            composite entity's URI; it mints its plain code node"
    (let [model-specs [{:entity-types
                        [{:type "program" :uri-keying-fields ["unitid" "cipcode"]}]}]
          idx (extract/single-field-keying-index model-specs)
          concepts [{:uri "program/u1/01" :attributes {"unitid" "u1" "cipcode" "01"}}
                    {:uri "crosswalk/c9"  :attributes {"unitid" "u1"}}]
          result (extract/linking-key-relationship-drafts
                  concepts ["unitid"] extract/default-max-attach-per-code idx)
          code-nodes (:concept-drafts result)]
      (is (empty? idx)
          "a COMPOSITE-only spec yields an EMPTY correspondence map (nothing collapses)")
      (is (= 1 (count code-nodes))
          "the single linking-key `unitid` mints its OWN plain code node — the
           composite `program` entity is NOT collapsed onto it")
      (is (= "unitid/u1" (:uri (first code-nodes)))
          "the plain `<key>/<value>` scheme is used (NOT `program/u1`)"))))

;; =============================================================================
;; Cycle 4 — the degenerate self-identified-by edge is dropped, but REAL foreign
;; joins survive. The entity itself carries its own key alongside two foreign
;; carriers: the entity→entity self-loop is dropped; the two foreign carriers keep
;; their identified-by edges to the entity URI.
;; =============================================================================

(deftest cycle4-degenerate-self-edge-dropped-real-joins-kept
  (testing "when a carrier's OWN URI IS the reused entity URI, its self-identified-by
            edge is dropped; the OTHER foreign carriers keep their real join edges"
    (let [model-specs [{:entity-types
                        [{:type "institution" :uri-keying-fields ["unitid"]}]}]
          idx (extract/single-field-keying-index model-specs)
          concepts [{:uri "institution/u1" :attributes {"unitid" "u1"}}   ; the entity
                    {:uri "crosswalk/c9"   :attributes {"unitid" "u1"}}   ; foreign
                    {:uri "finance/f3"     :attributes {"unitid" "u1"}}]  ; foreign
          result (extract/linking-key-relationship-drafts
                  concepts ["unitid"] extract/default-max-attach-per-code idx)
          edges (by-predicate (:relationship-drafts result) "identified-by")]
      (is (= 2 (count edges))
          "two REAL foreign join edges survive (3 carriers minus the self-edge)")
      (is (= #{"crosswalk/c9" "finance/f3"} (set (map :source-uri edges)))
          "only the FOREIGN carriers attach — the entity's self-loop is gone")
      (is (= #{"institution/u1"} (set (map :target-uri edges)))
          "both foreign carriers are identified-by the canonical entity URI")
      (is (not-any? #(= (:source-uri %) (:target-uri %)) edges)
          "NO edge is a self-loop"))))

;; =============================================================================
;; Cycle 5 — regression / gating. The entity-key collapse is GATED entirely on the
;; model-specs correspondence, NOT a hardcoded field name. With NO correspondence
;; (empty map — the old arities), the SAME `unitid` linking-key mints its plain
;; `<key>/<value>` code node EXACTLY as GC-11b always did. This proves the fix is
;; purely structural (no domain names baked in) and behavior-preserving by default.
;; =============================================================================

(deftest cycle5-empty-correspondence-preserves-old-always-mint-behavior
  (testing "with NO entity-key correspondence, `unitid` mints its plain code node
            (the pre-URI-S1 GC-11b behavior) — the collapse is model-spec-driven,
            never a hardcoded field"
    (let [concepts [{:uri "institution/u1" :attributes {"unitid" "u1"}}
                    {:uri "crosswalk/c9"   :attributes {"unitid" "u1"}}]
          ;; the 2-arg arity (no correspondence) MUST behave as the old spine
          old-arity (extract/linking-key-relationship-drafts concepts ["unitid"])
          ;; an explicit empty map behaves identically
          empty-map (extract/linking-key-relationship-drafts
                     concepts ["unitid"] extract/default-max-attach-per-code {})]
      (is (= "unitid/u1" (:uri (first (:concept-drafts old-arity))))
          "2-arg arity mints the plain `unitid/u1` node (unchanged)")
      (is (= 1 (count (:concept-drafts old-arity)))
          "one plain code node minted (old always-mint behavior)")
      (is (= (:concept-drafts old-arity) (:concept-drafts empty-map))
          "the empty-map arity is byte-identical to the 2-arg default")
      (is (= 2 (count (by-predicate (:relationship-drafts old-arity) "identified-by")))
          "BOTH carriers attach to the plain node (no self-edge drop without a map)"))))
