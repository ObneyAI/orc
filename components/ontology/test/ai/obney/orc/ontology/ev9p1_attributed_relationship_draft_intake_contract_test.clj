(ns ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test
  "EV-9P1 propagated public integration contract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.
   This one tracer owns exactly the 12 EV-9P1 obligations listed below. Until
   its ratified direct public read Var exists and these assertions execute RED,
   it covers zero of them:

   entity-fields.AttributedRelationshipDraft
   entity-optional.AttributedRelationshipDraft.invalidity_reason
   entity-relationship.ContainerExtractionAttempt.attributed_relationship_drafts
   entity-relationship.EvolverRun.attributed_relationship_drafts
   entity-relationship.SourcePass.attributed_relationship_drafts
   enum-comparable.AttributedRelationshipInvalidity
   invariant.AttributedRelationshipDraftsStayInTheirAttemptScope
   invariant.AttributedRelationshipOccurrencesAreReplayStable
   rule-failure.ReconcileContainerExtractionAttempt.8
   rule-success.ReplayContainerExtractionAttempt
   rule-failure.ReplayContainerExtractionAttempt.1
   rule-failure.ReplayContainerExtractionAttempt.2"
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.file-store.interface :as file-store]
            [ai.obney.orc.file-store-local.interface]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [taoensso.nippy :as nippy])
  (:import (java.security MessageDigest)
           (java.nio.file Files Path Paths StandardCopyOption)
           (java.time Instant)
           (java.util Arrays Base64)
           (java.util.concurrent CountDownLatch TimeUnit)))

(def ev9p1-obligations
  ["entity-fields.AttributedRelationshipDraft"
   "entity-optional.AttributedRelationshipDraft.invalidity_reason"
   "entity-relationship.ContainerExtractionAttempt.attributed_relationship_drafts"
   "entity-relationship.EvolverRun.attributed_relationship_drafts"
   "entity-relationship.SourcePass.attributed_relationship_drafts"
   "enum-comparable.AttributedRelationshipInvalidity"
   "invariant.AttributedRelationshipDraftsStayInTheirAttemptScope"
   "invariant.AttributedRelationshipOccurrencesAreReplayStable"
   "rule-failure.ReconcileContainerExtractionAttempt.8"
   "rule-success.ReplayContainerExtractionAttempt"
   "rule-failure.ReplayContainerExtractionAttempt.1"
   "rule-failure.ReplayContainerExtractionAttempt.2"])

(def source
  {:type :csv :path "fixtures/ev9p1-relationship-intake.csv"})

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

(def selected-container
  {:name "people" :path "people.csv" :shape :table})

(def authored-concept-drafts
  [{:uri "urn:ev9p1:authored" :entity-type "Person"}])

(def authored-relationship-drafts
  ;; The first two occurrences are intentionally value-equal. Both endpoints
  ;; already exist in the Ontology, proving that endpoint coincidence is not
  ;; the ownership rule. The third occurrence is structurally invalid but the
  ;; enclosing extraction remains mechanically successful.
  [{:source-uri "urn:ev9p1:existing:a"
    :target-uri "urn:ev9p1:existing:b"
    :predicate "related-to"}
   {:source-uri "urn:ev9p1:existing:a"
    :target-uri "urn:ev9p1:existing:b"
    :predicate "related-to"}
   {:source-uri "urn:ev9p1:existing:a"
    :target-uri "urn:ev9p1:existing:b"}])

;; Independent fixture oracle for the ratified nippy-canonical-v1 contract.
;; Deliberately does not call the production canonical encoder, private
;; canonicalizer, or hash helper under test.
(declare oracle-canonical-value)

(defn- oracle-encoded-sort-key [value]
  (.encodeToString (Base64/getEncoder) (nippy/freeze value)))

(defn- oracle-canonical-map-entries [value]
  (let [entries (mapv (fn [[k v]]
                        [(oracle-canonical-value k)
                         (oracle-canonical-value v)])
                      value)]
    (->> entries
         (group-by (comp oracle-encoded-sort-key first))
         (sort-by key)
         (mapcat
          (fn [[_ same-key-encoding]]
            (if (next same-key-encoding)
              (sort-by oracle-encoded-sort-key same-key-encoding)
              same-key-encoding)))
         vec)))

(defn- oracle-canonical-value [value]
  (cond
    (record? value)
    [:record (.getName (class value)) (oracle-canonical-map-entries value)]

    (map? value)
    [:map (oracle-canonical-map-entries value)]

    (set? value)
    [:set (->> value
               (map oracle-canonical-value)
               (sort-by oracle-encoded-sort-key)
               vec)]

    (map-entry? value)
    [:map-entry (mapv oracle-canonical-value value)]

    (vector? value)
    [:vector (mapv oracle-canonical-value value)]

    (list? value)
    [:list (mapv oracle-canonical-value value)]

    (sequential? value)
    [:sequential (mapv oracle-canonical-value value)]

    :else
    [:scalar value]))

(defn- oracle-canonical-bytes [value]
  (nippy/freeze (oracle-canonical-value value)))

