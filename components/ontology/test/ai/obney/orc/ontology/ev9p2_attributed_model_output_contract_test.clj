(ns ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test
  "EV-9P2 propagated public integration contract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.
   This one tracer owns exactly the 27 EV-9P2 obligations listed below. Until
   the three ratified public Vars exist and these assertions execute RED, it
   covers zero of them:

   entity-fields.AttributedModelOutput
   entity-fields.CandidateAxiomInput
   entity-relationship.AttributedModelOutput.candidate_axiom_inputs
   entity-relationship.EvolverRun.attributed_model_outputs
   entity-relationship.EvolverRun.candidate_axiom_inputs
   entity-relationship.SourcePass.attributed_model_outputs
   entity-relationship.SourcePass.candidate_axiom_inputs
   invariant.OneAcceptedAttributedModelOutputOwnsEachPass
   invariant.CandidateAxiomInputsStayInTheirAcceptedModelOutput
   rule-failure.BeginAttributedExtraction.3
   rule-failure.BeginAttributedExtraction.4
   rule-success.RecordAcceptedAttributedModelOutput
   rule-failure.RecordAcceptedAttributedModelOutput.1
   rule-failure.RecordAcceptedAttributedModelOutput.2
   rule-failure.RecordAcceptedAttributedModelOutput.3
   rule-failure.RecordAcceptedAttributedModelOutput.4
   rule-failure.RecordAcceptedAttributedModelOutput.5
   rule-failure.RecordAcceptedAttributedModelOutput.6
   rule-failure.RecordAcceptedAttributedModelOutput.7
   rule-failure.RecordAcceptedAttributedModelOutput.8
   rule-failure.RecordAcceptedAttributedModelOutput.9
   rule-failure.RecordAcceptedAttributedModelOutput.10
   rule-failure.RecordAcceptedAttributedModelOutput.11
   rule-failure.RecordAcceptedAttributedModelOutput.12
   rule-success.ReplayAcceptedAttributedModelOutput
   rule-failure.ReplayAcceptedAttributedModelOutput.1
   rule-failure.ReplayAcceptedAttributedModelOutput.2"
  (:require [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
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
           (java.time Instant)
           (java.util Arrays Base64 Random)
           (java.util.concurrent CountDownLatch TimeUnit)))

(def ev9p2-obligations
  ["entity-fields.AttributedModelOutput"
   "entity-fields.CandidateAxiomInput"
   "entity-relationship.AttributedModelOutput.candidate_axiom_inputs"
   "entity-relationship.EvolverRun.attributed_model_outputs"
   "entity-relationship.EvolverRun.candidate_axiom_inputs"
   "entity-relationship.SourcePass.attributed_model_outputs"
   "entity-relationship.SourcePass.candidate_axiom_inputs"
   "invariant.OneAcceptedAttributedModelOutputOwnsEachPass"
   "invariant.CandidateAxiomInputsStayInTheirAcceptedModelOutput"
   "rule-failure.BeginAttributedExtraction.3"
   "rule-failure.BeginAttributedExtraction.4"
   "rule-success.RecordAcceptedAttributedModelOutput"
   "rule-failure.RecordAcceptedAttributedModelOutput.1"
   "rule-failure.RecordAcceptedAttributedModelOutput.2"
   "rule-failure.RecordAcceptedAttributedModelOutput.3"
   "rule-failure.RecordAcceptedAttributedModelOutput.4"
   "rule-failure.RecordAcceptedAttributedModelOutput.5"
   "rule-failure.RecordAcceptedAttributedModelOutput.6"
   "rule-failure.RecordAcceptedAttributedModelOutput.7"
   "rule-failure.RecordAcceptedAttributedModelOutput.8"
   "rule-failure.RecordAcceptedAttributedModelOutput.9"
   "rule-failure.RecordAcceptedAttributedModelOutput.10"
   "rule-failure.RecordAcceptedAttributedModelOutput.11"
   "rule-failure.RecordAcceptedAttributedModelOutput.12"
   "rule-success.ReplayAcceptedAttributedModelOutput"
   "rule-failure.ReplayAcceptedAttributedModelOutput.1"
   "rule-failure.ReplayAcceptedAttributedModelOutput.2"])

(def source {:type :csv :path "fixtures/ev9p2-model-output.csv"})
(def foreign-source
  {:type :csv :path "fixtures/ev9p2-foreign-model-output.csv"})
(def budget
  {:limits [{:dimension :model-calls :amount 4 :enforcement :enforced}]})
(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})
(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(def accepted-model-spec
  {:entity-types [{:type "Person"
                   :kind "entity"
                   :uri-keying-fields ["person id"]}]
   :edges []
   :embed-fields ["name"]
   :linking-keys []})

(def authored-candidates
  ;; Value equality does not collapse occurrences. The final two candidates
  ;; deliberately carry facts that later grounding may reject or not support;
  ;; this pre-grounding intake must retain all four in authored order.
  [{:kind :functional-property :property "person/id"
    :rationale "Each source row declares one person identifier."}
   {:kind :functional-property :property "person/id"
    :rationale "Each source row declares one person identifier."}
   {:kind :subclass-of :subject "UnknownLocalType" :object "Person"
    :rationale "This candidate cannot yet be grounded."}
   {:kind :unsupported-extension :extension "future-axiom-kind"
    :rationale "This candidate is valid Model output but unsupported downstream."}])

(def first-source-ordering-candidates
  [{:kind :source-order-a :rationale "Only the first Source authored this."}])

(def second-source-ordering-candidates
  [{:kind :source-order-b :rationale "Second Source occurrence one."}
   {:kind :source-order-b :rationale "Second Source occurrence two."}])

(def max-producer-input-occurrence-bytes 262144)
(def max-producer-input-intake-bytes 4194304)

(defn- deterministic-boundary-payload [seed byte-count]
  (let [bytes (byte-array byte-count)]
    (.nextBytes (Random. (long seed)) bytes)
    (.encodeToString (Base64/getEncoder) bytes)))

(defn- generated-boundary-candidate [seed byte-count]
  {:kind :generated-boundary-candidate
   :rationale (deterministic-boundary-payload seed byte-count)})

(defn- oversized-occurrence-candidates []
  [(generated-boundary-candidate 11001 196000)])

(defn- oversized-intake-candidates []
  (mapv #(generated-boundary-candidate (+ 12000 %) 190000)
        (range 17)))

(def attributed-model-output-fields
  #{:model-output-id :run :pass :authored-model-trace :acceptance-trace
    :model-spec-revision :output-digest :accepted-at :candidate-axiom-inputs})

(def candidate-axiom-input-fields
  #{:candidate-axiom-input-id :run :pass :model-output :authored-ordinal
    :canonical-payload :payload-hash :recorded-at})

;; Independent canonical-v1 oracle. It intentionally does not call the
;; production canonical encoder/hash used by the command under test.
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
    (record? value) [:record (.getName (class value)) (oracle-map-entries value)]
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

(def accepted-output-digest-version "accepted-model-output-v1")

(defn- accepted-output-digest-composite
  "The ratified semantic digest input. This fixture shape is intentionally
   independent of production code: exact persisted revision identity/body and
   ordered authored Candidate maps, with no reasoning or time fields."
  [revision-id revision-body ordered-candidates]
  {:version accepted-output-digest-version
   :model-spec-revision-id revision-id
   :model-spec-revision-body revision-body
   :candidate-axioms (vec ordered-candidates)})

(defn- oracle-output-digest [revision-id revision-body ordered-candidates]
  ;; JDK SHA-256 over this file's independent canonical-v1 byte encoder. Never
  ;; delegate expected-value construction to the production hash/canonical API.
  (oracle-hash
   (accepted-output-digest-composite
    revision-id revision-body ordered-candidates)))

(def canonical-prefix "base64:nippy-canonical-v1:")

(defn- oracle-payload [value]
  (str canonical-prefix
       (.encodeToString (Base64/getEncoder) (oracle-bytes value))))

(defn- decoded-payload-hash [payload]
  (let [encoded (subs payload (count canonical-prefix))]
    (str "sha256:"
         (lowercase-hex
          (.digest (MessageDigest/getInstance "SHA-256")
                   (.decode (Base64/getDecoder) encoded))))))

(defn- iso-instant? [value]
  (and (string? value)
       (try (Instant/parse value) true (catch Exception _ false))))

(defonce ^:private root-gates (atom {}))
(defonce ^:private author-gates (atom {}))
(defonce ^:private acceptance-gates (atom {}))
(defonce ^:private extract-gates (atom {}))
(defonce ^:private readback-gates (atom {}))

(defn hold-root [{:keys [inputs]}]
  (let [{:keys [reached release]} (get @root-gates (:evolution-run-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    {:root-released true}))

(defn gated-attributed-model-output-readback [ctx run-id]
  (let [{:keys [reached release observed return-mode mismatched-trace-id]}
        (get @readback-gates run-id)
        projected-rows (ontology/get-attributed-model-outputs ctx run-id)
        returned-rows
        (case return-mode
          :exact projected-rows
          :empty []
          :mismatched
          (mapv #(assoc % :acceptance-trace mismatched-trace-id)
                projected-rows))]
    (reset! observed {:run-id run-id
                      :rows projected-rows
                      :returned-rows returned-rows})
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    returned-rows))

(defn author-model-output [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "Model-authored explanation is not accepted payload provenance."
   :model-spec accepted-model-spec
   :candidate-axioms {:axioms authored-candidates}})

(defn author-empty-model-output [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "The Model honestly authored no pre-grounding candidates."
   :model-spec accepted-model-spec
   :candidate-axioms {:axioms []}})

(defn author-malformed-candidate-envelope [{:keys [inputs]}]
  ;; The permissive fixture schema deliberately lets a real successful Model
  ;; child durably author this malformed outer envelope. Reconciliation, not
  ;; the ORC write-schema gate, owns the accepted-intake refusal under test.
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "The authored Candidate payload lacks the required outer envelope."
   :model-spec accepted-model-spec
   :candidate-axioms authored-candidates})

(defn author-oversized-candidate-occurrence [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "One valid Candidate occurrence exceeds its canonical byte bound."
   :model-spec accepted-model-spec
   :candidate-axioms {:axioms (oversized-occurrence-candidates)}})

(defn author-oversized-candidate-intake [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "Every Candidate is bounded, but their canonical byte sum is not."
   :model-spec accepted-model-spec
   :candidate-axioms {:axioms (oversized-intake-candidates)}})

(defn author-first-source-ordering-output [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "First Source ordering fixture."
   :model-spec accepted-model-spec
   :candidate-axioms {:axioms first-source-ordering-candidates}})

(defn author-second-source-ordering-output [{:keys [inputs]}]
  {:source-pass-id (:source-pass-id inputs)
   :reasoning "Second Source ordering fixture."
   :model-spec accepted-model-spec
   :candidate-axioms {:axioms second-source-ordering-candidates}})

(defn hold-model-author [{:keys [inputs]}]
  (let [{:keys [reached release]}
        (get @author-gates (:source-pass-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    (author-model-output {:inputs inputs})))

(defn accept-model-output [{:keys [inputs]}]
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
                   :graph-context nil}})]
    (merge
     (select-keys inputs [:source-pass-id :authored-execution-trace-id
                          :model-spec-revision-id])
     (select-keys reconciled [:carry-forward-reconciled?
                              :carry-forward-status])
     canonicalized)))

(defn accept-and-record-model-output
  [{:keys [inputs] :as ctx}]
  (let [accepted (accept-model-output {:inputs inputs})
        revision
        (evolver/record-model-spec-revision!
         ctx (:ontology-id inputs) (:source inputs) (:model-spec accepted))]
    (when-not (:recorded? revision)
      (throw (ex-info "accepted Model-spec revision was not recorded"
                      {:revision revision})))
    (assoc accepted :model-spec-revision-id (:revision-id revision))))

