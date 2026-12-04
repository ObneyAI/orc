(ns ai.obney.orc.ontology.ev9b-intervention-complete-rejects-question-system-failure-regression-test
  "EV-9B public tracer: any failure in a Question-owned Intervention focal subtree
   blocks completion, while an unrelated same-run failure does not.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CompleteCompetencyQuestionIntervention.6

(def completion-snapshot-types
  #{:ontology/competency-question-intervention-started
    :ontology/competency-question-intervention-completed
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-evaluated
    :ontology/execution-failure-recorded
    :ontology/accepted-draft-contribution-recorded
    :ontology/concept-draft-recorded
    :ontology/container-extraction-attempt-recorded
    :sheet/tree-tick-started
    :sheet/tree-tick-completed
    :sheet/tick-cancelled})

(defn finish-focal-work [_]
  {:focal-result :success})

(defn fail-focal-work [_]
  (throw (ex-info "EV-9B deterministic Question-owned focal failure"
                  {:kind :question-intervention})))

(defn fail-unrelated-work [_]
  (throw (ex-info "EV-9B deterministic unrelated same-run failure"
                  {:kind :unrelated-sibling})))

(defn- intervention-for-trace [question trace-id]
  (some #(when (= trace-id (:execution-trace %)) %) (:interventions question)))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- events-of [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- event-ids [events]
  (set (keep :event/id events)))

(defn- new-events [before after]
  (let [before-ids (event-ids before)]
    (filterv #(not (contains? before-ids (:event/id %))) after)))

(defn- node-failure-event [events trace-id]
  (first
   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                 (= trace-id (:tick-id %))
                 (= :failure (:status %)))
           events)))

(defn- completion-events [events intervention-id]
  (filterv
   #(and (= :ontology/competency-question-intervention-completed
            (:event/type %))
         (= intervention-id (:intervention-id %)))
   events))

(defn- publish-focal! [ctx seed failure?]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9b/intervention/question-failure/" seed)
           (orc/blackboard
            {:evolution-run-id :uuid
             :question-id :uuid
             :producer-id :uuid
             :source-pass-id :uuid
             :evolution-stage :keyword
             :budget-reservation-id :uuid
             :intervention-id :uuid
             :intervention-started :boolean
             :focal-result :keyword})
           (orc/sequence "start then run exact focal work"
             (orc/code "reserve and start intervention"
               :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
               :reads [:evolution-run-id :question-id :producer-id]
               :writes [:budget-reservation-id :intervention-id
                        :intervention-started])
             (orc/code "run focal work"
               :fn (if failure?
                     "ai.obney.orc.ontology.ev9b-intervention-complete-rejects-question-system-failure-regression-test/fail-focal-work"
                     "ai.obney.orc.ontology.ev9b-intervention-complete-rejects-question-system-failure-regression-test/finish-focal-work")
               :reads (if failure?
                        [:source-pass-id :evolution-stage :intervention-started]
                        [:intervention-started])
               :writes [:focal-result]))))]
    (ownership/publish!
     ctx sheet (str "EV-9B Question-wide failure focal " seed))
    sheet))

(defn- publish-unrelated-failure! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9b/intervention/unrelated-failure/" seed)
           (orc/blackboard {:source-pass-id :uuid
                            :evolution-stage :keyword})
           (orc/code "fail outside every Question focal"
             :fn "ai.obney.orc.ontology.ev9b-intervention-complete-rejects-question-system-failure-regression-test/fail-unrelated-work"
             :reads [:source-pass-id :evolution-stage]
             :writes [])))]
    (ownership/publish!
     ctx sheet "EV-9B unrelated same-run failure sibling")
    sheet))

