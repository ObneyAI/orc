(ns ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test
  "REAL composed-root provenance regression for EV-9P5.

   The root, not the caller, executes the Model-author, Model-acceptance, and
   Extract roles through published delegates. Role identities are recovered
   from the root's immutable published topology. Public reconciliation code
   nodes use the child trace identities transported back through delegate
   writes, preserving the same source references the event log records."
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
            [ai.obney.orc.orc-service.test-helpers :as h])
  (:import (java.util UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(defonce ^:private controls (atom {}))

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defn derive-question-role [{:keys [tick-id] :as ctx}]
  (assoc (p5/derive-question-with-profiles ctx)
         :question-derivation-trace-id tick-id))

(defn reconcile-question-node [{:keys [inputs] :as ctx}]
  (let [result
        (ontology/reconcile-derived-competency-questions!
         ctx {:command/id (stable-uuid [(:evolution-run-id inputs) :derive])
              :run-id (:evolution-run-id inputs)
              :execution-trace-id (:question-derivation-trace-id inputs)})
        question (first (ontology/get-evolution-competency-questions
                         ctx (:evolution-run-id inputs)))]
    (when (::anom/category result)
      (throw (ex-info "Question reconciliation failed" result)))
    {:question-text (:question question)}))

(defn prepare-pass-node [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        ready? (h/settle-until!
                #(seq (ontology/get-source-passes ctx run-id))
                :timeout-ms 5000)
        pass (first (ontology/get-source-passes ctx run-id))
        selected p5/selected-container
        result
        (when ready?
          (ontology/record-container-selection!
           ctx {:command/id (stable-uuid [run-id :selection])
                :pass-id (:pass-id pass)
                :selected-containers [selected]}))]
    (when-not (and ready? (nil? (::anom/category result)))
      (throw (ex-info "Source-pass selection failed"
                      {:ready? ready? :result result})))
    {:source-pass-id (:pass-id pass)
     :source (:source pass)
     :container-key (:name selected)
     :fixture-key :first-alpha-1}))

(defn model-author-role [{:keys [tick-id inputs] :as ctx}]
  (assoc (p4/author-model-output
          (assoc ctx :inputs (assoc inputs :fixture-key :first)))
         :authored-execution-trace-id tick-id))

(defn model-acceptance-role [{:keys [tick-id] :as ctx}]
  (assoc (p4/accept-and-record-model-output ctx)
         :acceptance-execution-trace-id tick-id))

(defn reconcile-model-node [{:keys [inputs] :as ctx}]
  (let [result
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (stable-uuid [(:evolution-run-id inputs) :model])
              :pass-id (:source-pass-id inputs)
              :authored-execution-trace-id
              (:authored-execution-trace-id inputs)
              :acceptance-execution-trace-id
              (:acceptance-execution-trace-id inputs)})]
    (when (::anom/category result)
      (throw (ex-info "Model reconciliation failed" result)))
    {:model-reconciled true}))

(defn extract-role [{:keys [tick-id inputs] :as ctx}]
  (let [{:keys [extraction-started extraction-release incomplete?]}
        (get @controls (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch extraction-started)
    (when incomplete?
      (.await ^CountDownLatch extraction-release 30 TimeUnit/SECONDS))
    (assoc (p4/author-extraction ctx)
           :extraction-execution-trace-id tick-id)))

(defn settle-extract-node [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (stable-uuid [run-id :attempt])
              :pass-id (:source-pass-id inputs)
              :container-key (:container-key inputs)
              :execution-trace-id (:extraction-execution-trace-id inputs)})
        attempt
        (first (filter #(= (:extraction-execution-trace-id inputs)
                           (:execution-trace-id %))
                       (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id)))))
        drafts-result
        (when attempt
          (ontology/reconcile-attributed-concept-drafts!
           ctx {:command/id (stable-uuid [run-id :drafts])
                :attempt-id (:attempt-id attempt)}))
        stage-result
        (cp/process-command
         (assoc ctx :ontology/public-api? true
                :command {:command/name :ontology/record-evolution-stage
                          :command/id (stable-uuid [run-id :extraction-stage])
                          :command/timestamp (time/now)
                          :run-id run-id :stage :extraction}))
        stage-landed?
        (some #(and (= :ontology/evolution-stage-completed (:event/type %))
                    (= run-id (:run-id %))
                    (= :extraction (:stage %)))
              (h/read-all-events ctx))]
    (when-not (and (nil? (::anom/category attempt-result))
                   attempt
                   (nil? (::anom/category drafts-result))
                   (or (nil? (::anom/category stage-result)) stage-landed?))
      (throw (ex-info "Extraction settlement failed"
                      {:attempt attempt-result :drafts drafts-result
                       :stage stage-result :stage-landed? stage-landed?})))
    (.countDown ^CountDownLatch
                (:settlement-completed (get @controls run-id)))
    {:extract-settled true}))

