(ns ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test
  "EV-7B propagated public integration contracts.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.
   Stable obligations: the original 36 EV-7B IDs plus the exact 12 IDs for
   ExecuteRequestedContainerExtractionRetry and
   ExecuteRequestedContainerExtractionRecovery."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface.protocol :as kvp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test]
            [ai.obney.orc.ontology.ev5a-linked-terminal-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def container-descriptor
  {:name "people" :path "people.csv" :shape :table})

(def current-evidence {:sample-hash "ev7b-current-evidence"})

(def retry-invocations (atom 0))
(def zero-draft-invocations (atom 0))
(def recovery-input-boundary-invocations (atom 0))
(def original-input-partial-writer-invocations (atom 0))
(def condition-only-input-invocations (atom 0))

(defrecord ProtectedInspectionMemoryKV [state]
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

(defn- create-protected-inspection-memory-context []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory}
                               :event-pubsub ps
                               :logger nil})
        cache (kvp/start (->ProtectedInspectionMemoryKV (atom {})))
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

(defn explode-at-exact-node [_]
  (throw (ex-info "EV-7B exact child explosion" {:kind :container-extraction})))

(defn explode-before-attempt [_]
  (throw (ex-info "EV-7B exact listing explosion" {:kind :container-listing})))

(defn fail-once-then-author [{:keys [inputs]}]
  (if (= 1 (swap! retry-invocations inc))
    (throw (ex-info "EV-7B retryable extraction failure"
                    {:container (get-in inputs [:container :name])}))
    {:concept-drafts [{:uri "urn:ev7b:person:retry"
                       :entity-type "Person"}]}))

(defn always-fail [{:keys [inputs]}]
  (throw (ex-info "EV-7B persistent extraction failure"
                  {:container (get-in inputs [:container :name])})))

(defn author-one [{:keys [inputs]}]
  {:concept-drafts [{:uri (str "urn:ev7b:"
                               (get-in inputs [:container :name]) ":1")
                     :entity-type "Thing"}]})

(defn successful-listing [_] {:listing-complete true})

(defn author-zero [{:keys [inputs]}]
  (let [invocation (swap! zero-draft-invocations inc)]
    {:concept-drafts []
     :extraction-report
     {:container (get-in inputs [:container :name])
      :draft-count 0
      :invocation invocation}}))

(defn author-zero-through-recovery-input-boundary [{:keys [inputs]}]
  (let [invocation (swap! recovery-input-boundary-invocations inc)]
    {:concept-drafts []
     :extraction-report
     {:container (get-in inputs [:container :name])
      :draft-count 0
      :invocation invocation}}))

(defn rewrite-original-current-evidence [{:keys [inputs]}]
  (swap! original-input-partial-writer-invocations inc)
  (if-let [evidence (:current-evidence inputs)]
    {:partial-marker (str "partial:" (:container-key inputs))
     :current-evidence
     (update evidence :sample-hash str ":observed-inside-child")}
    (throw (ex-info "EV-7B retry lost original read-write input"
                    {:input-key :current-evidence}))))

(defn explode-after-original-input-rewrite [{:keys [inputs]}]
  (throw (ex-info "EV-7B exact leaf after original input rewrite"
                  {:partial-marker (:partial-marker inputs)})))

(defn explode-after-condition-only-input [{:keys [inputs]}]
  (swap! condition-only-input-invocations inc)
  (throw (ex-info "EV-7B condition-authorized leaf explosion"
                  {:container-key (:container-key inputs)})))

(defn timeout-before-output [_]
  (Thread/sleep 500)
  {:concept-drafts []})

(defn- fixture-fn [sym]
  (ns-resolve 'ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test sym))

(defn- ev5-fn [sym]
  (ns-resolve 'ai.obney.orc.ontology.ev5a-linked-terminal-contract-test sym))

(defn- publish-root! [ctx]
  ((fixture-fn 'publish-canonical-fixture!) ctx (str (random-uuid)) false))

(defn- create-ontology! [ctx]
  ((fixture-fn 'create-ontology!) ctx))

(defn- request [ontology-id run-id]
  ((fixture-fn 'run-request)
   ontology-id run-id {:max-container-extraction-attempts 1}))

(defn- pass-for [ctx run-id]
  (first (ontology/get-source-passes ctx run-id)))

(defn- select!
  ([ctx pass-id] (select! ctx pass-id [container-descriptor]))
  ([ctx pass-id descriptors]
   (ontology/record-container-selection!
    ctx {:command/id (random-uuid)
         :pass-id pass-id
         :selected-containers descriptors})))

(defn- publish-failing-child! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-failing-container/"
                            (random-uuid))
           (orc/blackboard
            {:source-pass-id :uuid
             :container-key :string
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]})
           (orc/code "extract-exact-container"
             :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/explode-at-exact-node"
             :reads [:source-pass-id :container-key]
             :writes [:concept-drafts])))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B deterministic failing Container child"))
    sheet-id))

(defn- publish-pre-attempt-failure! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-pre-attempt/"
                            (random-uuid))
           (orc/blackboard {:source-pass-id :uuid
                            :evolution-stage :keyword})
           (orc/code "list-addressable-containers"
             :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/explode-before-attempt"
             :reads [:source-pass-id :evolution-stage]
             :writes [])))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B deterministic pre-attempt failure"))
    sheet-id))

(defn- publish-successful-listing! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-empty-listing/"
                            (random-uuid))
           (orc/blackboard {:source-pass-id :uuid
                            :evolution-stage :keyword
                            :listing-complete :boolean})
           (orc/code "list-addressable-containers"
             :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/successful-listing"
             :reads [:source-pass-id :evolution-stage]
             :writes [:listing-complete])))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B successful empty listing"))
    sheet-id))

(defn- publish-retry-child! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-retry-container/"
                            (random-uuid))
           (orc/blackboard
            {:source-pass-id :uuid
             :container-key :string
             :container [:map {:closed true}
                         [:name :string]
                         [:path :string]
                         [:shape :keyword]]
             :current-evidence [:map {:closed true} [:sample-hash :string]]
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]})
           (orc/code "extract-exact-container"
             :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/fail-once-then-author"
             :reads [:source-pass-id :container-key :container :current-evidence]
             :writes [:concept-drafts])))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B deterministic retry Container child"))
    sheet-id))

(defn- publish-attributed-child! [ctx suffix function-name]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-" suffix "/"
                            (random-uuid))
           (orc/blackboard
            {:source-pass-id :uuid
             :container-key :string
             :container [:map {:closed true}
                         [:name :string]
                         [:path :string]
                         [:shape :keyword]]
             :current-evidence [:map {:closed true} [:sample-hash :string]]
             :concept-drafts
             [:vector [:map {:closed false}
                       [:uri :string]
                       [:entity-type :string]]]})
           (orc/code "extract-exact-container"
             :fn (str "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/"
                      function-name)
             :reads [:source-pass-id :container-key :container :current-evidence]
             :writes [:concept-drafts])))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description (str "EV-7B " suffix " Container child")))
    sheet-id))

(defn- publish-zero-draft-child! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-zero-draft/"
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
           (orc/code "extract-exact-container"
             :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/author-zero"
             :reads [:source-pass-id :container-key :container :model-spec
                     :current-evidence :prior-extraction-report]
             :writes [:concept-drafts :extraction-report])))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B zero-draft Container child"))
    sheet-id))

(defn- publish-recovery-input-boundary-child! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-recovery-input-boundary/"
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
               :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/author-zero-through-recovery-input-boundary"
               :reads [:source-pass-id :container-key :container :model-spec
                       :current-evidence :prior-extraction-report]
               :writes [:concept-drafts :extraction-report]))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B recovery input boundary child"))
    sheet-id))

(defn- publish-original-input-rewrite-failure-child! [ctx]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow (str "ontology-evolution/ev7b-original-input-rewrite/"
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
                       [:entity-type :string]]]
             :extraction-report
             [:map {:closed true} [:note :string]]})
           (orc/sequence "composite-container-root"
             (orc/sequence "inner-container-composite"
               (orc/code "rewrite-original-current-evidence"
                 :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/rewrite-original-current-evidence"
                 :reads [:source-pass-id :container-key :container
                         :current-evidence]
                 :writes [:partial-marker :current-evidence])
               (orc/code "explode-after-original-input-rewrite"
                 :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/explode-after-original-input-rewrite"
                 :reads [:partial-marker]
                 :writes [:concept-drafts :extraction-report])))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B original read-write input child"))
    sheet-id))

(defn- publish-condition-only-input-failure-child! [ctx]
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
               :fn "ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test/explode-after-condition-only-input"
               :reads [:source-pass-id :container-key]
               :writes [:concept-drafts]))))]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          sheet-id :description "EV-7B condition-only original input child"))
    sheet-id))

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

(defn- child-start-event [ctx trace-id]
  (first
   (filter #(and (= :sheet/tree-tick-started (:event/type %))
                 (= trace-id (:tick-id %)))
           (events ctx))))

(defn- resolved-child-inputs [ctx trace-id]
  (let [bb (orc/get-tick-blackboard ctx trace-id)]
    (orc/value-log-resolve-values
     (:event-store ctx) (:tenant-id ctx) trace-id bb
     [:source-pass-id :container-key])))

(defn- resolved-retry-inputs [ctx trace-id]
  (let [bb (orc/get-tick-blackboard ctx trace-id)]
    (orc/value-log-resolve-values
     (:event-store ctx) (:tenant-id ctx) trace-id bb
     [:source-pass-id :container-key :container :current-evidence :concept-drafts])))

(defn- resolved-zero-draft-values [ctx trace-id]
  (let [bb (orc/get-tick-blackboard ctx trace-id)]
    (orc/value-log-resolve-values
     (:event-store ctx) (:tenant-id ctx) trace-id bb
     [:source-pass-id :container-key :container :model-spec :current-evidence
      :prior-extraction-report :concept-drafts :extraction-report])))

(defn- sheet-child-traces [ctx root-trace-id sheet-id]
  (mapv :tick-id
        (filter #(and (= :sheet/tree-tick-started (:event/type %))
                      (= root-trace-id (:parent-tick-id %))
                      (= sheet-id (:sheet-id %)))
                (events ctx))))

