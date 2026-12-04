(ns ai.obney.orc.ontology.ev9p5-post-cutoff-attempt-regression-test
  "EV-9P5 RED for unbounded settlement attempts crossing the evaluation cutoff.

   Generated tests are contract: do not weaken them to make implementation
   pass. A selected Container needs a successful Extract attempt inside the
   frozen coordinate; a later success cannot settle the earlier absence."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(defonce ^:private root-controls (atom {}))

(def ^:private protected-ns
  'ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test)

(def ^:private coordinate-types
  #{:ontology/evolution-source-pass-created
    :ontology/container-selection-recorded
    :ontology/container-extraction-attempt-recorded
    :ontology/evolution-stage-completed
    :ontology/evolution-stage-failed
    :ontology/optional-stage-degraded
    :ontology/source-refused
    :ontology/source-pass-systemic-malformation-failed
    :ontology/execution-failure-recorded
    :ontology/concept-draft-recorded
    :ontology/draft-quarantined
    :ontology/accepted-draft-contribution-recorded
    :ontology/attributed-relationship-draft-recorded
    :ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded
    :ontology/producer-input-intake-failure-recorded
    :ontology/producer-input-intake-recovery-recorded
    :ontology/evolution-run-terminal})

(def ^:private topology-types
  #{:sheet/tree-tick-started
    :sheet/execution-value-written
    :sheet/tree-tick-completed})

(def ^:private initial-snapshot-types
  (into coordinate-types topology-types))

(def ^:private result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defn- namespace-fn [namespace name]
  (or (some-> (ns-resolve namespace name) var-get)
      (throw (ex-info "Missing EV-9P5 test helper"
                      {:namespace namespace :name name}))))

(defn- call-protected [name & args]
  (apply (namespace-fn protected-ns name) args))

(defn derive-question-role [{:keys [tick-id] :as ctx}]
  (assoc (p5/derive-question-with-profiles ctx)
         :question-derivation-trace-id tick-id))

(defn reconcile-question-node [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        result
        (ontology/reconcile-derived-competency-questions!
         ctx {:command/id (stable-uuid [run-id :derive])
              :run-id run-id
              :execution-trace-id (:question-derivation-trace-id inputs)})
        question (first (ontology/get-evolution-competency-questions ctx run-id))]
    (when (::anom/category result)
      (throw (ex-info "Question reconciliation failed" result)))
    {:question-text (:question question)}))

(defn prepare-pass-node [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        ready? (h/settle-until!
                #(seq (ontology/get-source-passes ctx run-id))
                :timeout-ms 5000)
        pass (first (ontology/get-source-passes ctx run-id))
        result
        (when ready?
          (ontology/record-container-selection!
           ctx {:command/id (stable-uuid [run-id :selection])
                :pass-id (:pass-id pass)
                :selected-containers [p5/selected-container]}))]
    (when-not (and ready? (nil? (::anom/category result)))
      (throw (ex-info "Source-pass selection failed"
                      {:ready? ready? :result result})))
    {:source-pass-id (:pass-id pass)
     :source (:source pass)
     :container-key (:name p5/selected-container)
     :fixture-key :first-alpha-1}))

(defn model-author-role [{:keys [tick-id inputs] :as ctx}]
  (assoc (p4/author-model-output
          (assoc ctx :inputs (assoc inputs :fixture-key :first)))
         :authored-execution-trace-id tick-id))

(defn model-acceptance-role [{:keys [tick-id] :as ctx}]
  (assoc (p4/accept-and-record-model-output ctx)
         :acceptance-execution-trace-id tick-id))

(defn reconcile-model-node [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        result
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (stable-uuid [run-id :model])
              :pass-id (:source-pass-id inputs)
              :authored-execution-trace-id
              (:authored-execution-trace-id inputs)
              :acceptance-execution-trace-id
              (:acceptance-execution-trace-id inputs)})]
    (when (::anom/category result)
      (throw (ex-info "Model reconciliation failed" result)))
    {:model-reconciled true}))

(defn evaluation-before-extraction [{:keys [tick-id] :as ctx}]
  (assoc (p5/evaluate-question ctx)
         :evaluation-execution-trace-id tick-id))

(defn extract-after-evaluation [{:keys [tick-id] :as ctx}]
  (assoc (p4/author-extraction ctx)
         :extraction-execution-trace-id tick-id))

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
      (throw (ex-info "Post-cutoff extraction settlement failed"
                      {:attempt attempt-result :drafts drafts-result
                       :stage stage-result})))
    {:extract-settled true}))

