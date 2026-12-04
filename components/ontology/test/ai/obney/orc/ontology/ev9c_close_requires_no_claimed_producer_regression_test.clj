(ns ai.obney.orc.ontology.ev9c-close-requires-no-claimed-producer-regression-test
  "DET-E2E-202 public tracer for Close guard .6: no Question Producer remains
   claimed, even when the exact latest frozen catalog is fully exhausted."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9c-close-requires-no-verdict-improvement-regression-test
             :as verdict-guard]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.6

(def close-event :ontology/competency-question-unanswerable-recorded)
(def completion-event
  :ontology/competency-question-intervention-completed)
(def evaluation-event :ontology/competency-question-evaluated)

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- semantic-recipe-coordinate [producer]
  (select-keys producer
               [:producer-kind :behavior-id :behavior-version :scope
                :input-references :semantic-recipe-version
                :semantic-recipe-digest]))

(defn- producer-statuses [producers]
  (into {} (map (juxt :producer-id :status)) producers))

(defn- catalog-producers [question]
  (vec (mapcat :producers (:producer-catalogs question))))

(defn- evaluation-producers [question]
  (vec (mapcat #(get-in % [:producer-catalog :producers])
               (:evaluations question))))

(defn- public-snapshot [ctx run-id question-id trace-ids]
  {:events (vec (h/read-all-events ctx))
   :run (ontology/get-evolver-run ctx run-id)
   :questions (ontology/get-evolution-competency-questions ctx run-id)
   :question
   (ontology/get-evolution-competency-question ctx run-id question-id)
   :reservations (ontology/get-budget-reservations ctx run-id)
   :intake (ontology/get-producer-input-intake-failures ctx run-id)
   :ticks (into {}
                (map (fn [trace-id]
                       [trace-id (orc/get-tick ctx trace-id)]))
                trace-ids)})

