(ns ai.obney.orc.ontology.uri-s2b-value-recovery-test
  "URI-S2b — the reconcile-time VALUE-BASED RECOVERY NET (the safety net BELOW
   S-2a).

   S-2a PREVENTS the escape at extract (stamps `:entity-type` pre-GC-1). S-2b is
   the reconcile-time RECOVERY for anything S-2a still misses: a `:no-entity-type`-
   degraded concept (canonicalize-drafts could mint no canonical URI for it, so it
   kept its free-form `:uri` and carries NO stamped `:type`/`:kind`) whose keying
   VALUE — recovered from its `:attributes` under a KNOWN single-field entity
   keying field (S-1's `single-field-keying-index`) — BYTE-matches an EXISTING
   canonical entity URI `<entity-type>/<value>`. On a match it MERGES into that
   entity URI via an S08 equivalence (`:same-as`), reusing the EXISTING
   equivalence-recording path (`record-equivalence`) + the dedup alignment
   primitives (`recover-via-value` / `mint-canonical-uri` / `nearest-variant`) —
   NOT a new fuzzy matcher, NOT a new merge mechanism.

   No fabrication: a degraded concept matching NO existing entity keeps degrading
   honestly and is SURFACED — never force-merged. Metadata coalesces toward the
   better: the equivalence records against the entity URI, so the entity's
   `:type`/`:kind` is preserved (the degraded draft's nil metadata never overwrites
   it).

   Cycles 1-2 exercise the PURE matcher `value-recovery-equivalence-drafts`
   through its public interface (NO Grain, NO LLM). Cycle 3 drives the FULL
   recovery-then-record path over a REAL in-memory Grain store (real commands →
   events → projection; state asserted by reading the projection back — Discipline
   #7). Synthetic concepts; NO domain names in the implementation (Discipline 12)."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as recon]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

;; A single-field institution key (unitid) — the ipeds fragmentation shape.
(def ^:private model-specs
  [{:entity-types [{:type "institution" :uri-keying-fields ["unitid"]}]}])

(def ^:private idx (extract/single-field-keying-index model-specs))

;; ===========================================================================
;; Cycle 1 — a :no-entity-type degraded concept whose keying VALUE byte-matches
;; an EXISTING canonical entity URI `<entity-type>/<value>` → an equivalence into
;; that entity URI (the ipeds `inst:<UNITID>` → `institution/<UNITID>` fold).
;; ===========================================================================

(deftest cycle1-degraded-value-match-yields-equivalence-into-entity-uri
  (testing "a degraded concept (no :type) carrying unitid=u1 whose value names the
            EXISTING entity `institution/u1` → ONE equivalence {degraded ->
            institution/u1}; the entity itself is NOT self-merged"
    (let [concepts [{:uri "institution/u1" :type "institution" :kind "entity"
                     :attributes {"unitid" "u1"}}             ; the canonical entity
                    {:uri "inst:u1" :attributes {"unitid" "u1"}}]  ; degraded reference
          {:keys [equivalences surfaced]}
          (extract/value-recovery-equivalence-drafts concepts idx)]
      (is (= [{:source-uri "inst:u1" :target-uri "institution/u1"}] equivalences)
          "the degraded concept folds into the canonical entity URI (value-identity)")
      (is (empty? surfaced)
          "nothing surfaced — the value matched an existing entity")
      (is (not-any? #(= (:source-uri %) (:target-uri %)) equivalences)
          "no self-merge (the entity's own key does not fold it into itself)"))))

;; ===========================================================================
;; Cycle 2 — a degraded concept matching NO existing entity → kept + SURFACED,
;; NEVER force-merged (invariant 2/3 — no fabrication).
;; ===========================================================================

(deftest cycle2-degraded-no-match-is-surfaced-never-merged
  (testing "a degraded concept carrying unitid=u999, for which NO institution/u999
            exists → ZERO equivalences, the concept SURFACED (kept degrading
            honestly — no fabricated target)"
    (let [concepts [{:uri "institution/u1" :type "institution" :kind "entity"
                     :attributes {"unitid" "u1"}}
                    {:uri "inst:u999" :attributes {"unitid" "u999"}}]  ; novel — no match
          {:keys [equivalences surfaced]}
          (extract/value-recovery-equivalence-drafts concepts idx)]
      (is (empty? equivalences)
          "no equivalence fabricated for a value with no existing entity")
      (is (= #{"inst:u999"} (set (map :uri surfaced)))
          "the novel degraded concept is SURFACED (kept + visible), not merged"))))

;; ===========================================================================
;; Cycle 2b — a degraded concept must NOT merge into an OBSERVATION (K2 — never
;; fold an entity reference into an observation, even on a value match).
;; ===========================================================================

(deftest cycle2b-degraded-never-merges-into-observation-k2
  (testing "an existing `:kind observation` URI that byte-matches the recovered
            value is NOT a merge target (K2 KEEP-guard intent preserved) — the
            degraded concept is surfaced, not folded into the observation"
    (let [concepts [{:uri "institution/u1" :kind "observation" :type "institution"
                     :attributes {"unitid" "u1"}}                 ; observation, not entity
                    {:uri "inst:u1" :attributes {"unitid" "u1"}}]
          {:keys [equivalences surfaced]}
          (extract/value-recovery-equivalence-drafts concepts idx)]
      (is (empty? equivalences)
          "no equivalence into an observation target (K2 intent)")
      (is (= #{"inst:u1"} (set (map :uri surfaced)))
          "the degraded concept is surfaced, never force-merged into an observation"))))

;; ===========================================================================
;; Cycle 2c — with an EMPTY keying index the net is a total no-op (the collapse is
;; model-spec-driven, never a hardcoded field — Discipline 12, behavior-preserving).
;; ===========================================================================

(deftest cycle2c-empty-index-is-a-total-no-op
  (testing "no single-field keying correspondence → no equivalence, everything a
            no-op (degraded concepts are not even considered without an index)"
    (let [concepts [{:uri "institution/u1" :type "institution" :kind "entity"
                     :attributes {"unitid" "u1"}}
                    {:uri "inst:u1" :attributes {"unitid" "u1"}}]
          {:keys [equivalences]}
          (extract/value-recovery-equivalence-drafts concepts {})]
      (is (empty? equivalences)
          "empty index → the net fires nothing (model-spec-driven, not hardcoded)"))))

;; ---------------------------------------------------------------------------
;; Real-Grain harness (mirrors resolve_then_commit_test — no ColBERT/LLM)
;; ---------------------------------------------------------------------------

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/s2b-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir dir :db-name "test"}))]
    {:event-store store :cache cache :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :event-pubsub ps ::cache-dir dir}))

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

