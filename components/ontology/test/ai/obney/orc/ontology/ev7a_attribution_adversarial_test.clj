(ns ai.obney.orc.ontology.ev7a-attribution-adversarial-test
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test]
            [ai.obney.orc.ontology.ev5a-linked-terminal-contract-test]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- fixture-fn [sym]
  (ns-resolve 'ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test sym))

(defn- publish-fixture! [ctx]
  ((fixture-fn 'publish-canonical-fixture!) ctx (str (random-uuid)) false))

(defn- create-ontology! [ctx]
  ((fixture-fn 'create-ontology!) ctx))

(defn- run-request [ontology-id run-id & [overrides]]
  ((fixture-fn 'run-request) ontology-id run-id (or overrides {})))

(defn- pass-for [ctx run-id]
  (first (ontology/get-source-passes ctx run-id)))

(defn- select-people! [ctx pass-id]
  (ontology/record-container-selection!
   ctx {:command/id (random-uuid)
        :pass-id pass-id
        :selected-containers [{:name "people" :path "people.csv" :shape :table}]}))

(defn slow-author-one-draft [_]
  (Thread/sleep 1500)
  {:concept-drafts [{:uri "urn:ev7a:slow:1" :entity-type "Person"}]})

(defn malformed-drafts [_]
  {:concept-drafts ["not-a-draft-map"]})

(defn- ev5-fn [sym]
  (ns-resolve 'ai.obney.orc.ontology.ev5a-linked-terminal-contract-test sym))

(deftest missing-container-name-is-rejected-in-isolation
  (testing "one descriptor without :name cannot record selection"
    (h/with-async-test-context [ctx]
      (publish-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            result (ontology/record-container-selection!
                    ctx {:command/id (random-uuid) :pass-id pass-id
                         :selected-containers [{:path "missing.csv"}]})
            pass (pass-for ctx run-id)]
        (is (some? (::anom/category result)) (pr-str result))
        (is (= false (:selection-recorded pass)))
        (is (= [] (:selected-containers pass)))))))

(deftest duplicate-exact-container-name-is-rejected-in-isolation
  (testing "two descriptors with the same exact :name cannot record selection"
    (h/with-async-test-context [ctx]
      (publish-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            descriptor {:name "people" :path "people.csv"}
            result (ontology/record-container-selection!
                    ctx {:command/id (random-uuid) :pass-id pass-id
                         :selected-containers [descriptor descriptor]})
            pass (pass-for ctx run-id)]
        (is (some? (::anom/category result)) (pr-str result))
        (is (= false (:selection-recorded pass)))
        (is (= [] (:selected-containers pass)))))))

(deftest real-terminal-event-delivers-automatic-reconciliation
  (testing "the real Grain processor observes a terminal attributed child without a manual call"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (select-people! ctx pass-id)
            child (orc/execute ctx child-id
                               {:source-pass-id pass-id :container-key "people"}
                               :parent-tick-id (:trace-id run))
            settled? (h/settle-until!
                      #(= 1 (count (:extraction-attempts (pass-for ctx run-id))))
                      :timeout-ms 5000)
            facts (filter #(= :ontology/container-extraction-attempt-recorded
                              (:event/type %))
                          (h/read-all-events ctx))]
        (is (= :success (:status child)))
        (is settled?)
        (is (= 1 (count facts)))))))

(deftest final-terminal-attempt-reconciles-the-extraction-wave
  (testing "the final terminal attempt emits the EV-7A wave-level stimulus"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (select-people! ctx pass-id)
            child (orc/execute ctx child-id
                               {:source-pass-id pass-id :container-key "people"}
                               :parent-tick-id (:trace-id run))
            settled? (h/settle-until!
                      #(some (fn [event]
                               (and (= :ontology/extraction-wave-reconciled
                                       (:event/type event))
                                    (= run-id (:run-id event))
                                    (= pass-id (:pass-id event))))
                             (h/read-all-events ctx))
                      :timeout-ms 5000)]
        (is (= :success (:status child)))
        (is settled?
            "ReconcileTerminalExtractionWave must emit one pass-owned stimulus")))))

(deftest malformed-real-child-write-produces-no-attempt
  (testing "the authoritative Extract write schema rejects malformed drafts before accounting"
    (h/with-async-test-context [ctx]
      (publish-fixture! ctx)
      (let [child-id
            (orc/build-workflow!
             ctx (orc/workflow (str "ev7a-malformed/" (random-uuid))
                   (orc/blackboard {:source-pass-id :uuid :container-key :string
                                    :concept-drafts extract/concept-drafts-schema})
                   (orc/code "malformed-author"
                     :fn "ai.obney.orc.ontology.ev7a-attribution-adversarial-test/malformed-drafts"
                     :reads [:source-pass-id :container-key]
                     :writes [:concept-drafts])))
            _ (h/run-and-apply!
               ctx (h/make-publish-version-command child-id :description "malformed"))
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (select-people! ctx pass-id)
            child (orc/execute ctx child-id
                               {:source-pass-id pass-id :container-key "people"}
                               :parent-tick-id (:trace-id run))
            reconciliation
            (ontology/reconcile-container-extraction-attempt!
             ctx {:command/id (random-uuid) :pass-id pass-id
                  :container-key "people" :execution-trace-id (:trace-id child)})]
        (is (= :failure (:status child)) (pr-str child))
        (is (some? (::anom/category reconciliation)) (pr-str reconciliation))
        (is (empty? (:extraction-attempts (pass-for ctx run-id))))))))

(deftest terminal-child-under-another-root-is-rejected
  (testing "a terminal child with matching pass/key values cannot cross root lineage"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-a-id (random-uuid)
            run-b-id (random-uuid)
            run-a (ontology/run-evolution! ctx (run-request ontology-id run-a-id))
            run-b (ontology/run-evolution! ctx (run-request ontology-id run-b-id))
            pass-a-id (:pass-id (pass-for ctx run-a-id))
            _ (select-people! ctx pass-a-id)
            foreign-child (orc/execute ctx child-id
                                       {:source-pass-id pass-a-id
                                        :container-key "people"}
                                       :parent-tick-id (:trace-id run-b))
            result (ontology/reconcile-container-extraction-attempt!
                    ctx {:command/id (random-uuid)
                         :pass-id pass-a-id
                         :container-key "people"
                         :execution-trace-id (:trace-id foreign-child)})]
        (is (= :success (:status run-a)))
        (is (= :success (:status run-b)))
        (is (= :success (:status foreign-child)))
        (is (some? (::anom/category result)) (pr-str result))
        (is (empty? (:extraction-attempts (pass-for ctx run-a-id))))))))