(defn hold-acceptance [{:keys [inputs]}]
  (let [{:keys [reached release]}
        (get @acceptance-gates (:source-pass-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    (accept-model-output {:inputs inputs})))

(defn hold-acceptance-and-record
  [{:keys [inputs] :as ctx}]
  (let [{:keys [reached release]}
        (get @acceptance-gates (:source-pass-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    (accept-and-record-model-output ctx)))

(defn reject-model-output [_]
  (throw (ex-info "deterministic Model acceptance rejected" {:reason :rejected})))

(defn fail-extract [_]
  (throw (ex-info "deterministic post-acceptance Extract failure"
                  {:reason :extract-failed})))

(defn hold-and-fail-extract [{:keys [inputs]}]
  (let [{:keys [reached release]}
        (get @extract-gates (:source-pass-id inputs))]
    (.countDown ^CountDownLatch reached)
    (.await ^CountDownLatch release 30 TimeUnit/SECONDS)
    (throw (ex-info "deterministic post-readback Extract failure"
                    {:reason :extract-failed}))))

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- publish-fixtures! [ctx]
  (let [author-blackboard
        {:source-pass-id :uuid
         :reasoning :string
         :model-spec model/model-spec-contract-schema
         :candidate-axioms model/candidate-axioms-schema}
        author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-author@v1/" (random-uuid))
              (orc/blackboard author-blackboard)
              (orc/code "author Model output"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-model-output"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        empty-author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-empty-author@v1/" (random-uuid))
              (orc/blackboard author-blackboard)
              (orc/code "author empty Model output"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-empty-model-output"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        malformed-envelope-author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-malformed-envelope-author@v1/"
                   (random-uuid))
              (orc/blackboard
               (assoc author-blackboard :candidate-axioms
                      (get-in model/candidate-axioms-schema [2 2])))
              (orc/code "author malformed Candidate outer envelope"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-malformed-candidate-envelope"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        oversized-occurrence-author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-oversized-occurrence-author@v1/"
                   (random-uuid))
              (orc/blackboard author-blackboard)
              (orc/code "author one over-bound Candidate occurrence"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-oversized-candidate-occurrence"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        oversized-intake-author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-oversized-intake-author@v1/"
                   (random-uuid))
              (orc/blackboard author-blackboard)
              (orc/code "author aggregate over-bound Candidate intake"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-oversized-candidate-intake"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        first-source-ordering-author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-first-source-ordering-author@v1/"
                   (random-uuid))
              (orc/blackboard author-blackboard)
              (orc/code "author first Source ordering output"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-first-source-ordering-output"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        second-source-ordering-author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-second-source-ordering-author@v1/"
                   (random-uuid))
              (orc/blackboard author-blackboard)
              (orc/code "author second Source ordering output"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-second-source-ordering-output"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        held-author
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-held-author@v1/" (random-uuid))
              (orc/blackboard author-blackboard)
              (orc/code "hold Model author"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/hold-model-author"
                :reads [:source-pass-id]
                :writes [:source-pass-id :reasoning :model-spec
                         :candidate-axioms])))
        acceptance-blackboard
        {:source-pass-id :uuid
         :authored-execution-trace-id :uuid
         :model-spec-revision-id :uuid
         :ontology-id :uuid
         :source schemas/registered-source
         :model-spec model/model-spec-contract-schema
         :carry-forward-reconciled? :boolean
         :carry-forward-status :keyword}
        acceptance
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-acceptance@v1/" (random-uuid))
              (orc/blackboard acceptance-blackboard)
              (orc/code "accept Model output deterministically"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/accept-model-output"
                :reads [:source-pass-id :authored-execution-trace-id
                        :model-spec-revision-id :model-spec]
                :writes [:source-pass-id :authored-execution-trace-id
                         :model-spec-revision-id :model-spec
                         :carry-forward-reconciled? :carry-forward-status])))
        recording-acceptance
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-recording-acceptance@v1/"
                   (random-uuid))
              (orc/blackboard acceptance-blackboard)
              (orc/code "accept and record Model output"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/accept-and-record-model-output"
                :reads [:source-pass-id :authored-execution-trace-id
                        :ontology-id :source :model-spec]
                :writes [:source-pass-id :authored-execution-trace-id
                         :model-spec-revision-id :model-spec
                         :carry-forward-reconciled? :carry-forward-status])))
        dual-mode-model-target
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-dual-mode-model-target@v1/"
                   (random-uuid))
              (orc/blackboard
               (assoc acceptance-blackboard
                      :mode :keyword
                      :reasoning :string
                      :candidate-axioms model/candidate-axioms-schema))
              (orc/fallback "run explicit Model stage mode"
                (orc/sequence "run author mode"
                  (orc/condition "author mode"
                    :check {:key :mode :op :equals :value :author})
                  (orc/code "author Model output"
                    :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/author-model-output"
                    :reads [:source-pass-id]
                    :writes [:source-pass-id :reasoning :model-spec
                             :candidate-axioms]))
                (orc/sequence "run acceptance mode"
                  (orc/condition "acceptance mode"
                    :check {:key :mode :op :equals :value :acceptance})
                  (orc/code "hold, accept, and record Model output"
                    :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/hold-acceptance-and-record"
                    :reads [:source-pass-id :authored-execution-trace-id
                            :ontology-id :source :model-spec]
                    :writes [:source-pass-id :authored-execution-trace-id
                             :model-spec-revision-id :model-spec
                             :carry-forward-reconciled?
                             :carry-forward-status])))))
        held-acceptance
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-held-acceptance@v1/" (random-uuid))
              (orc/blackboard acceptance-blackboard)
              (orc/code "hold Model acceptance"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/hold-acceptance"
                :reads [:source-pass-id :authored-execution-trace-id
                        :model-spec-revision-id :model-spec]
                :writes [:source-pass-id :authored-execution-trace-id
                         :model-spec-revision-id :model-spec
                         :carry-forward-reconciled? :carry-forward-status])))
        builder-acceptance
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-builder-acceptance@v1/"
                   (random-uuid))
              (orc/blackboard acceptance-blackboard)
              (orc/code "hold, accept, and record Model output"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/hold-acceptance-and-record"
                :reads [:source-pass-id :authored-execution-trace-id
                        :ontology-id :source :model-spec]
                :writes [:source-pass-id :authored-execution-trace-id
                         :model-spec-revision-id :model-spec
                         :carry-forward-reconciled? :carry-forward-status])))
        rejected-acceptance
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-rejected-acceptance@v1/" (random-uuid))
              (orc/blackboard acceptance-blackboard)
              (orc/code "reject Model output deterministically"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/reject-model-output"
                :reads [:source-pass-id :authored-execution-trace-id
                        :model-spec-revision-id :model-spec]
                :writes [:source-pass-id :authored-execution-trace-id
                         :model-spec-revision-id :model-spec])))
        failed-extract
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-failed-extract@v1/" (random-uuid))
              (orc/blackboard
               {:source-pass-id :uuid :container-key :string
                :concept-drafts extract/concept-drafts-schema
                :relationship-drafts extract/relationship-drafts-schema})
              (orc/code "fail after accepted Model output"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/fail-extract"
                :reads [:source-pass-id :container-key]
                :writes [:concept-drafts :relationship-drafts])))
        held-failed-extract
        (orc/build-workflow!
         ctx (orc/workflow
              (str "ontology-evolution/ev9p2-held-failed-extract@v1/"
                   (random-uuid))
              (orc/blackboard
               {:source-pass-id :uuid
                :concept-drafts extract/concept-drafts-schema
                :relationship-drafts extract/relationship-drafts-schema})
              (orc/code "hold first Extract node, then fail"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/hold-and-fail-extract"
                :reads [:source-pass-id]
                :writes [:concept-drafts :relationship-drafts])))
        attributed-workflow
        (ontology/attributed-model-extraction-workflow
         {:name (str "ontology-evolution/ev9p2-attributed-model-extraction@v1/"
                     (random-uuid))
          :blackboard-schema
          {:ontology-id :uuid
           :source schemas/registered-source
           :reasoning :string
           :model-spec model/model-spec-contract-schema
           :candidate-axioms model/candidate-axioms-schema
           :model-spec-revision-id :uuid
           :carry-forward-reconciled? :boolean
           :carry-forward-status :keyword
           :concept-drafts extract/concept-drafts-schema
           :relationship-drafts extract/relationship-drafts-schema}
          :model-author
          {:target-sheet-id author
           :reads [:source-pass-id]
           :writes [:reasoning :model-spec :candidate-axioms]}
          :model-acceptance
          {:target-sheet-id builder-acceptance
           :reads [:source-pass-id :authored-execution-trace-id
                   :ontology-id :source :model-spec]
           :writes [:model-spec-revision-id :model-spec
                    :carry-forward-reconciled? :carry-forward-status]}
          :extract
          {:target-sheet-id held-failed-extract
           :reads [:source-pass-id]
           :writes [:concept-drafts :relationship-drafts]}
          :readback-timeout-ms 5000})
        attributed-workflow-id (orc/build-workflow! ctx attributed-workflow)
        root
        (orc/build-workflow!
         ctx (orc/workflow
              ontology/canonical-evolution-workflow-name
              (orc/blackboard
               {:evolution-run-id :uuid :ontology-id :uuid :goal :string
                :sources [:vector [:map [:type :keyword] [:path :string]]]
                :budget [:map [:limits [:vector [:map
                                                 [:dimension :keyword]
                                                 [:amount :int]
                                                 [:enforcement :keyword]]]]]
                :retrieval-profile [:map
                                    [:name :string]
                                    [:signals [:vector [:map
                                                        [:signal :keyword]
                                                        [:requirement :keyword]]]]]
                :mandatory-stages [:set :keyword]
                :max-container-extraction-attempts :int
                :root-released :boolean})
              (orc/code "hold canonical Evolution root"
                :fn "ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test/hold-root"
                :reads [:evolution-run-id]
                :writes [:root-released])))]
    (doseq [[id description]
            [[author "EV-9P2 Model author"]
             [empty-author "EV-9P2 empty Model author"]
             [malformed-envelope-author
              "EV-9P2 malformed Candidate-envelope Model author"]
             [oversized-occurrence-author
              "EV-9P2 over-bound Candidate-occurrence Model author"]
             [oversized-intake-author
              "EV-9P2 aggregate over-bound Candidate-intake Model author"]
             [first-source-ordering-author
              "EV-9P2 first Source ordering Model author"]
             [second-source-ordering-author
              "EV-9P2 second Source ordering Model author"]
             [held-author "EV-9P2 held Model author"]
             [acceptance "EV-9P2 deterministic acceptance"]
             [recording-acceptance "EV-9P2 recording deterministic acceptance"]
             [dual-mode-model-target "EV-9P2 dual-mode Model target"]
             [held-acceptance "EV-9P2 held deterministic acceptance"]
             [builder-acceptance "EV-9P2 builder deterministic acceptance"]
             [rejected-acceptance "EV-9P2 rejected deterministic acceptance"]
             [failed-extract "EV-9P2 deterministic failed Extract"]
             [held-failed-extract "EV-9P2 held failed Extract target"]
             [attributed-workflow-id "EV-9P2 attributed Model extraction"]
             [root "EV-9P2 held canonical Evolution root"]]]
      (publish! ctx id description))
    {:author author :empty-author empty-author
     :malformed-envelope-author malformed-envelope-author
     :oversized-occurrence-author oversized-occurrence-author
     :oversized-intake-author oversized-intake-author
     :first-source-ordering-author first-source-ordering-author
     :second-source-ordering-author second-source-ordering-author
     :held-author held-author
     :acceptance acceptance
     :recording-acceptance recording-acceptance
     :dual-mode-model-target dual-mode-model-target
     :held-acceptance held-acceptance
     :builder-acceptance builder-acceptance
     :rejected-acceptance rejected-acceptance
     :failed-extract failed-extract
     :held-failed-extract held-failed-extract
     :attributed-workflow attributed-workflow-id
     :root root}))

(defn- create-ontology! [ctx label]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-9P2 " label " " (random-uuid)) :scope :custom})))

(defn- run-request
  ([ontology-id run-id]
   (run-request ontology-id run-id [source]))
  ([ontology-id run-id sources]
  {:command/id run-id :ontology-id ontology-id
   :goal "Retain exact accepted Model output"
   :sources sources :budget budget :retrieval-profile retrieval-profile
   :mandatory-stages mandatory-stages :max-container-extraction-attempts 2}))

(defn- start-held-run!
  ([ctx ontology-id]
   (start-held-run! ctx ontology-id [source]))
  ([ctx ontology-id sources]
  (let [run-id (random-uuid)
        reached (CountDownLatch. 1)
        release (CountDownLatch. 1)
        _ (swap! root-gates assoc run-id {:reached reached :release release})
        execution (future (ontology/run-evolution!
                           ctx (run-request ontology-id run-id sources)))
        linked? (h/settle-until!
                 #(and (uuid? (:execution-trace-id
                               (ontology/get-evolver-run ctx run-id)))
                       (= (count sources)
                          (count (ontology/get-source-passes ctx run-id))))
                 :timeout-ms 5000)
        reached? (.await reached 5 TimeUnit/SECONDS)]
    {:run-id run-id :execution execution :release release
     :linked? linked? :reached? reached?})))

(defn- release-run! [{:keys [run-id execution release]}]
  (when release (.countDown ^CountDownLatch release))
  (when execution (deref execution 10000 ::run-timeout))
  (swap! root-gates dissoc run-id))

(defn- all-events [ctx] (vec (h/read-all-events ctx)))

(defn- intake-fact-count [ctx run-id]
  (count
   (filter #(and (= run-id (:run-id %))
                 (or (contains? % :model-output-id)
                     (contains? % :candidate-axiom-input-id)))
           (all-events ctx))))

