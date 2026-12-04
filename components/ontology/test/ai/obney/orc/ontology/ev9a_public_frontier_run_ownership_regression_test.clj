(ns ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
  "EV-9A public tracer: a settled frontier must not make cross-run derive replay valid."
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

(defonce run-gates (atom {}))

(defn stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defn hold-run [{:keys [inputs]}]
  (let [{:keys [entered release]} (get @run-gates (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch entered)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:released true}))

(def source-profiles-schema
  [:vector
   [:map
    [:run :uuid]
    [:source schemas/registered-source]
    [:containers [:vector :string]]
    [:sample-rows [:vector [:map [:source-path :string]]]]
    [:reference-signals [:vector [:map [:signal :keyword]]]]
    [:treatment-proposals [:vector [:map [:treatment :keyword]]]]
    [:profiled-at :string]]])

(defn derive-question-with-profiles [{:keys [inputs] :as ctx}]
  (assoc
   (p5/derive-question ctx)
   :profiles
   (mapv (fn [source]
           {:run (:evolution-run-id inputs)
            :source source
            :containers [(or (:path source) (name (:type source)))]
            :sample-rows [{:source-path (:path source)}]
            :reference-signals []
            :treatment-proposals []
            :profiled-at "ev9a-public-fixture-v1"})
         (:sources inputs))))

(defn publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description))
  sheet-id)

(defn code-sheet! [ctx name function-name blackboard reads writes]
  (publish!
   ctx
   (orc/build-workflow!
    ctx (orc/workflow name
          (orc/blackboard blackboard)
          (orc/code name :fn function-name :reads reads :writes writes)))
   name))

(defn publish-fixtures!
  ([ctx seed] (publish-fixtures! ctx seed {:profiles? true}))
  ([ctx seed {:keys [profiles?] :or {profiles? true}}]
  (let [derive
        (code-sheet!
         ctx (str "ev9a/frontier/derive/" seed)
         (if profiles?
           "ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test/derive-question-with-profiles"
           "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/derive-question")
         (cond-> {:competency-questions [:vector :string]
                  :rationale [:vector :string]}
           profiles? (assoc :evolution-run-id :uuid
                            :sources [:vector schemas/registered-source]
                            :profiles source-profiles-schema))
         (if profiles? [:evolution-run-id :sources] [])
         (cond-> [:competency-questions :rationale]
           profiles? (conj :profiles)))
        evaluation
        (code-sheet!
         ctx (str "ev9a/frontier/evaluate/" seed)
         "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/evaluate-question"
         {:ontology-id :uuid :question-text :string
          :cq-verdict [:vector [:map {:closed false}
                               [:cq-index :int] [:cq-text :string]
                               [:verdict [:enum :pass :fail :unknown]]]]}
         [:ontology-id :question-text] [:ontology-id :cq-verdict])
        author
        (code-sheet!
         ctx (str "ev9a/frontier/model-author/" seed)
         "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/author-model-output"
         {:source-pass-id :uuid :fixture-key :keyword :reasoning :string
          :model-spec model/model-spec-contract-schema
          :candidate-axioms model/candidate-axioms-schema}
         [:source-pass-id :fixture-key]
         [:source-pass-id :reasoning :model-spec :candidate-axioms])
        acceptance
        (code-sheet!
         ctx (str "ev9a/frontier/model-acceptance/" seed)
         "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/accept-and-record-model-output"
         {:source-pass-id :uuid :authored-execution-trace-id :uuid
          :ontology-id :uuid :source schemas/registered-source
          :model-spec model/model-spec-contract-schema
          :model-spec-revision-id :uuid :carry-forward-reconciled? :boolean
          :carry-forward-status :keyword}
         [:source-pass-id :authored-execution-trace-id :ontology-id :source :model-spec]
         [:source-pass-id :authored-execution-trace-id :model-spec
          :model-spec-revision-id :carry-forward-reconciled? :carry-forward-status])
        extraction
        (code-sheet!
         ctx (str "ev9a/frontier/extract/" seed)
         "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/author-extraction"
         {:source-pass-id :uuid :container-key :string :fixture-key :keyword
          :model-spec-revision-id :uuid :model-spec model/model-spec-contract-schema
          :concept-drafts extract/concept-drafts-schema
          :relationship-drafts extract/relationship-drafts-schema}
         [:source-pass-id :container-key :fixture-key
          :model-spec-revision-id :model-spec]
         [:source-pass-id :container-key :model-spec-revision-id :model-spec
          :concept-drafts :relationship-drafts])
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
             :competency-questions [:vector :string] :rationale [:vector :string]
             :profiles source-profiles-schema
             :released :boolean})
           (orc/sequence "derive then hold"
             (orc/delegate "derive" :target-sheet-id derive
               :reads (if profiles? [:evolution-run-id :sources] [])
               :writes (cond-> [:competency-questions :rationale]
                         profiles? (conj :profiles)))
             (orc/code "hold" :fn
               "ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test/hold-run"
               :reads [:evolution-run-id] :writes [:released]))))]
    (publish! ctx root (str "EV-9A frontier ownership " seed))
    {:derive derive :evaluation evaluation :author author
     :acceptance acceptance :extraction extraction :root root})))

