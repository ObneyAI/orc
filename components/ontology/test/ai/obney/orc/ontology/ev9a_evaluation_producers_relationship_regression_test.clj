(ns ai.obney.orc.ontology.ev9a-evaluation-producers-relationship-regression-test
  "EV-9A propagation for entity-relationship.CompetencyQuestionEvaluation.producers."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest evaluation-navigates-to-its-exact-producers
  (testing "the public Evaluation navigates only to Producers that name it"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-producers-relationship"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Evaluation producers" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [result (ownership/settle-and-evaluate!
                        ctx fixture ontology-id seed scenario)
                question
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) (get-in scenario [:question :question-id]))
                evaluation (first (:evaluations question))
                producers (vec (:producers evaluation))
                catalog (:producer-catalog evaluation)
                expected-producers (vec (get-in result [:producer-catalog :producers]))]
            (is (nil? (::anom/category result)) (pr-str result))
            (is (uuid? (:evaluation-id evaluation)))
            (is (= expected-producers producers)
                "Evaluation.producers navigates to the exact admitted producer set")
            (is (= producers (:producers catalog))
                "the nested catalog names the same ordered related Producers")
            (is (= producers
                   (filterv #(= (:evaluation-id evaluation) (:evaluation %))
                            (:producers question)))
                "question-level Producers navigate back to this exact Evaluation")
            (is (seq producers) "relationship coverage must not pass vacuously")
            (is (every? #(and (= (:evaluation-id evaluation) (:evaluation %))
                              (= (:catalog-id catalog) (:catalog %))
                              (= (:question-id question) (:question %))
                              (= (:run-id scenario) (:run %)))
                        producers)
                "every navigated Producer carries the Evaluation's public coordinates"))
          (finally
            (ownership/release-run! scenario)))))))

(def expected-producer-scope-kind-rows
  [[:remodel-and-extract :source-pass]
   [:extract-under-revision :container-set]
   [:reconcile-attributed-inputs :graph-wide]
   [:apply-axioms :graph-wide]])

(def expected-producer-scope-kinds
  (into {} expected-producer-scope-kind-rows))

(def expected-scope-kind-frequencies
  {:source-pass 1 :container-set 1 :graph-wide 2})