(deftest failed-terminal-child-records-one-attempt-and-one-exact-node-failure
  (testing "a real failed child yields a failed attributed attempt plus exact-node ExecutionFailure, never a refusal"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [child-sheet-id (publish-failing-child! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution! ctx (request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            child (orc/execute ctx child-sheet-id
                               {:source-pass-id pass-id
                                :container-key "people"}
                               :parent-tick-id (:trace-id root))
            trace-id (:trace-id child)
            child-start (child-start-event ctx trace-id)
            node-failure (node-failure-event ctx trace-id)
            child-values (resolved-child-inputs ctx trace-id)
            settled? (h/settle-until!
                      #(let [pass (pass-for ctx run-id)
                             run (ontology/get-evolver-run ctx run-id)]
                         (and (= 1 (count (:extraction-attempts pass)))
                              (= 1 (count (:failures run)))))
                      :timeout-ms 5000)
            pass (pass-for ctx run-id)
            run (ontology/get-evolver-run ctx run-id)
            attempt (first (:extraction-attempts pass))
            failure (first (:failures run))
            attempt-events (run-events-of
                            ctx run-id
                            :ontology/container-extraction-attempt-recorded)
            failure-events (run-events-of
                            ctx run-id :ontology/execution-failure-recorded)]
        ;; Non-degenerate controls prove this is exact durable child/node evidence,
        ;; not a vacuous assertion over the root's bubbled error.
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :failure (:status child)) (pr-str child))
        (is (= trace-id (:tick-id node-failure)))
        (is (uuid? (:node-id node-failure)))
        (is (str/includes? (:error node-failure) "EV-7B exact child explosion"))
        (is (= pass-id (:source-pass-id child-values)))
        (is (= "people" (:container-key child-values)))
        (is (= trace-id (:tick-id child-start)))
        (is (= (:trace-id root)
               (:parent-tick-id child-start)))

        ;; EV-7B RED: command -> schema-valid facts -> public projections.
        (is settled? "the failed child must reconcile automatically")
        (is (= 1 (count (:extraction-attempts pass))))
        (is (uuid? (:attempt-id attempt))
            "the attempt exposes its stable domain identity")
        (is (= :failed (:outcome attempt)) (pr-str attempt))
        (is (= run-id (:run-id attempt)))
        (is (= pass-id (:pass-id attempt)))
        (is (= "people" (:container-key attempt)))
        (is (= trace-id (:execution-trace-id attempt)))
        (is (= 0 (:drafts-produced attempt)))
        (is (str/includes? (or (:failure-reason attempt) "")
                           "EV-7B exact child explosion"))
        (is (= 1 (count (:failures run))))
        (is (= (:attempt-id attempt) (:attempt-id failure))
            "the failed Container relationship is the exact public attempt-id")
        (is (= run-id (:run-id failure)))
        (is (= pass-id (:pass-id failure)))
        (is (= :extraction (:stage failure)))
        (is (= trace-id (:execution-trace-id failure)))
        (is (= (:node-id node-failure) (:failed-node-id failure)))
        (is (str/includes? (or (:reason failure) "")
                           "EV-7B exact child explosion"))
        (is (string? (:failed-at failure)))
        (is (= 1 (count attempt-events)))
        (is (= 1 (count failure-events)))
        (is (empty? (ontology/get-source-refusals ctx ontology-id))
            "an Execution failure is never a Source refusal")))))

(deftest pre-attempt-failure-is-pass-and-node-scoped-without-an-attempt
  (testing "a real failed listing node records pass-scoped evidence without fabricating Container work"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [failure-sheet-id (publish-pre-attempt-failure! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution! ctx (request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            child (orc/execute ctx failure-sheet-id
                               {:source-pass-id pass-id
                                :evolution-stage :extraction}
                               :parent-tick-id (:trace-id root))
            trace-id (:trace-id child)
            child-start (child-start-event ctx trace-id)
            node-failure (node-failure-event ctx trace-id)
            child-values (let [bb (orc/get-tick-blackboard ctx trace-id)]
                           (orc/value-log-resolve-values
                            (:event-store ctx) (:tenant-id ctx) trace-id bb
                            [:source-pass-id :evolution-stage]))
            settled? (h/settle-until!
                      #(= 1 (count (:failures
                                    (ontology/get-evolver-run ctx run-id))))
                      :timeout-ms 5000)
            pass (pass-for ctx run-id)
            failure (first (:failures (ontology/get-evolver-run ctx run-id)))
            failure-events (run-events-of
                            ctx run-id :ontology/execution-failure-recorded)]
        ;; Controls establish a real exact failed node under the linked root.
        (is (= :failure (:status child)) (pr-str child))
        (is (= (:trace-id root) (:parent-tick-id child-start)))
        (is (= pass-id (:source-pass-id child-values)))
        (is (= :extraction (:evolution-stage child-values)))
        (is (= trace-id (:tick-id node-failure)))
        (is (uuid? (:node-id node-failure)))
        (is (str/includes? (:error node-failure) "EV-7B exact listing explosion"))

        ;; RecordPreAttemptExecutionFailure success contract.
        (is settled?)
        (is (empty? (:extraction-attempts pass))
            "pre-attempt failure cannot fabricate a Container attempt")
        (is (= run-id (:run-id failure)))
        (is (= pass-id (:pass-id failure)))
        (is (nil? (:attempt-id failure)))
        (is (= :extraction (:stage failure)))
        (is (= trace-id (:execution-trace-id failure)))
        (is (= (:node-id node-failure) (:failed-node-id failure)))
        (is (str/includes? (or (:reason failure) "")
                           "EV-7B exact listing explosion"))
        (is (string? (:failed-at failure)))
        (is (= 1 (count failure-events)))
        (is (empty? (ontology/get-source-refusals ctx ontology-id)))))))

(deftest pre-attempt-failure-emits-one-exact-linked-stage-failure
  (testing "replayed concurrent terminal delivery preserves one failure fact and one linked stage-failure cause"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [failure-sheet-id (publish-pre-attempt-failure! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution! ctx (request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/reconcile-terminal-container-child]))
            child (orc/execute ctx failure-sheet-id
                               {:source-pass-id pass-id
                                :evolution-stage :extraction}
                               :parent-tick-id (:trace-id root))
            trace-id (:trace-id child)
            child-start (child-start-event ctx trace-id)
            node-failure (node-failure-event ctx trace-id)
            completion
            (first
             (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                           (= trace-id (:tick-id %))
                           (not= :running (:root-status %)))
                     (events ctx)))
            handler
            (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                        'reconcile-terminal-container-child)
            deliveries
            (doall
             (repeatedly 8
                         #(future (handler (assoc ctx :event completion)))))]
        ;; Non-degenerate controls prove the replay stimulus is the real terminal
        ;; completion of one published ORC child under the addressed Evolution root.
        (is (= :failure (:status child)) (pr-str child))
        (is (= :failure (:root-status completion)) (pr-str completion))
        (is (= (:trace-id root) (:parent-tick-id child-start)))
        (is (= trace-id (:tick-id node-failure)))
        (is (uuid? (:node-id node-failure)))
        (is (str/includes? (:error node-failure)
                           "EV-7B exact listing explosion"))
        (is (some? handler)
            "the registered automatic-delivery handler must be present")

        ;; Replay/concurrent delivery must converge through the same processor
        ;; boundary rather than creating duplicate durable facts.
        (doseq [delivery deliveries] @delivery)
        (let [settled?
              (h/settle-until!
               #(and (= 1 (count (:failures
                                   (ontology/get-evolver-run ctx run-id))))
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/evolution-stage-failed))))
               :timeout-ms 5000)
              run (ontology/get-evolver-run ctx run-id)
              pass (pass-for ctx run-id)
              failure-events
              (run-events-of ctx run-id
                             :ontology/execution-failure-recorded)
              stage-failures
              (run-events-of ctx run-id :ontology/evolution-stage-failed)
              failure-event (first failure-events)
              stage-failure (first stage-failures)
              failure (first (:failures run))
              failure-tag
              (first (filter #(= :execution-failure (first %))
                             (:event/tags failure-event)))
              exact-tuple
              [:run-id :pass-id :attempt-id :stage
               :execution-trace-id :failed-node-id :reason :failed-at]]
          ;; RecordPreAttemptExecutionFailure's success trigger is observable as
          ;; one exact stage cause, linked by the durable failure tag and tuple.
          (is settled?
              "the pre-attempt failure must automatically emit its stage cause")
          (is (= 1 (count failure-events)))
          (is (= 1 (count stage-failures)))
          (is (= 1 (count (:failures run))))
          (is (empty? (:extraction-attempts pass))
              "pre-attempt failure cannot fabricate Container work")
          (is (uuid? (:event/id failure-event)))
          (is (uuid? (:event/id stage-failure)))
          (is (vector? failure-tag)
              "the durable ExecutionFailure identity tag must be present")
          (is (contains? (:event/tags stage-failure) failure-tag)
              "EvolutionStageFailed must link the exact durable failure fact")
          (is (= (select-keys failure-event exact-tuple)
                 (select-keys stage-failure exact-tuple)))
          (is (= (select-keys failure-event exact-tuple)
                 (select-keys failure exact-tuple))
              "public run projection must read back the exact failure evidence")
          (is (= run-id (:run-id stage-failure)))
          (is (= pass-id (:pass-id stage-failure)))
          (is (nil? (:attempt-id stage-failure)))
          (is (= :extraction (:stage stage-failure)))
          (is (= trace-id (:execution-trace-id stage-failure)))
          (is (= (:node-id node-failure)
                 (:failed-node-id stage-failure)))
          (is (str/includes? (or (:reason stage-failure) "")
                             "EV-7B exact listing explosion"))
          (is (not (neg? (compare (:event/timestamp stage-failure)
                                  (:event/timestamp failure-event))))
              "the emitted stage cause cannot precede its ExecutionFailure")
          (is (empty? (ontology/get-source-refusals ctx ontology-id))))))))

