(ns ai.obney.orc.ontology.ev9b-intervention-progress-target-specific-regression-test
  "EV-9B public tracer for target-specific completed Intervention progress.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
             :as start]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test
             :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m]))

;; Obligation propagated by this one vertical tracer:
;; - invariant.CompetencyQuestionProgressIsTargetSpecific

(def completed-at "2041-06-07T08:09:10Z")

(defn finish-targeted-focal-work [_]
  {:focal-result :success})

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- producer-occurrences [question producer-id]
  (filterv
   #(= producer-id (:producer-id %))
   (concat
    (:producers question)
    (mapcat :producers (:producer-catalogs question))
    (mapcat
     (fn [evaluation]
       (concat (:producers evaluation)
               (get-in evaluation [:producer-catalog :producers])))
     (:evaluations question)))))

(defn- evaluation-lineage [question]
  (mapv
   (fn [evaluation]
     (-> (select-keys
          evaluation
          [:evaluation-id :run :question :verdict :evidence-gap
           :execution-trace :evaluated-at :input-frontier
           :producer-input-frontier])
         (assoc :producer-catalog
                (select-keys
                 (:producer-catalog evaluation)
                 [:catalog-id :run :question :evaluation :input-frontier-id
                  :policy-id :policy-version :input-digest :result-digest
                  :created-at :input-frontier :exclusions]))))
   (:evaluations question)))

(defn- event-schema-valid? [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (m/validate schema (dissoc event :event/id :event/timestamp))))

(defn- run-one-attributed-extraction!
  [ctx fixture run-id run-root-id focal-trace-id pass model-output ordinal]
  (let [trace-id
        (ownership/stable-uuid [:ev9b-target-progress :focal-extraction ordinal])
        fixture-key (if (= 1 ordinal) :first-alpha-2 :first-alpha-1)
        execution
        (orc/execute
         ctx (:extraction fixture)
         {:source-pass-id (:pass-id pass)
          :container-key "alpha"
          :fixture-key fixture-key
          :model-spec-revision-id (:model-spec-revision model-output)
          :model-spec p4/accepted-model-spec}
         :tick-id trace-id
         :parent-tick-id focal-trace-id)
        attempt-command-id
        (ownership/stable-uuid [:ev9b-target-progress :attempt ordinal])
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id attempt-command-id
              :pass-id (:pass-id pass)
              :container-key "alpha"
              :execution-trace-id trace-id})
        attempt
        (some #(when (= trace-id (:execution-trace-id %)) %)
              (:extraction-attempts
               (first (filter (comp #{(:pass-id pass)} :pass-id)
                              (ontology/get-source-passes ctx run-id)))))
        draft-command-id
        (ownership/stable-uuid [:ev9b-target-progress :drafts ordinal])
        drafts-result
        (ontology/reconcile-attributed-concept-drafts!
         ctx {:command/id draft-command-id :attempt-id (:attempt-id attempt)})
        contributions-before-retry
        (ontology/get-accepted-draft-contributions ctx run-id)
        attempt-retry
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id attempt-command-id
              :pass-id (:pass-id pass)
              :container-key "alpha"
              :execution-trace-id trace-id})
        drafts-retry
        (ontology/reconcile-attributed-concept-drafts!
         ctx {:command/id draft-command-id :attempt-id (:attempt-id attempt)})
        contributions-after-retry
        (ontology/get-accepted-draft-contributions ctx run-id)]
    {:trace-id trace-id
     :execution execution
     :attempt-result attempt-result
     :attempt attempt
     :drafts-result drafts-result
     :attempt-retry attempt-retry
     :drafts-retry drafts-retry
     :contributions-before-retry contributions-before-retry
     :contributions-after-retry contributions-after-retry
     :run-root-id run-root-id}))

