(ns ai.obney.orc.ontology.reference-signal-test
  "SL-A1 — the deterministic, domain-agnostic REFERENCE SIGNAL. A cross-container
   extension of the single-container shape verdict: which containers' rows REFERENCE
   another container's entity (a measured foreign-key value-overlap), each container's
   cardinality, and a derived ROLE (:subordinate / :referenced / :standalone) + measured
   hints (:fk-arity, :has-measures?).

   Pure + injectable: the source's containers reach the signal ONLY through the same
   INJECTED `:stream-fn` the classify fold uses (faked here — no live source), and the
   signal is computed over the classified candidates. The signatures the signal compares
   ride the EXISTING classify fold (no second scan) — witnessed by a paging counter. No
   source name, no per-sheet rule, no tuned per-corpus constant: the overlap threshold is a
   general statistical fraction in the family of the shape classifier's unique-key-threshold."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.container-select :as sel]))

;; ---------------------------------------------------------------------------
;; Fixture helpers — build a container's full rows from per-column generators, page
;; them into `:stream-all`-shaped windows (optionally counting fetches so a test can
;; witness that signature capture does NOT add a scan).
;; ---------------------------------------------------------------------------

(defn- gen-rows
  "n rows from per-column generators (col -> (i -> value))."
  [n gens]
  (mapv (fn [i] (into {} (map (fn [[h g]] [h (g i)]) gens))) (range n)))

(defn- paged-windows
  [all-rows {:keys [offset max-windows window]} counter]
  (when counter (swap! counter update :calls (fnil inc 0)))
  (let [all-rows (vec all-rows)
        total (count all-rows)
        offset (or offset 0)
        window (or window 100)
        max-windows (or max-windows 1000000)]
    (loop [o offset, wins [], nwin 0]
      (if (or (>= nwin max-windows) (>= o total))
        wins
        (let [end (min total (+ o window))
              rws (subvec all-rows o end)]
          (when counter (swap! counter update :rows (fnil + 0) (count rws)))
          (recur end
                 (conj wins {:rows rws :next-offset end :exhausted? (>= end total)})
                 (inc nwin)))))))

(defn- source-of
  "Classify a fake multi-container source from a `name -> full-row-vector` map, via the
   INJECTED stream — the exact public path `delegate-select-containers!` runs, so the
   captured signatures are real fold output, not hand-built."
  ([name->rows] (source-of name->rows nil))
  ([name->rows signature-cap]
   (sel/classify-source-containers
    {:type :excel :path "/does/not/matter"}
    (cond-> {:list-fn (fn [_] (mapv (fn [n] {:name n}) (keys name->rows)))
             :stream-fn (fn [_s c opts] (paged-windows (get name->rows (:name c)) opts nil))}
      signature-cap (assoc :signature-cap signature-cap)))))

;; ===========================================================================
;; Cycle 1 — a known foreign key: B's column values are a 100% subset of A's entity key.
;; ===========================================================================

(deftest cycle1-known-fk-marks-child-subordinate-parent-referenced-test
  (testing "B has a column whose values are a 100% subset of A's high-distinct entity key →
            B is :subordinate referencing A; A (referenced, references nothing) is :referenced"
    (let [cands (source-of
                 {"A" (gen-rows 64 {"aid"   #(str "OCC-" %)          ; unique entity key
                                    "aname" #(str "title-" (mod % 9))})
                  "B" (gen-rows 64 {"brow" #(str "R-" %)             ; B's own unique key
                                    "occ"  #(str "OCC-" %)})})       ; FK into A.aid (100%)
          sig (sel/reference-signal cands)]
      (let [b (get sig "B")]
        (is (= :subordinate (:role b)) "B references A → subordinate")
        (is (= ["A"] (:parents b)) "the parent is recorded")
        (is (= 1 (get-in b [:hints :fk-arity])) "one outgoing reference")
        (let [r (first (:references b))]
          (is (= "occ" (:via r)) "the referencing column is measured, not named a priori")
          (is (= "A" (:to r)))
          (is (== 1.0 (:fraction r)) "100% value-overlap")))
      (let [a (get sig "A")]
        (is (= :referenced (:role a)) "A is referenced by B and references nothing")
        (is (= ["B"] (:referenced-by a)) "the child is recorded on the parent")
        (is (= 64 (get-in a [:cardinality :row-count])) "cardinality is carried")
        (is (== 1.0 (get-in a [:cardinality :key-distinct-ratio])) "the entity key is unique")))))

;; ===========================================================================
;; Cycle 2 — two UNRELATED containers: no value overlap → both :standalone.
;; ===========================================================================

;; ===========================================================================
;; Cycle 1b (correctness defect) — SHARED ENTITY-KEY SPACE. Two containers keyed on
;; the SAME identifier space (a primary catalog + a subset catalog), plus a detail
;; container with a NON-key foreign key into that space, and a second entity space.
;; Direction must be CARDINALITY-directed (the larger catalog is canonical, never
;; subordinate to the smaller), and fk-arity must count distinct KEY-SPACES (a child
;; referencing two members of one space is ONE fk, not two).
;; ===========================================================================

(deftest cycle1b-shared-key-space-cardinality-directed-and-collapsed-test
  (testing "the PRIMARY catalog is :referenced (never subordinate to a smaller
            same-space catalog); the SUBSET catalog is :subordinate to the primary; a
            detail's two same-space hits collapse to fk-arity 1 (canonical parent); a
            detail spanning TWO key-spaces reports fk-arity 2"
    (let [cands (source-of
                 {;; the primary entity catalog — the LARGEST key in its space.
                  "PrimaryCatalog" (gen-rows 1016 {"pk" #(str "P-" %) "pname" #(str "n-" (mod % 40))})
                  ;; a subset catalog on the SAME key space (925/1016 = 0.91, mutual >= 0.9).
                  "SubsetCatalog"  (gen-rows 925  {"pk" #(str "P-" %) "label" #(str "l-" (mod % 30))})
                  ;; a detail with its OWN key + a NON-key (REPEATING, realistic) FK into the
                  ;; occupation space — a detail table has many rows per referenced entity.
                  "DetailWithFK"   (gen-rows 400  {"d-id" #(str "D-" %) "pk" #(str "P-" (mod % 150))})
                  ;; a second, unrelated entity/vocabulary space.
                  "SecondSpace"    (gen-rows 300  {"sk" #(str "S-" %) "sname" #(str "s-" (mod % 20))})
                  ;; a detail spanning BOTH spaces (occupation + second) — a genuine 2-FK edge shape;
                  ;; both FK columns REPEAT (many rows per entity), as real detail tables do.
                  "TwoSpaceDetail" (gen-rows 500  {"t-id" #(str "T-" %)
                                                   "pk" #(str "P-" (mod % 150))
                                                   "sk" #(str "S-" (mod % 100))})})
          sig (sel/reference-signal cands)]
      ;; TOOTH 1 — the primary catalog is NOT mislabeled subordinate to the smaller subset.
      (is (= :referenced (:role (get sig "PrimaryCatalog")))
          "the larger canonical catalog is :referenced, never subordinate to a smaller same-space key")
      (is (empty? (:references (get sig "PrimaryCatalog")))
          "the primary entity emits no outgoing reference into its own key-space")
      (is (some #{"SubsetCatalog" "DetailWithFK" "TwoSpaceDetail"}
                (:referenced-by (get sig "PrimaryCatalog")))
          "the detail/subset containers point AT the primary entity")
      ;; the subset catalog is subordinate to the canonical primary.
      (is (= :subordinate (:role (get sig "SubsetCatalog"))))
      (is (= ["PrimaryCatalog"] (:parents (get sig "SubsetCatalog")))
          "the smaller same-space catalog is subordinate to the larger canonical one")
      ;; TOOTH 2 — fk-arity counts KEY-SPACES: DetailWithFK hits primary AND subset (one space) → 1.
      (is (= 1 (get-in sig ["DetailWithFK" :hints :fk-arity]))
          "two hits in the SAME key-space collapse to a single foreign key")
      (is (= ["PrimaryCatalog"] (:parents (get sig "DetailWithFK")))
          "the canonical parent of the space is reported, not the subset member")
      ;; a genuine two-space detail reports fk-arity 2 (the correct edge hint).
      (is (= 2 (get-in sig ["TwoSpaceDetail" :hints :fk-arity]))
          "spanning two DISTINCT key-spaces is fk-arity 2")
      (is (= #{"PrimaryCatalog" "SecondSpace"} (set (:parents (get sig "TwoSpaceDetail"))))
          "both canonical parents are recorded"))))

;; ===========================================================================
;; Cycle 1c — a genuine TIE: two entity keys of EQUAL cardinality, mutually a subset.
;; Direction resolves deterministically (canonical = smallest name) — exactly ONE is
;; subordinate to the other, never a spurious bidirectional subordinate pair.
;; ===========================================================================

(deftest cycle1c-equal-cardinality-tie-resolves-deterministically-test
  (testing "two mutually-subset entity keys of equal cardinality do NOT both become
            :subordinate — the tie breaks to a single deterministic canonical (smallest
            name), so exactly one references the other"
    (let [cands (source-of
                 {"EntA" (gen-rows 100 {"k" #(str "K-" %) "label" #(str "a-" (mod % 10))})
                  "EntB" (gen-rows 100 {"k" #(str "K-" %) "label" #(str "b-" (mod % 10))})})
          sig (sel/reference-signal cands)
          roles (set (map (comp :role val) sig))]
      ;; never a bidirectional subordinate pair.
      (is (not (and (= :subordinate (:role (get sig "EntA")))
                    (= :subordinate (:role (get sig "EntB")))))
          "the equal-cardinality pair is NOT both subordinate (no spurious mutual subordination)")
      ;; deterministic canonical = smallest name (EntA); EntB is subordinate to it.
      (is (= :referenced (:role (get sig "EntA")))
          "the deterministic canonical (smallest name) is :referenced")
      (is (= :subordinate (:role (get sig "EntB"))))
      (is (= ["EntA"] (:parents (get sig "EntB")))
          "the non-canonical references the canonical, deterministically")
      (is (= #{:referenced :subordinate} roles) "exactly one of each role — a single direction"))))

;; ===========================================================================
;; SL-B7 — NUMERIC surrogate-key references. Real relational sources (IPEDS, any
;; SQL export) key their entities on NUMERIC ids (UNITID, CIPCODE). A fact table's
;; foreign keys into those dimensions are numeric, so if a numeric near-unique
;; column can never be a reference TARGET the fact table looks :standalone and the
;; subordination grain-floor never runs on it (the ipeds 43k over-extraction).
;;
;; A numeric near-unique column is admitted as a reference ANCHOR ONLY when a
;; REPEATING (non-near-unique) column of ANOTHER container is a high-fraction
;; subset of it — the fact→dimension FK shape. That FK-shape evidence is what
;; separates a real numeric identifier from a coincidentally-unique numeric
;; MEASURE (nothing repeating references a measure), and it avoids the dense-
;; integer-range collision a blanket numeric-anchor admission would cause.
;; ===========================================================================

(deftest slb7-numeric-surrogate-fk-marks-fact-subordinate-fk-arity-2-test
  (testing "a fact table with NUMERIC FKs into two numeric-keyed dimensions is
            :subordinate with fk-arity 2 (the ipeds completions shape); the
            dimensions are :referenced, never spuriously subordinate"
    (let [cands (source-of
                 {;; institutions dimension — numeric UNITID unique key (+ a name).
                  "Institutions" (gen-rows 200 {"UNITID" #(str (+ 100000 %))
                                                "INSTNM" #(str "Inst-" %)})
                  ;; CIP dimension — numeric CIPCODE unique key (+ a title).
                  "CIPs"         (gen-rows 60  {"CIPCODE" #(str (+ 1000 %))
                                                "CTITLE"  #(str "Field-" %)})
                  ;; completions FACT table — numeric UNITID + CIPCODE FKs (BOTH
                  ;; repeat: many programs per institution / per CIP) + a numeric
                  ;; measure that is coincidentally near-unique.
                  "Completions"  (gen-rows 800 {"UNITID"  #(str (+ 100000 (mod % 200)))
                                                "CIPCODE" #(str (+ 1000 (mod % 60)))
                                                "AWLEVEL" #(str (mod % 8))
                                                "CTOTALT" #(str (* 7 %))})})
          sig (sel/reference-signal cands)
          comp (get sig "Completions")]
      (is (= :subordinate (:role comp)) "the fact table references two dimensions → subordinate")
      (is (= 2 (get-in comp [:hints :fk-arity])) "numeric UNITID + numeric CIPCODE = fk-arity 2")
      (is (= #{"Institutions" "CIPs"} (set (:parents comp))) "both numeric-keyed dimensions are parents")
      (is (= #{"UNITID" "CIPCODE"} (set (map :via (:references comp))))
          "each numeric FK column is the measured via — not AWLEVEL (low-card) nor CTOTALT (measure)")
      (is (= :referenced (:role (get sig "Institutions"))) "the institution dimension is referenced, never subordinate")
      (is (= :referenced (:role (get sig "CIPs"))) "the CIP dimension is referenced, never subordinate"))))

(deftest slb7-live-defect-numeric-anchors-collapse-and-no-spurious-low-card-refs-test
  (testing "the live-ipeds regression: (1) all UNITID-keyed containers collapse to ONE
            key-space whose canonical is the NAMED institution entity (has a non-numeric
            identity), NOT a numeric-only flags file that merely sorts earlier; (2) a
            LOW-cardinality categorical column does NOT coincidentally reference a small
            numeric metadata ordinal it happens to fall inside. The fact reports EXACTLY
            two parents: the institution canonical + the CIP dimension."
    (let [cands (source-of
                 {;; the NAMED institution directory — numeric UNITID key + a NON-numeric
                  ;; identity (INSTNM). Sorts LATE alphabetically ("Zdir") on purpose.
                  "Zdir"   (gen-rows 300 {"UNITID" #(str (+ 100000 %))
                                          "INSTNM" #(str "Inst-" %)})
                  ;; the FLAGS file — SAME institution set, numeric-only (no non-numeric
                  ;; identity), sorts EARLY ("Aflags"). Under the old name-tiebreak it
                  ;; wrongly won the canonical of the tied UNITID space.
                  "Aflags" (gen-rows 300 {"UNITID" #(str (+ 100000 %))
                                          "flag"   #(str (mod % 3))})
                  ;; the CIP dimension — numeric key + a title.
                  "CIPs"   (gen-rows 90  {"CIPCODE" #(str (+ 1000 %))
                                          "CTITLE"  #(str "F-" %)})
                  ;; a SMALL metadata file with a near-unique numeric ORDINAL (1..60) — the
                  ;; kind of dense small-integer column a low-card categorical falls inside.
                  "Meta"   (gen-rows 60  {"ord" #(str (+ 1 %)) "label" #(str "m-" %)})
                  ;; the FACT — repeating high-card UNITID + CIPCODE FKs, PLUS a low-card
                  ;; categorical "cat" (5 values) that coincidentally sits inside Meta.ord,
                  ;; PLUS a numeric measure.
                  "Fact"   (gen-rows 1200 {"UNITID"  #(str (+ 100000 (mod % 300)))
                                           "CIPCODE" #(str (+ 1000 (mod % 90)))
                                           "cat"     #(str (+ 1 (mod % 5)))
                                           "amount"  #(str (* 3 %))})})
          sig (sel/reference-signal cands)
          f (get sig "Fact")]
      (is (= :subordinate (:role f)))
      (is (= 2 (get-in f [:hints :fk-arity])) "exactly TWO parents — no spurious metadata FK")
      (is (= #{"Zdir" "CIPs"} (set (:parents f)))
          "the NAMED institution entity (Zdir) is the canonical, NOT Aflags; Meta is NOT a parent")
      (is (not (some #{"Meta"} (:parents f))) "the low-card categorical did not reference the metadata ordinal")
      (is (= :referenced (:role (get sig "Zdir"))) "the named institution entity is referenced")
      (is (= :standalone (:role (get sig "Meta"))) "the metadata ordinal is not spuriously referenced"))))

(deftest slb7-fk-child-distinct-exceeding-anchor-is-not-a-subset-test
  (testing "a repeating child whose DISTINCT count exceeds a small numeric anchor's cannot
            be a true subset (the PDOCRS→FileNumber sketch-noise case) → not admitted"
    (let [cands (source-of
                 {;; a small numeric ordinal dimension (40 distinct).
                  "Ord"  (gen-rows 40   {"code" #(str (+ 1 %)) "lbl" #(str "o-" %)})
                  ;; a fact whose "cnt" has 200 distinct values (0..199) — FAR more than
                  ;; Ord's 40. Even where values overlap Ord's range it is not a subset.
                  "Facts" (gen-rows 600 {"fid" #(str "F-" %)
                                         "cnt" #(str (mod % 200))})})
          sig (sel/reference-signal cands)]
      (is (= :standalone (:role (get sig "Facts")))
          "a higher-distinct child is not a subset of a smaller numeric anchor → no reference")
      (is (empty? (:references (get sig "Facts")))))))

(deftest slb7-near-unique-numeric-measure-is-not-a-spurious-anchor-test
  (testing "a container's near-unique NUMERIC measure is NOT admitted as a reference
            target just because another entity's key values happen to fall inside its
            integer range — only a REPEATING FK proves a real dimension"
    (let [cands (source-of
                 {;; a primary entity keyed on a small integer range (0..99).
                  "Entity"  (gen-rows 100 {"eid" #(str %) "ename" #(str "e-" (mod % 9))})
                  ;; a measurements table whose near-unique numeric measure spans 0..199,
                  ;; a SUPERSET of Entity.eid — but Entity.eid is UNIQUE (not a repeating
                  ;; FK), so it must NOT be read as referencing the measure.
                  "Metrics" (gen-rows 200 {"mrow" #(str "M-" %) "amount" #(str %)})})
          sig (sel/reference-signal cands)]
      (is (= :standalone (:role (get sig "Entity")))
          "the primary entity is NOT flipped subordinate by an integer-range collision with a measure")
      (is (= :standalone (:role (get sig "Metrics")))
          "the measurements table is standalone (its numeric measure is not a dimension)")
      (is (empty? (:references (get sig "Entity"))))
      (is (empty? (:references (get sig "Metrics")))))))

(deftest cycle2-unrelated-containers-are-standalone-test
  (testing "two entity containers with NO shared values reference each other in neither
            direction → both :standalone, no references"
    (let [cands (source-of
                 {"A" (gen-rows 64 {"aid" #(str "OCC-" %) "aname" #(str "t-" (mod % 9))})
                  "C" (gen-rows 64 {"cid" #(str "ZID-" %) "cname" #(str "z-" (mod % 9))})})
          sig (sel/reference-signal cands)]
      (is (= :standalone (:role (get sig "A"))))
      (is (= :standalone (:role (get sig "C"))))
      (is (empty? (:references (get sig "A"))))
      (is (empty? (:references (get sig "C"))))
      (is (= 0 (get-in sig ["A" :hints :fk-arity]))))))

;; ===========================================================================
;; Cycle 3 — a container with TWO outgoing FKs (into two different entities).
;; ===========================================================================

(deftest cycle3-two-outgoing-fks-give-fk-arity-2-test
  (testing "B's values overlap TWO different entities' keys → :subordinate, :fk-arity 2,
            both parents recorded"
    (let [cands (source-of
                 {"OCCS" (gen-rows 64 {"occ" #(str "OCC-" %) "on" #(str "o-" (mod % 7))})
                  "INDS" (gen-rows 64 {"ind" #(str "IND-" %) "in" #(str "i-" (mod % 7))})
                  "B"    (gen-rows 64 {"brow"  #(str "R-" %)      ; own key
                                       "occ"   #(str "OCC-" %)    ; FK into OCCS
                                       "ind"   #(str "IND-" %)})}) ; FK into INDS
          sig (sel/reference-signal cands)
          b (get sig "B")]
      (is (= :subordinate (:role b)))
      (is (= 2 (get-in b [:hints :fk-arity])) "two distinct parents referenced")
      (is (= #{"OCCS" "INDS"} (set (:parents b))))
      (is (= #{"occ" "ind"} (set (map :via (:references b))))
          "each FK is via a distinct measured column"))))

;; ===========================================================================
;; Cycle 4 — a subordinate container that ALSO carries numeric measure columns.
;; ===========================================================================

(deftest cycle4-subordinate-with-measures-sets-has-measures-hint-test
  (testing "a subordinate container carrying numeric measure columns reports
            :has-measures? true (the observation hint A2 reads) — still :subordinate"
    (let [cands (source-of
                 {"A" (gen-rows 64 {"aid" #(str "OCC-" %) "an" #(str "t-" (mod % 9))})
                  "B" (gen-rows 64 {"brow"  #(str "R-" %)
                                    "occ"   #(str "OCC-" %)          ; FK into A
                                    "value" #(str (* 1.0 %))         ; numeric measure
                                    "error" #(str (* 0.01 %))})})    ; numeric measure
          b (get (sel/reference-signal cands) "B")]
      (is (= :subordinate (:role b)))
      (is (true? (:has-measures? b)) "numeric measure columns are detected")
      (is (true? (get-in b [:hints :has-measures?])) "surfaced in the hints A2 consumes"))))

;; ===========================================================================
;; Cycle 5 — the general threshold holds: partial overlap BELOW the fraction is NOT a
;; reference (no false positive); just ABOVE it IS. Overlap is over DISTINCT values.
;; ===========================================================================

(defn- child-with-overlap
  "A child container whose FK column has 20 DISTINCT values, `valid` of them members of
   A's key (`OCC-0..OCC-99`) and the rest non-members → overlap fraction = valid/20."
  [valid]
  (gen-rows 100 {"brow" #(str "R-" %)
                 "occ"  #(let [d (mod % 20)]
                           (if (< d valid) (str "OCC-" d) (str "MISS-" d)))}))

(deftest cycle5-partial-overlap-below-threshold-is-not-a-reference-test
  (testing "just BELOW the general overlap threshold → NOT a reference (standalone); just
            ABOVE → a reference (subordinate). The threshold is a general fraction, not tuned"
    (let [a-rows (gen-rows 100 {"aid" #(str "OCC-" %) "an" #(str "t-" (mod % 9))})
          ;; 17/20 = 0.85 < 0.9 → below; 19/20 = 0.95 >= 0.9 → above.
          below (sel/reference-signal (source-of {"A" a-rows "B" (child-with-overlap 17)}))
          above (sel/reference-signal (source-of {"A" a-rows "B" (child-with-overlap 19)}))]
      (is (= :standalone (:role (get below "B")))
          "0.85 overlap is below the general threshold → no false-positive reference")
      (is (empty? (:references (get below "B"))))
      (is (= :subordinate (:role (get above "B")))
          "0.95 overlap crosses the general threshold → a measured reference")
      (is (>= (:fraction (first (:references (get above "B")))) 0.9)))))

;; ===========================================================================
;; Cycle 6 — the cap/fallback: a key column exceeding the signature cap still yields the
;; correct overlap verdict via the bounded (MinHash-family bottom-k) signature.
;; ===========================================================================

(deftest cycle6-bounded-signature-fallback-yields-correct-overlap-test
  (testing "with a small signature cap, A's 2000-distinct key is SKETCHED (exceeds the cap)
            yet a child fully contained in it is still detected as a reference, and a child
            with zero overlap is still NOT — the bottom-k signature preserves the verdict"
    (let [a-rows  (gen-rows 2000 {"aid" #(str "OCC-" %)})          ; 2000 distinct → sketched
          ;; B-in: 500 distinct FK values, ALL members of A (100% containment).
          b-in    (gen-rows 500  {"brow" #(str "R-" %) "occ" #(str "OCC-" %)})
          ;; B-out: 500 distinct FK values, NONE members of A (0% containment).
          b-out   (gen-rows 500  {"crow" #(str "S-" %) "occ" #(str "NOPE-" %)})
          cands   (source-of {"A" a-rows "B-in" b-in "B-out" b-out} 256)
          a       (first (filter #(= "A" (:name %)) cands))
          sig     (sel/reference-signal cands)]
      ;; the fixture genuinely exercises the sketch path — A's key signature is NOT complete.
      (is (false? (get-in a [:signatures "aid" :complete?]))
          "A's key exceeds the cap → a bottom-k sketch, not an exact set (the fallback fires)")
      (is (= :subordinate (:role (get sig "B-in")))
          "a child fully contained in the sketched key is still detected as a reference")
      (is (= "A" (:to (first (:references (get sig "B-in"))))))
      (is (= :standalone (:role (get sig "B-out")))
          "a child with zero overlap yields NO reference via the sketch — no false positive"))))

;; ===========================================================================
;; Cycle 7 — carry-forward: :row-count / :stats / :header survive the candidate → selected
;; projection (they were DROPPED by selected-entry before SL-A1).
;; ===========================================================================

(deftest cycle7-selection-carries-forward-row-count-stats-header-test
  (testing "select-containers' selected entries now carry :row-count / :stats / :header
            forward (the cardinality evidence the signal + A2 read) — previously dropped"
    (let [cand {:name "ent" :container {:name "ent" :path "/wb" :sheet "ent"}
                :shape :entity :keep? true :roles {:key "k"}
                :header ["k" "v"] :row-count 4200
                :stats [{:col "k" :distinct-ratio 1.0 :numeric-frac 0.0}
                        {:col "v" :distinct-ratio 0.3 :numeric-frac 1.0}]}
          out (sel/select-containers [cand] {:goal "g" :cap 10 :rank-fn nil})
          e   (first (:selected out))]
      (is (= 4200 (:row-count e)) ":row-count survives selection")
      (is (= ["k" "v"] (:header e)) ":header survives selection")
      (is (= (:stats cand) (:stats e)) ":stats survive selection")
      ;; the pre-SL-A1 keys are still carried (additive, no regression).
      (is (= "/wb" (:path e)))
      (is (= :entity (:shape e)))
      (is (= {:key "k"} (:roles e))))))

;; ===========================================================================
;; Cycle 8 — no-scan guard: signature capture rides the EXISTING fold. Turning capture ON
;; fetches the IDENTICAL rows/windows as capture OFF — no second pass over container rows.
;; ===========================================================================

(deftest cycle8-signature-capture-adds-no-scan-test
  (testing "capturing the per-column signatures does NOT add a scan — the stream is paged
            the exact same number of times/rows whether capture is on or off"
    (let [rows (gen-rows 1500 {"k" #(str "K-" %) "m" #(str %)})
          off-ctr (atom {}) on-ctr (atom {})
          off (sel/exact-container-stats
               {:type :excel} {:name "x"}
               {:stream-fn (fn [_s _c opts] (paged-windows rows opts off-ctr)) :window 100})
          on  (sel/exact-container-stats
               {:type :excel} {:name "x"}
               {:stream-fn (fn [_s _c opts] (paged-windows rows opts on-ctr))
                :window 100 :capture-signatures? true})]
      (is (= (:calls @off-ctr) (:calls @on-ctr))
          "capture ON fetches the same number of stream calls as OFF — no extra pass")
      (is (= (:rows @off-ctr) (:rows @on-ctr))
          "capture ON folds the exact same rows as OFF — the signatures ride the one fold")
      ;; the stats output is otherwise identical; capture only ADDS :signatures.
      (is (= (dissoc off :signatures) (dissoc on :signatures))
          "the stats/metadata are byte-identical; capture only adds the :signatures key")
      (is (contains? on :signatures) "capture ON adds the per-column signatures")
      (is (not (contains? off :signatures)) "capture OFF is byte-identical to before SL-A1")
      ;; and the reference signal is pure over candidates — it reads NO store, opens NO
      ;; container (its only inputs are the already-folded candidates).
      (is (map? (sel/reference-signal
                 [{:name "x" :roles {:key "k"} :row-count 1500 :stats (:stats on)
                   :signatures (:signatures on)}]))
          "reference-signal is a pure fn over candidates — no source access, no graph read"))))
