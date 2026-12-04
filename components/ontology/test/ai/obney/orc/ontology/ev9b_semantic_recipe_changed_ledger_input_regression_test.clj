(ns ai.obney.orc.ontology.ev9b-semantic-recipe-changed-ledger-input-regression-test
  "DET-E2E-194 safeguard: changed immutable ledger input is distinct work.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; One safeguard inside the still-open obligation:
;; - rule-success.CompleteCompetencyQuestionIntervention

(def semantic-recipe-version "semantic-recipe-v1")
(def completed-at "2041-05-09T10:11:12Z")

(def semantic-recipe-body-keys
  #{:version :run-id :question-id :evidence-gap :producer-kind :behavior-id
    :behavior-version :scope :input-references :referenced-inputs})

(def ledger-kinds
  {:reconcile-attributed-inputs #{:accepted-concept :attributed-relationship}
   :apply-axioms #{:candidate-axiom}})

(defn- value-reference? [reference]
  (and (string? reference)
       (some #(str/starts-with? reference %)
             ["source-pass/" "container/" "model-spec-revision/"])))

(defn- frontier-reference-matches [frontier reference]
  (into []
        (mapcat
         (fn [{:keys [entry] :as candidate}]
           (keep #(when (= reference %) candidate)
                 (:occurrence-references entry))))
        (concat
         (map (fn [entry] {:entry entry :expected-eligibility true})
              (:eligible-groups frontier))
         (map (fn [entry] {:entry entry :expected-eligibility false})
              (:ineligible-occurrences frontier)))))

(defn- referenced-input [producer-kind frontier reference]
  (let [matches (frontier-reference-matches frontier reference)]
    (when (= 1 (count matches))
      (let [{:keys [entry expected-eligibility]} (first matches)]
        (when (and (= expected-eligibility (:eligible entry))
                   (contains? (get ledger-kinds producer-kind #{})
                              (:kind entry)))
          {:reference reference
           :kind (:kind entry)
           :canonical-payload (:canonical-payload entry)
           :eligible (:eligible entry)
           :ineligibility-reason (:ineligibility-reason entry)})))))

(defn- semantic-recipe-body [producer frontier]
  (when (and (= semantic-recipe-version
                (:semantic-recipe-version producer))
             (map? frontier)
             (vector? (:eligible-groups frontier))
             (vector? (:ineligible-occurrences frontier)))
    (let [references (vec (:input-references producer))
          resolved
          (mapv (fn [reference]
                  (if (value-reference? reference)
                    ::value-reference
                    (referenced-input
                     (:producer-kind producer) frontier reference)))
                references)]
      (when (every? some? resolved)
        {:version semantic-recipe-version
         :run-id (:run producer)
         :question-id (:question producer)
         :evidence-gap (:evidence-gap producer)
         :producer-kind (:producer-kind producer)
         :behavior-id (:behavior-id producer)
         :behavior-version (:behavior-version producer)
         :scope (:scope producer)
         :input-references references
         :referenced-inputs
         (vec (remove #{::value-reference} resolved))}))))

(defn- producer-of-kind [evaluation producer-kind]
  (let [matches
        (filterv #(= producer-kind (:producer-kind %))
                 (get-in evaluation [:producer-catalog :producers]))]
    (when (= 1 (count matches))
      (first matches))))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- raw-event [events event-type id-key id]
  (let [matches
        (filterv #(and (= event-type (:event/type %))
                       (= id (get % id-key)))
                 events)]
    (when (= 1 (count matches))
      (first matches))))

(defn- raw-ledger-reference-event [events reference]
  (let [matches
        (filterv
         #(or (and (= :ontology/accepted-draft-contribution-recorded
                      (:event/type %))
                   (= reference (:contribution-id %)))
              (and (= :ontology/attributed-relationship-draft-recorded
                      (:event/type %))
                   (= reference (:relationship-draft-id %))))
         events)]
    (when (= 1 (count matches))
      (first matches))))

(defn- replay-question [events run-id question-id]
  (some #(when (= question-id (:question-id %)) %)
        (get (reduce read-models/question-evidence* {} events) run-id)))

(defn changed-input! [ctx fixture scenario seed]
  (let [run-id (:run-id scenario)
        pass (first (ontology/get-source-passes ctx run-id))
        model-output
        (first (filter #(= (:pass-id pass) (:pass %))
                       (ontology/get-attributed-model-outputs ctx run-id)))
        trace-id (ownership/stable-uuid [seed :changed-ledger-extraction])
        extracted
        (orc/execute
         ctx (:extraction fixture)
         {:source-pass-id (:pass-id pass)
          :container-key "alpha"
          :fixture-key :second-alpha
          :model-spec-revision-id (:model-spec-revision model-output)
          :model-spec p4/accepted-model-spec}
         :tick-id trace-id
         :parent-tick-id (get-in scenario [:run :execution-trace-id]))
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (ownership/stable-uuid [seed :changed-ledger-attempt])
              :pass-id (:pass-id pass)
              :container-key "alpha"
              :execution-trace-id trace-id})
        attempt
        (first
         (filter #(= trace-id (:execution-trace-id %))
                 (:extraction-attempts
                  (first
                   (filter #(= (:pass-id pass) (:pass-id %))
                           (ontology/get-source-passes ctx run-id))))))
        drafts-result
        (when attempt
          (ontology/reconcile-attributed-concept-drafts!
           ctx {:command/id (ownership/stable-uuid [seed :changed-ledger-drafts])
                :attempt-id (:attempt-id attempt)}))]
    {:trace-id trace-id
     :extracted extracted
     :attempt-result attempt-result
     :attempt attempt
     :drafts-result drafts-result}))

(deftest changed-ledger-backed-canonical-input-remains-available
  (testing "immutable cumulative ledger input is part of exact semantic identity"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-semantic-recipe-changed-ledger-input"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B changed ledger-backed semantic recipe"
                   :scope :custom}))
            run-budget
            (update p5/budget :limits conj
                    {:dimension :cq-interventions
                     :amount 1
                     :enforcement :enforced})
            scenario
            (ownership/start-run! ctx fixture ontology-id seed run-budget)]
        (try
          (let [_baseline
                (ownership/settle-and-evaluate!
                 ctx fixture ontology-id seed scenario)
                run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                question-before
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                baseline-evaluation (peek (:evaluations question-before))
                producer
                (producer-of-kind
                 baseline-evaluation :reconcile-attributed-inputs)
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/changed-ledger/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish changed-ledger focal work"
                     (orc/code "reserve and start intervention"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                       :reads [:evolution-run-id :question-id :producer-id]
                       :writes [:budget-reservation-id :intervention-id
                                :intervention-started])
                     (orc/code "finish focal work"
                       :fn "ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test/finish-focal-work"
                       :reads [:intervention-started]
                       :writes [:focal-result]))))
                _ (ownership/publish!
                   ctx focal-sheet
                   "EV-9B changed ledger-backed semantic recipe focal fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id run-id
                  :question-id question-id
                  :producer-id (:producer-id producer)}
                 :tick-id focal-trace-id
                 :parent-tick-id (get-in scenario [:run :execution-trace-id]))
                question-started
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                intervention (first (:interventions question-started))
                changed-input (changed-input! ctx fixture scenario seed)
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
                 ctx {:command/id
                      (ownership/stable-uuid
                       [seed :resulting-evaluation-command])
                      :run-id run-id
                      :question-id question-id
                      :execution-trace-id evaluation-trace-id})
                question-before-completion
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                later-evaluation (peek (:evaluations question-before-completion))
                later-producer
                (producer-of-kind
                 later-evaluation :reconcile-attributed-inputs)
                baseline-frontier (:producer-input-frontier baseline-evaluation)
                later-frontier (:producer-input-frontier later-evaluation)
                baseline-body (semantic-recipe-body producer baseline-frontier)
                later-body (semantic-recipe-body later-producer later-frontier)
                baseline-bytes (orc/canonical-content-bytes baseline-body)
                later-bytes (orc/canonical-content-bytes later-body)
                baseline-reference-set (set (:input-references producer))
                later-reference-set (set (:input-references later-producer))
                new-references
                (filterv #(not (contains? baseline-reference-set %))
                         (:input-references later-producer))
                baseline-payload-set
                (set (map :canonical-payload (:referenced-inputs baseline-body)))
                new-referenced-inputs
                (filterv #(contains? (set new-references) (:reference %))
                         (:referenced-inputs later-body))
                events-before-completion (h/read-all-events ctx)
                new-reference-events
                (mapv #(raw-ledger-reference-event
                        events-before-completion %)
                      new-references)
                baseline-frontier-event
                (raw-event
                 events-before-completion
                 :ontology/producer-input-frontier-recorded
                 :frontier-id (:frontier-id baseline-frontier))
                later-frontier-event
                (raw-event
                 events-before-completion
                 :ontology/producer-input-frontier-recorded
                 :frontier-id (:frontier-id later-frontier))
                baseline-producer-event
                (raw-event
                 events-before-completion
                 :ontology/competency-question-producer-recorded
                 :producer-id (:producer-id producer))
                later-producer-event
                (raw-event
                 events-before-completion
                 :ontology/competency-question-producer-recorded
                 :producer-id (:producer-id later-producer))
                intervention-event
                (raw-event
                 events-before-completion
                 :ontology/competency-question-intervention-started
                 :intervention-id (:intervention-id intervention))
                completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly (java.time.Instant/parse completed-at)))
                 {:command/id (ownership/stable-uuid [seed :complete])
                  :run-id run-id
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})
                events (h/read-all-events ctx)
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                live-baseline
                (producer-for question-after (:producer-id producer))
                live-later
                (producer-for question-after (:producer-id later-producer))
                live-intervention
                (intervention-for question-after (:intervention-id intervention))
                replayed-question
                (replay-question events run-id question-id)
                replayed-baseline
                (producer-for replayed-question (:producer-id producer))
                replayed-later
                (producer-for replayed-question (:producer-id later-producer))
                completion-events
                (filterv
                 #(and (= :ontology/competency-question-intervention-completed
                           (:event/type %))
                       (= (:intervention-id intervention)
                          (:intervention-id %)))
                 events)]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= :success (get-in changed-input [:extracted :status]))
                (pr-str changed-input))
            (is (nil? (::anom/category (:attempt-result changed-input)))
                (pr-str changed-input))
            (is (uuid? (get-in changed-input [:attempt :attempt-id])))
            (is (nil? (::anom/category (:drafts-result changed-input)))
                (pr-str changed-input))
            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (= 2 (count (:evaluations question-before-completion))))
            (is (= (:evaluation-id reconciled)
                   (:evaluation later-producer)))

            (is (= [:reconcile-attributed-inputs
                    :reconcile-attributed-inputs]
                   [(:producer-kind producer)
                    (:producer-kind later-producer)]))
            (is (seq (:input-references producer))
                "the baseline recipe is genuinely ledger-backed")
            (is (= (vec (:input-references producer))
                   (filterv baseline-reference-set
                            (:input-references later-producer)))
                "immutable earlier references retain their relative order")
            (is (set/subset? baseline-reference-set later-reference-set)
                "the cumulative ledger never mutates or removes earlier references")
            (is (= 2 (count new-references))
                "the lawful second extraction contributes one Concept and one Relationship reference")
            (is (every? uuid? new-references))
            (is (every? some? new-reference-events)
                "each new semantic reference names one real durable domain fact")
            (is (= #{:ontology/accepted-draft-contribution-recorded
                     :ontology/attributed-relationship-draft-recorded}
                   (set (map :event/type new-reference-events))))
            (is (= (set new-references)
                   (set (map :reference new-referenced-inputs))))
            (is (every? #(not (contains? baseline-payload-set
                                        (:canonical-payload %)))
                        new-referenced-inputs)
                "the new immutable references carry genuinely new canonical payloads")
            (is (every? #(= 1 (count (frontier-reference-matches
                                      later-frontier %)))
                        new-references)
                "every added ledger reference resolves exactly once")
            (is (= [(:eligible-groups baseline-frontier)
                    (:ineligible-occurrences baseline-frontier)
                    (:frontier-digest baseline-frontier)]
                   [(:eligible-groups baseline-frontier-event)
                    (:ineligible-occurrences baseline-frontier-event)
                    (:frontier-digest baseline-frontier-event)]))
            (is (= [(:eligible-groups later-frontier)
                    (:ineligible-occurrences later-frontier)
                    (:frontier-digest later-frontier)]
                   [(:eligible-groups later-frontier-event)
                    (:ineligible-occurrences later-frontier-event)
                    (:frontier-digest later-frontier-event)]))

            (is (= semantic-recipe-body-keys
                   (set (keys baseline-body))
                   (set (keys later-body))))
            (is (= (dissoc baseline-body :input-references :referenced-inputs)
                   (dissoc later-body :input-references :referenced-inputs))
                "all semantic recipe coordinates outside immutable ledger input stay equal")
            (is (= #{:input-references :referenced-inputs}
                   (into #{}
                         (filter #(not= (get baseline-body %)
                                        (get later-body %)))
                         semantic-recipe-body-keys))
                "only the ordered ledger identities and their exact frozen facts differ")
            (is (not= baseline-body later-body))
            (is (and (not (identical? baseline-bytes later-bytes))
                     (not (java.util.Arrays/equals
                           ^bytes baseline-bytes ^bytes later-bytes)))
                "independently canonicalized recipe bytes differ")
            (is (= semantic-recipe-version
                   (:semantic-recipe-version producer)
                   (:semantic-recipe-version later-producer)))
            (is (= [(orc/canonical-content-hash baseline-body)
                    (orc/canonical-content-hash later-body)]
                   [(:semantic-recipe-digest producer)
                    (:semantic-recipe-digest later-producer)]))
            (is (not= (:semantic-recipe-digest producer)
                      (:semantic-recipe-digest later-producer)))
            (is (not= (:producer-id producer) (:producer-id later-producer))
                "Producer identity remains evaluation-scoped")
            (is (not= (:input-digest producer) (:input-digest later-producer))
                "input digest remains evaluation-scoped")
            (is (= [(:semantic-recipe-version producer)
                    (:semantic-recipe-digest producer)]
                   [(:semantic-recipe-version baseline-producer-event)
                    (:semantic-recipe-digest baseline-producer-event)]
                   [(:semantic-recipe-version intervention)
                    (:semantic-recipe-digest intervention)]
                   [(:semantic-recipe-version intervention-event)
                    (:semantic-recipe-digest intervention-event)]))
            (is (= [(:semantic-recipe-version later-producer)
                    (:semantic-recipe-digest later-producer)]
                   [(:semantic-recipe-version later-producer-event)
                    (:semantic-recipe-digest later-producer-event)]))
            (is (= :available (:status later-producer)))

            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= [:ontology/competency-question-intervention-completed]
                   (mapv :event/type (:events completion)))
                "Complete records only the durable completion domain fact")
            (is (= 1 (count completion-events)))
            (is (= :completed (:status live-baseline)))
            (is (= :available (:status live-later))
                "changed canonical ledger input remains available live")
            (is (= completed-at (:completed-at live-intervention)))
            (is (= :completed (:status replayed-baseline)))
            (is (= :available (:status replayed-later))
                "durable reducer replay preserves changed canonical work"))
          (finally
            (ownership/release-run! scenario)))))))
