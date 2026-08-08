(ns ai.obney.orc.ontology.reg2-empty-extraction-test
  "REG-2 — an extraction that yields NOTHING must fail the source LOUDLY.

   MEASURED on a real pseo build (real LLM). The per-source report read:

     :extracted  {:concepts 0, :relationships 0}
     :reconcile  {:status :success, :landed 0}
     :axiom      {:status :success}
     :embed      {:status :success}

   The Model succeeded and its spec was recorded; extraction produced nothing;
   then reconcile, axiom AND embed each reported success ON THE EMPTY SET. Nothing
   failed. The run only died later at the exit gate, and only because there was
   nothing left to ask questions about.

   A build that completes with zero concepts is a FAILURE — and the pipeline's own
   reporting called it success at every stage. That false-green chain is why
   nobody noticed. This slice makes the first link fail.

   THE TEST IS STRUCTURAL, NOT A THRESHOLD: the accepted Model-spec declared at
   least one entity-type, so producing no drafts is a broken transform — not a
   legitimately empty source. A spec declaring no types at all is already a hard
   stop elsewhere (ADR-0001's empty-vocabulary rule) and is NOT this rule's
   business.

   Structure mirrors `ik3a_keying_gate_test` / `sl_a2_grain_floor_test` — the same
   injected `:delegate-fn` seam, so no new mechanism is introduced.

   RED BY DESIGN: `:failed-at-empty-extraction` does not exist yet. These tests
   are the contract; do not weaken them to make them pass."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(def ^:private spec-with-types
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}]})

(def ^:private spec-without-types
  {:entity-types []})

(defn- fake-delegate
  "Returns the given spec and the given drafts. Status :success so the ONLY
   failure driver under test is the empty extraction."
  [spec drafts]
  (fn [_ctx _opts]
    {:status :success
     :tick-id (random-uuid)
     :outputs {:model-spec spec
               :candidate-axioms {:axioms []}
               :concept-drafts drafts
               :relationship-drafts []
               :extraction-report {}}}))

(defn- run-mx [spec drafts]
  (ce/delegate-model-extract!
   nil {:source {:type :excel :path "/tmp/x.xlsx"} :goal "g" :profile {}
        :vocabulary {:canonical-entity-types (:entity-types spec-with-types)}
        :pipeline-sheet-id :unused
        :delegate-fn (fake-delegate spec drafts)}))

;; obligation: rule-success.FailSourceOnEmptyExtraction
;;             rule-failure.FailSourceOnEmptyExtraction.1/.2/.3
(deftest empty-extraction-fails-the-source-loudly
  (testing "a spec that DECLARED entity-types but produced zero drafts fails the
            source — it must never be laundered into a green run"
    (let [out (run-mx spec-with-types [])]
      (is (= :failed-at-empty-extraction (:status out))
          "a nameable, loud outcome — not :success")
      (is (not= :success (:status out))
          "explicitly: the empty extraction does NOT report success"))))

(deftest the-failure-reason-is-readable
  (testing "the reason is surfaced so a failed source is diagnosable without
            re-running the build"
    (let [out (run-mx spec-with-types [])]
      (is (some? (:error out)) "an error is surfaced on the envelope")
      (is (re-find #"(?i)extract" (str (:error out)))
          "and it names extraction as the failing stage"))))

(deftest a-non-empty-extraction-still-succeeds
  (testing "REGRESSION GUARD — the normal path is untouched"
    (let [out (run-mx spec-with-types [{:uri "thing/1" :type "Thing"}])]
      (is (= :success (:status out)))
      (is (nil? (:error out))))))

(deftest a-spec-declaring-no-types-is-not-this-rules-business
  (testing "a spec with no entity-types is a DIFFERENT failure (the
            empty-vocabulary hard stop). This rule must not claim it, or the two
            diagnoses become indistinguishable"
    (let [out (run-mx spec-without-types [])]
      (is (not= :failed-at-empty-extraction (:status out))
          "an empty SPEC is not an empty EXTRACTION"))))
