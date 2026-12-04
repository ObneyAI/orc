(ns ai.obney.orc.ontology.ev8-review-adversarial-test
  "Non-generated adversarial coverage for EV-8 concurrency and correlation."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.core.central-evolver :as evolver]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test]
            [ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test
             :as contract])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(def ^:private source {:type :csv :path "fixtures/ev8-recorder-race.csv"})

(def ^:private model-spec
  {:entity-types [{:type "Person"
                   :kind "entity"
                   :uri-keying-fields ["person-id"]}]
   :edges []
   :embed-fields []
   :linking-keys []})

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-8 adversarial " (random-uuid))
         :scope :custom})))

(defn- ev7b-fn [sym]
  (ns-resolve
   'ai.obney.orc.ontology.ev7b-extraction-failure-retry-contract-test
   sym))

(defn file-backed-delegate-echo [{:keys [inputs]}]
  {:out (str "echo:" (:in inputs))})

(defn file-backed-route-decision [_]
  {:reasoning "the graph is missing an entity present in the source"
   :route :extract})

(defn file-backed-extract-child [_]
  {:concept-drafts [{:uri "urn:ev8:file-backed:1"
                     :label "File-backed concept"
                     :entity-type "Person"}]
   :relationship-drafts []
   :extraction-report {:rows-streamed 1 :rows-errored 0}})

(defn prepare-split-systemic-extraction
  [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        run (ontology/get-evolver-run ctx run-id)
        pass (first (ontology/get-source-passes ctx run-id))
        revision (evolver/record-model-spec-revision!
                  ctx (:ontology-id run) (:source pass) model-spec)
        selection
        (ontology/record-container-selection!
         ctx {:command/id (random-uuid)
              :pass-id (:pass-id pass)
              :selected-containers
              [{:name "left" :path "left.csv" :shape :table}
               {:name "right" :path "right.csv" :shape :table}]})]
    {:selection-recorded (and (:recorded? revision)
                              (nil? (::anom/category selection)))
     :source-pass-id (:pass-id pass)
     :model-spec-revision-id (:revision-id revision)
     :model-spec model-spec}))

(defn select-left-container [_]
  {:container-key "left"})

(defn select-right-container [_]
  {:container-key "right"})

(defn author-thirty-malformed-drafts [_]
  {:concept-drafts (vec (repeat 30 {}))})

(defn author-one-malformed-among-thirty-drafts [_]
  {:concept-drafts
   (conj (mapv (fn [ordinal]
                 {:uri (str "urn:ev8:split-systemic:" ordinal)
                  :entity-type "Person"})
               (range 29))
         {})})

(deftest simultaneous-model-spec-recordings-return-their-own-persisted-revisions
  (testing "server correlation never substitutes the other concurrent append"
    (h/with-async-test-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            ready (promise)
            record #(future @ready
                            (evolver/record-model-spec-revision!
                             ctx ontology-id source model-spec))
            left (record)
            right (record)
            _ (deliver ready true)
            results [@left @right]
            event-ids (set (map :revision-id results))
            persisted
            (filter #(and (= :ontology/model-spec-recorded (:event/type %))
                          (= ontology-id (:ontology-id %)))
                    (h/read-all-events ctx))]
        (is (every? :recorded? results))
        (is (= 2 (count event-ids)))
        (is (= event-ids (set (map :event/id persisted))))
        (is (every? #(= model-spec (:body %)) persisted))))))

(deftest distinct-inline-sources-own-distinct-model-spec-identities
  (testing "inline content participates in the exact Source revision coordinate"
    (h/with-async-test-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            left (evolver/record-model-spec-revision!
                  ctx ontology-id
                  {:type :text :path "" :content "first inline source"}
                  model-spec)
            right (evolver/record-model-spec-revision!
                   ctx ontology-id
                   {:type :text :path "" :content "second inline source"}
                   model-spec)]
        (is (every? :recorded? [left right]) (pr-str [left right]))
        (is (not= (:source-id left) (:source-id right))
            (str "value-distinct inline Sources must not share one revision stream: "
                 (pr-str [left right])))))))

(deftest path-and-inline-source-identities-cannot-alias
  (testing "the path namespace cannot impersonate an inline content digest"
    (h/with-async-test-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            inline (evolver/record-model-spec-revision!
                    ctx ontology-id
                    {:type :text :path "" :content "inline collision source"}
                    model-spec)
            path-backed (evolver/record-model-spec-revision!
                         ctx ontology-id
                         {:type :text
                          :path (str "content-sha256:"
                                     "c56a7897c6b01e11f3247c6028a090bc3c2423fba6d885206489acf7be4e1f8c")}
                         model-spec)]
        (is (every? :recorded? [inline path-backed])
            (pr-str [inline path-backed]))
        (is (not= (:source-id inline) (:source-id path-backed))
            (str "distinct valid Source inputs must not share a revision stream: "
                 (pr-str [inline path-backed])))))))

