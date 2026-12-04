(ns ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test
  "EV-9B public tracer for one evidence-derived successful Intervention completion.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
             :as start]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-success.CompleteCompetencyQuestionIntervention

(def completed-at "2041-05-06T07:08:09Z")

(def semantic-recipe-version "semantic-recipe-v1")

(def semantic-recipe-keys
  [:producer-kind :behavior-id :behavior-version :scope :input-references])

(def semantic-recipe-fields
  [:semantic-recipe-version :semantic-recipe-digest])

(def semantic-recipe-body-keys
  #{:version :run-id :question-id :evidence-gap :producer-kind :behavior-id
    :behavior-version :scope :input-references :referenced-inputs})

(defn- ledger-reference-set [evaluation]
  (->> (concat (get-in evaluation [:producer-input-frontier :eligible-groups])
               (get-in evaluation
                       [:producer-input-frontier :ineligible-occurrences]))
       (mapcat :occurrence-references)
       set))

(defn- semantic-recipe-body
  "Independent oracle for the canonical semantic body. This tracer deliberately
   selects the lawful remodel candidate whose Source-pass/Container references
   are not Producer-input-ledger occurrence references, so referenced-inputs is
   exactly empty. Ledger exact-resolution, ambiguity and collision cases remain
  separate pending tracers."
  [producer referenced-inputs]
  {:version semantic-recipe-version
   :run-id (:run producer)
   :question-id (:question producer)
   :evidence-gap (:evidence-gap producer)
   :producer-kind (:producer-kind producer)
   :behavior-id (:behavior-id producer)
   :behavior-version (:behavior-version producer)
   :scope (:scope producer)
   :input-references (vec (:input-references producer))
   :referenced-inputs (vec referenced-inputs)})

(defn finish-focal-work [_]
  {:focal-result :success})

(defn- intervention-for [question intervention-id]
  (some #(when (= intervention-id (:intervention-id %)) %)
        (:interventions question)))

(defn- producer-for [question producer-id]
  (some #(when (= producer-id (:producer-id %)) %)
        (:producers question)))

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

