(ns ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
  "DET-E2E-196 compile-surface RED for automatic Competency question close.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
             :as start]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligations propagated by this first automatic-close vertical tracer:
;; - entity-optional.CompetencyQuestion.answerable_by_landed_graph
;; - rule-success.CloseUnanswerableQuestion
;;
;; Cycle zero is intentionally only a compile-time public-surface RED. It earns
;; no behavioral credit until this unchanged journey reaches assertion-level RED.

(def automatic-close-event
  :ontology/competency-question-unanswerable-recorded)

(def automatic-close-command-keys
  #{:command/id :run-id :question-id :intervention-id})

(def automatic-close-result-keys
  #{:run-id :question-id :intervention-id :resulting-evaluation-id
    :answerable-by-landed-graph :events})

(def automatic-close-event-body-keys
  #{:run-id :ontology-id :question-id :intervention-id
    :resulting-evaluation-id :answerable-by-landed-graph})

(def expected-v1-producer-rows
  [[:remodel-and-extract :source-pass]
   [:extract-under-revision :container-set]
   [:reconcile-attributed-inputs :graph-wide]
   [:apply-axioms :graph-wide]])

(defn finish-automatic-close-focal-work [_]
  {:focal-result :success})

(defn- producer-key [producer]
  [(:producer-kind producer) (:scope producer)])

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- intervention-by-trace [question trace-id]
  (one-matching #(= trace-id (:execution-trace %))
                (:interventions question)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- evaluate-and-reconcile!
  [ctx sheet ontology-id run-id question-id question-text
   focal-trace-id seed ordinal]
  (let [trace-id (ownership/stable-uuid
                  [seed :resulting-evaluation ordinal :trace])
        execution
        (orc/execute
         ctx sheet
         {:ontology-id ontology-id :question-text question-text}
         :tick-id trace-id
         :parent-tick-id focal-trace-id)
        reconciled
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id
              (ownership/stable-uuid
               [seed :resulting-evaluation ordinal :command])
              :run-id run-id
              :question-id question-id
              :execution-trace-id trace-id})]
    {:trace-id trace-id
     :execution execution
     :reconciled reconciled}))