(deftest systemic-malformedness-is-evaluated-over-the-complete-source-pass
  (testing "two subminimum Container attempts combine into one systemic Source failure"
    (h/with-async-test-context [ctx]
      (let [draft-schema [:vector [:map {:closed false}
                                    [:uri {:optional true} :string]
                                    [:entity-type {:optional true} :string]]]
            child-blackboard
            {:source-pass-id :uuid
             :container-key :string
             :model-spec-revision-id [:maybe :uuid]
             :model-spec model/model-spec-contract-schema
             :concept-drafts draft-schema}
            child
            (fn [author]
              (orc/build-workflow!
               ctx
               (orc/workflow
                (str "ontology-evolution/ev8-split-systemic-child@v1/"
                     (random-uuid))
                (orc/blackboard child-blackboard)
                (orc/code "author-split-systemic-population"
                  :fn (str "ai.obney.orc.ontology.ev8-review-adversarial-test/"
                           author)
                  :reads [:source-pass-id :container-key
                          :model-spec-revision-id :model-spec]
                  :writes [:concept-drafts]))))
            left-child (child 'author-thirty-malformed-drafts)
            right-child (child 'author-one-malformed-among-thirty-drafts)
            _ (#'contract/publish! ctx left-child "EV-8 split systemic left")
            _ (#'contract/publish! ctx right-child "EV-8 split systemic right")
            root
            (orc/build-workflow!
             ctx
             (orc/workflow
              ontology/canonical-evolution-workflow-name
              (orc/blackboard
               {:evolution-run-id :uuid
                :ontology-id :uuid
                :goal :string
                :sources [:vector [:map [:type :keyword] [:path :string]]]
                :budget [:map [:limits [:vector [:map
                                                 [:dimension :keyword]
                                                 [:amount :int]
                                                 [:enforcement :keyword]]]]]
                :retrieval-profile
                [:map [:name :string]
                 [:signals [:vector [:map [:signal :keyword]
                                      [:requirement :keyword]]]]]
                :mandatory-stages [:set :keyword]
                :selection-recorded :boolean
                :source-pass-id :uuid
                :container-key :string
                :model-spec-revision-id [:maybe :uuid]
                :model-spec model/model-spec-contract-schema
                :concept-drafts draft-schema})
              (orc/sequence "extract-two-subminimum-populations"
                (orc/code "prepare-split-systemic-extraction"
                  :fn "ai.obney.orc.ontology.ev8-review-adversarial-test/prepare-split-systemic-extraction"
                  :reads [:evolution-run-id]
                  :writes [:selection-recorded :source-pass-id
                           :model-spec-revision-id :model-spec])
                (orc/code "select-left-container"
                  :fn "ai.obney.orc.ontology.ev8-review-adversarial-test/select-left-container"
                  :reads [] :writes [:container-key])
                (orc/delegate "extract-left-population"
                  :target-sheet-id left-child
                  :reads [:source-pass-id :container-key
                          :model-spec-revision-id :model-spec]
                  :writes [:concept-drafts]
                  :timeout-ms 5000)
                (orc/code "select-right-container"
                  :fn "ai.obney.orc.ontology.ev8-review-adversarial-test/select-right-container"
                  :reads [] :writes [:container-key])
                (orc/delegate "extract-right-population"
                  :target-sheet-id right-child
                  :reads [:source-pass-id :container-key
                          :model-spec-revision-id :model-spec]
                  :writes [:concept-drafts]
                  :timeout-ms 5000))))
            _ (#'contract/publish! ctx root "EV-8 split systemic root")
            ontology-id (#'contract/create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (#'contract/run-request ontology-id run-id))
            attempts-ready?
            (h/settle-until!
             #(= 2 (count (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            attempts (:extraction-attempts
                      (first (ontology/get-source-passes ctx run-id)))
            reconciliations
            (mapv #(ontology/reconcile-attributed-concept-drafts!
                    ctx {:attempt-id (:attempt-id %)})
                  attempts)
            projections-ready?
            (h/settle-until!
             #(and (= 60 (count (ontology/get-concept-drafts ctx run-id)))
                   (= 31 (count (ontology/get-draft-quarantines ctx run-id))))
             :timeout-ms 5000)
            pass (first (ontology/get-source-passes ctx run-id))]
        (is (= :success (:status result)) (pr-str result))
        (is attempts-ready?)
        (is (= [30 30] (sort (map :drafts-produced attempts))))
        (is (every? #(nil? (::anom/category %)) reconciliations)
            (pr-str reconciliations))
        (is projections-ready?)
        (is (= 60 (count (ontology/get-concept-drafts ctx run-id))))
        (is (= 31 (count (ontology/get-draft-quarantines ctx run-id))))
        (is (= :failed (:outcome pass))
            "31/60 malformed unique drafts must fail their complete settled Source pass")))))

(deftest simultaneous-reconciliation-is-one-idempotent-coordinate-batch
  (testing "two deliveries cannot duplicate a Draft, Review case, or landing"
    (h/with-async-test-context [ctx]
      (#'contract/publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            _ (ontology/create-concept!
               ctx ontology-id
               {:uri "urn:ev8:preexisting" :label "existing"
                :description "existing" :scope :custom})
            run-id (random-uuid)
            result (ontology/run-evolution!
                    ctx (#'contract/run-request ontology-id run-id))
            settled?
            (h/settle-until!
             #(seq (:extraction-attempts
                    (first (ontology/get-source-passes ctx run-id))))
             :timeout-ms 5000)
            attempt (-> (ontology/get-source-passes ctx run-id)
                        first :extraction-attempts first)
            ready (promise)
            deliver-one
            #(future @ready
                     (ontology/reconcile-attributed-concept-drafts!
                      ctx {:attempt-id (:attempt-id attempt)}))
            left (deliver-one)
            right (deliver-one)
            _ (deliver ready true)
            responses [@left @right]
            projected?
            (h/settle-until!
             #(and (= 2 (count (ontology/get-concept-drafts ctx run-id)))
                   (= 1 (count (ontology/get-draft-quarantines ctx run-id)))
                   (= 1 (count (ontology/get-review-cases ctx run-id)))
                   (= 1 (count (ontology/get-accepted-draft-contributions
                                ctx run-id))))
             :timeout-ms 5000)]
        (is (= :success (:status result)))
        (is settled?)
        (is (every? #(nil? (::anom/category %)) responses) (pr-str responses))
        (is projected?)))))

(deftest attributed-reconciliation-cannot-cross-tenant-scope
  (testing "an attempt UUID is insufficient without its owning tenant"
    (h/with-async-test-context [ctx]
      (#'contract/publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution!
               ctx (#'contract/run-request ontology-id run-id))
            settled?
            (h/settle-until!
             #(seq (:extraction-attempts
                    (first (ontology/get-source-passes ctx run-id))))
             :timeout-ms 5000)
            attempt-id (-> (ontology/get-source-passes ctx run-id)
                           first :extraction-attempts first :attempt-id)
            foreign-ctx (assoc ctx :tenant-id (random-uuid))
            response
            (ontology/reconcile-attributed-concept-drafts!
             foreign-ctx {:attempt-id attempt-id})]
        (is settled?)
        (is (= ::anom/not-found (::anom/category response)) (pr-str response))
        (is (empty? (ontology/get-concept-drafts ctx run-id)))
        (is (empty? (ontology/get-concept-drafts foreign-ctx run-id)))))))

(deftest simultaneous-holds-on-different-cases-admit-only-one-per-run
  (testing "case scope cannot bypass the one outstanding root hold invariant"
    (h/with-async-test-context [ctx]
      (#'contract/publish-malformed-extraction-fixture!
       ctx 'author-half-malformed-population)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution!
               ctx (#'contract/run-request ontology-id run-id))
            settled?
            (h/settle-until!
             #(seq (:extraction-attempts
                    (first (ontology/get-source-passes ctx run-id))))
             :timeout-ms 5000)
            attempt-id (-> (ontology/get-source-passes ctx run-id)
                           first :extraction-attempts first :attempt-id)
            reconciliation
            (ontology/reconcile-attributed-concept-drafts!
             ctx {:attempt-id attempt-id})
            cases-ready?
            (h/settle-until!
             #(<= 2 (count (ontology/get-review-cases ctx run-id)))
             :timeout-ms 5000)
            cases (take 2 (ontology/get-review-cases ctx run-id))
            reviewer-id (random-uuid)
            authorized-ctx
            (assoc ctx :reviewer-id reviewer-id
                   :ontology-review-authorized? (constantly true))
            ready (promise)
            requests
            (mapv (fn [review]
                    (future
                      @ready
                      (ontology/request-review-hold!
                       authorized-ctx
                       {:review-case-id (:review-case-id review)
                        :reason "concurrent review"})))
                  cases)
            _ (deliver ready true)
            responses (mapv deref requests)
            successes (filter #(nil? (::anom/category %)) responses)
            conflicts (filter #(= ::anom/conflict (::anom/category %)) responses)]
        (is settled?)
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is cases-ready?)
        (is (= 1 (count successes)) (pr-str responses))
        (is (= 1 (count conflicts)) (pr-str responses))
        (is (= 1 (count (ontology/get-review-holds ctx run-id))))))))

(deftest active-corrections-are-exclusive-per-case-not-per-original-run
  (testing "different Review cases may own simultaneous corrective runs"
    (h/with-async-test-context [ctx]
      (#'contract/publish-cooperative-review-fixture!
       ctx :before-checkpoint 'author-half-malformed-population)
      (let [ontology-id (create-ontology! ctx)
            original-run-id (random-uuid)
            original-reached (CountDownLatch. 1)
            original-release (CountDownLatch. 1)
            barriers (deref #'contract/review-barriers)
            _ (swap! barriers assoc original-run-id
                     {:reached original-reached :release original-release})
            original-future
            (future
              (ontology/run-evolution!
               ctx (assoc (#'contract/run-request ontology-id original-run-id)
                          :mandatory-stages #{})))
            original-barrier-reached?
            (.await original-reached 10 TimeUnit/SECONDS)
            cases-ready?
            (h/settle-until!
             #(<= 2 (count (ontology/get-review-cases ctx original-run-id)))
             :timeout-ms 5000)
            [first-review second-review]
            (take 2 (ontology/get-review-cases ctx original-run-id))
            authorized-ctx
            (assoc ctx :reviewer-id (random-uuid)
                   :ontology-review-authorized? (constantly true))
            hold
            (ontology/request-review-hold!
             authorized-ctx
             {:review-case-id (:review-case-id first-review)
              :reason "terminalize the original run for correction"})
            _ (.countDown original-release)
            original-result (deref original-future 15000 ::run-timeout)
            original-terminal?
            (h/settle-until!
             #(= :terminal
                 (:lifecycle (ontology/get-evolver-run ctx original-run-id)))
             :timeout-ms 5000)
            _ (swap! barriers dissoc original-run-id)
            _ (#'contract/publish-cooperative-review-fixture!
               ctx :before-checkpoint 'author-one-wellformed-draft)
            first-approval-id (random-uuid)
            first-correction-id
            (java.util.UUID/nameUUIDFromBytes
             (.getBytes
              (str "review-correction:" (:review-case-id first-review)
                   ":" first-approval-id)
              "UTF-8"))
            first-corrective-run-id
            (java.util.UUID/nameUUIDFromBytes
             (.getBytes (str "corrective-evolution-run:" first-correction-id)
                        "UTF-8"))
            corrective-reached (CountDownLatch. 1)
            corrective-release (CountDownLatch. 1)
            _ (swap! barriers assoc first-corrective-run-id
                     {:reached corrective-reached :release corrective-release})
            budget {:limits [{:dimension :model-calls
                              :amount 2
                              :enforcement :enforced}]}
            first-future
            (future
              (ontology/approve-review-correction!
               authorized-ctx
               {:review-case-id (:review-case-id first-review)
                :approval-id first-approval-id
                :corrected-source
                {:type :csv :path "fixtures/first-case-correction.csv"}
                :fresh-budget budget}))
            corrective-barrier-reached?
            (.await corrective-reached 10 TimeUnit/SECONDS)
            first-active?
            (h/settle-until!
             #(some (fn [correction]
                      (and (= (:review-case-id first-review)
                              (:review-case-id correction))
                           (= :active (:status correction))))
                    (ontology/get-review-corrections ctx original-run-id))
             :timeout-ms 5000)
            second-response
            (ontology/approve-review-correction!
             authorized-ctx
             {:review-case-id (:review-case-id second-review)
              :approval-id (random-uuid)
              :corrected-source
              {:type :csv :path "fixtures/second-case-correction.csv"}
              :fresh-budget budget})
            _ (.countDown corrective-release)
            first-response (deref first-future 15000 ::run-timeout)
            _ (swap! barriers dissoc first-corrective-run-id)]
        (is original-barrier-reached?)
        (is cases-ready?)
        (is (nil? (::anom/category hold)) (pr-str hold))
        (is (= :blocked (:status original-result)) (pr-str original-result))
        (is original-terminal?)
        (is corrective-barrier-reached?)
        (is first-active?)
        (is (nil? (::anom/category first-response)) (pr-str first-response))
        (is (nil? (::anom/category second-response))
            (str "a different open Review case must not inherit the first case's "
                 "active-correction exclusion: " (pr-str second-response)))))))

(deftest dismissal-and-correction-approval-cannot-both-win
  (testing "one open-case transition wins even when both handlers validate together"
    (h/with-async-test-context [ctx]
      (#'contract/publish-cooperative-review-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            barriers (deref #'contract/review-barriers)
            _ (swap! barriers assoc run-id {:reached reached :release release})
            run-future
            (future
              (ontology/run-evolution!
               ctx (assoc (#'contract/run-request ontology-id run-id)
                          :mandatory-stages #{})))
            barrier-reached? (.await reached 10 TimeUnit/SECONDS)
            case-ready?
            (h/settle-until!
             #(= 1 (count (ontology/get-review-cases ctx run-id)))
             :timeout-ms 5000)
            review (first (ontology/get-review-cases ctx run-id))
            reviewer-id (random-uuid)
            hold-ctx
            (assoc ctx :reviewer-id reviewer-id
                   :ontology-review-authorized? (constantly true))
            hold
            (ontology/request-review-hold!
             hold-ctx {:review-case-id (:review-case-id review)
                       :reason "prepare terminal review"})
            _ (.countDown release)
            original-result @run-future
            terminal?
            (h/settle-until!
             #(= :terminal (:lifecycle (ontology/get-evolver-run ctx run-id)))
             :timeout-ms 5000)
            both-entered (CountDownLatch. 2)
            release-auth (CountDownLatch. 1)
            racing-ctx
            (assoc ctx :reviewer-id reviewer-id
                   :ontology-review-authorized?
                   (fn [_]
                     (.countDown both-entered)
                     (.await release-auth 10 TimeUnit/SECONDS)
                     true))
            dismissal
            (future
              (ontology/dismiss-review-case!
               racing-ctx {:review-case-id (:review-case-id review)
                           :reason "dismiss"}))
            approval
            (future
              (ontology/approve-review-correction!
               racing-ctx
               {:review-case-id (:review-case-id review)
                :approval-id (random-uuid)
                :corrected-source {:type :csv :path "fixtures/race-corrected.csv"}
                :fresh-budget {:limits [{:dimension :model-calls
                                         :amount 1
                                         :enforcement :enforced}]}}))
            synchronized? (.await both-entered 10 TimeUnit/SECONDS)
            _ (.countDown release-auth)
            responses [@dismissal @approval]
            successes (filter #(nil? (::anom/category %)) responses)
            final-case (first (ontology/get-review-cases ctx run-id))
            corrections (ontology/get-review-corrections ctx run-id)]
        (swap! barriers dissoc run-id)
        (is barrier-reached?)
        (is case-ready?)
        (is (nil? (::anom/category hold)) (pr-str hold))
        (is (= :blocked (:status original-result)))
        (is terminal?)
        (is synchronized?)
        (is (= 1 (count successes)) (pr-str responses))
        (is (not (and (= :dismissed (:status final-case))
                      (seq corrections))))))))

(deftest concurrent-late-corrective-terminal-replay-is-inert
  (testing "late duplicate terminal delivery cannot duplicate correction history"
    (h/with-async-test-context [ctx]
      (let [{:keys [original-run-id correction]}
            (#'contract/start-corrective-fixture!
             ctx 'author-one-wellformed-draft)
            corrective-run-id (:corrective-run correction)
            resolved?
            (h/settle-until!
             #(= :resolved
                 (:status (first (ontology/get-review-cases
                                  ctx original-run-id))))
             :timeout-ms 10000)
            corrective-run (ontology/get-evolver-run ctx corrective-run-id)
            terminal
            (last
             (filter #(and (= (:execution-trace-id corrective-run) (:tick-id %))
                           (= :sheet/tree-tick-completed (:event/type %)))
                     (h/read-all-events ctx)))
            before {:case (first (ontology/get-review-cases ctx original-run-id))
                    :correction (first (ontology/get-review-corrections
                                        ctx original-run-id))}
            replay (deref #'contract/redeliver!)
            deliveries [(future (replay ctx terminal))
                        (future (replay ctx terminal))]
            _ (run! deref deliveries)
            stable?
            (h/settle-until!
             #(= before
                 {:case (first (ontology/get-review-cases ctx original-run-id))
                  :correction (first (ontology/get-review-corrections
                                      ctx original-run-id))})
             :timeout-ms 5000)
            resolution-events
            (filter #(contains? #{:ontology/review-case-resolved
                                  :ontology/review-correction-accepted}
                                (:event/type %))
                    (h/read-all-events ctx))]
        (is resolved?)
        (is (some? terminal))
        (is stable?)
        (is (= 2 (count resolution-events)))))))

(deftest approval-id-replay-with-different-facts-conflicts
  (testing "an approval identity cannot silently adopt a different Source or budget"
    (h/with-async-test-context [ctx]
      (let [{:keys [review authorized-ctx correction]}
            (#'contract/start-corrective-fixture!
             ctx 'author-one-wellformed-draft)
            response
            (ontology/approve-review-correction!
             authorized-ctx
             {:review-case-id (:review-case-id review)
              :approval-id (:approval-id correction)
              :corrected-source {:type :csv
                                 :path "fixtures/different-correction.csv"}
              :fresh-budget {:limits [{:dimension :model-calls
                                       :amount 99
                                       :enforcement :enforced}]}})]
        (is (= ::anom/conflict (::anom/category response))
            (str "same approval-id with different immutable facts must conflict: "
                 (pr-str response)))))))

(deftest unsupported-fresh-budget-is-rejected-before-correction-state-lands
  (testing "corrective admission preflights the canonical run before mutating Review state"
    (h/with-async-test-context [ctx]
      (#'contract/publish-cooperative-review-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            original-run-id (random-uuid)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            barriers (deref #'contract/review-barriers)
            _ (swap! barriers assoc original-run-id
                     {:reached reached :release release})
            original-future
            (future
              (ontology/run-evolution!
               ctx (assoc (#'contract/run-request ontology-id original-run-id)
                          :mandatory-stages #{})))
            barrier-reached? (.await reached 10 TimeUnit/SECONDS)
            case-ready?
            (h/settle-until!
             #(= 1 (count (ontology/get-review-cases ctx original-run-id)))
             :timeout-ms 5000)
            review-before (first (ontology/get-review-cases ctx original-run-id))
            reviewer-id (random-uuid)
            authorized-ctx
            (assoc ctx :reviewer-id reviewer-id
                   :ontology-review-authorized? (constantly true))
            hold
            (ontology/request-review-hold!
             authorized-ctx
             {:review-case-id (:review-case-id review-before)
              :reason "prepare unsupported-budget correction"})
            _ (.countDown release)
            original-result @original-future
            original-terminal?
            (h/settle-until!
             #(= :review-required
                 (:termination-reason
                  (ontology/get-evolver-run ctx original-run-id)))
             :timeout-ms 5000)
            original-before
            (ontology/get-evolver-run ctx original-run-id)
            response
            (ontology/approve-review-correction!
             authorized-ctx
             {:review-case-id (:review-case-id review-before)
              :approval-id (random-uuid)
              :corrected-source
              {:type :csv :path "fixtures/unsupported-budget-correction.csv"}
              :fresh-budget
              {:limits [{:dimension :tokens
                         :amount 1
                         :enforcement :enforced}]}})
            review-after (first (ontology/get-review-cases ctx original-run-id))
            corrections-after
            (ontology/get-review-corrections ctx original-run-id)]
        (swap! barriers dissoc original-run-id)
        (is barrier-reached?)
        (is case-ready?)
        (is (nil? (::anom/category hold)) (pr-str hold))
        (is (= :blocked (:status original-result)) (pr-str original-result))
        (is original-terminal?)
        (is (= ::anom/unsupported (::anom/category response)) (pr-str response))
        (is (= review-before review-after)
            "rejected admission must leave the open Review case byte-for-byte unchanged")
        (is (empty? corrections-after)
            "rejected admission must not strand an active correction without a run")
        (is (= original-before
               (ontology/get-evolver-run ctx original-run-id))
            "rejected admission must not rewrite the original terminal run")))))

(deftest invalid-corrected-source-is-rejected-before-correction-state-lands
  (testing "a schema-shaped Source with a blank path cannot strand corrective intent"
    (h/with-async-test-context [ctx]
      (#'contract/publish-cooperative-review-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            original-run-id (random-uuid)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            barriers (deref #'contract/review-barriers)
            _ (swap! barriers assoc original-run-id
                     {:reached reached :release release})
            original-future
            (future
              (ontology/run-evolution!
               ctx (assoc (#'contract/run-request ontology-id original-run-id)
                          :mandatory-stages #{})))
            barrier-reached? (.await reached 10 TimeUnit/SECONDS)
            case-ready?
            (h/settle-until!
             #(= 1 (count (ontology/get-review-cases ctx original-run-id)))
             :timeout-ms 5000)
            review-before (first (ontology/get-review-cases ctx original-run-id))
            authorized-ctx
            (assoc ctx :reviewer-id (random-uuid)
                   :ontology-review-authorized? (constantly true))
            hold
            (ontology/request-review-hold!
             authorized-ctx
             {:review-case-id (:review-case-id review-before)
              :reason "prepare invalid-Source correction"})
            _ (.countDown release)
            original-result @original-future
            original-terminal?
            (h/settle-until!
             #(= :review-required
                 (:termination-reason
                  (ontology/get-evolver-run ctx original-run-id)))
             :timeout-ms 5000)
            original-before (ontology/get-evolver-run ctx original-run-id)
            response
            (ontology/approve-review-correction!
             authorized-ctx
             {:review-case-id (:review-case-id review-before)
              :approval-id (random-uuid)
              :corrected-source {:type :csv :path ""}
              :fresh-budget {:limits [{:dimension :model-calls
                                       :amount 4
                                       :enforcement :enforced}]}})
            review-after (first (ontology/get-review-cases ctx original-run-id))
            corrections-after
            (ontology/get-review-corrections ctx original-run-id)]
        (swap! barriers dissoc original-run-id)
        (is barrier-reached?)
        (is case-ready?)
        (is (nil? (::anom/category hold)) (pr-str hold))
        (is (= :blocked (:status original-result)) (pr-str original-result))
        (is original-terminal?)
        (is (some? (::anom/category response))
            (str "blank corrected Source must fail admission: " (pr-str response)))
        (is (= review-before review-after)
            "rejected Source must leave the open Review case unchanged")
        (is (empty? corrections-after)
            "rejected Source must not create an active correction")
        (is (= original-before (ontology/get-evolver-run ctx original-run-id))
            "rejected Source must not rewrite the original run")))))

(deftest inline-content-corrected-source-is-valid-without-a-path
  (testing "nonblank inline content satisfies SourceInput validity when path is blank"
    (h/with-async-test-context [ctx]
      (#'contract/publish-cooperative-review-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            original-run-id (random-uuid)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            barriers (deref #'contract/review-barriers)
            _ (swap! barriers assoc original-run-id
                     {:reached reached :release release})
            original-future
            (future
              (ontology/run-evolution!
               ctx (assoc (#'contract/run-request ontology-id original-run-id)
                          :mandatory-stages #{})))
            barrier-reached? (.await reached 10 TimeUnit/SECONDS)
            case-ready?
            (h/settle-until!
             #(= 1 (count (ontology/get-review-cases ctx original-run-id)))
             :timeout-ms 5000)
            review (first (ontology/get-review-cases ctx original-run-id))
            authorized-ctx
            (assoc ctx :reviewer-id (random-uuid)
                   :ontology-review-authorized? (constantly true))
            hold
            (ontology/request-review-hold!
             authorized-ctx
             {:review-case-id (:review-case-id review)
              :reason "prepare inline-content correction"})
            _ (.countDown release)
            original-result @original-future
            original-terminal?
            (h/settle-until!
             #(= :review-required
                 (:termination-reason
                  (ontology/get-evolver-run ctx original-run-id)))
             :timeout-ms 5000)
            corrected-source
            {:type :text :path "" :content "inline corrected source"}
            response
            (ontology/approve-review-correction!
             authorized-ctx
             {:review-case-id (:review-case-id review)
              :approval-id (random-uuid)
              :corrected-source corrected-source
              :fresh-budget {:limits [{:dimension :model-calls
                                       :amount 4
                                       :enforcement :enforced}]}})
            correction-ready?
            (h/settle-until!
             #(= 1 (count (ontology/get-review-corrections
                            ctx original-run-id)))
             :timeout-ms 5000)
            correction
            (first (ontology/get-review-corrections ctx original-run-id))]
        (swap! barriers dissoc original-run-id)
        (is barrier-reached?)
        (is case-ready?)
        (is (nil? (::anom/category hold)) (pr-str hold))
        (is (= :blocked (:status original-result)) (pr-str original-result))
        (is original-terminal?)
        (is (nil? (::anom/category response))
            (str "inline-content Source must pass correction admission: "
                 (pr-str response)))
        (is correction-ready?
            "accepted inline-content correction must land durable intent")
        (is (= corrected-source (:corrected-source correction)))))))

(deftest approval-replay-recovers-a-correction-whose-run-launch-failed
  (testing "retry resumes the stable corrective run after its durable approval outlives launch"
    (h/with-async-test-context [ctx]
      (let [run-evolution! ontology/run-evolution!
            invocations (atom 0)
            fixture
            (with-redefs
              [ontology/run-evolution!
               (fn [run-ctx params]
                 (if (= 1 (swap! invocations inc))
                   (run-evolution! run-ctx params)
                   {::anom/category ::anom/fault
                    ::anom/message "injected post-approval launch failure"}))]
              (#'contract/start-corrective-fixture!
               ctx 'author-one-wellformed-draft))
            {:keys [original-run-id original-terminal? approval
                    correction-settled? correction authorized-ctx]}
            fixture
            corrective-run-id (:corrective-run correction)
            before-retry
            (ontology/get-evolver-run ctx corrective-run-id)
            retry
            (ontology/approve-review-correction!
             authorized-ctx
             {:review-case-id (:review-case-id correction)
              :approval-id (:approval-id correction)
              :corrected-source (:corrected-source correction)
              :fresh-budget (:fresh-budget correction)})
            recovered?
            (h/settle-until!
             #(some? (ontology/get-evolver-run ctx corrective-run-id))
             :timeout-ms 5000)
            recovered-run
            (ontology/get-evolver-run ctx corrective-run-id)]
        (is original-terminal?)
        (is correction-settled?)
        (is (= 2 @invocations)
            "the fixture reached the corrective launch after running the original")
        (is (= ::anom/fault (::anom/category approval)) (pr-str approval))
        (is (= :active (:status correction)))
        (is (nil? before-retry)
            "the injected launch failure left only the durable correction intent")
        (is (nil? (::anom/category retry)) (pr-str retry))
        (is recovered?
            "replay must create or join the already-owned stable corrective run")
        (is (= corrective-run-id (:run-id recovered-run)))
        (is (= 1 (count (ontology/get-review-corrections
                         ctx original-run-id))))))))

(deftest reopened-review-case-admits-a-new-corrective-approval
  (testing "immutable unsuccessful history does not prevent the reopened case from progressing"
    (h/with-async-test-context [ctx]
      (let [{:keys [original-run-id authorized-ctx correction]}
            (#'contract/start-corrective-fixture!
             ctx 'author-one-incomplete-draft)
            reopened?
            (h/settle-until!
             #(let [review (first (ontology/get-review-cases ctx original-run-id))
                    prior (first (ontology/get-review-corrections
                                  ctx original-run-id))]
                (and (= :open (:status review))
                     (= :unsuccessful (:status prior))))
             :timeout-ms 10000)
            second-approval-id (random-uuid)
            second-approval
            (ontology/approve-review-correction!
             authorized-ctx
             {:review-case-id (:review correction)
              :approval-id second-approval-id
              :corrected-source
              {:type :csv :path "fixtures/ev8-second-correction.csv"}
              :fresh-budget (:fresh-budget correction)})
            projected?
            (h/settle-until!
             #(= 2 (count (ontology/get-review-corrections
                            ctx original-run-id)))
             :timeout-ms 5000)
            corrections (ontology/get-review-corrections ctx original-run-id)]
        (is reopened? "the first unsuccessful correction reopened its owning case")
        (is (nil? (::anom/category second-approval)) (pr-str second-approval))
        (is projected? "the new approval must append a second immutable correction")
        (is (= 2 (count corrections)))
        (is (= #{(:approval-id correction) second-approval-id}
               (set (map :approval-id corrections))))
        (is (= 2 (count (set (map :correction-id corrections)))))
        (is (= 2 (count (set (map :corrective-run corrections)))))))))

(deftest foreign-ontology-terminal-cannot-resolve-an-active-correction
  (testing "a stable corrective run identity is insufficient without exact Ontology ownership"
    (h/with-async-test-context [ctx]
      (let [run-evolution! ontology/run-evolution!
            invocations (atom 0)
            {:keys [original-run-id approval correction]}
            (with-redefs
              [ontology/run-evolution!
               (fn [run-ctx params]
                 (if (= 1 (swap! invocations inc))
                   (run-evolution! run-ctx params)
                   {::anom/category ::anom/fault
                    ::anom/message "injected post-approval launch failure"}))]
              (#'contract/start-corrective-fixture!
               ctx 'author-one-wellformed-draft))
            foreign-ontology-id (create-ontology! ctx)
            foreign-result
            (run-evolution!
             ctx
             (#'contract/run-request
              foreign-ontology-id (:corrective-run correction)))
            foreign-terminal?
            (h/settle-until!
             #(= :terminal
                 (:lifecycle
                  (ontology/get-evolver-run ctx (:corrective-run correction))))
             :timeout-ms 5000)
            stable?
            (h/settle-until!
             #(let [case (first (ontology/get-review-cases ctx original-run-id))
                    current (first (ontology/get-review-corrections
                                    ctx original-run-id))]
                (and (= :correction-in-progress (:status case))
                     (= :active (:status current))))
             :timeout-ms 5000)
            review (first (ontology/get-review-cases ctx original-run-id))
            current-correction
            (first (ontology/get-review-corrections ctx original-run-id))]
        (is (= ::anom/fault (::anom/category approval)) (pr-str approval))
        (is (= :success (:status foreign-result)) (pr-str foreign-result))
        (is foreign-terminal?)
        (is stable?
            (str "foreign Ontology terminal must not resolve the correction: "
                 (pr-str {:review review :correction current-correction})))
        (is (= :correction-in-progress (:status review)))
        (is (= :active (:status current-correction)))))))

(deftest file-backed-zero-draft-recovery-hydrates-the-prior-report
  (testing "the durable recovery cause can re-execute when every ORC value is file-backed"
    (let [objects (atom {})
          store (contract/->MemoryFileStore objects)]
      (h/with-async-test-context
        [ctx {:context {:orc/value-storage
                        {:type :file-store :prefix "ev8-recovery-inspection"}
                        :orc/file-store store}}]
        (reset! @(ev7b-fn 'zero-draft-invocations) 0)
        ((ev7b-fn 'publish-root!) ctx)
        (let [child-sheet ((ev7b-fn 'publish-zero-draft-child!) ctx)
              ontology-id ((ev7b-fn 'create-ontology!) ctx)
              run-id (random-uuid)
              root (ontology/run-evolution!
                    ctx ((ns-resolve
                          'ai.obney.orc.ontology.ev7a-attributed-extraction-contract-test
                          'run-request)
                         ontology-id run-id {}))
              pass-id (:pass-id ((ev7b-fn 'pass-for) ctx run-id))
              selection ((ev7b-fn 'select!) ctx pass-id)
              first-child
              (orc/execute
               ctx child-sheet
               {:source-pass-id pass-id
                :container-key "people"
                :container @(ev7b-fn 'container-descriptor)
                :model-spec {:entity-types
                             [{:type "Person" :kind "entity"
                               :uri-keying-fields ["person-id"]}]}
                :current-evidence @(ev7b-fn 'current-evidence)
                :prior-extraction-report nil}
               :parent-tick-id (:trace-id root))
              trace-id (:trace-id first-child)
              report
              (let [bb (orc/get-tick-blackboard ctx trace-id)]
                (:extraction-report
                 (orc/value-log-resolve-values
                  ctx (:tenant-id ctx) trace-id bb [:extraction-report])))
              cause-ready?
              (h/settle-until!
               #(some (fn [event]
                        (= :ontology/container-extraction-recovery-requested
                           (:event/type event)))
                      (h/read-all-events ctx))
               :timeout-ms 5000)
              recovered?
              (h/settle-until!
               #(= 2 (count (:extraction-attempts
                              ((ev7b-fn 'pass-for) ctx run-id))))
               :timeout-ms 5000)]
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (= :success (:status first-child)) (pr-str first-child))
          (is (seq @objects) "the fixture actually externalized ORC values")
          (is (= 0 (:draft-count report))
              "the full runtime context can hydrate the exact prior report")
          (is cause-ready? "the durable zero-draft recovery cause landed")
          (is recovered?
              "the recovery processor must hydrate file-backed seeds/report and start the second attempt"))))))

(deftest file-backed-evolution-replay-preserves-hydrated-public-outputs
  (testing "start-or-join replay hydrates externalized values through the full runtime context"
    (let [objects (atom {})
          store (contract/->MemoryFileStore objects)]
      (h/with-async-test-context
        [ctx {:context {:orc/value-storage
                        {:type :file-store :prefix "ev8-evolution-replay-inspection"}
                        :orc/file-store store}}]
        (#'contract/publish-malformed-extraction-fixture! ctx)
        (let [ontology-id (create-ontology! ctx)
              run-id (random-uuid)
              request (#'contract/run-request ontology-id run-id)
              first-result (ontology/run-evolution! ctx request)
              replay-result (ontology/run-evolution! ctx request)]
          (is (seq @objects) "the fixture actually externalized ORC values")
          (is (= :success (:status first-result)) (pr-str first-result))
          (is (= (:outputs first-result) (:outputs replay-result))
              (str "the same public run must return the same hydrated outputs on replay: "
                   (pr-str {:first first-result :replay replay-result}))))))))

(deftest file-backed-delegate-hydrates-declared-parent-outputs
  (testing "the canonical evolution delegate seam resolves externalized parent writes"
    (let [objects (atom {})
          store (contract/->MemoryFileStore objects)]
      (h/with-async-test-context
        [ctx {:context {:orc/value-storage
                        {:type :file-store :prefix "ev8-delegate-hydration-inspection"}
                        :orc/file-store store}}]
        (let [target-id
              (orc/build-workflow!
               ctx
               (orc/workflow (str "ev8/file-backed-delegate-target/" (random-uuid))
                 (orc/blackboard {:in :string :out :string})
                 (orc/sequence "target-root"
                   (orc/code "echo"
                     :fn "ai.obney.orc.ontology.ev8-review-adversarial-test/file-backed-delegate-echo"
                     :reads [:in]
                     :writes [:out]))))
              result
              (evolver/delegate-subbehavior!
               ctx {:central-name (str "ev8/file-backed-delegate-parent/" (random-uuid))
                    :target-sheet-id target-id
                    :bb-schema {:in :string :out :string}
                    :reads [:in]
                    :writes [:out]
                    :inputs {"in" "hi"}
                    :timeout-ms 20000})]
          (is (= :success (:status result)) (pr-str result))
          (is (seq @objects) "the fixture actually externalized ORC values")
          (is (= "echo:hi" (get-in result [:outputs :out]))
              (str "the delegate must hydrate its declared output through the full "
                   "runtime context: " (pr-str result))))))))

(deftest file-backed-route-decision-hydrates-the-model-decision
  (testing "the production route seam resolves externalized route and reasoning writes"
    (let [objects (atom {})
          store (contract/->MemoryFileStore objects)]
      (h/with-async-test-context
        [ctx {:context {:orc/value-storage
                        {:type :file-store :prefix "ev8-route-hydration-inspection"}
                        :orc/file-store store}}]
        (let [production-def (evolver/route-node-def {})
              route-sheet-id
              (orc/build-workflow!
               ctx
               (orc/workflow (str "ev8/file-backed-route/" (random-uuid))
                 (orc/blackboard (:blackboard-schema production-def))
                 (orc/sequence "route-root"
                   (orc/code "route"
                     :fn "ai.obney.orc.ontology.ev8-review-adversarial-test/file-backed-route-decision"
                     :reads []
                     :writes [:reasoning :route]))))
              result
              (evolver/route-decision!
               ctx {:route-sheet-id route-sheet-id
                    :failing-cq "Which entity is absent?"
                    :graph-health {:total 1
                                   :passed 0
                                   :failed 1
                                   :unknown 0
                                   :pass-rate 0.0
                                   :unknown-rate 0.0}})]
          (is (= :success (:status result)) (pr-str result))
          (is (seq @objects) "the route writes were actually externalized")
          (is (= :extract (:route result)) (pr-str result))
          (is (= "the graph is missing an entity present in the source"
                 (:reasoning result))
              (pr-str result)))))))

(deftest file-backed-extract-orchestrator-hydrates-per-container-child-writes
  (testing "the production Extract orchestrator resolves file-backed child outputs"
    (let [objects (atom {})
          store (contract/->MemoryFileStore objects)]
      (h/with-async-test-context
        [ctx {:context {:orc/value-storage
                        {:type :file-store :prefix "ev8-extract-hydration-inspection"}
                        :orc/file-store store}}]
        (let [child-id
              (orc/build-workflow!
               ctx
               (orc/workflow (str "ev8/file-backed-extract-child/" (random-uuid))
                 (orc/blackboard
                  {:model-spec [:map {:closed false}
                                [:entity-types
                                 [:vector [:map {:closed false}
                                           [:type :string]]]]]
                   :source [:map {:closed false}
                            [:type :keyword]
                            [:path :string]]
                   :container extract/container-schema
                   :max-windows [:maybe :int]
                   :concept-drafts extract/concept-drafts-schema
                   :relationship-drafts extract/relationship-drafts-schema
                   :extraction-report extract/extraction-report-schema})
                 (orc/sequence "child-root"
                   (orc/code "return-drafts"
                     :fn "ai.obney.orc.ontology.ev8-review-adversarial-test/file-backed-extract-child"
                     :reads []
                     :writes [:concept-drafts :relationship-drafts
                              :extraction-report]))))
              result
              (with-redefs [extract/extract-per-container-sheet-id-for
                            (constantly child-id)]
                (extract/orchestrate-extract-containers
                 (assoc ctx
                        :tick-id (random-uuid)
                        :inputs
                        {:source {:type :text :path "unused"}
                         :model-spec {:entity-types
                                      [{:type "Person"
                                        :kind "entity"
                                        :uri-keying-fields ["person-id"]}]}
                         :selected-containers [{:name "people"}]})))]
          (is (seq @objects) "the child outputs were actually externalized")
          (is (= ["urn:ev8:file-backed:1"]
                 (mapv :uri (:concept-drafts result)))
              (str "the orchestrator must hydrate the child tick's declared writes: "
                   (pr-str result))))))))