(defn- oracle-lowercase-hex [^bytes bytes]
  (apply str (map #(format "%02x" (bit-and (int %) 0xff)) bytes)))

(defn- oracle-payload-hash [value]
  (str "sha256:"
       (oracle-lowercase-hex
        (.digest (MessageDigest/getInstance "SHA-256")
                 (oracle-canonical-bytes value)))))

(def canonical-payload-prefix "base64:nippy-canonical-v1:")

(defn- oracle-canonical-payload [value]
  (str canonical-payload-prefix
       (.encodeToString (Base64/getEncoder)
                        (oracle-canonical-bytes value))))

(defn- oracle-hash-decoded-payload [payload]
  (let [encoded (subs payload (count canonical-payload-prefix))
        decoded (.decode (Base64/getDecoder) encoded)]
    (str "sha256:"
         (oracle-lowercase-hex
          (.digest (MessageDigest/getInstance "SHA-256") decoded)))))

(defn- iso-instant-string? [value]
  (and (string? value)
       (try
         (Instant/parse value)
         true
         (catch Exception _ false))))

(def attributed-relationship-draft-fields
  #{:relationship-draft-id :run :pass :attempt :container-key
    :execution-trace :authored-ordinal :canonical-payload :payload-hash
    :well-formed :invalidity-reason :recorded-at})

(defonce ^:private root-gates (atom {}))
(defonce ^:private nonterminal-child-gates (atom {}))

(defn hold-evolution-root
  "Keep the canonical root durably running while public child evidence is
   reconciled. Latches are test-only coordination, never production sleeps."
  [{:keys [inputs]}]
  (let [{:keys [reached release]} (get @root-gates (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:root-released true}))

(defn author-relationship-occurrences [_]
  {:concept-drafts authored-concept-drafts
   :relationship-drafts authored-relationship-drafts})

(defn hold-relationship-occurrences
  "Hold one exact attributed child after its durable running trace exists.
   The Source-pass identity selects the test-only latch pair; production time
   and dispatch behavior remain real."
  [{:keys [inputs]}]
  (let [{:keys [reached release]}
        (get @nonterminal-child-gates (:source-pass-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:concept-drafts authored-concept-drafts
     :relationship-drafts authored-relationship-drafts}))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-fixtures! [ctx]
  (let [child-id
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ontology-evolution/ev9p1-relationship-child@v1/" (random-uuid))
          (orc/blackboard
           {:source-pass-id :uuid
            :container-key :string
            :concept-drafts extract/concept-drafts-schema
            :relationship-drafts extract/relationship-drafts-schema})
          (orc/code "author Relationship occurrences"
            :fn "ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test/author-relationship-occurrences"
            :reads [:source-pass-id :container-key]
            :writes [:concept-drafts :relationship-drafts])))
        _ (publish! ctx child-id "EV-9P1 attributed Relationship child")
        held-child-id
        (orc/build-workflow!
         ctx
         (orc/workflow
          (str "ontology-evolution/ev9p1-held-relationship-child@v1/"
               (random-uuid))
          (orc/blackboard
           {:source-pass-id :uuid
            :container-key :string
            :concept-drafts extract/concept-drafts-schema
            :relationship-drafts extract/relationship-drafts-schema})
          (orc/code "hold authored Relationship occurrences"
            :fn "ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test/hold-relationship-occurrences"
            :reads [:source-pass-id :container-key]
            :writes [:concept-drafts :relationship-drafts])))
        _ (publish! ctx held-child-id
                    "EV-9P1 deterministically held attributed Relationship child")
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
            :max-container-extraction-attempts :int
            :root-released :boolean})
          (orc/code "hold canonical Evolution root"
            :fn "ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test/hold-evolution-root"
            :reads [:evolution-run-id]
            :writes [:root-released])))]
    (publish! ctx root-id "EV-9P1 held canonical Evolution root")
    {:root-id root-id :child-id child-id :held-child-id held-child-id}))

(defn- create-ontology! [ctx]
  (let [ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:name (str "EV-9P1 Relationship intake " (random-uuid))
               :scope :custom}))]
    (doseq [[uri label] [["urn:ev9p1:existing:a" "Existing A"]
                         ["urn:ev9p1:existing:b" "Existing B"]]]
      (let [result
            (ontology/create-concept!
             ctx ontology-id
             {:uri uri
              :label label
              :description "Pre-existing endpoint; not evidence of run ownership"
              :scope :custom})]
        (is (nil? (::anom/category result)) (pr-str result))))
    ontology-id))

(defn- run-request [ontology-id run-id]
  {:command/id run-id
   :ontology-id ontology-id
   :goal "Retain exact authored Relationship occurrences"
   :sources [source]
   :budget budget
   :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages
   :max-container-extraction-attempts 2})

(defn- start-held-run! [ctx ontology-id]
  (let [run-id (random-uuid)
        reached (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! root-gates assoc run-id {:reached reached :release release})
        execution (future
                    (ontology/run-evolution!
                     ctx (run-request ontology-id run-id)))
        linked?
        (h/settle-until!
         #(and (uuid? (:execution-trace-id
                       (ontology/get-evolver-run ctx run-id)))
               (= 1 (count (ontology/get-source-passes ctx run-id))))
         :timeout-ms 5000)
        reached? (.await reached 5 TimeUnit/SECONDS)]
    {:run-id run-id
     :execution execution
     :release release
     :linked? linked?
     :reached? reached?}))

(defn- release-held-run! [{:keys [run-id execution release]}]
  (when release (.countDown ^CountDownLatch release))
  (when execution (deref execution 10000 ::run-timeout))
  (swap! root-gates dissoc run-id))

(defn- all-events [ctx]
  (vec (h/read-all-events ctx)))

(defn- empty-transaction-count [ctx]
  (count
   (filter #(and (= :grain/tx (:event/type %))
                 (empty? (:event-ids %)))
           (all-events ctx))))

