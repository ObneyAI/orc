(ns ai.obney.orc.ontology.ev9a-producer-fields-regression-test
  "EV-9A propagation for entity-fields.CompetencyQuestionProducer."
  (:require [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.util UUID)))

(def declared-producer-fields
  #{:producer-id :run :question :evaluation :catalog :evidence-gap
    :producer-kind :behavior-id :behavior-version :scope :input-references
    :input-digest :semantic-recipe-version :semantic-recipe-digest :status})

(def declared-producer-event-fields
  #{:producer-id :run-id :ontology-id :question-id :evaluation-id :catalog-id
    :evidence-gap :producer-kind :behavior-id :behavior-version :scope
    :input-references :input-digest :semantic-recipe-version
    :semantic-recipe-digest :status})

(def semantic-recipe-version "semantic-recipe-v1")

(def semantic-recipe-body-keys
  #{:version :run-id :question-id :evidence-gap :producer-kind :behavior-id
    :behavior-version :scope :input-references :referenced-inputs})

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

(defn- value-reference? [reference]
  (and (string? reference)
       (some #(str/starts-with? reference %)
             ["source-pass/" "container/" "model-spec-revision/"])))

(defn- referenced-input
  [frontier reference]
  (let [matches
        (->> (concat (:eligible-groups frontier)
                     (:ineligible-occurrences frontier))
             (filter #(some #{reference} (:occurrence-references %)))
             vec)]
    (when-not (= 1 (count matches))
      (throw (ex-info "Fixture ledger reference did not resolve exactly once"
                      {:reference reference :matches matches})))
    (assoc (select-keys (first matches)
                        [:kind :canonical-payload :eligible
                         :ineligibility-reason])
           :reference reference)))

(defn- semantic-recipe-body
  [producer frontier]
  {:version semantic-recipe-version
   :run-id (:run producer)
   :question-id (:question producer)
   :evidence-gap (:evidence-gap producer)
   :producer-kind (:producer-kind producer)
   :behavior-id (:behavior-id producer)
   :behavior-version (:behavior-version producer)
   :scope (:scope producer)
   :input-references (vec (:input-references producer))
   :referenced-inputs
   (into []
         (comp (remove value-reference?)
               (map #(referenced-input frontier %)))
         (:input-references producer))})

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

(deftest producers-expose-all-declared-fields-with-frozen-derived-values
  (testing "the exact four public Producers retain their server-derived candidate facts"
    (h/with-async-test-context [ctx]
      (let [seed "producer-fields"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Producer fields" :scope :custom}))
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
                producers (vec (:producers catalog))
                producer-events
                (filterv #(and (= :ontology/competency-question-producer-recorded
                                  (:event/type %))
                               (= (:run-id scenario) (:run-id %)))
                         (h/read-all-events ctx))
                root-tick (orc/get-tick ctx (:execution-trace-id run))
                root-sheet (orc/get-sheet ctx (:sheet-id root-tick))
                behavior {:behavior-id (str (:sheet-id root-tick))
                          :behavior-version (str (:published-version root-sheet))}
                policy-input
                (canonical-policy-input
                 run question evaluation frontier source-passes model-outputs behavior)
                expected
                (mapv (fn [candidate]
                        (let [shape (candidate-shape candidate)]
                          (let [producer
                                (merge
                                 {:producer-id
                                  (stable-uuid
                                   (str "question-producer/"
                                        (:evaluation-id evaluation) "/"
                                        (pr-str shape)))
                                  :run (:run-id run)
                                  :question (:question-id question)
                                  :evaluation (:evaluation-id evaluation)
                                  :catalog (:catalog-id catalog)
                                  :evidence-gap (:evidence-gap evaluation)
                                  :input-digest (sha256 [policy-input shape])
                                  :semantic-recipe-version semantic-recipe-version
                                  :status :available}
                                 candidate)
                                body (semantic-recipe-body producer frontier)]
                            (assoc producer :semantic-recipe-digest
                                   (orc/canonical-content-hash body)))))
                      (canonical-candidates policy-input))
                expected-event-bodies
                (mapv #(-> %
                           (set/rename-keys {:run :run-id
                                             :question :question-id
                                             :evaluation :evaluation-id
                                             :catalog :catalog-id})
                           (assoc :ontology-id ontology-id))
                      expected)]
            (is (nil? (::anom/category result)) (pr-str result))
            (is (= 4 (count producers))
                "the tracer requires the complete non-vacuous v1 candidate set")
            (is (= [:remodel-and-extract :extract-under-revision
                    :reconcile-attributed-inputs :apply-axioms]
                   (mapv :producer-kind producers))
                "candidate order is a durable catalog fact")
            (is (every? #(= declared-producer-fields (set (keys %))) producers)
                "each Producer exposes exactly the Allium-declared fields")
            (is (= expected producers)
                "every public field is derived from the frozen run, evaluation, and candidate")
            (is (every? #(= semantic-recipe-body-keys
                            (set (keys (semantic-recipe-body % frontier))))
                        producers)
                "every semantic recipe digest covers the complete ratified canonical body")
            (is (= 4 (count producer-events))
                "the public candidate set is backed by four durable Producer facts")
            (is (every? #(= declared-producer-event-fields
                            (-> %
                                (dissoc :event/id :event/type :event/timestamp
                                        :event/tags)
                                keys set))
                        producer-events)
                "each raw Producer fact has exactly the Allium-derived body shape")
            (is (= expected-event-bodies
                   (mapv #(dissoc % :event/id :event/type :event/timestamp
                                  :event/tags)
                         producer-events))
                "raw Producer facts exactly back the public frozen values")
            (is (every? #(and (uuid? (:producer-id %))
                              (string? (:behavior-id %))
                              (not-empty (:behavior-id %))
                              (string? (:behavior-version %))
                              (not-empty (:behavior-version %))
                              (vector? (:input-references %))
                              (seq (:input-references %))
                              (re-matches #"[0-9a-f]{64}" (:input-digest %))
                              (= semantic-recipe-version
                                 (:semantic-recipe-version %))
                              (= (orc/canonical-content-hash
                                  (semantic-recipe-body % frontier))
                                 (:semantic-recipe-digest %))
                              (= :available (:status %))
                              (not (contains? % :refusal-reason)))
                        producers)))
          (finally
            (ownership/release-run! scenario)))))))