(defn start-run!
  ([ctx fixture ontology-id seed]
   (start-run! ctx fixture ontology-id seed p5/budget))
  ([ctx fixture ontology-id seed run-budget]
   (let [run-id (stable-uuid [seed :run])
        entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! run-gates assoc run-id {:entered entered :release release})
        running
        (future
          (ontology/run-evolution!
           ctx {:command/id run-id :ontology-id ontology-id
                :goal "Keep Question evidence owned by its Evolution run"
                :sources [p5/source] :budget run-budget
                :retrieval-profile p5/retrieval-profile
                :mandatory-stages p5/mandatory-stages
                :max-container-extraction-attempts 3}))
        held? (.await entered 5 TimeUnit/SECONDS)
        linked? (h/settle-until!
                 #(uuid? (:execution-trace-id (ontology/get-evolver-run ctx run-id)))
                 :timeout-ms 5000)
        run (ontology/get-evolver-run ctx run-id)
        derive-start
        (first (filter #(and (= :sheet/tree-tick-started (:event/type %))
                             (= (:execution-trace-id run) (:parent-tick-id %))
                             (= (:derive fixture) (:sheet-id %)))
                       (h/read-all-events ctx)))
        derived
        (ontology/reconcile-derived-competency-questions!
         ctx {:command/id (stable-uuid [seed :derive-command])
              :run-id run-id :execution-trace-id (:tick-id derive-start)})
        question (first (ontology/get-evolution-competency-questions ctx run-id))]
     (is held?)
     (is linked?)
     (is (nil? (::anom/category derived)) (pr-str derived))
     {:run-id run-id :run run :running running :release release
      :derive-trace (:tick-id derive-start) :question question})))

