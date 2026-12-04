(ns ai.obney.orc.ontology.ev9c-close-legacy-ordinary-child-inspection-test
  "Inspection regression: an ordinary direct run child must not become
   Producer-input work merely because its seed keys resemble one role beneath
   a legacy root whose published topology declares no settlement roles. This
   protects no additional Allium obligation."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9c-close-rejects-unresolved-producer-input-intake-regression-test
             :as det205]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]
            [cognitect.anomalies :as anom]))

(defn ordinary-child [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :ordinary-result :success})

(defn- publish-ordinary-sheet! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "det205/inspection/ordinary/" seed)
           (orc/blackboard {:source-pass-id :uuid :ordinary-result :keyword})
           (orc/code "ordinary source-pass observer"
             :fn "ai.obney.orc.ontology.ev9c-close-legacy-ordinary-child-inspection-test/ordinary-child"
             :reads [:source-pass-id]
             :writes [:source-pass-id :ordinary-result])))]
    (ownership/publish! ctx sheet (str "DET205 ordinary child " seed))
    sheet))

(deftest ordinary-run-child-is-not-producer-input-work
  (let [original ontology/complete-competency-question-intervention!
        inserted? (atom false)
        journey
        (h/with-async-test-context [ctx]
          (with-redefs
            [ontology/complete-competency-question-intervention!
             (fn [call-ctx command]
               (when (compare-and-set! inserted? false true)
                 (let [sheet (publish-ordinary-sheet! call-ctx "ordinary-child")
                       run (ontology/get-evolver-run call-ctx (:run-id command))
                       pass (first (ontology/get-source-passes
                                    call-ctx (:run-id command)))]
                   (orc/execute call-ctx sheet {:source-pass-id (:pass-id pass)}
                                :tick-id (ownership/stable-uuid
                                          [(:run-id command) :ordinary-child])
                                :parent-tick-id (:execution-trace-id run))))
               (original call-ctx command))]
            (#'det205/run-journey! ctx "det205-ordinary-child" false)))]
    (is (nil? (::anom/category (:close-result journey)))
        (pr-str (:close-result journey)))
    (is (= 1 (count (:close-events journey))))))