(deftest question-owned-sibling-system-failure-blocks-completion
  (testing "the guard spans every Intervention focal owned by the Question"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-intervention-question-wide-system-failure"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B Question-wide system-failure guard"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 2
                     :enforcement :enforced})
            scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (let [_baseline
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                pass-id (:pass-id (first (ontology/get-source-passes ctx run-id)))
                question-baseline
                (ontology/get-evolution-competency-question ctx run-id question-id)
                producers
                (vec (take 2 (get-in (peek (:evaluations question-baseline))
                                     [:producer-catalog :producers])))
                [producer-a producer-b] producers
                focal-a-sheet (publish-focal! ctx (str seed "/a") false)
                focal-b-sheet (publish-focal! ctx (str seed "/b") true)
                unrelated-sheet (publish-unrelated-failure! ctx seed)
                focal-a-trace (ownership/stable-uuid [seed :focal-a])
                focal-b-trace (ownership/stable-uuid [seed :focal-b])
                unrelated-trace (ownership/stable-uuid [seed :unrelated])
                focal-a
                (orc/execute
                 ctx focal-a-sheet
                 {:evolution-run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer-a)
                  :source-pass-id pass-id
                  :evolution-stage :survey}
                 :tick-id focal-a-trace
                 :parent-tick-id run-trace-id)
                _ (tp/stop
                   (get-in ctx [:processors
                                :ontology/reconcile-terminal-container-child]))
                focal-b
                (orc/execute
                 ctx focal-b-sheet
                 {:evolution-run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer-b)
                  :source-pass-id pass-id
                  :evolution-stage :survey}
                 :tick-id focal-b-trace
                 :parent-tick-id run-trace-id)
                unrelated
                (orc/execute
                 ctx unrelated-sheet
                 {:source-pass-id pass-id
                  :evolution-stage :survey}
                 :tick-id unrelated-trace
                 :parent-tick-id run-trace-id)
                events-after-failed-ticks (vec (h/read-all-events ctx))
                focal-b-node
                (node-failure-event events-after-failed-ticks focal-b-trace)
                unrelated-node
                (node-failure-event events-after-failed-ticks unrelated-trace)
                unrelated-recorded
                (ontology/record-pre-attempt-execution-failure!
                 ctx {:command/id (ownership/stable-uuid [seed :unrelated-failure])
                      :pass-id pass-id
                      :stage :survey
                      :execution-trace-id unrelated-trace
                      :failed-node-id (:node-id unrelated-node)})
                evaluation-trace (ownership/stable-uuid [seed :evaluation-a])
                evaluation-result
                (orc/execute
                 ctx (:evaluation fixture)
                 {:ontology-id ontology-id
                  :question-text (:question question-baseline)}
                 :tick-id evaluation-trace
                 :parent-tick-id focal-a-trace)
                reconciled
                (ontology/reconcile-competency-question-evaluation!
                 ctx {:command/id (ownership/stable-uuid [seed :evaluation-command])
                      :run-id run-id
                      :question-id question-id
                      :execution-trace-id evaluation-trace})
                question-before-attempt
                (ontology/get-evolution-competency-question ctx run-id question-id)
                intervention-a (intervention-for-trace question-before-attempt
                                                       focal-a-trace)
                intervention-b (intervention-for-trace question-before-attempt
                                                       focal-b-trace)
                reservations-before (ontology/get-budget-reservations ctx run-id)
                contributions-before
                (ontology/get-accepted-draft-contributions ctx run-id)
                ticks-before
                (mapv #(orc/get-tick ctx %)
                      [focal-a-trace focal-b-trace unrelated-trace evaluation-trace])
                events-before-attempt (vec (h/read-all-events ctx))
                append-calls (atom 0)
                clock-calls (atom 0)
                b-failure-result (atom nil)
                fence-before (atom nil)
                fence-after (atom nil)
                stale-command-id (ownership/stable-uuid [seed :stale-complete])
                stale
                (ontology/complete-competency-question-intervention!
                 (assoc ctx
                        :ontology/intervention-completion-now
                        (fn []
                          (swap! clock-calls inc)
                          (java.time.Instant/parse "2041-12-13T14:15:16Z"))
                        :ontology/before-intervention-completion-append!
                        (fn []
                          (swap! append-calls inc)
                          (reset! fence-before (vec (h/read-all-events ctx)))
                          (reset!
                           b-failure-result
                           (ontology/record-pre-attempt-execution-failure!
                            ctx {:command/id
                                 (ownership/stable-uuid [seed :b-failure])
                                 :pass-id pass-id
                                 :stage :survey
                                 :execution-trace-id focal-b-trace
                                 :failed-node-id (:node-id focal-b-node)}))
                          (reset! fence-after (vec (h/read-all-events ctx)))))
                 {:command/id stale-command-id
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention-a)
                  :execution-trace-id focal-a-trace})
                fresh-clock-calls (atom 0)
                fresh-append-calls (atom 0)
                fresh-command-id (ownership/stable-uuid [seed :fresh-complete])
                fresh
                (ontology/complete-competency-question-intervention!
                 (assoc ctx
                        :ontology/intervention-completion-now
                        (fn []
                          (swap! fresh-clock-calls inc)
                          (java.time.Instant/parse "2042-01-02T03:04:05Z"))
                        :ontology/before-intervention-completion-append!
                        #(swap! fresh-append-calls inc))
                 {:command/id fresh-command-id
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention-a)
                  :execution-trace-id focal-a-trace})
                question-after
                (ontology/get-evolution-competency-question ctx run-id question-id)
                events-after (vec (h/read-all-events ctx))
                fence-delta (new-events @fence-before @fence-after)
                snapshot-delta
                (filterv #(contains? completion-snapshot-types (:event/type %))
                         fence-delta)
                failure-events
                (filterv #(and (= :ontology/execution-failure-recorded
                                   (:event/type %))
                               (= run-id (:run-id %)))
                         events-after)
                completion-facts
                (completion-events events-after (:intervention-id intervention-a))
                starts
                (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                               (contains? #{focal-a-trace focal-b-trace
                                            unrelated-trace evaluation-trace}
                                          (:tick-id %)))
                         events-after)
                focal-terminals
                (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                               (contains? #{focal-a-trace focal-b-trace}
                                          (:tick-id %))
                               (not= :running (:root-status %)))
                         events-after)
                evaluation-facts
                (filterv #(and (= :ontology/competency-question-evaluated
                                   (:event/type %))
                               (= run-id (:run-id %))
                               (= question-id (:question-id %))
                               (= evaluation-trace (:execution-trace-id %)))
                         events-after)
                producer-occurrences
                (filterv
                 #(contains? (set (map :producer-id producers)) (:producer-id %))
                 (concat
                  (:producers question-after)
                  (mapcat :producers (:producer-catalogs question-after))
                  (mapcat
                   (fn [evaluation]
                     (concat (:producers evaluation)
                             (get-in evaluation [:producer-catalog :producers])))
                   (:evaluations question-after))))]
            (is (= 2 (count producers)) "the journey owns two exact Producers")
            (is (= 2 (count (set (map :producer-id producers)))))
            (is (= :success (:status focal-a)) (pr-str focal-a))
            (is (= :failure (:status focal-b)) (pr-str focal-b))
            (is (= :failure (:status unrelated)) (pr-str unrelated))
            (is (uuid? (:node-id focal-b-node)) (pr-str focal-b-node))
            (is (uuid? (:node-id unrelated-node)) (pr-str unrelated-node))
            (is (nil? (::anom/category unrelated-recorded))
                (pr-str unrelated-recorded))
            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (= 2 (count (:interventions question-before-attempt))))
            (is (= #{focal-a-trace focal-b-trace}
                   (set (map :execution-trace
                             (:interventions question-before-attempt)))))
            (is (= :claimed (:status (producer-for question-before-attempt
                                                   (:producer-id producer-a)))))
            (is (= :claimed (:status (producer-for question-before-attempt
                                                   (:producer-id producer-b)))))

            (is (= ::anom/conflict (::anom/category stale)) (pr-str stale))
            (is (= "CAS failed" (::anom/message stale)) (pr-str stale))
            (is (= 1 @clock-calls)
                "the unrelated failure leaves A eligible through time allocation")
            (is (= 1 @append-calls)
                "the unrelated failure leaves A eligible through the append fence")
            (is (nil? (::anom/category @b-failure-result))
                (pr-str @b-failure-result))
            (is (= 1 (count snapshot-delta)) (pr-str snapshot-delta))
            (is (= :ontology/execution-failure-recorded
                   (:event/type (first snapshot-delta))))
            (is (= focal-b-trace
                   (:execution-trace-id (first snapshot-delta))))
            (is (every?
                 #(contains? #{:ontology/execution-failure-recorded
                               :ontology/evolution-stage-failed
                               :ontology/optional-stage-degraded
                               :ontology/evolution-root-failure-requested
                               :grain/tx}
                             (:event/type %))
                 fence-delta)
                (str "only B's failure and its legitimate command envelope may land: "
                     (pr-str (mapv :event/type fence-delta))))

            (is (= ::anom/conflict (::anom/category fresh)) (pr-str fresh))
            (is (re-find #"question-system-failure"
                         (or (::anom/message fresh) ""))
                (pr-str fresh))
            (is (zero? @fresh-clock-calls))
            (is (zero? @fresh-append-calls))
            (is (empty? completion-facts))
            (is (not-any? #(or (contains? (:event/tags %) [:command stale-command-id])
                               (contains? (:event/tags %) [:command fresh-command-id]))
                          events-after)
                "neither rejected Complete command leaves a retry-tagged fact")

            (is (= 4 (count starts)) (pr-str starts))
            (is (= #{[focal-a-trace run-trace-id]
                     [focal-b-trace run-trace-id]
                     [unrelated-trace run-trace-id]
                     [evaluation-trace focal-a-trace]}
                   (set (map (juxt :tick-id :parent-tick-id) starts))))
            (is (= #{[focal-a-trace :success]
                     [focal-b-trace :failure]}
                   (set (map (juxt :tick-id :root-status) focal-terminals))))
            (is (= 1 (count evaluation-facts)) (pr-str evaluation-facts))
            (is (pos? (compare (:event/id (first evaluation-facts))
                               (:event/id
                                (first
                                 (filter #(= focal-a-trace (:tick-id %))
                                         focal-terminals)))))
                "A's unique Evaluation fact follows A's terminal-success fact")
            (is (= #{unrelated-trace focal-b-trace}
                   (set (map :execution-trace-id failure-events))))
            (is (= 2 (count failure-events)) (pr-str failure-events))

            (is (= question-before-attempt question-after)
                "failure rejection cannot rewrite the full Question aggregate")
            (is (seq producer-occurrences))
            (is (every? #(= :claimed (:status %)) producer-occurrences)
                "both Producers remain claimed in every public navigation")
            (is (every? #(nil? (:completed-at %))
                        (:interventions question-after)))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before
                   (ontology/get-accepted-draft-contributions ctx run-id)))
            (is (= ticks-before
                   (mapv #(orc/get-tick ctx %)
                         [focal-a-trace focal-b-trace unrelated-trace
                          evaluation-trace])))
            (is (= events-before-attempt @fence-before)
                "Complete's pre-read and append fence observe no hidden mutation")
            (is (= #{focal-b-trace}
                   (set/difference
                    (set (map :execution-trace-id failure-events))
                    #{unrelated-trace}))))
          (finally
            (ownership/release-run! scenario)))))))