(defn- tick-events [ctx trace-id]
  (filterv #(= trace-id (:tick-id %)) (all-events ctx)))

(defn- output-owning-completions [ctx trace-id]
  ;; A direct code leaf's completion is constructed before the atomic append
  ;; assigns IDs to its value-write events. Its durable ownership evidence is
  ;; therefore :write-keys, not :write-sources.
  (filterv
   #(and (= :sheet/node-execution-completed (:event/type %))
         (= :success (:status %))
         (some #{:relationship-drafts} (:write-keys %)))
   (tick-events ctx trace-id)))

(defn- output-owning-completion [ctx trace-id]
  (first (output-owning-completions ctx trace-id)))

(defn- completion-write-events [ctx trace-id completion key]
  ;; Locate the assigned canonical value event through the public correlation
  ;; seam. Tick + execution key + authored key identify the exact direct-leaf
  ;; output without relying on a completion-time event ID that cannot exist.
  (let [execution-key (orc/value-log-execution-key completion)]
    (filterv
     #(and (= :sheet/execution-value-written (:event/type %))
           (= key (:key %))
           (= execution-key (orc/value-log-execution-key %)))
     (tick-events ctx trace-id))))

(defn- completion-write-event [ctx trace-id completion key]
  (first (completion-write-events ctx trace-id completion key)))

(defn- path-from [value]
  (Paths/get (str value) (make-array String 0)))

(defn- regular-file? [^Path path]
  (Files/isRegularFile path (make-array java.nio.file.LinkOption 0)))

(defn- physical-files [^Path root]
  (filter #(.isFile ^java.io.File %)
          (file-seq (.toFile root))))

(defn- observe-replay-with-exact-object-withheld!
  "Recoverably move only the exact Relationship output object while replay
   runs, then restore it for later fixture work. The directory and every final
   artifact remain on disk after the test."
  [{:keys [store]} write-event replay-fn]
  (let [descriptor (:value-reference write-event)
        file-id (:file-id descriptor)
        original (path-from (:file-path
                             (file-store/locate-file store {:file-id file-id})))
        withheld (.resolveSibling original
                                  (str (.getFileName original) ".withheld"))
        physical-bytes (Files/readAllBytes original)
        bytes-before (alength physical-bytes)
        physical-content-hash
        (str "sha256:"
             (oracle-lowercase-hex
              (.digest (MessageDigest/getInstance "SHA-256")
                       physical-bytes)))]
    (Files/move original withheld
                (into-array StandardCopyOption
                            [StandardCopyOption/REPLACE_EXISTING]))
    (try
      (let [observation (replay-fn)]
        (assoc observation
               :descriptor descriptor
               :physical-path (str original)
               :physical-bytes bytes-before
               :physical-content-hash physical-content-hash
               :original-present-during-replay (regular-file? original)
               :withheld-present-during-replay (regular-file? withheld)))
      (finally
        (Files/move withheld original
                    (into-array StandardCopyOption
                                [StandardCopyOption/REPLACE_EXISTING]))))))

(defn- attempts-for [ctx run-id]
  (:extraction-attempts
   (first (ontology/get-source-passes ctx run-id))))

(defn- read-raw [ctx run-id]
  ;; Direct compile-time boundary, ratified by the EV-9P1 issue. Do not replace
  ;; with reflection, ns-resolve, a private read model, or a sentinel fallback.
  (ontology/get-attributed-relationship-drafts ctx run-id))

(defn- reconcile-attempt! [ctx pass-id container-key trace-id command-id]
  (ontology/reconcile-container-extraction-attempt!
   ctx {:command/id command-id
        :pass-id pass-id
        :container-key container-key
        :execution-trace-id trace-id}))

(defn- relationship-events [events]
  (filterv #(contains? % :relationship-draft-id) events))

(defn- intake-fact-count [ctx run-id]
  (count
   (filter
    #(and (= run-id (:run-id %))
          (or (= :ontology/container-extraction-attempt-recorded
                 (:event/type %))
          (contains? % :relationship-draft-id)))
    (all-events ctx))))

(defn- intake-facts [ctx run-id]
  (filterv
   #(and (= run-id (:run-id %))
         (or (= :ontology/container-extraction-attempt-recorded
                (:event/type %))
             (contains? % :relationship-draft-id)))
   (all-events ctx)))

(defn- frozen-byte-identical? [before after]
  (Arrays/equals ^bytes (nippy/freeze before)
                 ^bytes (nippy/freeze after)))

(defn- intake-observation [ctx run-id]
  (let [run (ontology/get-evolver-run ctx run-id)
        pass (first (ontology/get-source-passes ctx run-id))
        attempts (attempts-for ctx run-id)
        occurrences (read-raw ctx run-id)]
    {:event-log (all-events ctx)
     :run-projection run
     :pass-projection pass
     :attempt-projection attempts
     :occurrence-projection occurrences
     :intake-facts (intake-facts ctx run-id)
     :projection-bundle {:run run
                         :pass pass
                         :attempts attempts
                         :occurrences occurrences}}))

(defn- observe-unknown-trace-rejection!
  "Invoke the public reconciliation boundary with a proven-nonexistent trace
   and exact owning pass/Container coordinates, then compare every durable
   fact and projection byte-for-byte across the typed rejection."
  [ctx run-id pass-id]
  (let [trace-id
        (loop [candidate (random-uuid)]
          (if (nil? (orc/get-tick ctx candidate))
            candidate
            (recur (random-uuid))))
        absent-before? (nil? (orc/get-tick ctx trace-id))
        before (intake-observation ctx run-id)
        reconciliation
        (reconcile-attempt! ctx pass-id "people" trace-id (random-uuid))
        after (intake-observation ctx run-id)]
    {:trace-id trace-id
     :absent-before? absent-before?
     :absent-after? (nil? (orc/get-tick ctx trace-id))
     :reconciliation reconciliation
     :byte-identical
     (into {}
           (map (fn [observation-key]
                  [observation-key
                   (frozen-byte-identical? (get before observation-key)
                                           (get after observation-key))]))
           [:event-log :run-projection :pass-projection
            :attempt-projection :occurrence-projection :intake-facts
            :projection-bundle])}))

(defn- observe-invalid-container-rejection!
  "Invoke the public reconciliation boundary with a Container outside the
   accepted selection, then compare the complete durable event/fact record and
   every affected public projection byte-for-byte before any other command can
   intervene."
  [ctx run-id pass-id trace-id]
  (let [before (intake-observation ctx run-id)
        reconciliation
        (reconcile-attempt! ctx pass-id "not-selected" trace-id (random-uuid))
        after (intake-observation ctx run-id)]
    {:reconciliation reconciliation
     :byte-identical
     (into {}
           (map (fn [observation-key]
                  [observation-key
                   (frozen-byte-identical? (get before observation-key)
                                           (get after observation-key))]))
           [:event-log :run-projection :pass-projection
            :attempt-projection :occurrence-projection :intake-facts
            :projection-bundle])}))

(defn- observe-foreign-lineage-rejection!
  "Invoke the public reconciliation boundary with a terminal child owned by a
   different Evolution run, then freeze the complete event/fact record and all
   owning public projections immediately around that one rejected command."
  [ctx run-id pass-id trace-id]
  (let [before (intake-observation ctx run-id)
        reconciliation
        (reconcile-attempt! ctx pass-id "people" trace-id (random-uuid))
        after (intake-observation ctx run-id)]
    {:reconciliation reconciliation
     :before before
     :after after
     :byte-identical
     (into {}
           (map (fn [observation-key]
                  [observation-key
                   (frozen-byte-identical? (get before observation-key)
                                           (get after observation-key))]))
           [:event-log :run-projection :pass-projection
            :attempt-projection :occurrence-projection :intake-facts
            :projection-bundle])}))

(defn- projected-shape [occurrence]
  (select-keys occurrence
               [:run :pass :attempt :container-key :execution-trace
                :authored-ordinal :canonical-payload :payload-hash
                :well-formed :invalidity-reason]))

(defn- associated-occurrences
  "Resolve one public projection's ordered occurrence IDs through the public
   run-scoped raw occurrence projection. Missing IDs remain nil so an incomplete
   or foreign association cannot look equal after filtering."
  [projection raw-occurrences]
  (let [by-id (into {} (map (juxt :relationship-draft-id identity))
                    raw-occurrences)]
    (mapv by-id (:attributed-relationship-drafts projection))))

(defn- observe-real-nonterminal-rejection!
  "Dispatch a real child under the exact owning root, hold it in :running,
   invoke the public reconciliation command, and prove rejection is a pure
   no-op. Always release and settle the child before returning."
  [ctx held-child-id run-id pass-id root-trace-id]
  (let [trace-id (random-uuid)
        reached (CountDownLatch. 1)
        release (CountDownLatch. 1)
        observation (atom nil)
        settlement (atom nil)
        _ (swap! nonterminal-child-gates
                 assoc pass-id {:reached reached :release release})
        execution
        (future
          (orc/execute
           ctx held-child-id
           {:source-pass-id pass-id :container-key "people"}
           :tick-id trace-id
           :parent-tick-id root-trace-id))]
    (try
      (let [reached? (.await reached 5 TimeUnit/SECONDS)
            running-linked?
            (h/settle-until!
             #(let [tick (orc/get-tick ctx trace-id)]
                (and
                 (= {:status :running :parent-tick-id root-trace-id}
                    (select-keys tick [:status :parent-tick-id]))
                 (= {:source-pass-id pass-id :container-key "people"}
                    (orc/value-log-resolve-values
                     ctx (:tenant-id ctx) trace-id
                     (orc/get-tick-blackboard ctx trace-id)
                     [:source-pass-id :container-key]))))
             :timeout-ms 5000)
            durable-inputs
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) trace-id
             (orc/get-tick-blackboard ctx trace-id)
             [:source-pass-id :container-key])
            events-before (all-events ctx)
            run-before (ontology/get-evolver-run ctx run-id)
            pass-before (first (ontology/get-source-passes ctx run-id))
            attempts-before (attempts-for ctx run-id)
            occurrences-before (read-raw ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            reconciliation
            (reconcile-attempt! ctx pass-id "people" trace-id (random-uuid))]
        (reset! observation
                {:trace-id trace-id
                 :reached? reached?
                 :running-linked? running-linked?
                 :running-tick (orc/get-tick ctx trace-id)
                 :durable-inputs durable-inputs
                 :reconciliation reconciliation
                 :events-unchanged (= events-before (all-events ctx))
                 :run-unchanged (= run-before
                                   (ontology/get-evolver-run ctx run-id))
                 :pass-unchanged (= pass-before
                                    (first (ontology/get-source-passes
                                            ctx run-id)))
                 :attempts-unchanged (= attempts-before
                                        (attempts-for ctx run-id))
                 :occurrences-unchanged (= occurrences-before
                                           (read-raw ctx run-id))
                 :facts-unchanged (= facts-before
                                     (intake-fact-count ctx run-id))}))
      (finally
        (.countDown release)
        (let [result (deref execution 10000 ::child-timeout)
              terminal?
              (h/settle-until!
               #(let [tick (orc/get-tick ctx trace-id)]
                  (and (= :completed (:status tick))
                       (= :success (:root-status tick))))
               :timeout-ms 5000)]
          (reset! settlement
                  {:child-result result
                   :terminal? terminal?
                   :terminal-tick (orc/get-tick ctx trace-id)
                   :release-count (.getCount release)}))
        (swap! nonterminal-child-gates dissoc pass-id)))
    (merge @observation @settlement)))

