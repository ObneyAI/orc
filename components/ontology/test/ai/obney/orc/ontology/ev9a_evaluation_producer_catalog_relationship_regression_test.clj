(ns ai.obney.orc.ontology.ev9a-evaluation-producer-catalog-relationship-regression-test
  "EV-9A propagation for
   entity-relationship.CompetencyQuestionEvaluation.producer_catalog."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- occurrence-references [frontier kinds]
  (->> (:eligible-groups frontier)
       (filter #(contains? kinds (:kind %)))
       (mapcat :occurrence-references)
       vec))

(defn- expected-producer-facts [pass model-output frontier]
  (let [pass-id (:pass-id pass)
        containers (vec (:selected-containers pass))
        container (first containers)
        revision-id (:model-spec-revision model-output)
        reconcile-references
        (occurrence-references
         frontier #{:accepted-concept :attributed-relationship})
        axiom-references
        (occurrence-references frontier #{:candidate-axiom})]
    [{:producer-kind :remodel-and-extract
      :scope {:kind :source-pass :pass pass-id :container-names containers}
      :input-references
      [(str "source-pass/" pass-id)
       (str "container/" pass-id "/" container)]}
     {:producer-kind :extract-under-revision
      :scope {:kind :container-set :pass pass-id :container-names [container]}
      :input-references
      [(str "source-pass/" pass-id)
       (str "container/" pass-id "/" container)
       (str "model-spec-revision/" revision-id)]}
     {:producer-kind :reconcile-attributed-inputs
      :scope {:kind :graph-wide :pass nil :container-names []}
      :input-references reconcile-references}
     {:producer-kind :apply-axioms
      :scope {:kind :graph-wide :pass nil :container-names []}
      :input-references axiom-references}]))

(def producer-scope-fields #{:kind :pass :container-names})

(def producer-scope-kinds #{:graph-wide :source-pass :container-set})

(defn- declared-producer-scope-fields? [scope]
  (and (= producer-scope-fields (set (keys scope)))
       (contains? producer-scope-kinds (:kind scope))
       (or (nil? (:pass scope)) (uuid? (:pass scope)))
       (vector? (:container-names scope))
       (every? string? (:container-names scope))))

(defn- nonempty-producer-scope-surface? [scopes]
  (and (seq scopes) (every? declared-producer-scope-fields? scopes)))

(defn- exact-run-catalog-relationship?
  [run-id question expected-catalogs actual-catalogs]
  (let [expected-by-id (into {} (map (juxt :catalog-id identity)) expected-catalogs)
        actual-by-id (into {} (map (juxt :catalog-id identity)) actual-catalogs)
        question-by-id
        (into {} (map (juxt :catalog-id identity)) (:producer-catalogs question))
        evaluations-by-id
        (into {} (map (juxt :evaluation-id identity)) (:evaluations question))]
    (and (seq actual-catalogs)
         (= (count expected-catalogs) (count actual-catalogs))
         (= (count actual-catalogs) (count actual-by-id))
         (= expected-by-id actual-by-id)
         (= expected-by-id question-by-id)
         (every? (fn [catalog]
                   (let [evaluation (get evaluations-by-id (:evaluation catalog))]
                     (and evaluation
                          (= catalog (:producer-catalog evaluation))
                          (= run-id (:run catalog) (:run evaluation))
                          (= (:question-id question)
                             (:question catalog)
                             (:question evaluation)))))
                 actual-catalogs))))

(deftest evaluation-navigates-to-its-exact-immutable-producer-catalog
  (testing "the public Evaluation owns one exact catalog assembled from settled upstream facts"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-producer-catalog-relationship"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Evaluation producer catalog" :scope :custom}))
            scenario-a (ownership/start-run! ctx fixture ontology-id [seed :a])
            scenario-b (ownership/start-run! ctx fixture ontology-id [seed :b])]
        (try
          (let [result
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id [seed :a] scenario-a)
                result-b
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id [seed :b] scenario-b)
                second-evaluation-trace
                (ownership/stable-uuid [seed :a :second-evaluation])
                second-evaluated
                (orc/execute
                 ctx (:evaluation fixture)
                 {:ontology-id ontology-id
                  :question-text (get-in scenario-a [:question :question])}
                 :tick-id second-evaluation-trace
                 :parent-tick-id (:execution-trace-id (:run scenario-a)))
                second-result
                (ontology/reconcile-competency-question-evaluation!
                 ctx {:command/id
                      (ownership/stable-uuid [seed :a :second-evaluation-command])
                      :run-id (:run-id scenario-a)
                      :question-id (get-in scenario-a [:question :question-id])
                      :execution-trace-id second-evaluation-trace})
                run (ontology/get-evolver-run ctx (:run-id scenario-a))
                run-b (ontology/get-evolver-run ctx (:run-id scenario-b))
                pass (first (ontology/get-source-passes ctx (:run-id scenario-a)))
                model-output
                (first
                 (ontology/get-attributed-model-outputs ctx (:run-id scenario-a)))
                question
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario-a)
                 (get-in scenario-a [:question :question-id]))
                evaluation
                (some #(when (= (get-in result [:producer-catalog :evaluation])
                                (:evaluation-id %))
                         %)
                      (:evaluations question))
                catalog (:producer-catalog evaluation)
                second-catalog (:producer-catalog second-result)
                same-run-catalogs [catalog second-catalog]
                question-b
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario-b)
                 (get-in scenario-b [:question :question-id]))
                evaluation-b (first (:evaluations question-b))
                catalog-b (:producer-catalog evaluation-b)
                producers (:producers catalog)
                scopes (mapv :scope producers)
                frontier (:input-frontier evaluation)
                expected-facts (expected-producer-facts pass model-output frontier)
                question-catalogs
                (filterv #(= (:evaluation-id evaluation) (:evaluation %))
                         (:producer-catalogs question))
                question-producers
                (filterv #(= (:evaluation-id evaluation) (:evaluation %))
                         (:producers question))
                question-exclusions
                (filterv #(= (:evaluation-id evaluation) (:evaluation %))
                         (:producer-exclusions question))
                run-catalogs (:question-producer-catalogs run)
                run-catalogs-b (:question-producer-catalogs run-b)]
            (is (nil? (::anom/category result)) (pr-str result))
            (is (nil? (::anom/category result-b)) (pr-str result-b))
            (is (= :success (:status second-evaluated)) (pr-str second-evaluated))
            (is (nil? (::anom/category second-result)) (pr-str second-result))
            (is (= 2 (count same-run-catalogs)
                   (count (:evaluations question))
                   (count (:producer-catalogs question))
                   (count run-catalogs))
                "one run owns two real command-produced Evaluation catalogs")
            (is (= 2 (count (set (map :catalog-id same-run-catalogs))))
                "the same-run catalogs have distinct durable identities")
            (is (= #{:catalog-id :run :question :evaluation :input-frontier-id
                     :policy-id :policy-version :input-digest :result-digest
                     :created-at :input-frontier :producers :exclusions}
                   (set (keys catalog)))
                "Evaluation.producer_catalog is one complete immutable value")
            (is (uuid? (:catalog-id catalog)))
            (is (= (:run-id scenario-a) (:run catalog)))
            (is (= (:question-id question) (:question catalog)))
            (is (= (:evaluation-id evaluation) (:evaluation catalog)))
            (is (= frontier (:producer-input-frontier result)
                   (:input-frontier (:producer-catalog result))
                   (:input-frontier catalog)))
            (is (= (:frontier-id frontier) (:input-frontier-id catalog)))
            (is (= [(:question-producer-policy-id run)
                    (:question-producer-policy-version run)]
                   [(:policy-id catalog) (:policy-version catalog)]))
            (is (every? #(and (string? %) (not-empty %))
                        [(:frontier-digest frontier)
                         (:input-digest catalog)
                         (:result-digest catalog)])
                "the frozen frontier and catalog retain all durable digests")
            (is (= (:producer-catalog result) catalog)
                "the command return and public Evaluation projection agree exactly")
            (is (= [catalog] question-catalogs)
                "the Question-level catalogs contain exactly this Evaluation's catalog")
            (is (exact-run-catalog-relationship?
                 (:run-id scenario-a) question same-run-catalogs run-catalogs)
                "EvolverRun navigates to every nonempty run-owned catalog by identity membership")
            (is (exact-run-catalog-relationship?
                 (:run-id scenario-a) question same-run-catalogs
                 (vec (reverse run-catalogs)))
                "the Allium relationship is unordered; identity membership does not impose vector order")
            (is (exact-run-catalog-relationship?
                 (:run-id scenario-b) question-b [catalog-b] run-catalogs-b)
                "a second EvolverRun independently navigates to its exact catalog")
            (is (not= (:catalog-id catalog) (:catalog-id catalog-b))
                "independent runs produce distinct catalog identities")
            (is (= (set (map :catalog-id same-run-catalogs))
                   (set (map :catalog-id run-catalogs)))
                "the public run collection preserves both Question and Evaluation identities")
            (is (= [(:catalog-id catalog-b)] (mapv :catalog-id run-catalogs-b))
                "the foreign run exposes only its own catalog identity")
            (doseq [[mutation mutated]
                    [[:extra (conj run-catalogs catalog-b)]
                     [:missing []]
                     [:truncated [(first run-catalogs)]]
                     [:duplicate (conj run-catalogs catalog)]
                     [:foreign [catalog catalog-b]]
                     [:wrong-run
                      (assoc run-catalogs 0
                             (assoc catalog :run (:run-id scenario-b)))]
                     [:wrong-question
                      (assoc run-catalogs 0
                             (assoc catalog :question (:question-id question-b)))]
                     [:wrong-evaluation
                      (assoc run-catalogs 0
                             (assoc catalog :evaluation
                                    (:evaluation-id evaluation-b)))]]]
              (is (not (exact-run-catalog-relationship?
                        (:run-id scenario-a) question same-run-catalogs mutated))
                  (str mutation " must violate the exact EvolverRun relationship")))
            (is (seq (:producers catalog))
                "the relationship cannot pass through an empty catalog")
            (is (every? seq (map :input-references expected-facts))
                "independent upstream evidence makes all four expected Producers real")
            (is (= expected-facts
                   (mapv #(select-keys % [:producer-kind :scope :input-references])
                         (:producers catalog)))
                "Producer order and coordinates follow the closed v1 recipe")
            (is (nonempty-producer-scope-surface? scopes)
                "every real Producer exposes exactly the three declared, typed scope fields")
            (is (= #{nil (:pass-id pass)} (set (map :pass scopes)))
                "the required nullable pass field carries both null and a real SourcePass UUID")
            (is (= #{[] (vec (:selected-containers pass))}
                   (set (map :container-names scopes)))
                "container_names carries both the empty and ordered non-empty vector forms")
            (doseq [[mutation invalid-scope]
                    [[:extra-key (assoc (first scopes) :unexpected true)]
                     [:missing-kind (dissoc (first scopes) :kind)]
                     [:missing-pass (dissoc (first scopes) :pass)]
                     [:missing-container-names
                      (dissoc (first scopes) :container-names)]
                     [:wrong-kind-type (assoc (first scopes) :kind "source-pass")]
                     [:unknown-kind (assoc (first scopes) :kind :unknown)]
                     [:wrong-pass-type (assoc (first scopes) :pass "not-a-uuid")]
                     [:wrong-container-collection
                      (assoc (first scopes) :container-names
                             (seq (:container-names (first scopes))))]
                     [:wrong-container-element
                      (assoc (first scopes) :container-names [:not-a-string])]]]
              (is (not (declared-producer-scope-fields? invalid-scope))
                  (str mutation " must violate the declared scope field contract")))
            (is (declared-producer-scope-fields?
                 {:kind :graph-wide :pass nil :container-names []})
                "the optional pass accepts null and container_names accepts empty")
            (is (declared-producer-scope-fields?
                 {:kind :container-set :pass (:pass-id pass)
                  :container-names ["first" "second"]})
                "the optional pass accepts a UUID and container_names accepts an ordered vector")
            (is (not= ["first" "second"] ["second" "first"])
                "container_names remains an ordered List rather than set-like evidence")
            (is (not (nonempty-producer-scope-surface? []))
                "an empty Producer surface cannot satisfy the field obligation vacuously")
            (is (= (:producers catalog) (:producers evaluation)
                   question-producers)
                "ordered Producer relationships agree at every public navigation")
            (is (every? #(= (:run-id scenario-a)
                            (:run question)
                            (:run %))
                        producers)
                "every Producer's Question belongs to the Producer's run")
            (is (every? #(= (:run-id scenario-a)
                            (:run evaluation)
                            (:run %))
                        producers)
                "every Producer's Evaluation belongs to the Producer's run")
            (is (every? #(= (get-in scenario-a [:question :question-id])
                            (:question-id question)
                            (:question evaluation)
                            (:question %))
                        producers)
                "every Producer's Evaluation and Producer identify the same Question")
            (is (= [] (:exclusions catalog)
                   (:producer-exclusions evaluation)
                   question-exclusions)
                "complete upstream evidence yields the exact ordered empty exclusion relation")
            (is (every? #(and (uuid? (:producer-id %))
                              (= (:run catalog) (:run %))
                              (= (:question catalog) (:question %))
                              (= (:evaluation catalog) (:evaluation %))
                              (= (:catalog-id catalog) (:catalog %))
                              (string? (:input-digest %))
                              (not-empty (:input-digest %)))
                        (:producers catalog))
                "every related Producer retains the catalog identity and digest"))
          (finally
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))
