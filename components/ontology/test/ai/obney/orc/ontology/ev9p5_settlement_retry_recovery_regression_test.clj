(ns ai.obney.orc.ontology.ev9p5-settlement-retry-recovery-regression-test
  "Positive public regression for EV-9P5 bounded settlement.

   These are additional witnesses for ProducerInputFrontierIsSettledAndImmutable,
   not new Allium obligations. Setup resolves the protected P5 fixture builders;
   executions, reconciliation, evaluation, projections, and replay all cross
   public ORC, Ontology, or Grain boundaries."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defonce zero-recovery-invocations (atom 0))
(defonce failure-retry-invocations (atom 0))

(defn zero-then-author-one [{:keys [inputs]}]
  (let [invocation (swap! zero-recovery-invocations inc)
        drafts (if (= 1 invocation)
                 []
                 [{:uri "urn:ev9p5:settlement:zero-recovered"
                   :entity-type "Person"
                   :label "Zero Recovery"}])]
    {:source-pass-id (:source-pass-id inputs)
     :container-key (:container-key inputs)
     :model-spec-revision-id (:model-spec-revision-id inputs)
     :model-spec (:model-spec inputs)
     :concept-drafts drafts
     :relationship-drafts []
     :extraction-report {:container (:container-key inputs)
                         :draft-count (count drafts)
                         :invocation invocation}}))

(defn fail-once-then-author-one [{:keys [inputs]}]
  (let [invocation (swap! failure-retry-invocations inc)]
    (if (= 1 invocation)
      (throw (ex-info "EV-9P5 deliberate retryable extraction failure"
                      {:container-key (:container-key inputs)}))
      {:source-pass-id (:source-pass-id inputs)
       :container-key (:container-key inputs)
       :model-spec-revision-id (:model-spec-revision-id inputs)
       :model-spec (:model-spec inputs)
       :concept-drafts
       [{:uri "urn:ev9p5:settlement:retry-success"
         :entity-type "Person"
         :label "Retry Success"}]
       :relationship-drafts []
       :extraction-report {:container (:container-key inputs)
                           :draft-count 1
                           :invocation invocation}})))

(def ^:private result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn- fixture-fn [symbol]
  (or (ns-resolve
       'ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
       symbol)
      (throw (ex-info "Protected EV-9P5 setup fixture is unavailable"
                      {:symbol symbol}))))

(defn- stable-uuid [value]
  (java.util.UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description))
  sheet-id)

(defn- extraction-sheet! [ctx seed function-name]
  (publish!
   ctx
   (orc/build-workflow!
    ctx
    (orc/workflow (str "ev9p5/settlement-positive/" seed)
      (orc/blackboard
       {:source-pass-id :uuid :container-key :string
        :model-spec-revision-id :uuid
        :model-spec model/model-spec-contract-schema
        :prior-extraction-report
        [:maybe [:map {:closed true}
                 [:container :string]
                 [:draft-count :int]
                 [:invocation :int]]]
        :concept-drafts extract/concept-drafts-schema
        :relationship-drafts extract/relationship-drafts-schema
        :extraction-report
        [:map {:closed true}
         [:container :string]
         [:draft-count :int]
         [:invocation :int]]})
      (orc/code "extract exact container"
        :fn function-name
        :reads [:source-pass-id :container-key
                :model-spec-revision-id :model-spec
                :prior-extraction-report]
        :writes [:source-pass-id :container-key :model-spec-revision-id
                 :model-spec :concept-drafts :relationship-drafts
                 :extraction-report])))
   (str "EV-9P5 positive settlement " seed)))

