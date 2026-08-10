(ns ai.obney.orc.ontology.w2c-qualifier-attributes-test
  "W2c (ADR-0003) — NON-grain dimensions on a COLLAPSED observation are
   MULTI-VALUED qualifier ATTRIBUTES, not review-flagged conflict soup.

   When a coarse observation grain collapses many row drafts into ONE
   observation URI (W2a), the NON-grain dimensions (industry/geo/period …)
   DIFFER across the collapsed rows. `union-concept-drafts-by-uri` used to read
   a same-key/different-value union as a CONFLICT → `:requires-review? true` +
   `:attribute-conflicts`. For a grain that DELIBERATELY aggregates over those
   dimensions the multiple values are the EXPECTED consequence, not a defect —
   they are carried as a MULTI-VALUED qualifier attribute (the distinct-value
   set), per ADR-0003 'dimensions left out of the grain-tuple are carried as
   qualifier attributes'.

   The seam: the model-spec is NOT available at union time, so
   `canonicalize-drafts` (extract — where the spec IS available) STAMPS two
   transient routing markers on every observation-type draft
   (`:grain/observation? true` + `:grain/fields <normalized keying-field set>`),
   and `union-concept-drafts-by-uri` READS them to route the merge:
     - observation group  → fold each non-grain conflict to a multi-valued
       qualifier attribute (distinct-value vector), NO review; strip the markers.
     - entity group       → today's behavior EXACTLY (review-stamp preserved).

   PURE + hermetic (cycles 1-4). Cycle 5 drives the public
   `compile-discovery-source!` seam through the event-store projection to prove
   the folded count reaches provenance. Synthetic, NO real-world column names
   (Discipline 12): grain fields OBS_A..OBS_D, qualifier dims DIM_X/DIM_Y."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.rlm-discovery :as rlm]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

;; =============================================================================
;; Shared fixtures — a COARSE 4-field observation grain, and a plain entity.
;; =============================================================================

(def ^:private observation-spec
  {:entity-types
   [{:type "Earnings Observation"
     :kind "observation"
     :uri-keying-fields ["OBS_A" "OBS_B" "OBS_C" "OBS_D"]}]})

(def ^:private entity-spec
  {:entity-types
   [{:type "Program"
     :uri-keying-fields ["PROG_K"]}]})

(defn- obs-row
  "A row-grain observation draft: the 4 grain values `a b c d` (identical within
   a grain-tuple) plus the EXCLUDED qualifier dims `x y` (differ across the
   collapsed rows). The author emits a per-row free-form URI — canonicalize
   rebuilds identity from the grain values in :attributes."
  [a b c d x y]
  {:uri (str "row/" a "/" b "/" c "/" d "/" x "/" y)
   :label (str a " " b " " c " " d)
   :entity-type "Earnings Observation"
   :attributes {"OBS_A" a "OBS_B" b "OBS_C" c "OBS_D" d
                "DIM_X" x "DIM_Y" y}})

;; =============================================================================
;; Cycle 1 — canonicalize-drafts STAMPS the observation routing markers on
;; observation-type drafts and NOT on entity drafts; the W2a collapse behavior
;; (URIs / degraded / rewrite-map) is UNCHANGED (the W2a pins re-asserted).
;; =============================================================================

