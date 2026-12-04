(ns ai.obney.orc.ontology.ev9a-catalog-behavior-snapshot-regression-test
  "EV-9A immutability propagation for rule-failure.EvaluateCompetencyQuestion.8."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test :as provenance]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(defn run-events [ctx run-id]
  (filterv #(= run-id (:run-id %)) (h/read-all-events ctx)))

(defn rebuild-canonical-root! [ctx]
  (let [root
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard {:producer-fixture-marker :boolean})
           (orc/code "replacement root marker"
             :fn "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/producer-behavior"
             :reads [] :writes [:producer-fixture-marker])))]
    (ownership/publish! ctx root "EV-9A root behavior snapshot replacement")
    root))

(defn prepare-settled-evaluation!
  ([ctx fixture ontology-id seed scenario]
   (prepare-settled-evaluation!
    ctx fixture ontology-id seed scenario {:include-ontology? true}))
  ([ctx fixture ontology-id seed scenario {:keys [include-ontology?]}]
  (let [run-id (:run-id scenario)
        pass (first (ontology/get-source-passes ctx run-id))
        selection
        (ontology/record-container-selection!
         ctx {:command/id (ownership/stable-uuid [seed :selection])
              :pass-id (:pass-id pass)
              :selected-containers [p5/selected-container]})
        author-trace (ownership/stable-uuid [seed :author])
        acceptance-trace (ownership/stable-uuid [seed :acceptance])
        authored
        (orc/execute ctx (:author fixture)
                     {:source-pass-id (:pass-id pass) :fixture-key :first}
                     :tick-id author-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        accepted
        (orc/execute ctx (:acceptance fixture)
                     {:source-pass-id (:pass-id pass)
                      :authored-execution-trace-id author-trace
                      :ontology-id ontology-id :source (:source pass)
                      :model-spec p4/accepted-model-spec}
                     :tick-id acceptance-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        model-result
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (ownership/stable-uuid [seed :model-reconcile])
              :pass-id (:pass-id pass)
              :authored-execution-trace-id author-trace
              :acceptance-execution-trace-id acceptance-trace})
        model-output (first (ontology/get-attributed-model-outputs ctx run-id))
        extract-trace (ownership/stable-uuid [seed :extract])
        extracted
        (orc/execute ctx (:extraction fixture)
                     {:source-pass-id (:pass-id pass)
                      :container-key "alpha" :fixture-key :first-alpha-1
                      :model-spec-revision-id (:model-spec-revision model-output)
                      :model-spec p4/accepted-model-spec}
                     :tick-id extract-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :attempt])
              :pass-id (:pass-id pass) :container-key "alpha"
              :execution-trace-id extract-trace})
        attempt
        (first
         (filter #(= extract-trace (:execution-trace-id %))
                 (:extraction-attempts
                  (first (ontology/get-source-passes ctx run-id)))))
        drafts-result
        (ontology/reconcile-attributed-concept-drafts!
         ctx {:command/id (ownership/stable-uuid [seed :drafts])
              :attempt-id (:attempt-id attempt)})
        stage-result
        (cp/process-command
         (assoc ctx :ontology/public-api? true
                :command {:command/name :ontology/record-evolution-stage
                          :command/id (ownership/stable-uuid [seed :stage])
                          :command/timestamp (time/now)
                          :run-id run-id :stage :extraction}))
        evaluation-trace (ownership/stable-uuid [seed :evaluation])
        evaluated
        (orc/execute ctx (:evaluation fixture)
                     (cond->
                      {:question-text (get-in scenario [:question :question])}
                       include-ontology? (assoc :ontology-id ontology-id))
                     :tick-id evaluation-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))]
    {:selection selection :authored authored :accepted accepted
     :model-result model-result :model-output model-output
     :extracted extracted :attempt-result attempt-result :attempt attempt
     :drafts-result drafts-result :stage-result stage-result
     :evaluation-trace evaluation-trace :evaluated evaluated})))

