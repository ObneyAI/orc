(ns ai.obney.orc.ontology.ev7b-extraction-failure-retry-adversarial-test
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface.protocol :as kvp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test]
            [ai.obney.orc.ontology.ev5a-linked-terminal-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defrecord InspectionMemoryKV [state]
  kvp/KVStore
  (start [this] this)
  (stop [_] nil)
  (get! [_ {:keys [k]}] (get @state (vec k)))
  (put! [_ {:keys [k v]}]
    (swap! state assoc (vec k) v)
    nil)
  (put-batch! [_ {:keys [entries]}]
    (swap! state
           (fn [current]
             (reduce (fn [result {:keys [k v]}]
                       (assoc result (vec k) v))
                     current entries)))
    nil))

(defn- create-inspection-memory-context []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory}
                               :event-pubsub ps
                               :logger nil})
        cache (kvp/start (->InspectionMemoryKV (atom {})))
        base-ctx {:event-store event-store
                  :cache cache
                  :tenant-id #uuid "00000000-0000-0000-0000-000000000000"
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  :llm-provider :openrouter}
        processors
        (reduce-kv
         (fn [acc proc-name {:keys [handler-fn topics]}]
           (assoc acc proc-name
                  (tp/start
                   (cond-> {:event-pubsub ps
                            :topics topics
                            :handler-fn handler-fn
                            :context base-ctx}
                     (= "evaluation" (namespace proc-name))
                     (assoc :processor-name proc-name)))))
         {}
         @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- fixture-fn [sym]
  (ns-resolve
   'ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test sym))

(defn- events [ctx]
  (vec (h/read-all-events ctx)))

(defn- events-of [ctx run-id event-type]
  (filterv #(and (= event-type (:event/type %))
                 (= run-id (:run-id %)))
           (events ctx)))

(defn- ev5-fn [sym]
  (ns-resolve 'ai.obney.orc.ontology.ev5a-linked-terminal-contract-test sym))

(def stale-output-invocations (atom 0))
(def condition-only-input-invocations (atom 0))

(defn write-partial-container-value [{:keys [inputs]}]
  (if-let [evidence (:current-evidence inputs)]
    {:partial-marker (str "partial:" (:container-key inputs))
     :current-evidence
     (update evidence :sample-hash str ":observed-inside-child")}
    (throw (ex-info "EV-7B retry lost caller-owned read-write input"
                    {:input-key :current-evidence}))))

(defn explode-after-partial-container-value [{:keys [inputs]}]
  (throw (ex-info "EV-7B exact composite leaf explosion"
                  {:partial-marker (:partial-marker inputs)})))

(defn explode-after-condition-only-input [{:keys [inputs]}]
  (swap! condition-only-input-invocations inc)
  (throw (ex-info "EV-7B condition-authorized leaf explosion"
                  {:container-key (:container-key inputs)})))

(defn- publish-condition-only-input-probe! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-condition-only-input/"
                            (random-uuid))
           (orc/blackboard
            {:source-pass-id :uuid
             :container-key :string
             :route-to-extraction :boolean
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]})
           (orc/sequence "condition-controlled-container-root"
             (orc/condition "route-to-extraction"
               :check {:key :route-to-extraction :op :equals :value true})
             (orc/code "condition-authorized-extraction"
               :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-adversarial-test/explode-after-condition-only-input"
               :reads [:source-pass-id :container-key]
               :writes [:concept-drafts]))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B condition-only input inspection probe"))
    sheet-id))

(defn- publish-composite-failure-probe! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-composite-failure/"
                            (random-uuid))
           (orc/blackboard
            {:source-pass-id :uuid
             :container-key :string
             :container [:map {:closed true}
                         [:name :string]
                         [:path :string]
                         [:shape :keyword]]
             :current-evidence [:map {:closed true} [:sample-hash :string]]
             :partial-marker :string
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]})
           (orc/sequence "composite-container-root"
             (orc/sequence "inner-container-composite"
               (orc/code "write-partial-container-value"
                 :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-adversarial-test/write-partial-container-value"
                 :reads [:source-pass-id :container-key :container
                         :current-evidence]
                 :writes [:partial-marker :current-evidence])
               (orc/code "explode-after-partial-container-value"
                 :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-adversarial-test/explode-after-partial-container-value"
                 :reads [:partial-marker]
                 :writes [:concept-drafts])))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B composite failure inspection probe"))
    sheet-id))

