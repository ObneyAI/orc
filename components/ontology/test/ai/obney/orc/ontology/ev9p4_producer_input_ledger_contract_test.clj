(ns ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test
  "EV-9P4 propagated public integration contract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium. This tracer owns exactly the four
   EV-9P4 obligations below and deliberately calls the ratified public ledger
   query directly. Missing production code is therefore a compile RED, never a
   reflected lookup, private read-model call, or sentinel false green."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.file-store.interface :as file-store]
            [ai.obney.orc.file-store-local.interface]
            [ai.obney.orc.ontology.core.central-evolver :as evolver]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [taoensso.nippy :as nippy])
  (:import (java.nio.file Files Path Paths StandardCopyOption)
           (java.security MessageDigest)
           (java.util Base64 UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(def ev9p4-obligations
  ["enum-comparable.ProducerInputKind"
   "value-equality.ProducerInputLedgerEntry"
   "entity-fields.ProducerInputLedgerEntry"
   "invariant.ProducerInputLedgerOrderAndGroupingAreCanonical"])

(def ledger-version "producer-input-ledger-v1")
(def canonical-payload-prefix "base64:nippy-canonical-v1:")
(def ledger-fields
  #{:kind :canonical-payload :semantic-payload-hash
    :occurrence-references :eligible :ineligibility-reason})
(def ledger-kinds
  #{:accepted-concept :attributed-relationship :candidate-axiom})

(def sources
  [{:type :csv :path "fixtures/ev9p4-first.csv"}
   {:type :csv :path "fixtures/ev9p4-second.csv"}])
(def selected-containers
  [{:name "alpha" :path "alpha.csv" :shape :table}
   {:name "beta" :path "beta.csv" :shape :table}])
(def budget
  {:limits [{:dimension :model-calls :amount 8 :enforcement :enforced}]})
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
   :embed-fields ["label"]
   :linking-keys []})

(def candidate-a
  {:kind :functional-property :property "person/id"
   :rationale "Each row has one person identifier."})
(def candidate-b
  {:kind :subclass-of :subject "Researcher" :object "Person"
   :rationale "Every researcher is a person."})

(def relationship-a
  {:source-uri "urn:ev9p4:person:a"
   :target-uri "urn:ev9p4:person:b"
   :predicate "knows"})
(def relationship-b
  {:source-uri "urn:ev9p4:person:a"
   :target-uri "urn:ev9p4:person:b"
   :predicate "collaborates-with"})
(def invalid-relationship
  {:source-uri "urn:ev9p4:person:a"
   :target-uri "urn:ev9p4:person:b"})

(def extraction-fixtures
  {:first-alpha-1
   {:concept-drafts
    [{:uri "urn:ev9p4:concept:first-alpha-1"
      :entity-type "Person"
      :label "First Alpha One"
      :description "Immutable creation description A1"}]
    :relationship-drafts [relationship-a relationship-b]}
   :first-alpha-2
   {:concept-drafts
    ;; This is a distinct accepted contribution occurrence at a later attempt
    ;; coordinate, but its immutable eight-field concept-created semantics are
    ;; exactly value-equal to first-alpha-1. The ledger must group both refs.
    [{:uri "urn:ev9p4:concept:first-alpha-1"
      :entity-type "Person"
      :label "First Alpha One"
      :description "Immutable creation description A1"}]
    ;; The second malformed occurrence is value-equal to the beta occurrence
    ;; below but has a distinct Container/attempt/ordinal coordinate. The
    ;; ledger must retain two individual ineligible rows, never one group.
    :relationship-drafts [relationship-a invalid-relationship]}
   :first-beta
   {:concept-drafts
    [{:uri "urn:ev9p4:concept:first-beta"
      :entity-type "Person"
      :label "First Beta"
      :description "Immutable creation description B"}]
    :relationship-drafts [invalid-relationship]}
   :second-alpha
   {:concept-drafts
    [{:uri "urn:ev9p4:concept:second-alpha"
      :entity-type "Person"
      :label "Second Alpha"
      :description "Immutable creation description second"}]
    :relationship-drafts
    [{:source-uri "urn:ev9p4:second:a"
      :target-uri "urn:ev9p4:second:b"
      :predicate "precedes"}]}})

(def model-candidates
  {:first [candidate-a candidate-a candidate-b]
   :second [{:kind :inverse-property
             :property "parent-of"
             :inverse "child-of"
             :rationale "Second Source candidate."}]})

;; Independent canonical-v1 oracle. It never calls the production encoder or
;; hash function under test.
(declare oracle-canonical-value)

(defn- oracle-sort-key [value]
  (.encodeToString (Base64/getEncoder) (nippy/freeze value)))

(defn- oracle-map-entries [value]
  (let [entries (mapv (fn [[k v]]
                        [(oracle-canonical-value k)
                         (oracle-canonical-value v)])
                      value)]
    (->> entries
         (group-by (comp oracle-sort-key first))
         (sort-by key)
         (mapcat (fn [[_ same-key]]
                   (if (next same-key)
                     (sort-by oracle-sort-key same-key)
                     same-key)))
         vec)))