(defn- intake-failure-fact-count [ctx run-id]
  (count
   (filter #(and (= run-id (:run-id %))
                 (contains? % :intake-failure-id))
           (all-events ctx))))

(defn- frozen-equal? [a b]
  (Arrays/equals ^bytes (nippy/freeze a) ^bytes (nippy/freeze b)))

(defn- tick-events [ctx trace-id]
  (filterv #(= trace-id (:tick-id %)) (all-events ctx)))

(defn- child-start-events [ctx parent-trace-id sheet-id]
  (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                 (= parent-trace-id (:parent-tick-id %))
                 (= sheet-id (:sheet-id %)))
           (all-events ctx)))

(defn- event-index [events target]
  (first (keep-indexed #(when (= %2 target) %1) events)))

(defn- output-completion [ctx trace-id output-key]
  (first
   (filter #(and (= :sheet/node-execution-completed (:event/type %))
                 (= :success (:status %))
                 (some #{output-key} (:write-keys %)))
           (tick-events ctx trace-id))))

(defn- output-write-event [ctx trace-id completion output-key]
  (let [execution-key (orc/value-log-execution-key completion)]
    (first
     (filter #(and (= :sheet/execution-value-written (:event/type %))
                   (= output-key (:key %))
                   (= execution-key (orc/value-log-execution-key %)))
             (tick-events ctx trace-id)))))

(defn- execute-author! [ctx sheet-id pass-id root-trace-id]
  (orc/execute ctx sheet-id {:source-pass-id pass-id}
               :parent-tick-id root-trace-id))

(defn- execute-acceptance! [ctx sheet-id pass-id authored-id revision-id
                            root-trace-id]
  (orc/execute ctx sheet-id
               {:source-pass-id pass-id
                :authored-execution-trace-id authored-id
                :model-spec-revision-id revision-id
                :model-spec accepted-model-spec}
               :parent-tick-id root-trace-id))

(defn- reconcile! [ctx pass-id authored-id acceptance-id command-id]
  ;; Direct compile-time use of the ratified public boundary. Never replace
  ;; this with ns-resolve, reflection, a private command processor, or a shim.
  (ontology/reconcile-accepted-model-output!
   ctx {:command/id command-id
        :pass-id pass-id
        :authored-execution-trace-id authored-id
        :acceptance-execution-trace-id acceptance-id}))

(defn- read-outputs [ctx run-id]
  ;; Direct compile-time use of the ratified authorized run-scoped query.
  (ontology/get-attributed-model-outputs ctx run-id))

(defn- observation [ctx run-id]
  {:events (all-events ctx)
   :run (ontology/get-evolver-run ctx run-id)
   :passes (ontology/get-source-passes ctx run-id)
   :outputs (read-outputs ctx run-id)})

(defn- physical-path [store write-event]
  (Paths/get
   (str (:file-path
         (file-store/locate-file
          store {:file-id (get-in write-event [:value-reference :file-id])})))
   (make-array String 0)))

(defn- replay-with-candidate-object-withheld!
  [ctx store write-event run-id pass-id authored-id acceptance-id]
  (let [original (physical-path store write-event)
        withheld (.resolveSibling original
                                  (str (.getFileName original) ".withheld"))
        before (observation ctx run-id)]
    ;; The replay coordinate is resolved before hydration: only the exact
    ;; authored candidate object is recoverably withheld.
    (Files/move original withheld
                (into-array StandardCopyOption
                            [StandardCopyOption/REPLACE_EXISTING]))
    (try
      {:result (reconcile! ctx pass-id authored-id acceptance-id (random-uuid))
       :original-present? (Files/exists original (make-array java.nio.file.LinkOption 0))
       :withheld-present? (Files/exists withheld (make-array java.nio.file.LinkOption 0))
       :before before}
      (finally
        (Files/move withheld original
                    (into-array StandardCopyOption
                                [StandardCopyOption/REPLACE_EXISTING]))))))

(defn- terminal-run-first-reconciliation-case! [ctx]
  (let [{:keys [author acceptance]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "terminal-before-first-reconcile")
        held-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? held-run))
      (is (:reached? held-run))
      (let [run-id (:run-id held-run)
            run (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id run)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            authored (execute-author! ctx author pass-id root-id)
            accepted (execute-acceptance!
                      ctx acceptance pass-id (:trace-id authored)
                      (:revision-id revision) root-id)
            cancellation
            (ontology/cancel-evolution-run!
             ctx {:command/id (random-uuid) :run-id run-id})
            terminal?
            (h/settle-until!
             #(= :terminal (:lifecycle
                            (ontology/get-evolver-run ctx run-id)))
             :timeout-ms 5000)
            before (observation ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            rejected
            (reconcile! ctx pass-id (:trace-id authored)
                        (:trace-id accepted) (random-uuid))
            after (observation ctx run-id)
            facts-after (intake-fact-count ctx run-id)]
        (is (true? (:recorded? revision)) (pr-str revision))
        (is (= :success (:status authored)) (pr-str authored))
        (is (= :success (:status accepted)) (pr-str accepted))
        (is (= 3 (count (set [(:trace-id authored)
                              (:trace-id accepted) root-id]))))
        (is terminal? (pr-str cancellation))
        (is (= :terminal (:lifecycle (:run before))))
        (is (= :cancelled (:outcome (:run before))))
        (is (= ::anom/conflict (::anom/category rejected)) (pr-str rejected))
        (is (= "Evolution run is not reconcilable"
               (::anom/message rejected)))
        (is (= facts-before facts-after 0))
        (is (empty? (:outputs before)))
        (is (empty? (:outputs after)))
        (is (empty? (:attributed-model-outputs (:run before))))
        (is (empty? (:candidate-axiom-inputs (:run before))))
        (is (every? empty?
                    (mapcat (juxt :attributed-model-outputs
                                  :candidate-axiom-inputs)
                            (:passes before))))
        (is (frozen-equal? before after)
            "terminal-run rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
      (finally
        (release-run! held-run)))))

(defn- foreign-authored-trace-first-reconciliation-case! [ctx]
  (let [{:keys [author acceptance]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "foreign-author-before-first-reconcile")
        owning-run (start-held-run! ctx ontology-id)
        foreign-run (start-held-run! ctx ontology-id)]
    (try
      (is (every? true? [(:linked? owning-run) (:reached? owning-run)
                         (:linked? foreign-run) (:reached? foreign-run)]))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            foreign (ontology/get-evolver-run ctx (:run-id foreign-run))
            pass (first (ontology/get-source-passes ctx run-id))
            foreign-pass
            (first (ontology/get-source-passes ctx (:run-id foreign-run)))
            pass-id (:pass-id pass)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            foreign-authored
            (execute-author! ctx author (:pass-id foreign-pass)
                             (:execution-trace-id foreign))
            owning-acceptance
            (execute-acceptance! ctx acceptance pass-id
                                 (:trace-id foreign-authored)
                                 (:revision-id revision)
                                 (:execution-trace-id owning))
            before (observation ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            rejected
            (reconcile! ctx pass-id (:trace-id foreign-authored)
                        (:trace-id owning-acceptance) (random-uuid))
            after (observation ctx run-id)
            facts-after (intake-fact-count ctx run-id)]
        (is (true? (:recorded? revision)) (pr-str revision))
        (is (= :success (:status foreign-authored))
            (pr-str foreign-authored))
        (is (= :success (:status owning-acceptance))
            (pr-str owning-acceptance))
        (is (= (:execution-trace-id foreign)
               (:parent-tick-id
                (orc/get-tick ctx (:trace-id foreign-authored)))))
        (is (= (:execution-trace-id owning)
               (:parent-tick-id
                (orc/get-tick ctx (:trace-id owning-acceptance)))))
        (is (= pass-id
               (:source-pass-id
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) (:trace-id owning-acceptance)
                 (orc/get-tick-blackboard ctx (:trace-id owning-acceptance))
                 [:source-pass-id]))))
        (is (= ::anom/conflict (::anom/category rejected)) (pr-str rejected))
        (is (= facts-before facts-after 0))
        (is (empty? (:outputs before)))
        (is (empty? (:outputs after)))
        (is (empty? (:attributed-model-outputs (:run before))))
        (is (empty? (:candidate-axiom-inputs (:run before))))
        (is (every? empty?
                    (mapcat (juxt :attributed-model-outputs
                                  :candidate-axiom-inputs)
                            (:passes before))))
        (is (frozen-equal? before after)
            "foreign authored-trace rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
      (finally
        (release-run! owning-run)
        (release-run! foreign-run)))))

(defn- foreign-acceptance-trace-first-reconciliation-case! [ctx]
  (let [{:keys [author acceptance]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "foreign-acceptance-before-first-reconcile")
        owning-run (start-held-run! ctx ontology-id)
        foreign-run (start-held-run! ctx ontology-id)]
    (try
      (is (every? true? [(:linked? owning-run) (:reached? owning-run)
                         (:linked? foreign-run) (:reached? foreign-run)]))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            foreign (ontology/get-evolver-run ctx (:run-id foreign-run))
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            owning-authored
            (execute-author! ctx author pass-id (:execution-trace-id owning))
            foreign-acceptance
            (execute-acceptance! ctx acceptance pass-id
                                 (:trace-id owning-authored)
                                 (:revision-id revision)
                                 (:execution-trace-id foreign))
            acceptance-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id foreign-acceptance)
             (orc/get-tick-blackboard ctx (:trace-id foreign-acceptance))
             [:source-pass-id :authored-execution-trace-id
              :model-spec-revision-id :model-spec])
            before (observation ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            rejected
            (reconcile! ctx pass-id (:trace-id owning-authored)
                        (:trace-id foreign-acceptance) (random-uuid))
            after (observation ctx run-id)
            facts-after (intake-fact-count ctx run-id)]
        (is (true? (:recorded? revision)) (pr-str revision))
        (is (= :success (:status owning-authored))
            (pr-str owning-authored))
        (is (= :success (:status foreign-acceptance))
            (pr-str foreign-acceptance))
        (is (= (:execution-trace-id owning)
               (:parent-tick-id
                (orc/get-tick ctx (:trace-id owning-authored)))))
        (is (= (:execution-trace-id foreign)
               (:parent-tick-id
                (orc/get-tick ctx (:trace-id foreign-acceptance)))))
        (is (= {:source-pass-id pass-id
                :authored-execution-trace-id (:trace-id owning-authored)
                :model-spec-revision-id (:revision-id revision)
                :model-spec accepted-model-spec}
               acceptance-evidence))
        (is (= ::anom/conflict (::anom/category rejected)) (pr-str rejected))
        (is (= facts-before facts-after 0))
        (is (empty? (:outputs before)))
        (is (empty? (:outputs after)))
        (is (empty? (:attributed-model-outputs (:run before))))
        (is (empty? (:candidate-axiom-inputs (:run before))))
        (is (every? empty?
                    (mapcat (juxt :attributed-model-outputs
                                  :candidate-axiom-inputs)
                            (:passes before))))
        (is (frozen-equal? before after)
            "foreign acceptance-trace rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
      (finally
        (release-run! owning-run)
        (release-run! foreign-run)))))

(defn- nonterminal-authored-trace-first-reconciliation-case! [ctx]
  (let [{:keys [held-author acceptance]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "nonterminal-author-before-first-reconcile")
        owning-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            author-reached (CountDownLatch. 1)
            author-release (CountDownLatch. 1)
            _ (swap! author-gates assoc pass-id
                     {:reached author-reached :release author-release})
            author-future
            (future (execute-author! ctx held-author pass-id root-id))]
        (try
          (let [author-held? (.await author-reached 5 TimeUnit/SECONDS)
                author-starts (child-start-events ctx root-id held-author)
                authored-id (:tick-id (first author-starts))
                authored-tick (orc/get-tick ctx authored-id)
                authored-pass-evidence
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) authored-id
                 (orc/get-tick-blackboard ctx authored-id)
                 [:source-pass-id])
                owning-acceptance
                (execute-acceptance! ctx acceptance pass-id authored-id
                                     (:revision-id revision) root-id)
                acceptance-tick
                (orc/get-tick ctx (:trace-id owning-acceptance))
                before (observation ctx run-id)
                facts-before (intake-fact-count ctx run-id)
                rejected
                (reconcile! ctx pass-id authored-id
                            (:trace-id owning-acceptance) (random-uuid))
                after (observation ctx run-id)
                facts-after (intake-fact-count ctx run-id)]
            (is (true? (:recorded? revision)) (pr-str revision))
            (is author-held?)
            (is (= 1 (count author-starts)))
            (is (= {:status :running :parent-tick-id root-id}
                   (select-keys authored-tick [:status :parent-tick-id])))
            (is (= {:source-pass-id pass-id} authored-pass-evidence))
            (is (= :success (:status owning-acceptance))
                (pr-str owning-acceptance))
            (is (= {:status :completed :root-status :success
                    :parent-tick-id root-id}
                   (select-keys acceptance-tick
                                [:status :root-status :parent-tick-id])))
            (is (= ::anom/conflict (::anom/category rejected))
                (pr-str rejected))
            (is (= facts-before facts-after 0))
            (is (empty? (:outputs before)))
            (is (empty? (:outputs after)))
            (is (empty? (:attributed-model-outputs (:run before))))
            (is (empty? (:candidate-axiom-inputs (:run before))))
            (is (every? empty?
                        (mapcat (juxt :attributed-model-outputs
                                      :candidate-axiom-inputs)
                                (:passes before))))
            (is (frozen-equal? before after)
                "nonterminal authored-trace rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
          (finally
            (.countDown author-release)
            (let [settled (deref author-future 10000 ::author-timeout)]
              (is (= :success (:status settled)) (pr-str settled)))
            (swap! author-gates dissoc pass-id))))
      (finally
        (release-run! owning-run)))))