(defn- new-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "URI-S2b fixture " (random-uuid))
         :scope :custom})))

(defn- land! [ctx oid concepts rels]
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts concepts :emitted-relationships rels}))

(defn- equiv-events-decoded
  "Every :ontology/equivalence-recorded event for `oid`'s alignment section,
   decoded from the store (never a byte-regex)."
  [ctx oid]
  (->> (es/read (:event-store ctx)
                {:tags #{[:ontology (dt/default-alignment-section-id oid)]}
                 :tenant-id (:tenant-id ctx)})
       (into [])
       (filterv #(= :ontology/equivalence-recorded (:event/type %)))))

(defn- decoded-pair [e] #{(:source-uri e) (:target-uri e)})

;; ===========================================================================
;; Cycle 3 — FULL recovery-then-record over REAL Grain: the equivalence LANDS
;; (asserted via the projection AND decoded events), the entity's :type/:kind is
;; PRESERVED (metadata coalesced toward the better — the degraded nil never
;; overwrites), AND a truly-novel degraded concept lands NO equivalence.
;; ===========================================================================

(deftest cycle3-recovery-lands-equivalence-preserves-entity-metadata
  (testing "recovery equivalences are RECORDED (projection + decoded events);
            the entity keeps its :type/:kind; a novel degraded concept is not
            fabricated a target"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid
                     [{:uri "institution/u1" :label "Real University"
                       :description "A rich institution profile."
                       :kind "entity" :type "institution"
                       :attributes {"unitid" "u1"}}
                      {:uri "inst:u1" :label "u1 stub"
                       :description "A degraded institution reference."
                       :attributes {"unitid" "u1"}}
                      {:uri "inst:u999" :label "u999 stub"
                       :description "A novel degraded institution reference."
                       :attributes {"unitid" "u999"}}]
                     [])
            concepts (rm/get-concepts ctx {:ontology-id oid})
            {:keys [equivalences]}
            (extract/value-recovery-equivalence-drafts concepts idx)
            rec (recon/record-recovery-equivalences! ctx oid equivalences)
            equivs (rm/get-equivalences ctx (dt/default-alignment-section-id oid))
            events (equiv-events-decoded ctx oid)
            ;; Observe metadata preservation through the URI-keyed concepts
            ;; projection: the K2/T5 `:kind`/`:type` self-describe there (it is
            ;; the channel the cross-kind KEEP-guard reads them off). The
            ;; section-keyed `get-concepts` projection structurally OMITS
            ;; `:kind`/`:type` (a pre-existing read-model asymmetry, unrelated to
            ;; S-2b), so it is the wrong channel to observe preservation through.
            ;; S-2b records ONLY an equivalence into the alignment section and
            ;; emits NO concept event, so had it erroneously overwritten the
            ;; entity, THIS projection would show it — the assertion is load-bearing.
            entity (rm/get-concept-by-uri ctx "institution/u1")]
        (is (contains? (set (:same-as equivs)) #{"inst:u1" "institution/u1"})
            "the recovery equivalence is in the equivalences PROJECTION (:same-as)")
        (is (some #(= #{"inst:u1" "institution/u1"} (decoded-pair %)) events)
            "the recovery equivalence is a DECODED equivalence-recorded event (not a bare append)")
        (is (= 1 (:recorded-count rec))
            "exactly one equivalence recorded (the single value-match)")
        (is (not-any? #(contains? % "inst:u999")
                      (map decoded-pair events))
            "the truly-novel degraded concept (u999) records NO equivalence (no fabrication)")
        (is (= "institution" (:type entity)) "the entity's :type is preserved")
        (is (= "entity" (:kind entity)) "the entity's :kind is preserved")
        (is (= "Real University" (:label entity))
            "the entity's rich label is preserved (degraded nil never overwrote it)")))))

;; ===========================================================================
;; Cycle 3b — IDEMPOTENT recording: re-running the recovery records the SAME pair
;; only ONCE (reuses the K3 emission-idempotency seam) — no duplicate events.
;; ===========================================================================

(deftest cycle3b-recovery-recording-is-idempotent
  (testing "recording the same recovery equivalence twice emits the event ONCE
            (K3 emission-idempotency via the equivalences projection seed)"
    (with-ctx [ctx]
      (let [oid (new-ontology! ctx)
            _ (land! ctx oid
                     [{:uri "institution/u1" :label "Real University"
                       :description "A rich institution profile." :kind "entity"
                       :type "institution" :attributes {"unitid" "u1"}}
                      {:uri "inst:u1" :label "u1 stub"
                       :description "A degraded institution reference."
                       :attributes {"unitid" "u1"}}]
                     [])
            concepts (rm/get-concepts ctx {:ontology-id oid})
            {:keys [equivalences]} (extract/value-recovery-equivalence-drafts concepts idx)
            _ (recon/record-recovery-equivalences! ctx oid equivalences)
            _ (recon/record-recovery-equivalences! ctx oid equivalences) ; re-run
            events (equiv-events-decoded ctx oid)
            pair-events (filterv #(= #{"inst:u1" "institution/u1"} (decoded-pair %)) events)]
        (is (= 1 (count pair-events))
            (str "the recovery pair is recorded EXACTLY once across re-runs (K3) — got "
                 (count pair-events)))))))