(deftest failed-container-retries-with-same-descriptor-and-new-child-identity
  (testing "a failed first attempt deterministically retries the same durable evidence once"
    (h/with-async-test-context [ctx]
      (reset! retry-invocations 0)
      (publish-root! ctx)
      (let [child-sheet-id (publish-retry-child! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            ;; The accepted default is two: one initial attempt and one recovery.
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request) ontology-id run-id {}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            first-child
            (orc/execute ctx child-sheet-id
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :current-evidence current-evidence}
                         :parent-tick-id (:trace-id root))
            settled? (h/settle-until!
                      #(let [attempts (:extraction-attempts (pass-for ctx run-id))]
                         (and (= 2 (count attempts))
                              (= #{:failed :succeeded}
                                 (set (map :outcome attempts)))))
                      :timeout-ms 5000)
            attempts (:extraction-attempts (pass-for ctx run-id))
            failed (first (filter #(= :failed (:outcome %)) attempts))
            succeeded (first (filter #(= :succeeded (:outcome %)) attempts))
            traces (sheet-child-traces ctx (:trace-id root) child-sheet-id)
            retry-trace (some #(when (not= (:trace-id first-child) %) %) traces)
            first-values (resolved-retry-inputs ctx (:trace-id first-child))
            retry-values (when retry-trace
                           (resolved-retry-inputs ctx retry-trace))
            failures (:failures (ontology/get-evolver-run ctx run-id))]
        ;; Controls: the first real child failed at the intended code node and
        ;; retains the descriptor/evidence the retry must reuse.
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :failure (:status first-child)) (pr-str first-child))
        (is (str/includes?
             (:error (node-failure-event ctx (:trace-id first-child)))
             "EV-7B retryable extraction failure"))
        (is (= container-descriptor (:container first-values)))
        (is (= current-evidence (:current-evidence first-values)))

        ;; RetryFailedContainerExtraction success contract.
        (is settled?)
        (is (= 2 (count attempts)))
        (is (= 2 (count traces)))
        (is (= 2 (count (set traces)))
            "a deliberate retry has a new child Execution identity")
        (is (uuid? retry-trace))
        (is (= (:trace-id first-child) (:execution-trace-id failed)))
        (is (= retry-trace (:execution-trace-id succeeded)))
        (is (= pass-id (:source-pass-id retry-values)))
        (is (= "people" (:container-key retry-values)))
        (is (= container-descriptor (:container retry-values))
            "the retry uses the unchanged selected descriptor")
        (is (= current-evidence (:current-evidence retry-values))
            "the retry neither revises nor replaces current evidence")
        (is (= 1 (count failures)))
        (is (= (:trace-id first-child)
               (:execution-trace-id (first failures))))
        (is (= 1 (count (run-events-of
                         ctx run-id
                         :ontology/container-extraction-retry-requested))))
        (is (empty? (ontology/get-source-refusals ctx ontology-id)))))))

(deftest successful-empty-listing-records-no-addressable-refusal-with-no-failure
  (testing "an exact successful listing plus an accepted empty selection refuses intentionally"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [listing-sheet (publish-successful-listing! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution! ctx (request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            listing (orc/execute ctx listing-sheet
                                 {:source-pass-id pass-id
                                  :evolution-stage :extraction}
                                 :parent-tick-id (:trace-id root))
            selection (select! ctx pass-id [])
            settled? (h/settle-until!
                      #(= :no-addressable-containers
                          (:reason (first (ontology/get-source-refusals
                                           ctx ontology-id))))
                      :timeout-ms 5000)
            pass (pass-for ctx run-id)
            run (ontology/get-evolver-run ctx run-id)
            refusal (first (ontology/get-source-refusals ctx ontology-id))
            selection-events (run-events-of
                              ctx run-id :ontology/container-selection-recorded)]
        ;; Controls distinguish an empty successful listing from a listing fault.
        (is (= :success (:status listing)) (pr-str listing))
        (is (= true (:listing-complete
                     (let [bb (orc/get-tick-blackboard ctx (:trace-id listing))]
                       (orc/value-log-resolve-values
                        (:event-store ctx) (:tenant-id ctx) (:trace-id listing) bb
                        [:listing-complete])))))
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= 1 (count selection-events)))
        (is (= [] (:selected-containers (first selection-events))))

        ;; RefuseSourceWithNoAddressableContainers success contract.
        (is settled?)
        (is (= true (:selection-recorded pass)))
        (is (= [] (:selected-containers pass)))
        (is (= :failed (:outcome pass)))
        (is (= :no-addressable-containers (:refusal-reason pass)))
        (is (= pass-id (:pass-id refusal)))
        (is (= :no-addressable-containers (:reason refusal)))
        (is (= 0 (:reask-count refusal)))
        (is (string? (get-in refusal [:evidence :detail])))
        (is (empty? (:extraction-attempts pass)))
        (is (empty? (:failures run)))
        (is (empty? (run-events-of
                     ctx run-id :ontology/execution-failure-recorded)))))))

(deftest successful-zero-draft-wave-recovers-once-then-refuses-empty-extraction
  (testing "the Extract-only recovery reuses accepted inputs and carries the exact prior report"
    (h/with-async-test-context [ctx]
      (reset! zero-draft-invocations 0)
      (publish-root! ctx)
      (let [child-sheet (publish-zero-draft-child! ctx)
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request) ontology-id run-id {}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            first-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            settled? (h/settle-until!
                      #(let [pass (pass-for ctx run-id)
                             refusal (first (ontology/get-source-refusals
                                             ctx ontology-id))]
                         (and (= 2 (count (:extraction-attempts pass)))
                              (= :empty-extraction (:reason refusal))))
                      :timeout-ms 5000)
            pass (pass-for ctx run-id)
            run (ontology/get-evolver-run ctx run-id)
            attempts (:extraction-attempts pass)
            traces (sheet-child-traces ctx (:trace-id root) child-sheet)
            retry-trace (some #(when (not= (:trace-id first-child) %) %) traces)
            first-values (resolved-zero-draft-values
                          ctx (:trace-id first-child))
            retry-values (when retry-trace
                           (resolved-zero-draft-values ctx retry-trace))
            refusal (first (ontology/get-source-refusals ctx ontology-id))]
        ;; Controls: first child really succeeded, authored no drafts, and its
        ;; exact durable report/evidence are available for recovery.
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :success (:status first-child)) (pr-str first-child))
        (is (= [] (:concept-drafts first-values)))
        (is (= 0 (get-in first-values [:extraction-report :draft-count])))
        (is (= container-descriptor (:container first-values)))
        (is (= model-spec (:model-spec first-values)))
        (is (= current-evidence (:current-evidence first-values)))

        ;; RetrySuccessfulZeroDraftContainer + FailSourceOnEmptyExtraction.
        (is settled?)
        (is (= 2 (count attempts)))
        (is (every? #(= :succeeded (:outcome %)) attempts))
        (is (every? #(zero? (:drafts-produced %)) attempts))
        (is (= 2 (count traces)))
        (is (= 2 (count (set traces))))
        (is (uuid? retry-trace))
        (is (= container-descriptor (:container retry-values)))
        (is (= model-spec (:model-spec retry-values))
            "zero-draft recovery cannot add a Model/reasoning turn")
        (is (= current-evidence (:current-evidence retry-values))
            "zero-draft recovery uses unchanged current evidence")
        (is (= (:extraction-report first-values)
               (:prior-extraction-report retry-values))
            "the exact prior extraction report becomes corrective feedback")
        (is (= 1 (count (run-events-of
                         ctx run-id
                         :ontology/container-extraction-recovery-requested))))
        (is (= :failed (:outcome pass)))
        (is (= :empty-extraction (:refusal-reason pass)))
        (is (= pass-id (:pass-id refusal)))
        (is (= :empty-extraction (:reason refusal)))
        (is (= 1 (:reask-count refusal)))
        (is (string? (get-in refusal [:evidence :detail])))
        (is (empty? (:failures run))
            "semantic zero-draft recovery is not an Execution failure")))))

(deftest failed-child-evidence-is-run-ontology-scoped-and-replay-idempotent
  (testing "foreign-root evidence cannot cross scope; exact local reconciliation replays once"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [child-sheet (publish-failing-child! ctx)
            ontology-a (create-ontology! ctx)
            ontology-b (create-ontology! ctx)
            run-a-id (random-uuid)
            run-b-id (random-uuid)
            root-a (ontology/run-evolution! ctx (request ontology-a run-a-id))
            root-b (ontology/run-evolution! ctx (request ontology-b run-b-id))
            pass-a-id (:pass-id (pass-for ctx run-a-id))
            selection (select! ctx pass-a-id)
            foreign-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-a-id :container-key "people"}
                         :parent-tick-id (:trace-id root-b))
            foreign-result
            (ontology/reconcile-container-extraction-attempt!
             ctx {:command/id (random-uuid)
                  :pass-id pass-a-id
                  :container-key "people"
                  :execution-trace-id (:trace-id foreign-child)})
            local-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-a-id :container-key "people"}
                         :parent-tick-id (:trace-id root-a))
            command-id (random-uuid)
            params {:command/id command-id
                    :pass-id pass-a-id
                    :container-key "people"
                    :execution-trace-id (:trace-id local-child)}
            first-result
            (ontology/reconcile-container-extraction-attempt! ctx params)
            replay-result
            (ontology/reconcile-container-extraction-attempt! ctx params)
            settled? (h/settle-until!
                      #(and (= 1 (count (:extraction-attempts
                                        (pass-for ctx run-a-id))))
                            (= 1 (count (:failures
                                        (ontology/get-evolver-run ctx run-a-id)))))
                      :timeout-ms 5000)
            attempts (:extraction-attempts (pass-for ctx run-a-id))
            failures-a (:failures (ontology/get-evolver-run ctx run-a-id))
            failures-b (:failures (ontology/get-evolver-run ctx run-b-id))]
        ;; Controls: both are real failed children, but only one belongs to A.
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :failure (:status foreign-child)) (pr-str foreign-child))
        (is (= :failure (:status local-child)) (pr-str local-child))
        (is (= (:trace-id root-b)
               (:parent-tick-id
                (child-start-event ctx (:trace-id foreign-child)))))
        (is (= (:trace-id root-a)
               (:parent-tick-id
                (child-start-event ctx (:trace-id local-child)))))

        ;; Rejected foreign scope and append-idempotent local facts.
        (is (some? (::anom/category foreign-result)) (pr-str foreign-result))
        (is settled?)
        (is (= 1 (count attempts)))
        (is (uuid? (:attempt-id (first attempts))))
        (is (= (:trace-id local-child)
               (:execution-trace-id (first attempts))))
        (is (= 1 (count failures-a)))
        (is (= (:attempt-id (first attempts))
               (:attempt-id (first failures-a))))
        (is (= run-a-id (:run-id (first failures-a))))
        (is (= pass-a-id (:pass-id (first failures-a))))
        (is (= (:trace-id local-child)
               (:execution-trace-id (first failures-a))))
        (is (empty? failures-b))
        (is (empty? (:extraction-attempts (pass-for ctx run-b-id))))
        (is (nil? (::anom/category first-result)) (pr-str first-result))
        (is (empty? (:events replay-result)) (pr-str replay-result))
        (is (= 1 (count (run-events-of
                         ctx run-a-id
                         :ontology/container-extraction-attempt-recorded))))
        (is (= 1 (count (run-events-of
                         ctx run-a-id :ontology/execution-failure-recorded))))
        (is (empty? (ontology/get-source-refusals ctx ontology-a)))
        (is (empty? (ontology/get-source-refusals ctx ontology-b)))))))