(defn evaluation-role [{:keys [tick-id inputs] :as ctx}]
  (let [{:keys [extraction-started settlement-completed incomplete?]}
        (get @controls (:evolution-run-id inputs))]
    (.await ^CountDownLatch
            (if incomplete? extraction-started settlement-completed)
            30 TimeUnit/SECONDS)
    (assoc (p5/evaluate-question ctx)
           :evaluation-execution-trace-id tick-id)))

(defn hold-root-node [{:keys [inputs]}]
  (let [{:keys [root-entered root-release]}
        (get @controls (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch root-entered)
    (.await ^CountDownLatch root-release 30 TimeUnit/SECONDS)
    {:root-released true}))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description))
  sheet-id)

(defn- code-sheet! [ctx name function-name blackboard reads writes]
  (publish!
   ctx
   (orc/build-workflow!
    ctx (orc/workflow name
          (orc/blackboard blackboard)
          (orc/code name :fn function-name :reads reads :writes writes)))
   name))

(defn- publish-composed-root! [ctx seed]
  (let [derive
        (code-sheet!
         ctx (str "ev9p5/composed/derive/" seed)
         "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/derive-question-role"
         {:evolution-run-id :uuid :sources [:vector schemas/registered-source]
          :profiles p5/canonical-source-profiles-schema
          :competency-questions [:vector :string] :rationale [:vector :string]
          :question-derivation-trace-id :uuid}
         [:evolution-run-id :sources]
         [:profiles :competency-questions :rationale
          :question-derivation-trace-id])
        author
        (code-sheet!
         ctx (str "ev9p5/composed/model-author/" seed)
         "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/model-author-role"
         {:source-pass-id :uuid :fixture-key :keyword :reasoning :string
          :model-spec model/model-spec-contract-schema
          :candidate-axioms model/candidate-axioms-schema
          :authored-execution-trace-id :uuid}
         [:source-pass-id :fixture-key]
         [:source-pass-id :reasoning :model-spec :candidate-axioms
          :authored-execution-trace-id])
        acceptance
        (code-sheet!
         ctx (str "ev9p5/composed/model-acceptance/" seed)
         "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/model-acceptance-role"
         {:source-pass-id :uuid :authored-execution-trace-id :uuid
          :ontology-id :uuid :source schemas/registered-source
          :model-spec model/model-spec-contract-schema
          :model-spec-revision-id :uuid :carry-forward-reconciled? :boolean
          :carry-forward-status :keyword :acceptance-execution-trace-id :uuid}
         [:source-pass-id :authored-execution-trace-id :ontology-id :source :model-spec]
         [:source-pass-id :authored-execution-trace-id :model-spec
          :model-spec-revision-id :carry-forward-reconciled?
          :carry-forward-status :acceptance-execution-trace-id])
        extraction
        (code-sheet!
         ctx (str "ev9p5/composed/extract/" seed)
         "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/extract-role"
         {:evolution-run-id :uuid :source-pass-id :uuid :container-key :string
          :fixture-key :keyword :model-spec-revision-id :uuid
          :model-spec model/model-spec-contract-schema
          :concept-drafts extract/concept-drafts-schema
          :relationship-drafts extract/relationship-drafts-schema
          :extraction-execution-trace-id :uuid}
         [:evolution-run-id :source-pass-id :container-key :fixture-key
          :model-spec-revision-id :model-spec]
         [:source-pass-id :container-key :model-spec-revision-id :model-spec
          :concept-drafts :relationship-drafts :extraction-execution-trace-id])
        evaluation
        (code-sheet!
         ctx (str "ev9p5/composed/evaluate/" seed)
         "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/evaluation-role"
         {:evolution-run-id :uuid :ontology-id :uuid :question-text :string
          :cq-verdict [:vector [:map {:closed false}
                               [:cq-index :int] [:cq-text :string]
                               [:verdict [:enum :pass :fail :unknown]]]]
          :evaluation-execution-trace-id :uuid}
         [:evolution-run-id :ontology-id :question-text]
         [:ontology-id :cq-verdict :evaluation-execution-trace-id])
        root
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid :ontology-id :uuid :goal :string
             :sources [:vector schemas/registered-source]
             :budget [:map [:limits [:vector [:map
                                              [:dimension :keyword]
                                              [:amount :int]
                                              [:enforcement :keyword]]]]]
             :retrieval-profile
             [:map [:name :string]
              [:signals [:vector [:map [:signal :keyword]
                                       [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :max-container-extraction-attempts :int
             :profiles p5/canonical-source-profiles-schema
             :competency-questions [:vector :string] :rationale [:vector :string]
             :question-derivation-trace-id :uuid :question-text :string
             :source-pass-id :uuid :source schemas/registered-source
             :container-key :string :fixture-key :keyword :reasoning :string
             :model-spec model/model-spec-contract-schema
             :candidate-axioms model/candidate-axioms-schema
             :authored-execution-trace-id :uuid
             :model-spec-revision-id :uuid :carry-forward-reconciled? :boolean
             :carry-forward-status :keyword :acceptance-execution-trace-id :uuid
             :model-reconciled :boolean
             :concept-drafts extract/concept-drafts-schema
             :relationship-drafts extract/relationship-drafts-schema
             :extraction-execution-trace-id :uuid :extract-settled :boolean
             :cq-verdict [:vector [:map {:closed false}
                                  [:cq-index :int] [:cq-text :string]
                                  [:verdict [:enum :pass :fail :unknown]]]]
             :evaluation-execution-trace-id :uuid :root-released :boolean})
           (orc/sequence "composed provenance root"
             (orc/delegate "derive-question-role" :target-sheet-id derive
               :reads [:evolution-run-id :sources]
               :writes [:profiles :competency-questions :rationale
                        :question-derivation-trace-id])
             (orc/code "reconcile-question"
               :fn "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/reconcile-question-node"
               :reads [:evolution-run-id :question-derivation-trace-id]
               :writes [:question-text])
             (orc/code "prepare-source-pass"
               :fn "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/prepare-pass-node"
               :reads [:evolution-run-id]
               :writes [:source-pass-id :source :container-key :fixture-key])
             (orc/delegate "model-author-role" :target-sheet-id author
               :reads [:source-pass-id :fixture-key]
               :writes [:source-pass-id :reasoning :model-spec :candidate-axioms
                        :authored-execution-trace-id])
             (orc/delegate "model-acceptance-role" :target-sheet-id acceptance
               :reads [:source-pass-id :authored-execution-trace-id
                       :ontology-id :source :model-spec]
               :writes [:source-pass-id :authored-execution-trace-id :model-spec
                        :model-spec-revision-id :carry-forward-reconciled?
                        :carry-forward-status :acceptance-execution-trace-id])
             (orc/code "reconcile-model"
               :fn "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/reconcile-model-node"
               :reads [:evolution-run-id :source-pass-id
                       :authored-execution-trace-id :acceptance-execution-trace-id]
               :writes [:model-reconciled])
             (orc/parallel "extract against evaluation cutoff"
               {:success-policy :all :failure-policy :any}
               (orc/sequence "extract and settle"
                 (orc/delegate "extract-role" :target-sheet-id extraction
                   :reads [:evolution-run-id :source-pass-id :container-key
                           :fixture-key :model-spec-revision-id :model-spec]
                   :writes [:source-pass-id :container-key
                            :model-spec-revision-id :model-spec :concept-drafts
                            :relationship-drafts :extraction-execution-trace-id])
                 (orc/code "settle-extract"
                   :fn "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/settle-extract-node"
                   :reads [:evolution-run-id :source-pass-id :container-key
                           :extraction-execution-trace-id]
                   :writes [:extract-settled]))
               (orc/delegate "evaluation-role" :target-sheet-id evaluation
                 :reads [:evolution-run-id :ontology-id :question-text]
                 :writes [:ontology-id :cq-verdict :evaluation-execution-trace-id]))
             (orc/code "hold-root"
               :fn "ai.obney.orc.ontology.ev9p5-composed-settlement-provenance-regression-test/hold-root-node"
               :reads [:evolution-run-id] :writes [:root-released]))))]
    (publish! ctx root (str "EV-9P5 composed provenance " seed))
    root))

(defn- topology-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- published-role-ids [ctx root-id]
  (let [version-number (:published-version (orc/get-sheet ctx root-id))
        snapshot-root (get-in (orc/get-version ctx root-id version-number)
                              [:snapshot :nodes])]
    (into {}
          (keep #(when (= :delegate (:type %))
                   [(:name %) (:target-sheet-id %)]))
          (topology-nodes snapshot-root))))

