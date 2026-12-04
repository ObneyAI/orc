(ns ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test
  "EV-8 propagated public integration contract for one malformed authored
   occurrence.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.
   First tracer in the frozen 136-obligation EV-8 set; it covers exactly:
   surface-exposure.EvolutionReview,
   enum-comparable.QuarantineReason,
   entity-fields.ConceptDraft,
   entity-optional.ConceptDraft.uri,
   entity-optional.ConceptDraft.entity_type,
   entity-optional.ConceptDraft.keying_scheme,
   entity-fields.DraftQuarantine,
   entity-optional.DraftQuarantine.payload_reference,
   entity-fields.ReviewCase,
   entity-optional.ReviewCase.resolution,
   entity-optional.ReviewCase.decided_by,
   entity-optional.ReviewCase.resolved_at,
   rule-success.ExtractDrafts,
   rule-success.QuarantineMalformedDraft,
   rule-failure.QuarantineMalformedDraft.1,
   rule-failure.QuarantineMalformedDraft.2,
   rule-entity-creation.QuarantineMalformedDraft.1,
   rule-success.OpenReviewCaseForQuarantinedDraft,
   rule-failure.OpenReviewCaseForQuarantinedDraft.1,
   rule-entity-creation.OpenReviewCaseForQuarantinedDraft.1,
   invariant.NoUnverifiedLandingLifecycle,
   invariant.WellFormedConceptDraftsHaveIdentityInputs, and
   invariant.QuarantineEvidenceStaysInAttributedScope."
  (:require [clojure.test :as t :refer [testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.file-store.interface.protocol :as file-store]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(def ^:dynamic *missing-invoked-public-boundaries* nil)

(defmacro deftest [name & body]
  `(t/deftest ~name
     (binding [*missing-invoked-public-boundaries* (atom #{})]
       ~@body)))

(defmacro is [form & message]
  `(t/is (and (or (nil? *missing-invoked-public-boundaries*)
                  (empty? @*missing-invoked-public-boundaries*))
              ~form)
         ~@message))

(defmacro control-is [form & message]
  `(t/is ~form ~@message))

(def source
  {:type :csv :path "fixtures/ev8-malformed.csv"})

(defrecord MemoryFileStore [objects]
  file-store/FileStore
  (start [this] this)
  (stop [this] this)
  (put-file [_ {:keys [file-id file-contents]}]
    (swap! objects assoc file-id file-contents)
    {})
  (get-file [_ {:keys [file-id]}]
    (get @objects file-id))
  (locate-file [_ {:keys [file-id]}]
    {:memory/key file-id}))

(def budget
  {:limits [{:dimension :model-calls
             :amount 1
             :enforcement :enforced}]})

(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(def accepted-model-spec
  {:entity-types [{:type "Person"
                   :kind "entity"
                   :uri-keying-fields ["person-id"]}]
   :edges []
   :embed-fields []
   :linking-keys []})

(def selected-container
  {:name "people" :path "people.csv" :shape :table})

(defn author-one-incomplete-draft [_]
  {:concept-drafts [{:uri "urn:ev8:accepted:1"
                     :entity-type "Person"}
                    {:uri "urn:ev8:preexisting"}]})

(defn author-one-wellformed-draft [_]
  {:concept-drafts [{:uri "urn:ev8:corrected:1"
                     :entity-type "Person"}]})

(defn- well-formed-drafts [n]
  (mapv (fn [ordinal]
          {:uri (str "urn:ev8:person:" ordinal)
           :entity-type "Person"})
        (range n)))

(defn author-half-malformed-population [_]
  {:concept-drafts (into (well-formed-drafts 25) (repeat 25 {}))})

(defn author-systemically-malformed-population [_]
  {:concept-drafts (into (well-formed-drafts 24) (repeat 26 {}))})

(defn author-subminimum-malformed-population [_]
  {:concept-drafts (vec (repeat 49 {}))})

(defn author-t9-identity-ambiguity [_]
  {:concept-drafts [{:uri "src-b/hasWriter"
                     :entity-type "Person"
                     :label "hasWriter"
                     :description "links a work to its author"}]})

(defn author-two-malformed-drafts [_]
  {:concept-drafts [{} {}]})

(defn author-mint-guard-population [_]
  {:concept-drafts [{:uri "urn:ev8:mint:accepted"
                     :entity-type "Person"}
                    {:entity-type "Person"}
                    {:uri "urn:ev8:mint:missing-entity-type"}
                    {:uri "urn:ev8:mint:missing-keying"
                     :entity-type "UnknownType"}
                    {:uri "src-b/hasWriter"
                     :entity-type "Person"
                     :label "hasWriter"
                     :description "links a work to its author"}]})

(defn author-forged-ordinals [_]
  {:concept-drafts [{:uri "urn:ev8:ordinal:first"
                     :entity-type "Person"
                     :authored-ordinal -1}
                    {:uri "urn:ev8:ordinal:second"
                     :entity-type "Person"
                     :authored-ordinal 0}]})

(defonce ^:private review-barriers (atom {}))

(declare invoke-public)

(defn reconcile-before-review-checkpoint
  [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        settled?
        (h/settle-until!
         #(= 1 (count (:extraction-attempts
                       (first (ontology/get-source-passes ctx run-id)))))
         :timeout-ms 5000)
        attempt (first (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id))))]
    (when settled?
      (invoke-public 'reconcile-attributed-concept-drafts!
                     ctx {:attempt-id (:attempt-id attempt)}))
    {:review-reconciled true}))

(defn cooperative-review-test-barrier
  [{:keys [inputs]}]
  (when-let [{:keys [reached release]}
             (get @review-barriers (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS))
  {:barrier-released true})

(defn natural-completion-marker [_]
  {:natural-completion true})

(defn prepare-malformed-extraction
  [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        run (ontology/get-evolver-run ctx run-id)
        pass (first (ontology/get-source-passes ctx run-id))
        revision (ce/record-model-spec-revision!
                  ctx (:ontology-id run) (:source pass) accepted-model-spec)
        selection
        (ontology/record-container-selection!
         ctx {:command/id
              (java.util.UUID/nameUUIDFromBytes
               (.getBytes (str "ev8-selection/" run-id)
                          java.nio.charset.StandardCharsets/UTF_8))
              :pass-id (:pass-id pass)
              :selected-containers [selected-container]})]
    {:selection-recorded (and (:recorded? revision)
                              (nil? (::anom/category selection)))
     :source-pass-id (:pass-id pass)
     :container-key "people"
     :model-spec-revision-id (:revision-id revision)
     :model-spec accepted-model-spec}))

(defn prepare-unready-extraction
  [{:keys [inputs] :as ctx}]
  (let [run-id (:evolution-run-id inputs)
        run (ontology/get-evolver-run ctx run-id)
        pass (first (ontology/get-source-passes ctx run-id))
        revision (ce/record-model-spec-revision!
                  ctx (:ontology-id run) source accepted-model-spec)]
    {:selection-recorded false
     :source-pass-id (:pass-id pass)
     :container-key "people"
     :model-spec-revision-id (:revision-id revision)
     :model-spec accepted-model-spec}))

(def mismatched-model-spec
  (assoc-in accepted-model-spec
            [:entity-types 0 :uri-keying-fields]
            ["different-person-id"]))

(defn prepare-missing-revision-extraction [ctx]
  (assoc (prepare-malformed-extraction ctx)
         :model-spec-revision-id nil))

(defn prepare-unknown-revision-extraction [ctx]
  (assoc (prepare-malformed-extraction ctx)
         :model-spec-revision-id (random-uuid)))

(defn prepare-foreign-revision-extraction
  [{:keys [inputs] :as ctx}]
  (let [prepared (prepare-malformed-extraction ctx)
        foreign-ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:name (str "EV-8 foreign revision " (random-uuid))
               :scope :custom}))
        foreign
        (ce/record-model-spec-revision!
         ctx foreign-ontology-id source accepted-model-spec)]
    (assoc prepared :model-spec-revision-id (:revision-id foreign))))

(defn prepare-body-mismatched-revision-extraction [ctx]
  (assoc (prepare-malformed-extraction ctx)
         :model-spec mismatched-model-spec))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-malformed-extraction-fixture!
  ([ctx]
   (publish-malformed-extraction-fixture!
    ctx 'author-one-incomplete-draft 'prepare-malformed-extraction true))
  ([ctx author-sym]
   (publish-malformed-extraction-fixture!
    ctx author-sym 'prepare-malformed-extraction true))
  ([ctx author-sym prepare-sym]
   (publish-malformed-extraction-fixture!
    ctx author-sym prepare-sym true))
  ([ctx author-sym prepare-sym include-revision-binding?]
   (let [draft-schema [:vector [:map {:closed false}
                                [:uri {:optional true} :string]
                                [:entity-type {:optional true} :string]]]
        attributed-blackboard
        (cond-> {:source-pass-id :uuid
                 :container-key :string
                 :model-spec model/model-spec-contract-schema
                 :concept-drafts draft-schema}
          include-revision-binding?
          (assoc :model-spec-revision-id [:maybe :uuid]))
        attributed-reads
        (cond-> [:source-pass-id :container-key]
          include-revision-binding? (conj :model-spec-revision-id)
          true (conj :model-spec))
        child-id
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ontology-evolution/ev8-malformed-child@v1/" (random-uuid))
          (orc/blackboard attributed-blackboard)
          (orc/code "author-one-incomplete-draft"
            :fn (str "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/"
                     author-sym)
            :reads attributed-reads
            :writes [:concept-drafts])))
        _ (publish! ctx child-id "EV-8 incomplete authored occurrence")
        root-id
        (orc/build-workflow!
         ctx
         (orc/workflow
          ontology/canonical-evolution-workflow-name
          (orc/blackboard
           (cond->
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
             :model-spec model/model-spec-contract-schema
             :concept-drafts draft-schema}
             include-revision-binding?
             (assoc :model-spec-revision-id [:maybe :uuid])))
          (orc/sequence "record-model-select-then-extract"
            (orc/code "prepare-malformed-extraction"
              :fn (str "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/"
                       prepare-sym)
              :reads [:evolution-run-id]
              :writes (cond-> [:selection-recorded :source-pass-id
                               :container-key]
                        include-revision-binding?
                        (conj :model-spec-revision-id)
                        true (conj :model-spec)))
            (orc/delegate "extract-incomplete-draft"
              :target-sheet-id child-id
              :reads attributed-reads
              :writes [:concept-drafts]
              :timeout-ms 5000))))]
    (publish! ctx root-id "EV-8 malformed-draft canonical fixture")
     {:root-id root-id :child-id child-id})))

(defn- publish-cooperative-review-fixture!
  ([ctx] (publish-cooperative-review-fixture!
          ctx :before-checkpoint 'author-one-incomplete-draft))
  ([ctx barrier-position]
   (publish-cooperative-review-fixture!
    ctx barrier-position 'author-one-incomplete-draft))
  ([ctx barrier-position author-sym]
  (let [draft-schema [:vector [:map {:closed false}
                               [:uri {:optional true} :string]
                               [:entity-type {:optional true} :string]]]
        child-id
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ontology-evolution/ev8-review-child@v1/" (random-uuid))
          (orc/blackboard {:source-pass-id :uuid
                           :container-key :string
                           :model-spec-revision-id [:maybe :uuid]
                           :model-spec model/model-spec-contract-schema
                           :concept-drafts draft-schema})
          (orc/code "author-one-incomplete-draft"
            :fn (str "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/"
                     author-sym)
            :reads [:source-pass-id :container-key :model-spec-revision-id
                    :model-spec]
            :writes [:concept-drafts])))
        _ (publish! ctx child-id "EV-8 cooperative-review child")
        root-id
        (orc/build-workflow!
         ctx
         (orc/workflow
          ontology/canonical-evolution-workflow-name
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
            :model-spec-revision-id [:maybe :uuid]
            :model-spec model/model-spec-contract-schema
            :concept-drafts draft-schema
            :review-reconciled :boolean
            :barrier-released :boolean
            :natural-completion :boolean})
          (orc/sequence "extract-reconcile-barrier-review-checkpoint"
            (orc/code "prepare-malformed-extraction"
              :fn "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/prepare-malformed-extraction"
              :reads [:evolution-run-id]
              :writes [:selection-recorded :source-pass-id :container-key
                       :model-spec-revision-id :model-spec])
            (orc/delegate "extract-incomplete-draft"
              :target-sheet-id child-id
              :reads [:source-pass-id :container-key :model-spec-revision-id
                      :model-spec]
              :writes [:concept-drafts]
              :timeout-ms 5000)
            (orc/code "reconcile-attributed-drafts"
              :fn "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/reconcile-before-review-checkpoint"
              :reads [:evolution-run-id]
              :writes [:review-reconciled])
            (if (= :before-checkpoint barrier-position)
              (orc/code "cooperative-test-barrier"
                :fn "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/cooperative-review-test-barrier"
                :reads [:evolution-run-id]
                :writes [:barrier-released])
              (orc/code "public-review-hold-checkpoint"
                :fn "ai.obney.orc.ontology.interface/review-hold-checkpoint"
                :reads [:evolution-run-id]
                :writes []))
            (if (= :before-checkpoint barrier-position)
              (orc/code "public-review-hold-checkpoint"
                :fn "ai.obney.orc.ontology.interface/review-hold-checkpoint"
                :reads [:evolution-run-id]
                :writes [])
              (orc/code "cooperative-test-barrier"
                :fn "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/cooperative-review-test-barrier"
                :reads [:evolution-run-id]
                :writes [:barrier-released]))
            (orc/code "natural-completion-marker"
              :fn "ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test/natural-completion-marker"
              :reads []
              :writes [:natural-completion]))))]
    (publish! ctx root-id "EV-8 cooperative Review-hold fixture")
    {:root-id root-id :child-id child-id})))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-8 malformed draft " (random-uuid))
         :scope :custom})))

(defn- run-request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Quarantine one incomplete authored Concept draft"
   :sources [source]
   :budget budget
   :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages})

(def required-public-boundaries
  {'ai.obney.orc.ontology.interface
   '[get-concept-drafts
     get-draft-quarantines
     get-accepted-draft-contributions
     get-review-cases
     get-review-holds
     get-review-corrections
     reconcile-attributed-concept-drafts!
     request-review-hold!
     approve-review-correction!
     dismiss-review-case!
     review-hold-checkpoint]
   'ai.obney.orc.orc-service.interface
   '[canonical-content-hash]})

(defn- public-var [sym]
  (ns-resolve 'ai.obney.orc.ontology.interface sym))

(defonce ^:private missing-projection-sequence (atom 0))

(def ^:private sentinel-projection-fields
  [:draft-id :quarantine-id :review-case-id :contribution-id :hold-id
   :correction-id :draft :concept :quarantine :review :run :pass :attempt
   :execution-trace :model-spec-revision :authored-ordinal :uri :entity-type
   :kind :keying-scheme :declared-grain :identity-resolved :well-formed
   :resolution :reason :reason-detail :guard-version :payload-hash
   :payload-reference :bounded-payload-sample :quarantined-at :status
   :decided-by :resolved-at :completed-at :opened-at :accepted-at
   :requested-at :authorized-at :reviewer :corrective-run :corrected-source
   :fresh-budget])

(defn- missing-projection [sym]
  (let [call-token (swap! missing-projection-sequence inc)]
    (mapv
     (fn [record-index]
       (reduce
        (fn [record field]
          (assoc record field
                 [::missing-public-boundary sym call-token record-index field]))
        {::missing-public-boundary sym
         ::missing-call call-token
         ::missing-record record-index}
        sentinel-projection-fields))
     (range 137))))

(defn- projected [sym ctx run-id]
  (if-let [f (public-var sym)]
    (f ctx run-id)
    (do
      (when *missing-invoked-public-boundaries*
        (swap! *missing-invoked-public-boundaries* conj sym))
      (missing-projection sym))))

(defn- invoke-public [sym ctx params]
  (if-let [f (public-var sym)]
    (f ctx params)
    (do
      (when *missing-invoked-public-boundaries*
        (swap! *missing-invoked-public-boundaries* conj sym))
      {::anom/category ::anom/unavailable
       ::anom/message (str "Missing public " sym " boundary")})))

(defn- domain-rejection? [result]
  (contains? #{::anom/forbidden ::anom/incorrect ::anom/conflict
               ::anom/not-found}
             (::anom/category result)))

(defn- canonical-content-hash [value]
  (if-let [f (ns-resolve 'ai.obney.orc.orc-service.interface
                         'canonical-content-hash)]
    (f value)
    (do
      (when *missing-invoked-public-boundaries*
        (swap! *missing-invoked-public-boundaries*
               conj 'canonical-content-hash))
      nil)))

(defn- topic-handlers [topic]
  (mapv (comp :handler-fn second)
        (filter (fn [[_ {:keys [topics]}]] (contains? topics topic))
                @tp/processor-registry*)))

(defn- redeliver! [ctx event]
  (doseq [handler (topic-handlers (:event/type event))]
    (handler (assoc ctx :event event))))

(defn- event-with-id [events id-key stable-id]
  (when (some? stable-id)
    (first (filter #(= stable-id (get % id-key)) events))))

(defn- reconcile-storage-parity-case!
  [ctx run-id]
  (publish-malformed-extraction-fixture! ctx)
  (let [ontology-id (create-ontology! ctx)
        result (ontology/run-evolution! ctx (run-request ontology-id run-id))
        attempt-settled?
        (h/settle-until!
         #(= 1 (count (:extraction-attempts
                       (first (ontology/get-source-passes ctx run-id)))))
         :timeout-ms 5000)
        pass (first (ontology/get-source-passes ctx run-id))
        attempt (first (:extraction-attempts pass))
        child-trace-id
        (or (:execution-trace-id attempt)
            (some #(when (not= (:trace-id result) (:tick-id %))
                     (:tick-id %))
                  (:node-trace result)))
        child-blackboard (when child-trace-id
                           (orc/get-tick-blackboard ctx child-trace-id))
        logical-values
        (when (and child-trace-id child-blackboard)
          (orc/value-log-resolve-values
           ctx (:tenant-id ctx) child-trace-id child-blackboard
           [:source-pass-id :container-key :model-spec-revision-id
            :model-spec :concept-drafts]))
        raw-draft-write
        (when child-trace-id
          (first
           (filter #(and (= :sheet/execution-value-written (:event/type %))
                         (= child-trace-id (:tick-id %))
                         (= :concept-drafts (:key %)))
                   (h/read-all-events ctx))))
        reconciliation
        (when attempt
          (invoke-public 'reconcile-attributed-concept-drafts!
                         ctx {:attempt-id (:attempt-id attempt)}))
        projected?
        (h/settle-until!
         #(= 2 (count (projected 'get-concept-drafts ctx run-id)))
         :timeout-ms 5000)
        drafts (projected 'get-concept-drafts ctx run-id)
        quarantines (projected 'get-draft-quarantines ctx run-id)
        malformed-draft
        (first (filter #(nil? (:entity-type %)) drafts))
        quarantine
        (first (filter #(= (:draft-id malformed-draft) (:draft-id %))
                       quarantines))
        attempt-event
        (when attempt
          (first
           (filter #(and (= :ontology/container-extraction-attempt-recorded
                            (:event/type %))
                         (= (:attempt-id attempt) (:attempt-id %)))
                   (h/read-all-events ctx))))
        before-replay {:drafts drafts :quarantines quarantines}
        _ (when attempt-event (redeliver! ctx attempt-event))
        replay
        (when attempt
          (invoke-public 'reconcile-attributed-concept-drafts!
                         ctx {:attempt-id (:attempt-id attempt)}))
        replay-settled?
        (h/settle-until!
         #(= before-replay
             {:drafts (projected 'get-concept-drafts ctx run-id)
              :quarantines (projected 'get-draft-quarantines ctx run-id)})
         :timeout-ms 5000)
        after-replay
        {:drafts (projected 'get-concept-drafts ctx run-id)
         :quarantines (projected 'get-draft-quarantines ctx run-id)}]
    {:result result
     :attempt-settled? attempt-settled?
     :pass pass
     :attempt attempt
     :logical-values logical-values
     :raw-draft-write raw-draft-write
     :reconciliation reconciliation
     :projected? projected?
     :malformed-draft malformed-draft
     :quarantine quarantine
     :attempt-event attempt-event
     :replay replay
     :replay-settled? replay-settled?
     :before-replay before-replay
     :after-replay after-replay}))

(defn- invalid-revision-binding-case!
  ([ctx prepare-sym]
   (invalid-revision-binding-case! ctx prepare-sym true))
  ([ctx prepare-sym include-revision-binding?]
   (publish-malformed-extraction-fixture!
    ctx 'author-one-incomplete-draft prepare-sym include-revision-binding?)
   (let [ontology-id (create-ontology! ctx)
        concepts-before (ontology/get-concepts ctx ontology-id)
        run-id (random-uuid)
        result (ontology/run-evolution! ctx (run-request ontology-id run-id))
        attempt-settled?
        (h/settle-until!
         #(= 1 (count (:extraction-attempts
                       (first (ontology/get-source-passes ctx run-id)))))
         :timeout-ms 5000)
        attempt (first (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id))))
        child-trace-id (:execution-trace-id attempt)
        child-blackboard (when child-trace-id
                           (orc/get-tick-blackboard ctx child-trace-id))
        child-values
        (when child-blackboard
          (orc/value-log-resolve-values
           (:event-store ctx) (:tenant-id ctx) child-trace-id child-blackboard
           [:source-pass-id :container-key :model-spec-revision-id
            :model-spec :concept-drafts]))
        revision-id (:model-spec-revision-id child-values)
        resolved-revision
        (when revision-id
          (ontology/get-model-spec-revision ctx revision-id))
        reconciliation
        (when attempt
          (invoke-public 'reconcile-attributed-concept-drafts!
                         ctx {:attempt-id (:attempt-id attempt)}))]
    {:ontology-id ontology-id
     :run-id run-id
     :result result
     :attempt-settled? attempt-settled?
     :attempt attempt
     :child-values child-values
     :revision-id revision-id
     :resolved-revision resolved-revision
     :reconciliation reconciliation
     :concepts-before concepts-before
     :concepts-after (ontology/get-concepts ctx ontology-id)
     :drafts (projected 'get-concept-drafts ctx run-id)
     :quarantines (projected 'get-draft-quarantines ctx run-id)
     :contributions
     (projected 'get-accepted-draft-contributions ctx run-id)})))

(defn- start-corrective-fixture!
  [ctx corrected-author-sym]
  (publish-cooperative-review-fixture! ctx)
  (let [ontology-id (create-ontology! ctx)
        original-run-id (random-uuid)
        reached (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! review-barriers assoc original-run-id
                 {:reached reached :release release})
        original-future
        (future
          (ontology/run-evolution!
           ctx (assoc (run-request ontology-id original-run-id)
                      :mandatory-stages #{})))
        barrier-reached? (.await reached 10 TimeUnit/SECONDS)
        case-settled?
        (h/settle-until!
         #(= 1 (count (projected 'get-review-cases ctx original-run-id)))
         :timeout-ms 5000)
        review (first (projected 'get-review-cases ctx original-run-id))
        reviewer-id (random-uuid)
        authorized-ctx
        (assoc ctx
               :reviewer-id reviewer-id
               :ontology-review-authorized? (constantly true))
        hold-result
        (invoke-public 'request-review-hold!
                       authorized-ctx
                       {:review-case-id (:review-case-id review)
                        :reason "start exact corrective work"})
        hold-settled?
        (h/settle-until!
         #(= :requested
             (:status (first (projected 'get-review-holds
                                        ctx original-run-id))))
         :timeout-ms 5000)
        _ (.countDown release)
        original-result (deref original-future 15000 ::run-timeout)
        original-terminal?
        (h/settle-until!
         #(= :review-required
             (:termination-reason
              (ontology/get-evolver-run ctx original-run-id)))
         :timeout-ms 5000)
        original-before (ontology/get-evolver-run ctx original-run-id)
        quarantine-before
        (first (projected 'get-draft-quarantines ctx original-run-id))
        _ (swap! review-barriers dissoc original-run-id)
        _ (publish-cooperative-review-fixture!
           ctx :after-checkpoint corrected-author-sym)
        approval-id (random-uuid)
        fresh-budget
        {:limits [{:dimension :model-calls
                   :amount 2
                   :enforcement :enforced}]}
        approval
        (invoke-public 'approve-review-correction!
                       authorized-ctx
                       {:review-case-id (:review-case-id review)
                        :approval-id approval-id
                        :corrected-source
                        {:type :csv :path (str "fixtures/" (name corrected-author-sym)
                                              ".csv")}
                        :fresh-budget fresh-budget})
        correction-settled?
        (h/settle-until!
         #(= 1 (count (projected 'get-review-corrections
                                 ctx original-run-id)))
         :timeout-ms 5000)
        correction
        (first (projected 'get-review-corrections ctx original-run-id))]
    {:ontology-id ontology-id
     :original-run-id original-run-id
     :barrier-reached? barrier-reached?
     :case-settled? case-settled?
     :review review
     :reviewer-id reviewer-id
     :authorized-ctx authorized-ctx
     :hold-result hold-result
     :hold-settled? hold-settled?
     :original-result original-result
     :original-terminal? original-terminal?
     :original-before original-before
     :quarantine-before quarantine-before
     :approval approval
     :correction-settled? correction-settled?
     :correction correction}))

(deftest frozen-public-boundary-inventory-is-present
  (testing "every frozen EV-8 public binding resolves before behavioral evidence is interpreted"
    (doseq [[namespace-symbol symbols] required-public-boundaries
            symbol symbols]
      (is (var? (ns-resolve namespace-symbol symbol))
          (str "missing frozen public boundary " namespace-symbol "/" symbol)))))

(deftest incomplete-authored-occurrence-is-durable-quarantined-and-reviewable
  (testing "one accepted and one malformed occurrence reconcile from exact attributed evidence"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            _ (ontology/create-concept!
               ctx ontology-id
               {:uri "urn:ev8:preexisting"
                :label "Pre-existing"
                :description "Must remain unchanged by malformed quarantine"
                :scope :custom})
            preexisting-before
            (ontology/get-concept-by-uri ctx ontology-id "urn:ev8:preexisting")
            concepts-before (ontology/get-concepts ctx ontology-id)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            pass (first (ontology/get-source-passes ctx run-id))
            settled-attempt?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            child-trace-id (:execution-trace-id attempt)
            child-tick (orc/get-tick ctx child-trace-id)
            child-blackboard (orc/get-tick-blackboard ctx child-trace-id)
            child-values
            (orc/value-log-resolve-values
             (:event-store ctx) (:tenant-id ctx) child-trace-id child-blackboard
             [:source-pass-id :container-key :model-spec-revision-id
              :model-spec :concept-drafts])
            attempt-event
            (first (filter #(and (= :ontology/container-extraction-attempt-recorded
                                    (:event/type %))
                                 (= (:attempt-id attempt) (:attempt-id %)))
                           (h/read-all-events ctx)))
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            settled-review?
            (h/settle-until!
             #(and (= 2 (count (projected 'get-concept-drafts ctx run-id)))
                   (= 1 (count (projected 'get-draft-quarantines ctx run-id)))
                   (= 1 (count (projected 'get-review-cases ctx run-id)))
                   (= 1 (count (projected 'get-accepted-draft-contributions
                                          ctx run-id))))
             :timeout-ms 5000)
            drafts-before-replay (projected 'get-concept-drafts ctx run-id)
            quarantines-before-replay
            (projected 'get-draft-quarantines ctx run-id)
            contributions-before-replay
            (projected 'get-accepted-draft-contributions ctx run-id)
            reviews-before-replay (projected 'get-review-cases ctx run-id)
            _ (redeliver! ctx attempt-event)
            replay-settled?
            (h/settle-until!
             #(and (= drafts-before-replay
                      (projected 'get-concept-drafts ctx run-id))
                   (= quarantines-before-replay
                      (projected 'get-draft-quarantines ctx run-id))
                   (= contributions-before-replay
                      (projected 'get-accepted-draft-contributions ctx run-id))
                   (= reviews-before-replay
                      (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            drafts (projected 'get-concept-drafts ctx run-id)
            quarantines (projected 'get-draft-quarantines ctx run-id)
            contributions
            (projected 'get-accepted-draft-contributions ctx run-id)
            reviews (projected 'get-review-cases ctx run-id)
            accepted-draft (first (sort-by :authored-ordinal drafts))
            malformed-draft (second (sort-by :authored-ordinal drafts))
            quarantine (first quarantines)
            contribution (first contributions)
            review (first reviews)
            events (vec (h/read-all-events ctx))
            revision
            (ontology/get-current-model-spec
             ctx ontology-id (ce/model-spec-source-id source))
            accepted-concept
            (ontology/get-concept-by-uri ctx ontology-id "urn:ev8:accepted:1")
            preexisting-after
            (ontology/get-concept-by-uri ctx ontology-id "urn:ev8:preexisting")]
        (control-is (= :success (:status result)) (pr-str result))
        (control-is settled-attempt? "the real Grain projection records the attributed attempt")
        (control-is (= :completed (:status child-tick)) (pr-str child-tick))
        (control-is (= [{:uri "urn:ev8:accepted:1" :entity-type "Person"}
                {:uri "urn:ev8:preexisting"}]
               (:concept-drafts child-values))
            "the exact mixed authored vector is durable on the linked child trace")
        (control-is (= (:pass-id pass) (:source-pass-id child-values)))
        (control-is (= "people" (:container-key child-values)))
        (control-is (= (:event-id revision)
                       (:model-spec-revision-id child-values)))
        (control-is (= accepted-model-spec (:model-spec child-values)))
        (control-is (some? attempt-event) "the real attempt event is available for replay")
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is settled-review?
            "attempt-only reconciliation must project the complete mixed result")
        (is replay-settled? "redelivering the real attempt event is a no-op")
        (is (= 2 (count drafts)) (pr-str drafts))
        (is (= {:pass (:pass-id pass)
                    :attempt (:attempt-id attempt)
                    :model-spec-revision (:event-id revision)
                    :authored-ordinal 0
                    :uri "urn:ev8:accepted:1"
                    :entity-type "Person"
                    :kind :entity
                    :identity-resolved true
                    :well-formed true}
                   (select-keys accepted-draft
                                [:pass :attempt :model-spec-revision
                                 :authored-ordinal :uri
                                 :entity-type :kind :identity-resolved
                                 :well-formed])))
        (is (= {:pass (:pass-id pass)
                :attempt (:attempt-id attempt)
                :model-spec-revision (:event-id revision)
                :authored-ordinal 1
                :uri "urn:ev8:preexisting"
                :entity-type nil
                :kind :entity
                :keying-scheme nil
                :declared-grain nil
                :identity-resolved false
                :well-formed false
                :resolution nil}
               (select-keys malformed-draft
                            [:pass :attempt :model-spec-revision
                             :authored-ordinal :uri
                             :entity-type :kind :keying-scheme
                             :declared-grain :identity-resolved
                             :well-formed :resolution])))
        (is (every? (comp uuid? :draft-id) drafts) (pr-str drafts))
        (is (= 1 (count quarantines)) (pr-str quarantines))
        (is (= {:draft (:draft-id malformed-draft)
                    :run run-id
                    :pass (:pass-id pass)
                    :attempt (:attempt-id attempt)
                    :container-key "people"
                    :execution-trace child-trace-id
                    :model-spec-revision (:event-id revision)
                    :reason :structurally-malformed
                    :guard-version "well-formedness-v1"}
                   (select-keys quarantine
                                [:draft :run :pass :attempt :container-key
                                 :execution-trace :model-spec-revision :reason
                                 :guard-version])))
        (is (uuid? (:quarantine-id quarantine)) (pr-str quarantine))
        (is (string? (:reason-detail quarantine)))
        (is (string? (:payload-hash quarantine)))
        (is (nil? (:payload-reference quarantine)))
        (is (string? (:bounded-payload-sample quarantine)))
        (is (string? (:quarantined-at quarantine)))
        (is (= 1 (count reviews)) (pr-str reviews))
        (is (= {:quarantine (:quarantine-id quarantine)
                    :status :open
                    :resolution nil
                    :decided-by nil
                    :resolved-at nil}
                   (select-keys review
                                [:quarantine :status :resolution :decided-by
                                 :resolved-at])))
        (is (uuid? (:review-case-id review)) (pr-str review))
        (is (string? (:opened-at review)))
        (is (= 1 (count contributions)) (pr-str contributions))
        (is (= (:draft-id accepted-draft) (:draft contribution)))
        (is (= (:concept-id accepted-concept) (:concept contribution)))
        (is (= (:event-id revision) (:model-spec-revision contribution)))
        (is (= [] (projected 'get-review-holds ctx run-id)))
        (is (= [] (projected 'get-review-corrections ctx run-id)))
        (is (= preexisting-before preexisting-after)
            "the same-URI malformed occurrence cannot mutate the real Concept")
        (is (= (inc (count concepts-before))
               (count (ontology/get-concepts ctx ontology-id)))
            "only the accepted occurrence adds one Concept")
        (is (some? (event-with-id events :draft-id
                                  (:draft-id malformed-draft))))
        (is (some? (event-with-id events :quarantine-id
                                  (:quarantine-id quarantine))))
        (is (some? (event-with-id events :review-case-id
                                  (:review-case-id review))))
        (is (some? (event-with-id events :contribution-id
                                  (:contribution-id contribution))))))))

(deftest delayed-reconciliation-retains-the-exact-attributed-model-spec-revision
  ;; Covers rule-failure.ExtractDrafts.7 and
  ;; invariant.DraftRevisionMatchesAttributedExecution.
  (testing "a newer byte-identical current revision cannot replace the revision bound into the child trace"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            pass (first (ontology/get-source-passes ctx run-id))
            attempt (first (:extraction-attempts pass))
            child-trace-id (:execution-trace-id attempt)
            child-blackboard (orc/get-tick-blackboard ctx child-trace-id)
            child-values
            (orc/value-log-resolve-values
             (:event-store ctx) (:tenant-id ctx) child-trace-id child-blackboard
             [:source-pass-id :container-key :model-spec-revision-id
              :model-spec :concept-drafts])
            r1-id (:model-spec-revision-id child-values)
            r1 (ontology/get-model-spec-revision ctx r1-id)
            r2-recording
            (ce/record-model-spec-revision!
             ctx ontology-id source accepted-model-spec)
            r2-id (:revision-id r2-recording)
            current-r2?
            (h/settle-until!
             #(= r2-id
                 (:event-id
                  (ontology/get-current-model-spec
                   ctx ontology-id (ce/model-spec-source-id source))))
             :timeout-ms 5000)
            current
            (ontology/get-current-model-spec
             ctx ontology-id (ce/model-spec-source-id source))
            r2 (ontology/get-model-spec-revision ctx r2-id)
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            projected?
            (h/settle-until!
             #(and (= 2 (count (projected 'get-concept-drafts ctx run-id)))
                    (= 1 (count (projected 'get-draft-quarantines ctx run-id)))
                    (= 1 (count (projected 'get-accepted-draft-contributions
                                            ctx run-id))))
             :timeout-ms 5000)
            before-replay
            {:drafts (projected 'get-concept-drafts ctx run-id)
             :quarantines (projected 'get-draft-quarantines ctx run-id)
             :contributions
             (projected 'get-accepted-draft-contributions ctx run-id)
             :concepts (ontology/get-concepts ctx ontology-id)}
            attempt-event
            (first
             (filter #(and (= :ontology/container-extraction-attempt-recorded
                              (:event/type %))
                           (= (:attempt-id attempt) (:attempt-id %)))
                     (h/read-all-events ctx)))
            _ (redeliver! ctx attempt-event)
            replay
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            replay-stable?
            (h/settle-until!
             #(= before-replay
                 {:drafts (projected 'get-concept-drafts ctx run-id)
                  :quarantines (projected 'get-draft-quarantines ctx run-id)
                  :contributions
                  (projected 'get-accepted-draft-contributions ctx run-id)
                  :concepts (ontology/get-concepts ctx ontology-id)})
             :timeout-ms 5000)
            _ (rmp/l1-clear!)
            rebuilt
            {:drafts (projected 'get-concept-drafts ctx run-id)
             :quarantines (projected 'get-draft-quarantines ctx run-id)
             :contributions
             (projected 'get-accepted-draft-contributions ctx run-id)
             :concepts (ontology/get-concepts ctx ontology-id)}
            drafts (:drafts before-replay)
            quarantine (first (:quarantines before-replay))
            contribution (first (:contributions before-replay))
            accepted-concept
            (ontology/get-concept-by-uri ctx ontology-id "urn:ev8:accepted:1")]
        (control-is (= :success (:status result)) (pr-str result))
        (control-is attempt-settled?)
        (control-is (some? attempt-event))
        (control-is (uuid? r1-id))
        (control-is (:recorded? r2-recording) (pr-str r2-recording))
        (control-is current-r2?)
        (control-is (and (uuid? r2-id) (not= r1-id r2-id)))
        (control-is (= r2-id (:event-id current)))
        (control-is (= {:ontology-id ontology-id
                        :source-id (ce/model-spec-source-id source)
                        :body accepted-model-spec}
                       {:ontology-id (:ontology-id r1)
                        :source-id (:source-id r1)
                        :body (get-in r1 [:revision :body])}))
        (control-is (= {:ontology-id ontology-id
                        :source-id (ce/model-spec-source-id source)
                        :body accepted-model-spec}
                       {:ontology-id (:ontology-id r2)
                        :source-id (:source-id r2)
                        :body (get-in r2 [:revision :body])}))

        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is projected?)
        (is (and (= #{r1-id} (set (map :model-spec-revision drafts)))
                 (not-any? #(= r2-id (:model-spec-revision %)) drafts)))
        (is (= r1-id (:model-spec-revision quarantine)))
        (is (= r1-id (:model-spec-revision contribution)))
        (is (= r1-id (:minting-revision-id accepted-concept)))
        (is (nil? (::anom/category replay)) (pr-str replay))
        (is replay-stable?)
        (is (= before-replay rebuilt)
            "durable projection rebuild retains R1 and never substitutes current R2"))))

  (testing "missing, unknown, foreign, and body-mismatched trace bindings fail closed"
    (let [missing
          (h/with-async-test-context [ctx]
            (invalid-revision-binding-case!
             ctx 'prepare-missing-revision-extraction false))
          unknown
          (h/with-async-test-context [ctx]
            (invalid-revision-binding-case!
             ctx 'prepare-unknown-revision-extraction))
          foreign
          (h/with-async-test-context [ctx]
            (invalid-revision-binding-case!
             ctx 'prepare-foreign-revision-extraction))
          body-mismatch
          (h/with-async-test-context [ctx]
            (invalid-revision-binding-case!
             ctx 'prepare-body-mismatched-revision-extraction))
          cases [missing unknown foreign body-mismatch]]
      (doseq [case cases]
        (control-is (= :success (get-in case [:result :status]))
                    (pr-str (:result case)))
        (control-is (:attempt-settled? case)))
      (control-is (nil? (:revision-id missing)))
      (control-is (and (uuid? (:revision-id unknown))
                       (nil? (:resolved-revision unknown))))
      (control-is (and (uuid? (:revision-id foreign))
                       (some? (:resolved-revision foreign))
                       (not= (:ontology-id foreign)
                             (get-in foreign
                                     [:resolved-revision :ontology-id]))))
      (control-is (and (= (:ontology-id body-mismatch)
                          (get-in body-mismatch
                                  [:resolved-revision :ontology-id]))
                       (not= (get-in body-mismatch
                                     [:resolved-revision :revision :body])
                             (get-in body-mismatch
                                     [:child-values :model-spec]))))
      (doseq [case cases]
        (is (domain-rejection? (:reconciliation case))
            (pr-str (:reconciliation case)))
        (is (empty? (:drafts case)))
        (is (empty? (:quarantines case)))
        (is (empty? (:contributions case)))
        (is (= (:concepts-before case) (:concepts-after case))
            "an invalid trace revision cannot mint or mutate a Concept")))))

(deftest strict-systemic-malformed-threshold-fails-the-source-once
  ;; Covers config-default.systemic_malformed_fraction_threshold,
  ;; config-default.systemic_malformed_minimum_drafts, and
  ;; rule-success.FailSourceOnSystemicMalformedFraction, and
  ;; rule-failure.FailSourceOnSystemicMalformedFraction.3.
  (testing "26 unique malformed occurrences out of 50 is strictly greater than one half"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture!
       ctx 'author-systemically-malformed-population)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 50 (:drafts-produced
                     (first (:extraction-attempts
                             (first (ontology/get-source-passes ctx run-id))))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            settled?
            (h/settle-until!
             #(and (= 50 (count (projected 'get-concept-drafts ctx run-id)))
                   (= 26 (count (projected 'get-draft-quarantines ctx run-id)))
                   (= :failed
                      (:outcome
                       (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-before-replay pass
            replay
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            pass-after-replay (first (ontology/get-source-passes ctx run-id))
            drafts (projected 'get-concept-drafts ctx run-id)
            quarantines (projected 'get-draft-quarantines ctx run-id)
            reviews (projected 'get-review-cases ctx run-id)]
        (control-is (= :success (:status result)) (pr-str result))
        (control-is attempt-settled?
            "the attributed terminal child durably accounts for all 50 drafts")
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is settled? "the population policy settles through projections")
        (is (= 50 (count drafts)))
        (is (= (range 50) (sort (map :authored-ordinal drafts))))
        (is (= 50 (count (set (map :draft-id drafts))))
            "equal malformed payloads remain distinct authored occurrences")
        (is (= 26 (count quarantines)))
        (is (= 26 (count reviews)))
        (is (= :failed (:outcome pass)))
        (is (nil? (::anom/category replay)) (pr-str replay))
        (is (= pass-before-replay pass-after-replay)
            "settlement replay cannot fail an already-failed Source again")
        (control-is (= 50 (:drafts-produced
                   (first (:extraction-attempts pass)))))))))

(deftest exactly-half-malformed-does-not-trigger-systemic-source-failure
  ;; Covers rule-failure.FailSourceOnSystemicMalformedFraction.2.
  (testing "25 unique malformed occurrences out of 50 does not satisfy strict greater-than"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx 'author-half-malformed-population)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 50 (:drafts-produced
                     (first (:extraction-attempts
                             (first (ontology/get-source-passes ctx run-id))))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            settled?
            (h/settle-until!
             #(and (= 50 (count (projected 'get-concept-drafts ctx run-id)))
                   (= 25 (count (projected 'get-draft-quarantines ctx run-id))))
             :timeout-ms 5000)
            pass (first (ontology/get-source-passes ctx run-id))]
        (control-is (= :success (:status result)) (pr-str result))
        (control-is attempt-settled?)
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is settled?)
        (is (= 25 (count (projected 'get-review-cases ctx run-id))))
        (is (not= :failed (:outcome pass))
            "the strict threshold does not classify an exact half as systemic")))))

(deftest subminimum-malformed-population-remains-individually-reviewable
  ;; Covers rule-failure.FailSourceOnSystemicMalformedFraction.1.
  (testing "49 malformed occurrences cannot trigger the N >= 50 policy"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture!
       ctx 'author-subminimum-malformed-population)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 49 (:drafts-produced
                     (first (:extraction-attempts
                             (first (ontology/get-source-passes ctx run-id))))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            settled?
            (h/settle-until!
             #(= 49 (count (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            pass (first (ontology/get-source-passes ctx run-id))]
        (control-is (= :success (:status result)) (pr-str result))
        (control-is attempt-settled?)
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is settled?)
        (is (= 49 (count (projected 'get-concept-drafts ctx run-id))))
        (is (= 49 (count (projected 'get-draft-quarantines ctx run-id))))
        (is (not= :failed (:outcome pass)))))))

(deftest duplicate-value-equal-sources-are-rejected-before-run-admission
  ;; Covers rule-failure.StartCanonicalEvolutionRun.7.
  (testing "canonical admission creates no domain or ORC fact for duplicate Sources"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            command-id (random-uuid)
            before-events (vec (h/read-all-events ctx))
            result
            (ontology/run-evolution!
             ctx (assoc (run-request ontology-id command-id)
                        :sources [source source]))
            after-events (vec (h/read-all-events ctx))
            new-events (subvec after-events (count before-events))
            projected-run (ontology/get-evolver-run ctx command-id)
            projected-passes (ontology/get-source-passes ctx command-id)
            owned-event-types
            (mapv :event/type
                  (filter #(or (= command-id (:run-id %))
                               (= command-id (:evolution-run-id %)))
                          new-events))]
        (is (and (some? (::anom/category result))
                 (nil? (:run-id result))
                 (nil? projected-run)
                 (= [] projected-passes)
                 (empty? owned-event-types))
            (pr-str {:result (select-keys result [:status :run-id :trace-id])
                     :projected-run? (some? projected-run)
                     :projected-pass-count (count projected-passes)
                     :owned-event-types owned-event-types}))))))

(deftest extraction-reconciliation-refuses-an-unready-source-pass
  ;; Investigated already-covered behavior for rule-failure.ExtractDrafts.1,
  ;; rule-failure.ExtractDrafts.2, and
  ;; rule-failure.ExtractDrafts.3.
  (testing "a real attributed child cannot bypass missing Model-spec and selection prerequisites"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture!
       ctx 'author-one-wellformed-draft 'prepare-unready-extraction)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            result (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            pass-before (first (ontology/get-source-passes ctx run-id))
            pass-after (first (ontology/get-source-passes ctx run-id))
            owned-ev8-events
            (filterv
             #(and (or (= run-id (:run-id %))
                       (= (:pass-id pass-before) (:pass-id %)))
                   (some (fn [id-key] (contains? % id-key))
                         [:draft-id :quarantine-id :review-case-id
                          :contribution-id]))
             (h/read-all-events ctx))]
        (is (= :success (:status result)) (pr-str result))
        (is (not attempt-settled?)
            "the public execution-evidence boundary refuses to attribute an unselected child")
        (is (= {:model-spec nil
                :selection-recorded false
                :selected-containers []}
               (select-keys pass-before
                            [:model-spec :selection-recorded
                             :selected-containers])))
        (is (empty? (:extraction-attempts pass-before)))
        (is (empty? owned-ev8-events) (pr-str owned-ev8-events))
        (is (= pass-before pass-after)
            "rejected reconciliation mutates no Source-pass fact")))))

(deftest semantic-draft-hash-is-order-insensitive-but-content-sensitive
  ;; Covers invariant.DraftQuarantineAndContributionIdentitiesAreReplayStable.
  (testing "the public semantic hash canonicalizes map/set order but retains sequential order"
    (let [hash-boundary? (var? (ns-resolve 'ai.obney.orc.orc-service.interface
                                           'canonical-content-hash))
          a (array-map :uri "urn:ev8:hash" :attributes {:a 1 :b #{3 2}})
          b (array-map :attributes {:b #{2 3} :a 1} :uri "urn:ev8:hash")
          changed (assoc b :uri "urn:ev8:changed")
          reordered (assoc b :path [2 1])
          ordered (assoc b :path [1 2])
          hash-a (canonical-content-hash a)
          hash-b (canonical-content-hash b)
          hash-changed (canonical-content-hash changed)
          hash-reordered (canonical-content-hash reordered)
          hash-ordered (canonical-content-hash ordered)]
      (is (and hash-boundary?
               (every? string?
                       [hash-a hash-b hash-changed hash-reordered hash-ordered]))
          "the public ORC semantic SHA-256 boundary exists")
      (is (and hash-boundary? (= hash-a hash-b))
          "logically equal maps and sets have one semantic hash")
      (is (and hash-boundary? (not= hash-a hash-changed))
          "changed canonical content changes the semantic hash")
      (is (and hash-boundary? (not= hash-reordered hash-ordered))
          "sequential order remains identity-bearing"))))

(deftest attributed-draft-identity-is-independent-of-value-storage-placement
  ;; Covers invariant.DraftQuarantineAndContributionIdentitiesAreReplayStable.
  (testing "storage preserves semantic payload identity while each attempt owns a replay-stable Draft identity"
    (let [inline-run-id (random-uuid)
          file-run-id (random-uuid)
          objects (atom {})
          store (->MemoryFileStore objects)
          file-backed
          (h/with-async-test-context
            [file-ctx
             {:context {:orc/value-storage
                        {:type :file-store :prefix "ev8-storage-parity"}
                        :orc/file-store store}}]
            (reconcile-storage-parity-case! file-ctx file-run-id))
          inline
          (h/with-async-test-context [inline-ctx]
            (reconcile-storage-parity-case! inline-ctx inline-run-id))
          inline-authored (get-in inline [:logical-values :concept-drafts])
          file-authored (get-in file-backed [:logical-values :concept-drafts])
          malformed-authored (second inline-authored)
          inline-value-hash (canonical-content-hash inline-authored)
          file-value-hash (canonical-content-hash file-authored)
          malformed-payload-hash (canonical-content-hash malformed-authored)
          inline-draft (:malformed-draft inline)
          file-draft (:malformed-draft file-backed)
          inline-quarantine (:quarantine inline)
          file-quarantine (:quarantine file-backed)
          inline-write (:raw-draft-write inline)
          file-write (:raw-draft-write file-backed)
          raw-blob-hash (get-in file-write [:value-reference :content-hash])]
      (control-is (= :success (get-in inline [:result :status]))
                  (pr-str (:result inline)))
      (control-is (= :success (get-in file-backed [:result :status]))
                  (pr-str (:result file-backed)))
      (control-is (:attempt-settled? inline))
      (control-is (:attempt-settled? file-backed))
      (control-is (= inline-authored file-authored)
                  "public ORC value-log recovery preserves the logical authored vector")
      (control-is (and (contains? inline-write :value)
                       (nil? (:value-reference inline-write))))
      (control-is (and (not (contains? file-write :value))
                       (map? (:value-reference file-write))
                       (seq @objects))
                  "the second execution uses the real FileStore capability")

      (is (and (nil? (::anom/category (:reconciliation inline)))
               (nil? (::anom/category (:reconciliation file-backed))))
          "attempt-only public reconciliation succeeds in both storage contexts")
      (is (and (:projected? inline) (:projected? file-backed)))
      (is (and (every? string? [inline-value-hash file-value-hash
                                malformed-payload-hash raw-blob-hash])
               (= inline-value-hash file-value-hash))
          "storage placement does not affect the public canonical hash")
      (is (and (uuid? (:draft-id inline-draft))
               (uuid? (:draft-id file-draft))
               (not= (:draft-id inline-draft) (:draft-id file-draft)))
          "distinct attempts own distinct server-derived Draft identities")
      (is (= malformed-payload-hash
             (:payload-hash inline-quarantine)
             (:payload-hash file-quarantine))
          "projected Quarantine evidence uses the same semantic payload hash")
      (is (and (some? (:attempt-event inline))
               (some? (:attempt-event file-backed))
               (nil? (::anom/category (:replay inline)))
               (nil? (::anom/category (:replay file-backed))))
          "each real attempt event is redelivered and replayed through the attempt-only boundary")
      (is (and (:replay-settled? inline)
               (:replay-settled? file-backed)
               (= (:before-replay inline) (:after-replay inline))
               (= (:before-replay file-backed) (:after-replay file-backed)))
          "each attempt and authored ordinal retain exactly their own projected identity")
      (is (not= raw-blob-hash file-value-hash)
          "the raw persisted Nippy blob hash remains a distinct integrity contract"))))

(deftest corrupted-same-coordinate-payload-conflicts-without-mutation
  ;; Covers rule-failure.ExtractDrafts.6 and
  ;; invariant.DraftOrdinalsAreUniqueWithinAttempts.
  (testing "only the corruption guard may substitute authoritative bytes for an immutable attempt"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            first-result
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            first-settled?
            (h/settle-until!
             #(= 2 (count (projected 'get-concept-drafts ctx run-id)))
             :timeout-ms 5000)
            before {:drafts (projected 'get-concept-drafts ctx run-id)
                    :quarantines (projected 'get-draft-quarantines ctx run-id)
                    :reviews (projected 'get-review-cases ctx run-id)
                    :contributions
                    (projected 'get-accepted-draft-contributions ctx run-id)}
            resolver-call (atom nil)
            corrupt-ctx
            (assoc ctx :ontology/attributed-concept-drafts-fn
                   (fn [args]
                     (reset! resolver-call args)
                     [{:uri "urn:ev8:corrupted" :entity-type "Person"}
                      {:uri "urn:ev8:preexisting"}]))
            corrupt-result
            (invoke-public 'reconcile-attributed-concept-drafts!
                           corrupt-ctx {:attempt-id (:attempt-id attempt)})
            after {:drafts (projected 'get-concept-drafts ctx run-id)
                   :quarantines (projected 'get-draft-quarantines ctx run-id)
                   :reviews (projected 'get-review-cases ctx run-id)
                   :contributions
                   (projected 'get-accepted-draft-contributions ctx run-id)}]
        (control-is attempt-settled?)
        (is (nil? (::anom/category first-result)) (pr-str first-result))
        (is first-settled?)
        (is (= {:tenant-id (:tenant-id ctx)
                :attempt-id (:attempt-id attempt)
                :execution-trace-id (:execution-trace-id attempt)}
               @resolver-call)
            "the corruption-only capability receives exact server-owned scope")
        (is (= ::anom/conflict (::anom/category corrupt-result))
            (pr-str corrupt-result))
        (is (= before after)
            "payload drift at an existing attempt/ordinal mutates no projection")))))

(deftest authored-ordinal-fields-cannot-forge-derived-occurrence-coordinates
  ;; Covers rule-failure.ExtractDrafts.4 and
  ;; rule-failure.ExtractDrafts.5.
  (testing "zero-based vector positions override negative and colliding caller-authored ordinal fields"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx 'author-forged-ordinals)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 2 (:drafts-produced
                    (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            result
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            settled?
            (h/settle-until!
             #(= 2 (count (projected 'get-concept-drafts ctx run-id)))
             :timeout-ms 5000)
            drafts (sort-by :authored-ordinal
                            (projected 'get-concept-drafts ctx run-id))]
        (control-is attempt-settled?)
        (is (nil? (::anom/category result)) (pr-str result))
        (is settled?)
        (is (= [0 1] (mapv :authored-ordinal drafts)))
        (is (= ["urn:ev8:ordinal:first" "urn:ev8:ordinal:second"]
               (mapv :uri drafts)))
        (is (= 2 (count (set (map :draft-id drafts)))))
        (is (every? #(= (:attempt-id attempt) (:attempt %)) drafts))))))

(deftest real-t9-ambiguity-is-quarantined-without-a-judge
  ;; Covers rule-success.QuarantineIdentityReviewDraft,
  ;; rule-failure.QuarantineIdentityReviewDraft.1,
  ;; rule-failure.QuarantineIdentityReviewDraft.2,
  ;; rule-failure.QuarantineIdentityReviewDraft.3, and
  ;; rule-entity-creation.QuarantineIdentityReviewDraft.1.
  (testing "src-a/hasAuthor versus src-b/hasWriter reaches requires-review at zero LLM budget"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx 'author-t9-identity-ambiguity)
      (let [ontology-id (create-ontology! ctx)
            _ (ontology/create-concept!
               ctx ontology-id
               {:uri "src-a/hasAuthor"
                :label "hasAuthor"
                :description "links a work to its author"
                :scope :custom})
            concepts-before (ontology/get-concepts ctx ontology-id)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            result
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            settled?
            (h/settle-until!
             #(= 1 (count (projected 'get-draft-quarantines ctx run-id)))
             :timeout-ms 5000)
            draft (first (projected 'get-concept-drafts ctx run-id))
            quarantine (first (projected 'get-draft-quarantines ctx run-id))
            review (first (projected 'get-review-cases ctx run-id))]
        (control-is attempt-settled?)
        (is (nil? (::anom/category result)) (pr-str result))
        (is settled?)
        (is (= {:uri "src-b/hasWriter"
                :entity-type "Person"
                :well-formed true
                :resolution :requires-review}
               (select-keys draft
                            [:uri :entity-type :well-formed :resolution])))
        (is (= {:draft (:draft-id draft)
                :reason :identity-requires-review
                :guard-version "identity-resolution-v1"}
               (select-keys quarantine [:draft :reason :guard-version])))
        (is (= {:quarantine (:quarantine-id quarantine) :status :open}
               (select-keys review [:quarantine :status])))
        (is (= [] (projected 'get-accepted-draft-contributions ctx run-id)))
        (is (= concepts-before (ontology/get-concepts ctx ontology-id))
            "the unresolved T9 occurrence lands no Concept")))))

(deftest only-the-fully-accepted-occurrence-mints-and-contributes
  ;; Covers entity-fields.AcceptedDraftContribution,
  ;; rule-failure.MintResolvedConceptWithRevision.4 through .10, and
  ;; rule-entity-creation.MintResolvedConceptWithRevision.1.
  (testing "well-formedness, identity, quarantine, identity-input, and replay guards are occurrence scoped"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx 'author-mint-guard-population)
      (let [ontology-id (create-ontology! ctx)
            _ (ontology/create-concept!
               ctx ontology-id
               {:uri "src-a/hasAuthor"
                :label "hasAuthor"
                :description "links a work to its author"
                :scope :custom})
            concepts-before (ontology/get-concepts ctx ontology-id)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 5 (:drafts-produced
                    (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            settled?
            (h/settle-until!
             #(and (= 5 (count (projected 'get-concept-drafts ctx run-id)))
                   (= 1 (count (projected 'get-accepted-draft-contributions
                                          ctx run-id))))
             :timeout-ms 5000)
            drafts (sort-by :authored-ordinal
                            (projected 'get-concept-drafts ctx run-id))
            [accepted missing-uri missing-type missing-keying identity-review]
            drafts
            contributions
            (projected 'get-accepted-draft-contributions ctx run-id)
            quarantines (projected 'get-draft-quarantines ctx run-id)
            before-replay {:drafts drafts
                           :contributions contributions
                           :quarantines quarantines}
            replay
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            after-replay
            {:drafts (sort-by :authored-ordinal
                              (projected 'get-concept-drafts ctx run-id))
             :contributions
             (projected 'get-accepted-draft-contributions ctx run-id)
             :quarantines (projected 'get-draft-quarantines ctx run-id)}]
        (control-is attempt-settled?)
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is settled?)
        (is (= {:uri "urn:ev8:mint:accepted"
                :well-formed true
                :identity-resolved true}
               (select-keys accepted
                            [:uri :well-formed :identity-resolved])))
        (is (= {:uri nil :entity-type "Person" :well-formed false}
               (select-keys missing-uri
                            [:uri :entity-type :well-formed])))
        (is (= {:uri "urn:ev8:mint:missing-entity-type"
                :entity-type nil
                :well-formed false}
               (select-keys missing-type
                            [:uri :entity-type :well-formed])))
        (is (= {:uri "urn:ev8:mint:missing-keying"
                :keying-scheme nil
                :well-formed false}
               (select-keys missing-keying
                            [:uri :keying-scheme :well-formed])))
        (is (= {:uri "src-b/hasWriter"
                :well-formed true
                :resolution :requires-review}
               (select-keys identity-review
                            [:uri :well-formed :resolution])))
        (is (= 4 (count quarantines)))
        (is (= [(:draft-id accepted)] (mapv :draft contributions)))
        (is (= 1 (- (count (ontology/get-concepts ctx ontology-id))
                    (count concepts-before)))
            "only the fully accepted occurrence mints")
        (is (nil? (::anom/category replay)) (pr-str replay))
        (is (= before-replay after-replay)
            "an already-contributed draft cannot contribute or mint twice")))))

(deftest review-hold-is-authorized-case-scoped-and-one-per-run
  ;; Covers surface-actor.EvolutionReview,
  ;; surface-provides.EvolutionReview,
  ;; entity-fields.OntologyReviewer,
  ;; entity-relationship.ReviewCase.holds,
  ;; entity-fields.ReviewHold,
  ;; entity-optional.ReviewHold.resolved_at,
  ;; rule-success.RequestReviewHoldForRunningEvolution,
  ;; rule-failure.RequestReviewHoldForRunningEvolution.1 through .7, and
  ;; invariant.OneOutstandingReviewHoldPerRun.
  (testing "only an authorized reviewer creates one stable requested hold for a live run"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx 'author-two-malformed-drafts)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            cases-settled?
            (h/settle-until!
             #(= 2 (count (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            [case-a case-b] (projected 'get-review-cases ctx run-id)
            reviewer-id (random-uuid)
            authorization-calls (atom [])
            authorized-ctx
            (assoc ctx
                   :reviewer-id reviewer-id
                   :ontology-review-authorized?
                   (fn [request]
                     (swap! authorization-calls conj request)
                     true))
            denied
            (invoke-public 'request-review-hold!
                           ctx {:review-case-id (:review-case-id case-a)
                                :reason "inspect malformed evidence"})
            first-request
            (invoke-public 'request-review-hold!
                           authorized-ctx
                           {:review-case-id (:review-case-id case-a)
                            :reason "inspect malformed evidence"})
            duplicate-run-request
            (invoke-public 'request-review-hold!
                           authorized-ctx
                           {:review-case-id (:review-case-id case-b)
                            :reason "second case in same run"})
            settled-hold?
            (h/settle-until!
             #(= 1 (count (projected 'get-review-holds ctx run-id)))
             :timeout-ms 5000)
            hold (first (projected 'get-review-holds ctx run-id))]
        (control-is attempt-settled?)
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is cases-settled?)
        (is (= ::anom/forbidden (::anom/category denied)) (pr-str denied))
        (is (nil? (::anom/category first-request)) (pr-str first-request))
        (is (= ::anom/conflict (::anom/category duplicate-run-request))
            (pr-str duplicate-run-request))
        (is settled-hold?)
        (is (= {:review (:review-case-id case-a)
                :run run-id
                :reviewer reviewer-id
                :reason "inspect malformed evidence"
                :status :requested
                :resolved-at nil}
               (select-keys hold
                            [:review :run :reviewer :reason :status
                             :resolved-at])))
        (is (uuid? (:hold-id hold)))
        (is (string? (:requested-at hold)))
        (is (= [{:tenant-id (:tenant-id ctx)
                 :reviewer-id reviewer-id
                 :ontology-id ontology-id
                 :review-case-id (:review-case-id case-a)
                 :action :ontology/request-review-hold}
                {:tenant-id (:tenant-id ctx)
                 :reviewer-id reviewer-id
                 :ontology-id ontology-id
                 :review-case-id (:review-case-id case-b)
                 :action :ontology/request-review-hold}]
               @authorization-calls)
            "authorization is called exactly once per authenticated command")))))

(deftest dismissal-is-authorized-and-closes-only-the-exact-open-case
  ;; Covers rule-success.DismissOpenReviewCase,
  ;; rule-failure.DismissOpenReviewCase.1,
  ;; rule-failure.DismissOpenReviewCase.2, and
  ;; invariant.QuarantineEvidenceStaysInAttributedScope.
  (testing "dismissal preserves quarantine and cannot cross tenant or Review-case scope"
    (h/with-async-test-context [ctx]
      (publish-malformed-extraction-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            _ (ontology/run-evolution! ctx (run-request ontology-id run-id))
            attempt-settled?
            (h/settle-until!
             #(= 1 (count (:extraction-attempts
                           (first (ontology/get-source-passes ctx run-id)))))
             :timeout-ms 5000)
            attempt (first (:extraction-attempts
                            (first (ontology/get-source-passes ctx run-id))))
            reconciliation
            (invoke-public 'reconcile-attributed-concept-drafts!
                           ctx {:attempt-id (:attempt-id attempt)})
            case-settled?
            (h/settle-until!
             #(= 1 (count (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            review-before (first (projected 'get-review-cases ctx run-id))
            quarantine-before (first (projected 'get-draft-quarantines ctx run-id))
            reviewer-id (random-uuid)
            authorization-calls (atom [])
            authorized-ctx
            (assoc ctx
                   :reviewer-id reviewer-id
                   :ontology-review-authorized?
                   (fn [request]
                     (swap! authorization-calls conj request)
                     true))
            denied
            (invoke-public 'dismiss-review-case!
                           ctx {:review-case-id (:review-case-id review-before)
                                :reason "evidence is intentionally excluded"})
            dismissed
            (invoke-public 'dismiss-review-case!
                           authorized-ctx
                           {:review-case-id (:review-case-id review-before)
                            :reason "evidence is intentionally excluded"})
            settled-dismissal?
            (h/settle-until!
             #(= :dismissed
                 (:status (first (projected 'get-review-cases ctx run-id))))
             :timeout-ms 5000)
            review-after (first (projected 'get-review-cases ctx run-id))
            quarantine-after (first (projected 'get-draft-quarantines ctx run-id))
            repeated
            (invoke-public 'dismiss-review-case!
                           authorized-ctx
                           {:review-case-id (:review-case-id review-before)
                            :reason "second decision is forbidden"})]
        (control-is attempt-settled?)
        (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
        (is case-settled?)
        (is (= ::anom/forbidden (::anom/category denied)) (pr-str denied))
        (is (nil? (::anom/category dismissed)) (pr-str dismissed))
        (is settled-dismissal?)
        (is (= {:status :dismissed
                :resolution "evidence is intentionally excluded"
                :decided-by reviewer-id}
               (select-keys review-after [:status :resolution :decided-by])))
        (is (string? (:resolved-at review-after)))
        (is (= quarantine-before quarantine-after)
            "dismissal changes no attributed quarantine evidence")
        (is (= ::anom/conflict (::anom/category repeated)) (pr-str repeated))
        (is (= [{:tenant-id (:tenant-id ctx)
                 :reviewer-id reviewer-id
                 :ontology-id ontology-id
                 :review-case-id (:review-case-id review-before)
                 :action :ontology/dismiss-review-case}
                {:tenant-id (:tenant-id ctx)
                 :reviewer-id reviewer-id
                 :ontology-id ontology-id
                 :review-case-id (:review-case-id review-before)
                 :action :ontology/dismiss-review-case}]
               @authorization-calls))))))

(deftest cooperative-checkpoint-confirms-the-exact-review-hold-and-terminalizes-the-run
  ;; Covers surface-actor.EvolutionReviewExecutionEvidence,
  ;; surface-provides.EvolutionReviewExecutionEvidence,
  ;; surface-exposure.EvolutionReviewExecutionEvidence,
  ;; enum-comparable.TerminationReason,
  ;; enum-comparable.ReviewHoldStatus,
  ;; rule-success.TerminalizeEvolutionForConfirmedReviewHold,
  ;; rule-failure.TerminalizeEvolutionForConfirmedReviewHold.1 through .7,
  ;; invariant.ReviewWaitingOwnsNoResumableExecution, and
  ;; invariant.BlockedEvolutionRequiresResumableFrontier.
  (testing "the public checkpoint, not the command, emits exact correlated ORC block evidence"
    (h/with-async-test-context [ctx]
      (publish-cooperative-review-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            _ (swap! review-barriers assoc run-id
                     {:reached reached :release release})
            run-future
            (future (ontology/run-evolution!
                     ctx (run-request ontology-id run-id)))
            barrier-reached? (.await reached 10 TimeUnit/SECONDS)
            case-settled?
            (h/settle-until!
             #(= 1 (count (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            review (first (projected 'get-review-cases ctx run-id))
            reviewer-id (random-uuid)
            auth-call (atom nil)
            authorized-ctx
            (assoc ctx
                   :reviewer-id reviewer-id
                   :ontology-review-authorized?
                   (fn [request]
                     (reset! auth-call request)
                     true))
            hold-result
            (invoke-public 'request-review-hold!
                           authorized-ctx
                           {:review-case-id (:review-case-id review)
                            :reason "pause at the deterministic boundary"})
            requested-hold-settled?
            (h/settle-until!
             #(= :requested
                 (:status (first (projected 'get-review-holds ctx run-id))))
             :timeout-ms 5000)
            requested-hold (first (projected 'get-review-holds ctx run-id))
            _ (.countDown release)
            result (deref run-future 15000 ::run-timeout)
            confirmed-settled?
            (h/settle-until!
             #(let [run (ontology/get-evolver-run ctx run-id)
                    hold (first (projected 'get-review-holds ctx run-id))]
                (and (= :terminal (:lifecycle run))
                     (= :review-required (:termination-reason run))
                     (= :confirmed (:status hold))))
             :timeout-ms 5000)
            run (ontology/get-evolver-run ctx run-id)
            hold (first (projected 'get-review-holds ctx run-id))]
        (swap! review-barriers dissoc run-id)
        (control-is barrier-reached? "the root is live immediately before the checkpoint")
        (is case-settled? "reconciliation opened the real case before the barrier")
        (is (nil? (::anom/category hold-result)) (pr-str hold-result))
        (is requested-hold-settled?)
        (is (= :blocked (:status result)) (pr-str result))
        (is (= {:kind :ontology-review-hold
                :run-id run-id
                :review-case-id (:review-case-id review)
                :hold-id (:hold-id requested-hold)}
               (:block-payload result)))
        (is confirmed-settled?)
        (is (= {:lifecycle :terminal
                :termination-reason :review-required
                :failed-stage nil}
               (select-keys run
                            [:lifecycle :termination-reason :failed-stage])))
        (is (#{:partial :failed} (:outcome run)))
        (is (string? (:completed-at run)))
        (is (= {:review (:review-case-id review)
                :run run-id
                :status :confirmed}
               (select-keys hold [:review :run :status])))
        (is (string? (:resolved-at hold)))
        (is (= {:tenant-id (:tenant-id ctx)
                :reviewer-id reviewer-id
                :ontology-id ontology-id
                :review-case-id (:review-case-id review)
                :action :ontology/request-review-hold}
               @auth-call))))))

(deftest authorized-correction-owns-a-fresh-run-budget-source-and-replay-identity
  ;; Covers enum-comparable.ReviewCorrectionStatus,
  ;; entity-relationship.ReviewCase.corrections,
  ;; entity-fields.ReviewCorrection,
  ;; entity-optional.ReviewCorrection.completed_at,
  ;; rule-success.StartAuthorizedCorrectiveEvolution,
  ;; rule-failure.StartAuthorizedCorrectiveEvolution.1 through .13,
  ;; rule-entity-creation.StartAuthorizedCorrectiveEvolution.1,
  ;; invariant.CorrectiveRunsNeverRewriteOriginalHistory, and
  ;; invariant.EvolverRunSourcesAreUnique.
  (testing "approval starts one distinct corrective run from a replacement Source and explicit fresh budget"
    (h/with-async-test-context [ctx]
      (publish-cooperative-review-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            second-source {:type :csv :path "fixtures/ev8-other.csv"}
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            _ (swap! review-barriers assoc run-id
                     {:reached reached :release release})
            run-future
            (future
              (ontology/run-evolution!
               ctx (assoc (run-request ontology-id run-id)
                          :sources [source second-source])))
            barrier-reached? (.await reached 10 TimeUnit/SECONDS)
            case-settled?
            (h/settle-until!
             #(= 1 (count (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            review (first (projected 'get-review-cases ctx run-id))
            reviewer-id (random-uuid)
            authorization-calls (atom [])
            authorized-ctx
            (assoc ctx
                   :reviewer-id reviewer-id
                   :ontology-review-authorized?
                   (fn [request]
                     (swap! authorization-calls conj request)
                     true))
            hold-result
            (invoke-public 'request-review-hold!
                           authorized-ctx
                           {:review-case-id (:review-case-id review)
                            :reason "correct the attributed source"})
            hold-settled?
            (h/settle-until!
             #(= :requested
                 (:status (first (projected 'get-review-holds ctx run-id))))
             :timeout-ms 5000)
            _ (.countDown release)
            original-result (deref run-future 15000 ::run-timeout)
            original-terminal?
            (h/settle-until!
             #(= :review-required
                 (:termination-reason
                  (ontology/get-evolver-run ctx run-id)))
             :timeout-ms 5000)
            original-before (ontology/get-evolver-run ctx run-id)
            approval-id (random-uuid)
            corrected-source {:type :csv :path "fixtures/ev8-corrected.csv"}
            fresh-budget
            {:limits [{:dimension :model-calls
                       :amount 2
                       :enforcement :enforced}]}
            denied
            (invoke-public 'approve-review-correction!
                           ctx {:review-case-id (:review-case-id review)
                                :approval-id (random-uuid)
                                :corrected-source corrected-source
                                :fresh-budget fresh-budget})
            invalid-results
            [(invoke-public 'approve-review-correction!
                            authorized-ctx
                            {:review-case-id (:review-case-id review)
                             :approval-id (random-uuid)
                             :corrected-source source
                             :fresh-budget fresh-budget})
             (invoke-public 'approve-review-correction!
                            authorized-ctx
                            {:review-case-id (:review-case-id review)
                             :approval-id (random-uuid)
                             :corrected-source second-source
                             :fresh-budget fresh-budget})
             (invoke-public 'approve-review-correction!
                            authorized-ctx
                            {:review-case-id (:review-case-id review)
                             :approval-id (random-uuid)
                             :corrected-source corrected-source
                             :fresh-budget
                             {:limits [{:dimension :model-calls
                                        :amount 0
                                        :enforcement :enforced}]}})
             (invoke-public 'approve-review-correction!
                            authorized-ctx
                            {:review-case-id (:review-case-id review)
                             :approval-id (random-uuid)
                             :corrected-source corrected-source
                             :fresh-budget
                             {:limits [{:dimension :model-calls
                                        :amount 1
                                        :enforcement :enforced}
                                       {:dimension :model-calls
                                        :amount 1
                                        :enforcement :enforced}]}})]
            approved
            (invoke-public 'approve-review-correction!
                           authorized-ctx
                           {:review-case-id (:review-case-id review)
                            :approval-id approval-id
                            :corrected-source corrected-source
                            :fresh-budget fresh-budget})
            correction-settled?
            (h/settle-until!
             #(= 1 (count (projected 'get-review-corrections ctx run-id)))
             :timeout-ms 5000)
            correction (first (projected 'get-review-corrections ctx run-id))
            corrective-run
            (ontology/get-evolver-run ctx (:corrective-run correction))
            replay
            (invoke-public 'approve-review-correction!
                           authorized-ctx
                           {:review-case-id (:review-case-id review)
                            :approval-id approval-id
                            :corrected-source corrected-source
                            :fresh-budget fresh-budget})
            second-active
            (invoke-public 'approve-review-correction!
                           authorized-ctx
                           {:review-case-id (:review-case-id review)
                            :approval-id (random-uuid)
                            :corrected-source
                            {:type :csv :path "fixtures/ev8-corrected-again.csv"}
                            :fresh-budget fresh-budget})]
        (swap! review-barriers dissoc run-id)
        (control-is barrier-reached?)
        (is case-settled?)
        (is (nil? (::anom/category hold-result)) (pr-str hold-result))
        (is hold-settled?)
        (is (= :blocked (:status original-result)) (pr-str original-result))
        (is original-terminal?)
        (is (= ::anom/forbidden (::anom/category denied)) (pr-str denied))
        (is (every? domain-rejection? invalid-results)
            (pr-str invalid-results))
        (is (nil? (::anom/category approved)) (pr-str approved))
        (is correction-settled?)
        (is (= {:review (:review-case-id review)
                :reviewer reviewer-id
                :corrected-source corrected-source
                :fresh-budget fresh-budget
                :status :active
                :completed-at nil}
               (select-keys correction
                            [:review :reviewer :corrected-source :fresh-budget
                             :status :completed-at])))
        (is (uuid? (:correction-id correction)))
        (is (string? (:authorized-at correction)))
        (is (and (not (contains? correction ::missing-public-boundary))
                 (not= run-id (:corrective-run correction))))
        (is (= [corrected-source second-source] (:sources corrective-run)))
        (is (= fresh-budget (:budget corrective-run)))
        (is (= original-before (ontology/get-evolver-run ctx run-id))
            "corrective creation cannot rewrite original terminal history")
        (is (nil? (::anom/category replay)) (pr-str replay))
        (is (= 1 (count (projected 'get-review-corrections ctx run-id)))
            "approval replay creates no second correction")
        (is (domain-rejection? second-active) (pr-str second-active))
        (is (some #(= :ontology/approve-review-correction (:action %))
                  @authorization-calls))))))

(deftest review-hold-request-after-a-real-terminal-run-is-rejected-without-a-hold
  ;; Covers rule-success.RejectReviewHoldAfterEvolutionFinished and
  ;; rule-failure.RejectReviewHoldAfterEvolutionFinished.1.
  (testing "a real terminal account wins before a later Review-hold request"
    (h/with-async-test-context [ctx]
      (publish-cooperative-review-fixture! ctx)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            _ (swap! review-barriers assoc run-id
                     {:reached reached :release release})
            run-future
            (future (ontology/run-evolution!
                     ctx (run-request ontology-id run-id)))
            barrier-reached? (.await reached 10 TimeUnit/SECONDS)
            case-settled?
            (h/settle-until!
             #(= 1 (count (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            review (first (projected 'get-review-cases ctx run-id))
            cancellation
            (ontology/cancel-evolution-run!
             ctx {:command/id (random-uuid) :run-id run-id})
            _ (.countDown release)
            _ (deref run-future 15000 ::run-timeout)
            terminal?
            (h/settle-until!
             #(= :terminal (:lifecycle
                             (ontology/get-evolver-run ctx run-id)))
             :timeout-ms 5000)
            reviewer-id (random-uuid)
            authorized-ctx
            (assoc ctx
                   :reviewer-id reviewer-id
                   :ontology-review-authorized? (constantly true))
            request
            (invoke-public 'request-review-hold!
                           authorized-ctx
                           {:review-case-id (:review-case-id review)
                            :reason "too late"})]
        (swap! review-barriers dissoc run-id)
        (control-is barrier-reached?)
        (is case-settled?)
        (control-is (nil? (::anom/category cancellation)) (pr-str cancellation))
        (control-is terminal?)
        (is (= :run-already-finished (:reason request)) (pr-str request))
        (is (= [] (projected 'get-review-holds ctx run-id)))))))

(deftest accepted-review-hold-after-checkpoint-loses-to-natural-completion
  ;; Covers rule-success.RecordReviewHoldLostRace and
  ;; rule-failure.RecordReviewHoldLostRace.1 through .5.
  (testing "a requested hold accepted after the checkpoint preserves natural terminal history"
    (h/with-async-test-context [ctx]
      (publish-cooperative-review-fixture! ctx :after-checkpoint)
      (let [ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            _ (swap! review-barriers assoc run-id
                     {:reached reached :release release})
            run-future
            (future (ontology/run-evolution!
                     ctx (run-request ontology-id run-id)))
            after-checkpoint? (.await reached 10 TimeUnit/SECONDS)
            case-settled?
            (h/settle-until!
             #(= 1 (count (projected 'get-review-cases ctx run-id)))
             :timeout-ms 5000)
            review (first (projected 'get-review-cases ctx run-id))
            reviewer-id (random-uuid)
            authorized-ctx
            (assoc ctx
                   :reviewer-id reviewer-id
                   :ontology-review-authorized? (constantly true))
            request
            (invoke-public 'request-review-hold!
                           authorized-ctx
                           {:review-case-id (:review-case-id review)
                            :reason "accepted after checkpoint"})
            requested?
            (h/settle-until!
             #(= :requested
                 (:status (first (projected 'get-review-holds ctx run-id))))
             :timeout-ms 5000)
            _ (.countDown release)
            result (deref run-future 15000 ::run-timeout)
            lost-race?
            (h/settle-until!
             #(let [run (ontology/get-evolver-run ctx run-id)
                    hold (first (projected 'get-review-holds ctx run-id))]
                (and (= :terminal (:lifecycle run))
                     (not= :review-required (:termination-reason run))
                     (= :lost-race (:status hold))))
             :timeout-ms 5000)
            run-before-replay (ontology/get-evolver-run ctx run-id)
            hold-before-replay (first (projected 'get-review-holds ctx run-id))
            review-after (first (projected 'get-review-cases ctx run-id))
            terminal-event
            (last (filter #(and (= (:trace-id result) (:tick-id %))
                                (contains? #{:sheet/tree-tick-completed
                                             :sheet/tick-completed}
                                           (:event/type %)))
                          (h/read-all-events ctx)))
            _ (redeliver! ctx terminal-event)
            replay-stable?
            (h/settle-until!
             #(and (= run-before-replay
                      (ontology/get-evolver-run ctx run-id))
                   (= hold-before-replay
                      (first (projected 'get-review-holds ctx run-id))))
             :timeout-ms 5000)]
        (swap! review-barriers dissoc run-id)
        (is after-checkpoint? "the accepted hold is durably after checkpoint observation")
        (is case-settled?)
        (is (nil? (::anom/category request)) (pr-str request))
        (is requested?)
        (is (= :success (:status result)) (pr-str result))
        (is lost-race?)
        (is (some? terminal-event) "the real linked terminal event is replayable")
        (is (= :lost-race (:status hold-before-replay)))
        (is (string? (:resolved-at hold-before-replay)))
        (is (= :open (:status review-after))
            "the Review case remains independently open")
        (is replay-stable? "terminal evidence replay changes no run or hold")))))

(deftest exact-accepted-corrective-terminal-resolves-the-owning-review-case
  ;; Covers enum-comparable.ReviewStatus,
  ;; rule-success.ResolveReviewCaseAfterAcceptedCorrection,
  ;; rule-failure.ResolveReviewCaseAfterAcceptedCorrection.1 through .8, and
  ;; invariant.ResolvedReviewRequiresAcceptedCorrection.
  (testing "only the exact linked reconciled complete corrective run resolves its case"
    (h/with-async-test-context [ctx]
      (let [{:keys [original-run-id barrier-reached? case-settled? review
                    reviewer-id hold-result hold-settled? original-result
                    original-terminal? original-before quarantine-before
                    approval correction-settled? correction]}
            (start-corrective-fixture! ctx 'author-one-wellformed-draft)
            corrective-run-id (:corrective-run correction)
            resolved?
            (h/settle-until!
             #(let [case (first (projected 'get-review-cases
                                           ctx original-run-id))
                    current (first (projected 'get-review-corrections
                                              ctx original-run-id))
                    corrective (ontology/get-evolver-run ctx corrective-run-id)]
                (and (= :complete (:outcome corrective))
                     (= :accepted (:status current))
                     (= :resolved (:status case))))
             :timeout-ms 10000)
            review-after (first (projected 'get-review-cases ctx original-run-id))
            correction-after
            (first (projected 'get-review-corrections ctx original-run-id))
            corrective-run (ontology/get-evolver-run ctx corrective-run-id)
            terminal-event
            (last (filter #(and (= (:execution-trace-id corrective-run)
                                  (:tick-id %))
                                (contains? #{:sheet/tree-tick-completed
                                             :sheet/tick-completed}
                                           (:event/type %)))
                          (h/read-all-events ctx)))
            before-replay {:review review-after
                           :correction correction-after}
            _ (redeliver! ctx terminal-event)
            after-replay
            {:review (first (projected 'get-review-cases ctx original-run-id))
             :correction
             (first (projected 'get-review-corrections ctx original-run-id))}]
        (control-is barrier-reached?)
        (is case-settled?)
        (is (nil? (::anom/category hold-result)) (pr-str hold-result))
        (is hold-settled?)
        (is (= :blocked (:status original-result)) (pr-str original-result))
        (is original-terminal?)
        (is (nil? (::anom/category approval)) (pr-str approval))
        (is correction-settled?)
        (is resolved?)
        (is (= {:status :accepted}
               (select-keys correction-after [:status])))
        (is (string? (:completed-at correction-after)))
        (is (= {:status :resolved
                :resolution :correction-accepted
                :decided-by reviewer-id}
               (select-keys review-after
                            [:status :resolution :decided-by])))
        (is (string? (:resolved-at review-after)))
        (is (= (:correction-id correction)
               (:correction-id correction-after)))
        (is (= original-before
               (ontology/get-evolver-run ctx original-run-id)))
        (is (= quarantine-before
               (first (projected 'get-draft-quarantines
                                 ctx original-run-id))))
        (is (some? terminal-event))
        (is (= before-replay after-replay)
            "exact corrective terminal replay is idempotent")))))

(deftest exact-unsuccessful-corrective-terminal-reopens-with-immutable-history
  ;; Covers rule-success.ReopenReviewCaseAfterUnsuccessfulCorrection and
  ;; rule-failure.ReopenReviewCaseAfterUnsuccessfulCorrection.1 through .8.
  (testing "the exact linked non-complete correction reopens without deleting either attempt"
    (h/with-async-test-context [ctx]
      (let [{:keys [original-run-id barrier-reached? case-settled?
                    hold-result hold-settled? original-result
                    original-terminal? original-before quarantine-before
                    approval correction-settled? correction]}
            (start-corrective-fixture! ctx 'author-one-incomplete-draft)
            corrective-run-id (:corrective-run correction)
            reopened?
            (h/settle-until!
             #(let [case (first (projected 'get-review-cases
                                           ctx original-run-id))
                    current (first (projected 'get-review-corrections
                                              ctx original-run-id))
                    corrective (ontology/get-evolver-run ctx corrective-run-id)]
                (and (= :terminal (:lifecycle corrective))
                     (not= :complete (:outcome corrective))
                     (= :unsuccessful (:status current))
                     (= :open (:status case))))
             :timeout-ms 10000)
            review-after (first (projected 'get-review-cases ctx original-run-id))
            correction-after
            (first (projected 'get-review-corrections ctx original-run-id))
            corrective-run (ontology/get-evolver-run ctx corrective-run-id)
            correction-count
            (count (projected 'get-review-corrections ctx original-run-id))]
        (control-is barrier-reached?)
        (is case-settled?)
        (is (nil? (::anom/category hold-result)) (pr-str hold-result))
        (is hold-settled?)
        (is (= :blocked (:status original-result)) (pr-str original-result))
        (is original-terminal?)
        (is (nil? (::anom/category approval)) (pr-str approval))
        (is correction-settled?)
        (is reopened?)
        (is (= :unsuccessful (:status correction-after)))
        (is (string? (:completed-at correction-after)))
        (is (= :open (:status review-after)))
        (is (= 1 correction-count)
            "unsuccessful work remains as immutable Review history")
        (is (= original-before
               (ontology/get-evolver-run ctx original-run-id)))
        (is (= quarantine-before
               (first (projected 'get-draft-quarantines
                                 ctx original-run-id))))
        (is (= corrective-run-id (:run-id corrective-run)))))))