(deftest timed-out-container-suppresses-retry-without-inventing-failed-node-evidence
  (testing "a durable child timeout is scoped cancellation evidence, not a fabricated node failure"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [timeout-sheet (publish-attributed-child!
                           ctx "timeout" "timeout-before-output")
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request) ontology-id run-id {}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            child (orc/execute ctx timeout-sheet
                               {:source-pass-id pass-id
                                :container-key "people"
                                :container container-descriptor
                                :current-evidence current-evidence}
                               :timeout-ms 20
                               :parent-tick-id (:trace-id root))
            trace-id (:trace-id child)
            node-failure (node-failure-event ctx trace-id)
            attempts (:extraction-attempts (pass-for ctx run-id))
            failures (:failures (ontology/get-evolver-run ctx run-id))
            cancellations
            (filterv #(and (= :sheet/tick-cancelled (:event/type %))
                           (= trace-id (:tick-id %)))
                     (events ctx))]
        ;; Controls: the caller timeout durably cancels this exact attributed
        ;; child and retains its root/pass/key scope.
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :timeout (:status child)) (pr-str child))
        (is (= 1 (count cancellations)))
        (is (= (:trace-id root)
               (:parent-tick-id (child-start-event ctx trace-id))))
        (is (= pass-id (:source-pass-id
                        (resolved-retry-inputs ctx trace-id))))
        (is (= "people" (:container-key
                         (resolved-retry-inputs ctx trace-id))))

        ;; A cancellation marker supplies no exact failed-node event. Therefore
        ;; it suppresses retry without fabricating an attempt or failure fact.
        (is (nil? node-failure))
        (is (empty? attempts))
        (is (empty? failures))
        (Thread/sleep 100)
        (is (= 1 (count (sheet-child-traces
                         ctx (:trace-id root) timeout-sheet)))
            "timeout cannot launch a second child")
        (is (empty? (run-events-of
                     ctx run-id :ontology/container-extraction-retry-requested)))
        (is (empty? (ontology/get-source-refusals ctx ontology-id)))))))

(deftest attempt-ceiling-emits-stage-failure-and-preserves-successful-sibling
  (testing "the second failed attempt exhausts only its Container and retains a successful sibling"
    (h/with-async-test-context [ctx]
      (publish-root! ctx)
      (let [failure-sheet (publish-attributed-child!
                           ctx "persistent-failure" "always-fail")
            success-sheet (publish-attributed-child!
                           ctx "successful-sibling" "author-one")
            people container-descriptor
            organizations {:name "organizations"
                           :path "organizations.csv"
                           :shape :table}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 2}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id [people organizations])
            sibling-child
            (orc/execute ctx success-sheet
                         {:source-pass-id pass-id
                          :container-key "organizations"
                          :container organizations
                          :current-evidence current-evidence}
                         :parent-tick-id (:trace-id root))
            failed-child
            (orc/execute ctx failure-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container people
                          :current-evidence current-evidence}
                         :parent-tick-id (:trace-id root))
            settled? (h/settle-until!
                      #(and (= 3 (count (:extraction-attempts
                                        (pass-for ctx run-id))))
                            (= 1 (count (run-events-of
                                         ctx run-id
                                         :ontology/evolution-stage-failed))))
                      :timeout-ms 5000)
            attempts (:extraction-attempts (pass-for ctx run-id))
            failed-attempts (filterv #(= "people" (:container-key %)) attempts)
            sibling-attempts
            (filterv #(= "organizations" (:container-key %)) attempts)
            failures (:failures (ontology/get-evolver-run ctx run-id))
            stage-failures (run-events-of
                            ctx run-id :ontology/evolution-stage-failed)
            stage-failure (first stage-failures)
            retry-traces (sheet-child-traces
                          ctx (:trace-id root) failure-sheet)]
        ;; Controls prove the mixed-result wave really contains one successful
        ;; sibling and one exact persistent failure.
        (is (nil? (:cognitect.anomalies/category selection)) (pr-str selection))
        (is (= :success (:status sibling-child)) (pr-str sibling-child))
        (is (= :failure (:status failed-child)) (pr-str failed-child))
        (is (= "organizations"
               (:container-key
                (resolved-retry-inputs ctx (:trace-id sibling-child)))))
        (is (str/includes?
             (:error (node-failure-event ctx (:trace-id failed-child)))
             "EV-7B persistent extraction failure"))

        ;; FailExtractionAtAttemptCeiling success contract.
        (is settled?)
        (is (= 2 (count failed-attempts)))
        (is (every? #(= :failed (:outcome %)) failed-attempts))
        (is (= 2 (count (set (map :execution-trace-id failed-attempts)))))
        (is (= 2 (count retry-traces)))
        (is (= 2 (count failures)))
        (is (every? #(= :extraction (:stage %)) failures))
        (is (= 1 (count sibling-attempts))
            "ceiling failure cannot erase the successful sibling")
        (is (= :succeeded (:outcome (first sibling-attempts))))
        (is (= 1 (count stage-failures)))
        (is (= :extraction (:stage stage-failure)))
        (is (uuid? (:execution-trace-id stage-failure))
            "the stage failure must identify the exact ceiling attempt")
        (is (= (:execution-trace-id (last failed-attempts))
               (:execution-trace-id stage-failure)))
        (is (= 1 (count (run-events-of
                         ctx run-id
                         :ontology/container-extraction-retry-requested))))
        (is (empty? (ontology/get-source-refusals ctx ontology-id)))))))

(deftest queued-retry-intent-revalidates-later-same-key-success-before-delivery
  (testing "durable retry intent cannot start stale work after its Container succeeds"
    (let [held-deliveries (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! held-deliveries inc))
                   (throw (ex-info "hold EV-7B retry intent" {}))))}}]
        (publish-root! ctx)
        (let [failure-sheet (publish-failing-child! ctx)
              success-sheet (publish-attributed-child!
                             ctx "later-retry-success" "author-one")
              ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((fixture-fn 'run-request)
                         ontology-id run-id
                         {:max-container-extraction-attempts 3}))
              pass-id (:pass-id (pass-for ctx run-id))
              selection (select! ctx pass-id)
              failed-child
              (orc/execute ctx failure-sheet
                           {:source-pass-id pass-id
                            :container-key "people"}
                           :parent-tick-id (:trace-id root))
              intent-ready?
              (h/settle-until!
               #(and (= 1 @held-deliveries)
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              retry-intent
              (first (run-events-of
                      ctx run-id
                      :ontology/container-extraction-retry-requested))
              succeeded-child
              (orc/execute ctx success-sheet
                           {:source-pass-id pass-id
                            :container-key "people"
                            :container container-descriptor
                            :current-evidence current-evidence}
                           :parent-tick-id (:trace-id root))
              success-visible?
              (h/settle-until!
               #(some (fn [attempt]
                        (and (= "people" (:container-key attempt))
                             (= :succeeded (:outcome attempt))))
                      (:extraction-attempts (pass-for ctx run-id)))
               :timeout-ms 5000)
              children-before-delivery
              (count (sheet-child-traces
                      ctx (:trace-id root) failure-sheet))
              deliver!
              (ns-resolve
               'ai.obney.orc.ontology.core.extraction-attribution
               'execute-requested-container-retry)]
          ;; Non-degenerate controls prove the intent was durably queued before
          ;; the later success changed the current same-key attempt set.
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status failed-child)) (pr-str failed-child))
          (is intent-ready?)
          (is (= pass-id (:pass-id retry-intent)))
          (is (= "people" (:container-key retry-intent)))
          (is (uuid? (:prior-attempt-id retry-intent)))
          (is (= :success (:status succeeded-child)) (pr-str succeeded-child))
          (is success-visible?)
          (is (= 1 children-before-delivery))

          ;; ExecuteRequestedContainerExtractionRetry re-reads current durable
          ;; attempts at delivery; intent alone does not authorize stale work.
          (deliver! (assoc ctx :event retry-intent))
          (Thread/sleep 100)
          (is (= children-before-delivery
                 (count (sheet-child-traces
                         ctx (:trace-id root) failure-sheet)))
              "any later same-key success suppresses queued retry delivery")
          (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))
          (is (= #{:failed :succeeded}
                 (set (map :outcome
                           (:extraction-attempts (pass-for ctx run-id)))))))))))

