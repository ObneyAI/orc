(ns ai.obney.orc.ontology.ev9a-catalog-exclusion-validity-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.9."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test
             :as provenance]
            [ai.obney.orc.ontology.ev9a-evaluation-producer-exclusions-relationship-regression-test
             :as exclusions]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def catalog-guard-anomaly-message
  "Producer catalog must be the complete canonical durable v1 snapshot")

(def exclusion-reasons
  {:reconcile-attributed-inputs :no-attributed-inputs
   :apply-axioms :no-durable-axiom-inputs})

(defn exclusion-coordinate [exclusion]
  [(:producer-kind exclusion) (:scope exclusion) (:reason exclusion)])

(defn candidate-coordinate [candidate]
  [(:producer-kind candidate) (:scope candidate) (:input-references candidate)])

(defn v1-exclusion-recipe? [exclusion]
  (= #{:producer-kind :scope :reason} (set (keys exclusion))))

(defn scope-valid? [exclusion]
  (= {:kind :graph-wide :pass nil :container-names []}
     (:scope exclusion)))

(defn deterministic-reasoned-exclusion? [exclusion]
  (= (get exclusion-reasons (:producer-kind exclusion))
     (:reason exclusion)))

(defn rule-guard-results [canonical mutated]
  (let [candidate-coordinates (mapv candidate-coordinate (:candidates mutated))
        exclusion-coordinates (mapv exclusion-coordinate (:exclusions mutated))]
    {:v1-exclusion-recipes
     (every? v1-exclusion-recipe? (:exclusions mutated))
     :scope-valid
     (every? scope-valid? (:exclusions mutated))
     :deterministic-reasoned-exclusions
     (every? deterministic-reasoned-exclusion? (:exclusions mutated))
     :complete-structural-superset
     (= {:candidates (mapv candidate-coordinate (:candidates canonical))
         :exclusions (mapv exclusion-coordinate (:exclusions canonical))}
        {:candidates candidate-coordinates
         :exclusions exclusion-coordinates})
     :exact-v1-coordinate-expansion
     (= (:candidates canonical) (:candidates mutated))
     :coordinates-unique
     (and (= (count candidate-coordinates)
             (count (distinct candidate-coordinates)))
          (= (count exclusion-coordinates)
             (count (distinct exclusion-coordinates))))
     :canonical-order
     (and (= (:candidates canonical) (:candidates mutated))
          (= (mapv exclusion-coordinate (:exclusions canonical))
             exclusion-coordinates))}))

(deftest rejects-an-exclusion-outside-the-closed-v1-recipe
  (testing "one otherwise-canonical reasoned exclusion with an extra key fails only .9"
    (h/with-async-test-context [ctx]
      (let [seed "catalog-exclusion-validity"
            fixture (exclusions/publish-exclusion-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A catalog exclusion validity" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)
            run-id (:run-id scenario)
            question-id (get-in scenario [:question :question-id])
            calls (atom 0)
            canonical-output (atom nil)
            mutated-output (atom nil)
            policy
            (fn [input]
              (swap! calls inc)
              (let [canonical (provenance/canonical-catalog input)
                    mutated (assoc-in canonical [:exclusions 0 :recipe-extension]
                                      :not-part-of-v1)]
                (reset! canonical-output canonical)
                (reset! mutated-output mutated)
                mutated))
            before (provenance/public-snapshot ctx run-id question-id)]
        (try
          (let [result
                (exclusions/settle-and-evaluate-with-missing-durable-inputs!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn policy)
                 fixture ontology-id seed scenario)
                after (provenance/public-snapshot ctx run-id question-id)
                guards (rule-guard-results @canonical-output @mutated-output)]
            (is (= 1 @calls) "the public command invokes the injected policy once")
            (is (= 2 (count (:exclusions @canonical-output)))
                "two real missing-input exclusions make the mutation non-vacuous")
            (is (= {:v1-exclusion-recipes false
                    :scope-valid true
                    :deterministic-reasoned-exclusions true
                    :complete-structural-superset true
                    :exact-v1-coordinate-expansion true
                    :coordinates-unique true
                    :canonical-order true}
                   guards)
                "only the closed v1 exclusion-recipe predicate is false")
            (is (= ::anom/incorrect (::anom/category result)) (pr-str result))
            (is (= catalog-guard-anomaly-message (::anom/message result)))
            (is (= before after)
                "the rejected catalog appends no Evaluation, frontier, catalog, Producer, or exclusion facts"))
          (finally
            (ownership/release-run! scenario)))))))