(defn- nonterminal-acceptance-trace-first-reconciliation-case! [ctx]
  (let [{:keys [author held-acceptance]} (publish-fixtures! ctx)
        ontology-id
        (create-ontology! ctx "nonterminal-acceptance-before-first-reconcile")
        owning-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            authored (execute-author! ctx author pass-id root-id)
            acceptance-reached (CountDownLatch. 1)
            acceptance-release (CountDownLatch. 1)
            _ (swap! acceptance-gates assoc pass-id
                     {:reached acceptance-reached :release acceptance-release})
            acceptance-future
            (future
              (execute-acceptance! ctx held-acceptance pass-id
                                   (:trace-id authored) (:revision-id revision)
                                   root-id))]
        (try
          (let [acceptance-held?
                (.await acceptance-reached 5 TimeUnit/SECONDS)
                acceptance-starts
                (child-start-events ctx root-id held-acceptance)
                acceptance-id (:tick-id (first acceptance-starts))
                acceptance-tick (orc/get-tick ctx acceptance-id)
                acceptance-evidence
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) acceptance-id
                 (orc/get-tick-blackboard ctx acceptance-id)
                 [:source-pass-id :authored-execution-trace-id
                  :model-spec-revision-id :model-spec])
                before (observation ctx run-id)
                facts-before (intake-fact-count ctx run-id)
                rejected
                (reconcile! ctx pass-id (:trace-id authored)
                            acceptance-id (random-uuid))
                after (observation ctx run-id)
                facts-after (intake-fact-count ctx run-id)]
            (is (true? (:recorded? revision)) (pr-str revision))
            (is (= :success (:status authored)) (pr-str authored))
            (is (= {:status :completed :root-status :success
                    :parent-tick-id root-id}
                   (select-keys (orc/get-tick ctx (:trace-id authored))
                                [:status :root-status :parent-tick-id])))
            (is acceptance-held?)
            (is (= 1 (count acceptance-starts)))
            (is (= {:status :running :parent-tick-id root-id}
                   (select-keys acceptance-tick
                                [:status :parent-tick-id])))
            (is (= {:source-pass-id pass-id
                    :authored-execution-trace-id (:trace-id authored)
                    :model-spec-revision-id (:revision-id revision)
                    :model-spec accepted-model-spec}
                   acceptance-evidence))
            (is (= ::anom/conflict (::anom/category rejected))
                (pr-str rejected))
            (is (= facts-before facts-after 0))
            (is (empty? (:outputs before)))
            (is (empty? (:outputs after)))
            (is (empty? (:attributed-model-outputs (:run before))))
            (is (empty? (:candidate-axiom-inputs (:run before))))
            (is (every? empty?
                        (mapcat (juxt :attributed-model-outputs
                                      :candidate-axiom-inputs)
                                (:passes before))))
            (is (frozen-equal? before after)
                "nonterminal acceptance-trace rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
          (finally
            (.countDown acceptance-release)
            (let [settled (deref acceptance-future
                                  10000 ::acceptance-timeout)]
              (is (= :success (:status settled)) (pr-str settled)))
            (swap! acceptance-gates dissoc pass-id))))
      (finally
        (release-run! owning-run)))))

(defn- missing-revision-first-reconciliation-case! [ctx]
  (let [{:keys [author acceptance]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "missing-revision-before-first-reconcile")
        owning-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            authored (execute-author! ctx author pass-id root-id)
            missing-revision-id
            (loop [candidate (random-uuid)]
              (if (nil? (ontology/get-model-spec-revision ctx candidate))
                candidate
                (recur (random-uuid))))
            missing-before?
            (nil? (ontology/get-model-spec-revision ctx missing-revision-id))
            acceptance-result
            (execute-acceptance! ctx acceptance pass-id (:trace-id authored)
                                 missing-revision-id root-id)
            acceptance-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id acceptance-result)
             (orc/get-tick-blackboard ctx (:trace-id acceptance-result))
             [:source-pass-id :authored-execution-trace-id
              :model-spec-revision-id :model-spec])
            before (observation ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            rejected
            (reconcile! ctx pass-id (:trace-id authored)
                        (:trace-id acceptance-result) (random-uuid))
            after (observation ctx run-id)
            facts-after (intake-fact-count ctx run-id)
            missing-after?
            (nil? (ontology/get-model-spec-revision ctx missing-revision-id))]
        (is (= :success (:status authored)) (pr-str authored))
        (is (= :success (:status acceptance-result))
            (pr-str acceptance-result))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx (:trace-id authored))
                            [:status :root-status :parent-tick-id])))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx (:trace-id acceptance-result))
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id pass-id
                :authored-execution-trace-id (:trace-id authored)
                :model-spec-revision-id missing-revision-id
                :model-spec accepted-model-spec}
               acceptance-evidence))
        (is missing-before?)
        (is (= ::anom/conflict (::anom/category rejected)) (pr-str rejected))
        (is missing-after?
            "reconciliation cannot manufacture the missing accepted revision")
        (is (= facts-before facts-after 0))
        (is (empty? (:outputs before)))
        (is (empty? (:outputs after)))
        (is (empty? (:attributed-model-outputs (:run before))))
        (is (empty? (:candidate-axiom-inputs (:run before))))
        (is (every? empty?
                    (mapcat (juxt :attributed-model-outputs
                                  :candidate-axiom-inputs)
                            (:passes before))))
        (is (frozen-equal? before after)
            "missing-revision rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
      (finally
        (release-run! owning-run)))))

(defn- foreign-ontology-revision-first-reconciliation-case! [ctx]
  (let [{:keys [author acceptance]} (publish-fixtures! ctx)
        owning-ontology-id
        (create-ontology! ctx "owning-ontology-before-first-reconcile")
        foreign-ontology-id
        (create-ontology! ctx "foreign-revision-ontology")
        owning-run (start-held-run! ctx owning-ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            foreign-revision
            (evolver/record-model-spec-revision!
             ctx foreign-ontology-id source accepted-model-spec)
            foreign-revision-id (:revision-id foreign-revision)
            foreign-revision-before
            (ontology/get-model-spec-revision ctx foreign-revision-id)
            authored (execute-author! ctx author pass-id root-id)
            acceptance-result
            (execute-acceptance! ctx acceptance pass-id (:trace-id authored)
                                 foreign-revision-id root-id)
            acceptance-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id acceptance-result)
             (orc/get-tick-blackboard ctx (:trace-id acceptance-result))
             [:source-pass-id :authored-execution-trace-id
              :model-spec-revision-id :model-spec])
            before (observation ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            rejected
            (reconcile! ctx pass-id (:trace-id authored)
                        (:trace-id acceptance-result) (random-uuid))
            after (observation ctx run-id)
            facts-after (intake-fact-count ctx run-id)
            foreign-revision-after
            (ontology/get-model-spec-revision ctx foreign-revision-id)]
        (is (true? (:recorded? foreign-revision))
            (pr-str foreign-revision))
        (is (= foreign-ontology-id (:ontology-id foreign-revision-before)))
        (is (not= owning-ontology-id foreign-ontology-id))
        (is (= source (:source pass)))
        (is (= :success (:status authored)) (pr-str authored))
        (is (= :success (:status acceptance-result))
            (pr-str acceptance-result))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx (:trace-id authored))
                            [:status :root-status :parent-tick-id])))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx (:trace-id acceptance-result))
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id pass-id
                :authored-execution-trace-id (:trace-id authored)
                :model-spec-revision-id foreign-revision-id
                :model-spec accepted-model-spec}
               acceptance-evidence))
        (is (= ::anom/conflict (::anom/category rejected)) (pr-str rejected))
        (is (frozen-equal? foreign-revision-before foreign-revision-after)
            "rejection cannot rewrite the real foreign-Ontology revision")
        (is (= facts-before facts-after 0))
        (is (empty? (:outputs before)))
        (is (empty? (:outputs after)))
        (is (empty? (:attributed-model-outputs (:run before))))
        (is (empty? (:candidate-axiom-inputs (:run before))))
        (is (every? empty?
                    (mapcat (juxt :attributed-model-outputs
                                  :candidate-axiom-inputs)
                            (:passes before))))
        (is (frozen-equal? before after)
            "foreign-Ontology revision rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
      (finally
        (release-run! owning-run)))))

(defn- foreign-source-revision-first-reconciliation-case! [ctx]
  (let [{:keys [author acceptance]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "foreign-source-before-first-reconcile")
        owning-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            owning-source-revision
            (evolver/record-model-spec-revision!
             ctx ontology-id source accepted-model-spec)
            foreign-source-revision
            (evolver/record-model-spec-revision!
             ctx ontology-id foreign-source accepted-model-spec)
            foreign-revision-id (:revision-id foreign-source-revision)
            owning-revision-projection
            (ontology/get-model-spec-revision
             ctx (:revision-id owning-source-revision))
            foreign-revision-before
            (ontology/get-model-spec-revision ctx foreign-revision-id)
            authored (execute-author! ctx author pass-id root-id)
            acceptance-result
            (execute-acceptance! ctx acceptance pass-id (:trace-id authored)
                                 foreign-revision-id root-id)
            acceptance-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id acceptance-result)
             (orc/get-tick-blackboard ctx (:trace-id acceptance-result))
             [:source-pass-id :authored-execution-trace-id
              :model-spec-revision-id :model-spec])
            before (observation ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            rejected
            (reconcile! ctx pass-id (:trace-id authored)
                        (:trace-id acceptance-result) (random-uuid))
            after (observation ctx run-id)
            facts-after (intake-fact-count ctx run-id)
            foreign-revision-after
            (ontology/get-model-spec-revision ctx foreign-revision-id)]
        (is (true? (:recorded? owning-source-revision))
            (pr-str owning-source-revision))
        (is (true? (:recorded? foreign-source-revision))
            (pr-str foreign-source-revision))
        (is (= source (:source pass)))
        (is (= ontology-id
               (:ontology-id owning-revision-projection)
               (:ontology-id foreign-revision-before)))
        (is (not= (:source-id owning-revision-projection)
                  (:source-id foreign-revision-before))
            "public revision projections prove distinct Source identities")
        (is (= (:source-id owning-source-revision)
               (:source-id owning-revision-projection)))
        (is (= (:source-id foreign-source-revision)
               (:source-id foreign-revision-before)))
        (is (= :success (:status authored)) (pr-str authored))
        (is (= :success (:status acceptance-result))
            (pr-str acceptance-result))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx (:trace-id authored))
                            [:status :root-status :parent-tick-id])))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx (:trace-id acceptance-result))
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id pass-id
                :authored-execution-trace-id (:trace-id authored)
                :model-spec-revision-id foreign-revision-id
                :model-spec accepted-model-spec}
               acceptance-evidence))
        (is (= ::anom/conflict (::anom/category rejected)) (pr-str rejected))
        (is (frozen-equal? foreign-revision-before foreign-revision-after)
            "rejection cannot rewrite the real foreign-Source revision")
        (is (= facts-before facts-after 0))
        (is (empty? (:outputs before)))
        (is (empty? (:outputs after)))
        (is (empty? (:attributed-model-outputs (:run before))))
        (is (empty? (:candidate-axiom-inputs (:run before))))
        (is (every? empty?
                    (mapcat (juxt :attributed-model-outputs
                                  :candidate-axiom-inputs)
                            (:passes before))))
        (is (frozen-equal? before after)
            "foreign-Source revision rejection preserves the complete event log, zero intake facts, raw query, run projection, and pass associations byte-for-byte"))
      (finally
        (release-run! owning-run)))))