(deftest retry-delivery-rejects-a-successful-prior-attempt-without-linked-failure
  (testing "retry delivery fails closed when its named real prior attempt is not failed"
    (let [held-deliveries (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! held-deliveries inc))
                   (throw (ex-info "hold EV-7B retry intent" {}))))}}]
        (publish-root! ctx)
        (let [failure-sheet (publish-failing-child! ctx)
              success-sheet (publish-attributed-child!
                             ctx "successful-prior" "author-one")
              ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((fixture-fn 'run-request)
                         ontology-id run-id
                         {:max-container-extraction-attempts 3}))
              pass-id (:pass-id (pass-for ctx run-id))
              selection (select! ctx pass-id)
              failed-child
              (orc/execute ctx failure-sheet
                           {:source-pass-id pass-id
                            :container-key "people"}
                           :parent-tick-id (:trace-id root))
              intent-ready?
              (h/settle-until!
               #(and (= 1 @held-deliveries)
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              retry-intent
              (first (run-events-of
                      ctx run-id
                      :ontology/container-extraction-retry-requested))
              successful-child
              (orc/execute ctx success-sheet
                           {:source-pass-id pass-id
                            :container-key "people"
                            :container container-descriptor
                            :current-evidence current-evidence}
                           :parent-tick-id (:trace-id root))
              success-visible?
              (h/settle-until!
               #(= 2 (count (:extraction-attempts (pass-for ctx run-id))))
               :timeout-ms 5000)
              successful-attempt
              (first (filter #(= (:trace-id successful-child)
                                 (:execution-trace-id %))
                             (:extraction-attempts (pass-for ctx run-id))))
              failures (:failures (ontology/get-evolver-run ctx run-id))
              success-children-before
              (count (sheet-child-traces
                      ctx (:trace-id root) success-sheet))
              deliver!
              (ns-resolve
               'ai.obney.orc.ontology.core.extraction-attribution
               'execute-requested-container-retry)
              delivery
              (assoc retry-intent
                     :prior-attempt-id (:attempt-id successful-attempt)
                     :prior-execution-trace-id
                     (:execution-trace-id successful-attempt))]
          ;; Controls use a real projected attempt, not a fabricated event-store
          ;; history. A successful attempt atomically has no linked failure.
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status failed-child)) (pr-str failed-child))
          (is intent-ready?)
          (is (= :success (:status successful-child)) (pr-str successful-child))
          (is success-visible?)
          (is (uuid? (:attempt-id successful-attempt)))
          (is (= :succeeded (:outcome successful-attempt)))
          (is (not-any? #(= (:attempt-id successful-attempt) (:attempt-id %))
                        failures)
              "the successful prior has no ExecutionFailure relationship")
          (is (= 1 success-children-before))

          ;; ExecuteRequestedContainerExtractionRetry must resolve the named
          ;; prior attempt and linked failure from the current public ledger.
          (deliver! (assoc ctx :event delivery))
          (Thread/sleep 100)
          (is (= success-children-before
                 (count (sheet-child-traces
                         ctx (:trace-id root) success-sheet)))
              "a successful prior without failure cannot authorize retry")
          (is (= 2 (count (:extraction-attempts (pass-for ctx run-id))))))))))

(deftest queued-retry-intent-revalidates-the-current-per-key-ceiling
  (testing "retry intent queued below the limit cannot start work once later attempts reach it"
    (let [held-deliveries (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! held-deliveries inc))
                   (throw (ex-info "hold EV-7B retry intent" {}))))}}]
        (publish-root! ctx)
        (let [failure-sheet (publish-failing-child! ctx)
              ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((fixture-fn 'run-request)
                         ontology-id run-id
                         {:max-container-extraction-attempts 2}))
              pass-id (:pass-id (pass-for ctx run-id))
              selection (select! ctx pass-id)
              first-child
              (orc/execute ctx failure-sheet
                           {:source-pass-id pass-id
                            :container-key "people"}
                           :parent-tick-id (:trace-id root))
              intent-ready?
              (h/settle-until!
               #(and (= 1 @held-deliveries)
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              retry-intent
              (first (run-events-of
                      ctx run-id
                      :ontology/container-extraction-retry-requested))
              second-child
              (orc/execute ctx failure-sheet
                           {:source-pass-id pass-id
                            :container-key "people"}
                           :parent-tick-id (:trace-id root))
              ceiling-visible?
              (h/settle-until!
               #(= 2 (count (:extraction-attempts (pass-for ctx run-id))))
               :timeout-ms 5000)
              children-before-delivery
              (count (sheet-child-traces
                      ctx (:trace-id root) failure-sheet))
              deliver!
              (ns-resolve
               'ai.obney.orc.ontology.core.extraction-attribution
               'execute-requested-container-retry)]
          ;; Controls show a valid cause was queued at count one, then a second
          ;; real same-key attempt reached the configured ceiling.
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status first-child)) (pr-str first-child))
          (is intent-ready?)
          (is (= :failure (:status second-child)) (pr-str second-child))
          (is ceiling-visible?)
          (is (= :running (:lifecycle
                            (ontology/get-evolver-run ctx run-id)))
              "ceiling, rather than terminal lifecycle, is the active guard")
          (is (= 2 children-before-delivery))
          (is (= 2 (count (filter #(= "people" (:container-key %))
                                  (:extraction-attempts
                                   (pass-for ctx run-id))))))

          ;; Delivery must re-count current attempts for this exact key.
          (deliver! (assoc ctx :event retry-intent))
          (Thread/sleep 100)
          (is (= children-before-delivery
                 (count (sheet-child-traces
                         ctx (:trace-id root) failure-sheet)))
              "the queued retry cannot exceed the current per-key ceiling")
          (is (= 2 (count (:extraction-attempts (pass-for ctx run-id))))))))))

(deftest queued-recovery-intent-revalidates-later-nonzero-success-before-delivery
  (testing "durable zero-draft recovery intent cannot start stale work after useful success"
    (h/with-async-test-context [ctx]
      (reset! zero-draft-invocations 0)
      (publish-root! ctx)
      (let [zero-sheet (publish-zero-draft-child! ctx)
            success-sheet (publish-attributed-child!
                           ctx "later-nonzero-success" "author-one")
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 3}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            zero-child
            (orc/execute ctx zero-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            intent-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            successful-child
            (orc/execute ctx success-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :current-evidence current-evidence}
                         :parent-tick-id (:trace-id root))
            useful-success-visible?
            (h/settle-until!
             #(some (fn [attempt]
                      (and (= "people" (:container-key attempt))
                           (= :succeeded (:outcome attempt))
                           (pos? (:drafts-produced attempt))))
                    (:extraction-attempts (pass-for ctx run-id)))
             :timeout-ms 5000)
            zero-children-before
            (count (sheet-child-traces ctx (:trace-id root) zero-sheet))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)]
        ;; Controls establish a real durable zero-draft cause followed by a
        ;; public same-key success that authored a schema-valid draft.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :success (:status zero-child)) (pr-str zero-child))
        (is intent-ready?)
        (is (uuid? (:prior-attempt-id recovery-intent)))
        (is (= :success (:status successful-child)) (pr-str successful-child))
        (is useful-success-visible?)
        (is (= 1 zero-children-before))
        (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))

        ;; ExecuteRequestedContainerExtractionRecovery re-reads current
        ;; attempts; a later nonzero success makes older intent stale.
        (deliver! (assoc ctx :event recovery-intent))
        (Thread/sleep 100)
        (is (= zero-children-before
               (count (sheet-child-traces ctx (:trace-id root) zero-sheet)))
            "later nonzero success suppresses queued recovery delivery")
        (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))))))

(deftest recovery-delivery-rejects-a-real-failed-prior-attempt
  (testing "zero-draft recovery fails closed when its named real prior attempt failed"
    (h/with-async-test-context
      [ctx {:context
            {:ontology/before-container-retry-execution-fn
             (fn [_]
               (throw (ex-info "hold unrelated EV-7B failed-attempt retry" {})))}}]
      (reset! zero-draft-invocations 0)
      (publish-root! ctx)
      (let [zero-sheet (publish-zero-draft-child! ctx)
            failure-sheet (publish-failing-child! ctx)
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 4}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            zero-child
            (orc/execute ctx zero-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            intent-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            failed-child
            (orc/execute ctx failure-sheet
                         {:source-pass-id pass-id
                          :container-key "people"}
                         :parent-tick-id (:trace-id root))
            failure-visible?
            (h/settle-until!
             #(and (= 2 (count (:extraction-attempts (pass-for ctx run-id))))
                   (= 1 (count (:failures
                                (ontology/get-evolver-run ctx run-id)))))
             :timeout-ms 5000)
            failed-attempt
            (first (filter #(= (:trace-id failed-child)
                               (:execution-trace-id %))
                           (:extraction-attempts (pass-for ctx run-id))))
            linked-failure
            (first (filter #(= (:attempt-id failed-attempt) (:attempt-id %))
                           (:failures (ontology/get-evolver-run ctx run-id))))
            failure-children-before
            (count (sheet-child-traces ctx (:trace-id root) failure-sheet))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)
            delivery
            (assoc recovery-intent
                   :prior-attempt-id (:attempt-id failed-attempt)
                   :prior-execution-trace-id (:execution-trace-id failed-attempt))]
        ;; Controls use an exact real failed attempt and its linked failure.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :success (:status zero-child)) (pr-str zero-child))
        (is intent-ready?)
        (is (= :failure (:status failed-child)) (pr-str failed-child))
        (is failure-visible?)
        (is (= :failed (:outcome failed-attempt)))
        (is (= (:attempt-id failed-attempt) (:attempt-id linked-failure)))
        (is (= 1 failure-children-before))

        ;; ExecuteRequestedContainerExtractionRecovery must resolve and require
        ;; a successful named prior, regardless of the durable intent envelope.
        (deliver! (assoc ctx :event delivery))
        (Thread/sleep 100)
        (is (= failure-children-before
               (count (sheet-child-traces ctx (:trace-id root) failure-sheet)))
            "a failed prior cannot authorize zero-draft recovery")
        (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))))))

