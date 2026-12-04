(ns ai.obney.orc.ontology.wide-stats-guard-test
  "Wide-stats URI-explosion guard tests.

   The witnessed failure: on a `:wide-stats`-shaped container (one subject key +
   many numeric measure columns) the LLM Extract author sometimes keys concept
   URIs at ROW/observation grain instead of SUBJECT grain, minting one concept
   per row (an 85k-row sheet → 256k drafts). The sound deterministic invariant:
   on wide-stats, entity URIs must be a FUNCTION OF THE KEY ROLE, so
   distinct-draft-URIs <= distinct-key-values x distinct-entity-types x slack.

   Tested through the PUBLIC seams:
     - `rlm-discovery/apply-extraction-transform!` (the streaming apply) — the
       optional `:count-distinct-col` distinct-key accumulation.
     - `extract-subbehavior/apply-transform-for-container-code` (the per-container
       APPLY `:code` `:fn`) — the guard computation + `:extraction-sane` flat gate
       key + the honest `:wide-stats-guard` report entry.

   Fixtures are domain-agnostic (abstract subject/period/measure columns; no real
   dataset's column names). Real temp CSV streamed via the REAL source tools —
   no mocked stream; transforms are REAL Clojure source eval'd in the sandbox."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.java.io :as io]
            [ai.obney.orc.ontology.core.rlm-discovery :as rlm-discovery]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]))

;; =============================================================================
;; Fixture — a wide-stats-shaped CSV: one subject key column, a period breakdown
;; column, five numeric measure columns. 600 rows / 20 distinct subjects (30 rows
;; per subject), so it crosses the guard's minimum-rows floor with few keys.
;; =============================================================================

(def ^:private fixture-rows 600)
(def ^:private fixture-subjects 20)

(defn- write-wide-stats-csv!
  "Write a temp wide-stats CSV; returns the absolute path."
  []
  (let [f (java.io.File/createTempFile "wide-stats-guard" ".csv")
        path (.getAbsolutePath f)]
    (.deleteOnExit f)
    (with-open [w (io/writer f)]
      (.write w "subject_id,period,m1,m2,m3,m4,m5\n")
      (doseq [i (range fixture-rows)]
        (.write w (str "S" (mod i fixture-subjects) ","
                       "P" (quot i fixture-subjects) ","
                       (* i 2) "," (* i 3) "," (* i 5) ","
                       (+ i 7) "," (+ i 11) "\n"))))
    path))

