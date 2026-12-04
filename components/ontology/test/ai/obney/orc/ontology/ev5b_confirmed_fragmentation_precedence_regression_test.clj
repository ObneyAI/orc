(ns ai.obney.orc.ontology.ev5b-confirmed-fragmentation-precedence-regression-test
  "DET-E2E-239 propagation for confirmed-Fragmentation precedence.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligation:
   - rule-failure.FailRunOnMissingMandatoryStage.3"
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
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

(defn- record-confirmed-fragmentation! [ctx run-id finding-id]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command {:command/name :ontology/record-fragmentation-finding
                    :command/id finding-id
                    :command/timestamp (time/now)
                    :run-id run-id
                    :identity-scheme {:entity-type "organization"
                                      :key-fields ["registration-id"]}
                    :confidence :confirmed
                    :evidence {:kind :cross-scheme-identity-collision
                               :canonical-key "organization/42"}})))

(deftest confirmed-fragmentation-outranks-simultaneous-missing-stage
  (testing "the classifier derives precedence from durable run-owned findings"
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
              finding-id (random-uuid)
              request (assoc (#'ev8/run-request ontology-id run-id)
                             :mandatory-stages #{:export :survey})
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
              finding-result
              (record-confirmed-fragmentation! ctx run-id finding-id)
              prerequisites-ready?
              (h/settle-until!
               #(let [run (ontology/get-evolver-run ctx run-id)
                      pass (first (ontology/get-source-passes ctx run-id))]
                  (and (= :reconciled (:outcome pass))
                       (contains? (:completed-stages run) :export)
                       (= 1 (count (:fragmentation-findings run)))))
               :timeout-ms 5000)
              run-before (ontology/get-evolver-run ctx run-id)
              pass-before (first (ontology/get-source-passes ctx run-id))
              finding (first (:fragmentation-findings run-before))
              history-before (vec (h/read-all-events ctx))
              finding-events
              (filterv #(and (= :ontology/fragmentation-finding-recorded
                                 (:event/type %))
                             (= finding-id (:finding-id %)))
                       history-before)
              finding-event (first finding-events)
              finding-transactions
              (owning-transactions history-before (:event/id finding-event))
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
          (is (nil? (::anom/category finding-result)) (pr-str finding-result))
          (is prerequisites-ready? "the finding must be durable before exit evaluation")

          (is (= {:outcome :reconciled
                  :drafts-extracted 1
                  :concepts-committed 1}
                 (select-keys pass-before
                              [:outcome :drafts-extracted :concepts-committed])))
          (is (= #{:survey}
                 (clojure.set/difference (:mandatory-stages run-before)
                                         (:completed-stages run-before)))
              "survey remains genuinely missing")
          (is (= {:finding-id finding-id
                  :run-id run-id
                  :confidence :confirmed}
                 (select-keys finding [:finding-id :run-id :confidence])))
          (is (= 1 (count finding-events)) (pr-str finding-events))
          (is (= 1 (count finding-transactions)) (pr-str finding-transactions))
          (is (= #{(:event/id finding-event)}
                 (:event-ids (first finding-transactions)))
              "the recorder owns exactly one immutable finding fact")
          (is (= :running (:lifecycle run-before)))

          (is (nil? (::anom/category evaluation)) (pr-str evaluation))
          (is (= 1 (count (:events evaluation))) (pr-str evaluation))
          (is terminal-ready?)
          (is (= 1 (count dispatches)) (pr-str delta))
          (is (= 1 (count terminals)) (pr-str delta))
          (is (= {:run-id run-id
                  :execution-trace-id (:execution-trace-id run-before)
                  :lifecycle :terminal
                  :outcome :partial
                  :termination-reason :confirmed-fragmentation
                  :failed-stage nil}
                 (select-keys terminal
                              [:run-id :execution-trace-id :lifecycle :outcome
                               :termination-reason :failed-stage])))
          (is (string? (:completed-at terminal)))
          (is (= (select-keys terminal
                              [:lifecycle :outcome :termination-reason
                               :failed-stage :completed-at])
                 (select-keys after
                              [:lifecycle :outcome :termination-reason
                               :failed-stage :completed-at])))
          (is (= finding (first (:fragmentation-findings after)))
              "terminal classification preserves the durable finding")
          (is (not-any? #(= :mandatory-stage-failed (:termination-reason %))
                        terminals)
              "confirmed Fragmentation wins over a simultaneous missing stage"))
        (finally
          (h/stop-async-context ctx))))))
