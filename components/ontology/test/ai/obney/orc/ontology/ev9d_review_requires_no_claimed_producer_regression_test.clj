(ns ai.obney.orc.ontology.ev9d-review-requires-no-claimed-producer-regression-test
  "DET-E2E-212 public Grain tracer for Review failure .4: no Question Producer
   may remain claimed, while Review otherwise remains independent of exhaustion."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.4

(def review-event
  :ontology/competency-question-unanswerable-review-decision-recorded)

(def producer-event :ontology/competency-question-producer-recorded)
(def start-event :ontology/competency-question-intervention-started)
(def completion-event :ontology/competency-question-intervention-completed)

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- nested-question [run question-id]
  (one-matching #(= question-id (:question-id %)) (:questions run)))

(defn- producer-statuses [producers]
  (into {} (map (juxt :producer-id :status)) producers))

(defn- producer-lifecycle [producers]
  (mapv #(select-keys % [:producer-id :status]) producers))

(defn- raw-producers [snapshot run-id question-id]
  (filterv #(and (= producer-event (:event/type %))
                 (= run-id (:run-id %))
                 (= question-id (:question-id %)))
           (:events snapshot)))

(defn- catalog-producers [question]
  (vec (mapcat :producers (:producer-catalogs question))))

(defn- evaluation-producers [question]
  (vec (mapcat #(get-in % [:producer-catalog :producers])
               (:evaluations question))))

(defn- public-snapshot [ctx run-id question-id trace-id]
  (let [events (vec (h/read-all-events ctx))]
    {:events events
     :run (ontology/get-evolver-run ctx run-id)
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :question (ontology/get-evolution-competency-question
                ctx run-id question-id)
     :replayed-question (replay-question events run-id question-id)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :intake-failures (ontology/get-producer-input-intake-failures ctx run-id)
     :tick (orc/get-tick ctx trace-id)}))

(defn- publish-focal! [ctx seed]
  (let [sheet
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ev9d/review-claimed-producer/focal/" seed)
           (orc/blackboard
            {:evolution-run-id :uuid
             :question-id :uuid
             :producer-id :uuid
             :budget-reservation-id :uuid
             :intervention-id :uuid
             :intervention-started :boolean
             :focal-result :keyword})
           (orc/sequence "start then finish one Review focal"
             (orc/code "reserve and start intervention"
               :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
               :reads [:evolution-run-id :question-id :producer-id]
               :writes [:budget-reservation-id :intervention-id
                        :intervention-started])
             (orc/code "finish focal work without graph growth"
               :fn "ai.obney.orc.ontology.ev9c-close-rejects-question-system-failure-regression-test/finish-focal-work"
               :reads [:intervention-started]
               :writes [:focal-result]))))]
    (ownership/publish! ctx sheet (str "DET-E2E-212 claimed Producer " seed))
    sheet))

(deftest claimed-producer-blocks-review-until-public-completion
  (testing "Review rejects a real claim but does not require catalog exhaustion"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-claimed-producer"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "DET-E2E-212 Question Review claimed Producer"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1
                     :enforcement :enforced})
            scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
          (let [run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                initial-question
                (ontology/get-evolution-competency-question ctx run-id question-id)
                question-text (:question initial-question)
                initial-evaluation (peek (:evaluations initial-question))
                initial-producers
                (vec (get-in initial-evaluation [:producer-catalog :producers]))
                producer (first initial-producers)
                focal-sheet (publish-focal! ctx seed)
                focal-trace (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute ctx focal-sheet
                             {:evolution-run-id run-id
                              :question-id question-id
                              :producer-id (:producer-id producer)}
                             :tick-id focal-trace
                             :parent-tick-id run-trace-id)
                claimed-before
                (public-snapshot ctx run-id question-id focal-trace)
                claimed-question (:question claimed-before)
                intervention
                (one-matching #(= focal-trace (:execution-trace %))
                              (:interventions claimed-question))
                reviewer-id (ownership/stable-uuid [seed :reviewer])
                decision-id (ownership/stable-uuid [seed :decision])
                decided-at "2050-04-05T06:07:08Z"
                reason "Claimed work must settle before this Review decision."
                authorization-requests (atom [])
                review-clock-calls (atom 0)
                review-append-calls (atom 0)
                review-ctx
                (assoc ctx
                       :reviewer-id reviewer-id
                       :ontology-review-authorized?
                       (fn [request]
                         (swap! authorization-requests conj request)
                         (= {:tenant-id (:tenant-id ctx)
                             :reviewer-id reviewer-id
                             :ontology-id ontology-id
                             :run-id run-id
                             :question-id question-id
                             :action
                             :ontology/declare-competency-question-unanswerable}
                            request))
                       :ontology/question-review-now
                       (fn []
                         (swap! review-clock-calls inc)
                         decided-at)
                       :ontology/before-question-review-append!
                       (fn [] (swap! review-append-calls inc)))
                command {:command/id decision-id
                         :run-id run-id
                         :question-id question-id
                         :reason reason}
                rejected-review
                (ontology/declare-competency-question-unanswerable!
                 review-ctx command)
                authorization-count-after-rejection
                (count @authorization-requests)
                clock-count-after-rejection @review-clock-calls
                append-count-after-rejection @review-append-calls
                claimed-after
                (public-snapshot ctx run-id question-id focal-trace)
                claimed-prior-ids
                (set (map :event/id (:events claimed-before)))
                rejection-delta
                (filterv #(not (contains? claimed-prior-ids (:event/id %)))
                         (:events claimed-after))
                rejection-domain-delta
                (filterv #(not= :grain/tx (:event/type %)) rejection-delta)
                rejection-transactions
                (filterv #(= :grain/tx (:event/type %)) rejection-delta)

                evaluation-result
                (#'close-success/evaluate-and-reconcile!
                 ctx (:evaluation fixture) ontology-id run-id question-id
                 question-text focal-trace seed 0)
                completion-result
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly
                         (java.time.Instant/parse "2050-04-06T06:07:08Z")))
                 {:command/id (ownership/stable-uuid [seed :complete])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace})
                completed-before-review
                (public-snapshot ctx run-id question-id focal-trace)
                completed-question (:question completed-before-review)
                completed-latest (peek (:evaluations completed-question))
                successful-review
                (ontology/declare-competency-question-unanswerable!
                 review-ctx command)
                final
                (public-snapshot ctx run-id question-id focal-trace)
                completed-prior-ids
                (set (map :event/id (:events completed-before-review)))
                success-delta
                (filterv #(not (contains? completed-prior-ids (:event/id %)))
                         (:events final))
                success-domain-delta
                (filterv #(not= :grain/tx (:event/type %)) success-delta)
                review-fact
                (one-matching #(and (= review-event (:event/type %))
                                    (= decision-id (:decision-id %)))
                              success-domain-delta)
                raw-producers-before
                (raw-producers claimed-before run-id question-id)
                raw-producers
                (raw-producers final run-id question-id)
                starts
                (filterv #(and (= start-event (:event/type %))
                               (= run-id (:run-id %))
                               (= question-id (:question-id %)))
                         (:events final))
                completions
                (filterv #(and (= completion-event (:event/type %))
                               (= run-id (:run-id %))
                               (= question-id (:question-id %)))
                         (:events final))
                system-failures
                (filterv #(and (= :ontology/execution-failure-recorded
                                  (:event/type %))
                               (= run-id (:run-id %)))
                         (:events final))]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= 4 (count initial-producers)))
            (is (= 4 (count (set (map :producer-id initial-producers)))))
            (is (= {:claimed 1 :available 3}
                   (frequencies (map :status (:producers claimed-question)))))
            (is (= (:producer-id producer)
                   (:producer-id
                    (one-matching #(= :claimed (:status %))
                                  (:producers claimed-question)))))
            (is (= claimed-question
                   (:replayed-question claimed-before)
                   (nested-question (:run claimed-before) question-id)))
            (is (= (producer-statuses (:producers claimed-question))
                   (producer-statuses (catalog-producers claimed-question))
                   (producer-statuses (evaluation-producers claimed-question))))
            (is (= (producer-lifecycle (:producers claimed-question))
                   (producer-lifecycle (catalog-producers claimed-question))
                   (producer-lifecycle (evaluation-producers claimed-question))))
            (is (= 4 (count (:producers claimed-question))
                   (count (catalog-producers claimed-question))
                   (count (evaluation-producers claimed-question))
                   (count raw-producers-before)))
            (is (= 4 (count (set (map :producer-id raw-producers-before)))))
            (is (= {:available 4}
                   (frequencies (map :status raw-producers-before)))
                "immutable Producer facts remain available while projection carries the claim")
            (is (= (set (map :producer-id raw-producers-before))
                   (set (map :producer-id (:producers claimed-question)))))
            (is (= 1 (count (:reservations claimed-before))))
            (is (= {:dimension :cq-interventions :amount 1
                    :execution-trace-id focal-trace}
                   (select-keys (first (:reservations claimed-before))
                                [:dimension :amount :execution-trace-id])))
            (is (= 1 (count starts)))
            (is (= {:intervention-id (:intervention-id intervention)
                    :producer-id (:producer-id producer)
                    :execution-trace-id focal-trace}
                   (select-keys (first starts)
                                [:intervention-id :producer-id
                                 :execution-trace-id])))
            (is (empty? system-failures))

            (is (= ::anom/conflict (::anom/category rejected-review))
                (pr-str rejected-review))
            (is (= "Competency Question has claimed Producer work"
                   (::anom/message rejected-review)))
            (is (= (dissoc claimed-before :events)
                   (dissoc claimed-after :events)))
            (is (= (:events claimed-before)
                   (filterv #(contains? claimed-prior-ids (:event/id %))
                            (:events claimed-after))))
            (is (empty? rejection-domain-delta))
            (is (every? #(set/subset? (:event-ids %) claimed-prior-ids)
                        rejection-transactions))
            (is (empty? (:review-decisions (:question claimed-after))))
            (is (= 1 authorization-count-after-rejection))
            (is (zero? clock-count-after-rejection))
            (is (zero? append-count-after-rejection))

            (is (= :success (get-in evaluation-result [:execution :status]))
                (pr-str evaluation-result))
            (is (nil? (::anom/category (:reconciled evaluation-result)))
                (pr-str evaluation-result))
            (is (nil? (::anom/category completion-result))
                (pr-str completion-result))
            (is (= 1 (count (:events completion-result))))
            (is (= 1 (count completions)))
            (is (= (:intervention-id intervention)
                   (:intervention-id (first completions))))
            (is (not-any? #(= :claimed (:status %))
                          (:producers completed-question)))
            (is (= {:completed 2 :available 6}
                   (frequencies (map :status (:producers completed-question)))))
            (is (= {:completed 1 :available 3}
                   (frequencies
                    (map :status
                         (get-in completed-latest
                                 [:producer-catalog :producers]))))
                "Review succeeds although the exact latest catalog is not exhausted")
            (is (= (producer-statuses (:producers completed-question))
                   (producer-statuses (catalog-producers completed-question))
                   (producer-statuses (evaluation-producers completed-question))))
            (is (= (producer-lifecycle (:producers completed-question))
                   (producer-lifecycle (catalog-producers completed-question))
                   (producer-lifecycle (evaluation-producers completed-question))))
            (is (= 8 (count (:producers completed-question))
                   (count (catalog-producers completed-question))
                   (count (evaluation-producers completed-question))))
            (is (= 8 (count (set (map :producer-id
                                      (:producers completed-question))))))
            (is (= completed-question
                   (:replayed-question completed-before-review)
                   (nested-question (:run completed-before-review) question-id)
                   (one-matching #(= question-id (:question-id %))
                                 (:questions completed-before-review))))
            (is (= {:available 8}
                   (frequencies (map :status raw-producers)))
                "raw Producer facts remain immutable authoring accounts")
            (is (= (set (map :producer-id raw-producers))
                   (set (map :producer-id (:producers completed-question))))
                "raw and projected Producer identities agree exactly")

            (is (= 2 (count @authorization-requests)))
            (is (= 1 @review-clock-calls))
            (is (= 1 @review-append-calls))
            (is (apply = @authorization-requests))
            (is (= {:tenant-id (:tenant-id ctx)
                    :reviewer-id reviewer-id
                    :ontology-id ontology-id
                    :run-id run-id
                    :question-id question-id
                    :action
                    :ontology/declare-competency-question-unanswerable}
                   (first @authorization-requests)))
            (is (nil? (::anom/category successful-review))
                (pr-str successful-review))
            (is (= [review-event] (mapv :event/type success-domain-delta)))
            (is (= (dissoc review-fact :event/id :event/timestamp)
                   (first (:events successful-review))))
            (is (= {:decision-id decision-id
                    :run-id run-id
                    :ontology-id ontology-id
                    :question-id question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at
                    :answerable-by-landed-graph false}
                   (select-keys review-fact
                                [:decision-id :run-id :ontology-id :question-id
                                 :reviewer :decision :reason :decided-at
                                 :answerable-by-landed-graph])))
            (is (= [false false false false]
                   [(:answerable-by-landed-graph successful-review)
                    (get-in final [:question :answerable-by-landed-graph])
                    (get-in final [:replayed-question
                                   :answerable-by-landed-graph])
                    (:answerable-by-landed-graph
                     (nested-question (:run final) question-id))]))
            (is (= (:question final)
                   (:replayed-question final)
                   (nested-question (:run final) question-id)
                   (one-matching #(= question-id (:question-id %))
                                 (:questions final))))
            (is (= (dissoc completed-question
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc (:question final)
                           :review-decisions :answerable-by-landed-graph)))
            (is (= (select-keys completed-before-review
                                [:reservations :intake-failures :tick])
                   (select-keys final
                                [:reservations :intake-failures :tick]))))
          (finally
            (ownership/release-run! scenario)))))))