(defn- projected-scope-evidence [ctx scenario]
  (let [run-id (:run-id scenario)
        question-id (get-in scenario [:question :question-id])
        question (ontology/get-evolution-competency-question
                  ctx run-id question-id)
        evaluation (first (:evaluations question))
        catalog-producers (get-in evaluation [:producer-catalog :producers])
        evaluation-producers (:producers evaluation)
        question-producers
        (filterv #(= (:evaluation-id evaluation) (:evaluation %))
                 (:producers question))
        run-producers
        (filterv #(= (:evaluation-id evaluation) (:evaluation %))
                 (:question-producers (ontology/get-evolver-run ctx run-id)))
        projection-rows
        (fn [producers]
          (mapv (juxt :producer-kind #(get-in % [:scope :kind])) producers))
        scope-rows
        (fn [producers]
          (mapv (juxt :producer-kind :scope) producers))
        catalog-rows (projection-rows catalog-producers)
        evaluation-rows (projection-rows evaluation-producers)
        question-rows (projection-rows question-producers)
        run-rows (projection-rows run-producers)]
    {:catalog-rows catalog-rows
     :evaluation-rows evaluation-rows
     :question-rows question-rows
     :run-rows run-rows
     :catalog-scope-rows (scope-rows catalog-producers)
     :evaluation-scope-rows (scope-rows evaluation-producers)
     :question-scope-rows (scope-rows question-producers)
     :run-scope-rows (scope-rows run-producers)
     :catalog (into {} catalog-rows)
     :evaluation (into {} evaluation-rows)
     :question (into {} question-rows)
     :run (into {} run-rows)
     :frequencies (frequencies (mapv second run-rows))}))

(defn- independent-scope-value [scope]
  ;; Rebuild both the map and its ordered collection so equality cannot pass by
  ;; comparing one projection object with itself.
  (into {}
        (map (fn [[field value]]
               [field (if (vector? value) (mapv identity value) value)]))
        (reverse (seq scope))))

(deftest named-producer-scope-kinds-compare-across-independent-public-projections
  (testing "all named scope kinds retain value equality and grouping across independently derived runs"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-producer-scope-comparability"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Producer scope comparability" :scope :custom}))
            scenario-a (ownership/start-run! ctx fixture ontology-id [seed :a])
            scenario-b (ownership/start-run! ctx fixture ontology-id [seed :b])]
        (try
          (let [result-a (ownership/settle-and-evaluate!
                          ctx fixture ontology-id [seed :a] scenario-a)
                result-b (ownership/settle-and-evaluate!
                          ctx fixture ontology-id [seed :b] scenario-b)
                evidence-a (projected-scope-evidence ctx scenario-a)
                evidence-b (projected-scope-evidence ctx scenario-b)]
            (is (nil? (::anom/category result-a)) (pr-str result-a))
            (is (nil? (::anom/category result-b)) (pr-str result-b))
            (is (= 3 (count (distinct (vals expected-producer-scope-kinds))))
                "graph-wide, source-pass, and container-set are distinct comparable values")
            (doseq [evidence [evidence-a evidence-b]]
              (is (= expected-producer-scope-kind-rows
                     (:catalog-rows evidence)
                     (:evaluation-rows evidence)
                     (:question-rows evidence)
                     (:run-rows evidence))
                  "all four projections retain the exact ordered four-recipe relation before comparison")
              (is (= expected-producer-scope-kinds
                     (:catalog evidence)
                     (:evaluation evidence)
                     (:question evidence)
                     (:run evidence))
                  "catalog, Evaluation, Question, and run projections compare the same named enum values")
              (is (= expected-scope-kind-frequencies (:frequencies evidence))
                  "grouping by the named enum retains every declared value nonvacuously")
              (is (= (:catalog-scope-rows evidence)
                     (:evaluation-scope-rows evidence)
                     (:question-scope-rows evidence)
                     (:run-scope-rows evidence))
                  "catalog, Evaluation, Question, and run retain the same complete ordered scope values")
              (doseq [[producer-kind scope] (:run-scope-rows evidence)]
                (let [rebuilt (independent-scope-value scope)]
                  (is (not (identical? scope rebuilt))
                      (str producer-kind " comparison uses an independently rebuilt value"))
                  (is (= scope rebuilt)
                      (str producer-kind " scope equality is structural across every field")))))
            (let [duplicate-row [:apply-axioms :graph-wide]
                  injected-rows (conj (:run-rows evidence-a) duplicate-row)]
              (is (= (:run evidence-a) (into {} injected-rows))
                  "the former map evidence masks an injected duplicate same-kind Producer")
              (is (not= expected-producer-scope-kind-rows injected-rows)
                  "that duplicate changes the lossless evidence and would fail the exact-row assertion"))
            (is (= (select-keys evidence-a [:run :frequencies])
                   (select-keys evidence-b [:run :frequencies]))
                "independently derived runs compare and group their scope kinds identically")
            (let [scopes-a (into {} (:run-scope-rows evidence-a))
                  scopes-b (into {} (:run-scope-rows evidence-b))
                  graph-wide-a (:reconcile-attributed-inputs scopes-a)
                  graph-wide-b (:reconcile-attributed-inputs scopes-b)
                  source-pass-a (:remodel-and-extract scopes-a)
                  source-pass-b (:remodel-and-extract scopes-b)
                  container-set-a (:extract-under-revision scopes-a)
                  container-set-b (:extract-under-revision scopes-b)
                  first-container (first (:container-names container-set-a))
                  second-container (str first-container "-second")
                  ordered-containers [first-container second-container]
                  reversed-containers [second-container first-container]]
              (is (= graph-wide-a graph-wide-b)
                  "independent graph-wide projections compare equal by their complete values")
              (is (not= source-pass-a source-pass-b)
                  "otherwise equal source-pass scopes differ when their run-owned pass differs")
              (is (not= container-set-a container-set-b)
                  "otherwise equal container-set scopes differ when their run-owned pass differs")
              (is (not= graph-wide-a (assoc graph-wide-a :kind :source-pass))
                  "changing only kind changes the scope value")
              (is (not= source-pass-a (assoc source-pass-a :pass (:pass source-pass-b)))
                  "changing only pass changes the scope value")
              (is (not= container-set-a
                        (assoc container-set-a :container-names [second-container]))
                  "changing only container_names changes the scope value")
              (is (not= (assoc container-set-a :container-names ordered-containers)
                        (assoc container-set-a :container-names reversed-containers))
                  "container_names order is part of structural scope equality")))
          (finally
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))
