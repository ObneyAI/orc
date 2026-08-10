(ns ai.obney.orc.ontology.tp1s1-grain-preblock-test
  "TP1-S1 — grain PRE-BLOCK (keystone). The W3 identity keying-guard proves a
   same-scheme / different-URI pair distinct FROM THE URI ALONE, before any merge
   tier. This slice relocates that verdict from SCORING-time to BLOCKING-time: the
   same pairs are never enqueued as candidates. Identical graph, wasted scoring
   gone (COST-NOT-OUTCOME).

   The shared pure predicate `dedup/same-canonical-scheme?` (built on
   `dedup/uri-type-prefix`, the keying-guard's own input) is applied at BOTH
   candidate-generation sites — `identity-resolution/draft-neighbors-in-index`
   (reconcile hot path) and `dedup/candidate-pairs-from-buckets` (greenfield) —
   and the property test below pins it to the keying-guard verdict so they cannot
   drift."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.test.check.clojure-test :refer [defspec]]
            [clojure.test.check.properties :as prop]
            [clojure.test.check.generators :as gen]
            [ai.obney.orc.ontology.core.dedup-cascade :as dedup]
            [ai.obney.orc.ontology.core.identity-resolution :as idres]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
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

;; ---------------------------------------------------------------------------
;; Synthetic blocking index — build buckets/by-uri from real band-keys so the
;; occupants populate EXACTLY the draft's bands (they share the draft's label,
;; so `dedup/concept-band-keys` gives identical bands). No store, no LLM.
;; ---------------------------------------------------------------------------

(def ^:private shared-label "Registered Nurses")
(def ^:private shared-desc "Nursing occupation")

(defn- light [uri] {:uri uri :label shared-label :description shared-desc})

(defn- index-with-occupants
  "An `index` map `{oid {:buckets .. :by-uri ..}}` where every `occupant-uri`
   sits in every band-key of `shared-label` (so a `shared-label` draft blocks
   against all of them)."
  [oid occupant-uris]
  (let [bands (dedup/concept-band-keys {:uri "seed/label" :label shared-label})
        buckets (into {} (map (fn [bk] [bk (vec occupant-uris)])) bands)
        by-uri (into {} (map (juxt identity light)) occupant-uris)]
    {oid {:buckets buckets :by-uri by-uri}}))

;; ===========================================================================
;; Cycle 1 — a homogeneous same-scheme bucket yields ZERO neighbors
;; ===========================================================================

(deftest cycle1-same-scheme-bucket-zero-neighbors-test
  (testing "draft-neighbors-in-index over a bucket of 3 same-scheme different-URI
            occupants returns 0 candidates (pre-block: today it returned all 3 —
            each terminally KEPT :distinct by the keying-guard AFTER scoring)"
    (let [oid (random-uuid)
          occupants ["occupation/rn-2019" "occupation/rn-2020" "occupation/rn-2021"]
          index (index-with-occupants oid occupants)
          draft (light "occupation/rn-2022")
          neighbors (idres/draft-neighbors-in-index index oid draft)]
      (is (= #{} neighbors)
          "every same-scheme (occupation/…) occupant is pre-blocked → 0 candidates"))))

;; ===========================================================================
;; Cycle 2 — cross-scheme AND nil-prefix occupants remain candidates
;; ===========================================================================

(deftest cycle2-cross-scheme-and-nil-prefix-remain-candidates-test
  (testing "a cross-scheme (different prefix) occupant AND a nil-prefix (legacy
            colon URI) occupant are STILL candidates; only the same-scheme
            occupant is pre-blocked — cross-source merging fully preserved"
    (let [oid (random-uuid)
          same-scheme "occupation/rn-2019"      ; shares draft's "occupation" prefix → skipped
          cross-scheme "institution/rn"          ; different prefix → kept
          nil-prefix  "legacy-inst:rn"           ; no slash → nil prefix → kept
          index (index-with-occupants oid [same-scheme cross-scheme nil-prefix])
          draft (light "occupation/rn-2022")
          neighbors (idres/draft-neighbors-in-index index oid draft)
          neighbor-uris (set (map :uri neighbors))]
      (is (contains? neighbor-uris cross-scheme)
          "a different-prefix occupant remains a candidate (cross-scheme merge preserved)")
      (is (contains? neighbor-uris nil-prefix)
          "a nil-prefix (legacy/colon) occupant remains a candidate")
      (is (not (contains? neighbor-uris same-scheme))
          "the same-scheme occupant is pre-blocked")
      (is (= #{cross-scheme nil-prefix} neighbor-uris)
          "exactly the different/nil-prefix occupants survive as candidates"))))

;; ===========================================================================
;; Cycle 3 — PROPERTY: same-canonical-scheme? ⟺ keying-guard :identity-values
;; ===========================================================================

(defn- keying-guard-reason
  "The cascade reason for a light pair `(a,b)` with EQUAL non-low-info labels and
   no `:type`. Absent the keying-guard such a pair MERGES at T6 exact-normalization
   (reason `:exact-normalization`), so `:identity-values` cleanly witnesses that
   the keying-guard FIRED for this URI pair."
  [a-uri b-uri]
  (:reason (dedup/run-cascade {:a {:uri a-uri :label shared-label :description shared-desc}
                               :b {:uri b-uri :label shared-label :description shared-desc}
                               :llm-budget 0})))

(def ^:private gen-uri
  (gen/one-of
   ;; canonical `<prefix>/<tail>` — same/diff prefix, same/diff tail
   [(gen/fmap (fn [[p t]] (str p "/" t))
              (gen/tuple (gen/elements ["occupation" "institution" "cohort"])
                         (gen/elements ["a" "b" "rn-2019" "rn-2020"])))
    ;; colon URI → nil prefix (legacy/free-form)
    (gen/fmap (fn [t] (str "legacy:" t)) (gen/elements ["a" "b" "harvard"]))
    ;; slash-less token → nil prefix
    (gen/elements ["plainlabel" "another"])]))

(defspec cycle3-preblock-iff-keying-guard-identity-values
  400
  (prop/for-all [a gen-uri b gen-uri]
    (= (dedup/same-canonical-scheme? a b)
       (= :identity-values (keying-guard-reason a b)))))

;; ===========================================================================
;; Cycle 4 — greenfield candidate-pairs-from-buckets applies the same skip
;; ===========================================================================

(defn- pair-uris [pairs] (set (map (fn [[a b]] #{(:uri a) (:uri b)}) pairs)))

(deftest cycle4-candidate-pairs-from-buckets-skips-same-scheme-test
  (testing "candidate-pairs-from-buckets: a homogeneous same-scheme bucket emits
            ZERO pairs; a mixed bucket emits ONLY the cross-scheme pairs"
    (let [homo ["occupation/a" "occupation/b" "occupation/c"]
          mixed ["occupation/a" "occupation/b" "institution/x"]
          all-uris (into homo mixed)
          by-uri (into {} (map (juxt identity light)) all-uris)]
      (testing "same-scheme bucket → 0 pairs (all pairs pre-blocked)"
        (is (= #{} (pair-uris (dedup/candidate-pairs-from-buckets {"band-1" homo} by-uri)))))
      (testing "mixed bucket → only cross-scheme pairs (the same-scheme pair dropped)"
        (is (= #{#{"occupation/a" "institution/x"}
                 #{"occupation/b" "institution/x"}}
               (pair-uris (dedup/candidate-pairs-from-buckets {"band-1" mixed} by-uri)))
            "the occupation/a—occupation/b same-scheme pair is skipped; both cross-scheme pairs kept")))))

;; ===========================================================================
;; Cycle 5 — COST-NOT-OUTCOME over a REAL Grain store (resolve-then-commit!)
;; Same-scheme distinct observations land ALL distinct with ZERO equivalences
;; and the distinct set == the pre-change baseline; a legitimate CROSS-SCHEME
;; pair STILL merges (records the equivalence). Asserted via the projection /
;; decoded equivalence events — never a byte-regex.
;; ===========================================================================

(defn- make-ctx []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        dir (str "/tmp/tp1s1-" (random-uuid))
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

(defn- land! [ctx oid concepts]
  (ontology/create-ontology!
   ctx {:command/id oid
        :name (str "TP1-S1 fixture " oid)
        :scope :custom})
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts concepts :emitted-relationships []}))

(defn- all-equivalence-pairs
  "Every recorded equivalence as a flat set of URI-pair-sets, across ALL kinds —
   read off the S08 equivalence projection (decoded events, not a byte-regex)."
  [ctx oid]
  (->> (rm/get-equivalences ctx (dt/default-alignment-section-id oid))
       vals
       (mapcat identity)
       set))

;; N same-scheme distinct observations — identical labels (so they collide in
;; blocking), the discriminating value ONLY in the URI tail (the cohort-year
;; blind spot). The keying-guard proves each distinct from the URI alone; the
;; pre-block stops them being enqueued at all.
(def ^:private cohort-uris
  (mapv #(str "academicoutcomecohort/inst-h/cip-51-3801/deg-bsn/" %)
        [2015 2016 2017 2018 2019 2020]))

(def ^:private cohort-drafts
  (mapv (fn [uri] {:uri uri :label "Academic Outcome Cohort"
                   :description "A graduating cohort outcome record"})
        cohort-uris))

(deftest cycle5-cost-not-outcome-same-scheme-distinct-test
  (testing "N same-scheme distinct observations land ALL distinct, record ZERO
            equivalences, and the distinct concept-URI set == the pre-change
            baseline (the N input URIs). COST: a fresh same-scheme observation has
            an EMPTY neighbor set — 0 candidate pairs scored."
    (with-ctx [ctx]
      (let [oid (random-uuid)
            baseline (set cohort-uris)]
        (land! ctx oid [])
        (recon/resolve-then-commit!
         ctx {:ontology-id oid
              :concept-drafts cohort-drafts
              :relationship-drafts []
              :source-uri-sets [{:source :a :uris baseline}]})
        (let [landed (rm/get-concepts ctx {:ontology-id oid})
              landed-uris (set (map :uri landed))]
          (is (= baseline landed-uris)
              "all N same-scheme observations land distinct; the URI set == the baseline (no collapse)")
          (is (= (count cohort-uris) (count landed))
              "no draft was merged away — exactly N concepts")
          (is (= #{} (all-equivalence-pairs ctx oid))
              "ZERO equivalences recorded (the keying-guard's verdict, now pre-blocked)")
          ;; COST proof: a fresh same-scheme observation blocks against the landed
          ;; index and finds NO candidates to score.
          (let [index (rmp/project ctx :ontology/blocking-index)
                fresh {:uri "academicoutcomecohort/inst-h/cip-51-3801/deg-bsn/2021"
                       :label "Academic Outcome Cohort"
                       :description "A graduating cohort outcome record"}]
            (is (= #{} (idres/draft-neighbors-in-index index oid fresh))
                "a fresh same-scheme observation has 0 candidates (wasted scoring gone)")))))))

(deftest cycle5-cross-scheme-legit-merge-still-merges-test
  (testing "a legitimate CROSS-SCHEME pair (institution/harvard vs the nil-prefix
            legacy-inst:harvard, equal labels) is NOT pre-blocked → it is scored
            and STILL merges, recording the equivalence (cross-source merging
            fully preserved)"
    (with-ctx [ctx]
      (let [oid (random-uuid)]
        (land! ctx oid [{:uri "institution/harvard" :label "Harvard University"
                         :description "A private research university"}])
        (recon/resolve-then-commit!
         ctx {:ontology-id oid
              :concept-drafts [{:uri "legacy-inst:harvard" :label "Harvard University"
                                :description "A private research university"}]
              :relationship-drafts []
              :source-uri-sets [{:source :b :uris #{"legacy-inst:harvard"}}]})
        (is (contains? (all-equivalence-pairs ctx oid)
                       #{"institution/harvard" "legacy-inst:harvard"})
            "the cross-scheme pair merges — an S08 equivalence is recorded (not pre-blocked)")))))