(deftest evaluation-keeps-the-policy-input-behavior-snapshot-across-republish
  (testing "post-policy root publication cannot invalidate immutable capability input"
    (h/with-async-test-context [ctx]
      (let [seed "catalog-behavior-snapshot"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A catalog behavior snapshot" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [{:keys [selection authored accepted model-result model-output
                        extracted attempt-result attempt drafts-result
                        stage-result evaluation-trace evaluated]}
                (prepare-settled-evaluation!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                entered (CountDownLatch. 1)
                release (CountDownLatch. 1)
                calls (atom 0)
                captured-input (atom nil)
                captured-output (atom nil)
                phase (atom :setup)
                post-policy-reads (atom {:get-tick 0 :get-sheet 0
                                         :get-version 0})
                original-get-tick orc/get-tick
                original-get-sheet orc/get-sheet
                original-get-version orc/get-version
                instrumented-get-tick
                (fn [& args]
                  (when (= :post-policy @phase)
                    (swap! post-policy-reads update :get-tick inc))
                  (apply original-get-tick args))
                instrumented-get-sheet
                (fn [& args]
                  (when (= :post-policy @phase)
                    (swap! post-policy-reads update :get-sheet inc))
                  (apply original-get-sheet args))
                instrumented-get-version
                (fn [& args]
                  (when (= :post-policy @phase)
                    (swap! post-policy-reads update :get-version inc))
                  (apply original-get-version args))
                policy
                (fn [input]
                  (swap! calls inc)
                  (reset! captured-input input)
                  (reset! captured-output (provenance/canonical-catalog input))
                  (.countDown entered)
                  (.await release 30 TimeUnit/SECONDS)
                  (reset! phase :post-policy)
                  @captured-output)
                before-result
                (provenance/public-snapshot ctx run-id question-id)
                running-call
                (future
                  (with-redefs [orc/get-tick instrumented-get-tick
                                orc/get-sheet instrumented-get-sheet
                                orc/get-version instrumented-get-version]
                    (ontology/reconcile-competency-question-evaluation!
                     (assoc ctx
                            :ontology/competency-question-producer-catalog-fn
                            policy)
                     {:command/id
                      (ownership/stable-uuid [seed :evaluation-command])
                      :run-id run-id :question-id question-id
                      :execution-trace-id evaluation-trace})))
                policy-entered? (.await entered 5 TimeUnit/SECONDS)
                captured-behavior (:behavior @captured-input)
                captured-before-rebuild @captured-input
                root-events-before (run-events ctx run-id)
                root-version-before
                (:published-version (orc/get-sheet ctx (:root fixture)))
                rebuilt-root
                (try
                  (rebuild-canonical-root! ctx)
                  (catch Throwable error
                    (.countDown release)
                    (throw error)))
                root-version-after
                (:published-version (orc/get-sheet ctx (:root fixture)))
                root-events-after (run-events ctx run-id)
                _ (.countDown release)
                result (deref running-call 10000 ::evaluation-timeout)
                after-result
                (provenance/public-snapshot ctx run-id question-id)
                projected-producers
                (get-in after-result [:question :evaluations 0
                                      :producer-catalog :producers])
                candidate-count (count (:candidates @captured-output))]
            (is (nil? (::anom/category selection)) (pr-str selection))
            (is (= :success (:status authored)) (pr-str authored))
            (is (= :success (:status accepted)) (pr-str accepted))
            (is (nil? (::anom/category model-result)) (pr-str model-result))
            (is (uuid? (:model-spec-revision model-output)))
            (is (= :success (:status extracted)) (pr-str extracted))
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (uuid? (:attempt-id attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (or (nil? (::anom/category stage-result))
                    (some #(and (= :ontology/evolution-stage-completed
                                   (:event/type %))
                                (= run-id (:run-id %))
                                (= :extraction (:stage %)))
                          (h/read-all-events ctx)))
                (pr-str stage-result))
            (is (= :success (:status evaluated)) (pr-str evaluated))
            (is policy-entered?)
            (is (= 1 @calls))
            (is (= (:root fixture) rebuilt-root))
            (is (= (inc root-version-before) root-version-after))
            (is (= root-events-before root-events-after)
                "root publication changes no run-owned settlement coordinate")
            (is (= captured-behavior
                   (select-keys (first (:candidates @captured-output))
                                [:behavior-id :behavior-version])))
            (is (= captured-before-rebuild @captured-input)
                "the captured closed capability input remains immutable")
            (is (= [nil true 1]
                   [(::anom/category result)
                    (every? #(= captured-behavior
                                (select-keys % [:behavior-id :behavior-version]))
                            projected-producers)
                    (count (get-in after-result [:question :evaluations]))])
                (str "evaluation must freeze the captured behavior despite current root "
                     root-version-after "; before="
                     (count (get-in before-result [:question :evaluations]))))
            (is (= {:get-tick 0
                    :get-sheet candidate-count
                    :get-version candidate-count}
                   @post-policy-reads)
                "validation may verify each captured published candidate but must not re-read mutable ORC root state after policy returns"))
          (finally
            (ownership/release-run! scenario)))))))
