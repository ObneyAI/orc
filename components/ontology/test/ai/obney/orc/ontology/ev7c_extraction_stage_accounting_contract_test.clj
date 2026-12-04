(ns ai.obney.orc.ontology.ev7c-extraction-stage-accounting-contract-test
  "EV-7C propagated public integration contracts.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.
   Stable obligations: the exact 33 IDs owned by EV-7C."
  (:require [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test]
            [ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test]
            [ai.obney.orc.ontology.ev6-execution-safety-cap-test :as safety-fixture]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.todo-processor-v2.interface :as tp]))

(defn- fixture-fn [sym]
  (ns-resolve
   'ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test sym))

(defn- publish-root! [ctx]
  ((fixture-fn 'publish-root!) ctx))

(defn- create-ontology! [ctx]
  ((fixture-fn 'create-ontology!) ctx))

(defn- run-request [ontology-id run-id]
  ((fixture-fn 'request) ontology-id run-id))

(defn- pass-for [ctx run-id]
  (first (ontology/get-source-passes ctx run-id)))

(defn- select! [ctx pass-id]
  ((fixture-fn 'select!) ctx pass-id))

(defn- events [ctx]
  (vec (h/read-all-events ctx)))

(defn- run-events-of [ctx run-id event-type]
  (filterv #(and (= event-type (:event/type %))
                 (= run-id (:run-id %)))
           (events ctx)))

(defn- node-failure-event [ctx trace-id]
  (first
   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                 (= trace-id (:tick-id %))
                 (= :failure (:status %)))
           (events ctx))))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-mandatory-failure-wrapper! [ctx]
  (let [child-id ((fixture-fn 'publish-failing-child!) ctx)
        root-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map
                      [:limits [:vector
                                [:map
                                 [:dimension :keyword]
                                 [:amount :int]
                                 [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map
              [:name :string]
              [:signals [:vector
                         [:map
                          [:signal :keyword]
                          [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :selection-recorded :boolean
             :source-pass-id :uuid
             :container-key :string
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]})
           (orc/sequence "EV-7C mandatory extraction wrapper"
             (orc/code "record selected Container"
               :fn "ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test/record-fixture-selection"
               :reads [:evolution-run-id]
               :writes [:selection-recorded :source-pass-id :container-key])
             (orc/delegate "run failing extraction child"
               :target-sheet-id child-id
               :reads [:source-pass-id :container-key]
               :writes [:concept-drafts]
               :timeout-ms 5000))))]
    (publish! ctx root-id "EV-7C deterministic mandatory-failure wrapper")
    {:root-id root-id :child-id child-id}))

(defn prepare-pre-attempt-inputs
  [{:keys [inputs] :as ctx}]
  {:source-pass-id
   (:pass-id (first (ontology/get-source-passes ctx (:evolution-run-id inputs))))
   :evolution-stage :extraction})

(defn- publish-pre-attempt-failure-wrapper! [ctx]
  (let [child-id ((fixture-fn 'publish-pre-attempt-failure!) ctx)
        root-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map
                      [:limits [:vector
                                [:map
                                 [:dimension :keyword]
                                 [:amount :int]
                                 [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map
              [:name :string]
              [:signals [:vector
                         [:map
                          [:signal :keyword]
                          [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :source-pass-id :uuid
             :evolution-stage :keyword})
           (orc/sequence "EV-7C mandatory pre-attempt wrapper"
             (orc/code "prepare extraction stage"
               :fn "ai.obney.orc.ontology.ev7c-extraction-stage-accounting-contract-test/prepare-pre-attempt-inputs"
               :reads [:evolution-run-id]
               :writes [:source-pass-id :evolution-stage])
             (orc/delegate "run failing pre-attempt child"
               :target-sheet-id child-id
               :reads [:source-pass-id :evolution-stage]
               :writes []
               :timeout-ms 5000))))]
    (publish! ctx root-id "EV-7C deterministic pre-attempt-failure wrapper")
    {:root-id root-id :child-id child-id}))

(defn continue-after-optional-failure [_]
  {:continued true})

(defn- publish-optional-failure-wrapper! [ctx]
  (let [child-id ((fixture-fn 'publish-failing-child!) ctx)
        root-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid
             :ontology-id :uuid
             :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map
                      [:limits [:vector
                                [:map
                                 [:dimension :keyword]
                                 [:amount :int]
                                 [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map
              [:name :string]
              [:signals [:vector
                         [:map
                          [:signal :keyword]
                          [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :selection-recorded :boolean
             :source-pass-id :uuid
             :container-key :string
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]
             :continued :boolean})
           (orc/sequence "EV-7C optional extraction wrapper"
             (orc/code "record selected Container"
               :fn "ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test/record-fixture-selection"
               :reads [:evolution-run-id]
               :writes [:selection-recorded :source-pass-id :container-key])
             (orc/fallback "degrade optional extraction"
               (orc/delegate "run failing optional extraction child"
                 :target-sheet-id child-id
                 :reads [:source-pass-id :container-key]
                 :writes [:concept-drafts]
                 :timeout-ms 5000)
               (orc/code "continue wrapper"
                 :fn "ai.obney.orc.ontology.ev7c-extraction-stage-accounting-contract-test/continue-after-optional-failure"
                 :reads []
                 :writes [:continued]))))) ]
    (publish! ctx root-id "EV-7C deterministic optional-failure wrapper")
    {:root-id root-id :child-id child-id}))

(defn- index-of-event [all-events predicate]
  (first (keep-indexed #(when (predicate %2) %1) all-events)))

(defn- processors-for-topic [topic]
  (filterv (fn [[_ {:keys [topics]}]] (contains? topics topic))
           @tp/processor-registry*))

(defn- stop-topic-processors! [ctx topics]
  (doseq [[processor-name _]
          (mapcat processors-for-topic topics)]
    (when-let [processor (get-in ctx [:processors processor-name])]
      (tp/stop processor))))

(defn- deliver-topic! [ctx event]
  (doseq [[_ {:keys [handler-fn]}]
          (processors-for-topic (:event/type event))]
    (handler-fn (assoc ctx :event event))))

(defn- generic-stage-bypass! [ctx run-id]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command {:command/name :ontology/record-evolution-stage
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :run-id run-id
                    :stage :extraction})))

(defn- extraction-completions [ctx run-id]
  (filterv #(= :extraction (:stage %))
           (run-events-of ctx run-id :ontology/evolution-stage-completed)))

(defn- assert-bypass-blocked! [ctx guard run-id]
  (let [before (count (extraction-completions ctx run-id))
        result (generic-stage-bypass! ctx run-id)
        after (count (extraction-completions ctx run-id))]
    (is (some? (::anom/category result))
        (str guard " rejected the generic completion bypass: " (pr-str result)))
    (is (= before after)
        (str guard " cannot append an extraction completion"))))

(deftest every-public-execution-failure-has-one-stable-identity
  (testing "attempt-ceiling and pre-attempt paths expose the same stable failure ID on facts, causes, and projection"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [attempt-child-sheet ((fixture-fn 'publish-failing-child!) ctx)
            pre-attempt-child-sheet ((fixture-fn 'publish-pre-attempt-failure!) ctx)
            ontology-id (create-ontology! ctx)
            attempt-run-id (random-uuid)
            attempt-root (ontology/run-evolution!
                          ctx (run-request ontology-id attempt-run-id))
            attempt-pass-id (:pass-id (pass-for ctx attempt-run-id))
            selection (select! ctx attempt-pass-id)
            attempt-child
            (orc/execute ctx attempt-child-sheet
                         {:source-pass-id attempt-pass-id
                          :container-key "people"}
                         :parent-tick-id (:trace-id attempt-root))
            attempt-settled?
            (h/settle-until!
             #(and (= 1 (count (:failures
                                (ontology/get-evolver-run ctx attempt-run-id))))
                   (= 1 (count (run-events-of
                                ctx attempt-run-id
                                :ontology/evolution-stage-failed))))
             :timeout-ms 5000)

            pre-run-id (random-uuid)
            pre-root (ontology/run-evolution! ctx (run-request ontology-id pre-run-id))
            pre-pass-id (:pass-id (pass-for ctx pre-run-id))
            pre-child (orc/execute ctx pre-attempt-child-sheet
                                   {:source-pass-id pre-pass-id
                                    :evolution-stage :extraction}
                                   :parent-tick-id (:trace-id pre-root))
            pre-settled?
            (h/settle-until!
             #(and (= 1 (count (:failures
                                (ontology/get-evolver-run ctx pre-run-id))))
                   (= 1 (count (run-events-of
                                ctx pre-run-id
                                :ontology/evolution-stage-failed))))
             :timeout-ms 5000)]
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :failure (:status attempt-child)) (pr-str attempt-child))
        (is attempt-settled?)
        (is (= :failure (:status pre-child)) (pr-str pre-child))
        (is (uuid? (:node-id (node-failure-event ctx (:trace-id pre-child)))
                   )
            "the published pre-attempt child failed at an exact durable node")
        (is pre-settled?)

        (doseq [run-id [attempt-run-id pre-run-id]]
          (let [failure-event
                (first (run-events-of ctx run-id
                                      :ontology/execution-failure-recorded))
                stage-failure
                (first (run-events-of ctx run-id
                                      :ontology/evolution-stage-failed))
                projected-failure
                (first (:failures (ontology/get-evolver-run ctx run-id)))
                failure-id (:failure-id failure-event)]
            (is (uuid? failure-id)
                "ExecutionFailure exposes a stable public failure-id")
            (is (= failure-id (:failure-id stage-failure))
                "EvolutionStageFailed carries the exact ExecutionFailure identity")
            (is (= failure-id (:failure-id projected-failure))
                "the public run projection reads back the exact identity")
            (is (= 1
                   (count
                    (filter #(contains? (:event/tags %)
                                        [:execution-failure failure-id])
                            (run-events-of ctx run-id
                                           :ontology/execution-failure-recorded))))
                "the stable identity denotes exactly one durable failure fact")))))))

(deftest mandatory-attempt-ceiling-fails-wrapper-before-one-correlated-terminal
  (testing "the real failed delegate produces a durable request, ordinary root failure, and one immutable exact domain terminal"
    (h/with-async-test-context [ctx]
      (publish-mandatory-failure-wrapper! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            settled?
            (h/settle-until!
             #(let [run (ontology/get-evolver-run ctx run-id)]
                (and (= :terminal (:lifecycle run))
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/evolution-root-failure-requested)))
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/evolution-root-failure-confirmed)))
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/evolution-run-terminal)))))
             :timeout-ms 5000)
            run (ontology/get-evolver-run ctx run-id)
            failure-event (first (run-events-of
                                  ctx run-id
                                  :ontology/execution-failure-recorded))
            stage-failure (first (run-events-of
                                  ctx run-id :ontology/evolution-stage-failed))
            request-event (first (run-events-of
                                  ctx run-id
                                  :ontology/evolution-root-failure-requested))
            confirmation-event (first (run-events-of
                                       ctx run-id
                                       :ontology/evolution-root-failure-confirmed))
            terminal-event (first (run-events-of
                                   ctx run-id :ontology/evolution-run-terminal))
            all-events (events ctx)
            stage-index (index-of-event
                         all-events #(= (:event/id stage-failure) (:event/id %)))
            request-index (index-of-event
                           all-events #(= (:event/id request-event) (:event/id %)))
            root-terminal-index
            (index-of-event
             all-events
             #(and (= :sheet/tree-tick-completed (:event/type %))
                   (= (:trace-id result) (:tick-id %))
                   (= :failure (:root-status %))))
            confirmation-index
            (index-of-event
             all-events #(= (:event/id confirmation-event) (:event/id %)))
            terminal-index
            (index-of-event
             all-events #(= (:event/id terminal-event) (:event/id %)))
            failure-id (:failure-id failure-event)]
        (is (= :failure (:status result)) (pr-str result))
        (is settled? (pr-str run))
        (is (uuid? failure-id))
        (is (= failure-id (:failure-id stage-failure)))
        (is (= failure-id (:failure-id request-event)))
        (is (= failure-id (:failure-id confirmation-event)))
        (is (= failure-id (:failure-id terminal-event)))
        (is (= (:trace-id result) (:execution-trace-id run)))
        (is (= :terminal (:lifecycle run)))
        (is (= :failed (:outcome run)))
        (is (= :mandatory-stage-failed (:termination-reason run)))
        (is (= :extraction (:failed-stage run)))
        (is (= 1 (count (run-events-of
                         ctx run-id :ontology/evolution-run-terminal))))
        (is (every? integer? [stage-index request-index root-terminal-index
                              confirmation-index terminal-index]))
        (when (every? integer? [stage-index request-index root-terminal-index
                                confirmation-index terminal-index])
          (is (< stage-index request-index))
          (is (< request-index root-terminal-index))
          (is (< root-terminal-index confirmation-index))
          (is (< confirmation-index terminal-index)))))))

(deftest mandatory-pre-attempt-failure-has-the-same-correlated-terminal-chain
  (testing "failure before Container attempt creation still fails the ordinary wrapper and terminalizes by exact cause"
    (h/with-async-test-context [ctx]
      (publish-pre-attempt-failure-wrapper! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            settled?
            (h/settle-until!
             #(= :terminal (:lifecycle (ontology/get-evolver-run ctx run-id)))
             :timeout-ms 5000)
            run (ontology/get-evolver-run ctx run-id)
            failure-event (first (run-events-of
                                  ctx run-id
                                  :ontology/execution-failure-recorded))
            stage-failure (first (run-events-of
                                  ctx run-id :ontology/evolution-stage-failed))
            request-event (first (run-events-of
                                  ctx run-id
                                  :ontology/evolution-root-failure-requested))
            confirmation-event (first (run-events-of
                                       ctx run-id
                                       :ontology/evolution-root-failure-confirmed))
            terminal-event (first (run-events-of
                                   ctx run-id :ontology/evolution-run-terminal))
            failure-id (:failure-id failure-event)]
        (is (= :failure (:status result)) (pr-str result))
        (is settled? (pr-str run))
        (is (nil? (:attempt-id failure-event)))
        (is (uuid? failure-id))
        (is (= [failure-id failure-id failure-id failure-id]
               (mapv :failure-id
                     [stage-failure request-event confirmation-event
                      terminal-event])))
        (is (= 1 (count (:failures run))))
        (is (= failure-id (:failure-id (first (:failures run)))))
        (is (= :terminal (:lifecycle run)))
        (is (= :failed (:outcome run)))
        (is (= :mandatory-stage-failed (:termination-reason run)))
        (is (= :extraction (:failed-stage run)))
        (is (= 1 (count (run-events-of
                         ctx run-id
                         :ontology/evolution-root-failure-requested))))
        (is (= 1 (count (run-events-of
                         ctx run-id :ontology/evolution-run-terminal))))))))

(deftest mandatory-failure-policy-recovers-at-every-durable-checkpoint
  (testing "replaying the durable cause, request, confirmation, and terminal converges without duplicate accounts"
    (h/with-async-test-context [ctx]
      (publish-mandatory-failure-wrapper! ctx)
      (stop-topic-processors!
       ctx #{:ontology/evolution-stage-failed
             :ontology/evolution-root-failure-requested
             :ontology/evolution-root-failure-confirmed})
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            stage-failure
            (first (run-events-of ctx run-id :ontology/evolution-stage-failed))
            root-terminal
            (first
             (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                           (= (:trace-id result) (:tick-id %))
                           (= :failure (:root-status %)))
                     (events ctx)))]
        (is (= :failure (:status result)) (pr-str result))
        (is (some? stage-failure))
        (is (some? root-terminal))
        (is (seq (processors-for-topic :ontology/evolution-stage-failed))
            "a registered durable cause consumer exists")

        ;; Crash before the request: replay the already-landed stage cause.
        (doseq [_ (range 8)] (deliver-topic! ctx stage-failure))
        (let [request (first (run-events-of
                             ctx run-id
                             :ontology/evolution-root-failure-requested))]
          (is (some? request))
          (is (= 1 (count (run-events-of
                           ctx run-id
                           :ontology/evolution-root-failure-requested))))

          ;; Crash after request and after the root is durably terminal.
          (doseq [_ (range 8)] (deliver-topic! ctx request))
          (let [confirmation
                (first (run-events-of
                        ctx run-id
                        :ontology/evolution-root-failure-confirmed))]
            (is (some? confirmation))
            (is (= 1 (count (run-events-of
                             ctx run-id
                             :ontology/evolution-root-failure-confirmed))))

            ;; Crash after confirmation, then replay every checkpoint after the
            ;; immutable domain terminal has landed.
            (doseq [_ (range 8)] (deliver-topic! ctx confirmation))
            (let [terminal (first (run-events-of
                                  ctx run-id
                                  :ontology/evolution-run-terminal))]
              (is (some? terminal))
              (doseq [event [stage-failure request confirmation terminal]
                      _ (range 8)]
                (deliver-topic! ctx event))
              (is (= 1 (count (run-events-of
                               ctx run-id
                               :ontology/evolution-root-failure-requested))))
              (is (= 1 (count (run-events-of
                               ctx run-id
                               :ontology/evolution-root-failure-confirmed))))
              (is (= 1 (count (run-events-of
                               ctx run-id
                               :ontology/evolution-run-terminal))))
              (is (= (:failure-id stage-failure)
                     (:failure-id terminal)))
              (is (= :terminal
                     (:lifecycle (ontology/get-evolver-run ctx run-id)))))))))))

(deftest optional-failure-degrades-once-and-the-versioned-wrapper-continues
  (testing "the exact optional cause stays nonterminal, cannot complete extraction, and does not fail the wrapper"
    (h/with-async-test-context [ctx]
      (publish-optional-failure-wrapper! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            request (assoc (run-request ontology-id run-id)
                           :mandatory-stages
                           (disj (:mandatory-stages
                                  (run-request ontology-id run-id))
                                 :extraction))
            result (ontology/run-evolution! ctx request)
            settled?
            (h/settle-until!
             #(= 1 (count (run-events-of
                           ctx run-id
                           :ontology/optional-stage-degraded)))
             :timeout-ms 5000)
            run (ontology/get-evolver-run ctx run-id)
            failure (first (:failures run))
            degradation (first (run-events-of
                                ctx run-id
                                :ontology/optional-stage-degraded))
            root-values
            (orc/value-log-resolve-values
             (:event-store ctx) (:tenant-id ctx) (:trace-id result)
             (orc/get-tick-blackboard ctx (:trace-id result))
             [:continued])]
        (is (= :success (:status result)) (pr-str result))
        (is (= true (:continued root-values)))
        (is settled? (pr-str run))
        (is (= :running (:lifecycle run)))
        (is (nil? (:outcome run)))
        (is (uuid? (:failure-id failure)))
        (is (= (:failure-id failure) (:failure-id degradation)))
        (is (= :extraction (:stage degradation)))
        (is (= #{:extraction} (:degraded-stages run)))
        (is (= [degradation] (:stage-degradations run)))
        (is (not (contains? (:completed-stages run) :extraction)))
        (is (empty? (run-events-of
                     ctx run-id
                     :ontology/evolution-root-failure-requested)))
        (is (empty? (run-events-of
                     ctx run-id :ontology/evolution-run-terminal)))
        (doseq [_ (range 8)]
          (deliver-topic!
           ctx (first (run-events-of
                       ctx run-id :ontology/evolution-stage-failed))))
        (is (= 1 (count (run-events-of
                         ctx run-id
                         :ontology/optional-stage-degraded))))))))

(deftest extraction-completes-once-only-after-every-source-pass-settles
  (testing "one successful wave cannot complete a two-pass run; the second positive settled wave completes extraction exactly once"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-root! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            request (assoc (run-request ontology-id run-id)
                           :sources [{:type :csv :path "fixtures/ev7c-a.csv"}
                                     {:type :csv :path "fixtures/ev7c-b.csv"}])
            root (ontology/run-evolution! ctx request)
            [pass-a pass-b] (ontology/get-source-passes ctx run-id)
            selection-a ((fixture-fn 'select!) ctx (:pass-id pass-a))
            selection-b ((fixture-fn 'select!) ctx (:pass-id pass-b))
            child-a (orc/execute ctx child-id
                                 {:source-pass-id (:pass-id pass-a)
                                  :container-key "people"}
                                 :parent-tick-id (:trace-id root))
            first-settled?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            after-first (ontology/get-evolver-run ctx run-id)
            completed-after-first
            (run-events-of ctx run-id :ontology/evolution-stage-completed)
            child-b (orc/execute ctx child-id
                                 {:source-pass-id (:pass-id pass-b)
                                  :container-key "people"}
                                 :parent-tick-id (:trace-id root))
            second-settled?
            (h/settle-until!
             #(and (every? (fn [pass]
                             (= 1 (count (:extraction-attempts pass))))
                           (ontology/get-source-passes ctx run-id))
                   (= 1 (count (filter
                                (fn [event]
                                  (and (= :ontology/evolution-stage-completed
                                          (:event/type event))
                                       (= :extraction (:stage event))
                                       (= run-id (:run-id event))))
                                (events ctx)))))
             :timeout-ms 5000)
            after-second (ontology/get-evolver-run ctx run-id)
            extraction-completions
            (filterv #(= :extraction (:stage %))
                     (run-events-of ctx run-id
                                    :ontology/evolution-stage-completed))]
        (is (= :success (:status root)) (pr-str root))
        (is (nil? (:cognitect.anomalies/category selection-a))
            (pr-str selection-a))
        (is (nil? (:cognitect.anomalies/category selection-b))
            (pr-str selection-b))
        (is (= :success (:status child-a)) (pr-str child-a))
        (is first-settled?)
        (is (not (contains? (:completed-stages after-first) :extraction)))
        (is (empty? (filter #(= :extraction (:stage %))
                            completed-after-first)))
        (is (= :success (:status child-b)) (pr-str child-b))
        (is second-settled?)
        (is (contains? (:completed-stages after-second) :extraction))
        (is (= 1 (count extraction-completions)))
        (is (= run-id (:run-id (first extraction-completions))))
        (is (= :extraction (:stage (first extraction-completions))))))))

(deftest every-extraction-completion-guard-defeats-the-generic-stage-bypass
  (testing "all nine spec guards are enforced at the public Grain command boundary, not only by the happy-path processor"
    (h/with-async-test-context [ctx]
      ;; Guard 1: lifecycle must still be running.
      (reset! safety-fixture/safety-ticks 0)
      (#'safety-fixture/publish-capped-loop! ctx)
      (let [ontology-id (create-ontology! ctx)
            terminal-run-id (random-uuid)
            terminal-result
            (ontology/run-evolution!
             ctx (#'safety-fixture/request ontology-id terminal-run-id))]
        (is (= :failure (:status terminal-result)) (pr-str terminal-result))
        (is (= :terminal
               (:lifecycle (ontology/get-evolver-run ctx terminal-run-id))))
        (assert-bypass-blocked! ctx :run-not-running terminal-run-id))

      ;; Guard 9: a durable optional degradation cannot be laundered into
      ;; completion, even though its wrapper continued successfully.
      (publish-optional-failure-wrapper! ctx)
      (let [ontology-id (create-ontology! ctx)
            degraded-run-id (random-uuid)
            optional-request
            (update (run-request ontology-id degraded-run-id)
                    :mandatory-stages disj :extraction)
            optional-result (ontology/run-evolution! ctx optional-request)]
        (is (= :success (:status optional-result)) (pr-str optional-result))
        (is (h/settle-until!
             #(seq (:stage-degradations
                    (ontology/get-evolver-run ctx degraded-run-id)))
             :timeout-ms 5000))
        (assert-bypass-blocked! ctx :optional-degradation degraded-run-id))

      (let [{:keys [child-id]} (publish-root! ctx)
            ontology-id (create-ontology! ctx)
            ;; Guard 2: not every Source pass has recorded a selection.
            pending-run-id (random-uuid)
            _ (ontology/run-evolution!
               ctx (assoc (run-request ontology-id pending-run-id)
                          :sources [{:type :csv :path "fixtures/pending-a.csv"}
                                    {:type :csv :path "fixtures/pending-b.csv"}]))
            [pending-a _pending-b]
            (ontology/get-source-passes ctx pending-run-id)
            _ ((fixture-fn 'select!) ctx (:pass-id pending-a))

            ;; Guards 3 and 7: accepted empty selection is nonempty=false and
            ;; produces the explicit no-addressable-containers refusal.
            empty-run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id empty-run-id))
            empty-pass (pass-for ctx empty-run-id)
            _ ((fixture-fn 'select!) ctx (:pass-id empty-pass) [])

            refusal-run-id (random-uuid)
            _ (ontology/run-evolution!
               ctx (run-request ontology-id refusal-run-id))
            refusal-pass (pass-for ctx refusal-run-id)
            _ ((fixture-fn 'select!) ctx (:pass-id refusal-pass) [])

            ;; Guards 4 and 6: a selected key has neither a successful attempt
            ;; nor any positive-draft attempt.
            missing-run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id missing-run-id))
            missing-pass (pass-for ctx missing-run-id)
            _ ((fixture-fn 'select!) ctx (:pass-id missing-pass))]
        (is (h/settle-until!
             #(and (= :no-addressable-containers
                      (:refusal-reason (pass-for ctx empty-run-id)))
                   (= :no-addressable-containers
                      (:refusal-reason (pass-for ctx refusal-run-id))))
             :timeout-ms 5000))
        (assert-bypass-blocked! ctx :selection-not-recorded pending-run-id)
        (assert-bypass-blocked! ctx :empty-selected-containers empty-run-id)
        (assert-bypass-blocked! ctx :source-refusal refusal-run-id)
        (assert-bypass-blocked! ctx :missing-successful-key-attempt missing-run-id)

        ;; Guard 5: a real selected child is still running. The check uses the
        ;; durable child-start evidence, never a sleep as its assertion seam.
        (let [running-sheet
              ((fixture-fn 'publish-attributed-child!)
               ctx "running" "timeout-before-output")
              running-run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx (run-request ontology-id running-run-id))
              running-pass (pass-for ctx running-run-id)
              _ ((fixture-fn 'select!) ctx (:pass-id running-pass))
              execution
              (future
                (orc/execute ctx running-sheet
                             {:source-pass-id (:pass-id running-pass)
                              :container-key "people"
                              :container
                              {:name "people" :path "people.csv" :shape :table}
                              :current-evidence
                              {:sample-hash "ev7c-running"}}
                             :parent-tick-id (:trace-id root)))
              started?
              (h/settle-until!
               #(some (fn [event]
                        (and (= :sheet/tree-tick-started (:event/type event))
                             (= (:trace-id root) (:parent-tick-id event))))
                      (events ctx))
               :timeout-ms 5000)]
          (is started?)
          (assert-bypass-blocked! ctx :container-work-not-terminal
                                  running-run-id)
          (is (not= ::timeout (deref execution 5000 ::timeout))))

        ;; Guard 6 independently: a real terminal, successful attempt exists,
        ;; but it authored zero drafts. Pause only the wave consumer so no
        ;; downstream refusal can overlap this one guard.
        (when-let [wave-processor
                   (get-in ctx [:processors
                                :ontology/reconcile-terminal-extraction-wave])]
          (tp/stop wave-processor))
        (let [zero-sheet ((fixture-fn 'publish-zero-draft-child!) ctx)
              zero-run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx (run-request ontology-id zero-run-id))
              zero-pass (pass-for ctx zero-run-id)
              _ ((fixture-fn 'select!) ctx (:pass-id zero-pass))
              child
              (orc/execute
               ctx zero-sheet
               {:source-pass-id (:pass-id zero-pass)
                :container-key "people"
                :container
                {:name "people" :path "people.csv" :shape :table}
                :model-spec
                {:entity-types [{:type "Person"
                                 :kind "entity"
                                 :uri-keying-fields ["person-id"]}]}
                :current-evidence {:sample-hash "ev7c-zero"}
                :prior-extraction-report nil}
               :parent-tick-id (:trace-id root))]
          (is (= :success (:status child)) (pr-str child))
          (is (h/settle-until!
               #(let [attempt (first (:extraction-attempts
                                      (pass-for ctx zero-run-id)))]
                  (and (= :succeeded (:outcome attempt))
                       (zero? (:drafts-produced attempt))))
               :timeout-ms 5000))
          (is (nil? (:refusal-reason (pass-for ctx zero-run-id))))
          (assert-bypass-blocked! ctx :no-positive-draft-attempt zero-run-id))

        ;; Guard 8: keep the exact stage failure durable while policy consumers
        ;; are stopped, then attack the generic completion command.
        (stop-topic-processors! ctx #{:ontology/evolution-stage-failed})
        (let [failure-sheet ((fixture-fn 'publish-failing-child!) ctx)
              failed-run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx (run-request ontology-id failed-run-id))
              failed-pass (pass-for ctx failed-run-id)
              _ ((fixture-fn 'select!) ctx (:pass-id failed-pass))
              child (orc/execute ctx failure-sheet
                                 {:source-pass-id (:pass-id failed-pass)
                                  :container-key "people"}
                                 :parent-tick-id (:trace-id root))]
          (is (= :failure (:status child)) (pr-str child))
          (is (h/settle-until!
               #(seq (run-events-of ctx failed-run-id
                                    :ontology/evolution-stage-failed))
               :timeout-ms 5000))
          (assert-bypass-blocked! ctx :extraction-stage-failure
                                  failed-run-id))))))

(deftest concurrent-distinct-optional-causes-stay-run-and-tenant-scoped
  (testing "distinct failures degrade independently, same-cause replay converges, and neither run nor tenant evidence crosses scope"
    (h/with-async-test-context [ctx]
      (let [{:keys [root-id]} (publish-root! ctx)
            failure-sheet ((fixture-fn 'publish-failing-child!) ctx)
            ontology-id (create-ontology! ctx)
            run-a-id (random-uuid)
            run-b-id (random-uuid)
            people {:name "people" :path "people.csv" :shape :table}
            organizations {:name "organizations"
                           :path "organizations.csv"
                           :shape :table}
            optional-request
            (fn [run-id]
              (update (run-request ontology-id run-id)
                      :mandatory-stages disj :extraction))
            root-a (ontology/run-evolution! ctx (optional-request run-a-id))
            root-b (ontology/run-evolution! ctx (optional-request run-b-id))
            pass-a (pass-for ctx run-a-id)
            pass-b (pass-for ctx run-b-id)
            _ ((fixture-fn 'select!) ctx (:pass-id pass-a)
               [people organizations])
            _ ((fixture-fn 'select!) ctx (:pass-id pass-b))
            a-executions
            (mapv
             (fn [container-key]
               (future
                 (orc/execute ctx failure-sheet
                              {:source-pass-id (:pass-id pass-a)
                               :container-key container-key}
                              :parent-tick-id (:trace-id root-a))))
             ["people" "organizations"])
            b-execution
            (future
              (orc/execute ctx failure-sheet
                           {:source-pass-id (:pass-id pass-b)
                            :container-key "people"}
                           :parent-tick-id (:trace-id root-b)))]
        (is (= root-id (:sheet-id (orc/get-tick ctx (:trace-id root-a)))))
        (doseq [execution (conj (vec a-executions) b-execution)]
          (is (= :failure (:status (deref execution 5000 ::timeout)))))
        (is (h/settle-until!
             #(and (= 2 (count (:failures
                                (ontology/get-evolver-run ctx run-a-id))))
                   (= 1 (count (:failures
                                (ontology/get-evolver-run ctx run-b-id))))
                   (= 2 (count (run-events-of
                                ctx run-a-id :ontology/optional-stage-degraded)))
                   (= 1 (count (run-events-of
                                ctx run-b-id :ontology/optional-stage-degraded))))
             :timeout-ms 5000))
        (let [run-a (ontology/get-evolver-run ctx run-a-id)
              run-b (ontology/get-evolver-run ctx run-b-id)
              failures-a (:failures run-a)
              failures-b (:failures run-b)
              degradations-a
              (run-events-of ctx run-a-id :ontology/optional-stage-degraded)
              degradations-b
              (run-events-of ctx run-b-id :ontology/optional-stage-degraded)
              ids-a (set (map :failure-id failures-a))
              ids-b (set (map :failure-id failures-b))
              foreign-ctx (assoc ctx :tenant-id (random-uuid))]
          (is (= 2 (count ids-a)))
          (is (= 1 (count ids-b)))
          (is (empty? (set/intersection ids-a ids-b)))
          (is (= ids-a (set (map :failure-id degradations-a))))
          (is (= ids-b (set (map :failure-id degradations-b))))
          (is (= #{:extraction} (:degraded-stages run-a)))
          (is (= #{:extraction} (:degraded-stages run-b)))
          (is (= :running (:lifecycle run-a)))
          (is (= :running (:lifecycle run-b)))
          (is (not (contains? (:completed-stages run-a) :extraction)))
          (is (not (contains? (:completed-stages run-b) :extraction)))
          (is (nil? (ontology/get-evolver-run foreign-ctx run-a-id)))
          (is (nil? (ontology/get-evolver-run foreign-ctx run-b-id)))

          (let [causes-a
                (run-events-of ctx run-a-id :ontology/evolution-stage-failed)]
            (doseq [cause causes-a
                    delivery (repeatedly 8
                                         #(future (deliver-topic! ctx cause)))]
              @delivery)
            (is (= 2 (count (run-events-of
                             ctx run-a-id
                             :ontology/optional-stage-degraded))))
            (is (= 1 (count (run-events-of
                             ctx run-b-id
                             :ontology/optional-stage-degraded))))))))))
