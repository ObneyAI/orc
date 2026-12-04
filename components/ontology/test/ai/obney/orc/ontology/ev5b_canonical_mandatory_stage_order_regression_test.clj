(ns ai.obney.orc.ontology.ev5b-canonical-mandatory-stage-order-regression-test
  "DET-E2E-236 propagation for canonical multi-missing stage selection.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligation:
   - invariant.CanonicalMandatoryStageFailureOrder

   FailRunOnMissingMandatoryStage success is already covered by DET-E2E-235 and
   receives no duplicate credit here."
  (:require [ai.obney.grain.todo-processor-v2.interface :as tp]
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

(deftest multiple-missing-stages-use-canonical-order
  (testing "caller reverse order and set iteration cannot choose the failed stage"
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
              ;; Reverse the canonical relationship of these two stages before
              ;; constructing the unordered public value. Canonical order is
              ;; survey, then requirements; callers provide the opposite.
              caller-stage-order [:requirements :survey]
              mandatory-stages (into #{} caller-stage-order)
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
              prerequisites-ready?
              (h/settle-until!
               #(= :reconciled
                   (:outcome (first (ontology/get-source-passes ctx run-id))))
               :timeout-ms 5000)
              run-before (ontology/get-evolver-run ctx run-id)
              pass-before (first (ontology/get-source-passes ctx run-id))
              reviews-before (ontology/get-review-cases ctx run-id)
              missing-before
              (clojure.set/difference (:mandatory-stages run-before)
                                      (:completed-stages run-before))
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
              dispatches
              (events-of-type delta :ontology/evolution-exit-evaluated)
              dispatch (first dispatches)
              dispatch-transactions
              (owning-transactions delta (:event/id dispatch))
              terminals
              (events-of-type delta :ontology/evolution-run-terminal)
              terminal (first terminals)
              terminal-transactions
              (owning-transactions delta (:event/id terminal))
              after (ontology/get-evolver-run ctx run-id)]
          (is (some? natural-processor)
              "the isolated competing root-completion processor must exist")
          (is (= [:requirements :survey] caller-stage-order)
              "caller input deliberately reverses the canonical pair")
          (is (= :success (:status execution)) (pr-str execution))
          (is attempt-ready? "the public Container attempt must be projected")
          (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
          (is prerequisites-ready? "SourcePass reconciliation must be durable")

          (is (= {:outcome :reconciled
                  :drafts-extracted 1
                  :concepts-committed 1}
                 (select-keys pass-before
                              [:outcome :drafts-extracted
                               :concepts-committed])))
          (is (empty? reviews-before) (pr-str reviews-before))
          (is (not-any? #(= :confirmed (:confidence %))
                        (:fragmentation-findings run-before)))
          (is (= mandatory-stages (:mandatory-stages run-before)))
          (is (= #{:requirements :survey} missing-before)
              "both stages remain missing, so order is observable")
          (is (= :running (:lifecycle run-before)))

          (is (nil? (::anom/category evaluation)) (pr-str evaluation))
          (is (= 1 (count (:events evaluation))) (pr-str evaluation))
          (is terminal-ready? "the registered classifier must project Terminal")
          (is (= 1 (count dispatches)) (pr-str delta))
          (is (= 1 (count dispatch-transactions)) (pr-str delta))
          (is (= #{(:event/id dispatch)}
                 (:event-ids (first dispatch-transactions)))
              "exit evaluation owns exactly one immutable dispatch fact")
          (is (= 1 (count terminals)) (pr-str delta))
          (is (= 1 (count terminal-transactions)) (pr-str delta))
          (is (= #{(:event/id terminal)}
                 (:event-ids (first terminal-transactions)))
              "classification owns exactly one immutable Terminal fact")
          (is (= {:run-id run-id
                  :execution-trace-id (:execution-trace-id run-before)
                  :lifecycle :terminal
                  :outcome :failed
                  :termination-reason :mandatory-stage-failed
                  :failed-stage :survey}
                 (select-keys terminal
                              [:run-id :execution-trace-id :lifecycle :outcome
                               :termination-reason :failed-stage]))
              "server selects survey before requirements in canonical order")
          (is (string? (:completed-at terminal)))
          (is (= (select-keys terminal
                              [:lifecycle :outcome :termination-reason
                               :failed-stage :completed-at])
                 (select-keys after
                              [:lifecycle :outcome :termination-reason
                               :failed-stage :completed-at])))
          (is (= pass-before
                 (first (ontology/get-source-passes ctx run-id)))
              "classification does not rewrite the reconciled SourcePass")
          (is (= reviews-before (ontology/get-review-cases ctx run-id)))
          (is (not-any? #(or (= :requirements (:failed-stage %))
                             (= :unreconciled-source (:termination-reason %))
                             (= :goal-satisfied (:termination-reason %)))
                        terminals)
              "caller order, weaker classifiers, and success cannot win"))
        (finally
          (h/stop-async-context ctx))))))
