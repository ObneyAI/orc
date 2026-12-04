(ns ai.obney.orc.ontology.ev9a-producer-catalog-fields-regression-test
  "EV-9A propagation for entity-fields.CompetencyQuestionProducerCatalog."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.time Instant)
           (java.util UUID)))

(def declared-catalog-fields
  #{:catalog-id :run :question :evaluation :policy-id :policy-version
    :input-frontier :input-digest :result-digest :created-at})

(def semantic-recipe-version "semantic-recipe-v1")

(def semantic-recipe-body-keys
  #{:version :run-id :question-id :evidence-gap :producer-kind
    :behavior-id :behavior-version :scope :input-references
    :referenced-inputs})

(def producer-ledger-kinds
  {:reconcile-attributed-inputs #{:accepted-concept :attributed-relationship}
   :apply-axioms #{:candidate-axiom}})

(defn- sha256 [value]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes (pr-str value) StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) digest))))

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) StandardCharsets/UTF_8)))

(defn- occurrence-references [frontier kinds]
  (->> (:eligible-groups frontier)
       (filter #(contains? kinds (:kind %)))
       (mapcat :occurrence-references)
       vec))

(defn- canonical-policy-input
  [run question evaluation frontier source-passes model-outputs behavior]
  (let [outputs-by-pass (into {} (map (juxt :pass identity) model-outputs))]
    {:policy-id (:question-producer-policy-id run)
     :policy-version (:question-producer-policy-version run)
     :run-id (:run-id run)
     :question {:question-id (:question-id question)
                :question (:question question)
                :evidence-gap (:evidence-gap evaluation)}
     :behavior behavior
     :source-passes
     (mapv (fn [pass]
             {:pass-id (:pass-id pass)
              :selected-containers (vec (:selected-containers pass))
              :model-spec-revision-id
              (:model-spec-revision (get outputs-by-pass (:pass-id pass)))})
           source-passes)
     :producer-input-frontier
     (select-keys frontier
                  [:frontier-id :frontier-digest :eligible-groups
                   :ineligible-occurrences])}))

(defn- canonical-candidates
  [{:keys [behavior source-passes producer-input-frontier]}]
  (let [remodel
        (mapv (fn [pass]
                (merge
                 {:producer-kind :remodel-and-extract
                  :scope {:kind :source-pass :pass (:pass-id pass)
                          :container-names (vec (:selected-containers pass))}
                  :input-references
                  (into [(str "source-pass/" (:pass-id pass))]
                        (map #(str "container/" (:pass-id pass) "/" %)
                             (:selected-containers pass)))}
                 behavior))
              source-passes)
        extraction
        (into []
              (mapcat
               (fn [pass]
                 (map
                  (fn [container]
                    (merge
                     {:producer-kind :extract-under-revision
                      :scope {:kind :container-set :pass (:pass-id pass)
                              :container-names [container]}
                      :input-references
                      [(str "source-pass/" (:pass-id pass))
                       (str "container/" (:pass-id pass) "/" container)
                       (str "model-spec-revision/"
                            (:model-spec-revision-id pass))]}
                     behavior))
                  (:selected-containers pass)))
               source-passes))
        reconcile-references
        (occurrence-references
         producer-input-frontier #{:accepted-concept :attributed-relationship})
        axiom-references
        (occurrence-references producer-input-frontier #{:candidate-axiom})]
    (cond-> (vec (concat remodel extraction))
      (seq reconcile-references)
      (conj (merge behavior
                   {:producer-kind :reconcile-attributed-inputs
                    :scope {:kind :graph-wide :pass nil :container-names []}
                    :input-references reconcile-references}))

      (seq axiom-references)
      (conj (merge behavior
                   {:producer-kind :apply-axioms
                    :scope {:kind :graph-wide :pass nil :container-names []}
                    :input-references axiom-references})))))

(defn- candidate-shape [candidate]
  [(:producer-kind candidate) (:scope candidate) (:input-references candidate)])

(defn- value-reference? [reference]
  (and (string? reference)
       (some #(str/starts-with? reference %)
             ["source-pass/" "container/" "model-spec-revision/"])))

(defn- referenced-input
  [producer-kind frontier reference]
  (let [matches
        (into []
              (mapcat
               (fn [[expected-eligibility entries]]
                 (for [entry entries
                       occurrence-reference (:occurrence-references entry)
                       :when (= reference occurrence-reference)]
                   {:entry entry
                    :expected-eligibility expected-eligibility})))
              [[true (:eligible-groups frontier)]
               [false (:ineligible-occurrences frontier)]])]
    (when (= 1 (count matches))
      (let [{:keys [entry expected-eligibility]} (first matches)]
        (when (and (= expected-eligibility (:eligible entry))
                   (contains? (get producer-ledger-kinds producer-kind #{})
                              (:kind entry)))
          {:reference reference
           :kind (:kind entry)
           :canonical-payload (:canonical-payload entry)
           :eligible (:eligible entry)
           :ineligibility-reason (:ineligibility-reason entry)})))))

(defn- semantic-recipe-body
  [{:keys [run-id question producer-input-frontier]} candidate]
  (let [references (vec (:input-references candidate))
        resolved
        (mapv #(if (value-reference? %)
                 ::value-reference
                 (referenced-input (:producer-kind candidate)
                                   producer-input-frontier %))
              references)]
    (when (every? some? resolved)
      {:version semantic-recipe-version
       :run-id run-id
       :question-id (:question-id question)
       :evidence-gap (:evidence-gap question)
       :producer-kind (:producer-kind candidate)
       :behavior-id (:behavior-id candidate)
       :behavior-version (:behavior-version candidate)
       :scope (:scope candidate)
       :input-references references
       :referenced-inputs (vec (remove #{::value-reference} resolved))})))

(deftest producer-catalog-exposes-all-declared-scalar-and-value-fields
  (testing "the public catalog fields are typed facts derived from its frozen upstream coordinate"
    (h/with-async-test-context [ctx]
      (let [seed "producer-catalog-fields"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Producer catalog fields" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [result
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                run (ontology/get-evolver-run ctx (:run-id scenario))
                source-passes (ontology/get-source-passes ctx (:run-id scenario))
                model-outputs
                (ontology/get-attributed-model-outputs ctx (:run-id scenario))
                question
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) (get-in scenario [:question :question-id]))
                evaluation (first (:evaluations question))
                catalog (:producer-catalog evaluation)
                frontier (:input-frontier evaluation)
                root-tick (orc/get-tick ctx (:execution-trace-id run))
                root-sheet (orc/get-sheet ctx (:sheet-id root-tick))
                behavior {:behavior-id (str (:sheet-id root-tick))
                          :behavior-version (str (:published-version root-sheet))}
                policy-input
                (canonical-policy-input
                 run question evaluation frontier source-passes model-outputs behavior)
                candidates
                (mapv
                 (fn [candidate]
                   (let [candidate
                         (assoc candidate
                                :input-digest
                                (sha256 [policy-input
                                         (candidate-shape candidate)]))
                         candidate
                         (assoc candidate :semantic-recipe-version
                                semantic-recipe-version)
                         body (semantic-recipe-body policy-input candidate)]
                     (assoc candidate :semantic-recipe-digest
                            (orc/canonical-content-hash body))))
                 (canonical-candidates policy-input))
                candidate-bodies
                (mapv #(semantic-recipe-body policy-input %) candidates)
                expected-input-digest (sha256 policy-input)
                expected-result-digest
                (sha256 {:candidates candidates :exclusions []})]
            (is (nil? (::anom/category result)) (pr-str result))
            (is (every? #(contains? catalog %) declared-catalog-fields))
            (is (= (stable-uuid (str "producer-catalog/"
                                     (:evaluation-id evaluation)))
                   (:catalog-id catalog)))
            (is (= [(:run-id run) (:question-id question)
                    (:evaluation-id evaluation)]
                   [(:run catalog) (:question catalog) (:evaluation catalog)]))
            (is (= [(:question-producer-policy-id run)
                    (:question-producer-policy-version run)]
                   [(:policy-id catalog) (:policy-version catalog)]))
            (is (every? #(and (string? %) (not-empty %))
                        [(:policy-id catalog) (:policy-version catalog)]))
            (is (= frontier (:input-frontier catalog)))
            (is (= expected-input-digest (:input-digest catalog)))
            (is (every? #(= semantic-recipe-body-keys (set (keys %)))
                        candidate-bodies)
                "the digest oracle reconstructs each complete v1 semantic body")
            (is (= (mapv #(orc/canonical-content-hash %) candidate-bodies)
                   (mapv :semantic-recipe-digest candidates))
                "the expected candidates include independently canonicalized semantic recipes")
            (is (= expected-result-digest (:result-digest catalog)))
            (is (every? #(re-matches #"[0-9a-f]{64}" %)
                        [(:input-digest catalog) (:result-digest catalog)]))
            (is (= (:evaluated-at evaluation) (:frozen-at frontier)
                   (:created-at catalog)))
            (is (instance? Instant (Instant/parse (:created-at catalog))))
            (is (vector? (:producers catalog)))
            (is (seq (:producers catalog))
                "the field tracer cannot pass through a vacuous catalog")
            (is (vector? (:exclusions catalog))))
          (finally
            (ownership/release-run! scenario)))))))