(deftest terminal-focal-evidence-completes-one-intervention
  (testing "completion derives its verdict, descendant Concept count, and time"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-intervention-complete-success"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B intervention completion" :scope :custom}))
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
                question-id (get-in scenario [:question :question-id])
                question-before
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                baseline-evaluation (peek (:evaluations question-before))
                producer (first (get-in baseline-evaluation
                                        [:producer-catalog :producers]))
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/intervention/complete/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish focal work"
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
                   ctx focal-sheet "EV-9B successful focal completion fixture")
                focal-trace-id (ownership/stable-uuid [seed :focal])
                focal-result
                (orc/execute
                 ctx focal-sheet
                 {:evolution-run-id (:run-id scenario)
                  :question-id question-id
                  :producer-id (:producer-id producer)}
                 :tick-id focal-trace-id
                 :parent-tick-id (get-in scenario [:run :execution-trace-id]))
                question-started
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                intervention (first (:interventions question-started))
                reservations-before
                (ontology/get-budget-reservations ctx (:run-id scenario))
                contributions-before
                (ontology/get-accepted-draft-contributions
                 ctx (:run-id scenario))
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
                      (ownership/stable-uuid [seed :resulting-evaluation-command])
                      :run-id (:run-id scenario)
                      :question-id question-id
                      :execution-trace-id evaluation-trace-id})
                question-before-completion
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                later-evaluation (peek (:evaluations question-before-completion))
                later-exact-recipe-producers
                (filterv
                 #(= (select-keys producer [:producer-kind :scope])
                     (select-keys % [:producer-kind :scope]))
                 (get-in later-evaluation [:producer-catalog :producers]))
                later-exact-recipe-producer
                (first later-exact-recipe-producers)
                baseline-ledger-references
                (ledger-reference-set baseline-evaluation)
                later-ledger-references
                (ledger-reference-set later-evaluation)
                baseline-recipe-body (semantic-recipe-body producer [])
                later-recipe-body
                (semantic-recipe-body later-exact-recipe-producer [])
                baseline-recipe-bytes
                (orc/canonical-content-bytes baseline-recipe-body)
                later-recipe-bytes
                (orc/canonical-content-bytes later-recipe-body)
                expected-semantic-recipe-digest
                (orc/canonical-content-hash baseline-recipe-body)
                events-before-completion (h/read-all-events ctx)
                completion
                (ontology/complete-competency-question-intervention!
                 (assoc ctx :ontology/intervention-completion-now
                        (constantly (java.time.Instant/parse completed-at)))
                 {:command/id (ownership/stable-uuid [seed :complete])
                  :run-id (:run-id scenario)
                  :question-id question-id
                  :intervention-id (:intervention-id intervention)
                  :execution-trace-id focal-trace-id})
                question-after
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario) question-id)
                completed
                (intervention-for question-after (:intervention-id intervention))
                completed-producer
                (producer-for question-after (:producer-id producer))
                completed-producer-occurrences
                (filterv
                 #(= (:producer-id producer) (:producer-id %))
                 (concat
                  (:producers question-after)
                  (mapcat :producers (:producer-catalogs question-after))
                  (mapcat
                   (fn [evaluation]
                     (concat (:producers evaluation)
                             (get-in evaluation
                                     [:producer-catalog :producers])))
                   (:evaluations question-after))))
                resulting-evaluation (peek (:evaluations question-after))
                completed-later-producer
                (producer-for question-after
                              (:producer-id later-exact-recipe-producer))
                events-after-completion (h/read-all-events ctx)
                prior-event-ids (set (map :event/id events-before-completion))
                appended-events
                (filterv #(not (contains? prior-event-ids (:event/id %)))
                         events-after-completion)
                completion-events
                (filterv
                 #(and (= :ontology/competency-question-intervention-completed
                           (:event/type %))
                       (= (:intervention-id intervention) (:intervention-id %)))
                 events-after-completion)
                completion-event (first completion-events)
                completion-transaction
                (some #(when (= :grain/tx (:event/type %)) %) appended-events)
                focal-tick (orc/get-tick ctx focal-trace-id)
                evaluation-tick (orc/get-tick ctx evaluation-trace-id)
                replayed-question
                (some
                 #(when (= question-id (:question-id %)) %)
                 (get
                  (reduce read-models/question-evidence* {}
                          (h/read-all-events ctx))
                  (:run-id scenario)))
                replayed-later-producer
                (producer-for replayed-question
                              (:producer-id later-exact-recipe-producer))
                contributions-after
                (ontology/get-accepted-draft-contributions
                 ctx (:run-id scenario))]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= [:completed :success]
                   ((juxt :status :root-status) focal-tick)))
            (is (= [:completed :success focal-trace-id]
                   ((juxt :status :root-status :parent-tick-id)
                    evaluation-tick)))
            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (uuid? (:evaluation-id reconciled)))
            (is (not= (:evaluation-id baseline-evaluation)
                      (:evaluation-id resulting-evaluation)))
            (is (= evaluation-trace-id
                   (:execution-trace resulting-evaluation)))
            (is (= (:run-id scenario) (:run resulting-evaluation)))
            (is (= question-id (:question resulting-evaluation)))
            (is (and (= 1 (count later-exact-recipe-producers))
                     (= (:evaluation-id reconciled)
                        (:evaluation later-exact-recipe-producer)))
                "one and only one matching occurrence belongs to the causal later evaluation")
            (is (not= (:producer-id producer)
                      (:producer-id later-exact-recipe-producer))
                "Producer identity remains evaluation-scoped")
            (is (= (select-keys producer semantic-recipe-keys)
                   (select-keys later-exact-recipe-producer
                                semantic-recipe-keys))
                "the two occurrences differ in no semantic recipe coordinate")
            (is (= :remodel-and-extract (:producer-kind producer))
                "this first tracer lawfully uses the fixture's non-ledger-backed candidate")
            (is (empty? (set/intersection
                         baseline-ledger-references
                         (set (:input-references producer))))
                "the baseline recipe has no ledger-backed reference to resolve")
            (is (empty? (set/intersection
                         later-ledger-references
                         (set (:input-references later-exact-recipe-producer))))
                "the later recipe has no ledger-backed reference to resolve")
            (is (not= (:input-digest producer)
                      (:input-digest later-exact-recipe-producer))
                "input digest remains evaluation-scoped rather than semantic identity")
            (is (= #{:producer-id :evaluation :catalog :input-digest}
                   (into #{}
                         (filter
                          (fn [key]
                            (not= (get producer key)
                                  (get later-exact-recipe-producer key))))
                         (concat (keys producer)
                                 (keys later-exact-recipe-producer))))
                "only evaluation-scoped identities and the derived digest differ")
            (is (= [semantic-recipe-version semantic-recipe-version]
                   [(:semantic-recipe-version producer)
                    (:semantic-recipe-version later-exact-recipe-producer)])
                "both occurrences expose the independently fixed v1 semantic recipe version")
            (is (= [expected-semantic-recipe-digest
                    expected-semantic-recipe-digest]
                   [(:semantic-recipe-digest producer)
                    (:semantic-recipe-digest later-exact-recipe-producer)])
                "both occurrences expose the independently recomputed semantic recipe digest")
            (is (and (= semantic-recipe-body-keys
                        (set (keys baseline-recipe-body))
                        (set (keys later-recipe-body)))
                     (not (identical? baseline-recipe-body later-recipe-body))
                     (= baseline-recipe-body later-recipe-body))
                "independently reconstructed complete semantic recipe bodies are value-identical")
            (is (and (not (identical? baseline-recipe-bytes later-recipe-bytes))
                     (java.util.Arrays/equals
                      ^bytes baseline-recipe-bytes ^bytes later-recipe-bytes))
                "independently reconstructed canonical recipe byte arrays are distinct but byte-identical")
            (is (= (zipmap semantic-recipe-fields
                           (map producer semantic-recipe-fields))
                   (select-keys intervention semantic-recipe-fields))
                "the Intervention freezes the baseline Producer semantic identity")
            (is (= :available (:status later-exact-recipe-producer))
                "the later occurrence exists and is still available before completion")

            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= 1 (count (:events completion))) (pr-str completion))
            (is (= [1
                    [:ontology/competency-question-intervention-completed
                     :grain/tx]
                    #{(:event/id completion-event)}]
                   [(count completion-events)
                    (mapv :event/type appended-events)
                    (:event-ids completion-transaction)])
                "the completion fact is the sole durable domain cause and owns its transaction")
            (is (= :ontology/competency-question-intervention-completed
                   (get-in completion [:events 0 :event/type])))
            (is (= {:intervention-id (:intervention-id intervention)
                    :run-id (:run-id scenario)
                    :question-id question-id
                    :producer-id (:producer-id producer)
                    :reservation-id (:reservation intervention)
                    :execution-trace-id focal-trace-id
                    :resulting-evaluation-id (:evaluation-id reconciled)
                    :resulting-verdict (:verdict resulting-evaluation)
                    :new-distinct-concepts 0
                    :completed-at completed-at}
                   (select-keys
                    completion-event
                    [:intervention-id :run-id :question-id :producer-id
                     :reservation-id :execution-trace-id
                     :resulting-evaluation-id :resulting-verdict
                     :new-distinct-concepts :completed-at]))
                "the event links the exact focal trace, resulting evaluation, and server-derived count")
            (is (= {:intervention-id (:intervention-id intervention)
                    :run-id (:run-id scenario)
                    :question-id question-id
                    :resulting-verdict (:verdict resulting-evaluation)
                    :new-distinct-concepts 0
                    :completed-at completed-at}
                   (select-keys completion
                                [:intervention-id :run-id :question-id
                                 :resulting-verdict :new-distinct-concepts
                                 :completed-at])))
            (is (= {:resulting-verdict (:verdict resulting-evaluation)
                    :new-distinct-concepts 0
                    :completed-at completed-at}
                   (select-keys completed
                                 [:resulting-verdict :new-distinct-concepts
                                  :completed-at])))
            (is (= :completed (:status completed-producer)))
            (is (= :completed (:status completed-later-producer))
                "public projection carries completion to the later exact-semantic-recipe occurrence")
            (is (= :completed (:status replayed-later-producer))
                "replay derives carry-forward solely from the durable completion and frozen facts")
            (is (seq completed-producer-occurrences))
            (is (every? #(= :completed (:status %))
                        completed-producer-occurrences)
                "every public navigation of the claimed Producer advances together")
            (is (= (evaluation-lineage question-before-completion)
                   (evaluation-lineage question-after))
                "completion preserves the already-recorded evaluation lineage")

            (is (= (select-keys intervention
                                [:intervention-id :run :question
                                 :baseline-evaluation :producer :reservation
                                 :evidence-gap :producer-kind :behavior-id
                                 :behavior-version :scope :input-references
                                 :input-digest :semantic-recipe-version
                                 :semantic-recipe-digest
                                 :baseline-verdict :execution-trace
                                 :started-at])
                   (select-keys completed
                                [:intervention-id :run :question
                                 :baseline-evaluation :producer :reservation
                                 :evidence-gap :producer-kind :behavior-id
                                 :behavior-version :scope :input-references
                                 :input-digest :semantic-recipe-version
                                 :semantic-recipe-digest
                                 :baseline-verdict :execution-trace
                                 :started-at])))
            (is (= reservations-before
                   (ontology/get-budget-reservations ctx (:run-id scenario))))
            (is (= contributions-before contributions-after)
                "zero is the exact count because no accepted Concept contribution descends from the focal trace")
            (is (= 0 (:new-distinct-concepts completed))))
          (finally
            (ownership/release-run! scenario)))))))