(deftest sibling-source-pass-child-is-rejected
  (testing "same-key child evidence owned by a sibling Source pass cannot be reassigned"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (run-request ontology-id run-id
                                     {:sources [{:type :csv :path "a.csv"}
                                                {:type :csv :path "b.csv"}]}))
            [pass-a pass-b] (ontology/get-source-passes ctx run-id)
            _ (select-people! ctx (:pass-id pass-a))
            sibling-child (orc/execute ctx child-id
                                       {:source-pass-id (:pass-id pass-b)
                                        :container-key "people"}
                                       :parent-tick-id (:trace-id result))
            reconciliation
            (ontology/reconcile-container-extraction-attempt!
             ctx {:command/id (random-uuid)
                  :pass-id (:pass-id pass-a)
                  :container-key "people"
                  :execution-trace-id (:trace-id sibling-child)})
            pass-after (first (ontology/get-source-passes ctx run-id))]
        (is (= :success (:status sibling-child)))
        (is (some? (::anom/category reconciliation)) (pr-str reconciliation))
        (is (empty? (:extraction-attempts pass-after)))))))

(deftest durable-container-key-mismatch-is-rejected
  (testing "the caller's accepted key must equal the exact durable child input"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (select-people! ctx pass-id)
            mismatched-child (orc/execute ctx child-id
                                          {:source-pass-id pass-id
                                           :container-key "organizations"}
                                          :parent-tick-id (:trace-id run))
            reconciliation
            (ontology/reconcile-container-extraction-attempt!
             ctx {:command/id (random-uuid)
                  :pass-id pass-id
                  :container-key "people"
                  :execution-trace-id (:trace-id mismatched-child)})]
        (is (= :success (:status mismatched-child)))
        (is (some? (::anom/category reconciliation)) (pr-str reconciliation))
        (is (empty? (:extraction-attempts (pass-for ctx run-id))))))))

(deftest second-real-child-beyond-per-key-ceiling-is-rejected
  (testing "a distinct terminal child cannot exceed the accepted per-key bound"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run (ontology/run-evolution!
                 ctx (run-request ontology-id run-id
                                  {:max-container-extraction-attempts 1}))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (select-people! ctx pass-id)
            first-child ((fixture-fn 'child-trace-id) ctx (:trace-id run))
            first-attempt
            (ontology/reconcile-container-extraction-attempt!
             ctx {:command/id (random-uuid) :pass-id pass-id
                  :container-key "people" :execution-trace-id first-child})
            second-child (orc/execute ctx child-id
                                      {:source-pass-id pass-id
                                       :container-key "people"}
                                      :parent-tick-id (:trace-id run))
            second-attempt
            (ontology/reconcile-container-extraction-attempt!
             ctx {:command/id (random-uuid) :pass-id pass-id
                  :container-key "people"
                  :execution-trace-id (:trace-id second-child)})]
        (is (= 1 (count (:events first-attempt))))
        (is (= :success (:status second-child)))
        (is (some? (::anom/category second-attempt)) (pr-str second-attempt))
        (is (= 1 (count (:extraction-attempts (pass-for ctx run-id)))))))))

