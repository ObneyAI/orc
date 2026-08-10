(ns ai.obney.orc.ontology.type-wellformedness-test
  "SL-B3 — the deterministic, purely STRUCTURAL type/URI WELL-FORMEDNESS GUARD at
   the universal landing chokepoint (`compile-discovery-source!` →
   `partition-concept-drafts`) that BOTH `reconcile-drafts!` and
   `resolve-then-commit!` share, plus the vocabulary-layer universality
   (`canonical-types` + `admit-proposal`).

   A concept's entity-type becomes its canonical URI TYPE-PREFIX
   (`mint-canonical-uri`); a degenerate type (single-letter code column; a bare
   column-header used verbatim) forms its OWN permanent keying scheme
   (`dedup-cascade/uri-type-prefix`) and entrenches as irreversible
   fragmentation. The guard is structural/relational — NO banned words, NO source
   names, NO tuned per-corpus constant.

   Cycles (each through a PUBLIC seam; landing asserted via the concepts
   PROJECTION read-back + provenance):
     1. `well-formed-type?` pure predicate — single-letter → false; type equal to
        a real header → false; a proper vocab type → true (even alongside a header
        it is a STEM of — no false positive); blank/nil → false.
     2. A draft with a single-letter-type URI is partitioned to
        `:malformed-concepts-skipped` (counted + sampled), NOT committed.
     3. A column-fragment type (a bare sampled column-header) is quarantined at
        `admit-proposal` (the reachable-headers seam) — never admitted to vocab.
     4. Vocabulary universality — a malformed type cannot ENTER `canonical-types`
        nor be admitted by `admit-proposal`.
     5. SYSTEMIC — a source whose malformed fraction exceeds the majority
        threshold FAILS loudly; below the sample floor it proceeds with the junk
        quarantined + surfaced.
     6. A WELL-FORMED graph is untouched (no false positives — every legitimate
        type/URI passes; the happy path is byte-identical)."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

;; ===========================================================================
;; Test context (mirrors the malformed-draft-accounting / mt4 / v18 harness)
;; ===========================================================================

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/type-wellformedness-test-" (random-uuid))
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

(defn- concepts-by-uri [ctx oid]
  (into {} (map (juxt :uri identity))
        (filter #(= oid (:ontology-id %)) (rm/get-concepts ctx {}))))

(defn- land! [ctx oid concepts relationships]
  (ontology/create-ontology!
   ctx {:command/id oid
        :name (str "Type well-formedness fixture " oid)
        :scope :custom})
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts
            (mapv (fn [concept]
                    (cond-> concept
                      (and (map? concept)
                           (:label concept)
                           (not (:description concept)))
                      (assoc :description (str (:label concept) " fixture"))))
                  concepts)
            :emitted-relationships relationships
            :emitted-axioms []
            :rlm-trace []}))

;; ===========================================================================
;; Cycle 1 — the PURE `well-formed-type?` structural predicate
;; ===========================================================================

(deftest cycle1-well-formed-type-predicate
  (testing "min length ≥ 2 — a single-letter type is NOT well-formed"
    (is (false? (vb/well-formed-type? "H")))
    (is (false? (vb/well-formed-type? "C"))))
  (testing "blank / nil type is NOT well-formed"
    (is (false? (vb/well-formed-type? "")))
    (is (false? (vb/well-formed-type? "   ")))
    (is (false? (vb/well-formed-type? nil))))
  (testing "a proper multi-char vocab type IS well-formed"
    (is (true? (vb/well-formed-type? "Occupation")))
    (is (true? (vb/well-formed-type? "Program"))))
  (testing "check 2 — a type EQUAL to a real column header is NOT well-formed
            (a bare column-fragment used verbatim)"
    (is (false? (vb/well-formed-type? "Element ID" ["Element ID" "Scale ID"])))
    (is (false? (vb/well-formed-type? "scale_id" ["Element ID" "Scale ID"]))))
  (testing "NO false positive — a legit type that is a STEM of a header still
            passes (equality, not affix): `Occupation` alongside `Occupation Title`"
    (is (true? (vb/well-formed-type? "Occupation" ["Occupation Title" "SOC Code"])))))

;; ===========================================================================
;; Cycle 2 — a single-letter-type URI draft is quarantined at the landing gate
;; ===========================================================================

(deftest cycle2-single-letter-type-uri-is-quarantined
  (testing "A draft whose URI type-prefix is a single letter (`h/…`, or a bare
            `H`) is partitioned to :malformed-concepts-skipped (counted +
            sampled) and does NOT land, while the well-formed drafts land."
    (with-ctx [ctx]
      (let [oid (random-uuid)
            stub (land! ctx oid
                        [{:uri "occupation/151234" :label "Software Developers"
                          :scope :custom}
                         ;; malformed — single-letter code-column type used verbatim
                         {:uri "h/151234" :label "Bogus H artifact" :scope :custom}
                         ;; malformed — a bare single-letter URI (no delimiter)
                         {:uri "C" :label "Bogus C artifact" :scope :custom}
                         {:uri "program/0100" :label "Agriculture" :scope :custom}]
                        [])
            prov (:discovery-provenance stub)
            by-uri (concepts-by-uri ctx oid)]
        (is (= 2 (count by-uri)) "only the two well-formed drafts landed")
        (is (some? (get by-uri "occupation/151234")))
        (is (some? (get by-uri "program/0100")))
        (is (nil? (get by-uri "h/151234")) "the single-letter-type draft did NOT land")
        (is (nil? (get by-uri "C")) "the bare single-letter draft did NOT land")
        (is (= 2 (:concepts-emitted prov)))
        (is (= 2 (:malformed-concepts-skipped prov))
            "both degenerate-type drafts are COUNTED")
        (is (vector? (:malformed-samples prov)))
        (is (seq (:malformed-samples prov)) "the quarantine is SAMPLED, not silent")
        (is (some #(re-find #"h/151234|Bogus" %) (:malformed-samples prov))
            "the sample carries the raw offending draft")))))

;; ===========================================================================
;; Cycle 3 — a column-fragment type is quarantined at admit-proposal (the
;; reachable-headers seam: the origin container's sampled keys ARE present).
;; ===========================================================================

(deftest cycle3-column-fragment-type-is-quarantined-at-admission
  (testing "A proposed entity-type that is a bare sampled column header (a
            split-token / column-fragment) is REJECTED :malformed-type — it never
            enters the vocabulary."
    (let [sample-rows [{"Element ID" "1.A.1" "Scale ID" "IM" "Data Value" "4.2"}
                       {"Element ID" "1.A.2" "Scale ID" "LV" "Data Value" "3.1"}]
          ;; the proposed type IS a real column header, verbatim
          out (vb/admit-proposal [] sample-rows
                                 {:type "Element ID" :uri-keying-fields ["Element ID"]})]
      (is (= :rejected (:outcome out)))
      (is (false? (:admitted? out)))
      (is (= :malformed-type (:reason out))
          "rejected specifically as a malformed (bare-header) type")))
  (testing "a single-letter proposed type is likewise rejected :malformed-type"
    (let [out (vb/admit-proposal [] [{"Element ID" "1"}]
                                 {:type "H" :uri-keying-fields ["Element ID"]})]
      (is (= :malformed-type (:reason out))))))

;; ===========================================================================
;; Cycle 4 — vocabulary universality: a malformed type cannot ENTER the vocab
;; nor be admitted (both leaks closed with ONE shared predicate).
;; ===========================================================================

(deftest cycle4-vocabulary-membership-universality
  (testing "canonical-types DROPS a single-letter entry — a malformed type can
            never enter the vocabulary"
    (let [vocab (vb/canonical-types
                 {:entity-types [{:type "Occupation" :uri-keying-fields ["SOC"]}
                                 {:type "H" :uri-keying-fields ["Element ID"]}]})]
      (is (= 1 (count vocab)))
      (is (= "Occupation" (:type (first vocab))))
      (is (not-any? #(= "H" (:type %)) vocab) "the single-letter type is gone")))
  (testing "the now-clean vocabulary cannot resolve a single-letter type"
    (let [vocab (vb/canonical-types
                 {:entity-types [{:type "Occupation" :uri-keying-fields ["SOC"]}]})]
      (is (nil? (vb/resolve-entity-type vocab "H")))))
  (testing "admit-proposal shares the predicate — a malformed type is not admitted"
    (let [out (vb/admit-proposal [] [{"soc" "1"}]
                                 {:type "H" :uri-keying-fields ["soc"]})]
      (is (not (:admitted? out)))
      (is (= :malformed-type (:reason out))))))

;; ===========================================================================
;; Cycle 5 — SYSTEMIC: a majority-malformed source fails LOUDLY; below the
;; sample floor the source proceeds with quarantine + surface.
;; ===========================================================================

(deftest cycle5-systemic-majority-malformed-fails-loudly
  (testing "A source whose MAJORITY of a statistically-meaningful sample carries
            a degenerate URI type-prefix FAILS the source loudly (a broken
            transform) rather than landing the degraded remainder."
    (with-ctx [ctx]
      (let [oid (random-uuid)
            ;; 60 drafts, 40 single-letter-type (67% > 0.5) — over the majority
            ;; threshold AND over the 50-draft sample floor.
            good (for [i (range 20)]
                   {:uri (str "occupation/" i) :label (str "Occ " i) :scope :custom})
            junk (for [i (range 40)]
                   {:uri (str "h/" i) :label (str "Junk " i) :scope :custom})
            ex (try (land! ctx oid (vec (concat good junk)) [])
                    nil
                    (catch clojure.lang.ExceptionInfo e e))]
        (is (some? ex) "the source failed loudly (threw)")
        (is (= :systemic-malformed-fraction (:reason (ex-data ex))))
        (is (> (:malformed-fraction (ex-data ex)) 0.5))
        ;; nothing landed — the loud fail precedes any emission
        (is (empty? (concepts-by-uri ctx oid))
            "no concept landed on a systemic-fail source"))))
  (testing "BELOW the sample floor, a majority-malformed batch does NOT fail
            loudly — it proceeds with per-draft quarantine + loud accounting."
    (with-ctx [ctx]
      (let [oid (random-uuid)
            ;; 4 drafts, 3 malformed (75%) but under the 50-draft floor.
            stub (land! ctx oid
                        [{:uri "occupation/1" :label "Occ 1" :scope :custom}
                         {:uri "h/1" :label "Junk 1" :scope :custom}
                         {:uri "h/2" :label "Junk 2" :scope :custom}
                         {:uri "C" :label "Junk 3" :scope :custom}]
                        [])
            prov (:discovery-provenance stub)]
        (is (= 1 (:concepts-emitted prov)) "the one well-formed draft landed")
        (is (= 3 (:malformed-concepts-skipped prov)) "the junk is quarantined")
        (is (= 1 (count (concepts-by-uri ctx oid))))))))

;; ===========================================================================
;; Cycle 6 — a WELL-FORMED graph is untouched (no false positives; the load-
;; bearing regression guard).
;; ===========================================================================

(deftest cycle6-well-formed-graph-untouched
  (testing "Every legitimate multi-char type / URI passes — zero malformed
            counts, and the concepts land byte-identically to before the guard."
    (with-ctx [ctx]
      (let [oid (random-uuid)
            drafts [{:uri "occupation/151234" :label "Software Developers"
                     :entity-type "Occupation" :scope :custom
                     :attributes {:soc "15-1234"}}
                    {:uri "program/010000" :label "Agriculture"
                     :entity-type "Program" :scope :custom}
                    ;; a free-form colon-scheme URI — prefix `skill`, well-formed
                    {:uri "skill:2.A.1.a" :label "Reading Comprehension"
                     :entity-type "Skill" :scope :custom}
                    ;; a two-char type — exactly at the min-length floor, passes
                    {:uri "hr/42" :label "HR Entity" :scope :custom}]
            stub (land! ctx oid drafts [])
            prov (:discovery-provenance stub)
            by-uri (concepts-by-uri ctx oid)]
        (is (= 4 (count by-uri)) "all four legitimate drafts landed")
        (is (= 4 (:concepts-emitted prov)))
        (is (= 0 (:malformed-concepts-skipped prov)) "ZERO false positives")
        (is (not (contains? prov :malformed-samples))
            ":malformed-samples absent on a clean landing")
        (is (some? (get by-uri "skill:2.A.1.a")))
        (is (some? (get by-uri "hr/42")))))))
