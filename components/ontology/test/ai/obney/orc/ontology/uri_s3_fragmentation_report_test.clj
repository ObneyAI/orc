(ns ai.obney.orc.ontology.uri-s3-fragmentation-report-test
  "URI-S3 — HONEST fragmentation measurement.

   The prior fragmentation measure UNDER-COUNTED: it did not flag that the SAME
   identity keyed under MULTIPLE distinct URI-type-prefix schemes (e.g. an
   institution split as `institution/u1` + `unitid/u1`) is fragmentation.

   `dedup/scheme-fragmentation-report` makes it honest — it counts EVERY distinct
   URI-type-prefix scheme (via `dedup/uri-type-prefix`, the SINGLE source of truth
   for scheme extraction — NEVER a parallel regex) that resolves to the SAME
   keying VALUE, emits a per-scheme concept histogram + the set of identities that
   appear under >1 scheme, with `:fragmented?` TRUE iff any identity spans >1
   scheme.

   MEASUREMENT ONLY — this reads a concept collection; it merges / mutates /
   drops NOTHING. Synthetic concept sets only (Discipline: no domain names in the
   test or the implementation).

   Cycle 1: same keying value under TWO schemes -> flagged, histogram shows both.
   Cycle 2: one scheme per identity -> not fragmented, nothing flagged.
   Cycle 3: three schemes for one identity -> all three in the histogram, the
            identity flagged exactly ONCE.
   Cycle 4 (regression): the report shape is stable — histogram +
            fragmented-identities + :fragmented? all present; a genuinely-distinct
            identity is never falsely flagged; slash-less (non-canonical) URIs are
            surfaced, not silently dropped, and never manufacture a false match."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.dedup-cascade :as dedup]))

(defn- c [uri] {:uri uri})

;; ---------------------------------------------------------------------------
;; Cycle 1 — same keying value under TWO distinct schemes is fragmentation
;; ---------------------------------------------------------------------------

(deftest same-value-two-schemes-is-fragmentation
  (testing "keying value u1 under `institution/` AND `unitid/` -> :fragmented? true"
    (let [concepts [(c "institution/u1") (c "unitid/u1") (c "other/z9")]
          report   (dedup/scheme-fragmentation-report concepts)]
      (is (true? (:fragmented? report)))
      (is (= 1 (:fragmented-identity-count report)))
      (testing "the offending identity is surfaced with BOTH schemes"
        (let [hit (first (filter #(= "u1" (:identity %))
                                 (:fragmented-identities report)))]
          (is (some? hit) "the shared keying value u1 is reported")
          (is (= #{"institution" "unitid"} (set (:schemes hit)))
              "both distinct URI-type-prefix schemes are surfaced")
          (is (= 2 (:count hit)) "both concepts under that identity are counted")))
      (testing "the per-scheme histogram counts every scheme's concepts"
        (is (= {"institution" 1 "unitid" 1 "other" 1}
               (:scheme-histogram report)))))))

;; ---------------------------------------------------------------------------
;; Cycle 2 — one scheme per identity is NOT fragmentation
;; ---------------------------------------------------------------------------

(deftest one-scheme-per-identity-is-clean
  (testing "distinct identities each under a SINGLE scheme -> :fragmented? false"
    (let [concepts [(c "institution/u1") (c "institution/u2") (c "unitid/k9")]
          report   (dedup/scheme-fragmentation-report concepts)]
      (is (false? (:fragmented? report)))
      (is (zero? (:fragmented-identity-count report)))
      (is (empty? (:fragmented-identities report)))
      (is (= {"institution" 2 "unitid" 1} (:scheme-histogram report)))))
  (testing "an exact within-scheme duplicate (same scheme, same key) is NOT scheme fragmentation"
    (let [concepts [(c "institution/u1") (c "institution/u1")]
          report   (dedup/scheme-fragmentation-report concepts)]
      (is (false? (:fragmented? report))
          "two concepts under the SAME scheme+key span only ONE scheme"))))

;; ---------------------------------------------------------------------------
;; Cycle 3 — THREE schemes for one identity: all three counted, flagged ONCE
;; (the real ipeds split is 3-way; all schemes here are slash-schemes so
;;  `uri-type-prefix` — the SOLE extractor — resolves every one.)
;; ---------------------------------------------------------------------------

(deftest three-schemes-one-identity-flagged-once
  (testing "keying value u1 under THREE distinct schemes"
    (let [concepts [(c "institution/u1") (c "unitid/u1") (c "inst/u1")
                    (c "institution/u2")]
          report   (dedup/scheme-fragmentation-report concepts)]
      (is (true? (:fragmented? report)))
      (testing "the identity is flagged exactly ONCE"
        (is (= 1 (:fragmented-identity-count report)))
        (is (= 1 (count (filter #(= "u1" (:identity %))
                                (:fragmented-identities report))))))
      (testing "all THREE schemes are surfaced on that identity"
        (let [hit (first (filter #(= "u1" (:identity %))
                                 (:fragmented-identities report)))]
          (is (= #{"institution" "unitid" "inst"} (set (:schemes hit))))
          (is (= 3 (:count hit)))))
      (testing "all three schemes appear in the histogram"
        (is (= {"institution" 2 "unitid" 1 "inst" 1}
               (:scheme-histogram report)))))))

;; ---------------------------------------------------------------------------
;; Cycle 4 — regression: stable report shape, no false-flag, non-canonical URIs
;;           surfaced (not dropped, no false match), spine counted honestly.
;; ---------------------------------------------------------------------------

(deftest report-shape-and-boundaries-are-stable
  (testing "the report always carries the full, stable key set"
    (let [report (dedup/scheme-fragmentation-report [(c "institution/u1")])]
      (is (= #{:scheme-histogram :fragmented-identities :fragmented-identity-count
               :non-canonical-uri-count :fragmented?}
             (set (keys report))))
      (is (map? (:scheme-histogram report)))
      (is (vector? (:fragmented-identities report)))
      (is (false? (:fragmented? report)))))
  (testing "slash-less / colon-only URIs are surfaced as non-canonical, never matched"
    ;; `uri-type-prefix` is the SOLE scheme extractor and returns nil for these,
    ;; so they cannot be tied to the slash-scheme identity `u1` — no parallel
    ;; colon regex, no false fragmentation; they are COUNTED, not dropped.
    (let [concepts [(c "institution/u1") (c "legacy:u1") (c "bareword") (c nil)]
          report   (dedup/scheme-fragmentation-report concepts)]
      (is (false? (:fragmented? report))
          "a colon-only `legacy:u1` must NOT be matched to slash `institution/u1`")
      (is (= 3 (:non-canonical-uri-count report))
          "colon, bareword, and nil URIs are all surfaced as non-canonical")
      (is (= {"institution" 1} (:scheme-histogram report)))))
  (testing "the cross-source linking-key SPINE node is counted as a scheme (S3 honesty)"
    ;; a `unitid/u1` spine code-node (GC-11b marks it with :attributes :linking-key)
    ;; sharing keying value u1 with the carrier `institution/u1` is EXACTLY the
    ;; split S-1/S-2 collapse — S3 counts it (does NOT spine-exclude it).
    (let [concepts [{:uri "institution/u1"}
                    {:uri "unitid/u1" :attributes {:linking-key "unitid"}}]
          report   (dedup/scheme-fragmentation-report concepts)]
      (is (true? (:fragmented? report)))
      (is (= #{"institution" "unitid"}
             (set (:schemes (first (:fragmented-identities report)))))))))