(deftest exhausted-latest-resulting-evaluation-closes-open-question
  (testing "one no-growth/no-improvement focal closes only its exhausted latest Question"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-automatic-close-success"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C automatic Question close"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 4
                     :enforcement :enforced})
            scenario
            (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (let [_baseline
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                baseline-question
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                question-text (:question baseline-question)
                baseline-evaluation (peek (:evaluations baseline-question))
                baseline-producers
                (vec (get-in baseline-evaluation
                             [:producer-catalog :producers]))
                baseline-producer-rows
                (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                      baseline-producers)
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9c/automatic-close/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish automatic-close focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "finish focal work without graph growth"
                       :fn "ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test/finish-automatic-close-focal-work"
                       :reads [:intervention-started]
                       :writes [:focal-result]))))
                _ (ownership/publish!
                   ctx focal-sheet "EV-9C automatic-close focal fixture")
                focal-trace-ids
                (mapv #(ownership/stable-uuid [seed :focal %])
                      (range (count baseline-producers)))
                focal-results
                (mapv
                 (fn [producer trace-id]
                   (orc/execute
                    ctx focal-sheet
                    {:evolution-run-id run-id
                     :question-id question-id
                     :producer-id (:producer-id producer)}
                    :tick-id trace-id
                    :parent-tick-id run-trace-id))
                 baseline-producers focal-trace-ids)
                question-after-starts
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                interventions
                (mapv #(intervention-by-trace question-after-starts %)
                      focal-trace-ids)
                evaluation-results
                (mapv
                 (fn [ordinal focal-trace-id]
                   (evaluate-and-reconcile!
                    ctx (:evaluation fixture) ontology-id run-id question-id
                    question-text focal-trace-id seed ordinal))
                 (range (count focal-trace-ids)) focal-trace-ids)
                question-before-completions
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                resulting-evaluations
                (mapv
                 (fn [{:keys [trace-id]}]
                   (one-matching #(= trace-id (:execution-trace %))
                                 (:evaluations question-before-completions)))
                 evaluation-results)
                resulting-evaluation-ids
                (mapv :evaluation-id resulting-evaluations)
                completion-results
                (mapv
                 (fn [ordinal intervention focal-trace-id]
                   (ontology/complete-competency-question-intervention!
                    (assoc ctx :ontology/intervention-completion-now
                           (constantly
                            (java.time.Instant/parse
                             (format "2041-05-%02dT07:08:09Z" (+ 10 ordinal)))))
                    {:command/id (ownership/stable-uuid
                                  [seed :complete ordinal])
                     :run-id run-id
                     :question-id question-id
                     :intervention-id (:intervention-id intervention)
                     :execution-trace-id focal-trace-id}))
                 (range (count interventions)) interventions focal-trace-ids)
                question-before-close
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                latest-evaluation (peek (:evaluations question-before-close))
                close-intervention-id (:intervention-id (peek interventions))
                close-intervention
                (one-matching
                 #(= close-intervention-id (:intervention-id %))
                 (:interventions question-before-close))
                close-command
                {:command/id (ownership/stable-uuid [seed :automatic-close])
                 :run-id run-id
                 :question-id question-id
                 :intervention-id close-intervention-id}
                intake-failures-before-close
                (ontology/get-producer-input-intake-failures ctx run-id)
                run-before-close (ontology/get-evolver-run ctx run-id)
                reservations-before-close
                (ontology/get-budget-reservations ctx run-id)
                focal-ticks-before-close
                (mapv #(orc/get-tick ctx %) focal-trace-ids)
                events-before-close (h/read-all-events ctx)
                prior-event-ids (set (map :event/id events-before-close))

                ;; Compile-time cycle-zero RED: this direct public call is the
                ;; intended surface. Do not replace it with dynamic resolution,
                ;; a fallback, placeholder, sentinel, or production code here.
                close-result
                (ontology/close-unanswerable-competency-question!
                 ctx close-command)
                _ (h/settle-until!
                   #(false?
                     (:answerable-by-landed-graph
                      (ontology/get-evolution-competency-question
                       ctx run-id question-id)))
                   :timeout-ms 5000)
                events-after-close (h/read-all-events ctx)
                retained-prior-events
                (filterv #(contains? prior-event-ids (:event/id %))
                         events-after-close)
                appended-events
                (filterv #(not (contains? prior-event-ids (:event/id %)))
                         events-after-close)
                close-events
                (filterv #(= automatic-close-event (:event/type %))
                         events-after-close)
                close-event (exactly-one close-events)
                close-transaction
                (one-matching #(= :grain/tx (:event/type %)) appended-events)
                returned-close-event (exactly-one (:events close-result))
                question-after-close
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                replayed-question
                (replay-question events-after-close run-id question-id)
                run-after-close (ontology/get-evolver-run ctx run-id)
                run-question-after-close
                (one-matching #(= question-id (:question-id %))
                              (:questions run-after-close))
                completion-events
                (filterv
                 #(= :ontology/competency-question-intervention-completed
                     (:event/type %))
                 events-before-close)
                completion-events-by-intervention
                (mapv
                 (fn [intervention]
                   (one-matching
                    #(= (:intervention-id intervention)
                        (:intervention-id %))
                    completion-events))
                 interventions)
                close-completion-event
                (peek completion-events-by-intervention)
                execution-failures
                (filterv #(and (= :ontology/execution-failure-recorded
                                  (:event/type %))
                               (= run-id (:run-id %)))
                         events-before-close)
                latest-producers
                (vec (get-in latest-evaluation
                             [:producer-catalog :producers]))
                latest-producer-ids (set (map :producer-id latest-producers))
                latest-producer-events
                (mapv
                 (fn [producer]
                   (one-matching
                    #(and (= :ontology/competency-question-producer-recorded
                              (:event/type %))
                          (= (:producer-id producer) (:producer-id %)))
                    events-before-close))
                 latest-producers)
                baseline-by-key
                (into {} (map (juxt producer-key identity))
                      baseline-producers)]
            ;; The close precondition is reached through real public commands,
            ;; published ORC executions, Grain events, and projections.
            (is (= expected-v1-producer-rows baseline-producer-rows)
                "the fixture must exercise the exact ordered nonempty v1 Producer set")
            (is (= 4 (count (set (map :producer-id baseline-producers))))
                "the four v1 recipes must have four distinct Producer identities")
            (is (= 4 (count (set focal-trace-ids)))
                "each public Start path owns one distinct focal trace")
            (is (every? #(= :success (:status %)) focal-results)
                (pr-str focal-results))
            (is (= 4 (count (set (map :intervention-id interventions))))
                (pr-str interventions))
            (is (every? some? interventions))
            (is (= 4 (count (:interventions question-after-starts)))
                "the four public Start paths create the complete Intervention set")
            (is (every? #(= :success (get-in % [:execution :status]))
                        evaluation-results)
                (pr-str evaluation-results))
            (is (every? #(nil? (::anom/category (:reconciled %)))
                        evaluation-results)
                (pr-str evaluation-results))
            (is (every? some? resulting-evaluations))
            (is (= 4 (count (set resulting-evaluation-ids)))
                "each focal records one distinct causal resulting Evaluation")
            (is (= (mapv :trace-id evaluation-results)
                   (mapv :execution-trace resulting-evaluations)))
            (is (every?
                 #(= expected-v1-producer-rows
                     (mapv (juxt :producer-kind
                                 (fn [producer]
                                   (get-in producer [:scope :kind])))
                           (get-in % [:producer-catalog :producers])))
                 resulting-evaluations)
                "every resulting Evaluation freezes the exact four-member v1 catalog")
            (is (every? #(and (nil? (::anom/category %))
                              (= 1 (count (:events %))))
                        completion-results)
                (pr-str completion-results))
            (is (= 4 (count completion-events))
                "each admitted semantic recipe has one durable completion cause")
            (is (every? some? completion-events-by-intervention)
                "each public Complete path lands exactly one event for its Intervention")
            (is (= (mapv :intervention-id interventions)
                   (mapv :intervention-id completion-events-by-intervention)))

            (is (contains? question-before-close
                           :answerable-by-landed-graph))
            (is (nil? (:answerable-by-landed-graph question-before-close))
                "the Question is still open before automatic close")
            (is (= 0 (:new-distinct-concepts close-intervention)))
            (is (= (:baseline-verdict close-intervention)
                   (:resulting-verdict close-intervention))
                "the exact focal improved no verdict")
            (is (some? (:completed-at close-intervention)))
            (is (= (:evaluation-id (peek resulting-evaluations))
                   (:evaluation-id latest-evaluation)
                   (:resulting-evaluation-id close-completion-event))
                "the close Intervention's unique causal resulting Evaluation remains latest")
            (is (= (into [(:evaluation-id baseline-evaluation)]
                         resulting-evaluation-ids)
                   (mapv :evaluation-id (:evaluations question-before-close)))
                "the final resulting Evaluation is latest in the complete immutable Evaluation history")
            (is (= 4 (count latest-producers)))
            (is (= 4 (count latest-producer-ids))
                "the latest catalog retains four distinct Producer identities")
            (is (= 4 (count latest-producer-events)))
            (is (every? some? latest-producer-events)
                "each latest Producer has exactly one immutable recording fact")
            (is (every? #(= :available (:status %)) latest-producer-events)
                "the immutable latest-catalog facts begin available before completion reducers exhaust them")
            (is (every? #(= :completed (:status %)) latest-producers)
                "every Producer in the exact latest resulting Evaluation is completed")
            (is (not-any? #(= :claimed (:status %))
                          (:producers question-before-close))
                "no Producer anywhere on the Question remains claimed")
            (is (= 20 (count (:producers question-before-close))
                       (count (set (map :producer-id
                                        (:producers question-before-close)))))
                "five exact four-member catalogs reject empty, truncated, or duplicate Producer history")
            (is (every? #(= :completed (:status %))
                        (:producers question-before-close))
                "the semantic completion rules exhausted every occurrence without failure")
            (is (= (set (keys baseline-by-key))
                   (set (map producer-key latest-producers))))
            (is (every?
                 (fn [latest]
                   (let [baseline (get baseline-by-key (producer-key latest))]
                     (and (= (select-keys
                              baseline
                              [:semantic-recipe-version
                               :semantic-recipe-digest])
                             (select-keys
                              latest
                              [:semantic-recipe-version
                               :semantic-recipe-digest]))
                          (not= (:input-digest baseline)
                                (:input-digest latest)))))
                 latest-producers)
                "accepted semantic identity, not evaluation-bound input digest, exhausts the later catalog")
            (is (empty? execution-failures)
                "the run has no Question-attributed system failure")
            (is (empty? intake-failures-before-close)
                "no unresolved or unrecovered Producer-input intake precedes the focal")

            ;; Closed command/result/event shape: callers author only the exact
            ;; trigger identities. The causal resulting Evaluation and false
            ;; answerability result are server-derived from the Allium rule.
            (is (= automatic-close-command-keys (set (keys close-command))))
            (is (nil? (::anom/category close-result)) (pr-str close-result))
            (is (= automatic-close-result-keys (set (keys close-result)))
                "the public result is the exact immutable automatic-close account")
            (is (= {:run-id run-id
                    :question-id question-id
                    :intervention-id close-intervention-id
                    :resulting-evaluation-id (:evaluation-id latest-evaluation)
                    :answerable-by-landed-graph false}
                   (dissoc close-result :events)))
            (is (= 1 (count (:events close-result))))
            (is (= 1 (count close-events)))
            (is (= [automatic-close-event :grain/tx]
                   (mapv :event/type appended-events)))
            (is (= #{(:event/id close-event)}
                   (:event-ids close-transaction)))
            (is (= automatic-close-event (:event/type close-event)))
            (is (uuid? (:event/id close-event)) (pr-str close-event))
            (is (some? (:event/timestamp close-event)) (pr-str close-event))
            (is (= automatic-close-event-body-keys
                   (-> close-event
                       (dissoc :event/id :event/type :event/timestamp
                               :event/tags)
                       keys set)))
            (is (= {:run-id run-id
                    :ontology-id ontology-id
                    :question-id question-id
                    :intervention-id close-intervention-id
                    :resulting-evaluation-id (:evaluation-id latest-evaluation)
                    :answerable-by-landed-graph false}
                   (select-keys close-event automatic-close-event-body-keys)))
            (is (= (dissoc close-event :event/id :event/timestamp)
                   returned-close-event)
                "the returned appendable account is exactly the domain fact landed in Grain")
            (is (every? #(contains? (:event/tags close-event) %)
                        [[:ontology ontology-id]
                         [:evolution-run run-id]
                         [:competency-question question-id]
                         [:competency-question-intervention
                          close-intervention-id]
                         [:competency-question-evaluation
                          (:evaluation-id latest-evaluation)]
                         [:command (:command/id close-command)]]))

            (is (= [false false false false]
                   [(:answerable-by-landed-graph close-result)
                    (:answerable-by-landed-graph close-event)
                    (:answerable-by-landed-graph question-after-close)
                    (:answerable-by-landed-graph replayed-question)])
                "returned, raw, live, and durable replay agree on closure")

            ;; The close appends one account and changes only the optional
            ;; projected Question field; every prior durable fact stays intact.
            (is (= events-before-close retained-prior-events)
                "automatic close never rewrites a prior event")
            (is (= (dissoc question-before-close
                           :answerable-by-landed-graph)
                   (dissoc question-after-close
                           :answerable-by-landed-graph)
                   (dissoc replayed-question
                           :answerable-by-landed-graph))
                "all prior Question/evaluation/catalog/Producer/Intervention facts remain immutable")
            (is (= (dissoc run-before-close :questions)
                   (dissoc run-after-close :questions))
                "automatic close preserves every base run field and aggregate")
            (is (= question-after-close
                   replayed-question
                   run-question-after-close)
                "run navigation embeds the exact authoritative live/replayed Question")
            (is (false? (:answerable-by-landed-graph
                         run-question-after-close))
                "run navigation must expose the durable automatic-close decision")
            (is (= reservations-before-close
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= focal-ticks-before-close
                   (mapv #(orc/get-tick ctx %) focal-trace-ids))))
          (finally
            (ownership/release-run! scenario)))))))