(defn- oracle-canonical-value [value]
  (cond
    (record? value) [:record (.getName (class value))
                     (oracle-map-entries value)]
    (map? value) [:map (oracle-map-entries value)]
    (set? value) [:set (->> value (map oracle-canonical-value)
                            (sort-by oracle-sort-key) vec)]
    (map-entry? value) [:map-entry (mapv oracle-canonical-value value)]
    (vector? value) [:vector (mapv oracle-canonical-value value)]
    (list? value) [:list (mapv oracle-canonical-value value)]
    (sequential? value) [:sequential (mapv oracle-canonical-value value)]
    :else [:scalar value]))

(defn- oracle-bytes [value]
  (nippy/freeze (oracle-canonical-value value)))

(defn- lowercase-hex [^bytes value]
  (apply str (map #(format "%02x" (bit-and (int %) 0xff)) value)))

(defn- oracle-hash [value]
  (str "sha256:"
       (lowercase-hex
        (.digest (MessageDigest/getInstance "SHA-256")
                 (oracle-bytes value)))))

(defn- oracle-framed-payload [value]
  (str canonical-payload-prefix
       (.encodeToString (Base64/getEncoder) (oracle-bytes value))))

(defn- oracle-native-value [[tag & values]]
  (let [value (first values)]
    (case tag
      :scalar value
      :map (into {} (map (fn [[k v]]
                           [(oracle-native-value k) (oracle-native-value v)]))
                 value)
      :vector (mapv oracle-native-value value)
      :list (apply list (map oracle-native-value value))
      :sequential (mapv oracle-native-value value)
      :set (set (map oracle-native-value value))
      :map-entry (mapv oracle-native-value value)
      :record (into {} (map (fn [[k v]]
                              [(oracle-native-value k)
                               (oracle-native-value v)]))
                    (second values)))))

(defn- oracle-unframe-payload [payload]
  (is (str/starts-with? payload canonical-payload-prefix)
      (str "expected canonical payload frame: " payload))
  (let [encoded (subs payload (count canonical-payload-prefix))
        bytes (.decode (Base64/getDecoder) encoded)]
    (-> bytes
        nippy/thaw
        oracle-native-value)))

(def collision-hash
  (str "sha256:" (apply str (repeat 64 "c"))))

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defonce ^:private root-gates (atom {}))

(defn hold-root [{:keys [inputs]}]
  (let [{:keys [reached release]} (get @root-gates (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:root-released true}))

(defn author-model-output [{:keys [inputs]}]
  (let [fixture-key (:fixture-key inputs)]
    {:source-pass-id (:source-pass-id inputs)
     :reasoning "Fixture reasoning is not ledger evidence."
     :model-spec accepted-model-spec
     :candidate-axioms {:axioms (get model-candidates fixture-key)}}))

(defn accept-and-record-model-output [{:keys [inputs] :as ctx}]
  (let [reconciled
        (evolver/reconcile-carry-forward-model-spec-node
         {:inputs {:prior-model-spec-revision nil
                   :model-spec (:model-spec inputs)
                   :carry-forward-decisions []
                   :keying-proposal-intents []
                   :vocabulary nil
                   :landed-model-spec nil
                   :landed-types #{}}})
        canonicalized
        (evolver/canonicalize-model-spec-node
         {:inputs {:model-spec (:model-spec reconciled)
                   :graph-context nil}})
        accepted (merge reconciled canonicalized)
        revision
        (evolver/record-model-spec-revision!
         ctx (:ontology-id inputs) (:source inputs) (:model-spec accepted))]
    (when-not (:recorded? revision)
      (throw (ex-info "Model-spec revision was not recorded" revision)))
    (merge
     (select-keys inputs [:source-pass-id :authored-execution-trace-id])
     (select-keys accepted [:model-spec :carry-forward-reconciled?
                            :carry-forward-status])
     {:model-spec-revision-id (:revision-id revision)})))

(defn author-extraction [{:keys [inputs]}]
  (merge (get extraction-fixtures (:fixture-key inputs))
         (select-keys inputs [:source-pass-id :container-key
                              :model-spec-revision-id :model-spec])))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-fixtures! [ctx fixture-seed]
  (let [author
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ontology-evolution/ev9p4-author/" fixture-seed)
          (orc/blackboard
           {:source-pass-id :uuid :fixture-key :keyword :reasoning :string
            :model-spec model/model-spec-contract-schema
            :candidate-axioms model/candidate-axioms-schema})
          (orc/code "author Model inputs"
            :fn "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/author-model-output"
            :reads [:source-pass-id :fixture-key]
            :writes [:source-pass-id :reasoning :model-spec
                     :candidate-axioms])))
        acceptance
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ontology-evolution/ev9p4-acceptance/" fixture-seed)
          (orc/blackboard
           {:source-pass-id :uuid :authored-execution-trace-id :uuid
            :ontology-id :uuid :source schemas/registered-source
            :model-spec model/model-spec-contract-schema
            :model-spec-revision-id :uuid
            :carry-forward-reconciled? :boolean
            :carry-forward-status :keyword})
          (orc/code "accept and record Model inputs"
            :fn "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/accept-and-record-model-output"
            :reads [:source-pass-id :authored-execution-trace-id
                    :ontology-id :source :model-spec]
            :writes [:source-pass-id :authored-execution-trace-id
                     :model-spec :model-spec-revision-id
                     :carry-forward-reconciled? :carry-forward-status])))
        extraction
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ontology-evolution/ev9p4-extraction/" fixture-seed)
          (orc/blackboard
           {:source-pass-id :uuid :container-key :string :fixture-key :keyword
            :model-spec-revision-id :uuid
            :model-spec model/model-spec-contract-schema
            :concept-drafts extract/concept-drafts-schema
            :relationship-drafts extract/relationship-drafts-schema})
          (orc/code "author attributed extraction inputs"
            :fn "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/author-extraction"
            :reads [:source-pass-id :container-key :fixture-key
                    :model-spec-revision-id :model-spec]
            :writes [:source-pass-id :container-key :model-spec-revision-id
                     :model-spec :concept-drafts :relationship-drafts])))
        root
        (orc/build-workflow!
         ctx
         (orc/workflow
          ontology/canonical-evolution-workflow-name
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
            :root-released :boolean})
          (orc/code "hold canonical Evolution root"
            :fn "ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test/hold-root"
            :reads [:evolution-run-id]
            :writes [:root-released])))]
    (doseq [[sheet-id description]
            [[author "EV-9P4 Model author"]
             [acceptance "EV-9P4 Model acceptance"]
             [extraction "EV-9P4 extraction"]
             [root "EV-9P4 held root"]]]
      (publish! ctx sheet-id description))
    {:author author :acceptance acceptance :extraction extraction :root root}))

