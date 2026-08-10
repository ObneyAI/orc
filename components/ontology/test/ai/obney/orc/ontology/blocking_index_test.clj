(ns ai.obney.orc.ontology.blocking-index-test
  "W5-S1 — the persisted blocking index (delta keystone).

   The LOAD-BEARING invariant: the event-folded `:ontology/blocking-index`
   read model must reproduce `dedup/lsh-candidate-pairs`' bucket membership
   BYTE-FOR-BYTE, so the candidate-pair SET and every downstream dedup verdict
   are identical to today. These tests drive the read model through the real
   Grain projection (append events -> project -> assert) and prove state
   invariance against the SAME in-memory `lsh-candidate-pairs` computation the
   accretion hot path runs today.

   NOTE (TP1-S1): concept URIs here are NIL-PREFIX (slash-less `ex-*`)
   identifiers ON PURPOSE. The TP1-S1 greenfield pre-block skips a candidate
   pair when both URIs share a non-nil canonical type-prefix
   (`dedup/same-canonical-scheme?`). These fixtures test LABEL-BANDING mechanics
   + the index==lsh invariance (both scheme-orthogonal), so nil-prefix URIs keep
   the pre-block a NO-OP and isolate what the test actually verifies. (An earlier
   `http://ex/…` form incidentally shared the `http:` scheme prefix, which both
   the pre-block AND the W3 keying-guard treat as same-scheme.)

   TDD cycles (one behavior each):
     1. `concept-band-keys` reproduces the banding lsh uses (Risk R1).
     2. THE state-invariance gate — index pairs == lsh over current-graph-concepts
        (byte-for-byte), incl. `:by-uri` light-concept fidelity (Risk R3).
     3. concept-updated / re-mint retract-then-readd (Risk R4).
     4. over-cap parity — same truncation as lsh (Risk R2).
     5. `candidate-neighborhood` O(bucket) lookup (the shape W5-S2 consumes)."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.set :as set]
            [ai.obney.orc.ontology.test-helpers :as h]
            ;; Required so the event-store's append-time Malli validation
            ;; recognizes concept-created / concept-updated event schemas.
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands :as cmd]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.ontology.core.discovery-tree :as dt]
            [ai.obney.orc.ontology.core.dedup-cascade :as dedup]
            [ai.obney.grain.event-store-v3.interface :as es :refer [->event]]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]))

;; =============================================================================
;; Fixture helpers — real events through a real Grain store
;; =============================================================================

(defn- seed-concept!
  "Create a concept via the real command; return its generated concept-id."
  [ctx ontology-id uri label & {:keys [description broader]
                                :or {broader []}}]
  (let [result (h/run-and-apply!
                ctx (fn [c]
                      (cmd/ontology-create-concept
                       (assoc c :command
                              (h/make-concept-data
                               :ontology-id ontology-id
                               :uri uri
                               :label label
                               :description (or description (str label " desc"))
                               :scope :custom
                               :broader broader)))))]
    (-> result :command-result/events first :concept-id)))

(defn- update-concept-label!
  "Append a raw :ontology/concept-updated event that changes the label."
  [ctx ontology-id concept-id new-label]
  (h/apply-events!
   ctx {:command-result/events
        [(->event {:type :ontology/concept-updated
                   :tags #{[:ontology ontology-id] [:concept concept-id]}
                   :body {:update-id (random-uuid)
                          :ontology-id ontology-id
                          :concept-id concept-id
                          :changes {:label new-label}
                          :updated-at "2026-07-17T00:00:00Z"}})]}))