(defn- storage-case! [ctx storage-kind file-fixture]
  ;; Own the first delivery through the highest public command so its returned
  ;; event vector is available for the atomic-append assertions below.
  (when-let [processor
             (get-in ctx [:processors
                          :ontology/reconcile-terminal-container-child])]
    (tp/stop processor))
  (let [{:keys [child-id held-child-id]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx)
        run-a (start-held-run! ctx ontology-id)
        run-b (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? run-a))
      (is (:linked? run-b))
      (is (:reached? run-a))
      (is (:reached? run-b))
      (let [run-id (:run-id run-a)
            foreign-run-id (:run-id run-b)
            expected-canonical-payloads
            (mapv oracle-canonical-payload authored-relationship-drafts)
            expected-payload-hashes
            (mapv oracle-payload-hash authored-relationship-drafts)
            run (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            selection
            (ontology/record-container-selection!
             ctx {:command/id (random-uuid)
                  :pass-id pass-id
                  :selected-containers [selected-container]})
            selection-settled?
            (h/settle-until!
             #(true? (:selection-recorded
                      (first (ontology/get-source-passes ctx run-id))))
             :timeout-ms 5000)
            root-trace-id (:execution-trace-id run)
            child-a
            (orc/execute ctx child-id
                         {:source-pass-id pass-id :container-key "people"}
                         :parent-tick-id root-trace-id)
            trace-a (:trace-id child-a)
            completion-a (output-owning-completion ctx trace-a)
            relationship-write-a
            (when completion-a
              (completion-write-event
               ctx trace-a completion-a :relationship-drafts))
            hydrated-a
            (when completion-a
              (orc/value-log-resolve-writes
               ctx (:tenant-id ctx) trace-a completion-a))
            command-a (random-uuid)
            facts-before-a (intake-fact-count ctx run-id)
            recorded-a
            (reconcile-attempt! ctx pass-id "people" trace-a command-a)
            first-frontier-converged?
            (h/settle-until!
             #(let [occurrences (read-raw ctx run-id)
                    occurrence-ids (mapv :relationship-draft-id occurrences)
                    projected-run (ontology/get-evolver-run ctx run-id)
                    projected-pass
                    (first (ontology/get-source-passes ctx run-id))
                    projected-attempts (attempts-for ctx run-id)
                    projected-attempt (first projected-attempts)]
                (and (= 3 (count occurrences))
                     (= 1 (count projected-attempts))
                     (= #{:extraction} (:completed-stages projected-run))
                     (= occurrence-ids
                        (:attributed-relationship-drafts projected-run)
                        (:attributed-relationship-drafts projected-pass)
                        (:attributed-relationship-drafts projected-attempt))
                     (= occurrences
                        (associated-occurrences projected-run occurrences)
                        (associated-occurrences projected-pass occurrences)
                        (associated-occurrences projected-attempt occurrences))))
             :timeout-ms 5000)
            raw-a (read-raw ctx run-id)
            attempts-a (attempts-for ctx run-id)
            attempt-a (first attempts-a)
            run-after-a (ontology/get-evolver-run ctx run-id)
            pass-after-a (first (ontology/get-source-passes ctx run-id))
            append-a (:events recorded-a)
            occurrence-events-a (relationship-events append-a)
            facts-after-a (intake-fact-count ctx run-id)
            command-redelivery-a
            (reconcile-attempt! ctx pass-id "people" trace-a command-a)
            redelivery-raw-a (read-raw ctx run-id)
            facts-after-redelivery (intake-fact-count ctx run-id)
            ;; A fresh delivery identity with the exact same immutable attempt
            ;; coordinate must enter ReplayContainerExtractionAttempt, not the
            ;; command-redelivery branch and not a second Reconcile append.
            empty-transactions-before-replay (empty-transaction-count ctx)
            replay-observation
            (let [observe
                  (fn []
                    (let [command
                          (reconcile-attempt!
                           ctx pass-id "people" trace-a (random-uuid))]
                      {:command command
                       :raw (read-raw ctx run-id)
                       :facts (intake-fact-count ctx run-id)
                       :run (ontology/get-evolver-run ctx run-id)
                       :pass (first (ontology/get-source-passes ctx run-id))
                       :attempts (attempts-for ctx run-id)}))]
              (if (= :file-backed storage-kind)
                (observe-replay-with-exact-object-withheld!
                 file-fixture relationship-write-a observe)
                (observe)))
            replay-a (:command replay-observation)
            replay-raw-a (:raw replay-observation)
            facts-after-replay (:facts replay-observation)
            changed-command-facts
            (reconcile-attempt! ctx pass-id "not-people" trace-a command-a)
            changed-command-raw (read-raw ctx run-id)
            facts-after-changed-command (intake-fact-count ctx run-id)
            changed-command-attempts (attempts-for ctx run-id)
            pre-rejection-frontier-converged?
            (h/settle-until!
             #(let [occurrences (read-raw ctx run-id)
                    occurrence-ids (mapv :relationship-draft-id occurrences)
                    projected-run (ontology/get-evolver-run ctx run-id)
                    projected-pass
                    (first (ontology/get-source-passes ctx run-id))
                    projected-attempts (attempts-for ctx run-id)
                    projected-attempt (first projected-attempts)]
                (and (>= (empty-transaction-count ctx)
                         (inc empty-transactions-before-replay))
                     (= raw-a occurrences)
                     (= 1 (count projected-attempts))
                     (= #{:extraction} (:completed-stages projected-run))
                     (= occurrence-ids
                        (:attributed-relationship-drafts projected-run)
                        (:attributed-relationship-drafts projected-pass)
                        (:attributed-relationship-drafts projected-attempt))
                     (= occurrences
                        (associated-occurrences projected-run occurrences)
                        (associated-occurrences projected-pass occurrences)
                        (associated-occurrences projected-attempt occurrences))))
             :timeout-ms 5000)
            invalid-container
            (observe-invalid-container-rejection!
             ctx run-id pass-id trace-a)
            unknown-trace
            (observe-unknown-trace-rejection! ctx run-id pass-id)
            nonterminal
            (observe-real-nonterminal-rejection!
             ctx held-child-id run-id pass-id root-trace-id)
            foreign-child
            (orc/execute
             ctx child-id
             {:source-pass-id pass-id :container-key "people"}
             :parent-tick-id
             (:execution-trace-id (ontology/get-evolver-run ctx foreign-run-id)))
            foreign-lineage
            (observe-foreign-lineage-rejection!
             ctx run-id pass-id (:trace-id foreign-child))
            facts-before-second (intake-fact-count ctx run-id)
            child-b
            (orc/execute ctx child-id
                         {:source-pass-id pass-id :container-key "people"}
                         :parent-tick-id root-trace-id)
            trace-b (:trace-id child-b)
            completion-b (output-owning-completion ctx trace-b)
            hydrated-b
            (when completion-b
              (orc/value-log-resolve-writes
               ctx (:tenant-id ctx) trace-b completion-b))
            recorded-b
            (reconcile-attempt! ctx pass-id "people" trace-b (random-uuid))
            all-projected?
            (h/settle-until! #(= 6 (count (read-raw ctx run-id)))
                             :timeout-ms 5000)
            raw (read-raw ctx run-id)
            attempts (attempts-for ctx run-id)
            run-after-b (ontology/get-evolver-run ctx run-id)
            pass-after-b (first (ontology/get-source-passes ctx run-id))
            append-b (:events recorded-b)
            foreign-run-read (read-raw ctx foreign-run-id)
            missing-tenant-read (read-raw (dissoc ctx :tenant-id) run-id)
            foreign-tenant-read
            (read-raw (assoc ctx :tenant-id (random-uuid)) run-id)]
        (is (nil? (::anom/category selection)) (pr-str selection))
        (is selection-settled?)
        (is (= :success (:status child-a)) (pr-str child-a))
        (is (= :success (:status child-b)) (pr-str child-b))
        (is (= :success (:status foreign-child)) (pr-str foreign-child))
        (is (= authored-concept-drafts
               (get-in child-a [:outputs :concept-drafts])))
        (is (= authored-relationship-drafts
               (get-in child-a [:outputs :relationship-drafts])
               (:relationship-drafts hydrated-a)
               (:relationship-drafts hydrated-b))
            "full runtime context hydrates the exact output-owning completion")
        (is (some? completion-a))
        (is (some? completion-b))
        (is (= 1 (count (output-owning-completions ctx trace-a)))
            "the first tick has one exact successful completion declaring the Relationship output key")
        (is (= 1 (count (output-owning-completions ctx trace-b)))
            "the second tick has one exact successful completion declaring the Relationship output key")
        (is (= 1 (count (completion-write-events
                         ctx trace-a completion-a :relationship-drafts)))
            "tick, public execution key, and authored key locate one exact assigned value event")
        (is (= (orc/value-log-execution-key completion-a)
               (orc/value-log-execution-key relationship-write-a))
            "the exact descriptor event belongs to the output-owning direct-leaf execution")
        (is (= {:event/type :sheet/execution-value-written
                :tick-id trace-a
                :key :relationship-drafts}
               (select-keys relationship-write-a [:event/type :tick-id :key])))
        (is (uuid? (:event/id relationship-write-a))
            "the exact correlated value event carries its v3-assigned durable ID")

        (is (nil? (::anom/category recorded-a)) (pr-str recorded-a))
        (is first-frontier-converged?
            "the complete first-attempt raw/run/pass/attempt projection frontier, including extraction-stage completion, converges before replay or rejection snapshots")
        (is (= 1 (count attempts-a)))
        (is (= {:run-id run-id
                :pass-id pass-id
                :container-key "people"
                :execution-trace-id trace-a
                :outcome :succeeded
                :drafts-produced 1
                :failure-reason nil}
               (select-keys attempt-a
                            [:run-id :pass-id :container-key
                             :execution-trace-id :outcome :drafts-produced
                             :failure-reason])))
        (is (= 4 (count append-a))
            "the attempt and all three occurrences are one command append")
        (is (= :ontology/container-extraction-attempt-recorded
               (:event/type (first append-a))))
        (is (= 3 (count occurrence-events-a)))
        (is (= 4 (- facts-after-a facts-before-a))
            "the public command lands exactly one attempt plus all occurrences")
        (is (every? :event/id append-a))
        (is (every? #(and (contains? (:event/tags %) [:evolution-run run-id])
                          (contains? (:event/tags %) [:source-pass pass-id])
                          (contains? (:event/tags %) [:tick trace-a]))
                    append-a))

        (is (= [0 1 2] (mapv :authored-ordinal raw-a)))
        (is (= [true true false] (mapv :well-formed raw-a)))
        (is (= [nil nil :missing-predicate]
               (mapv :invalidity-reason raw-a)))
        (is (= expected-canonical-payloads
               (mapv :canonical-payload raw-a))
            "every copied payload is the exact independent canonical-v1 encoding")
        (is (= expected-payload-hashes
               (mapv :payload-hash raw-a))
            "every copied hash is SHA-256 over the decoded canonical bytes")
        (is (= (mapv :payload-hash raw-a)
               (mapv (comp oracle-hash-decoded-payload :canonical-payload)
                     raw-a))
            "the standard-Base64 payload itself decodes to the exact hashed bytes")
        (is (= (select-keys (first raw-a)
                           [:canonical-payload :payload-hash])
               (select-keys (second raw-a)
                            [:canonical-payload :payload-hash]))
            "value-equal occurrences have exact equal canonical bytes and hashes")
        (is (not= (select-keys (second raw-a)
                              [:canonical-payload :payload-hash])
                  (select-keys (nth raw-a 2)
                               [:canonical-payload :payload-hash]))
            "the distinct invalid authored value has distinct exact copied evidence")
        (is (= 3 (count (set (map :relationship-draft-id raw-a)))))
        (is (every? #(= attributed-relationship-draft-fields (set (keys %)))
                    raw-a)
            "the raw public projection exposes the complete entity field set and nothing implicit")
        (is (every? uuid? (map :relationship-draft-id raw-a)))
        (is (every? uuid? (map :run raw-a)))
        (is (every? uuid? (map :pass raw-a)))
        (is (every? uuid? (map :attempt raw-a)))
        (is (every? uuid? (map :execution-trace raw-a)))
        (is (every? string? (map :container-key raw-a)))
        (is (every? int? (map :authored-ordinal raw-a)))
        (is (every? string? (map :canonical-payload raw-a)))
        (is (every? #(re-matches
                      #"base64:nippy-canonical-v1:[A-Za-z0-9+/]*={0,2}" %)
                    (map :canonical-payload raw-a)))
        (is (every? #(re-matches #"sha256:[0-9a-f]{64}" %)
                    (map :payload-hash raw-a)))
        (is (every? boolean? (map :well-formed raw-a)))
        (is (every? #(or (nil? %) (keyword? %))
                    (map :invalidity-reason raw-a)))
        (is (every? iso-instant-string? (map :recorded-at raw-a))
            "recorded-at is a present parseable ISO-8601 Instant String")
        (is (every? #(= {:run run-id
                         :pass pass-id
                         :attempt (:attempt-id attempt-a)
                         :container-key "people"
                         :execution-trace trace-a}
                        (select-keys % [:run :pass :attempt :container-key
                                        :execution-trace]))
                    raw-a))
        (let [occurrence-ids-a (mapv :relationship-draft-id raw-a)]
          (is (= 3 (count (:attributed-relationship-drafts run-after-a))))
          (is (= occurrence-ids-a
                 (:attributed-relationship-drafts run-after-a)))
          (is (= raw-a (associated-occurrences run-after-a raw-a))
              "the EvolverRun projection navigates to the exact ordered first-attempt occurrence content")
          (is (= 3 (count (:attributed-relationship-drafts pass-after-a))))
          (is (= occurrence-ids-a
                 (:attributed-relationship-drafts pass-after-a)))
          (is (= raw-a (associated-occurrences pass-after-a raw-a))
              "the SourcePass projection navigates to the exact ordered first-attempt occurrence content")
          (is (= 3 (count (:attributed-relationship-drafts attempt-a))))
          (is (= occurrence-ids-a
                 (:attributed-relationship-drafts attempt-a)))
          (is (= raw-a (associated-occurrences attempt-a raw-a))
              "the first ContainerExtractionAttempt navigates to its exact ordered occurrence content"))

        (is (nil? (::anom/category command-redelivery-a))
            (pr-str command-redelivery-a))
        (is (empty? (:events command-redelivery-a)))
        (is (= raw-a redelivery-raw-a))
        (is (= facts-after-a facts-after-redelivery))
        (is (= 1 (count attempts-a)))
        (is (= 3 (count redelivery-raw-a))
            "same-command redelivery proves delivery idempotency only")

        ;; Covers rule-failure.ReconcileContainerExtractionAttempt.8: the
        ;; stable attempt already exists, so a fresh command cannot reconcile
        ;; a second attempt. It must instead witness
        ;; rule-success.ReplayContainerExtractionAttempt.
        (is (nil? (::anom/category replay-a)) (pr-str replay-a))
        (is (empty? (:events replay-a)))
        (is (= attempt-a (:attempt replay-a))
            "fresh-command exact replay returns the stored attempt fact")
        (is (= raw-a (:attributed-relationship-drafts replay-a))
            "fresh-command exact replay returns every stored occurrence fact")
        (is (= raw-a replay-raw-a))
        (is (= facts-after-a facts-after-replay))
        (is (= 1 (count (:attempts replay-observation))))
        (is (= 3 (count replay-raw-a))
            "exact-coordinate replay preserves immediate event/projection cardinality")
        (is (= run-after-a (:run replay-observation))
            "exact replay preserves the complete public EvolverRun association")
        (is (= pass-after-a (:pass replay-observation))
            "exact replay preserves the complete public SourcePass association")
        (is (= attempts-a (:attempts replay-observation))
            "exact replay preserves every public attempt association")
        (is (= raw-a
               (associated-occurrences (:run replay-observation)
                                       replay-raw-a)
               (associated-occurrences (:pass replay-observation)
                                       replay-raw-a)
               (associated-occurrences
                (first (:attempts replay-observation)) replay-raw-a))
            "replay preserves exact ordered association IDs, content, and cardinality at all three public navigation levels")
        (when (= :file-backed storage-kind)
          (let [descriptor (:descriptor replay-observation)
                physical-path (path-from (:physical-path replay-observation))
                files (physical-files (:root file-fixture))]
            (is (and (map? relationship-write-a)
                     (not (contains? relationship-write-a :value)))
                "the output-owning write contains a descriptor, not inline bytes")
            (is (= #{:file-id :byte-size :content-hash :format}
                   (set (keys descriptor))))
            (is (string? (:file-id descriptor)))
            (is (pos-int? (:byte-size descriptor)))
            (is (re-matches #"sha256:[0-9a-f]{64}"
                            (:content-hash descriptor)))
            (is (= :nippy (:format descriptor)))
            (is (= (:byte-size descriptor)
                   (:physical-bytes replay-observation)))
            (is (= (:content-hash descriptor)
                   (:physical-content-hash replay-observation))
                "JDK SHA-256 of the exact physical object bytes matches the descriptor")
            (is (false? (:original-present-during-replay
                         replay-observation)))
            (is (true? (:withheld-present-during-replay
                        replay-observation))
                "only the exact output object is recoverably withheld during replay")
            (is (regular-file? physical-path)
                "the exact object is restored after the replay observation")
            (is (= (:byte-size descriptor) (Files/size physical-path)))
            (is (seq files))
            (is (every? pos? (map #(.length ^java.io.File %) files))
                "the public LocalFileStore wrote real non-empty physical files")))
        (is (= ::anom/conflict (::anom/category changed-command-facts)))
        (is (= raw-a changed-command-raw))
        (is (= facts-after-a facts-after-changed-command))
        (is (= 1 (count changed-command-attempts)))
        (is (= 3 (count changed-command-raw))
            "changed stable facts under one command identity conflict before mutation")
        (is pre-rejection-frontier-converged?
            "the replay transaction and complete first-attempt public frontier converge before rejection byte snapshots")
        (is (= ::anom/conflict
               (::anom/category (:reconciliation invalid-container))))
        (is (= "Container key is not in the accepted selection"
               (::anom/message (:reconciliation invalid-container)))
            "a Container outside the pass's accepted selection receives the exact typed rejection")
        (is (= #{:event-log :run-projection :pass-projection
                 :attempt-projection :occurrence-projection :intake-facts
                 :projection-bundle}
               (set (keys (:byte-identical invalid-container)))))
        (is (every? true? (vals (:byte-identical invalid-container)))
            "invalid-Container rejection preserves the full event log, intake facts, and every run/pass/attempt/occurrence projection byte-for-byte before another command can intervene")
        (is (:absent-before? unknown-trace)
            "the separate random trace UUID is proven absent before reconciliation")
        (is (:absent-after? unknown-trace)
            "the rejected reconciliation cannot manufacture that trace")
        (is (= ::anom/conflict
               (::anom/category (:reconciliation unknown-trace))))
        (is (= "Execution trace is missing or nonterminal"
               (::anom/message (:reconciliation unknown-trace)))
            "a nonexistent trace receives the public typed missing-trace rejection")
        (is (= #{:event-log :run-projection :pass-projection
                 :attempt-projection :occurrence-projection :intake-facts
                 :projection-bundle}
               (set (keys (:byte-identical unknown-trace)))))
        (is (every? true? (vals (:byte-identical unknown-trace)))
            "unknown-trace rejection preserves event, fact, and every run/pass/attempt/occurrence projection byte-for-byte")
        (is (:reached? nonterminal)
            "the real child reached its deterministic held code leaf")
        (is (:running-linked? nonterminal)
            "the public tick projection durably links the running child to the exact root")
        (is (= {:status :running :parent-tick-id root-trace-id}
               (select-keys (:running-tick nonterminal)
                            [:status :parent-tick-id])))
        (is (= {:source-pass-id pass-id :container-key "people"}
               (:durable-inputs nonterminal))
            "public value-log read-back proves the held child owns the exact pass and selected Container")
        (is (= ::anom/conflict
               (::anom/category (:reconciliation nonterminal))))
        (is (= "Execution trace is missing or nonterminal"
               (::anom/message (:reconciliation nonterminal)))
            "the real existing trace is rejected specifically because it is not terminal")
        (is (every? true?
                    (map nonterminal
                         [:events-unchanged :run-unchanged :pass-unchanged
                          :attempts-unchanged :occurrences-unchanged
                          :facts-unchanged]))
            "nonterminal rejection appends no event and mutates no attempt, occurrence, run, or pass projection")
        (is (= :success (:status (:child-result nonterminal)))
            (pr-str (:child-result nonterminal)))
        (is (:terminal? nonterminal)
            "the released child reaches a durable terminal projection")
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-trace-id}
               (select-keys (:terminal-tick nonterminal)
                            [:status :root-status :parent-tick-id])))
        (is (zero? (:release-count nonterminal)))
        (is (not= ::child-timeout (:child-result nonterminal))
            "the held execution promise settled; no child process leaked")
        (is (= ::anom/conflict
               (::anom/category (:reconciliation foreign-lineage))))
        (is (= "Execution trace is not a child of this Evolution run"
               (::anom/message (:reconciliation foreign-lineage)))
            "a terminal child from another Evolution run receives the exact typed lineage rejection")
        (is (= #{:event-log :run-projection :pass-projection
                 :attempt-projection :occurrence-projection :intake-facts
                 :projection-bundle}
               (set (keys (:byte-identical foreign-lineage)))))
        (is (every? true? (vals (:byte-identical foreign-lineage)))
            "foreign-lineage rejection preserves the immediate event log, intake facts, and every run/pass/attempt/occurrence projection byte-for-byte before child-b can append")
        (is (frozen-byte-identical? (:before foreign-lineage)
                                    (:after foreign-lineage))
            "the complete immediate pre/post foreign-lineage observation is byte-stable")

        (is (nil? (::anom/category recorded-b)) (pr-str recorded-b))
        (is all-projected?)
        (is (= 2 (count attempts)))
        (is (= 4 (count append-b)))
        (is (= 4 (- (intake-fact-count ctx run-id) facts-before-second))
            "the second attempt and its three occurrences append atomically")
        (is (= [0 1 2 0 1 2] (mapv :authored-ordinal raw)))
        (is (= (into expected-canonical-payloads expected-canonical-payloads)
               (mapv :canonical-payload raw)))
        (is (= (into expected-payload-hashes expected-payload-hashes)
               (mapv :payload-hash raw)))
        (is (every? #(= attributed-relationship-draft-fields (set (keys %)))
                    raw))
        (is (every? iso-instant-string? (map :recorded-at raw)))
        (is (= [trace-a trace-a trace-a trace-b trace-b trace-b]
               (mapv :execution-trace raw)))
        (is (= [(:attempt-id (first attempts))
                (:attempt-id (first attempts))
                (:attempt-id (first attempts))
                (:attempt-id (second attempts))
                (:attempt-id (second attempts))
                (:attempt-id (second attempts))]
               (mapv :attempt raw)))
        (is (= 6 (count (set (map :relationship-draft-id raw))))
            "attempt plus authored ordinal, not payload value, owns occurrence identity")
        (let [all-occurrence-ids (mapv :relationship-draft-id raw)
              first-occurrence-ids (subvec all-occurrence-ids 0 3)
              second-occurrence-ids (subvec all-occurrence-ids 3 6)
              first-attempt (first attempts)
              second-attempt (second attempts)]
          (is (= 6 (count (:attributed-relationship-drafts run-after-b))))
          (is (= all-occurrence-ids
                 (:attributed-relationship-drafts run-after-b)))
          (is (= raw (associated-occurrences run-after-b raw))
              "the EvolverRun projection navigates to both attempts' exact ordered occurrence content")
          (is (= 6 (count (:attributed-relationship-drafts pass-after-b))))
          (is (= all-occurrence-ids
                 (:attributed-relationship-drafts pass-after-b)))
          (is (= raw (associated-occurrences pass-after-b raw))
              "the SourcePass projection navigates to both attempts' exact ordered occurrence content")
          (is (= 3 (count (:attributed-relationship-drafts first-attempt))))
          (is (= first-occurrence-ids
                 (:attributed-relationship-drafts first-attempt)))
          (is (= (subvec raw 0 3)
                 (associated-occurrences first-attempt raw))
              "the first attempt retains only its own ordered occurrence content after the second append")
          (is (= 3 (count (:attributed-relationship-drafts second-attempt))))
          (is (= second-occurrence-ids
                 (:attributed-relationship-drafts second-attempt)))
          (is (= (subvec raw 3 6)
                 (associated-occurrences second-attempt raw))
              "the second attempt navigates only to its own ordered occurrence content"))

        (is (empty? foreign-run-read)
            "a run-scoped read never scans another run")
        (is (= ::anom/forbidden (::anom/category missing-tenant-read))
            "the closed public query is deny-by-default")
        (is (or (= ::anom/not-found (::anom/category foreign-tenant-read))
                (= ::anom/forbidden (::anom/category foreign-tenant-read))
                (empty? foreign-tenant-read))
            "an equal run identity under another tenant reveals no occurrences")

        {:storage storage-kind
         :occurrences (mapv #(dissoc (projected-shape %)
                                     :run :pass :attempt :execution-trace)
                            raw)
         :authored-values (:relationship-drafts hydrated-a)})
      (finally
        (release-held-run! run-a)
        (release-held-run! run-b)))))