(defn- transient-first-intake-file-case! [ctx store storage-root]
  (let [{:keys [author acceptance]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "transient-file-before-first-reconcile")
        owning-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            authored (execute-author! ctx author pass-id root-id)
            authored-id (:trace-id authored)
            completion (output-completion ctx authored-id :candidate-axioms)
            write-event (output-write-event
                         ctx authored-id completion :candidate-axioms)
            descriptor (:value-reference write-event)
            original (physical-path store write-event)
            withheld (.resolveSibling original
                                      (str (.getFileName original) ".withheld"))
            physical-bytes (Files/readAllBytes original)
            physical-hash
            (str "sha256:"
                 (lowercase-hex
                  (.digest (MessageDigest/getInstance "SHA-256")
                           physical-bytes)))
            acceptance-result
            (execute-acceptance! ctx acceptance pass-id authored-id
                                 (:revision-id revision) root-id)
            before (observation ctx run-id)
            intake-before (intake-fact-count ctx run-id)
            failures-before (intake-failure-fact-count ctx run-id)
            unavailable-observation
            (do
              (Files/move original withheld
                          (into-array StandardCopyOption
                                      [StandardCopyOption/REPLACE_EXISTING]))
              (try
                {:result (reconcile! ctx pass-id authored-id
                                     (:trace-id acceptance-result)
                                     (random-uuid))
                 :after (observation ctx run-id)
                 :intake-after (intake-fact-count ctx run-id)
                 :failures-after (intake-failure-fact-count ctx run-id)
                 :original-present?
                 (Files/exists original
                               (make-array java.nio.file.LinkOption 0))
                 :withheld-present?
                 (Files/exists withheld
                               (make-array java.nio.file.LinkOption 0))}
                (finally
                  (Files/move withheld original
                              (into-array StandardCopyOption
                                          [StandardCopyOption/REPLACE_EXISTING])))))
            retry
            (reconcile! ctx pass-id authored-id
                        (:trace-id acceptance-result) (random-uuid))
            projected?
            (h/settle-until! #(= 1 (count (read-outputs ctx run-id)))
                             :timeout-ms 5000)
            accepted-output (first (read-outputs ctx run-id))]
        (is (true? (:recorded? revision)) (pr-str revision))
        (is (= :success (:status authored)) (pr-str authored))
        (is (= :success (:status acceptance-result))
            (pr-str acceptance-result))
        (is (map? descriptor))
        (is (= #{:file-id :byte-size :content-hash :format}
               (set (keys descriptor))))
        (is (not (contains? write-event :value)))
        (is (= :nippy (:format descriptor)))
        (is (= (:byte-size descriptor) (alength physical-bytes)))
        (is (= (:content-hash descriptor) physical-hash))
        (is (= ::anom/unavailable
               (::anom/category (:result unavailable-observation)))
            (pr-str (:result unavailable-observation)))
        (is (false? (:original-present? unavailable-observation)))
        (is (true? (:withheld-present? unavailable-observation)))
        (is (= intake-before (:intake-after unavailable-observation) 0))
        (is (= failures-before (:failures-after unavailable-observation) 0)
            "transient unavailability is not permanent failure evidence")
        (is (empty? (:outputs (:after unavailable-observation)))
            "transient unavailability is not interpreted as accepted empty input")
        (is (frozen-equal? before (:after unavailable-observation))
            "first-intake transient unavailability preserves events, facts, query, run and pass projections byte-for-byte")
        (is (Files/isRegularFile
             original (make-array java.nio.file.LinkOption 0))
            "the exact immutable Candidate object is restored for retry")
        (is (nil? (::anom/category retry)) (pr-str retry))
        (is projected?)
        (is (= 4 (count (:candidate-axiom-inputs accepted-output))))
        (is (Files/isDirectory
             storage-root (make-array java.nio.file.LinkOption 0)))
        (is (seq (filter #(.isFile ^java.io.File %)
                         (file-seq (.toFile ^Path storage-root))))
            "the isolated LocalFileStore artifacts remain for inspection"))
      (finally
        (release-run! owning-run)))))

(defn- malformed-candidate-envelope-first-reconciliation-case! [ctx]
  (let [{:keys [malformed-envelope-author acceptance]}
        (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "malformed-candidate-envelope")
        owning-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            authored (execute-author! ctx malformed-envelope-author
                                      pass-id root-id)
            authored-id (:trace-id authored)
            authored-tick (orc/get-tick ctx authored-id)
            candidate-completion
            (output-completion ctx authored-id :candidate-axioms)
            candidate-write
            (output-write-event ctx authored-id candidate-completion
                                :candidate-axioms)
            authored-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) authored-id
             (orc/get-tick-blackboard ctx authored-id)
             [:source-pass-id :model-spec :candidate-axioms])
            accepted (execute-acceptance!
                      ctx acceptance pass-id authored-id
                      (:revision-id revision) root-id)
            before (observation ctx run-id)
            associations-before
            {:run (select-keys (:run before)
                               [:attributed-model-outputs
                                :candidate-axiom-inputs])
             :passes (mapv #(select-keys
                             % [:pass-id :attributed-model-outputs
                                :candidate-axiom-inputs])
                           (:passes before))}
            facts-before (intake-fact-count ctx run-id)
            reconciled (reconcile! ctx pass-id authored-id
                                   (:trace-id accepted) (random-uuid))
            failure-event (first (:events reconciled))
            after (observation ctx run-id)
            associations-after
            {:run (select-keys (:run after)
                               [:attributed-model-outputs
                                :candidate-axiom-inputs])
             :passes (mapv #(select-keys
                             % [:pass-id :attributed-model-outputs
                                :candidate-axiom-inputs])
                           (:passes after))}
            facts-after (intake-fact-count ctx run-id)]
        (is (true? (:recorded? revision)) (pr-str revision))
        (is (= :success (:status authored)) (pr-str authored))
        (is (= {:status :completed
                :root-status :success
                :parent-tick-id root-id}
               (select-keys authored-tick
                            [:status :root-status :parent-tick-id])))
        (is (= :sheet/execution-value-written (:event/type candidate-write))
            "the malformed envelope must be a real durable Model write")
        (is (= {:source-pass-id pass-id
                :model-spec accepted-model-spec
                :candidate-axioms authored-candidates}
               authored-evidence)
            "the permissive declared schema preserves the malformed outer Candidate envelope")
        (is (= :success (:status accepted)) (pr-str accepted))
        (is (= root-id
               (:parent-tick-id (orc/get-tick ctx (:trace-id accepted)))))
        (is (nil? (::anom/category reconciled)) (pr-str reconciled))
        (is (uuid? (:intake-failure-id reconciled)))
        (is (= {:event/type :ontology/producer-input-intake-failure-recorded
                :intake-failure-id (:intake-failure-id reconciled)
                :reason :invalid-output-envelope}
               (select-keys failure-event
                            [:event/type :intake-failure-id :reason])))
        (is (= facts-before facts-after 0)
            "refusal appends no AttributedModelOutput or CandidateAxiomInput fact")
        (is (empty? (:outputs before)))
        (is (empty? (:outputs after)))
        (is (= associations-before associations-after)
            "refusal cannot leave a partial accepted-output or Candidate association")
        ;; EV-9P2 proves the malformed input never becomes accepted output.
        ;; EV-9P3 owns the durable failure's exact identity and evidence shape.
        )
      (finally
        (release-run! owning-run)))))

(defn- over-bound-candidate-first-reconciliation-case!
  [ctx author-key expected-candidates relation]
  (let [fixtures (publish-fixtures! ctx)
        author (get fixtures author-key)
        acceptance (:acceptance fixtures)
        ontology-id (create-ontology! ctx (name author-key))
        owning-run (start-held-run! ctx ontology-id)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            owning (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            revision (evolver/record-model-spec-revision!
                      ctx ontology-id source accepted-model-spec)
            authored (execute-author! ctx author pass-id root-id)
            authored-id (:trace-id authored)
            authored-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) authored-id
             (orc/get-tick-blackboard ctx authored-id)
             [:source-pass-id :model-spec :candidate-axioms])
            accepted (execute-acceptance!
                      ctx acceptance pass-id authored-id
                      (:revision-id revision) root-id)
            occurrence-byte-counts
            (mapv #(alength ^bytes (oracle-bytes %)) expected-candidates)
            intake-byte-count (reduce + 0 occurrence-byte-counts)
            run-before (ontology/get-evolver-run ctx run-id)
            passes-before (ontology/get-source-passes ctx run-id)
            outputs-before (read-outputs ctx run-id)
            associations-before
            {:run (select-keys run-before
                               [:attributed-model-outputs
                                :candidate-axiom-inputs])
             :passes (mapv #(select-keys
                             % [:pass-id :attributed-model-outputs
                                :candidate-axiom-inputs])
                           passes-before)}
            facts-before (intake-fact-count ctx run-id)
            reconciled (reconcile! ctx pass-id authored-id
                                   (:trace-id accepted) (random-uuid))
            failure-event (first (:events reconciled))
            run-after (ontology/get-evolver-run ctx run-id)
            passes-after (ontology/get-source-passes ctx run-id)
            outputs-after (read-outputs ctx run-id)
            associations-after
            {:run (select-keys run-after
                               [:attributed-model-outputs
                                :candidate-axiom-inputs])
             :passes (mapv #(select-keys
                             % [:pass-id :attributed-model-outputs
                                :candidate-axiom-inputs])
                           passes-after)}
            facts-after (intake-fact-count ctx run-id)]
        (is (true? (:recorded? revision)) (pr-str revision))
        (is (= :success (:status authored)) (pr-str authored))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx authored-id)
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id pass-id
                :model-spec accepted-model-spec
                :candidate-axioms {:axioms expected-candidates}}
               authored-evidence)
            "the real terminal Model child durably preserves the valid outer envelope and exact generated occurrences")
        (is (= :success (:status accepted)) (pr-str accepted))
        (is (= root-id
               (:parent-tick-id (orc/get-tick ctx (:trace-id accepted)))))
        (case relation
          :occurrence
          (do
            (is (= 1 (count occurrence-byte-counts)))
            (is (> (first occurrence-byte-counts)
                   max-producer-input-occurrence-bytes)
                (pr-str {:canonical-occurrence-bytes occurrence-byte-counts
                         :maximum max-producer-input-occurrence-bytes})))

          :intake
          (do
            (is (every? #(<= % max-producer-input-occurrence-bytes)
                        occurrence-byte-counts)
                (pr-str {:canonical-occurrence-bytes occurrence-byte-counts
                         :maximum max-producer-input-occurrence-bytes}))
            (is (> intake-byte-count max-producer-input-intake-bytes)
                (pr-str {:canonical-intake-bytes intake-byte-count
                         :maximum max-producer-input-intake-bytes}))))
        (is (nil? (::anom/category reconciled)) (pr-str reconciled))
        (is (uuid? (:intake-failure-id reconciled)))
        (is (= {:event/type :ontology/producer-input-intake-failure-recorded
                :intake-failure-id (:intake-failure-id reconciled)
                :reason (case relation
                          :occurrence :occurrence-too-large
                          :intake :intake-too-large)}
               (select-keys failure-event
                            [:event/type :intake-failure-id :reason])))
        (is (= facts-before facts-after 0)
            "over-bound refusal appends no AttributedModelOutput or CandidateAxiomInput fact")
        (is (empty? outputs-before))
        (is (empty? outputs-after))
        (is (= associations-before associations-after)
            "over-bound refusal cannot leave a partial accepted-output or Candidate association")
        ;; EV-9P3 owns the durable failure's exact identity and evidence shape.
        )
      (finally
        (release-run! owning-run)))))

