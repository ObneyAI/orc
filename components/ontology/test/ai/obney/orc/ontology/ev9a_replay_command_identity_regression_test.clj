(ns ai.obney.orc.ontology.ev9a-replay-command-identity-regression-test
  "EV-9A public propagation for rule-success.ReplayCompetencyQuestionEvaluation."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test :as provenance]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [taoensso.nippy :as nippy])
  (:import (java.util Arrays)
           (java.util.concurrent CountDownLatch TimeUnit)))

(def obligation "rule-success.ReplayCompetencyQuestionEvaluation")

(defn- command-result-events [ctx command-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types provenance/result-types
                  :tags #{[:competency-question-evaluation-command command-id]}})))

(defn- command-tagged-events [ctx command-id]
  (filterv #(contains? (:event/tags %)
                       [:competency-question-evaluation-command command-id])
           (h/read-all-events ctx)))

(defn- evaluation-projections [ctx run-id question-id evaluation-id]
  (let [question (ontology/get-evolution-competency-question
                  ctx run-id question-id)
        evaluation (first (filter #(= evaluation-id (:evaluation-id %))
                                  (:evaluations question)))]
    {:evaluation evaluation
     :catalog (:producer-catalog evaluation)
     :frontier (:producer-input-frontier evaluation)
     :run (ontology/get-evolver-run ctx run-id)}))

(defn- prepare-accepted-evaluation! [ctx seed]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-result
        (ontology/create-ontology!
         ctx {:command/id (ownership/stable-uuid [seed :ontology])
              :name "EV-9A replay command identity" :scope :custom})
        ontology-id (:ontology-id ontology-result)
        run-id (ownership/stable-uuid [seed :run])
        entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! ownership/run-gates assoc run-id
                 {:entered entered :release release})
        running
        (future
          (ontology/run-evolution!
           ctx {:command/id run-id :ontology-id ontology-id
                :goal "Replay one immutable competency-question evaluation"
                :sources [p5/source] :budget p5/budget
                :retrieval-profile p5/retrieval-profile
                :mandatory-stages p5/mandatory-stages
                :max-container-extraction-attempts 3}))
        held? (.await entered 5 TimeUnit/SECONDS)
        linked? (h/settle-until!
                 #(uuid? (:execution-trace-id
                          (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000)
        run (ontology/get-evolver-run ctx run-id)
        derive-start
        (first (filter #(and (= :sheet/tree-tick-started (:event/type %))
                             (= (:execution-trace-id run) (:parent-tick-id %))
                             (= (:derive fixture) (:sheet-id %)))
                       (h/read-all-events ctx)))
        derived
        (ontology/reconcile-derived-competency-questions!
         ctx {:command/id (ownership/stable-uuid [seed :derive-command])
              :run-id run-id :execution-trace-id (:tick-id derive-start)})
        question (first (ontology/get-evolution-competency-questions ctx run-id))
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
                     :parent-tick-id (:execution-trace-id run))
        accepted-model
        (orc/execute ctx (:acceptance fixture)
                     {:source-pass-id (:pass-id pass)
                      :authored-execution-trace-id author-trace
                      :ontology-id ontology-id :source (:source pass)
                      :model-spec p4/accepted-model-spec}
                     :tick-id acceptance-trace
                     :parent-tick-id (:execution-trace-id run))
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
                     :parent-tick-id (:execution-trace-id run))
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :attempt])
              :pass-id (:pass-id pass) :container-key "alpha"
              :execution-trace-id extract-trace})
        attempt
        (first (filter #(= extract-trace (:execution-trace-id %))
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
        evaluation-trace-id (ownership/stable-uuid [seed :evaluation])
        evaluated
        (orc/execute ctx (:evaluation fixture)
                     {:ontology-id ontology-id
                      :question-text (:question question)}
                     :tick-id evaluation-trace-id
                     :parent-tick-id (:execution-trace-id run))
        command-a (ownership/stable-uuid [seed :evaluation-command-a])
        params {:run-id run-id :question-id (:question-id question)
                :execution-trace-id evaluation-trace-id}
        accepted
        (ontology/reconcile-competency-question-evaluation!
         ctx (assoc params :command/id command-a))]
    {:fixture fixture :run-id run-id :running running :release release
     :question-id (:question-id question) :evaluation-trace-id evaluation-trace-id
     :command-a command-a :params params :accepted accepted
     :setup [held? linked?
             (::anom/category ontology-result) (::anom/category derived)
             (::anom/category selection) (:status authored)
             (:status accepted-model) (::anom/category model-result)
             (:status extracted) (::anom/category attempt-result)
             (uuid? (:attempt-id attempt)) (::anom/category drafts-result)
             (or (nil? (::anom/category stage-result))
                 (some #(and (= :ontology/evolution-stage-completed
                                (:event/type %))
                             (= run-id (:run-id %))
                             (= :extraction (:stage %)))
                       (h/read-all-events ctx)))
             (:status evaluated)
             (::anom/category accepted)]}))