(defn author-zero-for-stale-output-probe [{:keys [inputs]}]
  (swap! stale-output-invocations inc)
  {:concept-drafts []
   :extraction-report
   {:container (get-in inputs [:container :name])
    :draft-count 0
    :invocation 1}})

(defn- publish-stale-output-probe! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-stale-output-probe/"
                            (random-uuid))
           (orc/blackboard
            {:source-pass-id :uuid
             :container-key :string
             :container [:map {:closed true}
                         [:name :string]
                         [:path :string]
                         [:shape :keyword]]
             :model-spec
             [:map {:closed true}
              [:entity-types
               [:vector [:map {:closed true}
                         [:type :string]
                         [:kind :string]
                         [:uri-keying-fields [:vector :string]]]]]]
             :current-evidence [:map {:closed true} [:sample-hash :string]]
             :prior-extraction-report
             [:maybe [:map {:closed true}
                      [:container :string]
                      [:draft-count :int]
                      [:invocation :int]]]
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]
             :extraction-report
             [:map {:closed true}
              [:container :string]
              [:draft-count :int]
              [:invocation :int]]})
           (orc/fallback "extract-unless-output-is-already-present"
             (orc/condition "concept-drafts-already-present"
               :check {:key :concept-drafts :op :equals :value []})
             (orc/code "extract-exact-container"
               :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-adversarial-test/author-zero-for-stale-output-probe"
               :reads [:source-pass-id :container-key :container :model-spec
                       :current-evidence :prior-extraction-report]
               :writes [:concept-drafts :extraction-report]))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B stale output inspection probe"))
    sheet-id))

