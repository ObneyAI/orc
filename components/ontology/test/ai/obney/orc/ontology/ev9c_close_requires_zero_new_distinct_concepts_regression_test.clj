(ns ai.obney.orc.ontology.ev9c-close-requires-zero-new-distinct-concepts-regression-test
  "DET-E2E-199 public tracer for Close guard .3: no target-specific graph growth."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test
             :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.3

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

(defn- frozen-evaluation-shape
  "Ignore only the Producer lifecycle field that Complete is allowed to advance."
  [evaluation]
  (-> evaluation
      (update :producers
              #(mapv (fn [producer] (dissoc producer :status)) %))
      (update-in [:producer-catalog :producers]
                 #(mapv (fn [producer] (dissoc producer :status)) %))))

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

(defn- record-one-focal-concept!
  [ctx fixture run-id focal-trace-id pass model-output seed]
  (let [trace-id (ownership/stable-uuid [seed :focal-extraction :trace])
        execution
        (orc/execute
         ctx (:extraction fixture)
         {:source-pass-id (:pass-id pass)
          :container-key "alpha"
          :fixture-key :first-alpha-2
          :model-spec-revision-id (:model-spec-revision model-output)
          :model-spec p4/accepted-model-spec}
         :tick-id trace-id
         :parent-tick-id focal-trace-id)
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :focal-extraction :attempt])
              :pass-id (:pass-id pass)
              :container-key "alpha"
              :execution-trace-id trace-id})
        attempt
        (one-matching
         #(= trace-id (:execution-trace-id %))
         (:extraction-attempts
          (one-matching #(= (:pass-id pass) (:pass-id %))
                        (ontology/get-source-passes ctx run-id))))
        drafts-result
        (ontology/reconcile-attributed-concept-drafts!
         ctx {:command/id (ownership/stable-uuid [seed :focal-extraction :drafts])
              :attempt-id (:attempt-id attempt)})]
    {:trace-id trace-id
     :execution execution
     :attempt-result attempt-result
     :attempt attempt
     :drafts-result drafts-result}))

(defn- prepare-close-journey!
  [ctx scenarios* seed growth-location]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "EV-9C Close growth guard " seed)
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
          baseline-contributions
          (ontology/get-accepted-draft-contributions ctx run-id)
          baseline-concept-ids (set (map :concept baseline-contributions))
          producers
          (vec (get-in (peek (:evaluations baseline-question))
                       [:producer-catalog :producers]))
          focal-sheet
          (orc/build-workflow!
           ctx
           (orc/workflow (str "ev9c/close-growth/focal/" seed)
             (orc/blackboard
              {:evolution-run-id :uuid
               :question-id :uuid
               :producer-id :uuid
               :budget-reservation-id :uuid
               :intervention-id :uuid
               :intervention-started :boolean
               :focal-result :keyword})
             (orc/sequence "start then finish Close growth focal work"
               (orc/code "reserve and start intervention"
                 :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                 :reads [:evolution-run-id :question-id :producer-id]
                 :writes [:budget-reservation-id :intervention-id
                          :intervention-started])
               (orc/code "finish focal work"
                 :fn "ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test/finish-automatic-close-focal-work"
                 :reads [:intervention-started]
                 :writes [:focal-result]))))
          _ (ownership/publish! ctx focal-sheet
                                (str "EV-9C Close growth fixture " seed))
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
          target-trace-id (peek focal-trace-ids)
          target-intervention-before
          (one-matching #(= target-trace-id (:execution-trace %))
                        (:interventions question-after-starts))
          evaluation-results
          (mapv
           (fn [ordinal focal-trace-id]
             (evaluate-and-reconcile!
              ctx (:evaluation fixture) ontology-id run-id question-id
              question-text focal-trace-id seed ordinal))
           (range (count focal-trace-ids)) focal-trace-ids)
          question-after-evaluations
          (ontology/get-evolution-competency-question ctx run-id question-id)
          ;; Land target-specific progress after the causal Evaluation. This
          ;; keeps the frozen latest catalog identical between the sensitivity
          ;; and control journeys while Complete still derives the contribution
          ;; from the exact focal subtree before it records completion.
          extraction-parent-trace-id
          (case growth-location
            :target target-trace-id
            :sibling (first focal-trace-ids)
            nil)
          extraction
          (when extraction-parent-trace-id
            (record-one-focal-concept!
             ctx fixture run-id extraction-parent-trace-id
             (first (ontology/get-source-passes ctx run-id))
             (first (ontology/get-attributed-model-outputs ctx run-id))
             seed))
          contributions-after-focal
          (ontology/get-accepted-draft-contributions ctx run-id)
          focal-contributions
          (if extraction
            (let [attempt-id (get-in extraction [:attempt :attempt-id])
                  drafts (ontology/get-concept-drafts ctx run-id)
                  focal-draft-ids
                  (set (keep #(when (= attempt-id (:attempt %)) (:draft-id %))
                             drafts))]
              (filterv #(contains? focal-draft-ids (:draft %))
                       contributions-after-focal))
            [])
          completion-results
          (mapv
           (fn [ordinal intervention focal-trace-id]
             (ontology/complete-competency-question-intervention!
              (assoc ctx :ontology/intervention-completion-now
                     (constantly
                      (java.time.Instant/parse
                       (format "2044-08-%02dT09:10:11Z" (+ 10 ordinal)))))
              {:command/id (ownership/stable-uuid [seed :complete ordinal])
               :run-id run-id
               :question-id question-id
               :intervention-id (:intervention-id intervention)
               :execution-trace-id focal-trace-id}))
           (range (count interventions)) interventions focal-trace-ids)
          question-before-close
          (ontology/get-evolution-competency-question ctx run-id question-id)
          target-intervention
          (one-matching
           #(= (:intervention-id target-intervention-before)
               (:intervention-id %))
           (:interventions question-before-close))
          events-before-close (vec (h/read-all-events ctx))
          close-command
          {:command/id (ownership/stable-uuid [seed :close])
           :run-id run-id
           :question-id question-id
           :intervention-id (:intervention-id target-intervention)}
          snapshots-before
          {:events events-before-close
           :run (ontology/get-evolver-run ctx run-id)
           :questions (ontology/get-evolution-competency-questions ctx run-id)
           :reservations (ontology/get-budget-reservations ctx run-id)
           :intake (ontology/get-producer-input-intake-failures ctx run-id)
           :ticks
           (into {}
                 (map (fn [trace-id] [trace-id (orc/get-tick ctx trace-id)]))
                 (cond-> (into focal-trace-ids
                               (map :trace-id evaluation-results))
                   extraction (conj (:trace-id extraction))))}
          close-result
          (ontology/close-unanswerable-competency-question! ctx close-command)
          events-after-close (vec (h/read-all-events ctx))
          question-after-close
          (ontology/get-evolution-competency-question ctx run-id question-id)
          run-after-close (ontology/get-evolver-run ctx run-id)
          nested-question
          (one-matching #(= question-id (:question-id %))
                        (:questions run-after-close))]
      {:seed seed
       :growth-location growth-location
       :ontology-id ontology-id
       :run-id run-id
       :question-id question-id
       :producers producers
       :focal-trace-ids focal-trace-ids
       :focal-results focal-results
       :interventions interventions
       :target-trace-id target-trace-id
       :extraction-parent-trace-id extraction-parent-trace-id
       :target-intervention target-intervention
       :baseline-contributions baseline-contributions
       :baseline-concept-ids baseline-concept-ids
       :contributions-after-focal contributions-after-focal
       :focal-contributions focal-contributions
       :extraction extraction
       :evaluation-results evaluation-results
       :question-after-evaluations question-after-evaluations
       :completion-results completion-results
       :question-before-close question-before-close
       :close-command close-command
       :snapshots-before snapshots-before
       :close-result close-result
       :events-after-close events-after-close
       :question-after-close question-after-close
       :run-after-close run-after-close
       :nested-question nested-question
       :replayed-question
       (replay-question events-after-close run-id question-id)})))