(defn- two-source-output-ordering-case! [ctx]
  (let [{:keys [first-source-ordering-author
                second-source-ordering-author acceptance]}
        (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "two-source-output-ordering")
        ordered-sources [source foreign-source]
        owning-run (start-held-run! ctx ontology-id ordered-sources)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            run (ontology/get-evolver-run ctx run-id)
            root-id (:execution-trace-id run)
            passes-before (ontology/get-source-passes ctx run-id)
            plans (mapv vector
                        passes-before
                        [first-source-ordering-author
                         second-source-ordering-author]
                        [first-source-ordering-candidates
                         second-source-ordering-candidates])
            evidence
            (mapv
             (fn [[pass author candidates]]
               (let [pass-id (:pass-id pass)
                     pass-source (:source pass)
                     revision (evolver/record-model-spec-revision!
                               ctx ontology-id pass-source accepted-model-spec)
                     authored (execute-author! ctx author pass-id root-id)
                     accepted (execute-acceptance!
                               ctx acceptance pass-id (:trace-id authored)
                               (:revision-id revision) root-id)]
                 {:pass-id pass-id
                  :source pass-source
                  :candidates candidates
                  :revision revision
                  :authored authored
                  :accepted accepted}))
             plans)
            ;; Deliberately reconcile in reverse order. Public query/navigation
            ;; must follow Source-pass order, not event append order.
            reconciliation-results
            (mapv
             (fn [{:keys [pass-id authored accepted]}]
               (reconcile! ctx pass-id (:trace-id authored)
                           (:trace-id accepted) (random-uuid)))
             (reverse evidence))
            projected?
            (h/settle-until! #(= 2 (count (read-outputs ctx run-id)))
                             :timeout-ms 5000)
            passes-after (ontology/get-source-passes ctx run-id)
            outputs (read-outputs ctx run-id)
            projected-run (ontology/get-evolver-run ctx run-id)
            pass-ids (mapv :pass-id passes-after)
            output-ids (mapv :model-output-id outputs)
            nested-candidate-ids
            (mapv #(mapv :candidate-axiom-input-id
                         (:candidate-axiom-inputs %))
                  outputs)
            flat-candidate-ids (vec (mapcat identity nested-candidate-ids))]
        (is (= ordered-sources (mapv :source passes-before))
            "public Source passes retain the caller's two-Source order")
        (is (= 2 (count (set (map :pass-id passes-before)))))
        (is (every? true? (map (comp :recorded? :revision) evidence)))
        (is (= 2 (count (set (map (comp :revision-id :revision) evidence)))))
        (is (every? #(= :success (:status (:authored %))) evidence))
        (is (every? #(= :success (:status (:accepted %))) evidence))
        (is (= 4 (count (set (mapcat
                              (fn [{:keys [authored accepted]}]
                                [(:trace-id authored) (:trace-id accepted)])
                              evidence))))
            "each pass has distinct terminal Model-author and acceptance traces")
        (is (every? #(= root-id
                         (:parent-tick-id
                          (orc/get-tick ctx (:trace-id (:authored %)))))
                    evidence))
        (is (every? #(= root-id
                         (:parent-tick-id
                          (orc/get-tick ctx (:trace-id (:accepted %)))))
                    evidence))
        (is (every? #(nil? (::anom/category %)) reconciliation-results)
            (pr-str reconciliation-results))
        (is projected?)
        (is (= (mapv :pass-id passes-before) pass-ids))
        (is (= pass-ids (mapv :pass outputs))
            "get-attributed-model-outputs is ordered by public Source-pass order, despite reverse reconciliation")
        (is (= output-ids (:attributed-model-outputs projected-run)))
        (is (= flat-candidate-ids
               (:candidate-axiom-inputs projected-run)))
        (is (= 2 (count outputs) (count output-ids)))
        (is (= 2 (count (set output-ids))))
        (is (= 3 (count flat-candidate-ids)))
        (is (= 3 (count (set flat-candidate-ids))))
        (doseq [[pass output expected-candidates]
                (map vector passes-after outputs
                     [first-source-ordering-candidates
                      second-source-ordering-candidates])]
          (let [candidates (:candidate-axiom-inputs output)
                candidate-ids (mapv :candidate-axiom-input-id candidates)]
            (is (= (:pass-id pass) (:pass output)))
            (is (= [(:model-output-id output)]
                   (:attributed-model-outputs pass)))
            (is (= candidate-ids (:candidate-axiom-inputs pass)))
            (is (= (mapv oracle-payload expected-candidates)
                   (mapv :canonical-payload candidates)))
            (is (= (range (count expected-candidates))
                   (map :authored-ordinal candidates)))
            (is (every? #(= {:run run-id
                             :pass (:pass-id pass)
                             :model-output (:model-output-id output)}
                            (select-keys % [:run :pass :model-output]))
                        candidates))))
        (is (empty? (set/intersection
                     (set (first nested-candidate-ids))
                     (set (second nested-candidate-ids))))
            "Candidates never cross-associate between the two accepted outputs"))
      (finally
        (release-run! owning-run)))))

(defn- same-published-model-target-builder-case! [ctx]
  (let [{:keys [dual-mode-model-target held-failed-extract]}
        (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx "same-published-model-target")
        owning-run (start-held-run! ctx ontology-id)
        acceptance-reached (CountDownLatch. 1)
        acceptance-release (CountDownLatch. 1)
        extract-reached (CountDownLatch. 1)
        extract-release (CountDownLatch. 1)
        builder-future* (atom nil)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            run (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id run)
            _ (swap! acceptance-gates assoc pass-id
                     {:reached acceptance-reached
                      :release acceptance-release})
            _ (swap! extract-gates assoc pass-id
                     {:reached extract-reached :release extract-release})
            workflow
            (ontology/attributed-model-extraction-workflow
             {:name (str "ontology-evolution/ev9p2-same-model-target@v1/"
                         (random-uuid))
              :blackboard-schema
              {:ontology-id :uuid
               :source schemas/registered-source
               :mode :keyword
               :reasoning :string
               :model-spec model/model-spec-contract-schema
               :candidate-axioms model/candidate-axioms-schema
               :model-spec-revision-id :uuid
               :carry-forward-reconciled? :boolean
               :carry-forward-status :keyword
               :concept-drafts extract/concept-drafts-schema
               :relationship-drafts extract/relationship-drafts-schema}
              :model-author
              {:target-sheet-id dual-mode-model-target
               :mode :author
               :reads [:source-pass-id]
               :writes [:reasoning :model-spec :candidate-axioms]}
              :model-acceptance
              {:target-sheet-id dual-mode-model-target
               :mode :acceptance
               :reads [:source-pass-id :authored-execution-trace-id
                       :ontology-id :source :model-spec]
               :writes [:model-spec-revision-id :model-spec
                        :carry-forward-reconciled? :carry-forward-status]}
              :extract
              {:target-sheet-id held-failed-extract
               :reads [:source-pass-id]
               :writes [:concept-drafts :relationship-drafts]}
              :readback-timeout-ms 5000})
            workflow-id (orc/build-workflow! ctx workflow)
            _ (publish! ctx workflow-id
                        "EV-9P2 same-published-target attributed workflow")
            builder-inputs {:source-pass-id pass-id
                            :ontology-id ontology-id
                            :source source}
            builder-future
            (future (orc/execute ctx workflow-id builder-inputs
                                 :parent-tick-id root-id))
            _ (reset! builder-future* builder-future)
            acceptance-held? (.await acceptance-reached 10 TimeUnit/SECONDS)
            builder-started?
            (h/settle-until!
             #(= 1 (count (child-start-events ctx root-id workflow-id)))
             :timeout-ms 5000)
            builder-id (:tick-id
                        (first (child-start-events ctx root-id workflow-id)))
            shared-starts-before
            (child-start-events ctx builder-id dual-mode-model-target)
            extract-before
            (child-start-events ctx builder-id held-failed-extract)
            outputs-before (read-outputs ctx run-id)
            facts-before (intake-fact-count ctx run-id)
            child-modes
            (mapv
             (fn [start]
               (:mode
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) (:tick-id start)
                 (orc/get-tick-blackboard ctx (:tick-id start)) [:mode])))
             shared-starts-before)
            _ (.countDown acceptance-release)
            extract-held? (.await extract-reached 10 TimeUnit/SECONDS)
            projected?
            (h/settle-until! #(= 1 (count (read-outputs ctx run-id)))
                             :timeout-ms 5000)
            shared-starts
            (child-start-events ctx builder-id dual-mode-model-target)
            extract-starts
            (child-start-events ctx builder-id held-failed-extract)
            builder-values
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) builder-id
             (orc/get-tick-blackboard ctx builder-id)
             [:authored-execution-trace-id
              :acceptance-execution-trace-id])
            authored-id (:authored-execution-trace-id builder-values)
            acceptance-id (:acceptance-execution-trace-id builder-values)
            acceptance-completion
            (output-completion ctx acceptance-id :carry-forward-status)
            acceptance-values
            (orc/value-log-resolve-writes
             ctx (:tenant-id ctx) acceptance-id acceptance-completion)
            revision-id (:model-spec-revision-id acceptance-values)
            output (first (read-outputs ctx run-id))
            candidates (:candidate-axiom-inputs output)
            persisted-revision-body
            (get-in (ontology/get-model-spec-revision ctx revision-id)
                    [:revision :body])
            events (all-events ctx)
            extract-start-index
            (event-index events (first extract-starts))
            intake-indexes
            (keep-indexed
             #(when (and (= run-id (:run-id %2))
                         (or (contains? %2 :model-output-id)
                             (contains? %2 :candidate-axiom-input-id)))
                %1)
             events)]
        (is acceptance-held?)
        (is builder-started?)
        (is (= 2 (count shared-starts-before)))
        (is (= [:author :acceptance] child-modes)
            "the same published sheet receives explicit ordered stage modes")
        (is (empty? extract-before))
        (is (empty? outputs-before))
        (is (= 0 facts-before))
        (is extract-held?)
        (is projected?)
        (is (= 2 (count shared-starts)))
        (is (= [authored-id acceptance-id]
               (mapv :tick-id shared-starts))
            "builder-derived authored and acceptance identities are the two ordered direct children")
        (is (= 2 (count (set [authored-id acceptance-id]))))
        (is (every? #(= dual-mode-model-target (:sheet-id %))
                    shared-starts)
            "target-sheet identity is intentionally equal and cannot classify the stages")
        (is (= 1 (count extract-starts)))
        (is (every? #(< % extract-start-index) intake-indexes)
            "accepted reconciliation/readback precedes the real Extract child start")
        (is (= {:run run-id :pass pass-id
                :authored-model-trace authored-id
                :acceptance-trace acceptance-id
                :model-spec-revision revision-id}
               (select-keys output
                            [:run :pass :authored-model-trace
                             :acceptance-trace :model-spec-revision])))
        (is (= (mapv oracle-payload authored-candidates)
               (mapv :canonical-payload candidates)))
        (is (= (oracle-output-digest revision-id persisted-revision-body
                                     authored-candidates)
               (:output-digest output)))
        (is (= accepted-model-spec persisted-revision-body)))
      (finally
        (.countDown acceptance-release)
        (.countDown extract-release)
        (when-let [builder-future @builder-future*]
          (deref builder-future 10000 ::builder-timeout))
        (when-let [pass-id (some-> (ontology/get-source-passes
                                    ctx (:run-id owning-run)) first :pass-id)]
          (swap! acceptance-gates dissoc pass-id)
          (swap! extract-gates dissoc pass-id))
        (release-run! owning-run)))))