(deftest retry-cause-survives-a-crash-before-child-start
  (testing "the durable retry cause replays into one deterministic new child"
    (let [crash-count (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! crash-count inc))
                   (throw (ex-info "injected crash before retry child" {}))))}}]
        (reset! (var-get (fixture-fn 'retry-invocations)) 0)
        ((fixture-fn 'publish-root!) ctx)
        (let [child-sheet ((fixture-fn 'publish-retry-child!) ctx)
              ontology-id ((fixture-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx (((fixture-fn 'fixture-fn) 'run-request)
                         ontology-id run-id {}))
              pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
              _ ((fixture-fn 'select!) ctx pass-id)
              first-child
              (orc/execute ctx child-sheet
                           {:source-pass-id pass-id
                            :container-key "people"
                            :container (var-get (fixture-fn 'container-descriptor))
                            :current-evidence (var-get (fixture-fn 'current-evidence))}
                           :parent-tick-id (:trace-id root))
              cause-ready?
              (h/settle-until!
               #(= 1 (count (events-of
                             ctx run-id
                             :ontology/container-extraction-retry-requested)))
               :timeout-ms 5000)
              cause (first (events-of
                            ctx run-id
                            :ontology/container-extraction-retry-requested))
              handler
              (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                          'execute-requested-container-retry)]
          (is (= :failure (:status first-child)))
          (is cause-ready?)
          (is (= 1 @crash-count)
              "the crash is injected after the cause append and before work")
          (is (= 1 (count (:extraction-attempts
                           ((fixture-fn 'pass-for) ctx run-id)))))
          (handler (assoc ctx :event cause))
          (is (h/settle-until!
               #(= 2 (count (:extraction-attempts
                              ((fixture-fn 'pass-for) ctx run-id))))
               :timeout-ms 5000))
          (is (= 1 (count (events-of
                           ctx run-id
                           :ontology/container-extraction-retry-requested))))
          (is (= 2 (count ((fixture-fn 'sheet-child-traces)
                           ctx (:trace-id root) child-sheet)))))))))

(deftest concurrent-retry-deliveries-start-one-work-item
  (testing "duplicate concurrent delivery of one retry cause converges on one child"
    (h/with-async-test-context [ctx]
      (reset! (var-get (fixture-fn 'retry-invocations)) 0)
      ((fixture-fn 'publish-root!) ctx)
      (let [child-sheet ((fixture-fn 'publish-retry-child!) ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx (((fixture-fn 'fixture-fn) 'run-request)
                       ontology-id run-id {}))
            pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
            _ ((fixture-fn 'select!) ctx pass-id)
            first-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container (var-get (fixture-fn 'container-descriptor))
                          :current-evidence (var-get (fixture-fn 'current-evidence))}
                         :parent-tick-id (:trace-id root))
            settled?
            (h/settle-until!
             #(= 2 (count (:extraction-attempts
                            ((fixture-fn 'pass-for) ctx run-id))))
             :timeout-ms 5000)
            cause (first (events-of
                          ctx run-id
                          :ontology/container-extraction-retry-requested))
            handler
            (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                        'execute-requested-container-retry)
            deliveries (doall (repeatedly 8 #(future (handler (assoc ctx :event cause)))))]
        (is (= :failure (:status first-child)))
        (is settled?)
        (doseq [delivery deliveries] @delivery)
        (Thread/sleep 100)
        (is (= 1 (count (events-of
                         ctx run-id
                         :ontology/container-extraction-retry-requested))))
        (is (= 2 (count (:extraction-attempts
                         ((fixture-fn 'pass-for) ctx run-id)))))
        (is (= 2 (count ((fixture-fn 'sheet-child-traces)
                         ctx (:trace-id root) child-sheet)))
            "one cause may start its deterministic child only once")))))

(deftest terminal-child-reconciles-after-a-pre-append-producer-crash
  (testing "durable child terminal evidence backfills one attempt/failure after producer restart"
    (let [crash-count (atom 0)
          armed? (atom false)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-extraction-reconciliation-fn
               (fn [_]
                 (when (and @armed? (= 1 (swap! crash-count inc)))
                   (throw (ex-info "injected crash before attempt append" {}))))}}]
        ((fixture-fn 'publish-root!) ctx)
        (let [child-sheet ((fixture-fn 'publish-failing-child!) ctx)
              ontology-id ((fixture-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((fixture-fn 'request) ontology-id run-id))
              pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
              _ ((fixture-fn 'select!) ctx pass-id)
              _ (tp/stop
                 (get-in ctx [:processors
                              :ontology/reconcile-terminal-container-child]))
              _ (reset! armed? true)
              child (orc/execute ctx child-sheet
                                 {:source-pass-id pass-id
                                  :container-key "people"}
                                 :parent-tick-id (:trace-id root))
              completion
              (first (filter #(and (= :sheet/tree-tick-completed
                                       (:event/type %))
                                   (= (:trace-id child) (:tick-id %)))
                             (events ctx)))
              handler
              (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                          'reconcile-terminal-container-child)]
          (is (= :failure (:status child)))
          (is (empty? (:extraction-attempts
                       ((fixture-fn 'pass-for) ctx run-id))))
          (is (empty? (:failures (ontology/get-evolver-run ctx run-id))))
          (is (thrown-with-msg?
               clojure.lang.ExceptionInfo
               #"injected crash before attempt append"
               (handler (assoc ctx :event completion))))
          (is (= 1 @crash-count))
          (is (empty? (:extraction-attempts
                       ((fixture-fn 'pass-for) ctx run-id))))
          (handler (assoc ctx :event completion))
          (is (h/settle-until!
               #(and (= 1 (count (:extraction-attempts
                                   ((fixture-fn 'pass-for) ctx run-id))))
                     (= 1 (count (:failures
                                  (ontology/get-evolver-run ctx run-id)))))
               :timeout-ms 5000))
          (is (= 1 (count (events-of
                           ctx run-id
                           :ontology/container-extraction-attempt-recorded))))
          (is (= 1 (count (events-of
                           ctx run-id
                           :ontology/execution-failure-recorded)))))))))

(deftest one-failure-command-id-cannot-name-different-node-facts
  (testing "stable command identity fails closed when trace/node evidence changes"
    (h/with-async-test-context [ctx]
      ((fixture-fn 'publish-root!) ctx)
      (let [failure-sheet ((fixture-fn 'publish-pre-attempt-failure!) ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'request) ontology-id run-id))
            pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            child-a (orc/execute ctx failure-sheet
                                 {:source-pass-id pass-id
                                  :evolution-stage :extraction}
                                 :parent-tick-id (:trace-id root))
            child-b (orc/execute ctx failure-sheet
                                 {:source-pass-id pass-id
                                  :evolution-stage :extraction}
                                 :parent-tick-id (:trace-id root))
            node-a ((fixture-fn 'node-failure-event) ctx (:trace-id child-a))
            node-b ((fixture-fn 'node-failure-event) ctx (:trace-id child-b))
            boundary (ns-resolve 'ai.obney.orc.ontology.interface
                                 'record-pre-attempt-execution-failure!)
            command-id (random-uuid)
            call (fn [child node]
                   (if boundary
                     (boundary ctx {:command/id command-id
                                    :pass-id pass-id
                                    :stage :extraction
                                    :execution-trace-id (:trace-id child)
                                    :failed-node-id (:node-id node)})
                     {::anom/category ::anom/unavailable}))
            accepted (call child-a node-a)
            conflict (call child-b node-b)]
        (is (some? boundary))
        (is (nil? (::anom/category accepted)) (pr-str accepted))
        (is (some? (::anom/category conflict)) (pr-str conflict))
        (is (= 1 (count (:failures
                         (ontology/get-evolver-run ctx run-id)))))
        (is (= (:trace-id child-a)
               (:execution-trace-id
                (first (:failures
                        (ontology/get-evolver-run ctx run-id))))))))))

(deftest duplicate-terminal-child-delivery-appends-one-attempt-and-failure
  (testing "concurrent processor delivery converges on the exact tuple"
    (h/with-async-test-context [ctx]
      ((fixture-fn 'publish-root!) ctx)
      (let [child-sheet ((fixture-fn 'publish-failing-child!) ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'request) ontology-id run-id))
            pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
            _ ((fixture-fn 'select!) ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            child (orc/execute ctx child-sheet
                               {:source-pass-id pass-id
                                :container-key "people"}
                               :parent-tick-id (:trace-id root))
            completion
            (first (filter #(and (= :sheet/tree-tick-completed
                                     (:event/type %))
                                 (= (:trace-id child) (:tick-id %)))
                           (events ctx)))
            handler
            (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                        'reconcile-terminal-container-child)
            deliveries
            (doall (repeatedly 8 #(future (handler (assoc ctx :event completion)))))]
        (is (= :failure (:status child)))
        (doseq [delivery deliveries] @delivery)
        (is (h/settle-until!
             #(and (= 1 (count (:extraction-attempts
                                 ((fixture-fn 'pass-for) ctx run-id))))
                   (= 1 (count (:failures
                                (ontology/get-evolver-run ctx run-id)))))
             :timeout-ms 5000))
        (is (= 1 (count (events-of
                         ctx run-id
                         :ontology/container-extraction-attempt-recorded))))
        (is (= 1 (count (events-of
                         ctx run-id
                         :ontology/execution-failure-recorded))))))))

(deftest terminal-run-suppresses-a-queued-retry-cause
  (testing "a durable retry cause cannot start work after cancellation terminalizes the run"
    (let [crash-count (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! crash-count inc))
                   (throw (ex-info "hold retry until cancellation" {}))))}}]
        ((ev5-fn 'publish-canonical!)
         ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
        (let [child-sheet ((fixture-fn 'publish-failing-child!) ctx)
              ontology-id ((ev5-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              running-call
              (future
                (ontology/run-evolution!
                 ctx ((ev5-fn 'request) ontology-id run-id)))
              linked ((ev5-fn 'wait-for-linked-run) ctx run-id)
              pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
              _ ((fixture-fn 'select!) ctx pass-id)
              child (orc/execute ctx child-sheet
                                 {:source-pass-id pass-id
                                  :container-key "people"}
                                 :parent-tick-id (:execution-trace-id linked))
              cause-ready?
              (h/settle-until!
               #(and (= 1 @crash-count)
                     (= 1 (count (events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              cause (first (events-of
                            ctx run-id
                            :ontology/container-extraction-retry-requested))
              handler
              (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                          'execute-requested-container-retry)]
          (try
            (is (= :failure (:status child)))
            (is cause-ready?)
            ((ev5-fn 'cancel-evolution!) ctx run-id)
            (is (h/settle-until!
                 #(= :terminal (:lifecycle
                                (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000))
            (handler (assoc ctx :event cause))
            (Thread/sleep 100)
            (is (= 1 (count ((fixture-fn 'sheet-child-traces)
                             ctx (:execution-trace-id linked) child-sheet)))
                "terminal lifecycle suppresses the queued work item")
            (is (= 1 (count (:extraction-attempts
                             ((fixture-fn 'pass-for) ctx run-id)))))
            (finally
              (future-cancel running-call))))))))

(deftest stale-wave-replay-cannot-repeat-recovery
  (testing "an older immutable attempt frontier cannot act after recovery advances the pass"
    (h/with-async-test-context [ctx]
      (reset! (var-get (fixture-fn 'zero-draft-invocations)) 0)
      ((fixture-fn 'publish-root!) ctx)
      (let [child-sheet ((fixture-fn 'publish-zero-draft-child!) ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx (((fixture-fn 'fixture-fn) 'run-request)
                       ontology-id run-id {}))
            pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
            _ ((fixture-fn 'select!) ctx pass-id)
            first-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container (var-get (fixture-fn 'container-descriptor))
                          :model-spec {:entity-types
                                       [{:type "Person" :kind "entity"
                                         :uri-keying-fields ["person-id"]}]}
                          :current-evidence (var-get (fixture-fn 'current-evidence))
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            settled?
            (h/settle-until!
             #(and (= 2 (count (:extraction-attempts
                                 ((fixture-fn 'pass-for) ctx run-id))))
                   (= :empty-extraction
                      (:reason (first (ontology/get-source-refusals
                                       ctx ontology-id)))))
             :timeout-ms 5000)
            waves (events-of ctx run-id :ontology/extraction-wave-reconciled)
            stale-wave (first (sort-by #(count (:frontier-attempt-ids %)) waves))
            handler
            (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                        'reconcile-zero-draft-wave)
            replay (handler (assoc ctx :event stale-wave))]
        (is (= :success (:status first-child)))
        (is settled?)
        (is (some? (::anom/category replay)) (pr-str replay))
        (is (= 1 (count (events-of
                         ctx run-id
                         :ontology/container-extraction-recovery-requested))))
        (is (= 2 (count ((fixture-fn 'sheet-child-traces)
                         ctx (:trace-id root) child-sheet))))
        (is (= 1 (count (ontology/get-source-refusals ctx ontology-id))))))))

(deftest pre-attempt-failure-rejects-other-tenant-pass-and-node
  (testing "each scope dimension fails closed against the same real failed child"
    (h/with-async-test-context [ctx]
      ((fixture-fn 'publish-root!) ctx)
      (let [failure-sheet ((fixture-fn 'publish-pre-attempt-failure!) ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx (((fixture-fn 'fixture-fn) 'run-request)
                       ontology-id run-id
                       {:sources [{:type :csv :path "a.csv"}
                                  {:type :csv :path "b.csv"}]}))
            [pass-a pass-b] (ontology/get-source-passes ctx run-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            child (orc/execute ctx failure-sheet
                               {:source-pass-id (:pass-id pass-a)
                                :evolution-stage :extraction}
                               :parent-tick-id (:trace-id root))
            node ((fixture-fn 'node-failure-event) ctx (:trace-id child))
            params {:command/id (random-uuid)
                    :pass-id (:pass-id pass-a)
                    :stage :extraction
                    :execution-trace-id (:trace-id child)
                    :failed-node-id (:node-id node)}
            other-tenant
            (ontology/record-pre-attempt-execution-failure!
             (assoc ctx :tenant-id (random-uuid)) params)
            other-pass
            (ontology/record-pre-attempt-execution-failure!
             ctx (assoc params :command/id (random-uuid)
                        :pass-id (:pass-id pass-b)))
            other-node
            (ontology/record-pre-attempt-execution-failure!
             ctx (assoc params :command/id (random-uuid)
                        :failed-node-id (random-uuid)))]
        (is (= :failure (:status child)))
        (is (some? (::anom/category other-tenant)) (pr-str other-tenant))
        (is (some? (::anom/category other-pass)) (pr-str other-pass))
        (is (some? (::anom/category other-node)) (pr-str other-node))
        (is (empty? (:failures (ontology/get-evolver-run ctx run-id))))))))

(deftest successful-attempt-suppresses-later-failure-at-ceiling
  (testing "a selected Container that already succeeded cannot fail its stage after a later failed child"
    (h/with-async-test-context [ctx]
      ((fixture-fn 'publish-root!) ctx)
      (let [success-sheet ((fixture-fn 'publish-attributed-child!)
                           ctx "successful-sibling" "author-one")
            failure-sheet ((fixture-fn 'publish-failing-child!) ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx (((fixture-fn 'fixture-fn) 'run-request)
                       ontology-id run-id {}))
            pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
            _ ((fixture-fn 'select!) ctx pass-id)
            success (orc/execute
                     ctx success-sheet
                     {:source-pass-id pass-id
                      :container-key "people"
                      :container (var-get (fixture-fn 'container-descriptor))
                      :current-evidence (var-get (fixture-fn 'current-evidence))}
                     :parent-tick-id (:trace-id root))
            first-attempt? (h/settle-until!
                            #(= 1 (count (:extraction-attempts
                                          ((fixture-fn 'pass-for) ctx run-id))))
                            :timeout-ms 5000)
            failure (orc/execute ctx failure-sheet
                                 {:source-pass-id pass-id
                                  :container-key "people"}
                                 :parent-tick-id (:trace-id root))
            reconciled? (h/settle-until!
                         #(= 2 (count (:extraction-attempts
                                       ((fixture-fn 'pass-for) ctx run-id))))
                         :timeout-ms 5000)
            attempts (:extraction-attempts
                      ((fixture-fn 'pass-for) ctx run-id))]
        (is (= :success (:status success)) (pr-str success))
        (is first-attempt?)
        (is (= :failure (:status failure)) (pr-str failure))
        (is reconciled?)
        (is (= #{:succeeded :failed} (set (map :outcome attempts))))
        (is (= 1 (count (:failures (ontology/get-evolver-run ctx run-id))))
            "the exact failed child remains publicly visible")
        (is (empty? (events-of ctx run-id :ontology/evolution-stage-failed))
            "a prior success for this Container key satisfies extraction and suppresses stage failure")))))

(deftest successful-attempt-suppresses-later-retry-below-ceiling
  (testing "a selected Container that already succeeded cannot enqueue retry work after a later failed child"
    (h/with-async-test-context [ctx]
      ((fixture-fn 'publish-root!) ctx)
      (let [success-sheet ((fixture-fn 'publish-attributed-child!)
                           ctx "successful-sibling" "author-one")
            failure-sheet ((fixture-fn 'publish-failing-child!) ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx (((fixture-fn 'fixture-fn) 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 3}))
            pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
            _ ((fixture-fn 'select!) ctx pass-id)
            success (orc/execute
                     ctx success-sheet
                     {:source-pass-id pass-id
                      :container-key "people"
                      :container (var-get (fixture-fn 'container-descriptor))
                      :current-evidence (var-get (fixture-fn 'current-evidence))}
                     :parent-tick-id (:trace-id root))
            first-attempt? (h/settle-until!
                            #(= 1 (count (:extraction-attempts
                                          ((fixture-fn 'pass-for) ctx run-id))))
                            :timeout-ms 5000)
            failure (orc/execute ctx failure-sheet
                                 {:source-pass-id pass-id
                                  :container-key "people"}
                                 :parent-tick-id (:trace-id root))
            reconciled? (h/settle-until!
                         #(= 2 (count (:extraction-attempts
                                       ((fixture-fn 'pass-for) ctx run-id))))
                         :timeout-ms 5000)
            attempts (:extraction-attempts
                      ((fixture-fn 'pass-for) ctx run-id))]
        (is (= :success (:status success)) (pr-str success))
        (is first-attempt?)
        (is (= :failure (:status failure)) (pr-str failure))
        (is reconciled?)
        (is (= #{:succeeded :failed} (set (map :outcome attempts))))
        (is (empty? (events-of ctx run-id :ontology/container-extraction-retry-requested))
            "a prior same-key success suppresses retry work below the ceiling")
        (is (empty? (events-of ctx run-id :ontology/evolution-stage-failed)))))))

(deftest queued-retry-cause-is-suppressed-by-a-later-same-key-success
  (testing "failure-first ordering cannot start stale retry work after the Container succeeds"
    (let [crash-count (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! crash-count inc))
                   (throw (ex-info "hold retry until same-key success" {}))))}}]
        ((fixture-fn 'publish-root!) ctx)
        (let [failure-sheet ((fixture-fn 'publish-failing-child!) ctx)
              success-sheet ((fixture-fn 'publish-attributed-child!)
                             ctx "later-same-key-success" "author-one")
              ontology-id ((fixture-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx (((fixture-fn 'fixture-fn) 'run-request)
                         ontology-id run-id {}))
              pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
              _ ((fixture-fn 'select!) ctx pass-id)
              failed-child
              (orc/execute ctx failure-sheet
                           {:source-pass-id pass-id :container-key "people"}
                           :parent-tick-id (:trace-id root))
              cause-ready?
              (h/settle-until!
               #(and (= 1 @crash-count)
                     (= 1 (count (events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              cause (first (events-of
                            ctx run-id
                            :ontology/container-extraction-retry-requested))
              succeeded-child
              (orc/execute
               ctx success-sheet
               {:source-pass-id pass-id
                :container-key "people"
                :container (var-get (fixture-fn 'container-descriptor))
                :current-evidence (var-get (fixture-fn 'current-evidence))}
               :parent-tick-id (:trace-id root))
              success-recorded?
              (h/settle-until!
               #(some (fn [attempt] (= :succeeded (:outcome attempt)))
                      (:extraction-attempts
                       ((fixture-fn 'pass-for) ctx run-id)))
               :timeout-ms 5000)
              handler
              (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                          'execute-requested-container-retry)]
          (is (= :failure (:status failed-child)))
          (is cause-ready?)
          (is (= :success (:status succeeded-child)))
          (is success-recorded?)
          (handler (assoc ctx :event cause))
          (Thread/sleep 100)
          (is (= 1 (count ((fixture-fn 'sheet-child-traces)
                           ctx (:trace-id root) failure-sheet)))
              "the stale queued cause must not start a third same-key child after success")
          (is (= #{:failed :succeeded}
                 (set (map :outcome
                           (:extraction-attempts
                            ((fixture-fn 'pass-for) ctx run-id)))))))))))

(deftest recovery-does-not-reintroduce-prior-output-keys-as-child-inputs
  (testing "a recovery child cannot mistake a prior output for current child work"
    (h/with-async-test-context [ctx]
      (reset! stale-output-invocations 0)
      ((fixture-fn 'publish-root!) ctx)
      (let [child-sheet (publish-stale-output-probe! ctx)
            ontology-id ((fixture-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx (((fixture-fn 'fixture-fn) 'run-request)
                       ontology-id run-id {}))
            pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
            _ ((fixture-fn 'select!) ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            first-child
            (orc/execute
             ctx child-sheet
             {:source-pass-id pass-id
              :container-key "people"
              :container (var-get (fixture-fn 'container-descriptor))
              :model-spec {:entity-types
                           [{:type "Person" :kind "entity"
                             :uri-keying-fields ["person-id"]}]}
              :current-evidence (var-get (fixture-fn 'current-evidence))
              :prior-extraction-report nil}
             :parent-tick-id (:trace-id root))
            cause-ready?
            (h/settle-until!
             #(= 1 (count (events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            cause (first (events-of
                          ctx run-id
                          :ontology/container-extraction-recovery-requested))
            handler
            (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                        'execute-requested-container-recovery)
            recovery (handler (assoc ctx :event cause))
            reconciled?
            (h/settle-until!
             #(= 2 (count (:extraction-attempts
                            ((fixture-fn 'pass-for) ctx run-id))))
             :timeout-ms 5000)
            attempts (:extraction-attempts
                      ((fixture-fn 'pass-for) ctx run-id))]
        (is (= :success (:status first-child)) (pr-str first-child))
        (is cause-ready?)
        (is (= 2 @stale-output-invocations)
            "recovery must execute extraction instead of taking the stale-output branch")
        (is (= :success (:status recovery)) (pr-str recovery))
        (is reconciled?)
        (is (= 2 (count (filter #(= :succeeded (:outcome %)) attempts))))))))

(deftest composite-container-failure-is-attributed-to-the-exact-causative-leaf
  (testing "partial output plus bubbled composite failures retain exact leaf evidence across retry"
    (let [ctx (create-inspection-memory-context)]
      (try
        ((fixture-fn 'publish-root!) ctx)
        (let [child-sheet (publish-composite-failure-probe! ctx)
              ontology-id ((fixture-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx (((fixture-fn 'fixture-fn) 'run-request)
                         ontology-id run-id
                         {:max-container-extraction-attempts 2}))
              pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
              selection ((fixture-fn 'select!) ctx pass-id)
              first-child
              (orc/execute
               ctx child-sheet
               {:source-pass-id pass-id
                :container-key "people"
                :container (var-get (fixture-fn 'container-descriptor))
                :current-evidence (var-get (fixture-fn 'current-evidence))}
               :parent-tick-id (:trace-id root))
              settled?
              (h/settle-until!
               #(and (= 2 (count (:extraction-attempts
                                  ((fixture-fn 'pass-for) ctx run-id))))
                     (= 2 (count (:failures
                                  (ontology/get-evolver-run ctx run-id)))))
               :timeout-ms 5000)
              attempts (:extraction-attempts
                        ((fixture-fn 'pass-for) ctx run-id))
              failures (:failures (ontology/get-evolver-run ctx run-id))
              first-trace (:trace-id first-child)
              retry-trace (some #(when (not= first-trace
                                              (:execution-trace-id %))
                                   (:execution-trace-id %))
                                attempts)
              trace-facts
              (fn [trace-id]
                (let [tick-events (filterv #(= trace-id (:tick-id %))
                                           (events ctx))
                      started (first (filter #(= :sheet/tree-tick-started
                                                 (:event/type %))
                                             tick-events))
                      nodes (get-in started
                                    [:execution-snapshot :nodes-by-id])
                      id-for-name
                      (fn [node-name]
                        (some (fn [[node-id node]]
                                (when (= node-name (:name node)) node-id))
                              nodes))]
                  {:started started
                   :leaf-id (id-for-name
                             "explode-after-partial-container-value")
                   :partial-id (id-for-name "write-partial-container-value")
                   :failed-events
                   (filterv #(and (= :sheet/node-execution-completed
                                      (:event/type %))
                                  (= :failure (:status %)))
                            tick-events)
                   :successful-events
                   (filterv #(and (= :sheet/node-execution-completed
                                      (:event/type %))
                                  (= :success (:status %)))
                            tick-events)}))
              first-facts (trace-facts first-trace)
              retry-facts (trace-facts retry-trace)
              first-failure
              (first (filter #(= first-trace (:execution-trace-id %))
                             failures))
              retry-failure
              (first (filter #(= retry-trace (:execution-trace-id %))
                             failures))
              retry-seeds (set (keys (:seed-sources
                                      (:started retry-facts))))]
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status first-child)) (pr-str first-child))
          (is settled?)
          (is (= 2 (count attempts)))
          (is (every? #(= :failed (:outcome %)) attempts))
          (is (uuid? (:partial-id first-facts)))
          (is (some #(= (:partial-id first-facts) (:node-id %))
                    (:successful-events first-facts)))
          (is (= "partial:people"
                 (:partial-marker
                  (let [bb (orc/get-tick-blackboard ctx first-trace)]
                    (orc/value-log-resolve-values
                     (:event-store ctx) (:tenant-id ctx) first-trace bb
                     [:partial-marker])))))
          (is (<= 3 (count (:failed-events first-facts)))
              "the exact leaf and both enclosing composites must fail durably")
          (is (some #(= (:leaf-id first-facts) (:node-id %))
                    (:failed-events first-facts)))
          (is (= (:leaf-id first-facts) (:failed-node-id first-failure)))
          (is (= (:leaf-id retry-facts) (:failed-node-id retry-failure)))
          (is (every? #(re-find #"exact composite leaf explosion" (:reason %))
                      failures))
          (is (= #{:source-pass-id :container-key :container
                   :current-evidence}
                 retry-seeds)
              "retry seeds only the original input boundary")
          (is (not (contains? retry-seeds :partial-marker)))
          (is (not (contains? retry-seeds :concept-drafts)))
          (is (= 1 (count (events-of
                           ctx run-id
                           :ontology/container-extraction-retry-requested))))
          (is (= 1 (count (events-of
                           ctx run-id :ontology/evolution-stage-failed)))))
        (finally
          (h/stop-async-context ctx))))))

(deftest retry-preserves-a-caller-seed-read-only-by-a-condition-node
  (testing "retry preserves condition/control inputs and reruns the same work leaf"
    (let [ctx (create-inspection-memory-context)]
      (try
        (reset! condition-only-input-invocations 0)
        ((fixture-fn 'publish-root!) ctx)
        (let [child-sheet (publish-condition-only-input-probe! ctx)
              ontology-id ((fixture-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx (((fixture-fn 'fixture-fn) 'run-request)
                         ontology-id run-id
                         {:max-container-extraction-attempts 2}))
              pass-id (:pass-id ((fixture-fn 'pass-for) ctx run-id))
              selection ((fixture-fn 'select!) ctx pass-id)
              first-child
              (orc/execute ctx child-sheet
                           {:source-pass-id pass-id
                            :container-key "people"
                            :route-to-extraction true}
                           :parent-tick-id (:trace-id root))
              retry-started?
              (h/settle-until!
               #(= 2 (count ((fixture-fn 'sheet-child-traces)
                              ctx (:trace-id root) child-sheet)))
               :timeout-ms 5000)
              _ (Thread/sleep 100)
              attempts (:extraction-attempts
                        ((fixture-fn 'pass-for) ctx run-id))
              retry-trace
              (some #(when (not= (:trace-id first-child) %) %)
                    ((fixture-fn 'sheet-child-traces)
                     ctx (:trace-id root) child-sheet))
              retry-start
              (first (filter #(and (= :sheet/tree-tick-started
                                      (:event/type %))
                                   (= retry-trace (:tick-id %)))
                             (events ctx)))
              retry-seeds (set (keys (:seed-sources retry-start)))]
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status first-child)) (pr-str first-child))
          (is retry-started?)
          (is (= 2 (count attempts)))
          (is (= 2 @condition-only-input-invocations)
              "the condition-authorized extraction leaf must run again")
          (is (= #{:source-pass-id :container-key :route-to-extraction}
                 retry-seeds)
              (str "retry dropped a declared condition/control input: "
                   retry-seeds)))
        (finally
          (h/stop-async-context ctx))))))