(defn hold-running-root [{:keys [inputs]}]
  (let [{:keys [entered release]}
        (get @root-controls (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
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

(defn- publish-post-cutoff-root! [ctx seed]
  (let [ns-prefix
        "ai.obney.orc.ontology.ev9p5-post-cutoff-attempt-regression-test/"
        derive
        (code-sheet!
         ctx (str "ev9p5/post-cutoff/derive/" seed)
         (str ns-prefix "derive-question-role")
         {:evolution-run-id :uuid :sources [:vector schemas/registered-source]
          :profiles p5/canonical-source-profiles-schema
          :competency-questions [:vector :string] :rationale [:vector :string]
          :question-derivation-trace-id :uuid}
         [:evolution-run-id :sources]
         [:profiles :competency-questions :rationale
          :question-derivation-trace-id])
        author
        (code-sheet!
         ctx (str "ev9p5/post-cutoff/model-author/" seed)
         (str ns-prefix "model-author-role")
         {:source-pass-id :uuid :fixture-key :keyword :reasoning :string
          :model-spec model/model-spec-contract-schema
          :candidate-axioms model/candidate-axioms-schema
          :authored-execution-trace-id :uuid}
         [:source-pass-id :fixture-key]
         [:source-pass-id :reasoning :model-spec :candidate-axioms
          :authored-execution-trace-id])
        acceptance
        (code-sheet!
         ctx (str "ev9p5/post-cutoff/model-acceptance/" seed)
         (str ns-prefix "model-acceptance-role")
         {:source-pass-id :uuid :authored-execution-trace-id :uuid
          :ontology-id :uuid :source schemas/registered-source
          :model-spec model/model-spec-contract-schema
          :model-spec-revision-id :uuid :carry-forward-reconciled? :boolean
          :carry-forward-status :keyword :acceptance-execution-trace-id :uuid}
         [:source-pass-id :authored-execution-trace-id :ontology-id :source
          :model-spec]
         [:source-pass-id :authored-execution-trace-id :model-spec
          :model-spec-revision-id :carry-forward-reconciled?
          :carry-forward-status :acceptance-execution-trace-id])
        extraction
        (code-sheet!
         ctx (str "ev9p5/post-cutoff/extract/" seed)
         (str ns-prefix "extract-after-evaluation")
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
         ctx (str "ev9p5/post-cutoff/evaluate/" seed)
         (str ns-prefix "evaluation-before-extraction")
         {:ontology-id :uuid :question-text :string
          :cq-verdict [:vector [:map {:closed false}
                               [:cq-index :int] [:cq-text :string]
                               [:verdict [:enum :pass :fail :unknown]]]]
          :evaluation-execution-trace-id :uuid}
         [:ontology-id :question-text]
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
             :cq-verdict [:vector [:map {:closed false}
                                  [:cq-index :int] [:cq-text :string]
                                  [:verdict [:enum :pass :fail :unknown]]]]
             :evaluation-execution-trace-id :uuid
             :concept-drafts extract/concept-drafts-schema
             :relationship-drafts extract/relationship-drafts-schema
             :extraction-execution-trace-id :uuid :extract-settled :boolean
             :root-released :boolean})
           (orc/sequence "evaluate cutoff before Extract settlement"
             (orc/delegate "derive-question-role" :target-sheet-id derive
               :reads [:evolution-run-id :sources]
               :writes [:profiles :competency-questions :rationale
                        :question-derivation-trace-id])
             (orc/code "reconcile-question"
               :fn (str ns-prefix "reconcile-question-node")
               :reads [:evolution-run-id :question-derivation-trace-id]
               :writes [:question-text])
             (orc/code "prepare-source-pass"
               :fn (str ns-prefix "prepare-pass-node")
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
               :fn (str ns-prefix "reconcile-model-node")
               :reads [:evolution-run-id :source-pass-id
                       :authored-execution-trace-id
                       :acceptance-execution-trace-id]
               :writes [:model-reconciled])
             (orc/delegate "evaluation-role" :target-sheet-id evaluation
               :reads [:ontology-id :question-text]
               :writes [:ontology-id :cq-verdict :evaluation-execution-trace-id])
             (orc/delegate "extract-role" :target-sheet-id extraction
               :reads [:evolution-run-id :source-pass-id :container-key
                       :fixture-key :model-spec-revision-id :model-spec]
               :writes [:source-pass-id :container-key :model-spec-revision-id
                        :model-spec :concept-drafts :relationship-drafts
                        :extraction-execution-trace-id])
             (orc/code "settle-post-cutoff-extract"
               :fn (str ns-prefix "settle-extract-node")
               :reads [:evolution-run-id :source-pass-id :container-key
                       :extraction-execution-trace-id]
               :writes [:extract-settled])
             (orc/code "hold-running-root"
               :fn (str ns-prefix "hold-running-root")
               :reads [:evolution-run-id] :writes [:root-released]))))]
    {:root (publish! ctx root (str "EV-9P5 post-cutoff attempt " seed))
     :derive derive :author author :acceptance acceptance
     :extraction extraction :evaluation evaluation}))

(defn- topology-nodes [node]
  (tree-seq #(seq (:children %)) :children node))

(defn- published-role-ids [ctx root-id]
  (let [sheet (orc/get-sheet ctx root-id)
        snapshot (:snapshot
                  (orc/get-version ctx root-id (:published-version sheet)))]
    (into {}
          (keep #(when (= :delegate (:type %))
                   [(:name %) (:target-sheet-id %)]))
          (topology-nodes (:nodes snapshot)))))

(defn- tick-start [events root-trace sheet-id]
  (first (filter #(and (= :sheet/tree-tick-started (:event/type %))
                       (= root-trace (:parent-tick-id %))
                       (= sheet-id (:sheet-id %)))
                 events)))

(defn- terminal [events trace-id]
  (first (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                       (= trace-id (:tick-id %)))
                 events)))

(defn- before? [earlier-id later-id]
  (neg? (compare earlier-id later-id)))

(defn- run-events [events run-id]
  (filterv #(= run-id (or (:run-id %) (:run %))) events))

(defn- result-events [events run-id]
  (filterv #(and (contains? result-types (:event/type %))
                 (= run-id (or (:run-id %) (:run %))))
           events))

(defn- scenario! [ctx seed]
  (let [fixtures (publish-post-cutoff-root! ctx seed)
        role-ids (published-role-ids ctx (:root fixtures))
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (stable-uuid [seed :ontology])
               :name (str "EV-9P5 post-cutoff " seed) :scope :custom}))
        run-id (stable-uuid [seed :run])
        entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! root-controls assoc run-id {:entered entered :release release})
        running
        (future
          (ontology/run-evolution!
           ctx {:command/id run-id :ontology-id ontology-id
                :goal "Reject a post-cutoff Extract success"
                :sources [p5/source] :budget p5/budget
                :retrieval-profile p5/retrieval-profile
                :mandatory-stages p5/mandatory-stages
                :max-container-extraction-attempts 3}))
        reached? (.await entered 20 TimeUnit/SECONDS)
        run (ontology/get-evolver-run ctx run-id)]
    {:fixtures fixtures :role-ids role-ids :ontology-id ontology-id
     :run-id run-id :run run :root-trace (:execution-trace-id run)
     :reached? reached? :running running :release release}))

