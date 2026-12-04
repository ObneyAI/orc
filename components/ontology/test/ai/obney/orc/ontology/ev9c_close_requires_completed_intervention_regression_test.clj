(ns ai.obney.orc.ontology.ev9c-close-requires-completed-intervention-regression-test
  "DET-E2E-198 public tracer for Close guard .2: completed Intervention."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.2

(def close-event :ontology/competency-question-unanswerable-recorded)
(def completion-event
  :ontology/competency-question-intervention-completed)

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- evaluate-and-reconcile!
  [ctx evaluation-sheet ontology-id run-id question-id question-text
   focal-trace-id seed ordinal]
  (let [trace-id
        (ownership/stable-uuid [seed :resulting-evaluation ordinal :trace])
        execution
        (orc/execute ctx evaluation-sheet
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
    {:trace-id trace-id :execution execution :reconciled reconciled}))

(deftest close-requires-the-exact-intervention-to-be-completed
  (testing "an incomplete claimed Intervention rejects without effects; its real completion alone unlocks Close"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-close-requires-completed-intervention"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C Close requires completed Intervention"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 4
                     :enforcement :enforced})
            scenario
            (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (ownership/settle-and-evaluate!
           ctx fixture ontology-id seed scenario)
          (let [run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                baseline-question
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                question-text (:question baseline-question)
                producers
                (vec (get-in (peek (:evaluations baseline-question))
                             [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9c/close-completion/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish Close completion focal work"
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
                   ctx focal-sheet "EV-9C Close completion fixture")
                focal-trace-ids
                (mapv #(ownership/stable-uuid [seed :focal %])
                      (range (count producers)))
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
                 producers focal-trace-ids)
                question-after-starts
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                interventions
                (mapv
                 (fn [trace-id]
                   (one-matching #(= trace-id (:execution-trace %))
                                 (:interventions question-after-starts)))
                 focal-trace-ids)
                evaluation-results
                (mapv
                 (fn [ordinal focal-trace-id]
                   (evaluate-and-reconcile!
                    ctx (:evaluation fixture) ontology-id run-id question-id
                    question-text focal-trace-id seed ordinal))
                 (range (count focal-trace-ids)) focal-trace-ids)
                target-intervention (peek interventions)
                target-trace-id (peek focal-trace-ids)
                earlier-interventions (pop interventions)
                earlier-trace-ids (pop focal-trace-ids)
                earlier-completions
                (mapv
                 (fn [ordinal intervention focal-trace-id]
                   (ontology/complete-competency-question-intervention!
                    (assoc ctx :ontology/intervention-completion-now
                           (constantly
                            (java.time.Instant/parse
                             (format "2043-07-%02dT08:09:10Z"
                                     (+ 10 ordinal)))))
                    {:command/id (ownership/stable-uuid
                                  [seed :complete ordinal])
                     :run-id run-id
                     :question-id question-id
                     :intervention-id (:intervention-id intervention)
                     :execution-trace-id focal-trace-id}))
                 (range (count earlier-interventions))
                 earlier-interventions earlier-trace-ids)
                question-before-rejection
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                incomplete-intervention
                (one-matching
                 #(= (:intervention-id target-intervention)
                     (:intervention-id %))
                 (:interventions question-before-rejection))
                target-producer
                (one-matching
                 #(= (:producer incomplete-intervention) (:producer-id %))
                 (:producers question-before-rejection))
                close-command
                {:command/id (ownership/stable-uuid [seed :close])
                 :run-id run-id
                 :question-id question-id
                 :intervention-id (:intervention-id incomplete-intervention)}
                events-before-rejection (vec (h/read-all-events ctx))
                run-before-rejection (ontology/get-evolver-run ctx run-id)
                questions-before-rejection
                (ontology/get-evolution-competency-questions ctx run-id)
                reservations-before-rejection
                (ontology/get-budget-reservations ctx run-id)
                intake-before-rejection
                (ontology/get-producer-input-intake-failures ctx run-id)
                ticks-before-rejection
                (mapv #(orc/get-tick ctx %) focal-trace-ids)
                rejected
                (ontology/close-unanswerable-competency-question!
                 ctx close-command)
                events-after-rejection (vec (h/read-all-events ctx))]
            (is (= close-success/expected-v1-producer-rows
                   (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                         producers)))
            (is (= 4 (count (set (map :producer-id producers)))))
            (is (= 4 (count (set focal-trace-ids))))
            (is (every? #(= :success (:status %)) focal-results)
                (pr-str focal-results))
            (is (= 4 (count (set (map :intervention-id interventions))))
                (pr-str interventions))
            (is (every? some? interventions))
            (is (every? #(= :success (get-in % [:execution :status]))
                        evaluation-results)
                (pr-str evaluation-results))
            (is (every? #(nil? (::anom/category (:reconciled %)))
                        evaluation-results)
                (pr-str evaluation-results))
            (is (every? #(and (nil? (::anom/category %))
                              (= 1 (count (:events %))))
                        earlier-completions)
                (pr-str earlier-completions))

            (is (= :claimed (:status target-producer)))
            (is (nil? (:completed-at incomplete-intervention)))
            (is (nil? (:resulting-verdict incomplete-intervention)))
            (is (nil? (:new-distinct-concepts incomplete-intervention)))
            (is (not-any?
                 #(and (= completion-event (:event/type %))
                       (= (:intervention-id incomplete-intervention)
                          (:intervention-id %)))
                 events-before-rejection)
                "the target has no durable completion cause")
            (is (nil? (:answerable-by-landed-graph
                       question-before-rejection)))

            (is (= ::anom/conflict (::anom/category rejected))
                (pr-str rejected))
            (is (= "Competency question is not eligible for automatic Close: completion-not-found-or-ambiguous"
                   (::anom/message rejected)))
            (is (= events-before-rejection events-after-rejection)
                "rejected Close appends neither a domain fact nor transaction")
            (is (empty? (filter #(= close-event (:event/type %))
                                events-after-rejection)))
            (is (= run-before-rejection
                   (ontology/get-evolver-run ctx run-id)))
            (is (= questions-before-rejection
                   (ontology/get-evolution-competency-questions ctx run-id)))
            (is (= reservations-before-rejection
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= intake-before-rejection
                   (ontology/get-producer-input-intake-failures ctx run-id)))
            (is (= ticks-before-rejection
                   (mapv #(orc/get-tick ctx %) focal-trace-ids)))
            (is (= question-before-rejection
                   (replay-question events-after-rejection run-id question-id))
                "live and durable replay agree after the no-effect rejection")

            ;; Change only the target lifecycle through the real public Complete
            ;; journey. All submitted Close identities and focal evidence stay fixed.
            (let [completion-now
                  (java.time.Instant/parse "2043-07-13T08:09:10Z")
                  completion-result
                  (ontology/complete-competency-question-intervention!
                   (assoc ctx :ontology/intervention-completion-now
                          (constantly completion-now))
                   {:command/id (ownership/stable-uuid [seed :complete 3])
                    :run-id run-id
                    :question-id question-id
                    :intervention-id (:intervention-id incomplete-intervention)
                    :execution-trace-id target-trace-id})
                  events-after-completion (vec (h/read-all-events ctx))
                  completion-facts
                  (filterv
                   #(and (= completion-event (:event/type %))
                         (= (:intervention-id incomplete-intervention)
                            (:intervention-id %)))
                   events-after-completion)
                  completion-fact (exactly-one completion-facts)
                  question-after-completion
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  completed-intervention
                  (one-matching
                   #(= (:intervention-id incomplete-intervention)
                       (:intervention-id %))
                   (:interventions question-after-completion))
                  completed-producer
                  (one-matching
                   #(= (:producer completed-intervention) (:producer-id %))
                   (:producers question-after-completion))
                  close-result
                  (ontology/close-unanswerable-competency-question!
                   ctx close-command)
                  events-after-close (vec (h/read-all-events ctx))
                  close-facts
                  (filterv #(= close-event (:event/type %))
                           events-after-close)
                  close-fact (exactly-one close-facts)
                  question-after-close
                  (ontology/get-evolution-competency-question
                   ctx run-id question-id)
                  replayed-question
                  (replay-question events-after-close run-id question-id)
                  nested-question
                  (one-matching #(= question-id (:question-id %))
                                (:questions
                                 (ontology/get-evolver-run ctx run-id)))]
              (is (nil? (::anom/category completion-result))
                  (pr-str completion-result))
              (is (= 1 (count (:events completion-result))))
              (is (= 1 (count completion-facts)))
              (is (= (str completion-now)
                     (:completed-at completion-fact)
                     (:completed-at completed-intervention)))
              (is (= :completed (:status completed-producer)))
              (is (= 0 (:new-distinct-concepts completed-intervention)))
              (is (= (:baseline-verdict completed-intervention)
                     (:resulting-verdict completed-intervention)))
              (is (= (select-keys
                      incomplete-intervention
                      [:intervention-id :run :question :baseline-evaluation
                       :producer :reservation :evidence-gap :producer-kind
                       :behavior-id :behavior-version :scope :input-references
                       :input-digest :semantic-recipe-version
                       :semantic-recipe-digest :baseline-verdict
                       :execution-trace :started-at])
                     (select-keys
                      completed-intervention
                      [:intervention-id :run :question :baseline-evaluation
                       :producer :reservation :evidence-gap :producer-kind
                       :behavior-id :behavior-version :scope :input-references
                       :input-digest :semantic-recipe-version
                       :semantic-recipe-digest :baseline-verdict
                       :execution-trace :started-at]))
                  "Complete preserves every immutable Intervention identity and input")
              (is (= reservations-before-rejection
                     (ontology/get-budget-reservations ctx run-id)))
              (is (= ticks-before-rejection
                     (mapv #(orc/get-tick ctx %) focal-trace-ids)))

              (is (nil? (::anom/category close-result))
                  (pr-str close-result))
              (is (= 1 (count (:events close-result))))
              (is (= 1 (count close-facts)))
              (is (= {:run-id run-id
                      :question-id question-id
                      :intervention-id (:intervention-id incomplete-intervention)
                      :resulting-evaluation-id
                      (:resulting-evaluation-id completion-fact)
                      :answerable-by-landed-graph false}
                     (dissoc close-result :events)))
              (is (= (:intervention-id incomplete-intervention)
                     (:intervention-id close-fact)))
              (is (= (:resulting-evaluation-id completion-fact)
                     (:resulting-evaluation-id close-fact)))
              (is (= [false false false false]
                     [(:answerable-by-landed-graph close-result)
                      (:answerable-by-landed-graph close-fact)
                      (:answerable-by-landed-graph question-after-close)
                      (:answerable-by-landed-graph replayed-question)]))
              (is (= question-after-close replayed-question nested-question)
                  "live, nested public, and durable replay projections agree")
              (is (= (dissoc question-after-completion
                             :answerable-by-landed-graph)
                     (dissoc question-after-close
                             :answerable-by-landed-graph)
                     (dissoc replayed-question
                             :answerable-by-landed-graph))
                  "successful Close changes only the optional answerability field")
              (is (= events-after-completion
                     (let [prior-ids
                           (set (map :event/id events-after-completion))]
                       (filterv #(contains? prior-ids (:event/id %))
                                events-after-close)))
                  "successful Close preserves every earlier immutable fact")
              (is (= reservations-before-rejection
                     (ontology/get-budget-reservations ctx run-id)))
              (is (= ticks-before-rejection
                     (mapv #(orc/get-tick ctx %) focal-trace-ids)))))
          (finally
            (ownership/release-run! scenario)))))))
