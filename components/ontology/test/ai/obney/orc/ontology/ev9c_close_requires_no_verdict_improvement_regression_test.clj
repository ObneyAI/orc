(ns ai.obney.orc.ontology.ev9c-close-requires-no-verdict-improvement-regression-test
  "DET-E2E-200 public tracer for Close guard .4: no verdict improvement."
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
;; - rule-failure.CloseUnanswerableQuestion.4

(def close-event :ontology/competency-question-unanswerable-recorded)
(def completion-event
  :ontology/competency-question-intervention-completed)
(def verdict-gap "The exact focal evidence is still insufficient.")

(defn evaluate-question-as-unknown [{:keys [inputs]}]
  {:ontology-id (:ontology-id inputs)
   :cq-verdict [{:cq-index 0
                 :cq-text (:question-text inputs)
                 :verdict :unknown
                 :gaps [verdict-gap]}]})

(defn evaluate-question-as-pass [{:keys [inputs]}]
  {:ontology-id (:ontology-id inputs)
   :cq-verdict [{:cq-index 0
                 :cq-text (:question-text inputs)
                 :verdict :pass
                 :gaps [verdict-gap]}]})

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- evaluation-sheet!
  [ctx seed verdict]
  (ownership/code-sheet!
   ctx
   (str "ev9c/close-verdict/" (name verdict) "/" seed)
   (case verdict
     :unknown
     "ai.obney.orc.ontology.ev9c-close-requires-no-verdict-improvement-regression-test/evaluate-question-as-unknown"
     :pass
     "ai.obney.orc.ontology.ev9c-close-requires-no-verdict-improvement-regression-test/evaluate-question-as-pass")
   {:ontology-id :uuid
    :question-text :string
    :cq-verdict
    [:vector
     [:map {:closed false}
      [:cq-index :int]
      [:cq-text :string]
      [:verdict [:enum :pass :fail :unknown]]
      [:gaps [:vector :string]]]]}
   [:ontology-id :question-text]
   [:ontology-id :cq-verdict]))

