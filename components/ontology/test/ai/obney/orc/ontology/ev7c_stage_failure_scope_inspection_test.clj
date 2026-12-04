(ns ai.obney.orc.ontology.ev7c-stage-failure-scope-inspection-test
  "Inspection regression: an optional failure outside extraction must not
   masquerade as an extraction-stage failure."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn prepare-survey-failure
  [{:keys [inputs] :as ctx}]
  {:source-pass-id
   (:pass-id (first (ontology/get-source-passes ctx (:evolution-run-id inputs))))
   :evolution-stage :survey})

(defn- ev7b [sym]
  (ns-resolve
   'ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test sym))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-optional-survey-failure-root! [ctx]
  (let [child-id ((ev7b 'publish-pre-attempt-failure!) ctx)
        root-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map
                      [:limits [:vector
                                [:map
                                 [:dimension :keyword]
                                 [:amount :int]
                                 [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map
              [:name :string]
              [:signals [:vector
                         [:map
                          [:signal :keyword]
                          [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :source-pass-id :uuid
             :evolution-stage :keyword})
           (orc/sequence "optional survey failure"
             (orc/code "prepare survey evidence"
               :fn "ai.obney.orc.ontology.ev7c-stage-failure-scope-inspection-test/prepare-survey-failure"
               :reads [:evolution-run-id]
               :writes [:source-pass-id :evolution-stage])
             (orc/delegate "fail survey child"
               :target-sheet-id child-id
               :reads [:source-pass-id :evolution-stage]
               :writes []
               :timeout-ms 5000))))]
    (publish! ctx root-id "EV-7C inspection optional-survey failure root")
    root-id))

(deftest optional-non-extraction-failure-does-not-block-extraction-completion
  (testing "extraction_has_stage_failure is scoped to the extraction stage"
    (h/with-async-test-context [ctx]
      (let [{successful-child-id :child-id} ((ev7b 'publish-root!) ctx)
            _ (publish-optional-survey-failure-root! ctx)
            ontology-id ((ev7b 'create-ontology!) ctx)
            run-id (random-uuid)
            base-request ((ev7b 'request) ontology-id run-id)
            request (update base-request :mandatory-stages disj :survey)
            root (ontology/run-evolution! ctx request)
            pass-id (:pass-id (first (ontology/get-source-passes ctx run-id)))
            _ (h/settle-until!
               #(contains? (:degraded-stages (ontology/get-evolver-run ctx run-id))
                           :survey)
               :timeout-ms 5000)
            selection ((ev7b 'select!) ctx pass-id)
            child (orc/execute ctx successful-child-id
                               {:source-pass-id pass-id
                                :container-key "people"}
                               :parent-tick-id (:trace-id root))
            completed?
            (h/settle-until!
             #(contains? (:completed-stages
                           (ontology/get-evolver-run ctx run-id))
                          :extraction)
             :timeout-ms 5000)
            run (ontology/get-evolver-run ctx run-id)]
        (is (= :failure (:status root)) (pr-str root))
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :success (:status child)) (pr-str child))
        (is (= #{:survey} (:degraded-stages run)))
        (is completed?
            (str "optional survey failure incorrectly blocked extraction: "
                 (select-keys run [:lifecycle :completed-stages
                                   :degraded-stages])))))))
