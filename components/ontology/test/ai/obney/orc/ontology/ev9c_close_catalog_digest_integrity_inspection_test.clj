(ns ai.obney.orc.ontology.ev9c-close-catalog-digest-integrity-inspection-test
  (:require [ai.obney.orc.ontology.core.commands]
            [clojure.test :refer [deftest is testing]])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

(defn- sha256 [value]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes (pr-str value) StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) digest))))

(defn- producer
  [producer-id kind scope input-references]
  {:producer-id producer-id
   :run :run-1
   :question :question-1
   :evaluation :evaluation-1
   :catalog :catalog-1
   :evidence-gap "gap"
   :producer-kind kind
   :behavior-id "behavior-1"
   :behavior-version "1"
   :scope scope
   :input-references input-references
   :input-digest (sha256 [kind scope input-references])
   :semantic-recipe-version "semantic-recipe-v1"
   :semantic-recipe-digest (sha256 ["semantic-recipe-v1" kind scope])
   :status :completed})

(defn- result-candidate
  [producer]
  (assoc {:producer-kind (:producer-kind producer)
          :scope (:scope producer)
          :input-references (:input-references producer)
          :behavior-id (:behavior-id producer)
          :behavior-version (:behavior-version producer)}
         :input-digest (:input-digest producer)
         :semantic-recipe-version (:semantic-recipe-version producer)
         :semantic-recipe-digest (:semantic-recipe-digest producer)))

(defn- producer-fact [producer]
  (merge {:event/type :ontology/competency-question-producer-recorded}
         {:producer-id (:producer-id producer)
          :run-id (:run producer)
          :question-id (:question producer)
          :evaluation-id (:evaluation producer)
          :catalog-id (:catalog producer)
          :evidence-gap (:evidence-gap producer)
          :producer-kind (:producer-kind producer)
          :behavior-id (:behavior-id producer)
          :behavior-version (:behavior-version producer)
          :scope (:scope producer)
          :input-references (:input-references producer)
          :input-digest (:input-digest producer)
          :semantic-recipe-version (:semantic-recipe-version producer)
          :semantic-recipe-digest (:semantic-recipe-digest producer)
          :status :available}))

(defn- frozen-snapshot []
  (let [producer-a
        (producer :producer-a :remodel-and-extract
                  {:kind :source-pass :pass :pass-1 :container-names ["a"]}
                  ["source-pass/pass-1" "container/pass-1/a"])
        producer-b
        (producer :producer-b :extract-under-revision
                  {:kind :container-set :pass :pass-1 :container-names ["a"]}
                  ["source-pass/pass-1" "container/pass-1/a"
                   "model-spec-revision/revision-1"])
        producers [producer-a producer-b]
        frontier {:frontier-id :frontier-1
                  :frontier-digest "frontier-digest"
                  :eligible-groups []
                  :ineligible-occurrences []
                  :frozen-at "2026-01-01T00:00:00Z"}
        result-digest
        (sha256 {:candidates (mapv result-candidate producers)
                 :exclusions []})
        catalog {:catalog-id :catalog-1
                 :run :run-1
                 :question :question-1
                 :evaluation :evaluation-1
                 :input-frontier-id :frontier-1
                 :policy-id "catalog-policy"
                 :policy-version "1"
                 :input-digest "catalog-input-digest"
                 :result-digest result-digest
                 :created-at "2026-01-01T00:00:00Z"
                 :input-frontier frontier
                 :producers producers
                 :exclusions []}
        evaluation {:evaluation-id :evaluation-1
                    :verdict :unknown
                    :evidence-gap "gap"
                    :execution-trace :evaluation-trace-1
                    :evaluated-at "2026-01-01T00:00:00Z"
                    :producer-input-frontier frontier
                    :producer-catalog catalog
                    :producers producers
                    :producer-exclusions []}
        question {:question-id :question-1
                  :run :run-1
                  :producer-catalogs [catalog]}
        facts
        [{:event/type :ontology/competency-question-evaluated
          :evaluation-id :evaluation-1
          :run-id :run-1
          :question-id :question-1
          :verdict :unknown
          :evidence-gap "gap"
          :execution-trace-id :evaluation-trace-1
          :evaluated-at "2026-01-01T00:00:00Z"}
         {:event/type :ontology/producer-input-frontier-recorded
          :frontier-id :frontier-1
          :run-id :run-1
          :question-id :question-1
          :evaluation-trace-id :evaluation-trace-1
          :eligible-groups []
          :ineligible-occurrences []
          :frontier-digest "frontier-digest"
          :frozen-at "2026-01-01T00:00:00Z"}
         {:event/type :ontology/competency-question-producer-catalog-recorded
          :catalog-id :catalog-1
          :run-id :run-1
          :question-id :question-1
          :evaluation-id :evaluation-1
          :input-frontier-id :frontier-1
          :policy-id "catalog-policy"
          :policy-version "1"
          :input-digest "catalog-input-digest"
          :result-digest result-digest
          :created-at "2026-01-01T00:00:00Z"}
         (producer-fact producer-a)
         (producer-fact producer-b)]]
    {:facts facts :question question :evaluation evaluation}))

(deftest automatic-close-validates-the-frozen-catalog-result-digest
  (testing "raw and projected agreement cannot conceal a consistently truncated catalog"
    (let [{:keys [facts question evaluation]} (frozen-snapshot)
          exact-catalog?
          (var-get
           (ns-resolve 'ai.obney.orc.ontology.core.commands
                       'exact-latest-producer-catalog?))
          retained-producer (first (:producers evaluation))
          truncated-catalog
          (assoc (:producer-catalog evaluation)
                 :producers [retained-producer])
          truncated-evaluation
          (assoc evaluation
                 :producer-catalog truncated-catalog
                 :producers [retained-producer])
          truncated-question
          (assoc question :producer-catalogs [truncated-catalog])
          truncated-facts
          (filterv #(not= :producer-b (:producer-id %)) facts)]
      (is (true? (exact-catalog? facts question evaluation))
          "the complete immutable snapshot satisfies every exact catalog check")
      (is (false? (exact-catalog? truncated-facts
                                  truncated-question
                                  truncated-evaluation))
          "the original result digest detects omission even when raw and projected Producers agree"))))