(deftest automatic-close-rejects-any-older-claimed-producer
  (testing "an older claim blocks Close even though the exact latest catalog is exhausted"
    (h/with-async-test-context [ctx]
      (let [seed "ev9c-close-no-claimed-producer"
            fixture0 (ownership/publish-fixtures! ctx seed)
            unknown-sheet (#'verdict-guard/evaluation-sheet! ctx seed :unknown)
            fixture (assoc fixture0 :evaluation unknown-sheet)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9C Close requires no claimed Producer"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 5
                     :enforcement :enforced})
            scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
          (let [run-id (:run-id scenario)
                run-trace-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                baseline-question
                (ontology/get-evolution-competency-question ctx run-id question-id)
                question-text (:question baseline-question)
                baseline-evaluation (peek (:evaluations baseline-question))
                baseline-producers
                (vec (get-in baseline-evaluation [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9c/close-claimed/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish claimed-Producer focal work"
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
                                      "EV-9C claimed-Producer Close fixture")
                baseline-traces
                (mapv #(ownership/stable-uuid [seed :baseline-focal %])
                      (range (count baseline-producers)))
                baseline-focal-results
                (mapv
                 (fn [producer trace-id]
                   (orc/execute ctx focal-sheet
                                {:evolution-run-id run-id
                                 :question-id question-id
                                 :producer-id (:producer-id producer)}
                                :tick-id trace-id
                                :parent-tick-id run-trace-id))
                 baseline-producers baseline-traces)
                question-after-baseline-starts
                (ontology/get-evolution-competency-question ctx run-id question-id)
                baseline-interventions
                (mapv
                 (fn [trace-id]
                   (one-matching #(= trace-id (:execution-trace %))
                                 (:interventions question-after-baseline-starts)))
                 baseline-traces)
                baseline-evaluation-results
                (mapv
                 (fn [ordinal trace-id]
                   (#'verdict-guard/evaluate-and-reconcile!
                    ctx unknown-sheet ontology-id run-id question-id question-text
                    trace-id seed ordinal))
                 (range (count baseline-traces)) baseline-traces)
                completed-baseline-results
                (mapv
                 (fn [ordinal]
                   (let [intervention (nth baseline-interventions ordinal)
                         trace-id (nth baseline-traces ordinal)]
                     (ontology/complete-competency-question-intervention!
                      (assoc ctx :ontology/intervention-completion-now
                             (constantly
                              (java.time.Instant/parse
                               (format "2046-10-%02dT11:12:13Z" (+ 10 ordinal)))))
                      {:command/id
                       (ownership/stable-uuid [seed :complete-baseline ordinal])
                       :run-id run-id
                       :question-id question-id
                       :intervention-id (:intervention-id intervention)
                       :execution-trace-id trace-id})))
                 [1 2 3])
                question-before-later-start
                (ontology/get-evolution-competency-question ctx run-id question-id)
                latest-before-later (peek (:evaluations question-before-later-start))
                held-baseline-producer (first baseline-producers)
                later-producer
                (one-matching
                 #(= (semantic-recipe-coordinate held-baseline-producer)
                     (semantic-recipe-coordinate %))
                 (get-in latest-before-later [:producer-catalog :producers]))
                later-trace (ownership/stable-uuid [seed :later-focal])
                later-focal-result
                (orc/execute ctx focal-sheet
                             {:evolution-run-id run-id
                              :question-id question-id
                              :producer-id (:producer-id later-producer)}
                             :tick-id later-trace
                             :parent-tick-id run-trace-id)
                question-after-later-start
                (ontology/get-evolution-competency-question ctx run-id question-id)
                later-intervention
                (one-matching #(= later-trace (:execution-trace %))
                              (:interventions question-after-later-start))
                later-evaluation-result
                (#'verdict-guard/evaluate-and-reconcile!
                 ctx unknown-sheet ontology-id run-id question-id question-text
                 later-trace seed :later)
                later-completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly
                         (java.time.Instant/parse "2046-10-20T11:12:13Z")))
                 {:command/id (ownership/stable-uuid [seed :complete-later])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id later-intervention)
                  :execution-trace-id later-trace})
                all-traces (into baseline-traces [later-trace])
                rejected-before
                (public-snapshot ctx run-id question-id all-traces)
                rejected-question (:question rejected-before)
                latest-evaluation (peek (:evaluations rejected-question))
                latest-producers
                (get-in latest-evaluation [:producer-catalog :producers])
                held-producer
                (one-matching #(= (:producer-id held-baseline-producer)
                                  (:producer-id %))
                              (:producers rejected-question))
                claimed-producers
                (filterv #(= :claimed (:status %))
                         (:producers rejected-question))
                rejected-nested
                (one-matching #(= question-id (:question-id %))
                              (:questions (:run rejected-before)))
                rejected-replayed
                (replay-question (:events rejected-before) run-id question-id)
                rejected-producer-statuses
                (producer-statuses (:producers rejected-question))
                all-interventions (:interventions rejected-question)
                all-reservations (:reservations rejected-before)
                producer-events
                (filterv #(and (= :ontology/competency-question-producer-recorded
                                  (:event/type %))
                               (= run-id (:run-id %))
                               (= question-id (:question-id %)))
                         (:events rejected-before))
                catalog-events
                (filterv #(and (= :ontology/competency-question-producer-catalog-recorded
                                  (:event/type %))
                               (= run-id (:run-id %))
                               (= question-id (:question-id %)))
                         (:events rejected-before))
                start-events
                (filterv #(and (= :ontology/competency-question-intervention-started
                                  (:event/type %))
                               (= run-id (:run-id %))
                               (= question-id (:question-id %)))
                         (:events rejected-before))
                completion-events-before-resolution
                (filterv #(and (= completion-event (:event/type %))
                               (= run-id (:run-id %))
                               (= question-id (:question-id %)))
                         (:events rejected-before))
                semantic-groups
                (vals (group-by semantic-recipe-coordinate
                                (:producers rejected-question)))
                raw-producers-by-catalog
                (group-by :catalog-id producer-events)
                public-catalog-by-id
                (into {} (map (juxt :catalog-id identity))
                      (:producer-catalogs rejected-question))
                close-command
                {:command/id (ownership/stable-uuid [seed :close])
                 :run-id run-id
                 :question-id question-id
                 :intervention-id (:intervention-id later-intervention)}
                rejected-close
                (ontology/close-unanswerable-competency-question!
                 ctx close-command)
                rejected-after
                (public-snapshot ctx run-id question-id all-traces)
                events-after-rejection (:events rejected-after)
                rejected-close-events
                (filterv #(and (= close-event (:event/type %))
                               (= run-id (:run-id %)))
                         events-after-rejection)
                events-before-resolution events-after-rejection
                held-intervention (first baseline-interventions)
                held-completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly
                         (java.time.Instant/parse "2046-10-21T11:12:13Z")))
                 {:command/id (ownership/stable-uuid [seed :complete-held])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id held-intervention)
                  :execution-trace-id (first baseline-traces)})
                events-after-resolution (vec (h/read-all-events ctx))
                resolution-domain-delta
                (filterv #(not (contains? (set (map :event/id events-before-resolution))
                                          (:event/id %)))
                         events-after-resolution)
                resolution-completion
                (one-matching #(= completion-event (:event/type %))
                              resolution-domain-delta)
                resolution-transactions
                (filterv #(and (= :grain/tx (:event/type %))
                               (contains? (:event-ids %)
                                          (:event/id resolution-completion)))
                         resolution-domain-delta)
                resolved-question
                (ontology/get-evolution-competency-question ctx run-id question-id)
                resolved-latest (peek (:evaluations resolved-question))
                resolved-run (ontology/get-evolver-run ctx run-id)
                resolved-nested
                (one-matching #(= question-id (:question-id %))
                              (:questions resolved-run))
                resolved-replayed
                (replay-question events-after-resolution run-id question-id)
                successful-close
                (ontology/close-unanswerable-competency-question!
                 ctx close-command)
                final-events (vec (h/read-all-events ctx))
                final-question
                (ontology/get-evolution-competency-question ctx run-id question-id)
                final-run (ontology/get-evolver-run ctx run-id)
                final-nested
                (one-matching #(= question-id (:question-id %))
                              (:questions final-run))
                final-replayed
                (replay-question final-events run-id question-id)
                final-close-events
                (filterv #(and (= close-event (:event/type %))
                               (= run-id (:run-id %)))
                         final-events)
                system-failures
                (filterv #(and (= :ontology/execution-failure-recorded
                                  (:event/type %))
                               (= run-id (:run-id %)))
                         final-events)]
            (is (= close-success/expected-v1-producer-rows
                   (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                         baseline-producers)))
            (is (= 4 (count (set (map :producer-id baseline-producers)))))
            (is (every? #(= :success (:status %)) baseline-focal-results)
                (pr-str baseline-focal-results))
            (is (= :success (:status later-focal-result))
                (pr-str later-focal-result))
            (is (every? #(and (= :success (get-in % [:execution :status]))
                              (nil? (::anom/category (:reconciled %))))
                        baseline-evaluation-results)
                (pr-str baseline-evaluation-results))
            (is (and (= :success
                        (get-in later-evaluation-result [:execution :status]))
                     (nil? (::anom/category
                            (:reconciled later-evaluation-result))))
                (pr-str later-evaluation-result))
            (is (every? #(and (nil? (::anom/category %))
                              (= 1 (count (:events %))))
                        completed-baseline-results)
                (pr-str completed-baseline-results))
            (is (and (nil? (::anom/category later-completion))
                     (= 1 (count (:events later-completion))))
                (pr-str later-completion))
            (is (= 5 (count (set (map :intervention-id
                                      (:interventions rejected-question))))))
            (is (= 5 (count (set all-traces))))
            (is (= all-traces (mapv :execution-trace all-interventions)))
            (is (= (into (mapv :producer-id baseline-producers)
                         [(:producer-id later-producer)])
                   (mapv :producer all-interventions)))
            (is (= 5 (count all-reservations)))
            (is (= (set all-traces)
                   (set (map :execution-trace-id all-reservations))))
            (is (every? #(= {:dimension :cq-interventions :amount 1}
                            (select-keys % [:dimension :amount]))
                        all-reservations))
            (is (= (set (map :reservation-id all-reservations))
                   (set (map :reservation all-interventions))))
            (is (= 5 (count start-events)))
            (is (= (set (map :intervention-id all-interventions))
                   (set (map :intervention-id start-events))))
            (is (= (set (map :producer all-interventions))
                   (set (map :producer-id start-events))))
            (is (= 4 (count completion-events-before-resolution)))
            (is (= (set (concat
                         (map :intervention-id
                              (map #(nth baseline-interventions %) [1 2 3]))
                         [(:intervention-id later-intervention)]))
                   (set (map :intervention-id
                             completion-events-before-resolution))))
            (is (not (contains? (set (map :intervention-id
                                          completion-events-before-resolution))
                                (:intervention-id (first baseline-interventions)))))
            (is (= 6 (count (:evaluations rejected-question)))
                "baseline plus four baseline-focal results plus the later result")
            (is (= 6 (count (:producer-catalogs rejected-question))
                       (count catalog-events)))
            (is (= 24 (count (:producers rejected-question))
                        (count producer-events)
                        (count (set (map :producer-id
                                         (:producers rejected-question))))))
            (is (= (:producer-catalogs rejected-question)
                   (mapv :producer-catalog (:evaluations rejected-question))))
            (is (= rejected-producer-statuses
                   (producer-statuses (catalog-producers rejected-question))
                   (producer-statuses (evaluation-producers rejected-question))))
            (is (= 4 (count semantic-groups)))
            (is (every? #(= 6 (count %)) semantic-groups))
            (is (every? #(= 6 (count (set (map :producer-id %))))
                        semantic-groups))
            (is (every? #(= 6 (count (set (map :input-digest %))))
                        semantic-groups)
                "each exact semantic recipe retains six Evaluation-bound input identities")
            (is (= (frequencies (map :status (:producers rejected-question)))
                   {:claimed 1 :available 3 :completed 20}))
            (is (= rejected-question rejected-nested rejected-replayed))
            (is (every?
                 (fn [catalog-event]
                   (let [catalog (get public-catalog-by-id
                                      (:catalog-id catalog-event))
                         raw-producers (get raw-producers-by-catalog
                                            (:catalog-id catalog-event))]
                     (and catalog
                          (= (select-keys catalog
                                          [:catalog-id :run :question :evaluation
                                           :input-frontier-id :policy-id
                                           :policy-version :input-digest
                                           :result-digest :created-at])
                             {:catalog-id (:catalog-id catalog-event)
                              :run (:run-id catalog-event)
                              :question (:question-id catalog-event)
                              :evaluation (:evaluation-id catalog-event)
                              :input-frontier-id (:input-frontier-id catalog-event)
                              :policy-id (:policy-id catalog-event)
                              :policy-version (:policy-version catalog-event)
                              :input-digest (:input-digest catalog-event)
                              :result-digest (:result-digest catalog-event)
                              :created-at (:created-at catalog-event)})
                          (re-matches #"[0-9a-f]{64}" (:result-digest catalog))
                          (= 4 (count raw-producers))
                          (= (set (map :producer-id (:producers catalog)))
                             (set (map :producer-id raw-producers))))))
                 catalog-events)
                "every public frozen catalog has one exact raw catalog and four raw members")
            (is (= (:trace-id later-evaluation-result)
                   (:execution-trace latest-evaluation)))
            (is (= (:evaluation-id latest-evaluation)
                   (:resulting-evaluation-id (first (:events later-completion)))))
            (is (= 0
                   (:new-distinct-concepts
                    (one-matching #(= (:intervention-id later-intervention)
                                      (:intervention-id %))
                                  (:interventions rejected-question)))))
            (is (= :unknown
                   (:baseline-verdict later-intervention)
                   (:resulting-verdict
                    (one-matching #(= (:intervention-id later-intervention)
                                      (:intervention-id %))
                                  (:interventions rejected-question)))))
            (is (= 1 (count claimed-producers)) (pr-str claimed-producers))
            (is (= (:producer-id held-baseline-producer)
                   (:producer-id held-producer)))
            (is (= :claimed (:status held-producer)))
            (is (= 4 (count latest-producers)))
            (is (= close-success/expected-v1-producer-rows
                   (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                         latest-producers)))
            (is (every? #(= :completed (:status %)) latest-producers)
                "the exact latest frozen catalog is exhausted despite the older claim")
            (is (= {:available 1 :completed 3}
                   (frequencies
                    (map :status
                         (get raw-producers-by-catalog
                              (get-in latest-evaluation
                                      [:producer-catalog :catalog-id])))))
                "raw latest Producer facts preserve authoring status while completion is projected")
            (is (= (semantic-recipe-coordinate held-baseline-producer)
                   (semantic-recipe-coordinate later-producer)))
            (is (not= (:producer-id held-baseline-producer)
                      (:producer-id later-producer)))
            (is (empty? (:intake rejected-before)))
            (is (empty? system-failures))

            (is (= ::anom/conflict (::anom/category rejected-close))
                (pr-str rejected-close))
            (is (= "Competency question is not eligible for automatic Close: question-has-claimed-producer"
                   (::anom/message rejected-close)))
            (is (= rejected-before rejected-after)
                "rejected Close preserves the full raw and public aggregate")
            (is (empty? rejected-close-events))

            (is (nil? (::anom/category held-completion))
                (pr-str held-completion))
            (is (= 1 (count (:events held-completion))))
            (is (= completion-event
                   (:event/type (first (:events held-completion)))))
            (is (= 1 (count (filter #(= completion-event (:event/type %))
                                    resolution-domain-delta)))
                (pr-str resolution-domain-delta))
            (is (= (:intervention-id held-intervention)
                   (:intervention-id resolution-completion)))
            (is (= 1 (count resolution-transactions))
                (pr-str resolution-domain-delta))
            (is (empty? (filter #(contains? #{evaluation-event close-event}
                                             (:event/type %))
                                resolution-domain-delta))
                "the control changes only the held Intervention/Producer lifecycle")
            (is (= latest-evaluation resolved-latest)
                "resolving the older claim does not replace the Close target's latest Evaluation")
            (is (= resolved-question resolved-nested resolved-replayed))
            (is (not-any? #(= :claimed (:status %))
                          (:producers resolved-question)))
            (is (= {:completed 24}
                   (frequencies (map :status (:producers resolved-question)))))
            (is (= (producer-statuses (:producers resolved-question))
                   (producer-statuses (catalog-producers resolved-question))
                   (producer-statuses (evaluation-producers resolved-question))))
            (is (every? #(= :completed (:status %))
                        (get-in resolved-latest [:producer-catalog :producers])))

            (is (nil? (::anom/category successful-close))
                (pr-str successful-close))
            (is (= 1 (count (:events successful-close))))
            (is (= 1 (count final-close-events)))
            (is (= (:intervention-id later-intervention)
                   (:intervention-id (first final-close-events))))
            (is (= [false false false false]
                   [(:answerable-by-landed-graph successful-close)
                    (:answerable-by-landed-graph (first final-close-events))
                    (:answerable-by-landed-graph final-question)
                    (:answerable-by-landed-graph final-replayed)]))
            (is (= final-question final-nested final-replayed))
            (is (= (dissoc resolved-question :answerable-by-landed-graph)
                   (dissoc final-question :answerable-by-landed-graph))))
          (finally
            (ownership/release-run! scenario)))))))