(defn- tick-start [events root-trace role-id]
  (first (filter #(and (= :sheet/tree-tick-started (:event/type %))
                       (= root-trace (:parent-tick-id %))
                       (= role-id (:sheet-id %))
                       (:execution-snapshot %))
                 events)))

(defn- terminal [events trace-id]
  (first (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                       (= trace-id (:tick-id %)))
                 events)))

(defn- result-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types p5/result-types
                  :tags #{[:evolution-run run-id]}})))

(defn- event-value-id [event]
  (or (:value-id event) (:event/id event)))

(defn- source-event [events source]
  (first (filter #(and (= (:tick-id source) (:tick-id %))
                       (= (:event-id source) (event-value-id %)))
                 events)))

(defn- assert-seed-source! [ctx events started key expected-source-tick]
  (let [source (get (:seed-sources started) key)
        event (source-event events source)]
    (is (= expected-source-tick (:tick-id source)) (str key))
    (is (= key (:key event)) (str key))
    (is (= (:event-id source) (event-value-id event)) (str key))
    (is (= (:value event)
           (orc/value-log-resolve-source ctx (:tenant-id ctx) source))
        (str key))))

(defn- scenario! [ctx seed incomplete?]
  (let [root-id (publish-composed-root! ctx seed)
        role-ids (published-role-ids ctx root-id)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (stable-uuid [seed :ontology])
               :name (str "EV-9P5 composed " seed) :scope :custom}))
        run-id (stable-uuid [seed :run])
        control {:incomplete? incomplete?
                 :extraction-started (CountDownLatch. 1)
                 :settlement-completed (CountDownLatch. 1)
                 :extraction-release (CountDownLatch. 1)
                 :root-entered (CountDownLatch. 1)
                 :root-release (CountDownLatch. 1)}
        _ (swap! controls assoc run-id control)
        running
        (future
          (ontology/run-evolution!
           ctx {:command/id run-id :ontology-id ontology-id
                :goal "Prove composed settlement provenance"
                :sources [p5/source] :budget p5/budget
                :retrieval-profile p5/retrieval-profile
                :mandatory-stages p5/mandatory-stages
                :max-container-extraction-attempts 3}))
        linked? (h/settle-until!
                 #(uuid? (:execution-trace-id
                           (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000)
        root-trace (:execution-trace-id (ontology/get-evolver-run ctx run-id))
        evaluation-ready?
        (h/settle-until!
         #(let [events (h/read-all-events ctx)
                started (tick-start events root-trace
                                    (get role-ids "evaluation-role"))]
            (and started (terminal events (:tick-id started))))
         :timeout-ms 15000)]
    {:seed seed :root-id root-id :role-ids role-ids
     :ontology-id ontology-id :run-id run-id :control control
     :running running :root-trace root-trace
     :linked? linked? :evaluation-ready? evaluation-ready?}))