(deftest recovery-delivery-rejects-a-real-nonzero-successful-prior
  (testing "recovery delivery requires the named successful prior itself to be zero-draft"
    (h/with-async-test-context [ctx]
      (reset! zero-draft-invocations 0)
      (publish-root! ctx)
      (let [zero-sheet (publish-zero-draft-child! ctx)
            success-sheet (publish-attributed-child!
                           ctx "nonzero-prior" "author-one")
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 3}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            zero-child
            (orc/execute ctx zero-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            intent-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            successful-child
            (orc/execute ctx success-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :current-evidence current-evidence}
                         :parent-tick-id (:trace-id root))
            success-visible?
            (h/settle-until!
             #(= 2 (count (:extraction-attempts (pass-for ctx run-id))))
             :timeout-ms 5000)
            successful-attempt
            (first (filter #(= (:trace-id successful-child)
                               (:execution-trace-id %))
                           (:extraction-attempts (pass-for ctx run-id))))
            success-children-before
            (count (sheet-child-traces ctx (:trace-id root) success-sheet))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)
            delivery
            (assoc recovery-intent
                   :prior-attempt-id (:attempt-id successful-attempt)
                   :prior-execution-trace-id
                   (:execution-trace-id successful-attempt))]
        ;; A genuine successful attempt with one authored draft makes the
        ;; prior-zero-draft predicate false. It necessarily also satisfies the
        ;; rule's any-nonzero-success suppressor; those facts cannot be split.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :success (:status zero-child)) (pr-str zero-child))
        (is intent-ready?)
        (is (= :success (:status successful-child)) (pr-str successful-child))
        (is success-visible?)
        (is (= :succeeded (:outcome successful-attempt)))
        (is (pos? (:drafts-produced successful-attempt)))
        (is (= 1 success-children-before))

        ;; The consumer must resolve drafts-produced from the named ledger
        ;; attempt rather than trusting the durable intent envelope.
        (deliver! (assoc ctx :event delivery))
        (Thread/sleep 100)
        (is (= success-children-before
               (count (sheet-child-traces ctx (:trace-id root) success-sheet)))
            "a nonzero successful prior cannot authorize recovery")
        (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))))))

(deftest queued-recovery-intent-revalidates-the-current-per-key-ceiling
  (testing "recovery intent queued below the limit cannot start work once later attempts reach it"
    (h/with-async-test-context [ctx]
      (reset! zero-draft-invocations 0)
      (publish-root! ctx)
      (let [zero-sheet (publish-zero-draft-child! ctx)
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 2}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            inputs {:source-pass-id pass-id
                    :container-key "people"
                    :container container-descriptor
                    :model-spec model-spec
                    :current-evidence current-evidence
                    :prior-extraction-report nil}
            first-child
            (orc/execute ctx zero-sheet inputs
                         :parent-tick-id (:trace-id root))
            intent-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            second-child
            (orc/execute ctx zero-sheet inputs
                         :parent-tick-id (:trace-id root))
            ceiling-visible?
            (h/settle-until!
             #(= 2 (count (:extraction-attempts (pass-for ctx run-id))))
             :timeout-ms 5000)
            children-before-delivery
            (count (sheet-child-traces ctx (:trace-id root) zero-sheet))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)]
        ;; Controls prove a valid recovery cause preceded a second real
        ;; same-key zero-draft attempt at the exact configured ceiling.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :success (:status first-child)) (pr-str first-child))
        (is intent-ready?)
        (is (= :success (:status second-child)) (pr-str second-child))
        (is ceiling-visible?)
        (is (= :running (:lifecycle
                          (ontology/get-evolver-run ctx run-id)))
            "ceiling, rather than terminal lifecycle, is the active guard")
        (is (= 2 children-before-delivery))
        (is (every? #(and (= :succeeded (:outcome %))
                          (zero? (:drafts-produced %)))
                    (:extraction-attempts (pass-for ctx run-id))))

        ;; Delivery re-counts current attempts for the exact Container key.
        (deliver! (assoc ctx :event recovery-intent))
        (Thread/sleep 100)
        (is (= children-before-delivery
               (count (sheet-child-traces ctx (:trace-id root) zero-sheet)))
            "queued recovery cannot exceed the current per-key ceiling")
        (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))))))

(deftest retry-delivery-rejects-a-nonexistent-prior-attempt-id
  (testing "retry delivery resolves its named prior from the current pass ledger"
    (let [held-deliveries (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! held-deliveries inc))
                   (throw (ex-info "hold EV-7B retry intent" {}))))}}]
        (publish-root! ctx)
        (let [failure-sheet (publish-failing-child! ctx)
              ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((fixture-fn 'run-request)
                         ontology-id run-id
                         {:max-container-extraction-attempts 3}))
              pass-id (:pass-id (pass-for ctx run-id))
              selection (select! ctx pass-id)
              failed-child
              (orc/execute ctx failure-sheet
                           {:source-pass-id pass-id
                            :container-key "people"}
                           :parent-tick-id (:trace-id root))
              intent-ready?
              (h/settle-until!
               #(and (= 1 @held-deliveries)
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              retry-intent
              (first (run-events-of
                      ctx run-id
                      :ontology/container-extraction-retry-requested))
              absent-attempt-id (random-uuid)
              children-before-delivery
              (count (sheet-child-traces
                      ctx (:trace-id root) failure-sheet))
              deliver!
              (ns-resolve
               'ai.obney.orc.ontology.core.extraction-attribution
               'execute-requested-container-retry)]
          ;; The cause and its original prior are real; only the delivered
          ;; relationship identity is absent from this exact pass ledger.
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status failed-child)) (pr-str failed-child))
          (is intent-ready?)
          (is (uuid? (:prior-attempt-id retry-intent)))
          (is (not-any? #(= absent-attempt-id (:attempt-id %))
                        (:extraction-attempts (pass-for ctx run-id))))
          (is (= 1 children-before-delivery))

          ;; An unresolved relationship makes both the failed-prior and linked
          ;; ExecutionFailure prerequisites unsatisfied; delivery fails closed.
          (deliver! (assoc ctx :event
                           (assoc retry-intent
                                  :prior-attempt-id absent-attempt-id)))
          (Thread/sleep 100)
          (is (= children-before-delivery
                 (count (sheet-child-traces
                         ctx (:trace-id root) failure-sheet)))
              "a nonexistent prior attempt cannot authorize retry")
          (is (= 1 (count (:extraction-attempts (pass-for ctx run-id))))))))))

(deftest recovery-delivery-rejects-a-nonexistent-prior-attempt-id
  (testing "recovery delivery resolves its named prior from the current pass ledger"
    (h/with-async-test-context [ctx]
      (reset! zero-draft-invocations 0)
      (publish-root! ctx)
      (let [zero-sheet (publish-zero-draft-child! ctx)
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 3}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            zero-child
            (orc/execute ctx zero-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            intent-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            absent-attempt-id (random-uuid)
            children-before-delivery
            (count (sheet-child-traces ctx (:trace-id root) zero-sheet))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)]
        ;; The durable cause is real, while the substituted relationship ID is
        ;; demonstrably absent from the addressed pass ledger.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :success (:status zero-child)) (pr-str zero-child))
        (is intent-ready?)
        (is (uuid? (:prior-attempt-id recovery-intent)))
        (is (not-any? #(= absent-attempt-id (:attempt-id %))
                      (:extraction-attempts (pass-for ctx run-id))))
        (is (= 1 children-before-delivery))

        ;; With no resolvable prior, outcome and drafts-produced prerequisites
        ;; are unavailable and recovery delivery must fail closed.
        (deliver! (assoc ctx :event
                         (assoc recovery-intent
                                :prior-attempt-id absent-attempt-id)))
        (Thread/sleep 100)
        (is (= children-before-delivery
               (count (sheet-child-traces ctx (:trace-id root) zero-sheet)))
            "a nonexistent prior attempt cannot authorize recovery")
        (is (= 1 (count (:extraction-attempts (pass-for ctx run-id)))))))))

