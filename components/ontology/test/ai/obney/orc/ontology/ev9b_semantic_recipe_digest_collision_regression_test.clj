(ns ai.obney.orc.ontology.ev9b-semantic-recipe-digest-collision-regression-test
  "DET-E2E-194 safeguard: a semantic digest collision is not recipe equality.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-complete-success-regression-test
             :as complete]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test
             :as start]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; One safeguard inside the still-open obligation:
;; - rule-success.CompleteCompetencyQuestionIntervention

(def semantic-recipe-version "semantic-recipe-v1")
(def changed-evidence-gap
  "The same Question now has different canonical evidence needs.")
(def collision-digest
  (str "sha256:" (apply str (repeat 64 "c"))))
(def completed-at "2041-05-08T09:10:11Z")

(def semantic-recipe-body-keys
  #{:version :run-id :question-id :evidence-gap :producer-kind :behavior-id
    :behavior-version :scope :input-references :referenced-inputs})

(defn- ledger-reference-set [evaluation]
  (->> (concat (get-in evaluation [:producer-input-frontier :eligible-groups])
               (get-in evaluation
                       [:producer-input-frontier :ineligible-occurrences]))
       (mapcat :occurrence-references)
       set))

(defn evaluate-question-with-changed-gap [{:keys [inputs]}]
  {:ontology-id (:ontology-id inputs)
   :cq-verdict [{:cq-index 0
                 :cq-text (:question-text inputs)
                 :verdict :fail
                 :gaps [changed-evidence-gap]}]})

(defn- semantic-recipe-body [producer]
  {:version semantic-recipe-version
   :run-id (:run producer)
   :question-id (:question producer)
   :evidence-gap (:evidence-gap producer)
   :producer-kind (:producer-kind producer)
   :behavior-id (:behavior-id producer)
   :behavior-version (:behavior-version producer)
   :scope (:scope producer)
   :input-references (vec (:input-references producer))
   :referenced-inputs []})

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

(defn- replay-question [events run-id question-id]
  (some #(when (= question-id (:question-id %)) %)
        (get (reduce read-models/question-evidence* {} events) run-id)))

(defn- with-collision-digests
  [events baseline-producer-id later-producer-id intervention-id]
  (mapv
   (fn [event]
     (cond
       (and (= :ontology/competency-question-producer-recorded
               (:event/type event))
            (contains? (set [baseline-producer-id later-producer-id])
                       (:producer-id event)))
       (assoc event :semantic-recipe-digest collision-digest)

       (and (= :ontology/competency-question-intervention-started
               (:event/type event))
            (= intervention-id (:intervention-id event)))
       (assoc event :semantic-recipe-digest collision-digest)

       :else event))
   events))

