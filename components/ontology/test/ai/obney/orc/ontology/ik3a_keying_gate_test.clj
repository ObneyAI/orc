(ns ai.obney.orc.ontology.ik3a-keying-gate-test
  "IK-3a — the KEYING GATE (component-ADR-0002).

   ADR-0001 bound entity-type NAMES to the discovered vocabulary but left the
   fields that actually MINT URIs ungated, so a Model-spec could key a type on
   one field while its own constraining vocabulary declared another and nothing
   objected. Measured consequence: one real-world thing, two URI schemes,
   permanently unmergeable (at zero merge budget the cascade is correctly
   forbidden from guessing).

   ADR-0002 extends ADR-0001's EXACT mechanism to the Identity keying scheme:
     - keying matches the vocabulary verbatim            -> ACCEPT unchanged
     - disagreement                                       -> exactly ONE re-ask
     - disagreement surviving the re-ask                  -> FAIL the source
   The deterministic layer GATES and RE-ASKS. It never rewrites the Model-spec
   (T3 — a post-model deterministic grain-repair guardrail once regressed clean
   sources and was removed).

   Comparison is on normalized keying-field SETS, order-independent: at this seam
   BOTH sides expose `:uri-keying-fields` (the Model-spec declares them; the
   synthesized vocabulary draws them from real reported columns), so
   `same-keying?`'s strong field-set path applies. Its keying-ARITY fallback is
   reachable only from `canonicalize-entity-types` (a different call site) and is
   deliberately NOT exercised here.

   Structure mirrors `sl_a2_grain_floor_test` cycle5 — the same injected
   `:delegate-fn` seam driving a gate + re-ask deterministically.

   RED BY DESIGN: `vb/keying-conformance`, `ce/max-keying-reask-attempts` and the
   `:failed-at-keying-gate` outcome do not exist yet. These tests are the
   contract; do not weaken them to make them pass."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

;; ---------------------------------------------------------------------------
;; Fixtures — generic names only (domain-agnostic: the vocabulary and the spec
;; are the run's own, never baked in).
;; ---------------------------------------------------------------------------

(def ^:private vocabulary
  "The shared discovered vocabulary: the canonical Identity keying scheme per type."
  {:canonical-entity-types
   [{:type "Thing"     :uri-keying-fields ["thing id"]}
    {:type "Container" :uri-keying-fields ["thing id" "container code"]}]})

(def ^:private conforming-spec
  "Keys every type exactly as the vocabulary declares."
  {:entity-types [{:type "Thing"     :uri-keying-fields ["thing id"]}
                  {:type "Container" :uri-keying-fields ["thing id" "container code"]}]})

(def ^:private reordered-spec
  "Same keying SET as the vocabulary, different declaration ORDER — must NOT
   be treated as a disagreement (set comparison, not sequence)."
  {:entity-types [{:type "Thing"     :uri-keying-fields ["thing id"]}
                  {:type "Container" :uri-keying-fields ["container code" "thing id"]}]})

(def ^:private disagreeing-spec
  "Keys `Thing` on a DIFFERENT field than the vocabulary declares — the exact
   shape measured in production (a spec keying an entity one way while its own
   constraining vocabulary says another)."
  {:entity-types [{:type "Thing"     :uri-keying-fields ["thing code"]}
                  {:type "Container" :uri-keying-fields ["thing id" "container code"]}]})

;; ---------------------------------------------------------------------------
;; obligation: entity-fields.IdentityKeyingScheme, value-equality.IdentityKeyingScheme
;; The pure conformance predicate — public interface, no internals.
;; ---------------------------------------------------------------------------

(deftest keying-scheme-carries-type-and-keying-fields-test
  (testing "an Identity keying scheme is a type plus the fields that mint its URI"
    (let [{:keys [disagreements]} (vb/keying-conformance disagreeing-spec vocabulary)
          d (first disagreements)]
      (is (= 1 (count disagreements)) "exactly the one disagreeing type is reported")
      (is (= "Thing" (:type d)) "the disagreement names its entity-type")
      (is (some? (:spec-keying d)) "it carries the keying the spec declared")
      (is (some? (:vocabulary-keying d)) "and the keying the vocabulary declared"))))

(deftest keying-conformance-equal-schemes-conform-test
  (testing "a spec whose keying matches the vocabulary for every type CONFORMS"
    (let [{:keys [conforming? disagreements]} (vb/keying-conformance conforming-spec vocabulary)]
      (is (true? conforming?))
      (is (empty? disagreements)))))

(deftest keying-conformance-is-order-independent-test
  (testing "keying-field ORDER alone is not a disagreement — comparison is on
            normalized field SETS (a re-ask here would be a false positive that
            burns the source's one retry)"
    (let [{:keys [conforming? disagreements]} (vb/keying-conformance reordered-spec vocabulary)]
      (is (true? conforming?) "reordered keying fields still conform")
      (is (empty? disagreements)))))

(deftest keying-conformance-detects-disagreement-test
  (testing "a spec keying a type differently from its own vocabulary does NOT conform"
    (let [{:keys [conforming? disagreements]} (vb/keying-conformance disagreeing-spec vocabulary)]
      (is (false? conforming?))
      (is (= #{"Thing"} (into #{} (map :type) disagreements))
          "only the disagreeing type is reported — conforming types are not noise"))))

;; ---------------------------------------------------------------------------
;; The seam: Model-spec acceptance, driven through the injectable delegate.
;; Mirrors sl_a2_grain_floor_test's fake-delegate pattern exactly.
;; ---------------------------------------------------------------------------

(defn- fake-delegate
  "Returns the SPECS in order (the last repeats), recording the keying feedback
   each call was handed. Status is :success so the ONLY re-ask driver under test
   is the keying gate."
  [specs calls-atom]
  (fn [_ctx opts]
    (let [n (count @calls-atom)
          spec (nth specs (min n (dec (count specs))))]
      (swap! calls-atom conj (get-in opts [:inputs "keying-feedback"]))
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
   nil {:source {:type :excel} :goal "g" :profile {}
        :vocabulary vocabulary
        :pipeline-sheet-id :unused
        :delegate-fn (fake-delegate specs calls-atom)}))

;; obligation: rule-success.BindKeyingToVocabulary
(deftest conforming-spec-accepted-with-no-reask-test
  (testing "a conforming spec is accepted on the first attempt — no re-ask, and the
            spec is returned VERBATIM (the gate never mutates the Model-spec)"
    (let [calls (atom [])
          out (run-mx [conforming-spec] calls)]
      (is (= :success (:status out)))
      (is (= 1 (count @calls)) "no re-ask fired")
      (is (nil? (first @calls)) "the first attempt carried no keying feedback")
      (is (= conforming-spec (:model-spec out))
          "the model's spec is returned VERBATIM — the gate never rewrites it"))))

;; obligation: rule-failure.BindKeyingToVocabulary.1
(deftest disagreement-reasks-exactly-once-then-passes-test
  (testing "a keying disagreement RE-ASKS exactly once, carrying the specific
            reason; a conforming re-model then passes"
    (let [calls (atom [])
          out (run-mx [disagreeing-spec conforming-spec] calls)]
      (is (= :success (:status out)) "the conforming second attempt succeeds")
      (is (= 2 (count @calls)) "exactly ONE re-ask fired")
      (is (nil? (first @calls)) "the FIRST attempt carried no keying feedback")
      (is (string? (second @calls)) "the RE-ASK carried a specific reason")
      (is (re-find #"(?i)keying" (second @calls))
          "the reason names the keying disagreement")
      (is (= conforming-spec (:model-spec out))
          "the accepted spec is the model's own — never rewritten by the gate"))))

;; obligation: rule-success.FailSourceOnUnresolvedKeyingDisagreement
;;             rule-failure.FailSourceOnUnresolvedKeyingDisagreement.1
(deftest persistent-disagreement-fails-source-loudly-test
  (testing "a disagreement surviving the re-ask FAILS the source loudly — never a
            silent accept, and the spec is still never mutated"
    (let [calls (atom [])
          out (run-mx [disagreeing-spec] calls)]   ; always disagreeing
      (is (= :failed-at-keying-gate (:status out))
          "a persistent disagreement fails the source with a nameable outcome")
      (is (= (inc ce/max-keying-reask-attempts) (count @calls))
          "exactly ONE re-ask was spent before failing — bounded, never a loop")
      (is (seq (:keying-disagreements out))
          "the disagreements are SURFACED on the result, readable without re-running")
      (is (= disagreeing-spec (:model-spec out))
          "even on failure the model's spec is returned verbatim"))))

(deftest keying-reask-bound-is-exactly-one-test
  (testing "ADR-0002 grants the Model exactly ONE chance to correct itself —
            distinct from the grain-floor path's shared recovery bound"
    (is (= 1 ce/max-keying-reask-attempts))))

;; ---------------------------------------------------------------------------
;; Hand-authored cycles (IK-3a) — the edges the propagated set does not reach.
;; ---------------------------------------------------------------------------

(def ^:private aliasing-vocabulary
  "The vocabulary declares the type under one spelling and records the OTHER
   spellings sources used for the SAME entity as `:aliases` — exactly what
   `resolve-entity-type` treats as the same type (ADR-0001)."
  {:canonical-entity-types
   [{:type "Thing" :aliases ["Thingy"] :uri-keying-fields ["thing id"]}]})

(deftest keying-conformance-gates-alias-declared-types-test
  (testing "a type the spec declares under one of the vocabulary's OWN ALIASES is the
            SAME entity (ADR-0001's `resolve-entity-type` says so) — so its keying is
            gated too, or the alias spelling becomes a hole straight through the gate"
    (let [aliased-disagreeing {:entity-types [{:type "Thingy"
                                               :uri-keying-fields ["thing code"]}]}
          aliased-conforming  {:entity-types [{:type "Thingy"
                                               :uri-keying-fields ["thing id"]}]}]
      (is (false? (:conforming? (vb/keying-conformance aliased-disagreeing
                                                       aliasing-vocabulary)))
          "an alias-spelled type keyed differently is a disagreement")
      (is (= ["thing id"]
             (:vocabulary-keying (first (:disagreements
                                         (vb/keying-conformance aliased-disagreeing
                                                                aliasing-vocabulary)))))
          "the disagreement carries the vocabulary's keying for the aliased type")
      (is (true? (:conforming? (vb/keying-conformance aliased-conforming
                                                      aliasing-vocabulary)))
          "an alias-spelled type keyed the SAME way still conforms — no false positive"))))

(deftest vocabulary-entry-without-keying-fields-is-not-a-disagreement-test
  (testing "when the VOCABULARY declares a type but no usable keying fields there is
            nothing to compare — silence, never a verdict invented from a measurement
            gap. This is also what keeps `same-keying?` on its field-SET branch: its
            keying-ARITY fallback (for landed graph-context types carrying URI SAMPLES)
            is structurally unreachable from this gate."
    (let [fieldless-vocab {:canonical-entity-types
                           [{:type "Thing"}
                            ;; a graph-context-shaped entry: URI samples, no field names.
                            ;; Its arity (1) DIFFERS from the spec's (2) — were the arity
                            ;; fallback reachable, this would be a false disagreement.
                            {:type "Container" :uri-keying-sample ["Container/abc"]}]}
          spec {:entity-types [{:type "Thing"     :uri-keying-fields ["thing code"]}
                               {:type "Container" :uri-keying-fields ["a" "b"]}]}
          {:keys [conforming? disagreements]} (vb/keying-conformance spec fieldless-vocab)]
      (is (true? conforming?))
      (is (empty? disagreements)))))

(deftest spec-entry-without-keying-fields-is-not-a-disagreement-test
  (testing "and symmetrically, a SPEC type declaring no usable keying fields is not a
            keying disagreement — a spec with no key is a different (already-gated)
            problem, and burning the one retry on it helps nobody"
    (let [{:keys [conforming? disagreements]}
          (vb/keying-conformance {:entity-types [{:type "Thing"}]} vocabulary)]
      (is (true? conforming?))
      (is (empty? disagreements)))))

(deftest spec-type-absent-from-vocabulary-is-not-a-disagreement-test
  (testing "a type the vocabulary does not declare AT ALL is not a disagreement — that
            is the Keying-PROPOSAL question, deliberately out of this gate's scope"
    (let [{:keys [conforming? disagreements]}
          (vb/keying-conformance
           {:entity-types [{:type "Unheard Of" :uri-keying-fields ["some code"]}]}
           vocabulary)]
      (is (true? conforming?))
      (is (empty? disagreements)))))

(deftest empty-vocabulary-leaves-the-keying-gate-inert-test
  (testing "with NO vocabulary there is no canonical keying to gate against, so the gate
            is inert end-to-end — no re-ask, no failure. (The empty-vocabulary HARD STOP
            is a separate, already-existing path; this gate does not duplicate it.)"
    (doseq [empty-vocab [nil {} {:canonical-entity-types []}]]
      (let [{:keys [conforming? disagreements]}
            (vb/keying-conformance disagreeing-spec empty-vocab)]
        (is (true? conforming?) (str "inert for " (pr-str empty-vocab)))
        (is (empty? disagreements)))
      (let [calls (atom [])
            out (ce/delegate-model-extract!
                 nil {:source {:type :excel} :goal "g" :profile {}
                      :vocabulary empty-vocab
                      :pipeline-sheet-id :unused
                      :delegate-fn (fake-delegate [disagreeing-spec] calls)})]
        (is (= :success (:status out)) (str "accepted for " (pr-str empty-vocab)))
        (is (= 1 (count @calls)) "no re-ask fired")
        (is (empty? (:keying-disagreements out)))))))

(deftest reordered-keying-never-reaches-the-reask-at-the-seam-test
  (testing "field ORDER alone must not spend the source's ONE retry — pinned at the SEAM,
            not only at the predicate, because that is where the retry is actually spent"
    (let [calls (atom [])
          out (run-mx [reordered-spec] calls)]
      (is (= :success (:status out)))
      (is (= 1 (count @calls)) "no re-ask fired")
      (is (nil? (:keying-reasks out))
          "and no keying key appears on an untouched clean path — the pre-IK-3a
           return shape is byte-identical (the MT-7d contract pins it exactly)")
      (is (= reordered-spec (:model-spec out)) "and the spec is returned VERBATIM"))))

(deftest keying-reask-does-not-consume-the-recovery-bound-test
  (testing "the keying bound and the vocabulary-recovery bound are INDEPENDENT decisions
            at one seam — a keying re-ask must not burn a recovery retry, nor vice versa"
    (let [calls (atom [])
          out (run-mx [disagreeing-spec] calls)]
      (is (= :failed-at-keying-gate (:status out)))
      (is (= 1 (:keying-reasks out)) "the keying bound was spent")
      (is (= 0 (:vocabulary-retries out)) "the recovery bound was NOT touched"))))

(deftest keying-reask-reason-names-both-declarations-test
  (testing "the re-ask must be ACTIONABLE: it names the type and BOTH keyings, so the
            Model can correct itself rather than guess (its only correction)"
    (let [calls (atom [])
          _ (run-mx [disagreeing-spec conforming-spec] calls)
          reason (second @calls)]
      (is (re-find #"Thing" reason) "names the offending type")
      (is (re-find #"thing code" reason) "quotes the keying the spec declared")
      (is (re-find #"thing id" reason) "and the keying the vocabulary declares"))))

;; ---------------------------------------------------------------------------
;; The two gates sharing one seam: precedence + budget.
;; ---------------------------------------------------------------------------

(def ^:private subordinate-signal
  {"Detail" {:role :subordinate
             :references [{:via "pid" :to "Parent" :fraction 1.0}]
             :referenced-by []
             :has-measures? false
             :parents ["Parent"]
             :cardinality {:row-count 4000 :key-distinct-ratio 1.0}
             :hints {:fk-arity 1 :has-measures? false}}})

(def ^:private subordinate-selected
  [{:name "Detail"
    :header ["did" "pid"]
    :stats [{:col "did" :distinct-ratio 1.0 :numeric-frac 0.0}
            {:col "pid" :distinct-ratio 0.2 :numeric-frac 0.0}]}])

(deftest doomed-grain-violating-spec-spends-no-keying-reask-test
  (testing "a spec that violates the grain floor AND disagrees on keying is a GRAIN
            problem first: once the grain bound is exhausted the source is already
            failing, so the keying gate must not spend a further model call on it.
            Budget is the scarce resource this whole component is fighting for."
    (let [;; raw-row grain on a proven-subordinate container AND keyed on a field the
          ;; vocabulary does not declare for that type — both gates fire at once.
          doomed-spec {:entity-types [{:type "Detail" :uri-keying-fields ["did"]}]}
          vocab {:canonical-entity-types [{:type "Detail" :uri-keying-fields ["pid"]}]}
          calls (atom [])
          out (ce/delegate-model-extract!
               nil {:source {:type :excel} :goal "g" :profile {}
                    :vocabulary vocab
                    :pipeline-sheet-id :unused
                    :reference-signal subordinate-signal
                    :selected-containers subordinate-selected
                    :delegate-fn (fake-delegate [doomed-spec] calls)})]
      (is (= :failed-at-grain-floor (:status out))
          "the grain floor keeps precedence in the outcome")
      (is (= (inc ce/max-vocabulary-recovery-retries) (count @calls))
          "exactly the grain bound's calls — the keying gate adds no extra model call")
      (is (nil? (:keying-reasks out)) "no keying re-ask was spent")
      (is (seq (:keying-disagreements out))
          "but the keying disagreement is still SURFACED as evidence — a failed source
           is diagnosable for BOTH problems without a re-run")
      (is (= doomed-spec (:model-spec out)) "and the spec is still verbatim"))))
