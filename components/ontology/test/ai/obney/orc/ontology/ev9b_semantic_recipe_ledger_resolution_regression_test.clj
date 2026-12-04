(ns ai.obney.orc.ontology.ev9b-semantic-recipe-ledger-resolution-regression-test
  "DET-E2E-194 public safeguard for frozen ledger-backed semantic recipes.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; One safeguard inside the still-open obligation:
;; - rule-success.CompleteCompetencyQuestionIntervention

(def semantic-recipe-version "semantic-recipe-v1")
(def completed-at "2041-05-07T08:09:10Z")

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

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %) (:producers question)))

(defn- producer-of-kind [evaluation producer-kind]
  (let [matches
        (filterv #(= producer-kind (:producer-kind %))
                 (get-in evaluation [:producer-catalog :producers]))]
    (when (= 1 (count matches))
      (first matches))))

(defn- raw-event [events event-type id-key id]
  (let [matches
        (filterv #(and (= event-type (:event/type %))
                       (= id (get % id-key)))
                 events)]
    (when (= 1 (count matches))
      (first matches))))

(defn- replay-question [events run-id question-id]
  (some #(when (= question-id (:question-id %)) %)
        (get (reduce read-models/question-evidence* {} events) run-id)))

(defn- update-reference-entry [frontier-event reference f]
  (update frontier-event :eligible-groups
          (fn [entries]
            (mapv (fn [entry]
                    (if (some #{reference} (:occurrence-references entry))
                      (f entry)
                      entry))
                  entries))))

(defn- matching-eligible-entry [frontier-event reference]
  (some #(when (some #{reference} (:occurrence-references %)) %)
        (:eligible-groups frontier-event)))

(defn- replace-frontier-event [events frontier-id f]
  (mapv (fn [event]
          (if (and (= :ontology/producer-input-frontier-recorded
                      (:event/type event))
                   (= frontier-id (:frontier-id event)))
            (f event)
            event))
        events))

(deftest ledger-backed-semantic-recipe-resolution-is-exact-and-fails-closed
  (testing "public completion carries only an exactly resolved frozen ledger recipe"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-semantic-recipe-ledger-resolution"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B semantic recipe ledger resolution"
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
                 (orc/workflow (str "ev9b/semantic-ledger/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish ledger-backed focal work"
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
                   "EV-9B ledger-backed semantic recipe focal fixture")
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
                expected-digest (orc/canonical-content-hash baseline-body)
                events-before-completion (h/read-all-events ctx)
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
                live-later
                (producer-for question-after (:producer-id later-producer))
                replayed-question
                (replay-question events run-id question-id)
                replayed-later
                (producer-for replayed-question (:producer-id later-producer))
                later-frontier-id (:frontier-id later-frontier)
                later-frontier-event
                (raw-event
                 events :ontology/producer-input-frontier-recorded
                 :frontier-id later-frontier-id)
                reference (first (:input-references later-producer))
                referenced-entry
                (matching-eligible-entry later-frontier-event reference)
                cases
                [{:label "a missing frozen occurrence reference fails closed"
                  :expected-body nil
                  :expected-status :available
                  :mutate
                  #(update-reference-entry
                    % reference
                    (fn [entry]
                      (update entry :occurrence-references
                              (fn [references]
                                (vec (remove #{reference} references))))))}
                 {:label "a multiply-resolved frozen occurrence reference fails closed"
                  :expected-body nil
                  :expected-status :available
                  :mutate
                  #(update % :eligible-groups conj referenced-entry)}
                 {:label "a wrong-kind frozen occurrence reference fails closed"
                  :expected-body nil
                  :expected-status :available
                  :mutate
                  #(update-reference-entry
                    % reference (fn [entry]
                                  (assoc entry :kind :candidate-axiom)))}
                 {:label "a wrong-eligibility frozen occurrence reference fails closed"
                  :expected-body nil
                  :expected-status :available
                  :mutate
                  #(update-reference-entry
                    % reference (fn [entry]
                                  (assoc entry :eligible false)))}
                 {:label "stored semantic payload hashes do not define equality"
                  :expected-body later-body
                  :expected-status :completed
                  :mutate
                  #(update-reference-entry
                    % reference
                    (fn [entry]
                      (assoc entry :semantic-payload-hash
                             "stored-hash-is-not-semantic-identity")))}]]
            (is (= :reconcile-attributed-inputs (:producer-kind producer)))
            (is (= :reconcile-attributed-inputs
                   (:producer-kind later-producer)))
            (is (seq (:input-references producer))
                "the selected recipe is genuinely ledger-backed")
            (is (every? #(= 1 (count (frontier-reference-matches
                                      baseline-frontier %)))
                        (:input-references producer))
                "every baseline reference resolves exactly once")
            (is (every? #(= 1 (count (frontier-reference-matches
                                      later-frontier %)))
                        (:input-references later-producer))
                "every later reference resolves exactly once")
            (is (= semantic-recipe-body-keys
                   (set (keys baseline-body))
                   (set (keys later-body))))
            (is (seq (:referenced-inputs baseline-body)))
            (is (= (mapv (fn [reference]
                           (referenced-input
                            (:producer-kind producer)
                            baseline-frontier reference))
                         (:input-references producer))
                   (:referenced-inputs baseline-body))
                "the independent body preserves ordered exact frozen facts")
            (is (and (not (identical? baseline-body later-body))
                     (= baseline-body later-body)))
            (is (and (not (identical? baseline-bytes later-bytes))
                     (java.util.Arrays/equals
                      ^bytes baseline-bytes ^bytes later-bytes)))
            (is (= [semantic-recipe-version semantic-recipe-version]
                   [(:semantic-recipe-version producer)
                    (:semantic-recipe-version later-producer)]))
            (is (= [expected-digest expected-digest]
                   [(:semantic-recipe-digest producer)
                    (:semantic-recipe-digest later-producer)]))
            (is (= [semantic-recipe-version expected-digest]
                   [(:semantic-recipe-version baseline-producer-event)
                    (:semantic-recipe-digest baseline-producer-event)]))
            (is (= [semantic-recipe-version expected-digest]
                   [(:semantic-recipe-version later-producer-event)
                    (:semantic-recipe-digest later-producer-event)]))
            (is (= [semantic-recipe-version expected-digest]
                   [(:semantic-recipe-version intervention)
                    (:semantic-recipe-digest intervention)]
                   [(:semantic-recipe-version intervention-event)
                    (:semantic-recipe-digest intervention-event)]))
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (= :available (:status later-producer)))
            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= [:ontology/competency-question-intervention-completed]
                   (mapv :event/type (:events completion)))
                "the public command records only the durable completion fact")
            (is (= :completed (:status live-later))
                "the live public projection carries the exact ledger recipe")
            (is (= :completed (:status replayed-later))
                "durable replay reconstructs and carries the exact ledger recipe")
            (is (= expected-digest
                   (:semantic-recipe-digest replayed-later)))

            (doseq [{:keys [label mutate expected-body expected-status]} cases]
              (testing label
                (let [mutated-events
                      (replace-frontier-event events later-frontier-id mutate)
                      mutated-question
                      (replay-question mutated-events run-id question-id)
                      mutated-later
                      (producer-for
                       mutated-question (:producer-id later-producer))
                      mutated-evaluation
                      (some #(when (= (:evaluation-id later-evaluation)
                                      (:evaluation-id %)) %)
                            (:evaluations mutated-question))
                      mutated-frontier
                      (:producer-input-frontier mutated-evaluation)
                      reconstructed
                      (semantic-recipe-body mutated-later mutated-frontier)]
                  (is (not= events mutated-events)
                      "the case changes the exact later frozen frontier")
                  (is (= expected-body reconstructed)
                      "the independent oracle classifies the frozen history")
                  (is (= expected-status (:status mutated-later))
                      "the replayed projection must fail closed on malformed resolution")))))
          (finally
            (ownership/release-run! scenario)))))))