(defn- start-held-run! [ctx ontology-id run-id]
  (let [reached (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! root-gates assoc run-id {:reached reached :release release})
        execution
        (future
          (ontology/run-evolution!
           ctx {:command/id run-id
                :ontology-id ontology-id
                :goal "Build one canonical Producer input ledger"
                :sources sources
                :budget budget
                :retrieval-profile retrieval-profile
                :mandatory-stages mandatory-stages
                :max-container-extraction-attempts 3}))
        linked?
        (h/settle-until!
         #(and (uuid? (:execution-trace-id
                       (ontology/get-evolver-run ctx run-id)))
               (= 2 (count (ontology/get-source-passes ctx run-id))))
         :timeout-ms 5000)
        reached? (.await reached 5 TimeUnit/SECONDS)]
    {:run-id run-id :execution execution :release release
     :linked? linked? :reached? reached?}))

(defn- release-run! [{:keys [run-id execution release]}]
  (when release (.countDown ^CountDownLatch release))
  (when execution (deref execution 10000 ::run-timeout))
  (swap! root-gates dissoc run-id))

(defn- all-events [ctx]
  (vec (h/read-all-events ctx)))

(defn- execute-model-intake!
  [ctx {:keys [author acceptance]} run pass fixture-key]
  (let [pass-id (:pass-id pass)
        root-trace (:execution-trace-id run)
        authored-id (stable-uuid [fixture-key :authored])
        acceptance-id (stable-uuid [fixture-key :acceptance])
        authored
        (orc/execute ctx author
                     {:source-pass-id pass-id :fixture-key fixture-key}
                     :tick-id authored-id :parent-tick-id root-trace)
        acceptance-result
        (orc/execute ctx acceptance
                     {:source-pass-id pass-id
                      :authored-execution-trace-id authored-id
                      :ontology-id (:ontology-id run)
                      :source (:source pass)
                      :model-spec accepted-model-spec}
                     :tick-id acceptance-id :parent-tick-id root-trace)
        reconciled
        (ontology/reconcile-accepted-model-output!
         ctx {:command/id (stable-uuid [fixture-key :model-reconcile])
              :pass-id pass-id
              :authored-execution-trace-id authored-id
              :acceptance-execution-trace-id acceptance-id})
        output (first (filter #(= pass-id (:pass %))
                              (ontology/get-attributed-model-outputs
                               ctx (:run-id run))))]
    (is (= :success (:status authored)) (pr-str authored))
    (is (= :success (:status acceptance-result)) (pr-str acceptance-result))
    (is (nil? (::anom/category reconciled)) (pr-str reconciled))
    (is (some? output))
    output))

(defn- execute-extraction!
  [ctx extraction run pass output container-key fixture-key ordinal]
  (let [pass-id (:pass-id pass)
        trace-id (stable-uuid [fixture-key :extraction ordinal])
        result
        (orc/execute
         ctx extraction
         {:source-pass-id pass-id
          :container-key container-key
          :fixture-key fixture-key
          :model-spec-revision-id (:model-spec-revision output)
          :model-spec accepted-model-spec}
         :tick-id trace-id :parent-tick-id (:execution-trace-id run))]
    (is (= :success (:status result)) (pr-str result))
    {:pass-id pass-id :container-key container-key
     :fixture-key fixture-key :trace-id trace-id}))

