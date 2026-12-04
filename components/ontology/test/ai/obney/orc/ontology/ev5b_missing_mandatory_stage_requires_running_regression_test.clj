(ns ai.obney.orc.ontology.ev5b-missing-mandatory-stage-requires-running-regression-test
  "DET-E2E-237 propagation for the missing-stage classifier lifecycle guard.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligation:
   - rule-failure.FailRunOnMissingMandatoryStage.1

   The success path and canonical stage order are already covered by DET235 and
   DET236 and receive no duplicate credit here."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test
             :as ev8]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

(defn- events-for-run [events event-type run-id]
  (filterv #(and (= event-type (:event/type %))
                 (= run-id (:run-id %)))
           events))

(defn- record-stage! [ctx run-id stage]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command {:command/name :ontology/record-evolution-stage
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :run-id run-id
                    :stage stage})))

(deftest terminal-missing-stage-run-rejects-exit-reevaluation
  (testing "FailRunOnMissingMandatoryStage requires the Run to remain running"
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
              export-result (record-stage! ctx run-id :export)
              prerequisites-ready?
              (h/settle-until!
               #(let [run (ontology/get-evolver-run ctx run-id)
                      pass (first (ontology/get-source-passes ctx run-id))]
                  (and (= :reconciled (:outcome pass))
                       (contains? (:completed-stages run) :export)))
               :timeout-ms 5000)
              first-evaluation (ontology/evaluate-evolution-exit! ctx run-id)
              terminal-ready?
              (h/settle-until!
               #(= :terminal (:lifecycle
                               (ontology/get-evolver-run ctx run-id)))
               :timeout-ms 5000)
              history-before (vec (h/read-all-events ctx))
              projection-before (ontology/get-evolver-run ctx run-id)
              pass-before (first (ontology/get-source-passes ctx run-id))
              reviews-before (ontology/get-review-cases ctx run-id)
              trace-id (:execution-trace-id projection-before)
              tick-before (orc/get-tick ctx trace-id)
              dispatches-before
              (events-for-run history-before
                              :ontology/evolution-exit-evaluated run-id)
              terminals-before
              (events-for-run history-before
                              :ontology/evolution-run-terminal run-id)
              replay (ontology/evaluate-evolution-exit! ctx run-id)
              history-after (vec (h/read-all-events ctx))
              projection-after (ontology/get-evolver-run ctx run-id)
              pass-after (first (ontology/get-source-passes ctx run-id))
              reviews-after (ontology/get-review-cases ctx run-id)
              tick-after (orc/get-tick ctx trace-id)
              dispatches-after
              (events-for-run history-after
                              :ontology/evolution-exit-evaluated run-id)
              terminals-after
              (events-for-run history-after
                              :ontology/evolution-run-terminal run-id)]
          (is (some? natural-processor)
              "the isolated competing root-completion processor must exist")
          (is (= :success (:status execution)) (pr-str execution))
          (is attempt-ready? "the public Container attempt must be projected")
          (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
          (is (nil? (::anom/category export-result)) (pr-str export-result))
          (is prerequisites-ready? "the DET235 premises must be durable")
          (is (nil? (::anom/category first-evaluation))
              (pr-str first-evaluation))
          (is (= 1 (count (:events first-evaluation)))
              (pr-str first-evaluation))
          (is terminal-ready? "DET235 must reach its immutable Terminal account")

          (is (= {:lifecycle :terminal
                  :outcome :failed
                  :termination-reason :mandatory-stage-failed
                  :failed-stage :survey}
                 (select-keys projection-before
                              [:lifecycle :outcome :termination-reason
                               :failed-stage])))
          (is (= 1 (count dispatches-before)) (pr-str dispatches-before))
          (is (= 1 (count terminals-before)) (pr-str terminals-before))
          (is (= :reconciled (:outcome pass-before)))
          (is (empty? reviews-before) (pr-str reviews-before))

          ;; Replay only the public run-shaped boundary. A false lifecycle
          ;; requirement is a typed rejection, never a second classification.
          (is (= ::anom/conflict (::anom/category replay)) (pr-str replay))
          (is (nil? (:events replay))
              "a rejected public command does not expose synthetic events")
          (is (= history-before history-after)
              "replay appends neither a domain fact nor an empty Grain tx")
          (is (= 1 (count dispatches-after)) (pr-str dispatches-after))
          (is (= dispatches-before dispatches-after)
              "the exact first dispatch remains the only dispatch")
          (is (= 1 (count terminals-after)) (pr-str terminals-after))
          (is (= terminals-before terminals-after)
              "the exact first Terminal remains the only Terminal")
          (is (= projection-before projection-after)
              "the complete public Run projection remains byte-equal")
          (is (= pass-before pass-after)
              "the reconciled SourcePass remains byte-equal")
          (is (= reviews-before reviews-after)
              "the empty Review projection remains byte-equal")
          (is (= tick-before tick-after)
              "the exact linked Tick remains byte-equal"))
        (finally
          (h/stop-async-context ctx))))))