(defn settle-and-evaluate! [ctx fixture ontology-id seed scenario]
  (let [run-id (:run-id scenario)
        pass (first (ontology/get-source-passes ctx run-id))
        selection
        (ontology/record-container-selection!
         ctx {:command/id (stable-uuid [seed :selection])
              :pass-id (:pass-id pass)
              :selected-containers [p5/selected-container]})
        author-trace (stable-uuid [seed :author])
        acceptance-trace (stable-uuid [seed :acceptance])
        authored
        (orc/execute ctx (:author fixture)
                     {:source-pass-id (:pass-id pass) :fixture-key :first}
                     :tick-id author-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        accepted
        (orc/execute ctx (:acceptance fixture)
                     {:source-pass-id (:pass-id pass)
                      :authored-execution-trace-id author-trace
                      :ontology-id ontology-id :source (:source pass)
                      :model-spec p4/accepted-model-spec}
                     :tick-id acceptance-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        model-result
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (stable-uuid [seed :model-reconcile])
              :pass-id (:pass-id pass)
              :authored-execution-trace-id author-trace
              :acceptance-execution-trace-id acceptance-trace})
        model-output (first (ontology/get-attributed-model-outputs ctx run-id))
        extract-trace (stable-uuid [seed :extract])
        extracted
        (orc/execute ctx (:extraction fixture)
                     {:source-pass-id (:pass-id pass) :container-key "alpha"
                      :fixture-key :first-alpha-1
                      :model-spec-revision-id (:model-spec-revision model-output)
                      :model-spec p4/accepted-model-spec}
                     :tick-id extract-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        attempt-result
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (stable-uuid [seed :attempt])
              :pass-id (:pass-id pass) :container-key "alpha"
              :execution-trace-id extract-trace})
        attempt
        (first (filter #(= extract-trace (:execution-trace-id %))
                       (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id)))))
        drafts-result
        (ontology/reconcile-attributed-concept-drafts!
         ctx {:command/id (stable-uuid [seed :drafts])
              :attempt-id (:attempt-id attempt)})
        stage-result
        (cp/process-command
         (assoc ctx :ontology/public-api? true
                :command {:command/name :ontology/record-evolution-stage
                          :command/id (stable-uuid [seed :stage])
                          :command/timestamp (time/now)
                          :run-id run-id :stage :extraction}))
        evaluation-trace (stable-uuid [seed :evaluation])
        evaluated
        (orc/execute ctx (:evaluation fixture)
                     {:ontology-id ontology-id
                      :question-text (get-in scenario [:question :question])}
                     :tick-id evaluation-trace
                     :parent-tick-id (:execution-trace-id (:run scenario)))
        result
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id (stable-uuid [seed :evaluation-command])
              :run-id run-id
              :question-id (get-in scenario [:question :question-id])
              :execution-trace-id evaluation-trace})
        detail
        (ontology/get-evolution-competency-question
         ctx run-id (get-in scenario [:question :question-id]))]
    (is (nil? (::anom/category selection)) (pr-str selection))
    (is (= :success (:status authored)) (pr-str authored))
    (is (= :success (:status accepted)) (pr-str accepted))
    (is (nil? (::anom/category model-result)) (pr-str model-result))
    (is (= :success (:status extracted)) (pr-str extracted))
    (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
    (is (uuid? (:attempt-id attempt)))
    (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
    (is (or (nil? (::anom/category stage-result))
            (some #(and (= :ontology/evolution-stage-completed (:event/type %))
                        (= run-id (:run-id %)) (= :extraction (:stage %)))
                  (h/read-all-events ctx)))
        (pr-str stage-result))
    (is (= :success (:status evaluated)) (pr-str evaluated))
    (is (nil? (::anom/category result)) (pr-str result))
    (is (= (:producer-input-frontier result)
           (get-in detail [:evaluations 0 :producer-input-frontier])))
    (is (uuid? (get-in result [:producer-input-frontier :frontier-id])))
    (is (seq (get-in result [:producer-input-frontier :eligible-groups])))
    (is (= [:remodel-and-extract :extract-under-revision
            :reconcile-attributed-inputs :apply-axioms]
           (mapv :producer-kind (get-in result [:producer-catalog :producers]))))
    result))

(defn release-run! [{:keys [run-id running release]}]
  (.countDown ^CountDownLatch release)
  (deref running 10000 ::run-timeout)
  (swap! run-gates dissoc run-id))

(defn derived-events [ctx]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types #{:ontology/competency-question-derived}})))

(deftest settled-frontier-does-not-authorize-cross-run-question-derivation-replay
  (testing "an existing derivation trace remains owned by its original run"
    (h/with-async-test-context [ctx]
      (let [seed "run-ownership"
            fixture (publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (stable-uuid [seed :ontology])
                   :name "EV-9A frontier run ownership" :scope :custom}))
            a (start-run! ctx fixture ontology-id [seed :a])
            b (start-run! ctx fixture ontology-id [seed :b])]
        (try
          (let [evaluation (settle-and-evaluate! ctx fixture ontology-id seed a)
                before (derived-events ctx)
                cross-owner
                (ontology/reconcile-derived-competency-questions!
                 ctx {:command/id (stable-uuid [seed :cross-owner])
                      :run-id (:run-id b)
                      :execution-trace-id (:derive-trace a)})
                after (derived-events ctx)]
            (is (= p5/question-text
                   (get-in a [:question :question])
                   (get-in b [:question :question])))
            (is (not= (get-in a [:question :question-id])
                      (get-in b [:question :question-id])))
            (is (= (:run-id a) (get-in a [:question :run])))
            (is (= (:run-id b) (get-in b [:question :run])))
            (is (uuid? (:evaluation-id evaluation)))
            (is (some? (::anom/category cross-owner)) (pr-str cross-owner))
            (is (= before after) "cross-owner replay appends no Question facts")
            (is (= [(:run-id a)]
                   (mapv :run-id
                         (filter #(= (:derive-trace a)
                                     (:execution-trace-id %))
                                 before)))
                "exactly one durable preexisting row owns trace A, and it belongs to run A")
            (is (= 1 (count (ontology/get-evolution-competency-questions
                             ctx (:run-id a)))))
            (is (= 1 (count (ontology/get-evolution-competency-questions
                             ctx (:run-id b))))))
          (finally
            (release-run! a)
            (release-run! b)))))))