(defn- cleanup! [{:keys [run-id running control]}]
  (.countDown ^CountDownLatch (:extraction-release control))
  (.countDown ^CountDownLatch (:root-release control))
  (when running (deref running 15000 ::run-timeout))
  (swap! controls dissoc run-id))

(deftest composed-root-provenance-governs-complete-and-incomplete-cutoffs
  (h/with-async-test-context [ctx]
    (doseq [[seed incomplete?] [["composed-complete" false]
                                ["composed-incomplete" true]]]
      (testing (if incomplete?
                 "a selected nonterminal composed child blocks before policy"
                 "the fully settled composed root freezes its frontier")
        (let [scenario (scenario! ctx seed incomplete?)]
          (try
            (let [{:keys [run-id root-trace role-ids]} scenario
                  events (h/read-all-events ctx)
                  expected-role-names
                  #{"derive-question-role" "model-author-role"
                    "model-acceptance-role" "extract-role" "evaluation-role"}
                  starts (into {}
                               (map (fn [[name role-id]]
                                      [name (tick-start events root-trace role-id)]))
                               role-ids)
                  author-start (get starts "model-author-role")
                  acceptance-start (get starts "model-acceptance-role")
                  extract-start (get starts "extract-role")
                  evaluation-start (get starts "evaluation-role")
                  expected-terminal-roles
                  (cond-> expected-role-names incomplete? (disj "extract-role"))
                  terminal-role-names
                  (into #{}
                        (keep (fn [[name started]]
                                (when (= :success
                                         (:root-status
                                          (terminal events (:tick-id started))))
                                  name)))
                        starts)
                  pass (first (ontology/get-source-passes ctx run-id))
                  model-output (first (ontology/get-attributed-model-outputs ctx run-id))
                  question (first (ontology/get-evolution-competency-questions ctx run-id))
                  armed ((or (ns-resolve
                              'ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
                              'arm-policy!)
                             (throw (ex-info "P5 policy fixture unavailable" {})))
                         {:run-id run-id :pass pass :model-output model-output
                          :selected-container-descriptors [p5/selected-container]
                          :fixtures {:behavior (:root-id scenario)}})
                  params {:command/id (stable-uuid [run-id :evaluation])
                          :run-id run-id :question-id (:question-id question)
                          :execution-trace-id (:tick-id evaluation-start)}
                  result
                  (ontology/reconcile-competency-question-evaluation!
                   (assoc ctx :ontology/competency-question-producer-catalog-fn
                          p5/catalog-policy)
                   params)
                  facts (result-events ctx run-id)]
              (is (:linked? scenario))
              (is (:evaluation-ready? scenario))
              (is (= expected-role-names (set (keys role-ids)))
                  "role IDs come only from the published root topology")
              (is (= expected-role-names (set (keys starts))))
              (is (every? some? (vals starts)))
              (is (every? #(= root-trace (:parent-tick-id %)) (vals starts)))
              (is (= expected-terminal-roles terminal-role-names)
                  "every and only the cutoff-terminal role traces reconcile")
              (is (= (:pass-id pass) (:pass model-output)))
              (is (uuid? (:model-spec-revision model-output)))
              (is (= :success (:root-status (terminal events (:tick-id author-start)))))
              (is (= :success (:root-status (terminal events (:tick-id acceptance-start)))))
              (is (= :success (:root-status (terminal events (:tick-id evaluation-start)))))

              (assert-seed-source! ctx events author-start :source-pass-id
                                   root-trace)
              (assert-seed-source! ctx events acceptance-start :model-spec
                                   (:tick-id author-start))
              (assert-seed-source! ctx events acceptance-start
                                   :authored-execution-trace-id
                                   (:tick-id author-start))
              (assert-seed-source! ctx events extract-start
                                   :model-spec-revision-id
                                   (:tick-id acceptance-start))
              (assert-seed-source! ctx events extract-start :model-spec
                                   (:tick-id acceptance-start))
              (assert-seed-source! ctx events evaluation-start :question-text
                                   root-trace)
              (is (= (:model-spec-revision model-output)
                     (orc/value-log-resolve-source
                      ctx (:tenant-id ctx)
                      (get (:seed-sources extract-start)
                           :model-spec-revision-id))))

              (if incomplete?
                (do
                  (is (nil? (terminal events (:tick-id extract-start)))
                      "the selected Extract child is genuinely nonterminal at cutoff")
                  (is (empty? (:extraction-attempts pass)))
                  (is (= ::anom/conflict (::anom/category result))
                      (pr-str (select-keys result [::anom/category
                                                   ::anom/message])))
                  (is (zero? @(get-in armed [:policy :calls])))
                  (is (zero? (count facts))))
                (do
                  (is (= :success
                         (:root-status (terminal events (:tick-id extract-start)))))
                  (is (= 1 (count (:extraction-attempts pass))))
                  (is (= (:tick-id extract-start)
                         (:execution-trace-id
                          (first (:extraction-attempts pass)))))
                  (is (= :succeeded
                         (:outcome (first (:extraction-attempts pass)))))
                  (is (nil? (::anom/category result)) (pr-str result))
                  (is (= #{:run-id :question-id :evaluation-id
                           :producer-input-frontier :producer-catalog}
                         (set (keys result))))
                  (is (= 1 @(get-in armed [:policy :calls])))
                  (is (= 7 (count facts)))))
              (when incomplete?
                (.countDown ^CountDownLatch
                            (get-in scenario [:control :extraction-release]))))
            (finally
              (cleanup! scenario))))))))