(deftest cycle1-canonicalize-stamps-observation-markers-additively
  (testing "an observation-type draft is stamped :grain/observation? true +
            :grain/fields (normalized keying-field set); an entity-type draft is
            NOT stamped; and the W2a URI collapse is byte-for-byte unchanged"
    (let [drafts [(obs-row "i1" "p1" "l1" "c1" "xA" "yA")
                  (obs-row "i1" "p1" "l1" "c1" "xB" "yB")]
          {:keys [concept-drafts]} (extract/canonicalize-drafts
                                    observation-spec drafts [])]
      (is (every? #(true? (:grain/observation? %)) concept-drafts)
          "every observation draft carries :grain/observation? true")
      (is (every? #(= #{"obsa" "obsb" "obsc" "obsd"} (:grain/fields %)) concept-drafts)
          ":grain/fields is the NORMALIZED keying-field name set")
      ;; W2a collapse pin: two rows, same 4 grain values → ONE canonical URI.
      (is (= 1 (count (distinct (map :uri concept-drafts))))
          "W2a pin: same grain-tuple collapses to ONE canonical URI (unchanged)")
      (is (every? #(re-find #"^earningsobservation/" (:uri %)) concept-drafts)
          "W2a pin: canonical URI minted from the grain values (unchanged)"))
    ;; entity drafts are NOT stamped (behavior-preserving default)
    (let [ent [{:uri "row/prog1" :label "Prog 1" :entity-type "Program"
                :attributes {"PROG_K" "prog1"}}]
          {:keys [concept-drafts degraded]} (extract/canonicalize-drafts
                                             entity-spec ent [])]
      (is (not (contains? (first concept-drafts) :grain/observation?))
          "an ENTITY draft is NOT stamped :grain/observation?")
      (is (not (contains? (first concept-drafts) :grain/fields))
          "an ENTITY draft is NOT stamped :grain/fields")
      (is (empty? degraded) "W2a pin: the entity draft canonicalizes cleanly"))))

(deftest cycle1-w2a-collapse-pins-hold-under-the-additive-stamp
  (testing "the exact W2a collapse pins (distinct-grain-tuple URIs, full rewrite
            map, no degrade) are unchanged after the additive stamp"
    (let [grain-tuples [["inst1" "prog1" "lvl1" "coh1"]
                        ["inst1" "prog2" "lvl1" "coh1"]
                        ["inst2" "prog1" "lvl2" "coh2"]]
          qualifier-dims [["xA" "yA"] ["xA" "yB"] ["xB" "yA"] ["xB" "yB"]]
          drafts (vec (for [[a b c d] grain-tuples
                            [x y] qualifier-dims]
                        (obs-row a b c d x y)))
          {:keys [concept-drafts uri-rewrite-map degraded]}
          (extract/canonicalize-drafts observation-spec drafts [])]
      (is (= 12 (count drafts)) "fixture sanity: 12 ROW drafts")
      (is (= 3 (count (distinct (map :uri concept-drafts))))
          "W2a pin: 12 rows / 3 grain-tuples → 3 canonical URIs")
      (is (= 12 (count uri-rewrite-map))
          "W2a pin: every row URI rewritten")
      (is (= 3 (count (distinct (vals uri-rewrite-map))))
          "W2a pin: onto exactly 3 grain URIs")
      (is (empty? degraded) "W2a pin: nothing degrades"))))

;; =============================================================================
;; Cycle 2 (LOAD-BEARING) — union-concept-drafts-by-uri on a stamped observation
;; group whose drafts differ ONLY on non-grain dims → ONE merged draft whose
;; :attributes carry those dims as DISTINCT-VALUE VECTORS, NO :requires-review?,
;; NO :attribute-conflicts; :qualifiers-folded counts it; markers stripped.
;; =============================================================================

(deftest cycle2-observation-nongrain-conflicts-fold-to-multivalued-qualifiers
  (testing "two collapsed observation rows differing on DIM_X/DIM_Y fold those
            dims to distinct-value VECTORS with no review, count in
            :qualifiers-folded, and drop the :grain/* markers"
    (let [;; two rows, SAME grain tuple, DIFFERENT qualifier dims →
          ;; canonicalize collapses to one URI + stamps the markers.
          {:keys [concept-drafts]} (extract/canonicalize-drafts
                                    observation-spec
                                    [(obs-row "i1" "p1" "l1" "c1" "xA" "yA")
                                     (obs-row "i1" "p1" "l1" "c1" "xB" "yB")]
                                    [])
          _ (is (= 1 (count (distinct (map :uri concept-drafts))))
                "precondition: the two rows share ONE canonical URI")
          {:keys [drafts qualifiers-folded groups-merged conflicts]}
          (rlm/union-concept-drafts-by-uri concept-drafts)
          merged (first drafts)
          attrs (:attributes merged)]
      (is (= 1 (count drafts)) "the group collapses to ONE merged draft")
      (is (= 1 groups-merged) "one URI group merged >1 draft")
      ;; the non-grain dims are DISTINCT-VALUE VECTORS (kept + alternatives)
      (is (= ["xA" "xB"] (get attrs "DIM_X"))
          "DIM_X folds to the order-stable distinct-value vector")
      (is (= ["yA" "yB"] (get attrs "DIM_Y"))
          "DIM_Y folds to the order-stable distinct-value vector")
      ;; the grain fields (identical across rows) stay SCALAR
      (is (= "i1" (get attrs "OBS_A")) "grain field OBS_A stays a scalar")
      (is (= "c1" (get attrs "OBS_D")) "grain field OBS_D stays a scalar")
      ;; NO review — the fold is expected, not a defect
      (is (not (contains? attrs :requires-review?))
          "NO :requires-review? on a folded observation")
      (is (not (contains? attrs :attribute-conflicts))
          "NO :attribute-conflicts on a folded observation")
      (is (empty? conflicts)
          "the folded qualifiers are NOT surfaced as review-triggering conflicts")
      ;; the folded count is surfaced (the deferred case-b signal stays visible)
      (is (= 1 qualifiers-folded)
          ":qualifiers-folded counts the one observation that folded ≥1 qualifier")
      ;; the transient routing markers are STRIPPED from the landed draft
      (is (not (contains? merged :grain/observation?))
          ":grain/observation? is stripped from the merged draft")
      (is (not (contains? merged :grain/fields))
          ":grain/fields is stripped from the merged draft"))))

;; =============================================================================
;; Cycle 3 (NO REGRESSION) — the SAME collision on a plain ENTITY group (no
;; :grain/observation?) STILL stamps :requires-review? + :attribute-conflicts.
;; =============================================================================

(deftest cycle3-entity-collision-still-review-stamps-unchanged
  (testing "a same-key/different-value collision on a plain ENTITY group (never
            stamped observation) preserves today's behavior EXACTLY:
            :requires-review? true + :attribute-conflicts, and no folding"
    (let [entity-group [{:uri "ent/1" :label "Ent 1"
                         :attributes {"COLOR" "red"}}
                        {:uri "ent/1" :label "Ent 1"
                         :attributes {"COLOR" "blue"}}]
          {:keys [drafts qualifiers-folded conflicts]}
          (rlm/union-concept-drafts-by-uri entity-group)
          attrs (:attributes (first drafts))]
      (is (= 1 (count drafts)) "the entity group still collapses to one draft")
      (is (true? (:requires-review? attrs))
          "entity collision STILL stamps :requires-review? true (unchanged)")
      (is (= {"COLOR" ["red" "blue"]} (:attribute-conflicts attrs))
          "entity collision STILL stamps :attribute-conflicts (unchanged)")
      ;; the kept value is deterministic (defining draft / first carrier)
      (is (= "red" (get attrs "COLOR")) "the kept scalar value is unchanged")
      (is (= 0 qualifiers-folded)
          "an entity group folds NOTHING — :qualifiers-folded stays 0")
      (is (= 1 (count conflicts))
          "the entity conflict is still surfaced in :conflicts (unchanged)"))))

;; =============================================================================
;; Cycle 4 — grain-field values are identical within a URI (they can't conflict):
;; a grain field NEVER folds and NEVER review-stamps for an observation; and the
;; robustness clause: were a grain field to somehow differ, it stays a GENUINE
;; conflict (never silently folded into a qualifier).
;; =============================================================================

(deftest cycle4-grain-field-never-folds-never-review-stamps
  (testing "in a proper observation group the grain fields are identical → they
            appear as SCALARS, are not folded, and trigger no review"
    (let [{:keys [concept-drafts]} (extract/canonicalize-drafts
                                    observation-spec
                                    [(obs-row "i1" "p1" "l1" "c1" "xA" "yA")
                                     (obs-row "i1" "p1" "l1" "c1" "xB" "yB")]
                                    [])
          {:keys [drafts]} (rlm/union-concept-drafts-by-uri concept-drafts)
          attrs (:attributes (first drafts))]
      (doseq [gf ["OBS_A" "OBS_B" "OBS_C" "OBS_D"]]
        (is (string? (get attrs gf))
            (str gf " (a grain field) stays a SCALAR — never folded to a vector")))
      (is (not (contains? attrs :requires-review?))
          "identical grain fields never trigger review")))
  (testing "robustness clause — a grain-field key that SOMEHOW carries differing
            values within a URI is a GENUINE conflict (review-stamped), NEVER
            silently folded as a qualifier"
    (let [;; hand-stamped so a grain field (OBS_A) differs within one URI — an
          ;; impossible-by-construction case the code must still handle safely.
          pathological [{:uri "earningsobservation/i1/p1/l1/c1" :label "Obs"
                         :grain/observation? true
                         :grain/fields #{"obsa"}
                         :attributes {"OBS_A" "i1" "DIM_X" "xA"}}
                        {:uri "earningsobservation/i1/p1/l1/c1" :label "Obs"
                         :grain/observation? true
                         :grain/fields #{"obsa"}
                         :attributes {"OBS_A" "DIFFERENT" "DIM_X" "xB"}}]
          {:keys [drafts qualifiers-folded conflicts]}
          (rlm/union-concept-drafts-by-uri pathological)
          attrs (:attributes (first drafts))]
      (is (= ["xA" "xB"] (get attrs "DIM_X"))
          "the non-grain DIM_X still folds to a qualifier vector")
      (is (true? (:requires-review? attrs))
          "the impossible grain-field conflict stays a GENUINE review flag")
      (is (= {"OBS_A" ["i1" "DIFFERENT"]} (:attribute-conflicts attrs))
          "the grain-field conflict is surfaced, NOT folded away")
      (is (= 1 (count conflicts))
          "the genuine grain-field conflict reaches :conflicts")
      (is (= 1 qualifiers-folded)
          "the non-grain qualifier still counted (the group folded ≥1)"))))

;; =============================================================================
;; Cycle 5 — :qualifiers-folded reaches compile-discovery-source!'s provenance
;; (through the event-store projection read-back).
;; =============================================================================

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/w2c-qualifier-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test"}))]
    {:event-store store
     :cache cache
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :event-pubsub ps
     ::cache-dir dir}))

(defn- stop-ctx [ctx]
  (rmp/l1-clear!)
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [s (:event-store ctx)] (es/stop s))
  (when-let [d (::cache-dir ctx)]
    (let [f (java.io.File. d)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-ctx [[sym] & body]
  `(let [~sym (make-ctx)]
     (try ~@body (finally (stop-ctx ~sym)))))

(defn- create-test-ontology!
  [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "W2c fixture " (random-uuid))
         :scope :custom})))

(defn- concepts-by-uri [ctx oid]
  (into {} (map (juxt :uri identity))
        (filter #(= oid (:ontology-id %)) (rm/get-concepts ctx {}))))

(deftest cycle5-qualifiers-folded-reaches-provenance-and-lands-no-review
  (testing "two stamped observation drafts sharing a URI, differing on a
            non-grain dim, land ONE concept whose folded qualifier is a
            multi-valued attribute with NO review, and provenance carries
            :qualifiers-folded 1"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            stamped [{:uri "obs/1" :label "Obs 1"
                      :description "Synthetic observation." :scope :custom
                      :grain/observation? true :grain/fields #{"obsa"}
                      :attributes {"OBS_A" "a" "DIM_X" "xA"}}
                     {:uri "obs/1" :label "Obs 1"
                      :description "Synthetic observation." :scope :custom
                      :grain/observation? true :grain/fields #{"obsa"}
                      :attributes {"OBS_A" "a" "DIM_X" "xB"}}]
            stub (ontology/compile-discovery-source!
                  ctx oid {:status :emitted-drafts
                           :emitted-concepts stamped
                           :emitted-relationships []
                           :emitted-axioms []
                           :rlm-trace []})
            prov (:discovery-provenance stub)
            by-uri (concepts-by-uri ctx oid)
            landed (get by-uri "obs/1")
            landed-attrs (:attributes landed)]
        (is (= 1 (:concepts-emitted prov)) "exactly ONE concept lands")
        (is (= 1 (:qualifiers-folded prov))
            ":qualifiers-folded reaches provenance")
        ;; the folded qualifier landed as a multi-valued attribute (string keys
        ;; are keywordized verbatim — no case change — by the create-concept
        ;; command's attribute coercion, so "DIM_X" → :DIM_X).
        (is (= ["xA" "xB"] (:DIM_X landed-attrs))
            "the folded non-grain dim landed as a distinct-value vector")
        (is (= "a" (:OBS_A landed-attrs)) "the grain field landed as a scalar")
        ;; the fold means NO review stamp reached the landed concept
        (is (not (contains? landed-attrs :requires-review?))
            "no :requires-review? on the landed observation")
        (is (not (contains? landed-attrs :attribute-conflicts))
            "no :attribute-conflicts on the landed observation")
        ;; and the transient routing markers never reached the concept
        (is (not (contains? landed-attrs :grain/observation?))
            "the routing markers did not leak into the landed attributes")))))

(deftest cycle5-entity-landing-has-zero-qualifiers-folded
  (testing "a plain entity landing (no observation markers) reports
            :qualifiers-folded 0 in provenance (behavior-preserving default)"
    (with-ctx [ctx]
      (let [oid (create-test-ontology! ctx)
            stub (ontology/compile-discovery-source!
                  ctx oid {:status :emitted-drafts
                           :emitted-concepts [{:uri "ent/1" :label "Ent 1"
                                               :description "Synthetic entity."
                                               :scope :custom
                                               :attributes {"CODE" "1"}}]
                           :emitted-relationships []
                           :emitted-axioms []
                           :rlm-trace []})
            prov (:discovery-provenance stub)]
        (is (= 1 (:concepts-emitted prov)))
        (is (= 0 (:qualifiers-folded prov))
            "a non-observation landing folds nothing")))))