(deftest automatic-close-requires-zero-target-specific-new-distinct-concepts
  (testing "positive focal graph growth rejects while the otherwise-lawful zero-growth control closes"
    (h/with-async-test-context [ctx]
      (let [scenarios* (atom [])]
        (try
          (let [grown
                (prepare-close-journey!
                 ctx scenarios* "ev9c-close-positive-growth" :target)
                zero
                (prepare-close-journey!
                 ctx scenarios* "ev9c-close-zero-growth-control" :sibling)
                grown-events-before (get-in grown [:snapshots-before :events])
                grown-close-events
                (filterv #(and (= close-event (:event/type %))
                               (= (:run-id grown) (:run-id %)))
                         (:events-after-close grown))
                zero-events-before (get-in zero [:snapshots-before :events])
                zero-prior-ids (set (map :event/id zero-events-before))
                zero-appended
                (filterv #(not (contains? zero-prior-ids (:event/id %)))
                         (:events-after-close zero))
                zero-appended-domain
                (filterv #(not= :grain/tx (:event/type %)) zero-appended)
                zero-close-fact
                (one-matching #(and (= close-event (:event/type %))
                                    (= (:run-id zero) (:run-id %)))
                              (:events-after-close zero))
                zero-close-transaction
                (one-matching #(and (= :grain/tx (:event/type %))
                                    (= #{(:event/id zero-close-fact)}
                                       (:event-ids %)))
                              zero-appended)
                zero-late-prior-transactions
                (filterv #(and (= :grain/tx (:event/type %))
                               (not= (:event/id zero-close-transaction)
                                     (:event/id %)))
                         zero-appended)]
            ;; Both branches reach the same lawful public Close boundary. The
            ;; target-specific progress derived by Complete is the discriminant.
            (doseq [journey [grown zero]]
              (is (= close-success/expected-v1-producer-rows
                     (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                           (:producers journey))))
              (is (= 4 (count (set (map :producer-id (:producers journey)))))
                  (pr-str (:producers journey)))
              (is (= (frozen-evaluation-shape
                      (peek (:evaluations (:question-after-evaluations journey))))
                     (frozen-evaluation-shape
                      (peek (:evaluations (:question-before-close journey)))))
                  "extraction and completion preserve the frozen latest Evaluation/catalog recipe")
              (is (every? #(= :success (:status %)) (:focal-results journey))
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
              (is (some? (:completed-at (:target-intervention journey))))
              (is (= (:baseline-verdict (:target-intervention journey))
                     (:resulting-verdict (:target-intervention journey)))
                  "neither control improves the target Question verdict")
              (is (= (:resulting-evaluation-id
                      (one-matching
                       #(and (= completion-event (:event/type %))
                             (= (get-in journey [:target-intervention
                                                  :intervention-id])
                                (:intervention-id %)))
                       (get-in journey [:snapshots-before :events])))
                     (:evaluation-id
                      (peek (:evaluations (:question-before-close journey)))))
                  "the target's causal resulting Evaluation is exactly latest")
              (is (not-any? #(= :claimed (:status %))
                            (:producers (:question-before-close journey))))
              (is (every? #(= :completed (:status %))
                          (get-in journey
                                  [:question-before-close :evaluations
                                   (dec (count (get-in journey
                                                       [:question-before-close
                                                        :evaluations])))
                                   :producer-catalog :producers])))
              (is (nil? (:answerable-by-landed-graph
                         (:question-before-close journey))))
              (is (empty? (get-in journey [:snapshots-before :intake])))
              (is (= #{:command/id :run-id :question-id :intervention-id}
                     (set (keys (:close-command journey))))))

            (is (= 1 (count (:baseline-contributions grown))))
            (is (= :success (get-in grown [:extraction :execution :status]))
                (pr-str (:extraction grown)))
            (is (nil? (::anom/category
                       (get-in grown [:extraction :attempt-result])))
                (pr-str (:extraction grown)))
            (is (nil? (::anom/category
                       (get-in grown [:extraction :drafts-result])))
                (pr-str (:extraction grown)))
            (is (= (:target-trace-id grown)
                   (:parent-tick-id
                    (orc/get-tick ctx (get-in grown [:extraction :trace-id]))))
                "the accepted contribution belongs to the exact focal subtree")
            (is (= 1 (count (:focal-contributions grown)))
                (pr-str (:focal-contributions grown)))
            (is (empty?
                 (set/intersection
                  (:baseline-concept-ids grown)
                  (set (map :concept (:focal-contributions grown)))))
                "the focal contribution lands one genuinely new stable Concept")
            (is (= 2 (count (:contributions-after-focal grown))))
            (is (= 1 (get-in grown [:target-intervention
                                    :new-distinct-concepts])))
            (is (= 0 (get-in zero [:target-intervention
                                   :new-distinct-concepts])))
            (is (= (:extraction-parent-trace-id zero)
                   (:parent-tick-id
                    (orc/get-tick ctx (get-in zero [:extraction :trace-id]))))
                "the control's accepted Concept belongs to a sibling focal subtree")
            (is (not= (:target-trace-id zero)
                      (:extraction-parent-trace-id zero)))
            (is (= 1 (count (:focal-contributions zero)))
                "the control contains real unrelated graph growth")
            (is (= 2 (count (:contributions-after-focal zero))))
            (is (= [0 1]
                   (sort
                    (map :new-distinct-concepts
                         (filter #(contains?
                                   #{(:target-trace-id zero)
                                     (:extraction-parent-trace-id zero)}
                                   (:execution-trace %))
                                 (get-in zero
                                         [:question-before-close
                                          :interventions])))))
                "Complete attributes sibling growth only to the sibling focal subtree")

            (doseq [journey [grown zero]]
              (let [events (get-in journey [:snapshots-before :events])
                    target-evaluation
                    (peek (:evaluations (:question-after-evaluations journey)))
                    evaluation-fact
                    (one-matching
                     #(and (= :ontology/competency-question-evaluated
                              (:event/type %))
                           (= (:evaluation-id target-evaluation)
                              (:evaluation-id %)))
                     events)
                    contribution-fact
                    (one-matching
                     #(= (get-in journey [:focal-contributions 0
                                          :contribution-id])
                         (:contribution-id %))
                     events)
                    target-completion-fact
                    (one-matching
                     #(and (= completion-event (:event/type %))
                           (= (get-in journey [:target-intervention
                                              :intervention-id])
                              (:intervention-id %)))
                     events)]
                (is (and evaluation-fact contribution-fact
                         target-completion-fact
                         (neg? (compare (:event/id evaluation-fact)
                                        (:event/id contribution-fact)))
                         (neg? (compare (:event/id contribution-fact)
                                        (:event/id target-completion-fact))))
                    "durable order is causal Evaluation, accepted Concept, then Complete")))

            (is (= ::anom/conflict
                   (::anom/category (:close-result grown)))
                (pr-str (:close-result grown)))
            (is (= "Competency question is not eligible for automatic Close: new-distinct-concepts"
                   (::anom/message (:close-result grown))))
            (is (= grown-events-before (:events-after-close grown))
                "positive growth rejects before any domain fact or transaction")
            (is (empty? grown-close-events))
            (is (= (get-in grown [:snapshots-before :run])
                   (:run-after-close grown)))
            (is (= (get-in grown [:snapshots-before :questions])
                   (ontology/get-evolution-competency-questions
                    ctx (:run-id grown))))
            (is (= (get-in grown [:snapshots-before :reservations])
                   (ontology/get-budget-reservations ctx (:run-id grown))))
            (is (= (get-in grown [:snapshots-before :intake])
                   (ontology/get-producer-input-intake-failures
                    ctx (:run-id grown))))
            (is (= (get-in grown [:snapshots-before :ticks])
                   (into {}
                         (map (fn [trace-id]
                                [trace-id (orc/get-tick ctx trace-id)]))
                         (keys (get-in grown [:snapshots-before :ticks])))))
            (is (= (:question-before-close grown)
                   (:question-after-close grown)
                   (:nested-question grown)
                   (:replayed-question grown))
                "raw, live, nested, and replayed Question state is unchanged")

            (is (nil? (::anom/category (:close-result zero)))
                (pr-str (:close-result zero)))
            (is (= 1 (count (:events (:close-result zero)))))
            (is (= [close-event] (mapv :event/type zero-appended-domain)))
            (is (some? zero-close-transaction)
                "the successful Close owns exactly one Grain transaction")
            (is (every? #(set/subset? (:event-ids %) zero-prior-ids)
                        zero-late-prior-transactions)
                "any asynchronously observed transaction marker belongs only to prior immutable facts")
            (is (= zero-events-before
                   (filterv #(contains? zero-prior-ids (:event/id %))
                            (:events-after-close zero)))
                "successful Close preserves every previously observed raw fact")
            (is (= (:intervention-id (:target-intervention zero))
                   (:intervention-id zero-close-fact)))
            (is (= [false false false false]
                   [(:answerable-by-landed-graph (:close-result zero))
                    (:answerable-by-landed-graph zero-close-fact)
                    (:answerable-by-landed-graph
                     (:question-after-close zero))
                    (:answerable-by-landed-graph
                     (:replayed-question zero))]))
            (is (= (:question-after-close zero)
                   (:nested-question zero)
                   (:replayed-question zero)))
            (is (= (dissoc (:question-before-close zero)
                           :answerable-by-landed-graph)
                   (dissoc (:question-after-close zero)
                           :answerable-by-landed-graph))
                "zero-growth Close changes only the optional answerability field")
            (is (= (dissoc (get-in zero [:snapshots-before :run]) :questions)
                   (dissoc (:run-after-close zero) :questions)))
            (is (= (get-in zero [:snapshots-before :reservations])
                   (ontology/get-budget-reservations ctx (:run-id zero))))
            (is (= (get-in zero [:snapshots-before :ticks])
                   (into {}
                         (map (fn [trace-id]
                                [trace-id (orc/get-tick ctx trace-id)]))
                         (keys (get-in zero [:snapshots-before :ticks]))))))
          (finally
            (doseq [scenario @scenarios*]
              (ownership/release-run! scenario))))))))