(deftest attributed-relationship-occurrences-are-atomic-scoped-and-replay-stable
  (testing "the public intake copies exact ordered Relationship occurrences in inline and file-backed storage"
    (is (= 12 (count ev9p1-obligations)
               (count (distinct ev9p1-obligations)))
        "the protected tracer owns exactly 12 distinct frozen obligations")
    (let [storage-root
          (Files/createTempDirectory
           "EV9P1-PROTECTED-LOCAL-FILE-STORE-"
           (make-array java.nio.file.attribute.FileAttribute 0))
          store
          (file-store/start {:type :local
                             :storage-dir-path (str storage-root)})
          file-fixture {:store store :root storage-root}]
      (try
        (let [inline
              (h/with-async-test-context [ctx]
                (storage-case! ctx :inline nil))
              file-backed
              (h/with-async-test-context
                [ctx {:context
                      {:orc/value-storage
                       {:type :file-store
                        :file-store store
                        :prefix "ev9p1-relationship-intake"}
                       :orc/file-store store}}]
                (storage-case! ctx :file-backed file-fixture))]
          (is (= authored-relationship-drafts
                 (:authored-values inline)
                 (:authored-values file-backed)))
          (is (= (:occurrences inline) (:occurrences file-backed))
              "storage placement cannot alter payload, order, eligibility, or reason")
          (is (Files/isDirectory
               storage-root
               (make-array java.nio.file.LinkOption 0)))
          (is (seq (physical-files storage-root))
              "the unique local-store directory and artifacts remain for inspection"))
        (finally
          ;; Stop the public component lifecycle but deliberately retain the
          ;; unique temporary directory and its physical evidence artifacts.
          (file-store/stop store))))))