(defn- durable-query-readback-fence-case! [ctx return-mode]
  (let [{:keys [author recording-acceptance held-failed-extract]}
        (publish-fixtures! ctx)
        ontology-id (create-ontology!
                     ctx (str (name return-mode) "-projected-readback"))
        owning-run (start-held-run! ctx ontology-id)
        readback-reached (CountDownLatch. 1)
        readback-release (CountDownLatch. 1)
        readback-observed (atom nil)
        mismatched-trace-id (random-uuid)
        extract-reached (CountDownLatch. 1)
        extract-release (CountDownLatch. 1)
        builder-future* (atom nil)]
    (try
      (is (:linked? owning-run))
      (is (:reached? owning-run))
      (let [run-id (:run-id owning-run)
            run (ontology/get-evolver-run ctx run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id run)
            _ (swap! readback-gates assoc run-id
                     {:reached readback-reached
                      :release readback-release
                      :observed readback-observed
                      :return-mode return-mode
                      :mismatched-trace-id mismatched-trace-id})
            _ (swap! extract-gates assoc pass-id
                     {:reached extract-reached :release extract-release})
            workflow
            (ontology/attributed-model-extraction-workflow
             {:name (str "ontology-evolution/ev9p2-readback-fence@v1/"
                         (random-uuid))
              :blackboard-schema
              {:ontology-id :uuid
               :source schemas/registered-source
               :reasoning :string
               :model-spec model/model-spec-contract-schema
               :candidate-axioms model/candidate-axioms-schema
               :model-spec-revision-id :uuid
               :carry-forward-reconciled? :boolean
               :carry-forward-status :keyword
               :concept-drafts extract/concept-drafts-schema
               :relationship-drafts extract/relationship-drafts-schema}
              :model-author
              {:target-sheet-id author
               :reads [:source-pass-id]
               :writes [:reasoning :model-spec :candidate-axioms]}
              :model-acceptance
              {:target-sheet-id recording-acceptance
               :reads [:source-pass-id :authored-execution-trace-id
                       :ontology-id :source :model-spec]
               :writes [:model-spec-revision-id :model-spec
                        :carry-forward-reconciled? :carry-forward-status]}
              :extract
              {:target-sheet-id held-failed-extract
               :reads [:source-pass-id]
               :writes [:concept-drafts :relationship-drafts]}
              :readback-timeout-ms 5000})
            workflow-id (orc/build-workflow! ctx workflow)
            _ (publish! ctx workflow-id
                        "EV-9P2 injected durable query-readback fence")
            builder-future
            (future
              (orc/execute ctx workflow-id
                           {:source-pass-id pass-id
                            :ontology-id ontology-id
                            :source source}
                           :parent-tick-id root-id))
            _ (reset! builder-future* builder-future)
            readback-held? (.await readback-reached 10 TimeUnit/SECONDS)
            builder-started?
            (h/settle-until!
             #(= 1 (count (child-start-events ctx root-id workflow-id)))
             :timeout-ms 5000)
            builder-id (:tick-id
                        (first (child-start-events ctx root-id workflow-id)))
            author-starts (child-start-events ctx builder-id author)
            acceptance-starts
            (child-start-events ctx builder-id recording-acceptance)
            public-rows-while-held (read-outputs ctx run-id)
            facts-while-held (intake-fact-count ctx run-id)
            extract-while-held
            (child-start-events ctx builder-id held-failed-extract)
            observed-while-held @readback-observed
            _ (.countDown readback-release)
            extract-held?
            (when (= :exact return-mode)
              (.await extract-reached 10 TimeUnit/SECONDS))
            builder-result
            (when (not= :exact return-mode)
              (deref builder-future 10000 ::builder-timeout))
            extract-after
            (child-start-events ctx builder-id held-failed-extract)
            public-rows-after (read-outputs ctx run-id)
            facts-after (intake-fact-count ctx run-id)
            output (first public-rows-while-held)
            authored-id (:tick-id (first author-starts))
            acceptance-id (:tick-id (first acceptance-starts))]
        (is readback-held?)
        (is builder-started?)
        (is (= 1 (count author-starts)))
        (is (= 1 (count acceptance-starts)))
        (is (= run-id (:run-id observed-while-held))
            "the injected capability receives the server-derived owning run ID")
        (is (= public-rows-while-held (:rows observed-while-held))
            "the gate captured only rows from the real authorized public projection")
        (is (= 1 (count public-rows-while-held)))
        (is (= 5 facts-while-held)
            "real reconciliation and all four Candidate facts exist before injected readback returns")
        (is (= {:run run-id :pass pass-id
                :authored-model-trace authored-id
                :acceptance-trace acceptance-id}
               (select-keys output
                            [:run :pass :authored-model-trace
                             :acceptance-trace])))
        (is (= (mapv oracle-payload authored-candidates)
               (mapv :canonical-payload
                     (:candidate-axiom-inputs output))))
        (is (empty? extract-while-held)
            "Extract has exactly zero durable child starts while real projected readback is held")
        (case return-mode
          :exact
          (do
            (is (= public-rows-while-held
                   (:returned-rows observed-while-held)))
            (is extract-held?)
            (is (= 1 (count extract-after))
                "releasing the exact matching projected row starts Extract exactly once")
            (is (= public-rows-while-held public-rows-after))
            (is (= facts-while-held facts-after 5)))

          :empty
          (do
            (is (empty? (:returned-rows observed-while-held)))
            (is (not= ::builder-timeout builder-result))
            (is (= :failure (:status builder-result)) (pr-str builder-result))
            (is (empty? extract-after)
                "an injected empty projected readback prevents Extract")
            (is (= public-rows-while-held public-rows-after))
            (is (= facts-while-held facts-after 5)
                "the empty readback seam invents no callback or domain fact"))

          :mismatched
          (do
            (let [exact-row (first public-rows-while-held)
                  mismatched-row
                  (first (:returned-rows observed-while-held))]
              (is (= 1 (count (:returned-rows observed-while-held))))
              (is (= (set (keys exact-row)) (set (keys mismatched-row)))
                  "the adversary retains the complete public projection shape")
              (is (= mismatched-trace-id
                     (:acceptance-trace mismatched-row)))
              (is (not= (:acceptance-trace exact-row)
                        (:acceptance-trace mismatched-row)))
              (is (= (dissoc exact-row :acceptance-trace)
                     (dissoc mismatched-row :acceptance-trace))
                  "only the exact server-derived acceptance coordinate mismatches"))
            (is (not= ::builder-timeout builder-result))
            (is (= :failure (:status builder-result)) (pr-str builder-result))
            (is (empty? extract-after)
                "a non-empty but coordinate-mismatched projected row prevents Extract")
            (is (= public-rows-while-held public-rows-after))
            (is (= facts-while-held facts-after 5)
                "mismatched readback cannot mutate facts or the real projection"))))
      (finally
        (.countDown readback-release)
        (.countDown extract-release)
        (when-let [builder-future @builder-future*]
          (deref builder-future 10000 ::builder-timeout))
        (swap! readback-gates dissoc (:run-id owning-run))
        (when-let [pass-id (some-> (ontology/get-source-passes
                                    ctx (:run-id owning-run)) first :pass-id)]
          (swap! extract-gates dissoc pass-id))
        (release-run! owning-run)))))

(defn- storage-case! [ctx storage-kind file-fixture]
  (let [{:keys [author empty-author acceptance held-acceptance
                rejected-acceptance builder-acceptance held-failed-extract
                attributed-workflow]} (publish-fixtures! ctx)
        ontology-id (create-ontology! ctx (name storage-kind))
        run-a (start-held-run! ctx ontology-id)
        run-b (start-held-run! ctx ontology-id)
        rejected-ontology-id (create-ontology! ctx "rejected-model")
        run-c (start-held-run! ctx rejected-ontology-id)]
    (try
      (is (every? true? [(:linked? run-a) (:reached? run-a)
                         (:linked? run-b) (:reached? run-b)
                         (:linked? run-c) (:reached? run-c)]))
      (let [run-id (:run-id run-a)
            foreign-run-id (:run-id run-b)
            rejected-run-id (:run-id run-c)
            run (ontology/get-evolver-run ctx run-id)
            foreign-run (ontology/get-evolver-run ctx foreign-run-id)
            rejected-run (ontology/get-evolver-run ctx rejected-run-id)
            pass (first (ontology/get-source-passes ctx run-id))
            foreign-pass (first (ontology/get-source-passes ctx foreign-run-id))
            rejected-pass (first (ontology/get-source-passes ctx rejected-run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id run)
            foreign-root-id (:execution-trace-id foreign-run)
            before-intake-count (intake-fact-count ctx run-id)
            before-reconcile-reached (CountDownLatch. 1)
            before-reconcile-release (CountDownLatch. 1)
            extract-reached (CountDownLatch. 1)
            extract-release (CountDownLatch. 1)
            _ (swap! acceptance-gates assoc pass-id
                     {:reached before-reconcile-reached
                      :release before-reconcile-release})
            _ (swap! extract-gates assoc pass-id
                     {:reached extract-reached :release extract-release})
            builder-inputs {:source-pass-id pass-id
                            :ontology-id ontology-id
                            :source source}
            builder-future
            (future
              (orc/execute ctx attributed-workflow builder-inputs
                           :parent-tick-id root-id))
            acceptance-held? (.await before-reconcile-reached
                                     5 TimeUnit/SECONDS)
            builder-started?
            (h/settle-until!
             #(= 1 (count (child-start-events
                           ctx root-id attributed-workflow)))
             :timeout-ms 5000)
            builder-id (:tick-id
                        (first (child-start-events
                                ctx root-id attributed-workflow)))
            author-starts (child-start-events ctx builder-id author)
            acceptance-starts
            (child-start-events ctx builder-id builder-acceptance)
            extract-before (child-start-events
                            ctx builder-id held-failed-extract)
            raw-before (read-outputs ctx run-id)
            facts-before-release (intake-fact-count ctx run-id)
            _ (.countDown before-reconcile-release)
            extract-held? (.await extract-reached 10 TimeUnit/SECONDS)
            projected? (h/settle-until!
                         #(= 1 (count (read-outputs ctx run-id)))
                         :timeout-ms 5000)
            extract-starts (child-start-events
                            ctx builder-id held-failed-extract)
            authored-id (:tick-id (first author-starts))
            acceptance-id (:tick-id (first acceptance-starts))
            authored-completion (output-completion ctx authored-id
                                                   :candidate-axioms)
            candidate-write (output-write-event
                             ctx authored-id authored-completion
                             :candidate-axioms)
            authored-values (orc/value-log-resolve-writes
                             ctx (:tenant-id ctx) authored-id
                             authored-completion)
            acceptance-completion
            (output-completion ctx acceptance-id :carry-forward-status)
            acceptance-values (orc/value-log-resolve-writes
                               ctx (:tenant-id ctx) acceptance-id
                               acceptance-completion)
            revision-id (:model-spec-revision-id acceptance-values)
            raw (read-outputs ctx run-id)
            output (first raw)
            candidates (:candidate-axiom-inputs output)
            projected-run (ontology/get-evolver-run ctx run-id)
            projected-pass (first (ontology/get-source-passes ctx run-id))
            after-intake-count (intake-fact-count ctx run-id)
            ordered-events (all-events ctx)
            extract-start-event (first extract-starts)
            extract-start-index (event-index ordered-events extract-start-event)
            intake-event-indexes
            (keep-indexed
             #(when (and (= run-id (:run-id %2))
                         (or (contains? %2 :model-output-id)
                             (contains? %2 :candidate-axiom-input-id)))
                %1)
             ordered-events)
            caller-injection
            (ontology/reconcile-accepted-model-output!
             ctx {:command/id (random-uuid) :pass-id pass-id
                  :authored-execution-trace-id authored-id
                  :acceptance-execution-trace-id acceptance-id
                  :candidate-axioms {:axioms [{:caller-authored true}]}})
            replay-observation
            (if (= :file-backed storage-kind)
              (replay-with-candidate-object-withheld!
               ctx (:store file-fixture) candidate-write
               run-id pass-id authored-id acceptance-id)
              {:result (reconcile! ctx pass-id authored-id acceptance-id
                                   (random-uuid))})
            replayed (:result replay-observation)
            after-replay-count (intake-fact-count ctx run-id)
            competing-acceptance
            (execute-acceptance! ctx acceptance pass-id authored-id revision-id
                                 root-id)
            competing (reconcile! ctx pass-id authored-id
                                  (:trace-id competing-acceptance)
                                  (random-uuid))
            command-id (random-uuid)
            command-redelivery (reconcile! ctx pass-id authored-id acceptance-id
                                           command-id)
            changed-command (reconcile! ctx pass-id authored-id
                                        (:trace-id competing-acceptance)
                                        command-id)
            wrong-lineage
            (reconcile! ctx pass-id
                        (:trace-id (execute-author! ctx author
                                                    (:pass-id foreign-pass)
                                                    foreign-root-id))
                        acceptance-id (random-uuid))
            unknown-trace (loop [candidate (random-uuid)]
                            (if (nil? (orc/get-tick ctx candidate)) candidate
                                (recur (random-uuid))))
            unknown (reconcile! ctx pass-id unknown-trace acceptance-id
                                (random-uuid))
            nonterminal-reached (CountDownLatch. 1)
            nonterminal-release (CountDownLatch. 1)
            _ (swap! acceptance-gates assoc pass-id
                     {:reached nonterminal-reached :release nonterminal-release})
            nonterminal-future
            (future (execute-acceptance! ctx held-acceptance pass-id authored-id
                                         revision-id root-id))
            nonterminal-held? (.await nonterminal-reached 5 TimeUnit/SECONDS)
            nonterminal-id
            (:tick-id (last (child-start-events ctx root-id held-acceptance)))
            nonterminal (reconcile! ctx pass-id authored-id nonterminal-id
                                    (random-uuid))
            _ (.countDown nonterminal-release)
            nonterminal-result (deref nonterminal-future 10000 ::held-timeout)
            _ (swap! acceptance-gates dissoc pass-id)
            _ (.countDown extract-release)
            builder-result (deref builder-future 10000 ::builder-timeout)
            _ (swap! extract-gates dissoc pass-id)
            raw-after-extract-failure (read-outputs ctx run-id)
            foreign-read (read-outputs ctx foreign-run-id)
            missing-tenant-read (read-outputs (dissoc ctx :tenant-id) run-id)
            foreign-tenant-read (read-outputs
                                 (assoc ctx :tenant-id (random-uuid)) run-id)
            expected-payloads (mapv oracle-payload authored-candidates)
            expected-hashes (mapv oracle-hash authored-candidates)
            persisted-revision-body
            (get-in (ontology/get-model-spec-revision ctx revision-id)
                    [:revision :body])
            expected-output-digest
            (oracle-output-digest revision-id persisted-revision-body
                                  authored-candidates)
            digest-with-reasoning
            (oracle-hash
             (assoc (accepted-output-digest-composite
                     revision-id persisted-revision-body authored-candidates)
                    :reasoning (:reasoning authored-values)))
            digest-with-time
            (oracle-hash
             (assoc (accepted-output-digest-composite
                     revision-id persisted-revision-body authored-candidates)
                    :accepted-at (:completed-at
                                  (orc/get-tick ctx acceptance-id))))]
        (is (= #{:source-pass-id :ontology-id :source}
               (set (keys builder-inputs)))
            "the caller supplies no child trace identity or accepted evidence")
        (is acceptance-held?)
        (is builder-started?)
        (is (= 1 (count author-starts)))
        (is (= 1 (count acceptance-starts)))
        (is (empty? extract-before)
            "the exact published Extract sheet has no durable child start before reconciliation/readback")
        (is (empty? raw-before))
        (is (= before-intake-count facts-before-release 0))
        (is extract-held?)
        (is projected?)
        (is (= 1 (count extract-starts))
            "exactly one real Extract child starts after accepted readback")
        (is (every? #(< % extract-start-index) intake-event-indexes)
            "the output and every Candidate fact precede the Extract child start in durable event order")
        (is (every? uuid? [builder-id authored-id acceptance-id revision-id]))
        (is (= 4 (count (set [root-id builder-id authored-id acceptance-id]))))
        (is (= {:source-pass-id pass-id
                :reasoning "Model-authored explanation is not accepted payload provenance."
                :model-spec accepted-model-spec
                :candidate-axioms {:axioms authored-candidates}}
               (select-keys authored-values
                            [:source-pass-id :reasoning :model-spec
                             :candidate-axioms])))
        (is (= {:source-pass-id pass-id
                :authored-execution-trace-id authored-id
                :model-spec-revision-id revision-id
                :model-spec accepted-model-spec
                :carry-forward-reconciled? true
                :carry-forward-status :validated}
               (select-keys acceptance-values
                            [:source-pass-id :authored-execution-trace-id
                             :model-spec-revision-id :model-spec
                             :carry-forward-reconciled?
                             :carry-forward-status])))
        (is (some? (::anom/category caller-injection)))
        (is (= 1 (count raw)))
        (is (= attributed-model-output-fields (set (keys output))))
        (is (= 4 (count candidates)))
        (is (every? #(= candidate-axiom-input-fields (set (keys %)))
                    candidates))
        (is (= [0 1 2 3] (mapv :authored-ordinal candidates)))
        (is (= expected-payloads (mapv :canonical-payload candidates)))
        (is (= expected-hashes (mapv :payload-hash candidates)))
        (is (= expected-hashes
               (mapv (comp decoded-payload-hash :canonical-payload) candidates)))
        (is (= (select-keys (first candidates)
                           [:canonical-payload :payload-hash])
               (select-keys (second candidates)
                            [:canonical-payload :payload-hash])))
        (is (= 4 (count (set (map :candidate-axiom-input-id candidates)))))
        (is (every? #(= {:run run-id :pass pass-id
                         :model-output (:model-output-id output)}
                       (select-keys % [:run :pass :model-output]))
                    candidates))
        (is (every? iso-instant? (map :recorded-at candidates)))
        (is (= {:run run-id :pass pass-id
                :authored-model-trace authored-id
                :acceptance-trace acceptance-id
                :model-spec-revision revision-id}
               (select-keys output [:run :pass :authored-model-trace
                                    :acceptance-trace :model-spec-revision])))
        (is (= expected-output-digest (:output-digest output)))
        (is (not= digest-with-reasoning (:output-digest output)))
        (is (not= digest-with-time (:output-digest output)))
        (is (= (:completed-at (orc/get-tick ctx acceptance-id))
               (:accepted-at output)))
        (is (= accepted-model-spec persisted-revision-body))
        (is (= [(:model-output-id output)]
               (:attributed-model-outputs projected-run)
               (:attributed-model-outputs projected-pass)))
        (is (= (mapv :candidate-axiom-input-id candidates)
               (:candidate-axiom-inputs projected-run)
               (:candidate-axiom-inputs projected-pass)))
        (is (= 5 (- after-intake-count before-intake-count)))
        (is (nil? (::anom/category replayed)) (pr-str replayed))
        (is (= output (:model-output replayed)))
        (is (= candidates (:candidate-axiom-inputs replayed)))
        (is (= after-intake-count after-replay-count))
        (when (= :file-backed storage-kind)
          (is (map? (:value-reference candidate-write)))
          (is (not (contains? candidate-write :value)))
          (is (false? (:original-present? replay-observation)))
          (is (true? (:withheld-present? replay-observation))))
        (is (nil? (::anom/category command-redelivery)))
        (is (= ::anom/conflict (::anom/category competing)))
        (is (= ::anom/conflict (::anom/category changed-command)))
        (is (= ::anom/conflict (::anom/category wrong-lineage)))
        (is (= ::anom/conflict (::anom/category unknown)))
        (is nonterminal-held?)
        (is (= ::anom/conflict (::anom/category nonterminal)))
        (is (not= ::held-timeout nonterminal-result))
        (is (= :failure (:status builder-result)) (pr-str builder-result))
        (is (= raw raw-after-extract-failure)
            "the later real Extract child failure cannot erase accepted evidence")
        (is (empty? foreign-read))
        (is (= ::anom/forbidden (::anom/category missing-tenant-read)))
        (is (or (= ::anom/forbidden (::anom/category foreign-tenant-read))
                (= ::anom/not-found (::anom/category foreign-tenant-read))
                (empty? foreign-tenant-read)))

        (let [empty-pass-id (:pass-id foreign-pass)
              empty-revision (evolver/record-model-spec-revision!
                              ctx ontology-id source accepted-model-spec)
              empty-authored (execute-author! ctx empty-author empty-pass-id
                                              foreign-root-id)
              empty-accepted (execute-acceptance!
                              ctx acceptance empty-pass-id (:trace-id empty-authored)
                              (:revision-id empty-revision) foreign-root-id)
              empty-recorded (reconcile! ctx empty-pass-id
                                         (:trace-id empty-authored)
                                         (:trace-id empty-accepted)
                                         (random-uuid))]
          (is (nil? (::anom/category empty-recorded)) (pr-str empty-recorded))
          (is (= [] (:candidate-axiom-inputs
                     (first (read-outputs ctx foreign-run-id))))))

        (let [rejected-pass-id (:pass-id rejected-pass)
              rejected-root-id (:execution-trace-id rejected-run)
              missing-revision-id (random-uuid)
              rejected-authored (execute-author! ctx author rejected-pass-id
                                                 rejected-root-id)
              rejected-acceptance-result
              (execute-acceptance! ctx rejected-acceptance rejected-pass-id
                                   (:trace-id rejected-authored)
                                   missing-revision-id rejected-root-id)
              rejection
              (reconcile! ctx rejected-pass-id (:trace-id rejected-authored)
                          (:trace-id rejected-acceptance-result)
                          (random-uuid))]
          (is (= :failure (:status rejected-acceptance-result)))
          (is (some? (::anom/category rejection)))
          (is (nil? (ontology/get-model-spec-revision ctx missing-revision-id)))
          (is (empty? (read-outputs ctx rejected-run-id))))

        {:storage storage-kind
         :candidates (mapv #(dissoc % :candidate-axiom-input-id :run :pass
                                    :model-output :recorded-at)
                           candidates)})
      (finally
        (release-run! run-a)
        (release-run! run-b)
        (release-run! run-c)))))