(deftest queued-retry-intent-is-suppressed-after-public-run-cancellation
  (testing "retry delivery revalidates terminal lifecycle before starting work"
    (let [held-deliveries (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! held-deliveries inc))
                   (throw (ex-info "hold retry until cancellation" {}))))}}]
        ((ev5-fn 'publish-canonical!)
         ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
        (let [failure-sheet (publish-failing-child! ctx)
              ontology-id ((ev5-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              running-call
              (future
                (ontology/run-evolution!
                 ctx ((ev5-fn 'request) ontology-id run-id)))
              linked ((ev5-fn 'wait-for-linked-run) ctx run-id)
              pass-id (:pass-id (pass-for ctx run-id))
              selection (select! ctx pass-id)
              failed-child
              (orc/execute ctx failure-sheet
                           {:source-pass-id pass-id
                            :container-key "people"}
                           :parent-tick-id (:execution-trace-id linked))
              intent-ready?
              (h/settle-until!
               #(and (= 1 @held-deliveries)
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              retry-intent
              (first (run-events-of
                      ctx run-id
                      :ontology/container-extraction-retry-requested))
              children-before-delivery
              (count (sheet-child-traces
                      ctx (:execution-trace-id linked) failure-sheet))
              deliver!
              (ns-resolve
               'ai.obney.orc.ontology.core.extraction-attribution
               'execute-requested-container-retry)]
          (try
            ;; Controls prove a real cause is queued under a linked running run.
            (is (nil? (::anom/category selection)) (pr-str selection))
            (is (= :running (:lifecycle linked)))
            (is (= :failure (:status failed-child)) (pr-str failed-child))
            (is intent-ready?)
            (is (= 1 children-before-delivery))
            (let [cancelled
                  (ontology/cancel-evolution-run!
                   ctx {:command/id (random-uuid) :run-id run-id})]
              (is (nil? (::anom/category cancelled)) (pr-str cancelled)))
            (is (h/settle-until!
                 #(= :terminal (:lifecycle
                                (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000))

            ;; ExecuteRequestedContainerExtractionRetry must not treat durable
            ;; intent as permission after public cancellation terminalizes run.
            (deliver! (assoc ctx :event retry-intent))
            (Thread/sleep 100)
            (is (= children-before-delivery
                   (count (sheet-child-traces
                           ctx (:execution-trace-id linked) failure-sheet))))
            (is (= 1 (count (:extraction-attempts (pass-for ctx run-id)))))
            (finally
              (future-cancel running-call))))))))

(deftest queued-recovery-intent-is-suppressed-after-public-run-cancellation
  (testing "recovery delivery revalidates terminal lifecycle before starting work"
    (h/with-async-test-context [ctx]
      (reset! zero-draft-invocations 0)
      ((ev5-fn 'publish-canonical!)
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [zero-sheet (publish-zero-draft-child! ctx)
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id ((ev5-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            running-call
            (future
              (ontology/run-evolution!
               ctx ((ev5-fn 'request) ontology-id run-id)))
            linked ((ev5-fn 'wait-for-linked-run) ctx run-id)
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            zero-child
            (orc/execute ctx zero-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:execution-trace-id linked))
            intent-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            children-before-delivery
            (count (sheet-child-traces
                    ctx (:execution-trace-id linked) zero-sheet))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)]
        (try
          ;; Controls prove a real recovery cause under a linked running run.
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :running (:lifecycle linked)))
          (is (= :success (:status zero-child)) (pr-str zero-child))
          (is intent-ready?)
          (is (= 1 children-before-delivery))
          (let [cancelled
                (ontology/cancel-evolution-run!
                 ctx {:command/id (random-uuid) :run-id run-id})]
            (is (nil? (::anom/category cancelled)) (pr-str cancelled)))
          (is (h/settle-until!
               #(= :terminal (:lifecycle
                              (ontology/get-evolver-run ctx run-id)))
               :timeout-ms 5000))

          ;; Durable recovery intent is not permission after terminalization.
          (deliver! (assoc ctx :event recovery-intent))
          (Thread/sleep 100)
          (is (= children-before-delivery
                 (count (sheet-child-traces
                         ctx (:execution-trace-id linked) zero-sheet))))
          (is (= 1 (count (:extraction-attempts (pass-for ctx run-id)))))
          (finally
            (future-cancel running-call)))))))

(deftest concurrent-retry-intent-deliveries-start-one-deterministic-child
  (testing "concurrent replay of one durable retry intent converges on one work item"
    (let [held-deliveries (atom 0)]
      (h/with-async-test-context
        [ctx {:context
              {:ontology/before-container-retry-execution-fn
               (fn [_]
                 (when (= 1 (swap! held-deliveries inc))
                   (throw (ex-info "hold retry for concurrent delivery" {}))))}}]
        (reset! retry-invocations 0)
        (publish-root! ctx)
        (let [child-sheet (publish-retry-child! ctx)
              ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((fixture-fn 'run-request) ontology-id run-id {}))
              pass-id (:pass-id (pass-for ctx run-id))
              selection (select! ctx pass-id)
              first-child
              (orc/execute ctx child-sheet
                           {:source-pass-id pass-id
                            :container-key "people"
                            :container container-descriptor
                            :current-evidence current-evidence}
                           :parent-tick-id (:trace-id root))
              intent-ready?
              (h/settle-until!
               #(and (= 1 @held-deliveries)
                     (= 1 (count (run-events-of
                                  ctx run-id
                                  :ontology/container-extraction-retry-requested))))
               :timeout-ms 5000)
              retry-intent
              (first (run-events-of
                      ctx run-id
                      :ontology/container-extraction-retry-requested))
              deliver!
              (ns-resolve
               'ai.obney.orc.ontology.core.extraction-attribution
               'execute-requested-container-retry)]
          ;; Controls prove concurrency targets the same genuine durable cause.
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status first-child)) (pr-str first-child))
          (is intent-ready?)
          (is (= 1 (count (sheet-child-traces
                           ctx (:trace-id root) child-sheet))))
          (is (= 1 (count (:extraction-attempts (pass-for ctx run-id)))))
          (let [deliveries
                (doall (repeatedly
                        8 #(future
                             (deliver! (assoc ctx :event retry-intent)))))]
            (doseq [delivery deliveries]
              @delivery)
            (is (h/settle-until!
                 #(= 2 (count (:extraction-attempts (pass-for ctx run-id))))
                 :timeout-ms 5000))

            ;; Stable child identity makes concurrent handler delivery idempotent.
            (is (= 2 (count (sheet-child-traces
                             ctx (:trace-id root) child-sheet))))
            (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))
            (is (= #{:failed :succeeded}
                   (set (map :outcome
                             (:extraction-attempts
                              (pass-for ctx run-id))))))))))))

(deftest concurrent-recovery-intent-deliveries-start-one-deterministic-child
  (testing "concurrent replay of one durable recovery intent converges on one work item"
    (h/with-async-test-context [ctx]
      (reset! zero-draft-invocations 0)
      (publish-root! ctx)
      (let [zero-sheet (publish-zero-draft-child! ctx)
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request) ontology-id run-id {}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            first-child
            (orc/execute ctx zero-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            intent-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)]
        ;; Controls prove all deliveries target one real durable zero-draft cause.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :success (:status first-child)) (pr-str first-child))
        (is intent-ready?)
        (is (= 1 (count (sheet-child-traces
                         ctx (:trace-id root) zero-sheet))))
        (is (= 1 (count (:extraction-attempts (pass-for ctx run-id)))))
        (let [deliveries
              (doall (repeatedly
                      8 #(future
                           (deliver! (assoc ctx :event recovery-intent)))))]
          (doseq [delivery deliveries]
            @delivery)
          (is (h/settle-until!
               #(= 2 (count (:extraction-attempts (pass-for ctx run-id))))
               :timeout-ms 5000))

          ;; Stable recovery child identity prevents duplicate work under replay.
          (is (= 2 (count (sheet-child-traces
                           ctx (:trace-id root) zero-sheet))))
          (is (= 2 (count (:extraction-attempts (pass-for ctx run-id)))))
          (is (every? #(and (= :succeeded (:outcome %))
                            (zero? (:drafts-produced %)))
                      (:extraction-attempts (pass-for ctx run-id)))))))))

(deftest recovery-child-seeds-only-declared-inputs-and-the-exact-prior-report
  (testing "recovery re-executes extraction without seeding prior output keys"
    (h/with-async-test-context [ctx]
      (reset! recovery-input-boundary-invocations 0)
      (publish-root! ctx)
      (let [child-sheet (publish-recovery-input-boundary-child! ctx)
            model-spec {:entity-types [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request) ontology-id run-id {}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            _ (tp/stop
               (get-in ctx [:processors
                            :ontology/execute-requested-container-recovery]))
            first-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :model-spec model-spec
                          :current-evidence current-evidence
                          :prior-extraction-report nil}
                         :parent-tick-id (:trace-id root))
            cause-ready?
            (h/settle-until!
             #(= 1 (count (run-events-of
                            ctx run-id
                            :ontology/container-extraction-recovery-requested)))
             :timeout-ms 5000)
            recovery-intent
            (first (run-events-of
                    ctx run-id
                    :ontology/container-extraction-recovery-requested))
            first-values
            (resolved-zero-draft-values ctx (:trace-id first-child))
            deliver!
            (ns-resolve
             'ai.obney.orc.ontology.core.extraction-attribution
             'execute-requested-container-recovery)
            expected-seed-keys
            #{:source-pass-id :container-key :container :model-spec
              :current-evidence :prior-extraction-report}]
        ;; Controls prove the first real branch executed, authored zero drafts,
        ;; and produced the exact corrective report named by durable intent.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :success (:status first-child)) (pr-str first-child))
        (is cause-ready?)
        (is (= 1 @recovery-input-boundary-invocations))
        (is (= [] (:concept-drafts first-values)))
        (is (= 1 (get-in first-values [:extraction-report :invocation])))
        (is (uuid? (:prior-attempt-id recovery-intent)))

        (let [recovery (deliver! (assoc ctx :event recovery-intent))
              reconciled?
              (h/settle-until!
               #(= 2 (count (:extraction-attempts (pass-for ctx run-id))))
               :timeout-ms 5000)
              traces (sheet-child-traces ctx (:trace-id root) child-sheet)
              recovery-trace
              (some #(when (not= (:trace-id first-child) %) %) traces)
              recovery-start (child-start-event ctx recovery-trace)
              recovery-seed-keys (set (keys (:seed-sources recovery-start)))
              recovery-values
              (when recovery-trace
                (resolved-zero-draft-values ctx recovery-trace))]
          ;; The new child is seeded only from the original declared/read inputs,
          ;; plus the exact prior report. Prior outputs must be produced anew.
          (is (= :success (:status recovery)) (pr-str recovery))
          (is reconciled?)
          (is (uuid? recovery-trace))
          (is (= expected-seed-keys recovery-seed-keys)
              (str "unexpected recovery seeds " recovery-seed-keys))
          (is (not (contains? recovery-seed-keys :concept-drafts)))
          (is (not (contains? recovery-seed-keys :extraction-report)))
          (is (= (:extraction-report first-values)
                 (:prior-extraction-report recovery-values))
              "the exact prior report is corrective input, not current output")
          (is (= 2 @recovery-input-boundary-invocations)
              "the extraction branch must execute again")
          (is (= 2 (get-in recovery-values
                           [:extraction-report :invocation]))
              "the recovery cannot falsely succeed from a seeded stale report"))))))

(deftest retry-child-seeds-only-original-inputs-and-reexecutes-extraction
  (testing "retry never promotes a failed execution's stale output seed into child inputs"
    (h/with-async-test-context [ctx]
      (reset! retry-invocations 0)
      (publish-root! ctx)
      (let [child-sheet (publish-retry-child! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request) ontology-id run-id {}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            first-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :current-evidence current-evidence
                          :concept-drafts
                          [{:uri "urn:ev7b:stale-prior-output"
                            :entity-type "Stale"}]}
                         :parent-tick-id (:trace-id root))
            first-values
            (let [bb (orc/get-tick-blackboard ctx (:trace-id first-child))]
              (orc/value-log-resolve-values
               (:event-store ctx) (:tenant-id ctx) (:trace-id first-child) bb
               [:source-pass-id :container-key :container :current-evidence
                :concept-drafts]))
            settled?
            (h/settle-until!
             #(let [attempts (:extraction-attempts (pass-for ctx run-id))]
                (and (= 2 (count attempts))
                     (= #{:failed :succeeded} (set (map :outcome attempts)))))
             :timeout-ms 5000)
            attempts (:extraction-attempts (pass-for ctx run-id))
            traces (sheet-child-traces ctx (:trace-id root) child-sheet)
            retry-trace
            (some #(when (not= (:trace-id first-child) %) %) traces)
            retry-start (child-start-event ctx retry-trace)
            retry-seed-keys (set (keys (:seed-sources retry-start)))
            expected-seed-keys
            #{:source-pass-id :container-key :container :current-evidence}
            retry-values
            (when retry-trace
              (let [bb (orc/get-tick-blackboard ctx retry-trace)]
                (orc/value-log-resolve-values
                 (:event-store ctx) (:tenant-id ctx) retry-trace bb
                 [:source-pass-id :container-key :container :current-evidence
                  :concept-drafts])))]
        ;; Controls prove a real exact-node failure retained a stale value under
        ;; a key declared only as child output, then produced a durable retry.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :failure (:status first-child)) (pr-str first-child))
        (is (str/includes?
             (:error (node-failure-event ctx (:trace-id first-child)))
             "EV-7B retryable extraction failure"))
        (is (= [{:uri "urn:ev7b:stale-prior-output"
                 :entity-type "Stale"}]
               (:concept-drafts first-values)))
        (is settled?)
        (is (= 2 @retry-invocations)
            "the failed extraction node itself executes again")

        ;; Only caller-owned declared/read inputs may seed retry. Even when an
        ;; old execution carried a stale output seed, the new tick authors anew.
        (is (uuid? retry-trace))
        (is (= expected-seed-keys retry-seed-keys)
            (str "unexpected retry seeds " retry-seed-keys))
        (is (not (contains? retry-seed-keys :concept-drafts)))
        (is (= [{:uri "urn:ev7b:person:retry"
                 :entity-type "Person"}]
               (:concept-drafts retry-values)))
        (is (= #{:failed :succeeded} (set (map :outcome attempts))))))))

(deftest retry-preserves-an-original-input-that-the-failed-child-legitimately-rewrote
  (testing "retry restores caller-owned read-write input before rerunning partial work"
    (let [ctx (create-protected-inspection-memory-context)]
      (try
      (reset! original-input-partial-writer-invocations 0)
      (publish-root! ctx)
      (let [child-sheet (publish-original-input-rewrite-failure-child! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            root (ontology/run-evolution!
                  ctx ((fixture-fn 'run-request)
                       ontology-id run-id
                       {:max-container-extraction-attempts 2}))
            pass-id (:pass-id (pass-for ctx run-id))
            selection (select! ctx pass-id)
            first-child
            (orc/execute ctx child-sheet
                         {:source-pass-id pass-id
                          :container-key "people"
                          :container container-descriptor
                          :current-evidence current-evidence}
                         :parent-tick-id (:trace-id root))
            settled?
            (h/settle-until!
             #(and (= 2 (count (:extraction-attempts
                                (pass-for ctx run-id))))
                   (= 2 (count (:failures
                                (ontology/get-evolver-run ctx run-id)))))
             :timeout-ms 5000)
            attempts (:extraction-attempts (pass-for ctx run-id))
            failures (:failures (ontology/get-evolver-run ctx run-id))
            first-trace (:trace-id first-child)
            retry-trace
            (some #(when (not= first-trace (:execution-trace-id %))
                     (:execution-trace-id %))
                  attempts)
            trace-facts
            (fn [trace-id]
              (let [tick-events (filterv #(= trace-id (:tick-id %))
                                         (events ctx))
                    started (first (filter #(= :sheet/tree-tick-started
                                               (:event/type %))
                                           tick-events))
                    nodes (get-in started [:execution-snapshot :nodes-by-id])
                    id-for-name
                    (fn [node-name]
                      (some (fn [[node-id node]]
                              (when (= node-name (:name node)) node-id))
                            nodes))]
                {:started started
                 :leaf-id (id-for-name
                           "explode-after-original-input-rewrite")
                 :writer-id (id-for-name
                             "rewrite-original-current-evidence")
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
            (first (filter #(= first-trace (:execution-trace-id %)) failures))
            retry-failure
            (first (filter #(= retry-trace (:execution-trace-id %)) failures))
            retry-start (:started retry-facts)
            retry-seed-keys (set (keys (:seed-sources retry-start)))
            retry-current-evidence
            (when-let [source (get-in retry-start
                                      [:seed-sources :current-evidence])]
              (orc/value-log-resolve-source
               (:event-store ctx) (:tenant-id ctx) source))
            retry-values
            (when retry-trace
              (let [bb (orc/get-tick-blackboard ctx retry-trace)]
                (orc/value-log-resolve-values
                 (:event-store ctx) (:tenant-id ctx) retry-trace bb
                 [:current-evidence :partial-marker])))]
        ;; Controls prove the first published composite rewrote the caller input,
        ;; then a later exact leaf—not an enclosing composite—caused failure.
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is (= :failure (:status first-child)) (pr-str first-child))
        (is settled?)
        (is (= 2 (count attempts)))
        (is (every? #(= :failed (:outcome %)) attempts))
        (is (uuid? (:writer-id first-facts)))
        (is (some #(= (:writer-id first-facts) (:node-id %))
                  (:successful-events first-facts)))
        (is (= (:leaf-id first-facts) (:failed-node-id first-failure)))
        (is (re-find #"exact leaf after original input rewrite"
                     (:reason first-failure)))

        ;; The retry seed is the original caller boundary, even though one key
        ;; was legitimately rewritten inside the failed execution.
        (is (= #{:source-pass-id :container-key :container :current-evidence}
               retry-seed-keys)
            (str "unexpected retry seeds " retry-seed-keys))
        (is (not (contains? retry-seed-keys :partial-marker)))
        (is (not (contains? retry-seed-keys :concept-drafts)))
        (is (not (contains? retry-seed-keys :extraction-report)))
        (is (= current-evidence retry-current-evidence)
            "retry restores the exact original current-evidence seed")
        (is (= 2 @original-input-partial-writer-invocations))
        (is (some #(= (:writer-id retry-facts) (:node-id %))
                  (:successful-events retry-facts))
            "the partial writer reruns successfully")
        (is (= (update current-evidence :sample-hash
                       str ":observed-inside-child")
               (:current-evidence retry-values))
            "retry rewrites the original seed once, not the prior final value")
        (is (= "partial:people" (:partial-marker retry-values)))
        (is (= (:leaf-id retry-facts) (:failed-node-id retry-failure))
            "retry preserves exact causative-leaf attribution")
        (is (re-find #"exact leaf after original input rewrite"
                     (:reason retry-failure))))
        (finally
          (h/stop-async-context ctx))))))

(deftest retry-preserves-an-original-input-consumed-only-by-a-condition-node
  (testing "retry restores a caller seed consumed only by a static condition"
    (let [ctx (create-protected-inspection-memory-context)]
      (try
        (reset! condition-only-input-invocations 0)
        (publish-root! ctx)
        (let [child-sheet (publish-condition-only-input-failure-child! ctx)
              ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((fixture-fn 'run-request)
                         ontology-id run-id
                         {:max-container-extraction-attempts 2}))
              pass-id (:pass-id (pass-for ctx run-id))
              selection (select! ctx pass-id)
              first-child
              (orc/execute ctx child-sheet
                           {:source-pass-id pass-id
                            :container-key "people"
                            :route-to-extraction true}
                           :parent-tick-id (:trace-id root))
              settled?
              (h/settle-until!
               #(and (= 2 (count (:extraction-attempts
                                  (pass-for ctx run-id))))
                     (= 2 (count (:failures
                                  (ontology/get-evolver-run ctx run-id)))))
               :timeout-ms 5000)
              attempts (:extraction-attempts (pass-for ctx run-id))
              failures (:failures (ontology/get-evolver-run ctx run-id))
              first-trace (:trace-id first-child)
              retry-trace
              (some #(when (not= first-trace (:execution-trace-id %))
                       (:execution-trace-id %))
                    attempts)
              trace-facts
              (fn [trace-id]
                (let [tick-events (filterv #(= trace-id (:tick-id %))
                                           (events ctx))
                      started (first (filter #(= :sheet/tree-tick-started
                                                 (:event/type %))
                                             tick-events))
                      nodes (get-in started [:execution-snapshot :nodes-by-id])
                      id-for-name
                      (fn [node-name]
                        (some (fn [[node-id node]]
                                (when (= node-name (:name node)) node-id))
                              nodes))]
                  {:started started
                   :condition-id (id-for-name "route-to-extraction")
                   :leaf-id (id-for-name "condition-authorized-extraction")
                   :failed-events
                   (filterv #(and (= :sheet/node-execution-completed
                                      (:event/type %))
                                  (= :failure (:status %)))
                            tick-events)}))
              first-facts (trace-facts first-trace)
              retry-facts (trace-facts retry-trace)
              first-failure
              (first (filter #(= first-trace (:execution-trace-id %)) failures))
              retry-failure
              (first (filter #(= retry-trace (:execution-trace-id %)) failures))
              retry-start (:started retry-facts)
              retry-seed-keys (set (keys (:seed-sources retry-start)))
              retry-route-value
              (when-let [source (get-in retry-start
                                        [:seed-sources :route-to-extraction])]
                (orc/value-log-resolve-source
                 (:event-store ctx) (:tenant-id ctx) source))]
          ;; Controls prove the original condition passed and the work leaf was
          ;; the exact durable failure that authorized retry.
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :failure (:status first-child)) (pr-str first-child))
          (is settled?)
          (is (= 2 (count attempts)))
          (is (every? #(= :failed (:outcome %)) attempts))
          (is (uuid? (:condition-id first-facts)))
          (is (not-any? #(= (:condition-id first-facts) (:node-id %))
                        (:failed-events first-facts))
              "the caller seed makes the original condition succeed")
          (is (= (:leaf-id first-facts) (:failed-node-id first-failure)))
          (is (re-find #"condition-authorized leaf explosion"
                       (:reason first-failure)))

          ;; Retry must reconstruct every caller input used by the published
          ;; child, including a key referenced only by condition :check.
          (is (uuid? retry-trace) "retry starts a distinct attributed child")
          (is (= #{:source-pass-id :container-key :route-to-extraction}
                 retry-seed-keys)
              (str "unexpected retry seeds " retry-seed-keys))
          (is (true? retry-route-value))
          (is (= 2 @condition-only-input-invocations)
              "the condition-authorized work leaf reruns")
          (is (not-any? #(= (:condition-id retry-facts) (:node-id %))
                        (:failed-events retry-facts))
              "the restored condition input must authorize retry work")
          (is (= (:leaf-id retry-facts) (:failed-node-id retry-failure))
              "retry retains exact causative-leaf attribution")
          (is (boolean
               (and (:reason retry-failure)
                    (re-find #"condition-authorized leaf explosion"
                             (:reason retry-failure)))))
          (is (= 1 (count (run-events-of
                           ctx run-id
                           :ontology/container-extraction-retry-requested))))
          (is (= 1 (count (run-events-of
                           ctx run-id :ontology/evolution-stage-failed)))))
        (finally
          (h/stop-async-context ctx))))))