(defn- cleanup! [{:keys [run-id running release]}]
  (.countDown ^CountDownLatch release)
  (when running (deref running 15000 ::run-timeout))
  (swap! root-controls dissoc run-id)
  (when-let [policy-controls
             (some-> (ns-resolve protected-ns 'policy-controls) var-get)]
    (swap! policy-controls dissoc run-id)))

(deftest a-post-cutoff-success-cannot-settle-a-pre-cutoff-selected-container
  (testing "bounded selection with zero attempts is not repaired by later success"
    (is (= 18 (count coordinate-types)))
    (is (= 3 (count topology-types)))
    (is (= 21 (count initial-snapshot-types)))
    (is (= (into coordinate-types topology-types) initial-snapshot-types))
    (h/with-async-test-context [ctx]
      (let [scenario (scenario! ctx "post-cutoff-attempt")]
        (try
          (let [{:keys [run-id root-trace role-ids fixtures]} scenario
                before (vec (h/read-all-events ctx))
                starts
                (into {}
                      (map (fn [[role sheet-id]]
                             [role (tick-start before root-trace sheet-id)]))
                      role-ids)
                evaluation-start (get starts "evaluation-role")
                extraction-start (get starts "extract-role")
                evaluation-terminal
                (terminal before (:tick-id evaluation-start))
                extraction-terminal
                (terminal before (:tick-id extraction-start))
                cutoff-id (:event/id evaluation-terminal)
                pass (first (ontology/get-source-passes ctx run-id))
                question
                (first (ontology/get-evolution-competency-questions ctx run-id))
                model-output
                (first (ontology/get-attributed-model-outputs ctx run-id))
                owned-events (run-events before run-id)
                selections
                (filterv #(= :ontology/container-selection-recorded
                             (:event/type %)) owned-events)
                attempts
                (filterv #(= :ontology/container-extraction-attempt-recorded
                             (:event/type %)) owned-events)
                bounded-attempts
                (filterv #(not (pos? (compare (:event/id %) cutoff-id))) attempts)
                post-cutoff-attempts
                (filterv #(before? cutoff-id (:event/id %)) attempts)
                stages
                (filterv #(and (= :ontology/evolution-stage-completed
                                  (:event/type %))
                               (= :extraction (:stage %))) owned-events)
                contributions
                (filterv #(= :ontology/accepted-draft-contribution-recorded
                             (:event/type %)) owned-events)
                armed
                (call-protected
                 'arm-policy!
                 {:run-id run-id :pass pass :model-output model-output
                  :question question :evaluation-trace (:tick-id evaluation-start)
                  :evaluation-command-id (stable-uuid [run-id :evaluation])
                  :selected-container-descriptors [p5/selected-container]
                  :fixtures {:behavior (:root fixtures)}})
                result-before-count (count (result-events before run-id))
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn
                        p5/catalog-policy)
                 {:command/id (:evaluation-command-id armed)
                  :run-id run-id :question-id (:question-id question)
                  :execution-trace-id (:tick-id evaluation-start)})
                after (vec (h/read-all-events ctx))
                result-after-count (count (result-events after run-id))]
            (is (:reached? scenario) "the real composed root reaches its hold")
            (is (= :running (:lifecycle (ontology/get-evolver-run ctx run-id))))
            (is (= #{"derive-question-role" "model-author-role"
                     "model-acceptance-role" "evaluation-role" "extract-role"}
                   (set (keys role-ids)))
                "the immutable root advertises the complete closed role map")
            (is (= (:derive fixtures) (get role-ids "derive-question-role")))
            (is (= (:author fixtures) (get role-ids "model-author-role")))
            (is (= (:acceptance fixtures)
                   (get role-ids "model-acceptance-role")))
            (is (= (:evaluation fixtures) (get role-ids "evaluation-role")))
            (is (= (:extraction fixtures) (get role-ids "extract-role")))
            (is (= (set (keys role-ids)) (set (keys starts))))
            (is (every? some? (vals starts)) "every advertised role really starts")
            (is (every? #(= root-trace (:parent-tick-id %)) (vals starts)))
            (is (= :success (:root-status evaluation-terminal)))
            (is (= :success (:root-status extraction-terminal)))
            (is (= (:evaluation fixtures) (:sheet-id evaluation-start)))
            (is (= (:extraction fixtures) (:sheet-id extraction-start)))
            (is (before? cutoff-id (:event/id extraction-terminal))
                "the successful Extract terminal is strictly post-cutoff")
            (is (= 1 (count selections)))
            (is (before? (:event/id (first selections)) cutoff-id)
                "the selected Container is strictly pre-cutoff")
            (is (= ["alpha"] (:selected-containers pass)))
            (is (empty? bounded-attempts)
                "the bounded coordinate has zero qualifying attempts")
            (is (= 1 (count post-cutoff-attempts)))
            (is (= :succeeded (:outcome (first post-cutoff-attempts))))
            (is (= "alpha" (:container-key (first post-cutoff-attempts))))
            (is (= (:pass-id pass) (:pass-id (first post-cutoff-attempts))))
            (is (= (:tick-id extraction-start)
                   (:execution-trace-id (first post-cutoff-attempts))))
            (is (= 1 (count stages)))
            (is (before? cutoff-id (:event/id (first stages)))
                "Extract completion is also strictly post-cutoff")
            (is (pos? (:drafts-produced (first post-cutoff-attempts))))
            (is (= (:drafts-produced (first post-cutoff-attempts))
                   (count contributions))
                "post-cutoff downstream settlement is otherwise complete")
            (is (= ::anom/conflict (::anom/category result))
                (pr-str (select-keys result [::anom/category ::anom/message])))
            (is (zero? @(get-in armed [:policy :calls]))
                "bounded absence rejects before policy")
            (is (= result-before-count result-after-count)
                "bounded absence emits zero result facts"))
          (finally (cleanup! scenario)))))))