(defn- reconcile-extraction!
  [ctx {:keys [pass-id container-key trace-id fixture-key]}]
  (let [attempt
        (ontology/reconcile-container-extraction-attempt!
         ctx {:command/id (stable-uuid [fixture-key :attempt-reconcile])
              :pass-id pass-id
              :container-key container-key
              :execution-trace-id trace-id})
        projected-attempt
        (first (filter #(= trace-id (:execution-trace-id %))
                       (:extraction-attempts
                        (first (filter #(= pass-id (:pass-id %))
                                       (ontology/get-source-passes
                                        ctx (:run-id attempt)))))))
        drafts
        (when projected-attempt
          (ontology/reconcile-attributed-concept-drafts!
           ctx {:command/id (stable-uuid [fixture-key :concept-reconcile])
                :attempt-id (:attempt-id projected-attempt)}))]
    (is (nil? (::anom/category attempt)) (pr-str attempt))
    (is (some? projected-attempt))
    (is (nil? (::anom/category drafts)) (pr-str drafts))
    projected-attempt))

(defn- concept-created-payload [event]
  (select-keys event
               [:uri :label :description :scope :broader :indicators
                :kind :type]))

(defn- entry [kind payload hash references eligible reason]
  {:kind kind
   :canonical-payload payload
   :semantic-payload-hash hash
   :occurrence-references (vec references)
   :eligible eligible
   :ineligibility-reason reason})

(defn- ledger-digest [run-id eligible-groups ineligible-occurrences]
  (oracle-hash
   {:run-id run-id
    :version ledger-version
    :eligible-groups eligible-groups
    :ineligible-occurrences ineligible-occurrences}))

(defn- context-normalized-ledger [ledger]
  (letfn [(normalize-section [section entries]
            (mapv
             (fn [entry-index entry]
               (update entry :occurrence-references
                       (fn [references]
                         (mapv (fn [reference-index _]
                                 [section entry-index reference-index])
                               (range) references))))
             (range) entries))]
    (let [eligible
          (normalize-section :eligible-groups (:eligible-groups ledger))
          ineligible
          (normalize-section :ineligible-occurrences
                             (:ineligible-occurrences ledger))
          body {:run-id (:run-id ledger)
                :version (:version ledger)
                :eligible-groups eligible
                :ineligible-occurrences ineligible}]
      (assoc body :digest
             (ledger-digest (:run-id ledger) eligible ineligible)))))

(defn- without-derived-hashes [ledger]
  (-> ledger
      (dissoc :digest)
      (update :eligible-groups
              #(mapv (fn [entry] (dissoc entry :semantic-payload-hash)) %))
      (update :ineligible-occurrences
              #(mapv (fn [entry] (dissoc entry :semantic-payload-hash)) %))))

(defn- expected-ledger [ctx run-id]
  (let [events (all-events ctx)
        passes (ontology/get-source-passes ctx run-id)
        pass-order (zipmap (map :pass-id passes) (range))
        attempt-by-id
        (into {} (mapcat (fn [pass]
                           (map (juxt :attempt-id identity)
                                (:extraction-attempts pass)))
                         passes))
        selected-container-order
        (into {} (mapcat
                  (fn [pass]
                    (map-indexed
                     (fn [index container]
                       [[(:pass-id pass) container] index])
                     (:selected-containers pass)))
                  passes))
        trace-order
        (zipmap (keep #(when (= :sheet/tree-tick-started (:event/type %))
                         (:tick-id %))
                      events)
                (range))
        concept-drafts
        (into {} (map (juxt :draft-id identity)
                      (ontology/get-concept-drafts ctx run-id)))
        contributions (ontology/get-accepted-draft-contributions ctx run-id)
        created-by-id
        (into {} (keep #(when (= :ontology/concept-created (:event/type %))
                         [(:concept-id %) %]) events))
        relationships
        (ontology/get-attributed-relationship-drafts ctx run-id)
        candidates
        (vec (mapcat :candidate-axiom-inputs
                     (ontology/get-attributed-model-outputs ctx run-id)))
        concept-occurrences
        (mapv
         (fn [contribution]
           (let [draft (get concept-drafts (:draft contribution))
                 attempt (get attempt-by-id (:attempt draft))
                 payload (oracle-framed-payload
                          (concept-created-payload
                           (get created-by-id (:concept contribution))))]
             {:coordinate
              [(get pass-order (:pass draft))
               0
               (get selected-container-order
                    [(:pass draft) (:container-key attempt)])
               (get trace-order (:execution-trace-id attempt))
               (:authored-ordinal draft)
               (str (:contribution-id contribution))]
              :kind :accepted-concept
              :payload payload
              :hash (oracle-hash payload)
              :reference (:contribution-id contribution)}))
         contributions)
        relationship-occurrences
        (mapv
         (fn [occurrence]
           (let [attempt (get attempt-by-id (:attempt occurrence))]
             {:coordinate
              [(get pass-order (:pass occurrence))
               1
               (get selected-container-order
                    [(:pass occurrence) (:container-key occurrence)])
               (get trace-order (:execution-trace-id attempt))
               (:authored-ordinal occurrence)
               (str (:relationship-draft-id occurrence))]
              :kind :attributed-relationship
              :payload (:canonical-payload occurrence)
              :hash (oracle-hash (:canonical-payload occurrence))
              :reference (:relationship-draft-id occurrence)
              :eligible (:well-formed occurrence)
              :reason (:invalidity-reason occurrence)}))
         relationships)
        candidate-occurrences
        (mapv
         (fn [occurrence]
           {:coordinate
            [(get pass-order (:pass occurrence))
             2
             0
             0
             (:authored-ordinal occurrence)
             (str (:candidate-axiom-input-id occurrence))]
            :kind :candidate-axiom
            :payload (:canonical-payload occurrence)
            :hash (oracle-hash (:canonical-payload occurrence))
            :reference (:candidate-axiom-input-id occurrence)})
         candidates)
        sorted-eligible
        (sort-by :coordinate
                 (concat concept-occurrences
                         (filter :eligible relationship-occurrences)
                         candidate-occurrences))
        grouped
        (reduce
         (fn [groups occurrence]
           (let [group-key [(:kind occurrence) (:payload occurrence)]
                 existing-index
                 (first (keep-indexed
                         #(when (= group-key (:group-key %2)) %1)
                         groups))]
             (if (some? existing-index)
               (update-in groups [existing-index :references]
                          conj (:reference occurrence))
               (conj groups {:group-key group-key
                             :kind (:kind occurrence)
                             :payload (:payload occurrence)
                             :hash (:hash occurrence)
                             :references [(:reference occurrence)]}))))
         [] sorted-eligible)
        eligible
        (mapv #(entry (:kind %) (:payload %) (:hash %)
                      (:references %) true nil)
              grouped)
        ineligible
        (mapv #(entry (:kind %) (:payload %) (:hash %)
                      [(:reference %)] false (:reason %))
              (sort-by :coordinate (remove :eligible relationship-occurrences)))]
    {:run-id run-id
     :version ledger-version
     :eligible-groups eligible
     :ineligible-occurrences ineligible
     :digest (ledger-digest run-id eligible ineligible)}))