(defn- evaluate-and-reconcile!
  [ctx sheet ontology-id run-id question-id question-text
   focal-trace-id seed ordinal]
  (let [trace-id
        (ownership/stable-uuid [seed :resulting-evaluation ordinal :trace])
        execution
        (orc/execute ctx sheet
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

(defn- prepare-close-journey!
  [ctx scenarios* seed resulting-verdict]
  (let [fixture0 (ownership/publish-fixtures! ctx seed)
        unknown-sheet (evaluation-sheet! ctx seed :unknown)
        pass-sheet (evaluation-sheet! ctx seed :pass)
        fixture (assoc fixture0 :evaluation unknown-sheet)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "EV-9C Close verdict guard " seed)
               :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount 4
                 :enforcement :enforced})
        scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
    (swap! scenarios* conj scenario)
    (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
    (let [run-id (:run-id scenario)
          run-trace-id (get-in scenario [:run :execution-trace-id])
          question-id (get-in scenario [:question :question-id])
          baseline-question
          (ontology/get-evolution-competency-question ctx run-id question-id)
          question-text (:question baseline-question)
          baseline-evaluation (peek (:evaluations baseline-question))
          producers
          (vec (get-in baseline-evaluation [:producer-catalog :producers]))
          focal-sheet
          (orc/build-workflow!
           ctx
           (orc/workflow (str "ev9c/close-verdict/focal/" seed)
             (orc/blackboard
              {:evolution-run-id :uuid
               :question-id :uuid
               :producer-id :uuid
               :budget-reservation-id :uuid
               :intervention-id :uuid
               :intervention-started :boolean
               :focal-result :keyword})
             (orc/sequence "start then finish Close verdict focal work"
               (orc/code "reserve and start intervention"
                 :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                 :reads [:evolution-run-id :question-id :producer-id]
                 :writes [:budget-reservation-id :intervention-id
                          :intervention-started])
               (orc/code "finish focal work without graph growth"
                 :fn "ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test/finish-automatic-close-focal-work"
                 :reads [:intervention-started]
                 :writes [:focal-result]))))
          _ (ownership/publish! ctx focal-sheet
                                (str "EV-9C Close verdict fixture " seed))
          focal-trace-ids
          (mapv #(ownership/stable-uuid [seed :focal %])
                (range (count producers)))
          focal-results
          (mapv
           (fn [producer trace-id]
             (orc/execute ctx focal-sheet
                          {:evolution-run-id run-id
                           :question-id question-id
                           :producer-id (:producer-id producer)}
                          :tick-id trace-id
                          :parent-tick-id run-trace-id))
           producers focal-trace-ids)
          question-after-starts
          (ontology/get-evolution-competency-question ctx run-id question-id)
          interventions
          (mapv
           (fn [trace-id]
             (one-matching #(= trace-id (:execution-trace %))
                           (:interventions question-after-starts)))
           focal-trace-ids)
          target-ordinal (dec (count focal-trace-ids))
          evaluation-results
          (mapv
           (fn [ordinal focal-trace-id]
             (evaluate-and-reconcile!
              ctx
              (if (and (= ordinal target-ordinal)
                       (= :pass resulting-verdict))
                pass-sheet
                unknown-sheet)
              ontology-id run-id question-id question-text focal-trace-id
              seed ordinal))
           (range (count focal-trace-ids)) focal-trace-ids)
          completion-results
          (mapv
           (fn [ordinal intervention focal-trace-id]
             (ontology/complete-competency-question-intervention!
              (assoc ctx :ontology/intervention-completion-now
                     (constantly
                      (java.time.Instant/parse
                       (format "2045-09-%02dT10:11:12Z" (+ 10 ordinal)))))
              {:command/id (ownership/stable-uuid [seed :complete ordinal])
               :run-id run-id
               :question-id question-id
               :intervention-id (:intervention-id intervention)
               :execution-trace-id focal-trace-id}))
           (range (count interventions)) interventions focal-trace-ids)
          question-before-close
          (ontology/get-evolution-competency-question ctx run-id question-id)
          target-intervention-id (:intervention-id (peek interventions))
          target-intervention
          (one-matching #(= target-intervention-id (:intervention-id %))
                        (:interventions question-before-close))
          close-command
          {:command/id (ownership/stable-uuid [seed :close])
           :run-id run-id
           :question-id question-id
           :intervention-id target-intervention-id}
          snapshots-before
          {:events (vec (h/read-all-events ctx))
           :run (ontology/get-evolver-run ctx run-id)
           :questions (ontology/get-evolution-competency-questions ctx run-id)
           :reservations (ontology/get-budget-reservations ctx run-id)
           :intake (ontology/get-producer-input-intake-failures ctx run-id)
           :ticks (into {}
                        (map (fn [trace-id]
                               [trace-id (orc/get-tick ctx trace-id)]))
                        (into focal-trace-ids
                              (map :trace-id evaluation-results)))}
          close-result
          (ontology/close-unanswerable-competency-question! ctx close-command)
          events-after-close (vec (h/read-all-events ctx))
          question-after-close
          (ontology/get-evolution-competency-question ctx run-id question-id)
          run-after-close (ontology/get-evolver-run ctx run-id)
          nested-question
          (one-matching #(= question-id (:question-id %))
                        (:questions run-after-close))]
      {:scenario scenario
       :seed seed
       :resulting-verdict resulting-verdict
       :run-id run-id
       :question-id question-id
       :baseline-evaluation baseline-evaluation
       :producers producers
       :focal-trace-ids focal-trace-ids
       :focal-results focal-results
       :interventions interventions
       :evaluation-results evaluation-results
       :completion-results completion-results
       :question-before-close question-before-close
       :target-intervention target-intervention
       :close-command close-command
       :snapshots-before snapshots-before
       :close-result close-result
       :events-after-close events-after-close
       :question-after-close question-after-close
       :run-after-close run-after-close
       :nested-question nested-question
       :replayed-question
       (replay-question events-after-close run-id question-id)})))

(deftest automatic-close-rejects-unknown-to-pass-verdict-improvement
  (testing "unknown to pass rejects while the otherwise-lawful unknown control closes"
    (h/with-async-test-context [ctx]
      (let [scenarios* (atom [])]
        (try
          (let [improved
                (prepare-close-journey!
                 ctx scenarios* "ev9c-close-verdict-improved" :pass)
                unchanged
                (prepare-close-journey!
                 ctx scenarios* "ev9c-close-verdict-unchanged" :unknown)
                improved-close-events
                (filterv #(and (= close-event (:event/type %))
                               (= (:run-id improved) (:run-id %)))
                         (:events-after-close improved))
                unchanged-close-events
                (filterv #(and (= close-event (:event/type %))
                               (= (:run-id unchanged) (:run-id %)))
                         (:events-after-close unchanged))]
            (doseq [journey [improved unchanged]]
              (is (= :unknown
                     (:verdict (:baseline-evaluation journey)))
                  "the public baseline Evaluation derives first-class unknown")
              (is (= close-success/expected-v1-producer-rows
                     (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                           (:producers journey))))
              (is (= 4 (count (set (map :producer-id
                                        (:producers journey)))))
                  (pr-str (:producers journey)))
              (is (every? #(= :success (:status %))
                          (:focal-results journey))
                  (pr-str (:focal-results journey)))
              (is (= 4 (count (set (map :intervention-id
                                       (:interventions journey)))))
                  (pr-str (:interventions journey)))
              (is (every? #(= :success (get-in % [:execution :status]))
                          (:evaluation-results journey))
                  (pr-str (:evaluation-results journey)))
              (is (every? #(nil? (::anom/category (:reconciled %)))
                          (:evaluation-results journey))
                  (pr-str (:evaluation-results journey)))
              (is (every? #(and (nil? (::anom/category %))
                                (= 1 (count (:events %))))
                          (:completion-results journey))
                  (pr-str (:completion-results journey)))
              (is (= 0 (get-in journey
                               [:target-intervention
                                :new-distinct-concepts])))
              (is (= :unknown
                     (get-in journey
                             [:target-intervention :baseline-verdict])))
              (is (= (:resulting-verdict journey)
                     (get-in journey
                             [:target-intervention :resulting-verdict])))
              (is (some? (get-in journey
                                 [:target-intervention :completed-at])))
              (is (= (:resulting-verdict journey)
                     (:verdict
                      (peek (get-in journey
                                    [:question-before-close :evaluations]))))
                  "Complete derives its verdict from the causal public Evaluation")
              (is (every? #(= :completed (:status %))
                          (get-in journey
                                  [:question-before-close :evaluations
                                   (dec (count (get-in journey
                                                       [:question-before-close
                                                        :evaluations])))
                                   :producer-catalog :producers])))
              (is (not-any? #(= :claimed (:status %))
                            (:producers (:question-before-close journey))))
              (is (empty? (get-in journey [:snapshots-before :intake])))
              (is (nil? (:answerable-by-landed-graph
                         (:question-before-close journey))))
              (is (= #{:command/id :run-id :question-id :intervention-id}
                     (set (keys (:close-command journey))))))

            (is (= [:unknown :unknown :unknown :unknown :pass]
                   (mapv :verdict
                         (:evaluations (:question-before-close improved))))
                "only the target's real resulting Evaluation improves")
            (is (= [:unknown :unknown :unknown :unknown :unknown]
                   (mapv :verdict
                         (:evaluations (:question-before-close unchanged))))
                "the control changes no Evaluation verdict")
            (is (= (repeat 5 verdict-gap)
                   (map :evidence-gap
                        (:evaluations (:question-before-close improved)))
                   (map :evidence-gap
                        (:evaluations (:question-before-close unchanged))))
                "both journeys keep the same evidence-gap shape")

            (is (= ::anom/conflict
                   (::anom/category (:close-result improved)))
                (pr-str (:close-result improved)))
            (is (= "Competency question is not eligible for automatic Close: question-verdict-improved"
                   (::anom/message (:close-result improved))))
            (is (= (get-in improved [:snapshots-before :events])
                   (:events-after-close improved))
                "verdict-improved rejection appends no domain fact or transaction")
            (is (empty? improved-close-events))
            (is (= (get-in improved [:snapshots-before :run])
                   (:run-after-close improved)))
            (is (= (get-in improved [:snapshots-before :questions])
                   (ontology/get-evolution-competency-questions
                    ctx (:run-id improved))))
            (is (= (get-in improved [:snapshots-before :reservations])
                   (ontology/get-budget-reservations ctx (:run-id improved))))
            (is (= (get-in improved [:snapshots-before :intake])
                   (ontology/get-producer-input-intake-failures
                    ctx (:run-id improved))))
            (is (= (get-in improved [:snapshots-before :ticks])
                   (into {}
                         (map (fn [trace-id]
                                [trace-id (orc/get-tick ctx trace-id)]))
                         (keys (get-in improved
                                      [:snapshots-before :ticks])))))
            (is (= (:question-before-close improved)
                   (:question-after-close improved)
                   (:nested-question improved)
                   (:replayed-question improved))
                "live, nested, and replayed Question state stays exact")

            (is (nil? (::anom/category (:close-result unchanged)))
                (pr-str (:close-result unchanged)))
            (is (= 1 (count (:events (:close-result unchanged)))))
            (is (= 1 (count unchanged-close-events)))
            (is (= (:intervention-id (:target-intervention unchanged))
                   (:intervention-id (first unchanged-close-events))))
            (is (= [false false false false]
                   [(:answerable-by-landed-graph
                     (:close-result unchanged))
                    (:answerable-by-landed-graph
                     (first unchanged-close-events))
                    (:answerable-by-landed-graph
                     (:question-after-close unchanged))
                    (:answerable-by-landed-graph
                     (:replayed-question unchanged))]))
            (is (= (:question-after-close unchanged)
                   (:nested-question unchanged)
                   (:replayed-question unchanged)))
            (is (= (dissoc (:question-before-close unchanged)
                           :answerable-by-landed-graph)
                   (dissoc (:question-after-close unchanged)
                           :answerable-by-landed-graph)))
            (is (= (dissoc (get-in unchanged [:snapshots-before :run])
                           :questions)
                   (dissoc (:run-after-close unchanged) :questions)))
            (is (= (get-in unchanged [:snapshots-before :reservations])
                   (ontology/get-budget-reservations
                    ctx (:run-id unchanged))))
            (is (= (get-in unchanged [:snapshots-before :ticks])
                   (into {}
                         (map (fn [trace-id]
                                [trace-id (orc/get-tick ctx trace-id)]))
                         (keys (get-in unchanged
                                      [:snapshots-before :ticks]))))))
          (finally
            (doseq [scenario @scenarios*]
              (ownership/release-run! scenario))))))))
