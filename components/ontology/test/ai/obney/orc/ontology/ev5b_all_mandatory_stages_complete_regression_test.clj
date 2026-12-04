(ns ai.obney.orc.ontology.ev5b-all-mandatory-stages-complete-regression-test
  "DET-E2E-238 propagation for the all-mandatory-stages-complete guard.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligation:
   - rule-failure.FailRunOnMissingMandatoryStage.2"
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev5b-missing-mandatory-stage-regression-test
             :as det235]
            [ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test
             :as ev8]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- events-after [prior-event-ids events]
  (filterv #(not (contains? prior-event-ids (:event/id %))) events))

(defn- owning-transactions [events event-id]
  (filterv #(and (= :grain/tx (:event/type %))
                 (contains? (:event-ids %) event-id))
           events))

(deftest completed-mandatory-stages-cannot-trigger-missing-stage-failure
  (testing "the classifier derives an empty missing-stage set from durable Run facts"
    (let [raw-ctx (h/create-async-test-context)
          natural-processor-name :ontology/finalize-natural-evolution-completion
          natural-processor (get-in raw-ctx [:processors natural-processor-name])
          _ (when natural-processor (tp/stop natural-processor))
          ctx (update raw-ctx :processors dissoc natural-processor-name)]
      (try
        (#'ev8/publish-malformed-extraction-fixture!
         ctx 'author-one-wellformed-draft)
        (let [ontology-id (#'ev8/create-ontology! ctx)
              run-id (random-uuid)
              mandatory-stages #{:export :survey}
              request (assoc (#'ev8/run-request ontology-id run-id)
                             :mandatory-stages mandatory-stages)
              execution (ontology/run-evolution! ctx request)
              attempt-ready?
              (h/settle-until!
               #(= 1 (count (:extraction-attempts
                              (first (ontology/get-source-passes ctx run-id)))))
               :timeout-ms 5000)
              attempt (first (:extraction-attempts
                              (first (ontology/get-source-passes ctx run-id))))
              reconciliation
              (ontology/reconcile-attributed-concept-drafts!
               ctx {:attempt-id (:attempt-id attempt)})
              export-result (#'det235/record-stage! ctx run-id :export)
              survey-result (#'det235/record-stage! ctx run-id :survey)
              prerequisites-ready?
              (h/settle-until!
               #(let [run (ontology/get-evolver-run ctx run-id)
                      pass (first (ontology/get-source-passes ctx run-id))]
                  (and (= :reconciled (:outcome pass))
                       (clojure.set/subset? mandatory-stages
                                            (:completed-stages run))))
               :timeout-ms 5000)
              run-before (ontology/get-evolver-run ctx run-id)
              pass-before (first (ontology/get-source-passes ctx run-id))
              reviews-before (ontology/get-review-cases ctx run-id)
              history-before (vec (h/read-all-events ctx))
              prior-event-ids (into #{} (map :event/id) history-before)
              evaluation (ontology/evaluate-evolution-exit! ctx run-id)
              terminal-ready?
              (h/settle-until!
               #(= :terminal (:lifecycle
                               (ontology/get-evolver-run ctx run-id)))
               :timeout-ms 5000)
              history-after (vec (h/read-all-events ctx))
              delta (events-after prior-event-ids history-after)
              dispatches (events-of-type delta :ontology/evolution-exit-evaluated)
              terminals (events-of-type delta :ontology/evolution-run-terminal)
              terminal (first terminals)
              after (ontology/get-evolver-run ctx run-id)]
          (is (some? natural-processor))
          (is (= :success (:status execution)) (pr-str execution))
          (is attempt-ready?)
          (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
          (is (nil? (::anom/category export-result)) (pr-str export-result))
          (is (nil? (::anom/category survey-result)) (pr-str survey-result))
          (is prerequisites-ready?)

          (is (= {:outcome :reconciled
                  :drafts-extracted 1
                  :concepts-committed 1}
                 (select-keys pass-before
                              [:outcome :drafts-extracted :concepts-committed])))
          (is (empty? reviews-before) (pr-str reviews-before))
          (is (not-any? #(= :confirmed (:confidence %))
                        (:fragmentation-findings run-before)))
          (is (= mandatory-stages (:mandatory-stages run-before)))
          (is (empty? (clojure.set/difference (:mandatory-stages run-before)
                                              (:completed-stages run-before)))
              "every configured mandatory stage is durably complete")
          (is (= :running (:lifecycle run-before)))

          (is (nil? (::anom/category evaluation)) (pr-str evaluation))
          (is (= 1 (count (:events evaluation))) (pr-str evaluation))
          (is terminal-ready?)
          (is (= 1 (count dispatches)) (pr-str delta))
          (is (= 1 (count (owning-transactions
                           delta (:event/id (first dispatches)))))
              (pr-str delta))
          (is (= #{(:event/id (first dispatches))}
                 (:event-ids
                  (first (owning-transactions
                          delta (:event/id (first dispatches))))))
              "exit evaluation owns exactly one immutable dispatch fact")
          (is (= 1 (count terminals)) (pr-str delta))
          (is (= 1 (count (owning-transactions delta (:event/id terminal))))
              (pr-str delta))
          (is (= #{(:event/id terminal)}
                 (:event-ids
                  (first (owning-transactions delta (:event/id terminal)))))
              "classification owns exactly one immutable Terminal fact")
          (is (= {:run-id run-id
                  :execution-trace-id (:execution-trace-id run-before)
                  :lifecycle :terminal
                  :outcome :complete
                  :termination-reason :goal-satisfied}
                 (select-keys terminal
                              [:run-id :execution-trace-id :lifecycle :outcome
                               :termination-reason])))
          (is (nil? (:failed-stage terminal)))
          (is (string? (:completed-at terminal)))
          (is (= (select-keys terminal
                              [:lifecycle :outcome :termination-reason
                               :failed-stage :completed-at])
                 (select-keys after
                              [:lifecycle :outcome :termination-reason
                               :failed-stage :completed-at])))
          (is (= pass-before
                 (first (ontology/get-source-passes ctx run-id))))
          (is (= reviews-before (ontology/get-review-cases ctx run-id)))
          (is (not-any? #(= :mandatory-stage-failed (:termination-reason %))
                        terminals)
              "a completed stage set cannot fire the missing-stage classifier"))
        (finally
          (h/stop-async-context ctx))))))