(defn- without-semantic-recipe-digests [events]
  (mapv #(dissoc % :semantic-recipe-digest) events))

(deftest equal-semantic-digests-do-not-override-unequal-canonical-bodies
  (testing "exact canonical recipe bytes, not the digest, decide equivalence"
    (h/with-async-test-context [ctx]
      (let [seed "ev9b-semantic-recipe-digest-collision"
            fixture (ownership/publish-fixtures! ctx seed)
            changed-evaluation
            (ownership/code-sheet!
             ctx (str "ev9b/semantic-collision/evaluate/" seed)
             "ai.obney.orc.ontology.ev9b-semantic-recipe-digest-collision-regression-test/evaluate-question-with-changed-gap"
             {:ontology-id :uuid
              :question-text :string
              :cq-verdict
              [:vector [:map {:closed false}
                        [:cq-index :int]
                        [:cq-text :string]
                        [:verdict [:enum :pass :fail :unknown]]]]}
             [:ontology-id :question-text]
             [:ontology-id :cq-verdict])
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9B semantic recipe digest collision"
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
                (producer-of-kind baseline-evaluation :remodel-and-extract)
                focal-sheet
                (orc/build-workflow!
                 ctx
                 (orc/workflow (str "ev9b/semantic-collision/focal/" seed)
                   (orc/blackboard
                    {:evolution-run-id :uuid
                     :question-id :uuid
                     :producer-id :uuid
                     :budget-reservation-id :uuid
                     :intervention-id :uuid
                     :intervention-started :boolean
                     :focal-result :keyword})
                   (orc/sequence "start then finish collision focal work"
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
                   "EV-9B semantic recipe collision focal fixture")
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
                (ownership/stable-uuid [seed :changed-evaluation])
                evaluation-result
                (orc/execute
                 ctx changed-evaluation
                 {:ontology-id ontology-id
                  :question-text (:question question-started)}
                 :tick-id evaluation-trace-id
                 :parent-tick-id focal-trace-id)
                reconciled
                (ontology/reconcile-competency-question-evaluation!
                 ctx {:command/id
                      (ownership/stable-uuid [seed :changed-evaluation-command])
                      :run-id run-id
                      :question-id question-id
                      :execution-trace-id evaluation-trace-id})
                question-before-completion
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                later-evaluation
                (peek (:evaluations question-before-completion))
                later-producer
                (producer-of-kind later-evaluation :remodel-and-extract)
                baseline-body (semantic-recipe-body producer)
                later-body (semantic-recipe-body later-producer)
                baseline-bytes (orc/canonical-content-bytes baseline-body)
                later-bytes (orc/canonical-content-bytes later-body)
                baseline-real-digest
                (orc/canonical-content-hash baseline-body)
                later-real-digest
                (orc/canonical-content-hash later-body)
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
                live-baseline
                (producer-for question-after (:producer-id producer))
                live-later
                (producer-for question-after (:producer-id later-producer))
                live-intervention
                (intervention-for question-after (:intervention-id intervention))
                replayed-question
                (replay-question events run-id question-id)
                replayed-later
                (producer-for replayed-question (:producer-id later-producer))
                collided-events
                (with-collision-digests
                  events (:producer-id producer) (:producer-id later-producer)
                  (:intervention-id intervention))
                collision-hash-inputs (atom [])
                collided-question
                ;; No semantic-recipe-specific hash capability exists. Scope the
                ;; deterministic collision to replay of the completion reducer;
                ;; the real command journey and every unrelated hash stay real.
                (with-redefs
                  [orc/canonical-content-hash
                   (fn [body]
                     (swap! collision-hash-inputs conj body)
                     collision-digest)]
                  (replay-question collided-events run-id question-id))
                collided-baseline
                (producer-for collided-question (:producer-id producer))
                collided-later
                (producer-for collided-question (:producer-id later-producer))
                collided-intervention
                (intervention-for collided-question
                                  (:intervention-id intervention))
                completion-events
                (filterv
                 #(and (= :ontology/competency-question-intervention-completed
                           (:event/type %))
                       (= (:intervention-id intervention)
                          (:intervention-id %)))
                 events)]
            (is (= :success (:status focal-result)) (pr-str focal-result))
            (is (= :success (:status evaluation-result))
                (pr-str evaluation-result))
            (is (nil? (::anom/category reconciled)) (pr-str reconciled))
            (is (= 2 (count (:evaluations question-before-completion))))
            (is (= (:evaluation-id reconciled)
                   (:evaluation later-producer)))
            (is (= [:remodel-and-extract :remodel-and-extract]
                   [(:producer-kind producer) (:producer-kind later-producer)]))
            (is (not-any? (ledger-reference-set baseline-evaluation)
                          (:input-references producer))
                "the baseline body legitimately has no ledger-backed reference")
            (is (not-any? (ledger-reference-set later-evaluation)
                          (:input-references later-producer))
                "the later body legitimately has no ledger-backed reference")
            (is (not= (:producer-id producer) (:producer-id later-producer))
                "Producer identity remains evaluation-scoped")
            (is (not= (:input-digest producer) (:input-digest later-producer))
                "input digest remains evaluation-scoped")
            (is (= [semantic-recipe-version semantic-recipe-version]
                   [(:semantic-recipe-version producer)
                    (:semantic-recipe-version later-producer)]))
            (is (= semantic-recipe-body-keys
                   (set (keys baseline-body))
                   (set (keys later-body))))
            (is (= #{:evidence-gap}
                   (into #{}
                         (filter #(not= (get baseline-body %)
                                        (get later-body %)))
                         semantic-recipe-body-keys))
                "the real later evaluation changes exactly one canonical recipe field")
            (is (= [p5/evidence-gap changed-evidence-gap]
                   [(:evidence-gap baseline-body) (:evidence-gap later-body)]))
            (is (not= baseline-body later-body))
            (is (and (not (identical? baseline-bytes later-bytes))
                     (not (java.util.Arrays/equals
                           ^bytes baseline-bytes ^bytes later-bytes)))
                "independently canonicalized recipe bytes really differ")
            (is (= [baseline-real-digest later-real-digest]
                   [(:semantic-recipe-digest producer)
                    (:semantic-recipe-digest later-producer)]))
            (is (not= baseline-real-digest later-real-digest)
                "the unmodified real hash distinguishes the unequal bodies")
            (is (= [baseline-real-digest later-real-digest]
                   [(:semantic-recipe-digest baseline-producer-event)
                    (:semantic-recipe-digest later-producer-event)]))
            (is (= baseline-real-digest
                   (:semantic-recipe-digest intervention)
                   (:semantic-recipe-digest intervention-event))
                "the public Intervention freezes the baseline semantic identity")
            (is (= :available (:status later-producer)))
            (is (nil? (::anom/category completion)) (pr-str completion))
            (is (= [:ontology/competency-question-intervention-completed]
                   (mapv :event/type (:events completion)))
                "Complete records only the durable completion domain fact")
            (is (= 1 (count completion-events)))
            (is (= :completed (:status live-baseline)))
            (is (= :available (:status live-later))
                "the real live projection preserves changed semantic work")
            (is (= completed-at (:completed-at live-intervention)))
            (is (= :available (:status replayed-later))
                "ordinary durable replay preserves changed semantic work")
            (is (not= events collided-events))
            (is (= (without-semantic-recipe-digests events)
                   (without-semantic-recipe-digests collided-events))
                "the replay adversary changes only semantic recipe digest fields")
            (is (= 3
                   (count
                    (filter #(= collision-digest
                                (:semantic-recipe-digest %))
                            collided-events)))
                "only the two Producer facts and baseline Intervention snapshot receive the collision")
            (is (= [collision-digest collision-digest]
                   [(:semantic-recipe-digest collided-baseline)
                    (:semantic-recipe-digest collided-later)])
                "both unequal Producer bodies expose the same controlled digest")
            (is (= collision-digest
                   (:semantic-recipe-digest collided-intervention))
                "the collided baseline Intervention snapshot stays coherent")
            (is (= #{baseline-body later-body}
                   (set @collision-hash-inputs))
                "the collision seam hashes no body except the exact unequal pair")
            (is (every? pos?
                        (map (frequencies @collision-hash-inputs)
                             [baseline-body later-body]))
                "production individually integrity-checks both exact unequal bodies")
            (is (= :completed (:status collided-baseline)))
            (is (= :available (:status collided-later))
                "digest equality plus valid integrity cannot override unequal canonical bodies/bytes"))
          (finally
            (ownership/release-run! scenario)))))))