(deftest still-running-child-is-rejected
  (testing "a child with valid attributed inputs cannot be reconciled before terminality"
    (h/with-async-test-context [ctx]
      (publish-fixture! ctx)
      (let [slow-id
            (orc/build-workflow!
             ctx (orc/workflow (str "ev7a-slow/" (random-uuid))
                   (orc/blackboard {:source-pass-id :uuid :container-key :string
                                    :concept-drafts
                                    [:vector [:map {:closed false}
                                              [:uri :string]
                                              [:entity-type :string]]]})
                   (orc/code "slow-author"
                     :fn "ai.obney.orc.ontology.ev7a-attribution-adversarial-test/slow-author-one-draft"
                     :reads [:source-pass-id :container-key]
                     :writes [:concept-drafts])))
            _ (h/run-and-apply!
               ctx (h/make-publish-version-command slow-id :description "slow"))
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (select-people! ctx pass-id)
            child-id (random-uuid)
            dispatch (orc/execute-stream ctx slow-id
                                         {:source-pass-id pass-id
                                          :container-key "people"}
                                         :tick-id child-id
                                         :parent-tick-id (:trace-id run))
            reconciliation
            (ontology/reconcile-container-extraction-attempt!
             ctx {:command/id (random-uuid) :pass-id pass-id
                  :container-key "people" :execution-trace-id child-id})]
        (is (= :running (:status (orc/get-tick ctx child-id))))
        (is (some? (::anom/category reconciliation)) (pr-str reconciliation))
        (is (= :success (:status @(:result dispatch))))))))

(deftest terminal-evolution-run-rejects-terminal-child-evidence
  (testing "a child that terminated under the linked root cannot append after run terminalization"
    (h/with-async-test-context [ctx]
      ((ev5-fn 'publish-canonical!)
       ctx "ai.obney.orc.ontology.ev5a-linked-terminal-contract-test/long-running-node")
      (let [child-id
            (orc/build-workflow!
             ctx (orc/workflow (str "ev7a-terminal-child/" (random-uuid))
                   (orc/blackboard {:source-pass-id :uuid :container-key :string
                                    :concept-drafts extract/concept-drafts-schema})
                   (orc/code "author"
                     :fn "ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test/author-one-draft"
                     :reads [:source-pass-id :container-key]
                     :writes [:concept-drafts])))
            _ (h/run-and-apply!
               ctx (h/make-publish-version-command child-id :description "terminal child"))
            ontology-id ((ev5-fn 'create-ontology!) ctx)
            run-id (random-uuid)
            running-call
            (future (ontology/run-evolution!
                     ctx ((ev5-fn 'request) ontology-id run-id)))
            linked ((ev5-fn 'wait-for-linked-run) ctx run-id)
            pass-id (:pass-id (pass-for ctx run-id))
            child (orc/execute ctx child-id
                               {:source-pass-id pass-id :container-key "people"}
                               :parent-tick-id (:execution-trace-id linked))]
        (try
          (select-people! ctx pass-id)
          ((ev5-fn 'cancel-evolution!) ctx run-id)
          (is (h/settle-until!
               #(= :terminal (:lifecycle (ontology/get-evolver-run ctx run-id)))
               :timeout-ms 5000))
          (let [before (count (filter #(= :ontology/container-extraction-attempt-recorded
                                           (:event/type %))
                                      (h/read-all-events ctx)))
                reconciliation
                (ontology/reconcile-container-extraction-attempt!
                 ctx {:command/id (random-uuid) :pass-id pass-id
                      :container-key "people"
                      :execution-trace-id (:trace-id child)})
                after (count (filter #(= :ontology/container-extraction-attempt-recorded
                                          (:event/type %))
                                     (h/read-all-events ctx)))]
            (is (= :success (:status child)))
            (is (some? (::anom/category reconciliation)) (pr-str reconciliation))
            (is (= before after 0))
            (is (empty? (:extraction-attempts (pass-for ctx run-id)))))
          (finally
            (future-cancel running-call)))))))

(deftest producer-crash-after-append-replays-idempotently
  (testing "a producer crash after command append cannot duplicate the attempt on replay"
    (h/with-async-test-context [ctx]
      (let [{:keys [child-id]} (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            run (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass-id (:pass-id (pass-for ctx run-id))
            _ (select-people! ctx pass-id)
            child (orc/execute ctx child-id
                               {:source-pass-id pass-id :container-key "people"}
                               :parent-tick-id (:trace-id run))
            handler (ns-resolve 'ai.obney.orc.ontology.core.extraction-attribution
                                'reconcile-terminal-container-child)
            completion {:tick-id (:trace-id child) :root-status :success}
            crashed? (atom false)
            crashing-ctx
            (assoc ctx :event completion
                   :ontology/after-extraction-reconciliation-fn
                   (fn [_]
                     (when (compare-and-set! crashed? false true)
                       (throw (ex-info "injected post-append crash" {})))))]
        (is (thrown-with-msg? clojure.lang.ExceptionInfo
                              #"injected post-append crash"
                              (handler crashing-ctx)))
        (handler (assoc ctx :event completion))
        (let [pass (pass-for ctx run-id)
              facts (filter #(= :ontology/container-extraction-attempt-recorded
                                (:event/type %))
                            (h/read-all-events ctx))]
          (is (= 1 (count (:extraction-attempts pass))))
          (is (= 1 (count facts))))))))
