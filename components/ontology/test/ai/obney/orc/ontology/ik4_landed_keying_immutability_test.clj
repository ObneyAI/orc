(ns ai.obney.orc.ontology.ik4-landed-keying-immutability-test
  "IK-4 — a landed Identity keying scheme is IMMUTABLE (component-ADR-0002).

   Once concepts exist under a keying scheme, changing that scheme has only two
   honest outcomes: re-mint and supersede every affected concept, or split the
   identity. Retraction does not exist anywhere in this component — no retract
   command, no tombstone, no supersession — so the first is unavailable, and the
   second is exactly the fragmentation this arc exists to eliminate (measured:
   16,701 concepts under one scheme and 2,848 under a variant, in ONE run).

   So: REFUSE the re-key. A type with NO landed concepts stays fully open to
   keep / update / retire.

   THE TEST IS THE GRAPH, NOT A DOCUMENT: a type is immutable because concepts
   exist under its scheme, not because a previous revision said so.

   DEPENDS ON BOTH WAVE-1 SLICES — and this corrects the original slicing:
     - IK-3a supplies the gate + one re-ask + honest-failure machinery this
       reuses (`vb/keying-conformance`, `ce/max-keying-reask-attempts`).
     - IK-1 supplies the LANDED KEYING IN FIELD NAMES. This matters: the
       graph-context snapshot carries URI SAMPLES, not field names, so comparing
       a spec against it can only compare keying ARITY — `same-keying?`'s weak
       fallback. Reading the landed keying from the persisted Model-spec
       revision (`ontology/get-current-model-spec`) keeps the comparison on the
       strong normalized field-SET path, exactly as the gate does.

   RED BY DESIGN: `vb/landed-keying-conflicts` and the `:failed-at-landed-keying`
   outcome do not exist yet. These tests are the contract; do not weaken them."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.vocabulary-binding :as vb]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

;; ---------------------------------------------------------------------------
;; Fixtures — generic names only (domain-agnostic).
;; ---------------------------------------------------------------------------

(def ^:private landed-spec
  "What a previous pass landed: Thing keyed on [thing id]."
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}]})

(def ^:private rekeying-spec
  "A later pass proposing a DIFFERENT keying for the same, already-landed type —
   the 16,701-vs-2,848 shape."
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing code"]}]})

(def ^:private same-keying-reordered-spec
  "Same keying SET, different order — must NOT read as a re-key."
  {:entity-types [{:type "Pair" :kind "entity"
                   :uri-keying-fields ["b field" "a field"]}]})

(def ^:private landed-pair-spec
  {:entity-types [{:type "Pair" :kind "entity"
                   :uri-keying-fields ["a field" "b field"]}]})

(def ^:private new-type-spec
  "A type with NOTHING landed — keep/update/retire must stay fully open."
  {:entity-types [{:type "Fresh" :kind "entity" :uri-keying-fields ["anything"]}]})

;; ---------------------------------------------------------------------------
;; The pure predicate: does this spec re-key a type that has LANDED concepts?
;; `landed-types` is the set of entity-type names the graph actually holds
;; concepts for; `landed-spec` is the persisted revision that minted them.
;; ---------------------------------------------------------------------------

(deftest rekeying-a-landed-type-is-a-conflict-test
  (testing "a type WITH landed concepts, proposed under different keying, is a
            conflict naming both schemes"
    (let [conflicts (vb/landed-keying-conflicts rekeying-spec landed-spec #{"Thing"})]
      (is (= 1 (count conflicts)))
      (let [c (first conflicts)]
        (is (= "Thing" (:type c)))
        (is (some? (:landed-keying c)) "it carries the keying the type landed under")
        (is (some? (:proposed-keying c)) "and the keying now proposed")))))

(deftest a-type-with-nothing-landed-is-never-a-conflict-test
  (testing "immutability is scoped to types that HAVE landed concepts — it is not
            a general freeze. keep/update/retire stays open for the rest"
    (is (empty? (vb/landed-keying-conflicts new-type-spec landed-spec #{"Thing"}))
        "Fresh has nothing landed, so its keying is free")
    (is (empty? (vb/landed-keying-conflicts rekeying-spec landed-spec #{}))
        "with NO landed types at all, even a re-key of Thing is free")))

(deftest identical-keying-is-not-a-rekey-test
  (testing "re-declaring the same keying for a landed type is a no-op, not a conflict"
    (is (empty? (vb/landed-keying-conflicts landed-spec landed-spec #{"Thing"})))))

(deftest keying-order-alone-is-not-a-rekey-test
  (testing "the landed comparison is on normalized field SETS — order alone must
            never read as a re-key. This is why the landed keying is read from the
            persisted revision (field names) rather than from URI samples (arity)"
    (is (empty? (vb/landed-keying-conflicts same-keying-reordered-spec
                                            landed-pair-spec #{"Pair"})))))

(deftest no-persisted-revision-means-no-conflict-test
  (testing "with no prior revision there is no landed keying to conflict WITH —
            refusing here would block a first pass on its own graph"
    (is (empty? (vb/landed-keying-conflicts rekeying-spec nil #{"Thing"})))))

;; ---------------------------------------------------------------------------
;; The seam: refusal reuses IK-3a's re-ask-then-fail path, not a parallel one.
;; ---------------------------------------------------------------------------

(defn- fake-delegate [specs calls-atom]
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
        :vocabulary {:canonical-entity-types (:entity-types landed-spec)}
        :landed-model-spec landed-spec
        :landed-types #{"Thing"}
        :pipeline-sheet-id :unused
        :delegate-fn (fake-delegate specs calls-atom)}))

(deftest rekey-reasks-once-then-fails-the-source-test
  (testing "a re-key of a landed type gets ONE re-ask carrying the reason, then
            fails the source — reusing IK-3a's bound, not a parallel mechanism"
    (let [calls (atom [])
          out (run-mx [rekeying-spec] calls)]
      (is (= :failed-at-landed-keying (:status out))
          "refusal is a nameable outcome, distinct from a vocabulary disagreement")
      (is (= (inc ce/max-keying-reask-attempts) (count @calls))
          "exactly ONE re-ask was spent — the same bound, not a second budget")
      (is (string? (second @calls)) "the re-ask carried a reason")
      (is (re-find #"(?i)landed" (second @calls))
          "the reason says the keying is already landed — not a vocabulary mismatch")
      (is (seq (:landed-keying-conflicts out))
          "the conflicts are SURFACED, readable without re-running")
      (is (= rekeying-spec (:model-spec out))
          "even on refusal the model's spec is returned verbatim — never rewritten"))))

(deftest a-corrected-respec-passes-test
  (testing "a re-ask the Model answers by returning to the landed keying proceeds"
    (let [calls (atom [])
          out (run-mx [rekeying-spec landed-spec] calls)]
      (is (= :success (:status out)))
      (is (= 2 (count @calls)) "one re-ask, then accepted")
      (is (empty? (:landed-keying-conflicts out))))))

(deftest a-source-with-no-landed-types-is-behavior-preserving-test
  (testing "greenfield is untouched: no landed types, no extra model call"
    (let [calls (atom [])
          out (ce/delegate-model-extract!
               nil {:source {:type :excel} :goal "g" :profile {}
                    :vocabulary {:canonical-entity-types (:entity-types landed-spec)}
                    :pipeline-sheet-id :unused
                    :delegate-fn (fake-delegate [landed-spec] calls)})]
      (is (= :success (:status out)))
      (is (= 1 (count @calls)) "no re-ask on a greenfield source")
      (is (empty? (:landed-keying-conflicts out))))))
