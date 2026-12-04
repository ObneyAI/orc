(ns ai.obney.orc.ontology.ev9c-close-requires-latest-evaluation-regression-test
  "DET-E2E-201 public tracer for Close guard .5: the causal resulting
   Evaluation must remain the Question's latest Evaluation."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9c-close-requires-no-verdict-improvement-regression-test
             :as verdict-guard]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.5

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

(defn- event-position [events event-id]
  (first (keep-indexed #(when (= event-id (:event/id %2)) %1) events)))

(defn- semantic-recipe-coordinate [producer]
  (select-keys producer
               [:producer-kind :behavior-id :behavior-version :scope
                :input-references :semantic-recipe-version
                :semantic-recipe-digest]))

(defn- later-evaluation-sheet! [ctx seed]
  (ownership/code-sheet!
   ctx
   (str "ev9c/close-latest/later-evaluation/" seed)
   "ai.obney.orc.ontology.ev9c-close-requires-no-verdict-improvement-regression-test/evaluate-question-as-unknown"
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

(defn- append-later-evaluation!
  [ctx sheet seed {:keys [run-id question-id]}]
  (let [run (ontology/get-evolver-run ctx run-id)
        question
        (ontology/get-evolution-competency-question ctx run-id question-id)
        trace-id (ownership/stable-uuid [seed :later-evaluation :trace])
        execution
        (orc/execute ctx sheet
                     {:ontology-id (:ontology-id run)
                      :question-text (:question question)}
                     :tick-id trace-id
                     :parent-tick-id (:execution-trace-id run))
        reconciled
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id
              (ownership/stable-uuid [seed :later-evaluation :command])
              :run-id run-id
              :question-id question-id
              :execution-trace-id trace-id})]
    {:trace-id trace-id :execution execution :reconciled reconciled}))

(defn- captured-snapshot [ctx run-id question-id trace-id]
  {:events (vec (h/read-all-events ctx))
   :run (ontology/get-evolver-run ctx run-id)
   :questions (ontology/get-evolution-competency-questions ctx run-id)
   :question
   (ontology/get-evolution-competency-question ctx run-id question-id)
   :reservations (ontology/get-budget-reservations ctx run-id)
   :intake (ontology/get-producer-input-intake-failures ctx run-id)
   :later-tick (orc/get-tick ctx trace-id)})

(deftest automatic-close-rejects-stale-causal-resulting-evaluation
  (testing "a later lawful Evaluation alone makes the completed Intervention stale"
    (h/with-async-test-context [ctx]
      (let [scenarios* (atom [])
            stale-seed "ev9c-close-stale-resulting-evaluation"
            control-seed "ev9c-close-current-resulting-evaluation"
            later-sheet (later-evaluation-sheet! ctx stale-seed)
            captured* (atom nil)
            original-close ontology/close-unanswerable-competency-question!]
        (try
          (let [stale
                (with-redefs
                 [ontology/close-unanswerable-competency-question!
                  (fn [close-ctx close-command]
                    (let [later
                          (append-later-evaluation!
                           close-ctx later-sheet stale-seed close-command)
                          snapshot
                          (captured-snapshot
                           close-ctx (:run-id close-command)
                           (:question-id close-command) (:trace-id later))]
                      (let [result (original-close close-ctx close-command)]
                        (reset! captured*
                                {:later later
                                 :snapshot snapshot
                                 :events-after-close
                                 (vec (h/read-all-events close-ctx))})
                        result)))]
                 (#'verdict-guard/prepare-close-journey!
                  ctx scenarios* stale-seed :unknown))
                control
                (#'verdict-guard/prepare-close-journey!
                 ctx scenarios* control-seed :unknown)
                {:keys [later snapshot events-after-close]} @captured*
                stale-question (:question snapshot)
                stale-evaluations (:evaluations stale-question)
                causal-evaluation (nth stale-evaluations
                                       (- (count stale-evaluations) 2))
                latest-evaluation (peek stale-evaluations)
                causal-producers
                (get-in causal-evaluation [:producer-catalog :producers])
                latest-producers
                (get-in latest-evaluation [:producer-catalog :producers])
                latest-catalog (:producer-catalog latest-evaluation)
                target-intervention (:target-intervention stale)
                completion
                (one-matching
                 #(and (= completion-event (:event/type %))
                       (= (:intervention-id target-intervention)
                          (:intervention-id %)))
                 (:events snapshot))
                later-evaluation-event
                (one-matching
                 #(and (= :ontology/competency-question-evaluated
                           (:event/type %))
                       (= (:evaluation-id latest-evaluation)
                          (:evaluation-id %)))
                 (:events snapshot))
                latest-catalog-event
                (one-matching
                 #(and (= :ontology/competency-question-producer-catalog-recorded
                           (:event/type %))
                       (= (:catalog-id latest-catalog) (:catalog-id %)))
                 (:events snapshot))
                latest-producer-events
                (filterv
                 #(and (= :ontology/competency-question-producer-recorded
                           (:event/type %))
                       (= (:catalog-id latest-catalog) (:catalog-id %)))
                 (:events snapshot))
                system-failures
                (filterv #(and (= :ontology/execution-failure-recorded
                                  (:event/type %))
                               (= (:run-id stale) (:run-id %)))
                         (:events snapshot))
                events-after (vec (h/read-all-events ctx))
                stale-question-after
                (ontology/get-evolution-competency-question
                 ctx (:run-id stale) (:question-id stale))
                stale-run-after (ontology/get-evolver-run ctx (:run-id stale))
                stale-nested-after
                (one-matching #(= (:question-id stale) (:question-id %))
                              (:questions stale-run-after))
                stale-replayed-after
                (replay-question events-after (:run-id stale) (:question-id stale))
                stale-close-events
                (filterv #(and (= close-event (:event/type %))
                               (= (:run-id stale) (:run-id %)))
                         events-after)
                control-close-events
                (filterv #(and (= close-event (:event/type %))
                               (= (:run-id control) (:run-id %)))
                         events-after)]
            (is (= :success (get-in later [:execution :status]))
                (pr-str later))
            (is (nil? (::anom/category (:reconciled later)))
                (pr-str (:reconciled later)))
            (is (every? #(= :success (:status %)) (:focal-results stale)))
            (is (every? #(= :success (get-in % [:execution :status]))
                        (:evaluation-results stale)))
            (is (every? #(nil? (::anom/category (:reconciled %)))
                        (:evaluation-results stale)))
            (is (every? #(and (nil? (::anom/category %))
                              (= 1 (count (:events %))))
                        (:completion-results stale)))
            (is (= 6 (count stale-evaluations))
                "baseline + four focal results + one later Evaluation")
            (is (= (select-keys (:baseline-evaluation stale)
                                [:evaluation-id :execution-trace :verdict
                                 :evidence-gap])
                   (select-keys (first stale-evaluations)
                                [:evaluation-id :execution-trace :verdict
                                 :evidence-gap]))
                "the first Evaluation retains the exact baseline identity and evidence after lifecycle reduction")
            (is (= (mapv :trace-id (:evaluation-results stale))
                   (mapv :execution-trace (subvec stale-evaluations 1 5)))
                "the middle four Evaluations are exactly the four focal results")
            (is (some? completion))
            (is (some? later-evaluation-event))
            (is (= (:resulting-evaluation-id completion)
                   (:evaluation-id causal-evaluation)))
            (is (not= (:evaluation-id causal-evaluation)
                      (:evaluation-id latest-evaluation))
                "the completed Intervention result is now stale")
            (is (= (:trace-id later) (:execution-trace latest-evaluation)))
            (is (= {:parent-tick-id (get-in stale [:scenario :run
                                                   :execution-trace-id])
                    :status :completed
                    :root-status :success}
                   (select-keys (:later-tick snapshot)
                                [:parent-tick-id :status :root-status]))
                "the later Evaluation is a successful direct child of the run, not the focal subtree")
            (is (= 7 (.version ^java.util.UUID (:event/id completion))))
            (is (= 7 (.version ^java.util.UUID
                               (:event/id later-evaluation-event))))
            (is (neg? (compare (:event/id completion)
                               (:event/id later-evaluation-event)))
                "the real UUIDv7 completion identity predates the later Evaluation")
            (is (not (pos? (compare (:event/timestamp completion)
                                    (:event/timestamp later-evaluation-event))))
                "event-store timestamps agree that completion does not follow the later Evaluation")
            (is (< (event-position (:events snapshot) (:event/id completion))
                   (event-position (:events snapshot)
                                   (:event/id later-evaluation-event)))
                "the durable completion cause predates the later Evaluation")
            (is (= close-success/expected-v1-producer-rows
                   (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                         latest-producers)))
            (is (= 4 (count (set (map :producer-id
                                      latest-producers)))))
            (is (every? #(= :completed (:status %))
                        latest-producers)
                "prior durable completions exhaust the exact later catalog")
            (is (= (mapv semantic-recipe-coordinate causal-producers)
                   (mapv semantic-recipe-coordinate latest-producers))
                "the later catalog carries forward the four exact completed semantic recipes")
            (is (every? true?
                        (map #(not= (:input-digest %1) (:input-digest %2))
                             causal-producers latest-producers))
                "evaluation-bound input identities remain distinct from semantic identity")
            (is (empty? (set/intersection
                         (set (map :producer-id causal-producers))
                         (set (map :producer-id latest-producers))))
                "the later catalog has new Evaluation-scoped Producer identities")
            (is (= 24 (count (:producers stale-question))
                       (count (set (map :producer-id
                                        (:producers stale-question)))))
                "six exact four-member catalogs reject weak or duplicate carry-forward")
            (is (= 4 (count latest-producer-events)))
            (is (every? #(= :completed (:status %)) latest-producer-events)
                "the future immutable Producer facts are authored completed from prior semantic completions")
            (is (= (:result-digest latest-catalog)
                   (:result-digest latest-catalog-event)))
            (is (re-matches #"[0-9a-f]{64}" (:result-digest latest-catalog))
                "the later public and raw frozen catalog retain one exact result digest")
            (is (not-any? #(= :claimed (:status %))
                          (:producers stale-question)))
            (is (= 0 (:new-distinct-concepts target-intervention)))
            (is (= (:baseline-verdict target-intervention)
                   (:resulting-verdict target-intervention)))
            (is (empty? (:intake snapshot)))
            (is (empty? system-failures))
            (is (nil? (:answerable-by-landed-graph stale-question)))

            (is (= ::anom/conflict (::anom/category (:close-result stale)))
                (pr-str (:close-result stale)))
            (is (= "Competency question is not eligible for automatic Close: resulting-evaluation-not-latest"
                   (::anom/message (:close-result stale))))
            (is (= (:events snapshot) events-after-close)
                "rejected Close appends no domain fact or transaction")
            (is (empty? stale-close-events))
            (is (= (:question snapshot)
                   stale-question-after
                   stale-nested-after
                   stale-replayed-after))
            (is (= (:run snapshot) stale-run-after))
            (is (= (:questions snapshot)
                   (ontology/get-evolution-competency-questions
                    ctx (:run-id stale))))
            (is (= (:reservations snapshot)
                   (ontology/get-budget-reservations ctx (:run-id stale))))
            (is (= (:intake snapshot)
                   (ontology/get-producer-input-intake-failures
                    ctx (:run-id stale))))
            (is (= (:later-tick snapshot)
                   (orc/get-tick ctx (:trace-id later))))
            (is (= (get-in stale [:snapshots-before :ticks])
                   (into {}
                         (map (fn [trace-id]
                                [trace-id (orc/get-tick ctx trace-id)]))
                         (keys (get-in stale
                                       [:snapshots-before :ticks])))))

            (is (nil? (::anom/category (:close-result control)))
                (pr-str (:close-result control)))
            (is (= 1 (count (:events (:close-result control)))))
            (is (= 1 (count control-close-events)))
            (is (= [false false false false]
                   [(:answerable-by-landed-graph (:close-result control))
                    (:answerable-by-landed-graph
                     (first control-close-events))
                    (:answerable-by-landed-graph
                     (:question-after-close control))
                    (:answerable-by-landed-graph
                     (:replayed-question control))]))
            (is (= (:question-after-close control)
                   (:nested-question control)
                   (:replayed-question control))))
          (finally
            (doseq [scenario @scenarios*]
              (ownership/release-run! scenario))))))))