(defn- physical-files [root]
  (filter #(.isFile ^java.io.File %) (file-seq (.toFile root))))

(defn- regular-file? [^Path path]
  (Files/isRegularFile path (make-array java.nio.file.LinkOption 0)))

(defn- descriptor-backed-paths [ctx]
  (let [store (:orc/file-store ctx)]
    (->> (all-events ctx)
         (keep :value-reference)
         (keep (fn [descriptor]
                 (when-let [file-id (:file-id descriptor)]
                   (let [located (file-store/locate-file store {:file-id file-id})]
                     (when-let [path (:file-path located)]
                       (Paths/get (str path) (make-array String 0)))))))
         distinct
         (filter regular-file?)
         vec)))

(defn- withhold-descriptor-backed-files! [ctx]
  (mapv
   (fn [^Path original]
     (let [withheld
           (.resolveSibling original (str (.getFileName original) ".withheld"))
           bytes (Files/readAllBytes original)]
       (Files/move original withheld
                   (into-array StandardCopyOption
                               [StandardCopyOption/REPLACE_EXISTING]))
       {:original original
        :withheld withheld
        :byte-count (alength bytes)
        :content-hash
        (str "sha256:"
             (lowercase-hex
              (.digest (MessageDigest/getInstance "SHA-256") bytes)))}))
   (descriptor-backed-paths ctx)))

(defn- withheld-state [withheld-files]
  (mapv (fn [{:keys [original withheld] :as evidence}]
          (assoc evidence
                 :original-present (regular-file? original)
                 :withheld-present (regular-file? withheld)))
        withheld-files))

(defn- restore-withheld-files! [withheld-files]
  (doseq [{:keys [^Path original ^Path withheld]} withheld-files]
    (when (regular-file? withheld)
      (Files/move withheld original
                  (into-array StandardCopyOption
                              [StandardCopyOption/REPLACE_EXISTING])))))

(defn- storage-case! [ctx storage-kind fixture-seed storage-root]
  ;; Own reconciliation explicitly through the public commands below.
  (doseq [processor-key
          [:ontology/reconcile-terminal-container-child
           :ontology/complete-attributed-extraction-stage]]
    (when-let [processor (get-in ctx [:processors processor-key])]
      (tp/stop processor)))
  (let [fixtures (publish-fixtures! ctx fixture-seed)
        ontology-id (stable-uuid [fixture-seed :ontology])
        run-id (stable-uuid [fixture-seed :run])
        created
        (ontology/create-ontology!
         ctx {:command/id ontology-id
              :name (str "EV-9P4 ledger " fixture-seed)
              :scope :custom})
        held (start-held-run! ctx ontology-id run-id)]
    (try
      (is (= ontology-id (:ontology-id created)) (pr-str created))
      (is (:linked? held))
      (is (:reached? held))
      (let [run (ontology/get-evolver-run ctx run-id)
            [first-pass second-pass]
            (ontology/get-source-passes ctx run-id)
            empty-ledger (ontology/get-producer-input-ledger ctx run-id)
            expected-empty
            (let [base {:run-id run-id :version ledger-version
                        :eligible-groups [] :ineligible-occurrences []}]
              (assoc base :digest (oracle-hash base)))
            missing-tenant
            (ontology/get-producer-input-ledger (dissoc ctx :tenant-id) run-id)
            unknown
            (ontology/get-producer-input-ledger ctx (stable-uuid [fixture-seed :unknown]))
            wrong-tenant
            (ontology/get-producer-input-ledger
             (assoc ctx :tenant-id (stable-uuid [fixture-seed :foreign-tenant]))
             run-id)]
        (is (= expected-empty empty-ledger))
        (is (= ::anom/forbidden (::anom/category missing-tenant)))
        (is (= ::anom/not-found (::anom/category unknown)))
        (is (= ::anom/not-found (::anom/category wrong-tenant)))
        ;; Store deliberately colliding upstream payload hashes. Correct ledger
        ;; grouping still compares kind plus canonical payload bytes.
        (with-redefs [orc/canonical-content-hash (constantly collision-hash)]
          (let [second-output
                (execute-model-intake! ctx fixtures run second-pass :second)
                first-output
                (execute-model-intake! ctx fixtures run first-pass :first)
                selections
                [(ontology/record-container-selection!
                  ctx {:command/id (stable-uuid [fixture-seed :first-selection])
                       :pass-id (:pass-id first-pass)
                       :selected-containers selected-containers})
                 (ontology/record-container-selection!
                  ctx {:command/id (stable-uuid [fixture-seed :second-selection])
                       :pass-id (:pass-id second-pass)
                       :selected-containers [(first selected-containers)]})]
                ;; Start in deliberately noncanonical order. Within alpha, trace
                ;; 1 causally precedes trace 2, but reconcile trace 2 first.
                second-alpha
                (execute-extraction! ctx (:extraction fixtures) run second-pass
                                     second-output "alpha" :second-alpha 1)
                first-beta
                (execute-extraction! ctx (:extraction fixtures) run first-pass
                                     first-output "beta" :first-beta 1)
                first-alpha-1
                (execute-extraction! ctx (:extraction fixtures) run first-pass
                                     first-output "alpha" :first-alpha-1 1)
                first-alpha-2
                (execute-extraction! ctx (:extraction fixtures) run first-pass
                                     first-output "alpha" :first-alpha-2 2)]
            (doseq [selection selections]
              (is (nil? (::anom/category selection)) (pr-str selection)))
            (doseq [attempt [second-alpha first-beta first-alpha-2 first-alpha-1]]
              (reconcile-extraction! ctx attempt))))
        (let [projected?
              (h/settle-until!
               #(and (= 4 (count (ontology/get-accepted-draft-contributions
                                   ctx run-id)))
                     (= 6 (count (ontology/get-attributed-relationship-drafts
                                  ctx run-id)))
                     (= 2 (count (ontology/get-attributed-model-outputs
                                  ctx run-id))))
               :timeout-ms 5000)
              expected (expected-ledger ctx run-id)
              concept-id
              (:concept
               (first (ontology/get-accepted-draft-contributions ctx run-id)))
              update-result
              (ontology/update-concept!
               ctx ontology-id concept-id
               {:label "Mutable later label"
                :description "Mutable later description"})
              withheld-files
              (if (= :file-backed storage-kind)
                (withhold-descriptor-backed-files! ctx)
                [])]
          (try
            (let [events-before (all-events ctx)
              upstream-before-capability-reads
              {:contributions
               (ontology/get-accepted-draft-contributions ctx run-id)
               :relationships
               (ontology/get-attributed-relationship-drafts ctx run-id)
               :model-outputs
               (ontology/get-attributed-model-outputs ctx run-id)}
              first-read (ontology/get-producer-input-ledger ctx run-id)
              second-read (ontology/get-producer-input-ledger ctx run-id)
              events-after (all-events ctx)
              entries (concat (:eligible-groups first-read)
                              (:ineligible-occurrences first-read))
              concept-groups
              (filterv #(= :accepted-concept (:kind %))
                       (:eligible-groups first-read))
              relationship-groups
              (filterv #(= :attributed-relationship (:kind %))
                       (:eligible-groups first-read))
              candidate-groups
              (filterv #(= :candidate-axiom (:kind %))
                       (:eligible-groups first-read))
              concept-group
              (first (filter #(= :accepted-concept (:kind %))
                             (:eligible-groups first-read)))
              concept-payload
              (oracle-unframe-payload (:canonical-payload concept-group))
              invalid-raw
              (filterv (complement :well-formed)
                       (ontology/get-attributed-relationship-drafts ctx run-id))
              invalid-by-container
              (into {} (map (juxt :container-key identity) invalid-raw))
              expected-ineligible-references
              (mapv (fn [container-key]
                      [(:relationship-draft-id
                        (get invalid-by-container container-key))])
                    ["alpha" "beta"])
              collision-inputs (atom [])
              collision-ledger
              (ontology/get-producer-input-ledger
               (assoc ctx :ontology/producer-input-ledger-semantic-hash-fn
                      (fn [canonical-payload-string]
                        (swap! collision-inputs conj canonical-payload-string)
                        collision-hash))
               run-id)
              collision-concept-groups
              (filterv #(= :accepted-concept (:kind %))
                       (:eligible-groups collision-ledger))
              invalid-capability-results
              (mapv
               (fn [[case-name capability expected-category]]
                 {:case case-name
                  :expected-category expected-category
                  :result
                  (ontology/get-producer-input-ledger
                   (assoc ctx
                          :ontology/producer-input-ledger-semantic-hash-fn
                          capability)
                   run-id)})
               [[:non-function {:not :callable} ::anom/incorrect]
                [:nil-result (constantly nil) ::anom/incorrect]
                [:non-string-result (constantly 42) ::anom/incorrect]
                [:blank-result (constantly " \t") ::anom/incorrect]
                [:throwing
                 (fn [_]
                   (throw (ex-info "EV-9P4 injected hash failure" {})))
                 ::anom/unavailable]])
              events-after-capability-reads (all-events ctx)
              upstream-after-capability-reads
              {:contributions
               (ontology/get-accepted-draft-contributions ctx run-id)
               :relationships
               (ontology/get-attributed-relationship-drafts ctx run-id)
               :model-outputs
               (ontology/get-attributed-model-outputs ctx run-id)}
              events-before-update-read (all-events ctx)
              after-update (ontology/get-producer-input-ledger ctx run-id)
              events-after-update-read (all-events ctx)
              events-before-rebuild events-after-update-read
              _ (rmp/l1-clear!)
              rebuilt (ontology/get-producer-input-ledger ctx run-id)
              events-after-rebuild (all-events ctx)
              backing-state (withheld-state withheld-files)]
          (is projected?)
          (is (= expected first-read second-read))
          (is (= #{:run-id :version :eligible-groups
                   :ineligible-occurrences :digest}
                 (set (keys first-read))))
          (is (= events-before events-after)
              "repeated composed reads append no facts or empty transactions")
          (is (= events-after events-after-capability-reads)
              "collision and rejected capability reads append no facts or empty transactions")
          (is (= upstream-before-capability-reads
                 upstream-after-capability-reads)
              "the hash capability cannot alter contributions, upstream stored hashes, or facts")
          (is (not-any? #(or (= :ontology/producer-input-ledger-recorded
                               (:event/type %))
                            (contains? % :producer-input-ledger-id))
                        events-after)
              "the composed read introduces no ledger event or stored entity")
          (is (every? #(= ledger-fields (set (keys %))) entries))
          (is (every? #(contains? ledger-kinds (:kind %)) entries))
          (is (every? string? (map :canonical-payload entries)))
          (is (every? string? (map :semantic-payload-hash entries)))
          (is (every? #(and (vector? (:occurrence-references %))
                            (every? uuid? (:occurrence-references %)))
                      entries))
          (is (every? #(= (oracle-hash (:canonical-payload %))
                          (:semantic-payload-hash %))
                      entries)
              "default semantic hashes derive independently from the exact canonical payload Strings")
          (is (= [:accepted-concept :accepted-concept
                  :attributed-relationship :attributed-relationship
                  :candidate-axiom :candidate-axiom
                  :accepted-concept :attributed-relationship :candidate-axiom]
                 (mapv :kind (:eligible-groups first-read)))
              "pass order dominates append order; kind and provenance break ties")
          (is (= [2 1 1]
                 (mapv (comp count :occurrence-references) concept-groups))
              "two separately accepted value-equal Concepts group once with both contribution refs in canonical occurrence order")
          (is (= (:occurrence-references
                  (first (:eligible-groups expected)))
                 (:occurrence-references (first concept-groups)))
              "the grouped Concept references follow the independent provenance-order oracle")
          (is (= 3 (count concept-groups))
              "four accepted Concept contributions produce three semantic groups, not one row per contribution")
          (is (= [2 1 1]
                 (mapv (comp count :occurrence-references)
                       collision-concept-groups))
              "the equal-payload Concept pair still groups under an injected collision")
          (is (= 3 (count collision-concept-groups)
                   (count (distinct
                           (map :canonical-payload collision-concept-groups))))
              "three value-distinct Concept payloads remain separate despite equal semantic hashes")
          (is (every? #(= collision-hash (:semantic-payload-hash %))
                      (concat (:eligible-groups collision-ledger)
                              (:ineligible-occurrences collision-ledger)))
              "the unary injected capability supplies every returned entry hash")
          (is (= (frequencies
                  (map :canonical-payload
                       (concat (:eligible-groups collision-ledger)
                               (:ineligible-occurrences collision-ledger))))
                 (frequencies @collision-inputs))
              "the capability receives each exact canonical payload String once per returned entry")
          (is (every? #(and (string? %) (not (str/blank? %)))
                      @collision-inputs)
              "the unary capability receives already-derived canonical payload Strings")
          (is (= (without-derived-hashes first-read)
                 (without-derived-hashes collision-ledger))
              "collision injection changes no grouping, order, references, eligibility, or reasons")
          (is (= (:digest collision-ledger)
                 (ledger-digest run-id
                                (:eligible-groups collision-ledger)
                                (:ineligible-occurrences collision-ledger)))
              "the independent v1 oracle recomputes the digest from the collision-bearing body")
          (is (not= (:digest first-read) (:digest collision-ledger))
              "changed entry hashes change the independently derived whole-ledger digest")
          (doseq [{:keys [case expected-category result]}
                  invalid-capability-results]
            (is (= expected-category (::anom/category result))
                (str case " returns the exact typed anomaly: " (pr-str result)))
            (is (not-any? #(contains? result %)
                          [:run-id :version :eligible-groups
                           :ineligible-occurrences :digest])
                (str case " returns no partial ledger: " (pr-str result))))
          (is (= [2 1 1] (mapv (comp count :occurrence-references)
                              relationship-groups))
              "equal Relationships across attempts group once; distinct payloads do not alias")
          (is (= [2 1 1] (mapv (comp count :occurrence-references)
                              candidate-groups))
              "equal Candidate occurrences group once in authored order")
          (is (= 2 (count invalid-raw)
                   (count (:ineligible-occurrences first-read))))
          (is (= expected-ineligible-references
                 (mapv :occurrence-references
                       (:ineligible-occurrences first-read)))
              "value-equal malformed occurrences remain singleton rows in canonical alpha-before-beta causal order")
          (is (every? #(= 1 (count (:occurrence-references %)))
                      (:ineligible-occurrences first-read))
              "ineligible occurrences never group")
          (is (apply = (map :canonical-payload
                            (:ineligible-occurrences first-read)))
              "the adversary is genuinely value-equal")
          (is (every? #(= (oracle-hash (:canonical-payload %))
                          (:semantic-payload-hash %))
                      (:ineligible-occurrences first-read))
              "each malformed occurrence carries the independent default hash of its canonical payload String")
          (is (every? #(= :missing-predicate (:ineligibility-reason %))
                      (:ineligible-occurrences first-read)))
          (is (every? #(false? (:eligible %))
                      (:ineligible-occurrences first-read)))
          (is (= #{:uri :label :description :scope :broader :indicators
                   :kind :type}
                 (set (keys concept-payload))))
          (is (not-any? #(contains? concept-payload %)
                        [:concept-id :provenance :minting-revision-id
                         :created-at :narrower :related]))
          (is (nil? (::anom/category update-result)) (pr-str update-result))
          (is (= events-before-update-read events-after-update-read)
              "the post-update ledger read appends nothing while backing objects are withheld")
          (is (= first-read after-update rebuilt)
              "public Concept mutation and projection rebuild preserve creation-time ledger bytes")
          (is (= events-before-rebuild events-after-rebuild)
              "L1 projection rebuild plus ledger read appends nothing while backing objects are withheld")
          (if (= :file-backed storage-kind)
            (do
              (is (seq backing-state)
                  "the adversary withheld real descriptor-backed LocalFileStore objects")
              (is (every? #(and (pos? (:byte-count %))
                                (string? (:content-hash %))
                                (false? (:original-present %))
                                (true? (:withheld-present %)))
                          backing-state)
                  "every exact backing object remains unavailable through first read, repeat, update read, and rebuild"))
            (is (empty? backing-state)))
          (is (= (:digest first-read)
                 (ledger-digest run-id (:eligible-groups first-read)
                                (:ineligible-occurrences first-read))))
          (is (every? #(= collision-hash (:payload-hash %))
                      (:relationships upstream-after-capability-reads))
              "distinct and equal Relationship payloads retain deliberately colliding upstream hashes")
          (is (every? #(= collision-hash (:payload-hash %))
                      (mapcat :candidate-axiom-inputs
                              (:model-outputs upstream-after-capability-reads)))
              "distinct and equal Candidate payloads retain deliberately colliding upstream hashes")
          {:storage-kind storage-kind
           :ledger first-read
           :event-count (count events-after)
           :withheld-file-count (count backing-state)
           :storage-root storage-root})
            (finally
              (restore-withheld-files! withheld-files)))))
      (finally
        (release-run! held)))))