;; A ROW-grain transform — the witnessed failure mode: the URI is keyed on
;; subject x period (a breakdown dimension), so every ROW mints a distinct URI.
(def ^:private row-grain-transform
  "(fn [row]
     {:concept-drafts
      [{:uri (str \"obs:\" (get row \"subject_id\") \"-\" (get row \"period\"))
        :label (str (get row \"subject_id\") \" \" (get row \"period\"))
        :entity-type \"Subject\"
        :attributes {:m1 (get row \"m1\") :m2 (get row \"m2\")}}]
      :relationship-drafts []})")

;; A SUBJECT-grain transform — the correct authoring: the URI is a function of
;; the key role only; measures ride as attributes.
(def ^:private subject-grain-transform
  "(fn [row]
     {:concept-drafts
      [{:uri (str \"subject:\" (get row \"subject_id\"))
        :label (str (get row \"subject_id\"))
        :entity-type \"Subject\"
        :attributes {:m1 (get row \"m1\") :m2 (get row \"m2\")}}]
      :relationship-drafts []})")

(def ^:private wide-stats-container
  {:name nil
   :shape :wide-stats
   :roles {:key "subject_id"}})

;; =============================================================================
;; Cycle 1 — `apply-extraction-transform!` `:count-distinct-col`
;; =============================================================================

(deftest apply-extraction-transform-counts-distinct-key-values-test
  (testing "with :count-distinct-col, the streaming apply accumulates the set of
            that column's per-row values and returns :distinct-key-count"
    (let [path (write-wide-stats-csv!)
          result (rlm-discovery/apply-extraction-transform!
                  {:descriptor {:type :csv :path path}
                   :transform-source subject-grain-transform
                   :count-distinct-col "subject_id"})]
      (is (= fixture-rows (:rows-streamed result)) "the full fixture streams")
      (is (= fixture-subjects (:distinct-key-count result))
          "distinct-key-count is the number of distinct subject_id values"))))

(deftest apply-extraction-transform-without-count-distinct-col-unchanged-test
  (testing "without :count-distinct-col the result map carries NO
            :distinct-key-count key (backward compatible — no new key)"
    (let [path (write-wide-stats-csv!)
          result (rlm-discovery/apply-extraction-transform!
                  {:descriptor {:type :csv :path path}
                   :transform-source subject-grain-transform})]
      (is (= fixture-rows (:rows-streamed result)))
      (is (not (contains? result :distinct-key-count))
          "absent option → byte-identical result shape"))))

;; =============================================================================
;; Cycle 2 — ROW-grain minting on a :wide-stats container is flagged as an
;; explosion: :wide-stats-guard {:exploded? true} + :extraction-sane false.
;; =============================================================================

(deftest wide-stats-row-grain-transform-flags-explosion-test
  (testing "a ROW-grain transform on a :wide-stats container (600 rows, 20 keys,
            600 distinct URIs) violates the URI-per-key invariant → the report
            carries :wide-stats-guard {:exploded? true} and :extraction-sane is false"
    (let [path (write-wide-stats-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            :transform-source row-grain-transform
                            :container wide-stats-container}})
          guard (get-in result [:extraction-report :wide-stats-guard])]
      (is (map? guard) "the guard entry is present (evidence the check ran)")
      (is (= fixture-rows (:distinct-uris guard))
          "row-grain minting yields one distinct URI per row")
      (is (= fixture-subjects (:distinct-keys guard)))
      (is (= 1 (:distinct-types guard)))
      (is (true? (:exploded? guard))
          "600 URIs > 20 keys x 1 type x slack → explosion")
      (is (false? (:extraction-sane result))
          "the flat gate key is false — the resilience gate must reject this"))))

;; =============================================================================
;; Cycle 3 — SUBJECT-grain minting on the SAME container passes the guard:
;; :exploded? false (evidence the check ran) + :extraction-sane true.
;; =============================================================================

(deftest wide-stats-subject-grain-transform-passes-guard-test
  (testing "a SUBJECT-grain transform (URIs keyed on the key role only) on the
            same :wide-stats container → :exploded? false and :extraction-sane
            true; the shape tag is tolerated in its stringified form (C1)"
    (let [path (write-wide-stats-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            :transform-source subject-grain-transform
                            ;; the stringified-keyword C1 arrival form
                            :container {:shape "wide-stats"
                                        :roles {:key "subject_id"}}}})
          guard (get-in result [:extraction-report :wide-stats-guard])]
      (is (map? guard)
          "the guard entry is PRESENT with :exploded? false — evidence the
           check ran (never a claimed-but-not-run check)")
      (is (= fixture-subjects (:distinct-uris guard))
          "subject-grain minting yields one distinct URI per key value")
      (is (= fixture-subjects (:distinct-keys guard)))
      (is (false? (:exploded? guard)))
      (is (true? (:extraction-sane result))))))

;; =============================================================================
;; Cycle 4 — a NON-wide-stats container: no :wide-stats-guard key; the flat
;; :extraction-sane is exactly the old (pos? concept-count) semantics.
;; =============================================================================

(deftest non-wide-stats-container-has-no-guard-and-sane-is-concept-count-test
  (testing "an :entity-shaped container carries NO :wide-stats-guard entry and
            :extraction-sane = (pos? concept-count) — the existing semantics"
    (let [path (write-wide-stats-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            :transform-source row-grain-transform
                            :container {:shape :entity
                                        :roles {:key "subject_id"}}}})]
      (is (not (contains? (:extraction-report result) :wide-stats-guard))
          "no guard entry outside :wide-stats — never a check claimed on a shape
           it doesn't apply to")
      (is (pos? (:concept-count result)))
      (is (true? (:extraction-sane result))
          "non-wide-stats: sane iff a non-empty draft set (old gate semantics)")))
  (testing "a non-wide-stats container with an all-error transform (0 drafts) is
            NOT sane — the old 0-concept gate is subsumed, not weakened"
    (let [path (write-wide-stats-csv!)
          result (extract/apply-transform-for-container-code
                  {:inputs {:source {:type :csv :path path}
                            ;; throws on every row → 0 drafts
                            :transform-source "(fn [row] (throw (ex-info \"boom\" {})))"
                            :container {:shape :entity
                                        :roles {:key "subject_id"}}}})]
      (is (= 0 (:concept-count result)))
      (is (false? (:extraction-sane result))))))

;; =============================================================================
;; The minimum-rows floor: a small wide-stats container never trips the guard
;; (grain cannot be established with confidence below the floor).
;; =============================================================================

(deftest wide-stats-guard-does-not-trip-below-row-floor-test
  (testing "a wide-stats container below wide-stats-guard-min-rows streamed rows
            is never flagged even when URIs are row-grain (the floor is honest:
            the guard reports what it saw, :exploded? stays false)"
    (let [f (java.io.File/createTempFile "wide-stats-small" ".csv")
          path (.getAbsolutePath f)]
      (.deleteOnExit f)
      (with-open [w (io/writer f)]
        (.write w "subject_id,period,m1,m2,m3,m4,m5\n")
        (doseq [i (range 60)]
          (.write w (str "S" (mod i 4) ",P" (quot i 4) ","
                         i "," i "," i "," i "," i "\n"))))
      (let [result (extract/apply-transform-for-container-code
                    {:inputs {:source {:type :csv :path path}
                              :transform-source row-grain-transform
                              :container wide-stats-container}})
            guard (get-in result [:extraction-report :wide-stats-guard])]
        (is (map? guard) "the guard entry is still present")
        (is (false? (:exploded? guard))
            "below the floor the guard never flags")
        (is (true? (:extraction-sane result)))))))

;; =============================================================================
;; Gate wiring — the RESILIENT per-container unit's sanity gate checks the flat
;; :extraction-sane boolean (subsuming the old concept-count > 0 check), the
;; APPLY node writes it, and the blackboard declares it.
;; =============================================================================

(defn- all-maps [form]
  (filter map? (tree-seq coll? seq form)))

(deftest resilient-unit-gate-checks-extraction-sane-test
  (testing "the resilient per-container unit's sanity gate is the structural
            {:key :extraction-sane :op :equals :value true} check (subsumes the
            old :concept-count :gt 0 gate)"
    (let [def* (extract/extract-per-container-def {:resilient? true})
          checks (keep :check (all-maps def*))]
      (is (some #(= {:key :extraction-sane :op :equals :value true
                     :on-fail :failure}
                    %)
                checks)
          "the gate checks the flat :extraction-sane boolean")
      (is (not-any? #(= {:key :concept-count :op :gt :value 0} %) checks)
          "the old concept-count gate is REPLACED (subsumed), not duplicated")))
  (testing "the resilient APPLY nodes declare :extraction-sane in :writes (and
            keep :concept-count for observability)"
    (let [def* (extract/extract-per-container-def {:resilient? true})
          apply-writes (->> (all-maps def*)
                            (filter #(= "ai.obney.orc.ontology.core.extract-subbehavior/apply-transform-for-container-code"
                                        (:fn %)))
                            (map (comp set :writes)))]
      (is (seq apply-writes))
      (is (every? #(contains? % :extraction-sane) apply-writes))
      (is (every? #(contains? % :concept-count) apply-writes)))))

;; =============================================================================
;; Preventive author guidance — BOTH author prompts (resilient primary+robust,
;; and the flat path) carry the wide-stats one-entity-per-key guidance.
;; =============================================================================

(defn- author-instructions
  "The :instruction strings of the AUTHOR nodes (the nodes writing
   :transform-source) in a workflow def — excludes the troubleshoot node."
  [def*]
  (->> (all-maps def*)
       (filter #(some #{:transform-source} (:writes %)))
       (keep :instruction)))

(deftest author-prompts-carry-wide-stats-guidance-test
  (let [marker "WIDE-STATS"]
    (testing "the RESILIENT unit's author prompts carry the wide-stats guidance"
      (let [instructions (author-instructions
                          (extract/extract-per-container-def {:resilient? true}))]
        (is (= 2 (count instructions)) "primary + robust authors")
        (is (every? #(clojure.string/includes? % marker) instructions)
            "every author prompt (primary + robust) includes the guidance")))
    (testing "the FLAT unit's author prompt carries the wide-stats guidance"
      (let [instructions (author-instructions
                          (extract/extract-per-container-def {:resilient? false}))]
        (is (= 1 (count instructions)))
        (is (every? #(clojure.string/includes? % marker) instructions))))))

(deftest explicit-nil-resilient-still-builds-the-gated-unit-test
  (testing "callers passing :resilient? nil (e.g. an orchestrator threading an
            absent option through) get the documented DEFAULT — the RESILIENT,
            gated unit — not a silent flat unit where the sanity gate never
            runs (map-destructuring :or fires only on ABSENT keys, so an
            explicit nil defeated it)"
    (let [def* (extract/extract-per-container-def {:resilient? nil})
          checks (keep :check (all-maps def*))]
      (is (some #(= {:key :extraction-sane :op :equals :value true
                     :on-fail :failure}
                    %)
                checks)
          "explicit nil → the gate is present (default-true honored)"))))