(deftest completed-progress-counts-only-focal-descendant-concepts
  (testing "completion keeps immutable target bindings and excludes sibling growth"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-intervention-target-specific-progress"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B target-specific progress" :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1
                     :enforcement :enforced})
            scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (let [_baseline
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                run-root-id (get-in scenario [:run :execution-trace-id])
                question-id (get-in scenario [:question :question-id])
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                baseline-evaluation (peek (:evaluations question-before))
                producer (first (get-in baseline-evaluation
                                        [:producer-catalog :producers]))
                baseline-contributions
                (ontology/get-accepted-draft-contributions ctx run-id)
                baseline-concept-ids (set (map :concept baseline-contributions))
                pass (first (ontology/get-source-passes ctx run-id))
                model-output
                (first (ontology/get-attributed-model-outputs ctx run-id))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/intervention/target-progress/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish target-specific focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "finish targeted focal work"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-progress-target-specific-regression-test/finish-targeted-focal-work"
                       :reads [:intervention-started]
                       :writes [:focal-result]))))
                _ (ownership/publish!
                   ctx focal-sheet "EV-9B target-specific progress fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer)}
                 :tick-id focal-trace-id
                 :parent-tick-id run-root-id)
                question-started
                (ontology/get-evolution-competency-question ctx run-id question-id)
                intervention (first (:interventions question-started))
                reservations-before (ontology/get-budget-reservations ctx run-id)
                first-extraction
                (run-one-attributed-extraction!
                 ctx fixture run-id run-root-id focal-trace-id
                 pass model-output 1)
                second-extraction
                (run-one-attributed-extraction!
                 ctx fixture run-id run-root-id focal-trace-id
                 pass model-output 2)
                contributions-before-completion
                (ontology/get-accepted-draft-contributions ctx run-id)
                focal-contributions
                (filterv
                 (fn [contribution]
                   (let [draft
                         (some #(when (= (:draft contribution) (:draft-id %)) %)
                               (ontology/get-concept-drafts ctx run-id))
                         attempt-id (:attempt draft)]
                     (contains? #{(get-in first-extraction [:attempt :attempt-id])
                                  (get-in second-extraction [:attempt :attempt-id])}
                                attempt-id)))
                 contributions-before-completion)
                focal-concept-ids (set (map :concept focal-contributions))
                evaluation-trace-id
                (ownership/stable-uuid [seed :resulting-evaluation])
                evaluation-result
                (orc/execute
                 ctx (:evaluation fixture)
                 {:ontology-id ontology-id
                  :question-text (:question question-started)}
                 :tick-id evaluation-trace-id
                 :parent-tick-id focal-trace-id)
                reconciled
                (ontology/reconcile-competency-question-evaluation!
                 ctx {:command/id (ownership/stable-uuid
                                    [seed :resulting-evaluation-command])
                      :run-id run-id
                      :question-id question-id
                      :execution-trace-id evaluation-trace-id})
                question-before-completion
                (ontology/get-evolution-competency-question ctx run-id question-id)
                run-before-completion (ontology/get-evolver-run ctx run-id)
                producer-occurrences-before
                (producer-occurrences question-before-completion
                                      (:producer-id producer))
                immutable-ticks-before
                (into {}
                      (map (fn [trace-id] [trace-id (orc/get-tick ctx trace-id)]))
                      [focal-trace-id evaluation-trace-id
                       (:trace-id first-extraction)
                       (:trace-id second-extraction)])
                completion-command-id (ownership/stable-uuid [seed :complete])
                completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly (java.time.Instant/parse completed-at)))
                 {:command/id completion-command-id
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})
                question-after
                (ontology/get-evolution-competency-question ctx run-id question-id)
                completed (intervention-for question-after
                                            (:intervention-id intervention))
                resulting-evaluation (peek (:evaluations question-after))
                producers (producer-occurrences question-after
                                                (:producer-id producer))
                completion-events
                (filterv
                 #(and (= :ontology/competency-question-intervention-completed
                           (:event/type %))
                       (= (:intervention-id intervention) (:intervention-id %)))
                 (h/read-all-events ctx))
                completion-event (first completion-events)
                returned-event (first (:events completion))
                raw-contributions
                (filterv #(and (= :ontology/accepted-draft-contribution-recorded
                                   (:event/type %))
                               (= run-id (:run %)))
                         (h/read-all-events ctx))
                contributions-after
                (ontology/get-accepted-draft-contributions ctx run-id)
                tenantless-completion
                (ontology/complete-competency-question-intervention!
                 (dissoc ctx :tenant-id)
                 {:command/id (ownership/stable-uuid [seed :tenantless-complete])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= [:completed :success run-root-id]
                   ((juxt :status :root-status :parent-tick-id)
                    (orc/get-tick ctx focal-trace-id))))
            (doseq [extraction [first-extraction second-extraction]]
              (is (= :success (get-in extraction [:execution :status]))
                  (pr-str extraction))
              (is (nil? (::anom/category (:attempt-result extraction)))
                  (pr-str extraction))
              (is (nil? (::anom/category (:drafts-result extraction)))
                  (pr-str extraction))
              (is (nil? (::anom/category (:attempt-retry extraction)))
                  (pr-str extraction))
              (is (nil? (::anom/category (:drafts-retry extraction)))
                  (pr-str extraction))
              (is (empty? (:events (:attempt-retry extraction))))
              (is (empty? (:events (:drafts-retry extraction))))
              (is (= focal-trace-id
                     (:parent-tick-id
                      (orc/get-tick ctx (:trace-id extraction)))))
              (is (= (:contributions-before-retry extraction)
                     (:contributions-after-retry extraction))
                  "exact public retries cannot duplicate an accepted occurrence"))

            (is (= 1 (count baseline-contributions))
                "the settled baseline owns one accepted sibling contribution")
            (is (= 2 (count focal-contributions)) (pr-str focal-contributions))
            (is (= 2 (count focal-concept-ids))
                "progress counts stable Concept identities, not authored payload groups")
            (is (empty? (set/intersection baseline-concept-ids
                                          focal-concept-ids)))
            (is (= 3 (count contributions-before-completion)))
            (is (= 3 (count raw-contributions)))
            (is (= (set (map :contribution-id contributions-before-completion))
                   (set (map :contribution-id raw-contributions))))
            (is (= (set (map #(select-keys %
                                           [:contribution-id :draft :concept
                                            :model-spec-revision :accepted-at :run])
                             contributions-before-completion))
                   (set (map #(select-keys %
                                           [:contribution-id :draft :concept
                                            :model-spec-revision :accepted-at :run])
                             raw-contributions)))
                "the accepted-contribution projection is the exact durable evidence")

            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (= evaluation-trace-id (:execution-trace resulting-evaluation)))
            (is (= [focal-trace-id :completed :success]
                   ((juxt :parent-tick-id :status :root-status)
                    (orc/get-tick ctx evaluation-trace-id))))

            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= 1 (count (:events completion))) (pr-str completion))
            (is (= 1 (count completion-events)))
            (is (event-schema-valid? completion-event)
                (pr-str completion-event))
            (is (= #{[:ontology ontology-id]
                     [:evolution-run run-id]
                     [:competency-question question-id]
                     [:competency-question-producer (:producer-id producer)]
                     [:evolution-budget-reservation (:reservation intervention)]
                     [:competency-question-intervention
                      (:intervention-id intervention)]
                     [:competency-question-evaluation
                      (:evaluation-id resulting-evaluation)]
                     [:command completion-command-id]
                     [:tick focal-trace-id]}
                   (:event/tags completion-event)))
            (is (= (dissoc completion-event :event/id :event/timestamp)
                   returned-event)
                "the returned appendable fact and landed domain fact agree")
            (is (= {:intervention-id (:intervention-id intervention)
                    :run-id run-id
                    :question-id question-id
                    :producer-id (:producer-id producer)
                    :reservation-id (:reservation intervention)
                    :execution-trace-id focal-trace-id
                    :resulting-evaluation-id (:evaluation-id resulting-evaluation)
                    :resulting-verdict (:verdict resulting-evaluation)
                    :new-distinct-concepts 2
                    :completed-at completed-at}
                   (select-keys
                    completion-event
                    [:intervention-id :run-id :question-id :producer-id
                     :reservation-id :execution-trace-id
                     :resulting-evaluation-id :resulting-verdict
                     :new-distinct-concepts :completed-at])))
            (is (= {:intervention-id (:intervention-id intervention)
                    :run-id run-id
                    :question-id question-id
                    :resulting-verdict (:verdict resulting-evaluation)
                    :new-distinct-concepts 2
                    :completed-at completed-at}
                   (select-keys completion
                                [:intervention-id :run-id :question-id
                                 :resulting-verdict :new-distinct-concepts
                                 :completed-at])))
            (is (= {:resulting-verdict (:verdict resulting-evaluation)
                    :new-distinct-concepts 2
                    :completed-at completed-at}
                   (select-keys completed
                                [:resulting-verdict :new-distinct-concepts
                                 :completed-at])))

            (is (= (select-keys
                    intervention
                    [:run :question :baseline-evaluation :producer :reservation
                     :evidence-gap :producer-kind :behavior-id :behavior-version
                     :scope :input-references :input-digest :baseline-verdict
                     :execution-trace :started-at])
                   (select-keys
                    completed
                    [:run :question :baseline-evaluation :producer :reservation
                     :evidence-gap :producer-kind :behavior-id :behavior-version
                     :scope :input-references :input-digest :baseline-verdict
                     :execution-trace :started-at])))
            (is (= question-id (:question completed)))
            (is (= (:evaluation-id baseline-evaluation)
                   (:baseline-evaluation completed)))
            (is (= (:evidence-gap producer) (:evidence-gap completed)))
            (is (= (:producer-kind producer) (:producer-kind completed)))
            (is (= (:behavior-id producer) (:behavior-id completed)))
            (is (= (:behavior-version producer) (:behavior-version completed)))
            (is (= (:scope producer) (:scope completed)))
            (is (= (:input-digest producer) (:input-digest completed)))
            (is (seq producers))
            (is (every? #(= :completed (:status %)) producers))
            (is (= (mapv #(dissoc % :status) producer-occurrences-before)
                   (mapv #(dissoc % :status) producers))
                "completion changes only the Producer lifecycle in every navigation")
            (is (= (select-keys question-before-completion
                                [:question-id :run :question])
                   (select-keys question-after
                                [:question-id :run :question])))
            (is (= (evaluation-lineage question-before-completion)
                   (evaluation-lineage question-after)))
            (is (= (select-keys
                    run-before-completion
                    [:run-id :ontology-id :execution-id :execution-trace-id
                     :goal :sources :budget :retrieval-profile :mandatory-stages
                     :question-producer-policy-id
                     :question-producer-policy-version :started-at :lifecycle])
                   (select-keys
                    (ontology/get-evolver-run ctx run-id)
                    [:run-id :ontology-id :execution-id :execution-trace-id
                     :goal :sources :budget :retrieval-profile :mandatory-stages
                     :question-producer-policy-id
                     :question-producer-policy-version :started-at :lifecycle]))
                "completion preserves the owning run's immutable identity and policy")
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx run-id)))
            (is (= contributions-before-completion contributions-after)
                "Complete derives progress without rewriting contribution evidence")
            (is (= immutable-ticks-before
                   (into {}
                         (map (fn [trace-id]
                                [trace-id (orc/get-tick ctx trace-id)]))
                         (keys immutable-ticks-before)))
                "completion leaves focal, Evaluation, and contribution-attempt ticks unchanged")
            (is (= ::anom/forbidden (::anom/category tenantless-completion)))
            (is (empty? (:events tenantless-completion)))
            (is (= 1 (count completion-events))
                "tenantless dispatch cannot reach storage"))
          (finally
            (ownership/release-run! scenario)))))))