(deftest replay-identity-excludes-command-id-and-rereads-no-capabilities
  (testing "a distinct Grain command replays the immutable evaluation coordinate"
    (h/with-async-test-context [ctx]
      (let [seed "replay-command-identity"
            scenario (prepare-accepted-evaluation! ctx seed)]
        (try
          (let [{:keys [run-id question-id command-a params accepted]} scenario
                command-b (ownership/stable-uuid [seed :evaluation-command-b])
                events-before (provenance/result-events ctx run-id)
                projections-before
                (evaluation-projections ctx run-id question-id
                                        (:evaluation-id accepted))
                policy-coordinate
                ((juxt :question-producer-policy-id
                       :question-producer-policy-version)
                 (:run projections-before))
                snapshot-before
                {:result accepted
                 :evaluation (:evaluation projections-before)
                 :catalog (:catalog projections-before)
                 :frontier (:frontier projections-before)
                 :run (:run projections-before)
                 :events events-before}
                bytes-before (nippy/freeze events-before)
                ledger-calls (atom 0)
                policy-calls (atom 0)
                any-tagged-before (command-tagged-events ctx command-b)
                tagged-before (command-result-events ctx command-b)
                replay
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx
                        :ontology/producer-input-ledger-semantic-hash-fn
                        (fn [_]
                          (swap! ledger-calls inc)
                          (throw (ex-info "replay must not hash the ledger" {})))
                        :ontology/competency-question-producer-catalog-fn
                        (fn [_]
                          (swap! policy-calls inc)
                          (throw (ex-info "replay must not invoke catalog policy" {}))))
                 (assoc params :command/id command-b))
                events-after (provenance/result-events ctx run-id)
                projections-after
                (evaluation-projections ctx run-id question-id
                                        (:evaluation-id accepted))
                run-catalogs-before
                (:question-producer-catalogs (:run projections-before))
                run-catalogs-after
                (:question-producer-catalogs (:run projections-after))
                snapshot-after
                {:result replay
                 :evaluation (:evaluation projections-after)
                 :catalog (:catalog projections-after)
                 :frontier (:frontier projections-after)
                 :run (:run projections-after)
                 :events events-after}
                any-tagged-after (command-tagged-events ctx command-b)
                command-entry
                (get (cp/global-command-registry)
                     :ontology/reconcile-competency-question-evaluation)]
            (is (= {:obligation obligation
                    :setup [true true nil nil nil :success :success nil
                            :success nil true nil true :success nil]
                    :distinct-command? true
                    :registered-handler? true
                    :authorized? true
                    :command-b-any-events-before []
                    :command-b-result-events-before []
                    :replay-equals-accepted? true
                    :snapshot-unchanged? true
                    :policy-coordinate-nonblank? true
                    :run-catalogs-nonvacuous? true
                    :all-run-catalogs-policy-pinned? true
                    :result-event-bytes-unchanged? true
                    :command-b-any-events-after []
                    :command-b-result-events-after []
                    :ledger-calls 0 :policy-calls 0}
                   {:obligation obligation
                    :setup (:setup scenario)
                    :distinct-command? (not= command-a command-b)
                    :registered-handler? (map? command-entry)
                    :authorized? (boolean ((:authorized? command-entry) ctx))
                    :command-b-any-events-before any-tagged-before
                    :command-b-result-events-before tagged-before
                    :replay-equals-accepted? (= accepted replay)
                    :snapshot-unchanged? (= snapshot-before snapshot-after)
                    :policy-coordinate-nonblank?
                    (every? #(and (string? %) (not-empty %)) policy-coordinate)
                    :run-catalogs-nonvacuous?
                    (boolean
                     (and (seq run-catalogs-before) (seq run-catalogs-after)))
                    :all-run-catalogs-policy-pinned?
                    (every? #(= policy-coordinate
                                [(:policy-id %) (:policy-version %)])
                            (concat run-catalogs-before run-catalogs-after))
                    :result-event-bytes-unchanged?
                    (Arrays/equals ^bytes bytes-before
                                   ^bytes (nippy/freeze events-after))
                    :command-b-any-events-after any-tagged-after
                    :command-b-result-events-after
                    (command-result-events ctx command-b)
                    :ledger-calls @ledger-calls :policy-calls @policy-calls})))
          (finally
            (.countDown ^CountDownLatch (:release scenario))
            (deref (:running scenario) 10000 ::run-timeout)
            (swap! ownership/run-gates dissoc (:run-id scenario))))))))
