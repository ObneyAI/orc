(ns ai.obney.orc.ontology.sl-a2-grain-floor-test
  "SL-A2 — the SUBORDINATION BACKSTOP (grain floor) + the deterministic TREATMENT
   PROPOSAL. The builder now USES SL-A1's reference signal: (1) it derives a
   per-container treatment proposal + threads the signal as EVIDENCE into the Model,
   and (2) it enforces a deterministic GRAIN FLOOR — a container the signal proves
   :subordinate may not be modeled to mint at RAW-ROW grain.

   The floor binds on GRAIN, never on treatment: a subordinate container is
   conformant when modeled at ANY non-row grain (a :kind observation with a coarse
   grain-tuple, a plain entity keyed on a NON-row-unique column i.e. a bounded
   vocabulary, an edge, or attributes folded onto a parent). It VIOLATES only when a
   PLAIN entity is grounded on it at its own ROW grain. Domain-agnostic — the gate
   reads the measured ROLE + measured column distinctness, never a name."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

;; ---------------------------------------------------------------------------
;; Fixtures — a subordinate DETAIL container "Detail" whose rows reference a parent
;; entity "Parent". Its own row-key "did" is row-unique (distinct-ratio 1.0); its FK
;; "pid" REPEATS (0.2 — many detail rows per parent, as a real detail table does);
;; "note" is a low-cardinality categorical (0.1 — a bounded vocabulary column).
;; ---------------------------------------------------------------------------

(def ^:private detail-signal
  {"Detail" {:role :subordinate
             :references [{:via "pid" :to "Parent" :fraction 1.0}]
             :referenced-by []
             :has-measures? false
             :parents ["Parent"]
             :cardinality {:row-count 4000 :key-distinct-ratio 1.0}
             :hints {:fk-arity 1 :has-measures? false}}
   "Parent" {:role :referenced
             :references []
             :referenced-by ["Detail"]
             :has-measures? false
             :cardinality {:row-count 800 :key-distinct-ratio 1.0}
             :hints {:fk-arity 0 :has-measures? false}}})

(def ^:private detail-selected
  [{:name "Detail"
    :header ["did" "pid" "note"]
    :stats [{:col "did" :distinct-ratio 1.0 :numeric-frac 0.0}
            {:col "pid" :distinct-ratio 0.2 :numeric-frac 0.0}
            {:col "note" :distinct-ratio 0.1 :numeric-frac 0.0}]}
   {:name "Parent"
    :header ["pid" "pname"]
    :stats [{:col "pid" :distinct-ratio 1.0 :numeric-frac 0.0}
            {:col "pname" :distinct-ratio 0.4 :numeric-frac 0.0}]}])

;; ===========================================================================
;; Cycle 1 — the GRAIN-FLOOR invariant (load-bearing). A subordinate container
;; modeled as a raw-row entity FAILS; as an edge OR coarse observation OR vocabulary
;; PASSES. The floor binds on grain, independent of treatment.
;; ===========================================================================

(deftest cycle1-raw-row-entity-on-subordinate-violates-test
  (testing "a PLAIN entity keyed on the subordinate container's ROW-UNIQUE key mints
            one node per row → a grain-floor VIOLATION"
    (let [spec {:entity-types [{:type "Detail" :uri-keying-fields ["did"]}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (= 1 (count v)) "exactly the one subordinate container is floored")
      (is (= "Detail" (:container (first v))))
      (is (= :subordinate (:role (first v))))
      (is (some #{"Detail"} (:offending-types (first v)))
          "the offending raw-row type is surfaced (never mutated — evidence only)"))))

(deftest cycle1-junction-pair-key-violates-test
  (testing "a PLAIN entity keyed across the FK PLUS the row-unique detail column
            (composite row-grain) also mints per row → VIOLATION"
    (let [spec {:entity-types [{:type "Detail" :uri-keying-fields ["pid" "did"]}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (= 1 (count v)) "a composite key including the row-unique column is row grain"))))

(deftest cycle1-edge-treatment-passes-test
  (testing "modeled as an EDGE (parent entity keyed on the NON-row-unique FK; the
            pairing lives in :edges) mints no node at the detail's row grain → PASS"
    (let [spec {:entity-types [{:type "Parent" :uri-keying-fields ["pid"]}]
                :edges [{:source-type "Parent" :target-type "Other" :predicate "relates"}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (empty? v) "the only entity keyed on the detail's columns keys on the FK (not row-unique) → no floor"))))

(deftest cycle1-coarse-observation-passes-test
  (testing "modeled as a :kind observation (coarse grain-tuple resolving on the
            container) is the declared-grain treatment → PASS"
    (let [spec {:entity-types [{:type "DetailObs" :kind "observation"
                                :uri-keying-fields ["pid"]}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (empty? v) "an observation grain-tuple resolves for the container → the floor is satisfied"))))

(deftest cycle1-vocabulary-treatment-passes-test
  (testing "modeled as a bounded VOCABULARY (a plain entity keyed on a LOW-distinct
            column — far fewer nodes than rows) is a non-row grain → PASS"
    (let [spec {:entity-types [{:type "NoteVocab" :uri-keying-fields ["note"]}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (empty? v) "a low-cardinality key is a coarse vocabulary grain, not raw-row → no floor"))))

;; ===========================================================================
;; Finding 1 (inspection MUST-FIX) — a FINE-GRAINED observation must NOT evade the
;; floor. Relabeling a raw-row type :kind "observation" still mints one node per row;
;; the floor binds on the observation's declared GRAIN-TUPLE, not on the label.
;; ===========================================================================

(deftest finding1-row-unique-observation-is-refused-test
  (testing "an observation whose grain-tuple is ROW-UNIQUE (spans the row-unique key)
            still mints per row → REFUSED, exactly like the plain raw-row case"
    (let [spec {:entity-types [{:type "Detail" :kind "observation" :uri-keying-fields ["did"]}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (= 1 (count v)) "a row-unique observation grain-tuple is a violation")
      (is (= "Detail" (:container (first v))))
      (is (= ["did"] (:offending-observation-grain-tuple (first v)))
          "the row-grain observation tuple is surfaced as the culprit"))))

(deftest finding1-junction-pair-observation-is-refused-test
  (testing "an observation grain-tuple spanning the row-unique key still mints per row"
    (let [spec {:entity-types [{:type "Detail" :kind "observation" :uri-keying-fields ["pid" "did"]}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (= 1 (count v)) "a composite observation tuple including the row-unique column is row grain"))))

(deftest finding1-coarse-observation-still-passes-test
  (testing "a genuinely COARSE observation grain-tuple (a non-row-unique keying column)
            still passes — coarse observations are the honored treatment"
    (let [spec {:entity-types [{:type "Detail" :kind "observation" :uri-keying-fields ["pid"]}]}
          v (extract/subordinate-grain-floor-violations spec detail-signal detail-selected)]
      (is (empty? v) "keyed on the non-row-unique FK → a coarse observation grain → conformant"))))

;; ===========================================================================
;; SL-B7 — the ipeds completions shape end-to-end. Once SL-A1 detects the NUMERIC
;; surrogate-key FKs (UNITID→institution, CIPCODE→CIP), the fact container is
;; :subordinate with fk-arity 2, so a PLAIN entity keyed on the composite
;; (UNITID, CIPCODE, AWLEVEL) — the 43k over-extraction — spans >= 2 parents and is
;; floored by the EXISTING >= 2-parents junction rule (no new A2 machinery). A coarse
;; re-grain (an edge, or an observation keyed on the single non-row-unique CIPCODE)
;; PASSES.
;; ===========================================================================

(def ^:private ipeds-completions-signal
  {"Completions" {:role :subordinate
                  :references [{:via "UNITID" :to "Institutions" :fraction 1.0}
                               {:via "CIPCODE" :to "CIPs" :fraction 1.0}]
                  :referenced-by []
                  :has-measures? true
                  :parents ["Institutions" "CIPs"]
                  :cardinality {:row-count 200000 :key-distinct-ratio nil}
                  :hints {:fk-arity 2 :has-measures? true}}})

(def ^:private ipeds-completions-selected
  ;; the fact container's real columns — the two numeric FKs REPEAT (many programs per
  ;; institution / CIP), AWLEVEL is a low-card dimension, CTOTALT a numeric measure. NO
  ;; single column is row-unique (the composite is what mints per row).
  [{:name "Completions"
    :header ["UNITID" "CIPCODE" "AWLEVEL" "CTOTALT"]
    :stats [{:col "UNITID"  :distinct-ratio 0.03  :numeric-frac 1.0}
            {:col "CIPCODE" :distinct-ratio 0.001 :numeric-frac 1.0}
            {:col "AWLEVEL" :distinct-ratio 0.0001 :numeric-frac 1.0}
            {:col "CTOTALT" :distinct-ratio 0.5   :numeric-frac 1.0}]}])

(deftest slb7-composite-plain-entity-on-numeric-fact-is-floored-test
  (testing "a plain entity keyed on the (UNITID, CIPCODE, AWLEVEL) composite spans two
            numeric-keyed parents → floored by the existing >= 2-parents junction rule"
    (let [spec {:entity-types [{:type "Educational Program"
                                :uri-keying-fields ["UNITID" "CIPCODE" "AWLEVEL"]}]}
          v (extract/subordinate-grain-floor-violations
             spec ipeds-completions-signal ipeds-completions-selected)]
      (is (= 1 (count v)) "the fact container is floored")
      (is (= "Completions" (:container (first v))))
      (is (some #{"Educational Program"} (:offending-types (first v)))
          "the raw-row composite type is surfaced as evidence (never mutated)"))))

(deftest slb7-coarse-regrain-of-numeric-fact-passes-test
  (testing "the coarse re-grains the Model can choose — an EDGE, or an observation keyed on
            the single non-row-unique CIPCODE — pass the floor (grain, not treatment)"
    (let [edge-spec {:entity-types [{:type "CIPs" :uri-keying-fields ["CIPCODE"]}]
                     :edges [{:source-type "Institutions" :target-type "CIPs" :predicate "offers"}]}
          obs-spec  {:entity-types [{:type "ProgramCount" :kind "observation"
                                     :uri-keying-fields ["CIPCODE"]}]}]
      (is (empty? (extract/subordinate-grain-floor-violations
                   edge-spec ipeds-completions-signal ipeds-completions-selected))
          "an edge + a CIP vocabulary (keyed on the non-row-unique CIPCODE) is a coarse grain → PASS")
      (is (empty? (extract/subordinate-grain-floor-violations
                   obs-spec ipeds-completions-signal ipeds-completions-selected))
          "a per-CIP observation is a coarse grain-tuple → PASS"))))

;; ===========================================================================
;; Cycle 2 — the deterministic TREATMENT PROPOSAL derived from the signal's hints.
;; fk-arity>=2 → edge, has-measures? → observation, referenced-standalone →
;; vocabulary, single-FK own-detail → the Model's call.
;; ===========================================================================

(deftest cycle2-treatment-proposal-mapping-test
  (testing "the proposal is derived purely from the SL-A1 hints — a strong default the
            Model may override; it never mutates the spec"
    (let [signal {"Junction"   {:role :subordinate :has-measures? false
                                :hints {:fk-arity 2 :has-measures? false}}
                  "Measures"   {:role :subordinate :has-measures? true
                                :hints {:fk-arity 1 :has-measures? true}}
                  "MeasJunc"   {:role :subordinate :has-measures? true
                                :hints {:fk-arity 2 :has-measures? true}}
                  "Detail"     {:role :subordinate :has-measures? false
                                :hints {:fk-arity 1 :has-measures? false}}
                  "Catalog"    {:role :referenced :has-measures? false
                                :hints {:fk-arity 0 :has-measures? false}}
                  "Island"     {:role :standalone :has-measures? false
                                :hints {:fk-arity 0 :has-measures? false}}}
          p (extract/treatment-proposal signal)]
      (is (= :edge (get-in p ["Junction" :proposed])) "fk-arity>=2, no measures → edge")
      (is (= :observation (get-in p ["Measures" :proposed])) "has-measures? → observation")
      (is (= :observation (get-in p ["MeasJunc" :proposed]))
          "measures take precedence over arity — measures need a home (observation)")
      (is (= :model-choice (get-in p ["Detail" :proposed])) "single FK + own detail → the Model's call")
      (is (= :model-choice (get-in p ["Catalog" :proposed]))
          "a :referenced container is the Model's call (primary entity OR vocabulary) — never nudged to vocabulary")
      (is (nil? (get p "Island")) "a :standalone container gets no proposal (it mints normally)"))))

;; ===========================================================================
;; Cycle 3 — a :standalone / :referenced (non-subordinate) container is NOT floored,
;; even modeled as a plain raw-row entity (the primary entity mints normally).
;; ===========================================================================

(deftest cycle3-standalone-and-referenced-not-floored-test
  (testing "a plain raw-row entity on a NON-subordinate container is never a violation"
    (let [signal {"Standalone" {:role :standalone :references [] :hints {:fk-arity 0}}
                  "Parent"     {:role :referenced :references [] :referenced-by ["Child"]
                                :hints {:fk-arity 0}}}
          selected [{:name "Standalone" :header ["sid" "v"]
                     :stats [{:col "sid" :distinct-ratio 1.0 :numeric-frac 0.0}
                             {:col "v" :distinct-ratio 0.3 :numeric-frac 0.0}]}
                    {:name "Parent" :header ["pid" "pname"]
                     :stats [{:col "pid" :distinct-ratio 1.0 :numeric-frac 0.0}
                             {:col "pname" :distinct-ratio 0.4 :numeric-frac 0.0}]}]
          spec {:entity-types [{:type "Standalone" :uri-keying-fields ["sid"]}
                               {:type "Parent" :uri-keying-fields ["pid"]}]}
          v (extract/subordinate-grain-floor-violations spec signal selected)]
      (is (empty? v) "neither the standalone nor the referenced primary entity is grain-floored"))))

;; ===========================================================================
;; Cycle 4 — the Model's OVERRIDE freedom: a subordinate container the Model justifies
;; as a coarse-grain observation passes; only RAW-ROW grain is refused.
;; ===========================================================================

(deftest cycle4-model-override-coarse-observation-passes-test
  (testing "a subordinate container modeled as a coarse observation passes; the SAME
            container modeled as a raw-row plain entity is refused — grain, not treatment"
    (let [obs-spec {:entity-types [{:type "DetailObs" :kind "observation"
                                    :uri-keying-fields ["pid"]}]}
          row-spec {:entity-types [{:type "Detail" :uri-keying-fields ["did"]}]}]
      (is (empty? (extract/subordinate-grain-floor-violations obs-spec detail-signal detail-selected))
          "the coarse-observation override is honored — modeling freedom preserved")
      (is (seq (extract/subordinate-grain-floor-violations row-spec detail-signal detail-selected))
          "only the raw-row grain is refused"))))

;; ===========================================================================
;; Cycle 5 — the gate + RE-ASK semantics in delegate-model-extract! (the W2
;; conformance seam extended). A floor violation RE-ASKS (never mutates the spec);
;; a persistent violation after the EXISTING recovery-retry bound fails LOUDLY.
;; The delegate is injected (the seam pattern) so the loop is driven deterministically.
;; ===========================================================================

(def ^:private violating-spec
  ;; a PLAIN raw-row entity on the subordinate "Detail" container → a grain-floor violation.
  {:entity-types [{:type "Detail" :uri-keying-fields ["did"]}]})

(def ^:private conforming-spec
  ;; the subordinate container modeled as a coarse observation → conformant.
  {:entity-types [{:type "DetailObs" :kind "observation" :uri-keying-fields ["pid"]}]})

(defn- fake-delegate
  "A fake `delegate-fn` for delegate-model-extract!: returns the SPECS in order (the
   last repeats), recording the grain-floor feedback each call was handed. Status is
   :success so the ONLY re-ask driver under test is the grain floor."
  [specs calls-atom]
  (fn [_ctx opts]
    (let [n (count @calls-atom)
          spec (nth specs (min n (dec (count specs))))]
      (swap! calls-atom conj (get-in opts [:inputs "subordination-evidence" :grain-floor-feedback]))
      {:status :success
       :tick-id (random-uuid)
       :outputs {:model-spec spec :candidate-axioms {:axioms []}
                 ;; REG-2: one draft, not [] — a type-declaring spec that extracts NOTHING is
                 ;; now an illegal state (the source fails loudly). These tests assert
                 ;; keying/grain behaviour and make NO assertion about drafts, so this
                 ;; is incidental fixture data, not a weakened contract.
                 :concept-drafts [{:uri "thing/1" :entity-type "Thing"}]
                 :relationship-drafts [] :extraction-report {}}})))

(defn- run-mx [specs calls-atom]
  (ce/delegate-model-extract!
   nil {:source {:type :excel} :goal "g" :profile {} :vocabulary {}
        :pipeline-sheet-id :unused
        :reference-signal detail-signal
        :selected-containers detail-selected
        :delegate-fn (fake-delegate specs calls-atom)}))

(deftest cycle5-violation-reasks-with-reason-then-passes-test
  (testing "a floor violation RE-ASKS with the specific reason; a conforming re-model
            then passes — the spec is returned VERBATIM (never mutated by the gate)"
    (let [calls (atom [])
          out (run-mx [violating-spec conforming-spec] calls)]
      (is (= :success (:status out)) "the conforming second attempt succeeds")
      (is (= 2 (count @calls)) "exactly one re-ask fired")
      (is (nil? (first @calls)) "the FIRST attempt carried no grain-floor feedback")
      (is (string? (second @calls)) "the RE-ASK carried the specific grain-floor reason")
      (is (re-find #"(?i)raw-row grain" (second @calls)) "the reason names the raw-row grain problem")
      (is (= 1 (:vocabulary-retries out)) "the EXISTING recovery-retry bound/counter is reused")
      (is (empty? (:grain-floor-violations out)) "the final spec conforms → no residual violations")
      (is (= conforming-spec (:model-spec out)) "the model's spec is returned VERBATIM — gate never mutates it"))))

(deftest cycle5-persistent-violation-fails-loudly-test
  (testing "a persistently-violating model fails the source LOUDLY after the SAME bound —
            never a silent accept, and the spec is still never mutated"
    (let [calls (atom [])
          out (run-mx [violating-spec] calls)]  ; always violating
      (is (= :failed-at-grain-floor (:status out)) "a persistent violation fails loudly")
      (is (= (inc ce/max-vocabulary-recovery-retries) (count @calls))
          "it re-asks up to the EXISTING recovery-retry bound, then stops (no new bound invented)")
      (is (seq (:grain-floor-violations out)) "the residual violations are surfaced as evidence")
      (is (= :grain-floor-unsatisfied (:reason (:error out))) "the loud error names the cause")
      (is (= violating-spec (:model-spec out)) "even on the loud fail the spec is verbatim — never mutated"))))

(deftest cycle5-conforming-first-try-no-reask-test
  (testing "a conforming spec on the first attempt does NOT re-ask (no false-positive gate)"
    (let [calls (atom [])
          out (run-mx [conforming-spec] calls)]
      (is (= :success (:status out)))
      (is (= 1 (count @calls)) "no re-ask when the first spec already conforms")
      (is (= 0 (:vocabulary-retries out)))
      (is (empty? (:grain-floor-violations out))))))

(deftest cycle5-no-signal-is-behavior-preserving-test
  (testing "with NO reference signal threaded, the gate is inert (no evidence, no floor) —
            the pre-SL-A2 path is behavior-preserving"
    (let [calls (atom [])
          out (ce/delegate-model-extract!
               nil {:source {:type :excel} :goal "g" :profile {} :vocabulary {}
                    :pipeline-sheet-id :unused
                    :reference-signal nil :selected-containers nil
                    :delegate-fn (fake-delegate [violating-spec] calls)})]
      (is (= :success (:status out)) "no signal → no floor → the spec is accepted as-is")
      (is (= 1 (count @calls)) "no re-ask")
      (is (nil? (get-in @calls [0])) "no evidence/feedback was threaded")
      (is (empty? (:grain-floor-violations out))))))