(defn- all-run-events [ctx run-id]
  (filterv #(= run-id (:run-id %)) (h/read-all-events ctx)))

(defn- events-of [ctx run-id type]
  (filterv #(= type (:event/type %)) (all-run-events ctx run-id)))

(defn- result-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types result-types
                  :tags #{[:evolution-run run-id]}})))

(defn- terminal-rows [ctx trace-id]
  (filterv #(and (= :sheet/tree-tick-completed (:event/type %))
                 (= trace-id (:tick-id %)))
           (h/read-all-events ctx)))

(defn- setup-modeled! [ctx seed]
  (let [fixtures ((fixture-fn 'publish-fixtures!) ctx seed)
        started ((fixture-fn 'start-run!) ctx fixtures seed)]
    ((fixture-fn 'prepare-model!) ctx started)))

(defn- release! [scenario]
  ((fixture-fn 'release-run!) scenario))

(defn- execute-extraction! [ctx scenario sheet-id trace-id]
  (orc/execute
   ctx sheet-id
   {:source-pass-id (get-in scenario [:pass :pass-id])
    :container-key "alpha"
    :model-spec-revision-id
    (get-in scenario [:model-output :model-spec-revision])
    :model-spec p4/accepted-model-spec
    :prior-extraction-report nil}
   :tick-id trace-id
   :parent-tick-id (get-in scenario [:run :execution-trace-id])))

(defn- reconcile-attempt! [ctx scenario trace-id suffix]
  (ontology/reconcile-container-extraction-attempt!
   ctx {:command/id (stable-uuid [(:seed scenario) suffix :attempt])
        :pass-id (get-in scenario [:pass :pass-id])
        :container-key "alpha"
        :execution-trace-id trace-id}))

(defn- record-extraction-stage! [ctx run-id]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command {:command/name :ontology/record-evolution-stage
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :run-id run-id
                    :stage :extraction})))

(defn- evaluate-and-assert-replay! [ctx scenario suffix]
  (let [evaluated ((fixture-fn 'execute-evaluation!) ctx scenario suffix)
        armed ((fixture-fn 'arm-policy!) evaluated)
        params {:command/id (:evaluation-command-id armed)
                :run-id (:run-id armed)
                :question-id (get-in armed [:question :question-id])
                :execution-trace-id (:evaluation-trace armed)}
        accepted
        (ontology/reconcile-competency-question-evaluation!
         (assoc ctx :ontology/competency-question-producer-catalog-fn
                p5/catalog-policy)
         params)
        facts-before-replay (result-events ctx (:run-id armed))
        replay
        (ontology/reconcile-competency-question-evaluation!
         (assoc ctx :ontology/competency-question-producer-catalog-fn
                (fn [_]
                  (throw (ex-info "replay must not invoke policy" {}))))
         params)
        facts-after-replay (result-events ctx (:run-id armed))]
    (is (nil? (::anom/category accepted)) (pr-str accepted))
    (is (= #{:run-id :question-id :evaluation-id
             :producer-input-frontier :producer-catalog}
           (set (keys accepted))))
    (is (= 1 @(get-in armed [:policy :calls]))
        "the first write invokes policy exactly once")
    (is (= 7 (count facts-before-replay))
        "evaluation, frontier, catalog, and four canonical catalog rows land atomically")
    (is (= {:ontology/competency-question-evaluated 1
            :ontology/producer-input-frontier-recorded 1
            :ontology/competency-question-producer-catalog-recorded 1}
           (select-keys (frequencies (map :event/type facts-before-replay))
                        [:ontology/competency-question-evaluated
                         :ontology/producer-input-frontier-recorded
                         :ontology/competency-question-producer-catalog-recorded])))
    (is (= 4 (count (filter #(contains?
                             #{:ontology/competency-question-producer-recorded
                               :ontology/competency-question-producer-excluded}
                             (:event/type %))
                           facts-before-replay))))
    (is (seq (:eligible-groups (:producer-input-frontier accepted))))
    (is (= (:producer-input-frontier accepted)
           (-> (ontology/get-evolution-competency-question
                ctx (:run-id armed) (get-in armed [:question :question-id]))
               :evaluations first :producer-input-frontier))
        "the frozen frontier is visible through the public Question projection")
    (is (= accepted replay)
        "exact replay returns the byte-equal five-key result before policy")
    (is (= facts-before-replay facts-after-replay)
        "exact replay appends no facts")
    accepted))

(deftest zero-draft-success-recovered-before-cutoff-is-valid-settlement
  (testing "one zero-draft success followed by a successful recovery can freeze"
    (h/with-async-test-context [ctx]
      (reset! zero-recovery-invocations 0)
      (let [scenario (setup-modeled! ctx "settlement-zero-recovery")]
        (try
          (let [sheet-id
                (extraction-sheet!
                 ctx "zero-recovery"
                 "ai.obney.orc.ontology.ev9p5-settlement-retry-recovery-regression-test/zero-then-author-one")
                first-trace (stable-uuid [(:seed scenario) :zero-first])
                first-result (execute-extraction! ctx scenario sheet-id first-trace)
                processor-settled?
                (h/settle-until!
                 #(let [attempts
                        (:extraction-attempts
                         (first (ontology/get-source-passes
                                 ctx (:run-id scenario))))
                        requests
                        (events-of
                         ctx (:run-id scenario)
                         :ontology/container-extraction-recovery-requested)]
                    (and (= 2 (count attempts))
                         (= 1 (count requests))
                         (= #{0 1} (set (map :drafts-produced attempts)))))
                 :timeout-ms 10000)
                attempts (:extraction-attempts
                          (first (ontology/get-source-passes
                                  ctx (:run-id scenario))))
                first-attempt
                (first (filter #(= first-trace (:execution-trace-id %)) attempts))
                recovered-attempt
                (first (filter #(pos? (:drafts-produced %)) attempts))
                recovery-request
                (first (events-of
                        ctx (:run-id scenario)
                        :ontology/container-extraction-recovery-requested))
                recovery-trace (:execution-trace-id recovered-attempt)
                recovery-start
                (first (filter #(and (= :sheet/tree-tick-started (:event/type %))
                                     (= recovery-trace (:tick-id %)))
                               (h/read-all-events ctx)))
                first-values
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) first-trace
                 (orc/get-tick-blackboard ctx first-trace)
                 [:extraction-report])
                recovery-values
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) recovery-trace
                 (orc/get-tick-blackboard ctx recovery-trace)
                 [:prior-extraction-report :extraction-report])]
            (is (= :success (:status first-result)) (pr-str first-result))
            (is processor-settled?
                "the durable recovery request is consumed into its own attempt")
            (is (= 2 (count attempts))
                "both attempts exist before manual draft admission")
            (is (= :succeeded (:outcome first-attempt)))
            (is (zero? (:drafts-produced first-attempt)))
            (is (= (:attempt-id first-attempt)
                   (:prior-attempt-id recovery-request)))
            (is (= first-trace
                   (:prior-execution-trace-id recovery-request)))
            (is (neg? (compare (:event/id recovery-request)
                               (:event/id recovery-start)))
                "the durable request precedes the processor-owned child")
            (is (= sheet-id (:sheet-id recovery-start)))
            (is (= (get-in scenario [:run :execution-trace-id])
                   (:parent-tick-id recovery-start)))
            (is (= recovery-trace (:tick-id recovery-start)))
            (is (= recovery-trace
                   (:execution-trace-id recovered-attempt))
                "the processor-produced child is the reconciled recovery attempt")
            (is (not= first-trace recovery-trace)
                "recovery cannot reuse the zero-draft attempt owner")
            (is (= :succeeded (:outcome recovered-attempt)))
            (is (= 1 (:drafts-produced recovered-attempt)))
            (is (= 0 (get-in first-values [:extraction-report :draft-count])))
            (is (= (:extraction-report first-values)
                   (:prior-extraction-report recovery-values))
                "the processor carries the exact zero-draft report into recovery")
            (is (= 1 (get-in recovery-values [:extraction-report :draft-count])))
            (is (= 2 (count (set (map :execution-trace-id attempts))))
                "recovery owns a distinct real child Execution")
            (is (= [0 1] (sort (map :drafts-produced attempts))))
            (is (every? #(= :succeeded (:outcome %)) attempts))
            (is (= [:success :success]
                   (mapv (comp :root-status first terminal-rows)
                         (repeat ctx)
                         (map :execution-trace-id attempts)))
                "both attempt owners are real terminal successful ORC traces")
            (is (= 1 (count (events-of
                             ctx (:run-id scenario)
                             :ontology/container-extraction-recovery-requested))))
            (let [recovered-drafts
                  (ontology/reconcile-attributed-concept-drafts!
                   ctx {:command/id
                        (stable-uuid [(:seed scenario) :zero-recovery :drafts])
                        :attempt-id (:attempt-id recovered-attempt)})
                  stage (record-extraction-stage! ctx (:run-id scenario))]
              (is (nil? (::anom/category recovered-drafts))
                  (pr-str recovered-drafts))
              (is (or (nil? (::anom/category stage))
                      (some #(= :extraction (:stage %))
                            (events-of ctx (:run-id scenario)
                                       :ontology/evolution-stage-completed)))
                  (pr-str stage))
              (evaluate-and-assert-replay!
               ctx scenario :zero-recovered-evaluation)))
          (finally
            (release! scenario)))))))

(deftest failed-attempt-followed-by-successful-retry-is-valid-settlement
  (testing "a real failed child and its successful retry can freeze"
    (h/with-async-test-context [ctx]
      (reset! failure-retry-invocations 0)
      (let [scenario (setup-modeled! ctx "settlement-failed-retry")]
        (try
          (let [sheet-id
                (extraction-sheet!
                 ctx "failed-retry"
                 "ai.obney.orc.ontology.ev9p5-settlement-retry-recovery-regression-test/fail-once-then-author-one")
                first-trace (stable-uuid [(:seed scenario) :failed-first])
                first-result (execute-extraction! ctx scenario sheet-id first-trace)
                settled?
                (h/settle-until!
                 #(let [attempts (:extraction-attempts
                                  (first (ontology/get-source-passes
                                          ctx (:run-id scenario))))]
                    (and (= 2 (count attempts))
                         (= #{:failed :succeeded} (set (map :outcome attempts)))))
                 :timeout-ms 10000)
                attempts (:extraction-attempts
                          (first (ontology/get-source-passes
                                  ctx (:run-id scenario))))
                failed (first (filter #(= :failed (:outcome %)) attempts))
                succeeded (first (filter #(= :succeeded (:outcome %)) attempts))
                admitted
                (ontology/reconcile-attributed-concept-drafts!
                 ctx {:command/id
                      (stable-uuid [(:seed scenario) :retry-success :drafts])
                      :attempt-id (:attempt-id succeeded)})
                stage (record-extraction-stage! ctx (:run-id scenario))]
            (is (= :failure (:status first-result)) (pr-str first-result))
            (is settled? "the real retry processor produced a successful attempt")
            (is (= 2 (count attempts)))
            (is (= 2 (count (set (map :execution-trace-id attempts)))))
            (is (= first-trace (:execution-trace-id failed)))
            (is (uuid? (:execution-trace-id succeeded)))
            (is (not= first-trace (:execution-trace-id succeeded)))
            (is (= 1 (:drafts-produced succeeded)))
            (is (nil? (::anom/category admitted)) (pr-str admitted))
            (is (= :failure
                   (:root-status
                    (first (terminal-rows ctx (:execution-trace-id failed))))))
            (is (= :success
                   (:root-status
                    (first (terminal-rows ctx (:execution-trace-id succeeded))))))
            (is (= 1 (count (terminal-rows
                             ctx (:execution-trace-id failed)))))
            (is (= 1 (count (terminal-rows
                             ctx (:execution-trace-id succeeded)))))
            (is (= 1 (count (filter
                             #(= (:attempt-id succeeded) (:attempt %))
                             (ontology/get-concept-drafts
                              ctx (:run-id scenario)))))
                "the successful retry's one authored draft is durably admitted")
            (is (= 1 (count (events-of
                             ctx (:run-id scenario)
                             :ontology/execution-failure-recorded))))
            (is (= 1 (count (events-of
                             ctx (:run-id scenario)
                             :ontology/container-extraction-retry-requested))))
            (is (or (nil? (::anom/category stage))
                    (some #(= :extraction (:stage %))
                          (events-of ctx (:run-id scenario)
                                     :ontology/evolution-stage-completed)))
                (pr-str stage))
            (evaluate-and-assert-replay! ctx scenario :retry-evaluation))
          (finally
            (release! scenario)))))))

(deftest recovered-intake-failure-before-cutoff-is-valid-settlement
  (testing "an immutable intake failure recovered by a distinct valid Execution can freeze"
    (h/with-async-test-context [ctx]
      (let [fixtures ((fixture-fn 'publish-fixtures!) ctx "settlement-intake-recovery")
            started ((fixture-fn 'start-run!)
                     ctx fixtures "settlement-intake-recovery")]
        (try
          (let [pass (first (ontology/get-source-passes ctx (:run-id started)))
                selection
                (ontology/record-container-selection!
                 ctx {:command/id (stable-uuid [(:seed started) :selection])
                      :pass-id (:pass-id pass)
                      :selected-containers [p5/selected-container]})
                failed
                ((fixture-fn 'reconcile-model-evidence!)
                 ctx (assoc started :pass pass) (:malformed-author fixtures)
                 :failed true)
                recovered
                ((fixture-fn 'reconcile-model-evidence!)
                 ctx failed (:author fixtures) :recovered false)
                settled
                ((fixture-fn 'reconcile-extraction!)
                 ctx
                 ((fixture-fn 'execute-extraction!)
                  ctx recovered :recovered-input)
                 :recovered-input)
                stage (record-extraction-stage! ctx (:run-id settled))
                failures
                (ontology/get-producer-input-intake-failures
                 ctx (:run-id settled))
                failure (first failures)
                recovery (first (:recoveries failure))]
            (is (nil? (::anom/category selection)) (pr-str selection))
            (is (= 1 (count failures)))
            (is (= 1 (count (:recoveries failure))))
            (is (not= (:execution-trace failure)
                      (:recovery-execution recovery))
                "the recovery belongs to a distinct terminal Execution")
            (is (= 1 (count (terminal-rows
                             ctx (:execution-trace failure)))))
            (is (= 1 (count (terminal-rows
                             ctx (:recovery-execution recovery)))))
            (is (= 1 (count (events-of
                             ctx (:run-id settled)
                             :ontology/producer-input-intake-failure-recorded))))
            (is (= 1 (count (events-of
                             ctx (:run-id settled)
                             :ontology/producer-input-intake-recovery-recorded))))
            (is (or (nil? (::anom/category stage))
                    (some #(= :extraction (:stage %))
                          (events-of ctx (:run-id settled)
                                     :ontology/evolution-stage-completed)))
                (pr-str stage))
            (evaluate-and-assert-replay! ctx settled :intake-recovered-evaluation))
          (finally
            (release! started)))))))
