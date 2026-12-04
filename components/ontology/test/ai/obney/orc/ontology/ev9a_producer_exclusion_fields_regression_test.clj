(ns ai.obney.orc.ontology.ev9a-producer-exclusion-fields-regression-test
  "EV-9A propagation for entity-fields.CompetencyQuestionProducerExclusion."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev9a-evaluation-producer-exclusions-relationship-regression-test :as exclusions]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)
           (java.util UUID)))

(def declared-exclusion-fields
  #{:exclusion-id :run :question :evaluation :catalog
    :producer-kind :scope :reason :input-digest})

(defn- sha256 [value]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes (pr-str value) StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) digest))))

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) StandardCharsets/UTF_8)))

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

(defn- exclusion-shape [exclusion]
  [(:producer-kind exclusion) (:scope exclusion) (:reason exclusion)])

(deftest producer-exclusions-expose-all-declared-fields-with-derived-values
  (testing "two public exclusion rows carry exact coordinates, values, identities and input digests"
    (h/with-async-test-context [ctx]
      (let [seed "producer-exclusion-fields"
            fixture (exclusions/publish-exclusion-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Producer exclusion fields" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [result
                (exclusions/settle-and-evaluate-with-missing-durable-inputs!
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
                exclusions (vec (:exclusions catalog))
                expected-shapes
                [[:reconcile-attributed-inputs
                  {:kind :graph-wide :pass nil :container-names []}
                  :no-attributed-inputs]
                 [:apply-axioms
                  {:kind :graph-wide :pass nil :container-names []}
                  :no-durable-axiom-inputs]]]
            (is (nil? (::anom/category result)) (pr-str result))
            (is (= 2 (count exclusions))
                "field coverage is grounded in two distinct non-vacuous rows")
            (is (= expected-shapes (mapv exclusion-shape exclusions)))
            (doseq [exclusion exclusions]
              (let [shape (exclusion-shape exclusion)]
                (is (= declared-exclusion-fields (set (keys exclusion))))
                (is (= [(:run-id run) (:question-id question)
                        (:evaluation-id evaluation) (:catalog-id catalog)]
                       (mapv exclusion [:run :question :evaluation :catalog])))
                (is (= (stable-uuid
                        (str "question-producer-exclusion/"
                             (:evaluation-id evaluation) "/" (pr-str shape)))
                       (:exclusion-id exclusion)))
                (is (= (sha256 [policy-input shape])
                       (:input-digest exclusion)))
                (is (re-matches #"[0-9a-f]{64}" (:input-digest exclusion))))))
          (finally
            (ownership/release-run! scenario)))))))