(defn- graph-concepts
  "The EXACT read the accretion hot path blocks over today (private fn, called
   through its var so the gate exercises the real production coercion)."
  [ctx ontology-id]
  (#'dt/current-graph-concepts ctx ontology-id))

;; =============================================================================
;; Cycle 1 — concept-band-keys reproduces lsh's banding (Risk R1)
;; =============================================================================

(deftest concept-band-keys-mirrors-lsh
  (testing "a real label yields both feature-space bands (32 w + 32 s = 64)"
    (is (= 64 (count (dedup/concept-band-keys {:label "deductive reasoning"})))))

  (testing "identical labels yield identical band-key sets (collision)"
    (is (= (dedup/concept-band-keys {:label "deductive reasoning"})
           (dedup/concept-band-keys {:label "deductive reasoning"}))))

  (testing "missing / feature-less label -> empty set (lsh excludes it)"
    (is (= #{} (dedup/concept-band-keys {:uri "x"})))
    (is (= #{} (dedup/concept-band-keys {:label nil}))))

  (testing "R1: shared band <=> lsh emits the pair — for EVERY pair, band-key
            intersection is non-empty IFF lsh-candidate-pairs pairs them"
    (doseq [[l1 l2] [["deductive reasoning" "deductive reasoning"] ;; collide
                     ["Organization" "Organisation"]               ;; shingle overlap
                     ["hasAuthor" "hasWriter"]                      ;; token overlap
                     ["aardvark" "xylophone zqw"]]]                ;; disjoint
      (let [c1 {:uri "ex-1" :label l1}
            c2 {:uri "ex-2" :label l2}
            shared? (boolean (seq (set/intersection
                                   (dedup/concept-band-keys c1)
                                   (dedup/concept-band-keys c2))))
            lsh?    (boolean (seq (dedup/lsh-candidate-pairs [c1 c2])))]
        (is (= shared? lsh?)
            (str "band-share must equal lsh-pairing for " (pr-str [l1 l2])))))))

;; =============================================================================
;; Cycle 2 — THE state-invariance gate (Risk R3)
;; =============================================================================

(def ^:private oid-gate #uuid "11111111-0000-0000-0000-000000000001")

(deftest state-invariance-gate
  (h/with-test-context [ctx]
    ;; a LABEL-COLLISION pair that MUST share a bucket + distinct concepts,
    ;; one carrying :broader to exercise the R3 vectorized-broader path.
    (seed-concept! ctx oid-gate "ex-a" "deductive reasoning")
    (seed-concept! ctx oid-gate "ex-b" "deductive reasoning")
    (seed-concept! ctx oid-gate "ex-c" "financial statement analysis")
    (seed-concept! ctx oid-gate "ex-d" "Organization")
    (seed-concept! ctx oid-gate "ex-e" "Organisation")
    (seed-concept! ctx oid-gate "ex-f" "quarterly earnings report"
                   :broader ["ex-c"])

    (let [index     (rmp/project ctx :ontology/blocking-index)
          graph     (graph-concepts ctx oid-gate)
          graph->u  (into {} (map (juxt :uri identity)) graph)
          idx-pairs (set (rm/index->all-candidate-pairs index oid-gate))
          lsh-pairs (set (dedup/lsh-candidate-pairs graph))
          by-uri    (get-in index [oid-gate :by-uri])]

      (testing "pair-SET identity — the load-bearing invariant"
        (is (= idx-pairs lsh-pairs))
        (is (seq idx-pairs) "the collision pair must produce at least one pair"))

      (testing "the collision pair is present (shared bucket)"
        (let [a (graph->u "ex-a") b (graph->u "ex-b")]
          (is (contains? idx-pairs [a b]))))

      (testing "R3: each :by-uri light-concept equals current-graph-concepts'
                entry key-for-key (:type absent, :broader vectorized)"
        (doseq [[uri light] by-uri]
          (is (= light (graph->u uri))
              (str "light-concept drift at " uri))))

      (testing "R3: :type is never synthesized; :broader is a vector when present"
        (let [f (get by-uri "ex-f")]
          (is (not (contains? f :type)))
          (is (= ["ex-c"] (:broader f)))
          (is (vector? (:broader f))))
        (is (not (contains? (get by-uri "ex-a") :broader))
            "no phantom :broader on a concept created without one")))))

;; =============================================================================
;; Cycle 3 — concept-updated retract-then-readd (Risk R4)
;; =============================================================================

(def ^:private oid-upd #uuid "22222222-0000-0000-0000-000000000002")

(deftest concept-updated-retracts-stale-bands
  (h/with-test-context [ctx]
    (let [cid-x (seed-concept! ctx oid-upd "ex-x" "deductive reasoning")
          _     (seed-concept! ctx oid-upd "ex-y" "deductive reasoning")]

      (testing "before update: X and Y collide -> a candidate pair exists"
        (let [index (rmp/project ctx :ontology/blocking-index)]
          (is (seq (set (rm/index->all-candidate-pairs index oid-upd))))))

      ;; Change X's label so it no longer collides with Y.
      (update-concept-label! ctx oid-upd cid-x "financial ratios analysis")

      (let [index     (rmp/project ctx :ontology/blocking-index)
            graph     (graph-concepts ctx oid-upd)
            idx-pairs (set (rm/index->all-candidate-pairs index oid-upd))
            lsh-pairs (set (dedup/lsh-candidate-pairs graph))
            x-bands   (get-in index [oid-upd :bands-of "ex-x"])
            new-light (get-in index [oid-upd :by-uri "ex-x"])
            buckets   (get-in index [oid-upd :buckets])]

        (testing "graph reflects the new label (the section projection applied it)"
          (is (= "financial ratios analysis"
                 (:label (first (filter #(= "ex-x" (:uri %)) graph))))))

        (testing "state invariance holds over the UPDATED graph"
          (is (= idx-pairs lsh-pairs))
          (is (empty? idx-pairs) "X and Y no longer collide -> no pair"))

        (testing "R4: X's :bands-of reflects ONLY the new label"
          (is (= x-bands (dedup/concept-band-keys new-light))))

        (testing "R4: no stale membership — X appears only in its new-label buckets"
          (doseq [[bk uris] buckets]
            (when (contains? uris "ex-x")
              (is (contains? x-bands bk)
                  (str "X stranded in a stale bucket " (pr-str bk))))))))))

;; =============================================================================
;; Cycle 4 — over-cap parity (Risk R2)
;; =============================================================================

(def ^:private oid-cap #uuid "33333333-0000-0000-0000-000000000003")

(deftest over-cap-parity
  (h/with-test-context [ctx]
    ;; Six identical-label concepts -> one same-signature collision cluster
    ;; (C(6,2) = 15 ordered pairs) that overflows a small per-bucket cap.
    (doseq [i (range 6)]
      (seed-concept! ctx oid-cap (str "ex-cap-" i) "deductive reasoning"))

    (let [opts      {:max-pairs-per-bucket 4}
          index     (rmp/project ctx :ontology/blocking-index)
          graph     (graph-concepts ctx oid-cap)
          idx-pairs (rm/index->all-candidate-pairs index oid-cap opts)
          lsh-pairs (dedup/lsh-candidate-pairs graph opts)]

      (testing "the cap actually bit (over-cap case exercised)"
        (is (pos? (:pairs-dropped (dedup/candidate-pairs-truncation lsh-pairs)))))

      (testing "R2: index truncates IDENTICALLY to lsh — same pairs, same order"
        (is (= (vec idx-pairs) (vec lsh-pairs))))

      (testing "R2: identical honest truncation report"
        (is (= (dedup/candidate-pairs-truncation idx-pairs)
               (dedup/candidate-pairs-truncation lsh-pairs)))))))

;; =============================================================================
;; Cycle 5 — candidate-neighborhood O(bucket) lookup (the W5-S2 shape)
;; =============================================================================

(def ^:private oid-nbr #uuid "44444444-0000-0000-0000-000000000004")

(deftest candidate-neighborhood-returns-bucket-mates
  (h/with-test-context [ctx]
    (seed-concept! ctx oid-nbr "ex-n1" "deductive reasoning")
    (seed-concept! ctx oid-nbr "ex-n2" "deductive reasoning")
    (seed-concept! ctx oid-nbr "ex-n3" "supply chain logistics")

    (let [index      (rmp/project ctx :ontology/blocking-index)
          by-uri     (get-in index [oid-nbr :by-uri])
          [self mates] (rm/candidate-neighborhood index oid-nbr "ex-n1")]

      (testing "self is the light concept for the URI"
        (is (= (get by-uri "ex-n1") self)))

      (testing "mates are exactly the bucket-mates (collision partner), minus self"
        (is (= #{(get by-uri "ex-n2")} mates))
        (is (not (contains? mates self))))

      (testing "a distinct-label concept has an empty neighborhood"
        (is (= [(get by-uri "ex-n3") #{}]
               (rm/candidate-neighborhood index oid-nbr "ex-n3")))))))