(deftest producer-input-ledger-is-canonical-composed-and-storage-independent
  (testing "one authorized public ledger preserves every occurrence and immutable creation semantics"
    (is (= 4 (count ev9p4-obligations)
             (count (distinct ev9p4-obligations))))
    (let [fixture-seed "ev9p4-byte-identical-v1"
          storage-root
          (Files/createTempDirectory
           "EV9P4-PROTECTED-LOCAL-FILE-STORE-"
           (make-array java.nio.file.attribute.FileAttribute 0))
          store
          (file-store/start {:type :local
                             :storage-dir-path (str storage-root)})]
      (try
        (let [inline
              (h/with-async-test-context [ctx]
                (storage-case! ctx :inline fixture-seed nil))
              file-backed
              (h/with-async-test-context
                [ctx {:context
                      {:orc/value-storage
                       {:type :file-store :file-store store
                        :prefix "ev9p4-producer-input-ledger"}
                       :orc/file-store store}}]
                (storage-case! ctx :file-backed fixture-seed storage-root))
              normalized-inline
              (context-normalized-ledger (:ledger inline))
              normalized-file-backed
              (context-normalized-ledger (:ledger file-backed))]
          (is (= normalized-inline normalized-file-backed)
              "context-normalized ledger structure and independently recomputed digest are storage-equivalent")
          (is (pos? (:withheld-file-count file-backed))
              "the file-backed proof withheld at least one exact descriptor-backed object")
          (is (Files/isDirectory
               storage-root (make-array java.nio.file.LinkOption 0)))
          (let [restored-files (vec (physical-files storage-root))]
            (is (<= (:withheld-file-count file-backed)
                    (count restored-files))
                "every withheld object is restored as retained physical evidence")
            (is (not-any? #(.endsWith (.getName ^java.io.File %) ".withheld")
                          restored-files)
                "the recoverable outage leaves no object stranded under its temporary name")))
        (finally
          (file-store/stop store))))))