(deftest accepted-model-output-is-server-owned-ordered-and-extract-gating
  (testing "the accepted Model output is durable in inline and real LocalFileStore contexts"
    (is (= 27 (count ev9p2-obligations)
               (count (distinct ev9p2-obligations))))
    (let [storage-root
          (Files/createTempDirectory
           "EV9P2-PROTECTED-LOCAL-FILE-STORE-"
           (make-array java.nio.file.attribute.FileAttribute 0))
          store (file-store/start {:type :local
                                   :storage-dir-path (str storage-root)})]
      (try
        (let [inline (h/with-async-test-context [ctx]
                       (storage-case! ctx :inline nil))
              file-backed
              (h/with-async-test-context
                [ctx {:context
                      {:orc/value-storage {:type :file-store
                                           :file-store store
                                           :prefix "ev9p2-model-output"}
                       :orc/file-store store}}]
                (storage-case! ctx :file-backed
                               {:store store :root storage-root}))]
          (is (= (:candidates inline) (:candidates file-backed))
              "storage placement cannot alter accepted content or authored order")
          (is (Files/isDirectory
               storage-root (make-array java.nio.file.LinkOption 0)))
          (is (seq (filter #(.isFile ^java.io.File %)
                           (file-seq (.toFile ^Path storage-root))))
              "the real LocalFileStore leaves physical evidence for inspection"))
        (finally
          (file-store/stop store)))))
  (testing "a legitimately terminal owning run rejects its first otherwise-valid reconciliation without mutation"
    (h/with-async-test-context [ctx]
      (terminal-run-first-reconciliation-case! ctx)))
  (testing "a foreign authored trace is rejected on a clean owning pass before an accepted output can mask lineage"
    (h/with-async-test-context [ctx]
      (foreign-authored-trace-first-reconciliation-case! ctx)))
  (testing "a foreign acceptance trace is rejected on a clean pass whose authored trace is valid"
    (h/with-async-test-context [ctx]
      (foreign-acceptance-trace-first-reconciliation-case! ctx)))
  (testing "a correctly scoped but observably nonterminal Model author cannot be accepted"
    (h/with-async-test-context [ctx]
      (nonterminal-authored-trace-first-reconciliation-case! ctx)))
  (testing "a correctly linked but observably nonterminal acceptance child cannot be reconciled"
    (h/with-async-test-context [ctx]
      (nonterminal-acceptance-trace-first-reconciliation-case! ctx)))
  (testing "a missing accepted Model-spec revision is rejected without being manufactured"
    (h/with-async-test-context [ctx]
      (missing-revision-first-reconciliation-case! ctx)))
  (testing "a real revision from another ontology cannot be accepted by the owning pass"
    (h/with-async-test-context [ctx]
      (foreign-ontology-revision-first-reconciliation-case! ctx)))
  (testing "a real revision for another Source cannot be accepted by the owning pass"
    (h/with-async-test-context [ctx]
      (foreign-source-revision-first-reconciliation-case! ctx)))
  (testing "first-intake transient LocalFileStore unavailability is retryable and mutation-free"
    (let [storage-root
          (Files/createTempDirectory
           "EV9P2-TRANSIENT-FIRST-INTAKE-"
           (make-array java.nio.file.attribute.FileAttribute 0))
          store (file-store/start {:type :local
                                   :storage-dir-path (str storage-root)})]
      (try
        (h/with-async-test-context
          [ctx {:context
                {:orc/value-storage
                 {:type :file-store
                  :file-store store
                  :prefix "ev9p2-transient-first-intake"}
                 :orc/file-store store}}]
          (transient-first-intake-file-case! ctx store storage-root))
        (finally
          ;; Stop the component, but deliberately retain physical evidence.
          (file-store/stop store)))))
  (testing "a successful Model child with a malformed outer Candidate envelope cannot partially enter accepted intake"
    (h/with-async-test-context [ctx]
      (malformed-candidate-envelope-first-reconciliation-case! ctx)))
  (testing "one independently canonicalized Candidate occurrence above 262144 bytes refuses the whole first intake"
    (h/with-async-test-context [ctx]
      (over-bound-candidate-first-reconciliation-case!
       ctx :oversized-occurrence-author
       (oversized-occurrence-candidates) :occurrence)))
  (testing "an intake above 4194304 canonical bytes refuses atomically even though every Candidate is individually bounded"
    (h/with-async-test-context [ctx]
      (over-bound-candidate-first-reconciliation-case!
       ctx :oversized-intake-author
       (oversized-intake-candidates) :intake)))
  (testing "two accepted Model outputs follow public Source-pass order rather than reconciliation order"
    (h/with-async-test-context [ctx]
      (two-source-output-ordering-case! ctx)))
  (testing "the builder distinguishes author and acceptance by ordered child identity when both use the same published sheet"
    (h/with-async-test-context [ctx]
      (same-published-model-target-builder-case! ctx)))
  (testing "real accepted projection can exist while injected readback still fences Extract"
    (h/with-async-test-context
      [ctx {:context
            {:ontology/attributed-model-output-readback-fn
             gated-attributed-model-output-readback}}]
      (durable-query-readback-fence-case! ctx :exact)))
  (testing "an injected empty projected readback prevents Extract without inventing domain facts"
    (h/with-async-test-context
      [ctx {:context
            {:ontology/attributed-model-output-readback-fn
             gated-attributed-model-output-readback}}]
      (durable-query-readback-fence-case! ctx :empty)))
  (testing "a non-empty projected row with the wrong acceptance coordinate prevents Extract atomically"
    (h/with-async-test-context
      [ctx {:context
            {:ontology/attributed-model-output-readback-fn
             gated-attributed-model-output-readback}}]
      (durable-query-readback-fence-case! ctx :mismatched))))
