(ns ai.obney.orc.ontology.ev9p3-producer-input-failure-recovery-contract-test
  "EV-9P3 propagated public integration contract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium. This protected tracer owns exactly
   the 28 EV-9P3 obligations below. It deliberately calls the ratified public
   read directly: before that Var and the command branches exist, compilation is
   the first genuine RED rather than a private-command or sentinel false green."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.file-store.interface :as file-store]
            [ai.obney.orc.file-store-local.interface]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.core.central-evolver :as evolver]
            [ai.obney.orc.ontology.core.extract-subbehavior :as extract]
            [ai.obney.orc.ontology.core.model-subbehavior :as model]
            [ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test]
            [ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [taoensso.nippy :as nippy])
  (:import (java.nio.file Files Path Paths StandardOpenOption)
           (java.security MessageDigest)
           (java.time Instant)
           (java.util Base64 UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(def ev9p3-obligations
  ["config-default.max_producer_input_intake_bytes"
   "config-default.max_producer_input_occurrence_bytes"
   "entity-fields.ProducerInputIntakeFailure"
   "entity-fields.ProducerInputIntakeRecovery"
   "entity-relationship.EvolverRun.producer_input_intake_failures"
   "entity-relationship.EvolverRun.producer_input_intake_recoveries"
   "entity-relationship.SourcePass.producer_input_intake_failures"
   "entity-relationship.SourcePass.producer_input_intake_recoveries"
   "entity-relationship.ProducerInputIntakeFailure.recoveries"
   "enum-comparable.ProducerInputIntakeFailureReason"
   "enum-comparable.ProducerInputIntakeKind"
   "invariant.ProducerInputEvidenceBoundsArePositive"
   "invariant.ProducerInputIntakeRecoveryUsesNewValidExecution"
   "rule-failure.BeginAttributedExtraction.5"
   "rule-failure.RecordAcceptedAttributedModelOutput.13"
   "rule-entity-creation.RecordModelProducerInputIntakeFailure.1"
   "rule-success.RecordModelProducerInputIntakeFailure"
   "rule-failure.RecordModelProducerInputIntakeFailure.1"
   "rule-failure.RecordModelProducerInputIntakeFailure.2"
   "rule-failure.RecordModelProducerInputIntakeFailure.3"
   "rule-failure.RecordModelProducerInputIntakeFailure.4"
   "rule-failure.RecordModelProducerInputIntakeFailure.5"
   "rule-failure.RecordModelProducerInputIntakeFailure.6"
   "rule-failure.RecordModelProducerInputIntakeFailure.7"
   "rule-failure.RecordModelProducerInputIntakeFailure.8"
   "rule-success.ReplayModelProducerInputIntakeFailure"
   "rule-failure.ReplayModelProducerInputIntakeFailure.1"
   "rule-failure.ReplayModelProducerInputIntakeFailure.2"])

(def failure-fields
  #{:intake-failure-id :run :pass :intake-kind :execution-trace :reason
    :evidence-digest :failed-at :recoveries})

(def recovery-fields
  #{:recovery-id :failure :run :pass :recovery-execution :recovered-at})

(def failure-reasons
  #{:immutable-evidence-missing :immutable-evidence-corrupt
    :invalid-output-envelope :occurrence-too-large :intake-too-large})

(def intake-kinds #{:model-output :extraction-output})

(def default-evidence-limits
  {:max-occurrence-bytes 262144
   :max-intake-bytes 4194304})

(def failure-event :ontology/producer-input-intake-failure-recorded)
(def recovery-event :ontology/producer-input-intake-recovery-recorded)

(def failure-digest-version "producer-input-intake-failure-evidence-v1")

;; Independent canonical-v1 oracle. It does not call ORC's exported canonical
;; encoder/hash or any Ontology digest/identity helper under test.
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

(defn- oracle-stable-failure-id
  [{:keys [run-id pass-id acceptance-id]} intake-kind]
  (UUID/nameUUIDFromBytes
   (.getBytes
    (str "producer-input-intake-failure:"
         run-id "/" pass-id "/" (name intake-kind) "/" acceptance-id)
    "UTF-8")))

(defn- oracle-stable-recovery-id
  [failure-id recovery-execution-trace]
  (UUID/nameUUIDFromBytes
   (.getBytes
    (str "producer-input-intake-recovery:"
         failure-id "/" recovery-execution-trace)
    "UTF-8")))

(defn- oracle-stable-attempt-id [pass-id container-key execution-trace]
  (UUID/nameUUIDFromBytes
   (.getBytes
    (str "container-extraction-attempt:"
         pass-id ":" container-key ":" execution-trace)
    "UTF-8")))

(defn- oracle-stable-container-id [pass-id container-key]
  (UUID/nameUUIDFromBytes
   (.getBytes (str "producer-input-container:" pass-id "/" container-key)
              "UTF-8")))

(def ^:private oracle-map-each-index-key
  :ai.obney.orc.orc-service.core.todo-processors/map-each-index)
(def ^:private oracle-map-each-parent-key
  :ai.obney.orc.orc-service.core.todo-processors/map-each-parent)

(defn- oracle-exec-context [value]
  (select-keys (or value {})
               [oracle-map-each-index-key oracle-map-each-parent-key]))

(defn- oracle-execution-key [event]
  [(:node-id event)
   (if (contains? event :exec-context)
     (oracle-exec-context (:exec-context event))
     (oracle-exec-context (:inputs event)))])

(defn- oracle-terminal-completion-descriptor [completion]
  ;; Event IDs and timestamps are intentionally excluded. Execution-key is
  ;; causal content derived from the terminal completion, not append metadata.
  {:sheet-id (:sheet-id completion)
   :tick-id (:tick-id completion)
   :node-id (:node-id completion)
   :node-execution-id (:node-execution-id completion)
   :exec-context (:exec-context completion)
   :execution-key (oracle-execution-key completion)
   :status (:status completion)
   :write-keys (vec (:write-keys completion))
   :write-sources (vec (:write-sources completion))})

(defn- oracle-value-source-descriptor [write-event]
  (merge
   {:sheet-id (:sheet-id write-event)
    :tick-id (:tick-id write-event)
    :node-id (:node-id write-event)
    :exec-context (:exec-context write-event)
    :execution-key (oracle-execution-key write-event)
    :output-key (:key write-event)
    :value-id (:value-id write-event)
    :value-profile (:value-profile write-event)}
   (if-let [reference (:value-reference write-event)]
     {:storage :file-store :descriptor reference}
     {:storage :event-store
      :content-hash (oracle-hash (:value write-event))})))

(defn- oracle-observed-sizes [{:keys [authored-values]} reason]
  (when (contains? #{:occurrence-too-large :intake-too-large} reason)
    (let [candidates (get-in authored-values [:candidate-axioms :axioms])
          sizes (mapv (comp alength oracle-bytes) candidates)]
      {:occurrence-bytes sizes
       :intake-bytes (reduce + 0 sizes)})))

(defn- oracle-failure-digest
  [{:keys [run-id pass-id authored-id acceptance-id completion write-event]
    :as evidence}
   intake-kind reason limits]
  (oracle-hash
   {:version failure-digest-version
    :provenance {:run-id run-id
                 :pass-id pass-id
                 :intake-kind intake-kind
                 :authored-execution-trace-id authored-id
                 :failed-execution-trace-id acceptance-id}
    :terminal-completion
    (oracle-terminal-completion-descriptor completion)
    :value-source (oracle-value-source-descriptor write-event)
    :output-key :candidate-axioms
    :reason reason
    ;; Invalid envelope and missing/corrupt objects deliberately have no
    ;; fabricated measurement; descriptor + deterministic reason remain.
    :observed-sizes (oracle-observed-sizes evidence reason)
    :effective-limits limits}))

(defn- oracle-extraction-failure-digest
  [{:keys [ontology-id run-id pass-id attempt-id container-key
           execution-trace completion write-event]}
   reason limits]
  (oracle-hash
   {:version failure-digest-version
    :provenance {:ontology-id ontology-id
                 :run-id run-id
                 :pass-id pass-id
                 :attempt-id attempt-id
                 :container-key container-key
                 :failed-execution-trace-id execution-trace}
    :terminal-completion
    (oracle-terminal-completion-descriptor completion)
    :value-source (oracle-value-source-descriptor write-event)
    :output-key :relationship-drafts
    :reason reason
    ;; Corruption prevents occurrence measurement, but the immutable external
    ;; descriptor still supplies the exact originally persisted object size.
    :observed-sizes
    (when-let [byte-size (get-in write-event [:value-reference :byte-size])]
      {:value-source-bytes byte-size})
    :effective-limits limits}))

(def ^:private p2-ns
  'ai.obney.orc.ontology.ev9p2-attributed-model-output-contract-test)

(def ^:private p1-ns
  'ai.obney.orc.ontology.ev9p1-attributed-relationship-draft-intake-contract-test)

(defn- p2-value [symbol]
  (var-get (or (ns-resolve p2-ns symbol)
               (throw (ex-info "Accepted EV-9P2 fixture seam is missing"
                               {:symbol symbol})))))

(defn- p2-call [symbol & args]
  (apply (p2-value symbol) args))

(defn- p1-value [symbol]
  (var-get (or (ns-resolve p1-ns symbol)
               (throw (ex-info "Accepted EV-9P1 fixture seam is missing"
                               {:symbol symbol})))))

(defn- p1-call [symbol & args]
  (apply (p1-value symbol) args))

(defn- all-events [ctx]
  (vec (h/read-all-events ctx)))

(defn- domain-events-for [ctx run-id event-types]
  (filterv #(and (= run-id (:run-id %))
                 (contains? event-types (:event/type %)))
           (all-events ctx)))

(defn- read-failures [ctx run-id]
  ;; Ratified direct, authorized, tenant-scoped boundary. Do not replace this
  ;; with ns-resolve, a read model, private query dispatch or a fallback value.
  (ontology/get-producer-input-intake-failures ctx run-id))

(defn- producer-input-observation
  [ctx {:keys [run-id pass-id authored-id acceptance-id]}]
  (let [failures (read-failures ctx run-id)]
    {:events (all-events ctx)
     :failure-events (domain-events-for ctx run-id #{failure-event})
     :recovery-events (domain-events-for ctx run-id #{recovery-event})
     :trusted-output-events
     (domain-events-for ctx run-id
                        #{:ontology/attributed-model-output-recorded
                          :ontology/candidate-axiom-input-recorded})
     :failures failures
     :recoveries (vec (mapcat :recoveries failures))
     :outputs (ontology/get-attributed-model-outputs ctx run-id)
     :run (ontology/get-evolver-run ctx run-id)
     :passes (ontology/get-source-passes ctx run-id)
     :readback
     (ontology/attributed-model-reconcile-readback-node
      ctx {:source-pass-id pass-id
           :authored-execution-trace-id authored-id
           :acceptance-execution-trace-id acceptance-id})}))

(defn- byte-identical? [left right]
  (java.util.Arrays/equals ^bytes (nippy/freeze left)
                           ^bytes (nippy/freeze right)))

(defn- iso-instant? [value]
  (and (string? value)
       (try (Instant/parse value) true (catch Exception _ false))))

(defn- execute-model-evidence!
  ([ctx fixtures run author-key]
   (let [run-id (:run-id run)
         pass (first (ontology/get-source-passes ctx run-id))]
     (execute-model-evidence! ctx fixtures run pass (p2-value 'source)
                              author-key)))
  ([ctx fixtures run pass source-value author-key]
  (let [run-id (:run-id run)
        pass-id (:pass-id pass)
        root-id (:execution-trace-id (ontology/get-evolver-run ctx run-id))
        revision (evolver/record-model-spec-revision!
                  ctx (:ontology-id (ontology/get-evolver-run ctx run-id))
                  source-value (p2-value 'accepted-model-spec))
        authored (p2-call 'execute-author! ctx (get fixtures author-key)
                          pass-id root-id)
        completion (p2-call 'output-completion ctx (:trace-id authored)
                            :candidate-axioms)
        write-event (p2-call 'output-write-event
                             ctx (:trace-id authored) completion
                             :candidate-axioms)
        authored-values (orc/value-log-resolve-writes
                         ctx (:tenant-id ctx) (:trace-id authored) completion)
        acceptance (p2-call 'execute-acceptance!
                            ctx (:acceptance fixtures) pass-id
                            (:trace-id authored) (:revision-id revision) root-id)]
    {:run-id run-id :pass-id pass-id :root-id root-id
     :revision-id (:revision-id revision)
     :authored-id (:trace-id authored)
     :acceptance-id (:trace-id acceptance)
     :completion completion :write-event write-event
     :authored-values authored-values})))

(defn- reconcile! [ctx {:keys [pass-id authored-id acceptance-id]}]
  (ontology/reconcile-accepted-model-output!
   ctx {:command/id (random-uuid)
        :pass-id pass-id
        :authored-execution-trace-id authored-id
        :acceptance-execution-trace-id acceptance-id}))

(defn- assert-tenant-isolated-failure-read!
  [tenant-a-ctx run-id expected-row]
  (is (= [expected-row] (read-failures tenant-a-ctx run-id))
      "the independently authorized owning tenant reads the exact failure row")
  (is (= ::anom/forbidden
         (::anom/category
          (read-failures (dissoc tenant-a-ctx :tenant-id) run-id)))
      "the public query remains deny-by-default without tenant identity")
  (let [tenant-b-id (loop [candidate (random-uuid)]
                      (if (= candidate (:tenant-id tenant-a-ctx))
                        (recur (random-uuid))
                        candidate))]
    ;; This is a separately constructed authorized runtime (own pubsub, cache,
    ;; processors and tenant identity), pointed at the same physical event
    ;; store only for the isolation read. A mere `assoc` on tenant A's context
    ;; would not prove the independent runtime boundary requested here.
    (h/with-async-test-context
      [tenant-b-ctx {:context {:tenant-id tenant-b-id}}]
      (let [tenant-b-shared-store
            (assoc tenant-b-ctx :event-store (:event-store tenant-a-ctx))]
        (is (not= (:tenant-id tenant-a-ctx)
                  (:tenant-id tenant-b-shared-store)))
        (is (empty? (read-failures tenant-b-shared-store run-id))
            "an authorized tenant B sees no tenant A failure through the shared store")))))

(defn- assert-one-failure!
  ([ctx evidence expected-reason]
   (assert-one-failure! ctx evidence expected-reason default-evidence-limits))
  ([ctx evidence expected-reason effective-limits]
  (let [rows (read-failures ctx (:run-id evidence))
        failure (first rows)
        events (domain-events-for ctx (:run-id evidence)
                                  #{failure-event recovery-event})
        failure-event-row (first events)
        run (ontology/get-evolver-run ctx (:run-id evidence))
        pass (first (ontology/get-source-passes ctx (:run-id evidence)))
        expected-id (oracle-stable-failure-id evidence :model-output)
        expected-digest (oracle-failure-digest
                         evidence :model-output expected-reason
                         effective-limits)
        noisy-evidence
        (assoc evidence
               :exception-text "must-not-enter-digest"
               :timestamp "2099-01-01T00:00:00Z"
               :event-id (random-uuid)
               :projection-order [99 1]
               :caller-payload {:forged true})]
    (is (= 1 (count rows)))
    (is (= failure-fields (set (keys failure))))
    (is (= {:run (:run-id evidence)
            :pass (:pass-id evidence)
            :intake-kind :model-output
            :execution-trace (:acceptance-id evidence)
            :reason expected-reason
            :recoveries []}
           (select-keys failure
                        [:run :pass :intake-kind :execution-trace :reason
                         :recoveries])))
    (is (contains? failure-reasons (:reason failure)))
    (is (contains? intake-kinds (:intake-kind failure)))
    (is (= expected-id (:intake-failure-id failure))
        "failure identity is independently derived from the exact ratified coordinate")
    (is (= expected-digest (:evidence-digest failure))
        "digest is independently derived from versioned server evidence")
    (is (= expected-digest
           (oracle-failure-digest noisy-evidence :model-output
                                  expected-reason effective-limits))
        "exception text, timestamps, event IDs, projection order and caller payload are excluded")
    (when (contains? #{:immutable-evidence-missing
                       :immutable-evidence-corrupt}
                     expected-reason)
      (is (nil? (oracle-observed-sizes evidence expected-reason))
          "missing/corrupt evidence is represented by descriptor plus reason, not invented bytes")
      (let [missing-digest
            (oracle-failure-digest evidence :model-output
                                   :immutable-evidence-missing
                                   effective-limits)
            corrupt-digest
            (oracle-failure-digest evidence :model-output
                                   :immutable-evidence-corrupt
                                   effective-limits)]
        (is (every? #(re-matches #"sha256:[0-9a-f]{64}" %)
                    [missing-digest corrupt-digest]))
        (is (not= missing-digest corrupt-digest)
            "one exact immutable descriptor is distinguished by deterministic missing/corrupt reason")))
    (is (iso-instant? (:failed-at failure)))
    (is (= [failure-event] (mapv :event/type events)))
    (is (every? #(contains? (:event/tags failure-event-row) %)
                [[:evolution-run (:run-id evidence)]
                 [:source-pass (:pass-id evidence)]
                 [:tick (:authored-id evidence)]
                 [:tick (:acceptance-id evidence)]
                 [:producer-input-intake-failure
                  expected-id]])
        "failure tags retain run, pass, failed acceptance and Model-authored provenance")
    (is (= [expected-id]
           (:producer-input-intake-failures run)
           (:producer-input-intake-failures pass)))
    (is (= [] (:producer-input-intake-recoveries run)
           (:producer-input-intake-recoveries pass)))
    failure)))

(defn- terminal-run-first-failure-reconciliation-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology! ctx
                             "terminal-before-first-failure-reconcile")
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (true? (:linked? run)))
      (is (true? (:reached? run)))
      (let [evidence (execute-model-evidence!
                      ctx fixtures run :malformed-envelope-author)
            running (ontology/get-evolver-run ctx (:run-id evidence))
            authored-tick (orc/get-tick ctx (:authored-id evidence))
            acceptance-tick (orc/get-tick ctx (:acceptance-id evidence))]
        ;; The invalidity belongs only to the immutable Model payload. The
        ;; server-owned revision and the distinct author/acceptance executions
        ;; are already valid, terminal evidence while the owning run is live.
        (is (= :running (:lifecycle running)))
        (is (some? (ontology/get-model-spec-revision
                    ctx (:revision-id evidence))))
        (is (= :success (:status (:completion evidence))))
        (is (= :completed (:status authored-tick)))
        (is (= :completed (:status acceptance-tick)))
        (is (= 3 (count (set [(:root-id evidence)
                              (:authored-id evidence)
                              (:acceptance-id evidence)]))))
        (let [cancelled
              (ontology/cancel-evolution-run!
               ctx {:command/id (random-uuid) :run-id (:run-id evidence)})
              terminal?
              (h/settle-until!
               #(= :terminal
                   (:lifecycle
                    (ontology/get-evolver-run ctx (:run-id evidence))))
               :timeout-ms 5000)
              before (producer-input-observation ctx evidence)
              rejected (reconcile! ctx evidence)
              after (producer-input-observation ctx evidence)]
          (is terminal? (pr-str cancelled))
          (is (= {:lifecycle :terminal
                  :outcome :cancelled
                  :termination-reason :cancelled-by-caller}
                 (select-keys (:run before)
                              [:lifecycle :outcome :termination-reason])))
          (is (= ::anom/conflict (::anom/category rejected))
              (pr-str rejected))
          (is (= "Evolution run is not reconcilable"
                 (::anom/message rejected)))
          (is (every? empty?
                      ((juxt :failure-events :recovery-events
                             :trusted-output-events :failures :recoveries
                             :outputs)
                       before))
              "a terminal run trusts no failure, accepted output, candidate input, or recovery")
          (is (empty? (:producer-input-intake-failures (:run before))))
          (is (empty? (:producer-input-intake-recoveries (:run before))))
          (is (empty? (:attributed-model-outputs (:run before))))
          (is (empty? (:candidate-axiom-inputs (:run before))))
          (is (every?
               empty?
               (mapcat (juxt :producer-input-intake-failures
                             :producer-input-intake-recoveries
                             :attributed-model-outputs
                             :candidate-axiom-inputs)
                       (:passes before))))
          (is (= {:accepted-model-output-readable? false}
                 (:readback before)))
          (is (byte-identical? before after)
              "typed conflict preserves the full event log and every failure/output/recovery/run/pass/query observation byte-for-byte")))
      (finally
        (p2-call 'release-run! run)))))

(defn- foreign-model-author-first-failure-reconciliation-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology!
                             ctx "foreign-model-author-failure")
        owning-run (p2-call 'start-held-run! ctx ontology-id)
        foreign-run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (every? true? [(:linked? owning-run) (:reached? owning-run)
                         (:linked? foreign-run) (:reached? foreign-run)]))
      (let [owning (ontology/get-evolver-run ctx (:run-id owning-run))
            foreign (ontology/get-evolver-run ctx (:run-id foreign-run))
            owning-pass
            (first (ontology/get-source-passes ctx (:run-id owning-run)))
            foreign-pass
            (first (ontology/get-source-passes ctx (:run-id foreign-run)))
            revision
            (evolver/record-model-spec-revision!
             ctx ontology-id (p2-value 'source)
             (p2-value 'accepted-model-spec))
            foreign-authored
            (p2-call 'execute-author!
                     ctx (:malformed-envelope-author fixtures)
                     (:pass-id foreign-pass)
                     (:execution-trace-id foreign))
            owning-acceptance
            (p2-call 'execute-acceptance!
                     ctx (:acceptance fixtures) (:pass-id owning-pass)
                     (:trace-id foreign-authored) (:revision-id revision)
                     (:execution-trace-id owning))
            authored-tick (orc/get-tick ctx (:trace-id foreign-authored))
            acceptance-tick (orc/get-tick ctx (:trace-id owning-acceptance))
            authored-pass-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id foreign-authored)
             (orc/get-tick-blackboard ctx (:trace-id foreign-authored))
             [:source-pass-id])
            acceptance-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id owning-acceptance)
             (orc/get-tick-blackboard ctx (:trace-id owning-acceptance))
             [:source-pass-id :authored-execution-trace-id
              :model-spec-revision-id])
            evidence {:run-id (:run-id owning-run)
                      :pass-id (:pass-id owning-pass)
                      :root-id (:execution-trace-id owning)
                      :revision-id (:revision-id revision)
                      :authored-id (:trace-id foreign-authored)
                      :acceptance-id (:trace-id owning-acceptance)}
            before (producer-input-observation ctx evidence)
            rejected (reconcile! ctx evidence)
            after (producer-input-observation ctx evidence)]
        (is (= :running (:lifecycle owning)))
        (is (= :running (:lifecycle foreign)))
        (is (not= (:run-id owning) (:run-id foreign)))
        (is (not= (:pass-id owning-pass) (:pass-id foreign-pass)))
        (is (= (:run-id owning) (:run-id owning-pass)))
        (is (= (:run-id foreign) (:run-id foreign-pass)))
        (is (= {:status :completed :root-status :success
                :parent-tick-id (:execution-trace-id foreign)}
               (select-keys authored-tick
                            [:status :root-status :parent-tick-id])))
        (is (= {:status :completed :root-status :success
                :parent-tick-id (:execution-trace-id owning)}
               (select-keys acceptance-tick
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id (:pass-id foreign-pass)}
               authored-pass-evidence))
        (is (= {:source-pass-id (:pass-id owning-pass)
                :authored-execution-trace-id (:trace-id foreign-authored)
                :model-spec-revision-id (:revision-id revision)}
               acceptance-evidence))
        (is (some? (ontology/get-model-spec-revision
                    ctx (:revision-id revision))))
        (is (= ::anom/conflict (::anom/category rejected))
            (pr-str rejected))
        (is (every? empty?
                    ((juxt :failure-events :recovery-events
                           :trusted-output-events :failures :recoveries
                           :outputs)
                     before))
            "foreign lineage cannot become trusted failure, output, or recovery evidence")
        (is (every?
             empty?
             (mapcat (juxt :producer-input-intake-failures
                           :producer-input-intake-recoveries
                           :attributed-model-outputs
                           :candidate-axiom-inputs)
                     (cons (:run before) (:passes before)))))
        (is (= {:accepted-model-output-readable? false}
               (:readback before)))
        (is (byte-identical? before after)
            "foreign authored lineage conflict preserves every event/fact/association/query observation byte-for-byte"))
      (finally
        (p2-call 'release-run! owning-run)
        (p2-call 'release-run! foreign-run)))))

(defn- foreign-model-acceptance-first-failure-reconciliation-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology!
                             ctx "foreign-model-acceptance-failure")
        owning-run (p2-call 'start-held-run! ctx ontology-id)
        foreign-run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (every? true? [(:linked? owning-run) (:reached? owning-run)
                         (:linked? foreign-run) (:reached? foreign-run)]))
      (let [owning (ontology/get-evolver-run ctx (:run-id owning-run))
            foreign (ontology/get-evolver-run ctx (:run-id foreign-run))
            owning-pass
            (first (ontology/get-source-passes ctx (:run-id owning-run)))
            foreign-pass
            (first (ontology/get-source-passes ctx (:run-id foreign-run)))
            revision
            (evolver/record-model-spec-revision!
             ctx ontology-id (p2-value 'source)
             (p2-value 'accepted-model-spec))
            owning-authored
            (p2-call 'execute-author!
                     ctx (:malformed-envelope-author fixtures)
                     (:pass-id owning-pass) (:execution-trace-id owning))
            foreign-acceptance
            (p2-call 'execute-acceptance!
                     ctx (:acceptance fixtures) (:pass-id owning-pass)
                     (:trace-id owning-authored) (:revision-id revision)
                     (:execution-trace-id foreign))
            authored-completion
            (p2-call 'output-completion ctx (:trace-id owning-authored)
                     :candidate-axioms)
            authored-values
            (orc/value-log-resolve-writes
             ctx (:tenant-id ctx) (:trace-id owning-authored)
             authored-completion)
            authored-tick (orc/get-tick ctx (:trace-id owning-authored))
            acceptance-tick (orc/get-tick ctx (:trace-id foreign-acceptance))
            revision-row
            (ontology/get-model-spec-revision ctx (:revision-id revision))
            authored-pass-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id owning-authored)
             (orc/get-tick-blackboard ctx (:trace-id owning-authored))
             [:source-pass-id])
            acceptance-evidence
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) (:trace-id foreign-acceptance)
             (orc/get-tick-blackboard ctx (:trace-id foreign-acceptance))
             [:source-pass-id :authored-execution-trace-id
              :model-spec-revision-id])
            evidence {:run-id (:run-id owning-run)
                      :pass-id (:pass-id owning-pass)
                      :root-id (:execution-trace-id owning)
                      :revision-id (:revision-id revision)
                      :authored-id (:trace-id owning-authored)
                      :acceptance-id (:trace-id foreign-acceptance)}
            before (producer-input-observation ctx evidence)
            rejected (reconcile! ctx evidence)
            after (producer-input-observation ctx evidence)]
        (is (= :running (:lifecycle owning)))
        (is (= :running (:lifecycle foreign)))
        (is (not= (:run-id owning) (:run-id foreign)))
        (is (= (:run-id owning) (:run-id owning-pass)))
        (is (= (:run-id foreign) (:run-id foreign-pass)))
        (is (= {:status :completed :root-status :success
                :parent-tick-id (:execution-trace-id owning)}
               (select-keys authored-tick
                            [:status :root-status :parent-tick-id])))
        (is (= :success (:status authored-completion)))
        (is (vector? (:candidate-axioms authored-values))
            "the real successful author durably wrote the malformed vector envelope")
        (is (= {:status :completed :root-status :success
                :parent-tick-id (:execution-trace-id foreign)}
               (select-keys acceptance-tick
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id (:pass-id owning-pass)}
               authored-pass-evidence))
        (is (= {:source-pass-id (:pass-id owning-pass)
                :authored-execution-trace-id (:trace-id owning-authored)
                :model-spec-revision-id (:revision-id revision)}
               acceptance-evidence)
            "the acceptance carries exact owning values; only its durable parent lineage is foreign")
        (is (= {:ontology-id ontology-id :source (p2-value 'source)}
               (select-keys revision-row [:ontology-id :source]))
            "the acceptance references a durable revision owned by the target Ontology and Source")
        (is (= ::anom/conflict (::anom/category rejected))
            (pr-str rejected))
        (is (every? empty?
                    ((juxt :failure-events :recovery-events
                           :trusted-output-events :failures :recoveries
                           :outputs)
                     before))
            "foreign acceptance lineage cannot become trusted failure, output, or recovery evidence")
        (is (every?
             empty?
             (mapcat (juxt :producer-input-intake-failures
                           :producer-input-intake-recoveries
                           :attributed-model-outputs
                           :candidate-axiom-inputs)
                     (cons (:run before) (:passes before)))))
        (is (= {:accepted-model-output-readable? false}
               (:readback before)))
        (is (byte-identical? before after)
            "foreign acceptance lineage conflict preserves every event/fact/association/query observation byte-for-byte"))
      (finally
        (p2-call 'release-run! owning-run)
        (p2-call 'release-run! foreign-run)))))

(defn- running-model-acceptance-first-failure-reconciliation-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology!
                             ctx "running-model-acceptance-failure")
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (true? (:linked? run)))
      (is (true? (:reached? run)))
      (let [owning (ontology/get-evolver-run ctx (:run-id run))
            pass (first (ontology/get-source-passes ctx (:run-id run)))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id owning)
            revision
            (evolver/record-model-spec-revision!
             ctx ontology-id (p2-value 'source)
             (p2-value 'accepted-model-spec))
            authored
            (p2-call 'execute-author!
                     ctx (:malformed-envelope-author fixtures)
                     pass-id root-id)
            authored-completion
            (p2-call 'output-completion ctx (:trace-id authored)
                     :candidate-axioms)
            authored-values
            (orc/value-log-resolve-writes
             ctx (:tenant-id ctx) (:trace-id authored)
             authored-completion)
            acceptance-reached (CountDownLatch. 1)
            acceptance-release (CountDownLatch. 1)
            acceptance-id* (atom nil)
            acceptance-gates (p2-value 'acceptance-gates)
            _ (swap! acceptance-gates assoc pass-id
                     {:reached acceptance-reached
                      :release acceptance-release})
            acceptance-future
            (future
              (p2-call 'execute-acceptance!
                       ctx (:held-acceptance fixtures) pass-id
                       (:trace-id authored) (:revision-id revision) root-id))]
        (try
          (let [held? (.await acceptance-reached 5 TimeUnit/SECONDS)
                starts (p2-call 'child-start-events
                                ctx root-id (:held-acceptance fixtures))
                acceptance-id (:tick-id (first starts))
                _ (reset! acceptance-id* acceptance-id)
                acceptance-tick (orc/get-tick ctx acceptance-id)
                acceptance-evidence
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) acceptance-id
                 (orc/get-tick-blackboard ctx acceptance-id)
                 [:source-pass-id :authored-execution-trace-id
                  :model-spec-revision-id])
                evidence {:run-id (:run-id run)
                          :pass-id pass-id
                          :root-id root-id
                          :revision-id (:revision-id revision)
                          :authored-id (:trace-id authored)
                          :acceptance-id acceptance-id}
                before (producer-input-observation ctx evidence)
                rejected (reconcile! ctx evidence)
                after (producer-input-observation ctx evidence)]
            (is (= :running (:lifecycle owning)))
            (is (= (:run-id owning) (:run-id pass)))
            (is (= {:status :completed :root-status :success
                    :parent-tick-id root-id}
                   (select-keys (orc/get-tick ctx (:trace-id authored))
                                [:status :root-status :parent-tick-id])))
            (is (= :success (:status authored-completion)))
            (is (vector? (:candidate-axioms authored-values))
                "the owned terminal author durably wrote the malformed vector envelope")
            (is (= {:ontology-id ontology-id :source (p2-value 'source)}
                   (select-keys
                    (ontology/get-model-spec-revision
                     ctx (:revision-id revision))
                    [:ontology-id :source])))
            (is held?)
            (is (= 1 (count starts)))
            (is (= {:status :running :parent-tick-id root-id}
                   (select-keys acceptance-tick
                                [:status :parent-tick-id])))
            (is (= {:source-pass-id pass-id
                    :authored-execution-trace-id (:trace-id authored)
                    :model-spec-revision-id (:revision-id revision)}
                   acceptance-evidence)
                "the sole invalid condition is the acceptance's durable running state")
            (is (= ::anom/conflict (::anom/category rejected))
                (pr-str rejected))
            (is (every? empty?
                        ((juxt :failure-events :recovery-events
                               :trusted-output-events :failures :recoveries
                               :outputs)
                         before)))
            (is (every?
                 empty?
                 (mapcat (juxt :producer-input-intake-failures
                               :producer-input-intake-recoveries
                               :attributed-model-outputs
                               :candidate-axiom-inputs)
                         (cons (:run before) (:passes before)))))
            (is (= {:accepted-model-output-readable? false}
                   (:readback before)))
            (is (byte-identical? before after)
                "running acceptance conflict preserves every event/fact/association/query observation byte-for-byte"))
          (finally
            (.countDown acceptance-release)
            (let [settled (deref acceptance-future
                                  10000 ::acceptance-timeout)]
              (is (= :success (:status settled)) (pr-str settled))
              (when-let [acceptance-id @acceptance-id*]
                (is (= {:status :completed :root-status :success
                        :parent-tick-id root-id}
                       (select-keys (orc/get-tick ctx acceptance-id)
                                    [:status :root-status
                                     :parent-tick-id])))))
            (swap! acceptance-gates dissoc pass-id)
            (is (nil? (get @acceptance-gates pass-id))
                "the held acceptance latch fixture is cleared after release"))))
      (finally
        (p2-call 'release-run! run)))))

(defn- accepted-output-precedes-failure-reconciliation-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology!
                             ctx "accepted-output-precedes-failure")
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (true? (:linked? run)))
      (is (true? (:reached? run)))
      (let [run-id (:run-id run)
            pass (first (ontology/get-source-passes ctx run-id))]
        (is (empty? (read-failures ctx run-id)))
        (is (empty? (ontology/get-attributed-model-outputs ctx run-id)))
        (is (every?
             empty?
             (mapcat (juxt :producer-input-intake-failures
                           :producer-input-intake-recoveries
                           :attributed-model-outputs
                           :candidate-axiom-inputs)
                     (cons (ontology/get-evolver-run ctx run-id) [pass]))))
        (let [accepted-evidence (execute-model-evidence!
                                 ctx fixtures run :author)
              accepted-result (reconcile! ctx accepted-evidence)
              accepted-outputs
              (ontology/get-attributed-model-outputs ctx run-id)
              accepted-output (first accepted-outputs)
              accepted-candidates (:candidate-axiom-inputs accepted-output)
              run-after-accept (ontology/get-evolver-run ctx run-id)
              pass-after-accept
              (first (ontology/get-source-passes ctx run-id))]
          (is (nil? (::anom/category accepted-result))
              (pr-str accepted-result))
          (is (= 1 (count accepted-outputs)))
          (is (= (p2-value 'attributed-model-output-fields)
                 (set (keys accepted-output))))
          (is (= {:run run-id
                  :pass (:pass-id pass)
                  :authored-model-trace (:authored-id accepted-evidence)
                  :acceptance-trace (:acceptance-id accepted-evidence)
                  :model-spec-revision (:revision-id accepted-evidence)}
                 (select-keys accepted-output
                              [:run :pass :authored-model-trace
                               :acceptance-trace :model-spec-revision])))
          (is (= 4 (count accepted-candidates)))
          (is (every?
               #(= (p2-value 'candidate-axiom-input-fields)
                   (set (keys %)))
               accepted-candidates))
          (is (= [0 1 2 3]
                 (mapv :authored-ordinal accepted-candidates)))
          (is (every?
               #(= {:run run-id :pass (:pass-id pass)
                    :model-output (:model-output-id accepted-output)}
                   (select-keys % [:run :pass :model-output]))
               accepted-candidates))
          (is (= [(:model-output-id accepted-output)]
                 (:attributed-model-outputs run-after-accept)
                 (:attributed-model-outputs pass-after-accept)))
          (is (= (mapv :candidate-axiom-input-id accepted-candidates)
                 (:candidate-axiom-inputs run-after-accept)
                 (:candidate-axiom-inputs pass-after-accept)))
          (let [malformed (execute-model-evidence!
                           ctx fixtures run :malformed-envelope-author)
                malformed-authored-tick
                (orc/get-tick ctx (:authored-id malformed))
                malformed-acceptance-tick
                (orc/get-tick ctx (:acceptance-id malformed))
                malformed-acceptance-values
                (orc/value-log-resolve-values
                 ctx (:tenant-id ctx) (:acceptance-id malformed)
                 (orc/get-tick-blackboard ctx (:acceptance-id malformed))
                 [:source-pass-id :authored-execution-trace-id
                  :model-spec-revision-id])
                before (producer-input-observation ctx malformed)
                rejected (reconcile! ctx malformed)
                after (producer-input-observation ctx malformed)]
            (is (= 7
                   (count
                    (set [(:root-id malformed)
                          (:authored-id accepted-evidence)
                          (:acceptance-id accepted-evidence)
                          (:revision-id accepted-evidence)
                          (:authored-id malformed)
                          (:acceptance-id malformed)
                          (:revision-id malformed)])))
                "the same pass receives distinct author, acceptance and revision evidence")
            (is (= {:status :completed :root-status :success
                    :parent-tick-id (:root-id malformed)}
                   (select-keys malformed-authored-tick
                                [:status :root-status :parent-tick-id])))
            (is (= {:status :completed :root-status :success
                    :parent-tick-id (:root-id malformed)}
                   (select-keys malformed-acceptance-tick
                                [:status :root-status :parent-tick-id])))
            (is (= {:source-pass-id (:pass-id malformed)
                    :authored-execution-trace-id (:authored-id malformed)
                    :model-spec-revision-id (:revision-id malformed)}
                   malformed-acceptance-values))
            (is (= :success (:status (:completion malformed))))
            (is (vector? (:candidate-axioms (:authored-values malformed)))
                "the distinct successful author durably wrote the malformed vector envelope")
            (is (= ::anom/conflict (::anom/category rejected))
                (pr-str rejected))
            (is (empty? (:failure-events before)))
            (is (empty? (:recovery-events before)))
            (is (empty? (:failures before)))
            (is (empty? (:recoveries before)))
            (is (= [accepted-output] (:outputs before)))
            (is (= [accepted-output] (:outputs after))
                "the original exact accepted projection remains the sole output")
            (is (= [(:model-output-id accepted-output)]
                   (get-in before [:run :attributed-model-outputs])
                   (get-in before [:passes 0 :attributed-model-outputs])))
            (is (every?
                 empty?
                 (mapcat (juxt :producer-input-intake-failures
                               :producer-input-intake-recoveries)
                         (cons (:run before) (:passes before)))))
            (is (byte-identical? before after)
                "pre-existing accepted output conflict preserves the full original projection and every observation byte-for-byte"))))
      (finally
        (p2-call 'release-run! run)))))

(defn- execute-terminal-failed-acceptance-evidence!
  [ctx fixtures run author-key seeded-author-id-fn]
  (let [run-id (:run-id run)
        pass (first (ontology/get-source-passes ctx run-id))
        pass-id (:pass-id pass)
        root-id (:execution-trace-id (ontology/get-evolver-run ctx run-id))
        authored
        (p2-call 'execute-author! ctx (get fixtures author-key)
                 pass-id root-id)
        authored-id (:trace-id authored)
        seeded-author-id (seeded-author-id-fn authored-id)
        untrusted-revision-id (random-uuid)
        acceptance
        (if (= ::missing-seed seeded-author-id)
          (orc/execute
           ctx (:rejected-acceptance fixtures)
           {:source-pass-id pass-id
            :model-spec-revision-id untrusted-revision-id
            :model-spec (p2-value 'accepted-model-spec)}
           :parent-tick-id root-id)
          (p2-call 'execute-acceptance!
                   ctx (:rejected-acceptance fixtures) pass-id
                   seeded-author-id untrusted-revision-id root-id))
        acceptance-id (:trace-id acceptance)
        completion (p2-call 'output-completion ctx authored-id
                            :candidate-axioms)
        write-event (p2-call 'output-write-event
                             ctx authored-id completion :candidate-axioms)
        authored-values (orc/value-log-resolve-writes
                         ctx (:tenant-id ctx) authored-id completion)
        acceptance-values
        (orc/value-log-resolve-values
         ctx (:tenant-id ctx) acceptance-id
         (orc/get-tick-blackboard ctx acceptance-id)
         [:source-pass-id :authored-execution-trace-id])]
    {:run-id run-id :pass-id pass-id :root-id root-id
     :authored-id authored-id :acceptance-id acceptance-id
     :seeded-author-id seeded-author-id
     :untrusted-revision-id untrusted-revision-id
     :acceptance-result acceptance :acceptance-values acceptance-values
     :completion completion :write-event write-event
     :authored-values authored-values}))

(defn- assert-terminal-failed-acceptance-provenance! [ctx evidence]
  (is (= :success (:status (:completion evidence))))
  (is (= {:status :completed :root-status :success
          :parent-tick-id (:root-id evidence)}
         (select-keys (orc/get-tick ctx (:authored-id evidence))
                      [:status :root-status :parent-tick-id])))
  (is (= :failure (:status (:acceptance-result evidence))))
  (is (= {:status :completed :root-status :failure
          :parent-tick-id (:root-id evidence)}
         (select-keys (orc/get-tick ctx (:acceptance-id evidence))
                      [:status :root-status :parent-tick-id])))
  (is (= (:pass-id evidence)
         (:source-pass-id (:acceptance-values evidence))))
  (if (= ::missing-seed (:seeded-author-id evidence))
    (is (nil? (:authored-execution-trace-id
               (:acceptance-values evidence)))
        "the missing authored seed remains observably absent")
    (is (= (:seeded-author-id evidence)
           (:authored-execution-trace-id (:acceptance-values evidence)))
        "the failed sibling retains its immutable seeded author provenance"))
  (is (nil? (ontology/get-model-spec-revision
             ctx (:untrusted-revision-id evidence)))
      "a terminal-failed acceptance neither requires nor creates a trusted revision"))

(defn- terminal-failed-acceptance-failure-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology!
                             ctx "terminal-failed-acceptance-malformed")
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (true? (:linked? run)))
      (is (true? (:reached? run)))
      (let [evidence
            (execute-terminal-failed-acceptance-evidence!
             ctx fixtures run :malformed-envelope-author identity)
            before (all-events ctx)
            recorded (reconcile! ctx evidence)
            failure (assert-one-failure!
                     ctx evidence :invalid-output-envelope)
            after-first (all-events ctx)
            replay
            (reconcile!
             (assoc ctx :ontology/producer-input-evidence-limits
                    {:max-occurrence-bytes 0 :max-intake-bytes -1})
             evidence)
            after-replay (all-events ctx)
            projected-run (ontology/get-evolver-run ctx (:run-id evidence))
            projected-pass
            (first (ontology/get-source-passes ctx (:run-id evidence)))]
        (assert-terminal-failed-acceptance-provenance! ctx evidence)
        (is (vector? (:candidate-axioms (:authored-values evidence)))
            "the successful owning author wrote the malformed outer envelope")
        (is (nil? (::anom/category recorded)) (pr-str recorded))
        (is (not= before after-first))
        (is (= failure (:intake-failure replay)))
        (is (nil? (::anom/category replay)) (pr-str replay))
        (is (= after-first after-replay)
            "exact failed-acceptance replay resolves before config and hydration and appends nothing")
        (is (empty? (ontology/get-attributed-model-outputs
                     ctx (:run-id evidence))))
        (is (empty? (:attributed-model-outputs projected-run)))
        (is (empty? (:candidate-axiom-inputs projected-run)))
        (is (empty? (:attributed-model-outputs projected-pass)))
        (is (empty? (:candidate-axiom-inputs projected-pass))))
      (finally
        (p2-call 'release-run! run)))))

(defn- terminal-failed-acceptance-controls-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)]
    (doseq [[label author-key seeded-author-id-fn]
            [["valid-envelope" :author identity]
             ["mismatched-seed" :malformed-envelope-author
              (fn [_] (random-uuid))]
             ["missing-seed" :malformed-envelope-author
              (constantly ::missing-seed)]]]
      (let [ontology-id (p2-call 'create-ontology!
                                 ctx (str "terminal-failed-" label))
            run (p2-call 'start-held-run! ctx ontology-id)]
        (try
          (is (true? (:linked? run)))
          (is (true? (:reached? run)))
          (let [evidence
                (execute-terminal-failed-acceptance-evidence!
                 ctx fixtures run author-key seeded-author-id-fn)
                before (producer-input-observation ctx evidence)
                rejected (reconcile! ctx evidence)
                after (producer-input-observation ctx evidence)]
            (assert-terminal-failed-acceptance-provenance! ctx evidence)
            (when (= label "valid-envelope")
              (is (map? (:candidate-axioms (:authored-values evidence)))
                  "bounded valid authored evidence cannot become a failure merely because acceptance failed"))
            (when (= label "mismatched-seed")
              (is (not= (:authored-id evidence)
                        (:seeded-author-id evidence))))
            (when (= label "missing-seed")
              (is (= ::missing-seed (:seeded-author-id evidence))))
            (is (= ::anom/conflict (::anom/category rejected))
                (str label ": " (pr-str rejected)))
            (is (every? empty?
                        ((juxt :failure-events :recovery-events
                               :trusted-output-events :failures :recoveries
                               :outputs)
                         before)))
            (is (every?
                 empty?
                 (mapcat (juxt :producer-input-intake-failures
                               :producer-input-intake-recoveries
                               :attributed-model-outputs
                               :candidate-axiom-inputs)
                         (cons (:run before) (:passes before)))))
            (is (byte-identical? before after)
                (str label
                     " terminal-failed acceptance conflict preserves every observation byte-for-byte")))
          (finally
            (p2-call 'release-run! run)))))))

(defn- foreign-parent-terminal-failed-acceptance-control-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology!
                             ctx "terminal-failed-foreign-parent")
        owning-run (p2-call 'start-held-run! ctx ontology-id)
        foreign-run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (every? true? [(:linked? owning-run) (:reached? owning-run)
                         (:linked? foreign-run) (:reached? foreign-run)]))
      (let [owning (ontology/get-evolver-run ctx (:run-id owning-run))
            foreign (ontology/get-evolver-run ctx (:run-id foreign-run))
            owning-pass
            (first (ontology/get-source-passes ctx (:run-id owning-run)))
            foreign-pass
            (first (ontology/get-source-passes ctx (:run-id foreign-run)))
            pass-id (:pass-id owning-pass)
            authored
            (p2-call 'execute-author!
                     ctx (:malformed-envelope-author fixtures)
                     pass-id (:execution-trace-id owning))
            authored-id (:trace-id authored)
            untrusted-revision-id (random-uuid)
            foreign-acceptance
            (p2-call 'execute-acceptance!
                     ctx (:rejected-acceptance fixtures) pass-id
                     authored-id untrusted-revision-id
                     (:execution-trace-id foreign))
            acceptance-id (:trace-id foreign-acceptance)
            completion (p2-call 'output-completion
                                ctx authored-id :candidate-axioms)
            write-event (p2-call 'output-write-event
                                 ctx authored-id completion :candidate-axioms)
            authored-values
            (orc/value-log-resolve-writes
             ctx (:tenant-id ctx) authored-id completion)
            acceptance-values
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) acceptance-id
             (orc/get-tick-blackboard ctx acceptance-id)
             [:source-pass-id :authored-execution-trace-id])
            evidence {:run-id (:run-id owning-run)
                      :pass-id pass-id
                      :root-id (:execution-trace-id owning)
                      :authored-id authored-id
                      :acceptance-id acceptance-id
                      :completion completion :write-event write-event
                      :authored-values authored-values}
            before (producer-input-observation ctx evidence)
            rejected (reconcile! ctx evidence)
            after (producer-input-observation ctx evidence)]
        (is (not= (:run-id owning) (:run-id foreign)))
        (is (= (:run-id owning) (:run-id owning-pass)))
        (is (= (:run-id foreign) (:run-id foreign-pass)))
        (is (not= (:pass-id owning-pass) (:pass-id foreign-pass)))
        (is (= {:status :completed :root-status :success
                :parent-tick-id (:execution-trace-id owning)}
               (select-keys (orc/get-tick ctx authored-id)
                            [:status :root-status :parent-tick-id])))
        (is (= :success (:status completion)))
        (is (vector? (:candidate-axioms authored-values)))
        (is (= :failure (:status foreign-acceptance)))
        (is (= {:status :completed :root-status :failure
                :parent-tick-id (:execution-trace-id foreign)}
               (select-keys (orc/get-tick ctx acceptance-id)
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id pass-id
                :authored-execution-trace-id authored-id}
               acceptance-values)
            "the failed acceptance carries exact owning seeds despite its foreign durable parent")
        (is (nil? (ontology/get-model-spec-revision
                   ctx untrusted-revision-id)))
        (is (= ::anom/conflict (::anom/category rejected))
            (pr-str rejected))
        (is (every? empty?
                    ((juxt :failure-events :recovery-events
                           :trusted-output-events :failures :recoveries
                           :outputs)
                     before)))
        (is (every?
             empty?
             (mapcat (juxt :producer-input-intake-failures
                           :producer-input-intake-recoveries
                           :attributed-model-outputs
                           :candidate-axiom-inputs)
                     (cons (:run before) (:passes before)))))
        (is (= {:accepted-model-output-readable? false}
               (:readback before)))
        (is (byte-identical? before after)
            "foreign-parent failed acceptance conflict preserves all events/facts/queries/navigation byte-for-byte"))
      (finally
        (p2-call 'release-run! owning-run)
        (p2-call 'release-run! foreign-run)))))

(defn- cross-pass-terminal-failed-acceptance-control-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ordered-sources [(p2-value 'source) (p2-value 'foreign-source)]
        ontology-id (p2-call 'create-ontology!
                             ctx "terminal-failed-cross-pass")
        run (p2-call 'start-held-run! ctx ontology-id ordered-sources)]
    (try
      (is (true? (:linked? run)))
      (is (true? (:reached? run)))
      (let [run-id (:run-id run)
            projected-run (ontology/get-evolver-run ctx run-id)
            root-id (:execution-trace-id projected-run)
            [pass-a pass-b :as passes]
            (ontology/get-source-passes ctx run-id)
            authored
            (p2-call 'execute-author!
                     ctx (:malformed-envelope-author fixtures)
                     (:pass-id pass-b) root-id)
            authored-id (:trace-id authored)
            untrusted-revision-id (random-uuid)
            acceptance
            (p2-call 'execute-acceptance!
                     ctx (:rejected-acceptance fixtures) (:pass-id pass-a)
                     authored-id untrusted-revision-id root-id)
            acceptance-id (:trace-id acceptance)
            completion (p2-call 'output-completion
                                ctx authored-id :candidate-axioms)
            write-event (p2-call 'output-write-event
                                 ctx authored-id completion :candidate-axioms)
            authored-values
            (orc/value-log-resolve-writes
             ctx (:tenant-id ctx) authored-id completion)
            acceptance-values
            (orc/value-log-resolve-values
             ctx (:tenant-id ctx) acceptance-id
             (orc/get-tick-blackboard ctx acceptance-id)
             [:source-pass-id :authored-execution-trace-id])
            evidence {:run-id run-id :pass-id (:pass-id pass-a)
                      :root-id root-id :authored-id authored-id
                      :acceptance-id acceptance-id
                      :completion completion :write-event write-event
                      :authored-values authored-values}
            before (producer-input-observation ctx evidence)
            rejected (reconcile! ctx evidence)
            after (producer-input-observation ctx evidence)]
        (is (= 2 (count passes)))
        (is (= ordered-sources (mapv :source passes))
            "the public Source-pass query preserves requested A-then-B order")
        (is (= [run-id run-id] (mapv :run-id passes)))
        (is (= 2 (count (set (map :pass-id passes)))))
        (is (= {:status :completed :root-status :success
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx authored-id)
                            [:status :root-status :parent-tick-id])))
        (is (= :success (:status completion)))
        (is (= (:pass-id pass-b)
               (:source-pass-id authored-values))
            "the malformed author durably belongs to pass B")
        (is (vector? (:candidate-axioms authored-values)))
        (is (= :failure (:status acceptance)))
        (is (= {:status :completed :root-status :failure
                :parent-tick-id root-id}
               (select-keys (orc/get-tick ctx acceptance-id)
                            [:status :root-status :parent-tick-id])))
        (is (= {:source-pass-id (:pass-id pass-a)
                :authored-execution-trace-id authored-id}
               acceptance-values)
            "the failed sibling carries exact pass-A and author seeds")
        (is (nil? (ontology/get-model-spec-revision
                   ctx untrusted-revision-id)))
        (is (= ::anom/conflict (::anom/category rejected))
            (pr-str rejected))
        (doseq [observation [before after]]
          (is (every? empty?
                      ((juxt :failure-events :recovery-events
                             :trusted-output-events :failures :recoveries
                             :outputs)
                       observation)))
          (is (= ordered-sources
                 (mapv :source (:passes observation))))
          (is (every?
               empty?
               (mapcat (juxt :producer-input-intake-failures
                             :producer-input-intake-recoveries
                             :attributed-model-outputs
                             :candidate-axiom-inputs)
                       (cons (:run observation)
                             (:passes observation)))))
          (is (= {:accepted-model-output-readable? false}
                 (:readback observation))))
        (is (byte-identical? before after)
            "same-root cross-pass conflict preserves all events/facts/queries/navigation byte-for-byte"))
      (finally
        (p2-call 'release-run! run)))))

(defn- permanent-failure-and-recovery-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology! ctx "ev9p3-failure-recovery")
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (is (true? (:linked? run)))
      (is (true? (:reached? run)))
      (let [failed (execute-model-evidence!
                    ctx fixtures run :malformed-envelope-author)
            before (all-events ctx)
            recorded (reconcile! ctx failed)
            failure (assert-one-failure!
                     ctx failed :invalid-output-envelope)
            _ (assert-tenant-isolated-failure-read!
               ctx (:run-id failed) failure)
            after-first (all-events ctx)
            replay-under-invalid-config
            (reconcile! (assoc ctx :ontology/producer-input-evidence-limits
                               {:max-occurrence-bytes 0
                                :max-intake-bytes -1})
                        failed)
            after-replay (all-events ctx)
            changed (reconcile! ctx (assoc failed :authored-id (random-uuid)))
            after-changed (all-events ctx)
            failed-readback
            (ontology/attributed-model-reconcile-readback-node
             ctx {:source-pass-id (:pass-id failed)
                  :authored-execution-trace-id (:authored-id failed)
                  :acceptance-execution-trace-id (:acceptance-id failed)})
            valid-a (execute-model-evidence! ctx fixtures run :author)
            valid-b (execute-model-evidence! ctx fixtures run :author)
            ready (CountDownLatch. 2)
            go (CountDownLatch. 1)
            compete (fn [evidence]
                      (future
                        (.countDown ready)
                        (.await go 10 TimeUnit/SECONDS)
                        (reconcile! ctx evidence)))
            recovery-a (compete valid-a)
            recovery-b (compete valid-b)
            ready? (.await ready 5 TimeUnit/SECONDS)
            _ (.countDown go)
            recovery-results [(deref recovery-a 10000 ::recovery-timeout)
                              (deref recovery-b 10000 ::recovery-timeout)]
            rows-after (read-failures ctx (:run-id failed))
            recovered-failure (first rows-after)
            recovery (first (:recoveries recovered-failure))
            valid (if (= (:acceptance-id valid-a)
                         (:recovery-execution recovery))
                    valid-a valid-b)
            expected-failure-id
            (oracle-stable-failure-id failed :model-output)
            expected-recovery-id
            (oracle-stable-recovery-id expected-failure-id
                                       (:acceptance-id valid))
            recovered-readback
            (ontology/attributed-model-reconcile-readback-node
             ctx {:source-pass-id (:pass-id valid)
                  :authored-execution-trace-id (:authored-id valid)
                  :acceptance-execution-trace-id (:acceptance-id valid)})
            after-recovery (all-events ctx)
            recovery-event-row
            (first (filter #(= recovery-event (:event/type %))
                           after-recovery))]
        (is (nil? (::anom/category recorded)) (pr-str recorded))
        (is (not= before after-first))
        (is (nil? (::anom/category replay-under-invalid-config))
            "exact failure replay resolves before current config and hydration")
        (is (= after-first after-replay)
            "exact failure replay appends no second failure")
        (is (= ::anom/conflict (::anom/category changed)))
        (is (= after-replay after-changed)
            "changed replay conflicts before mutation")
        (is (= {:accepted-model-output-readable? false} failed-readback)
            "the existing Model→Extract fence cannot release Extract for an unrecovered failure")
        (is ready?)
        (is (= 1 (count (remove #(contains? % ::anom/category)
                                recovery-results)))
            (pr-str recovery-results))
        (is (= 1 (count (filter #(= ::anom/conflict (::anom/category %))
                                recovery-results)))
            "racing valid Executions converge on the first accepted recovery")
        (is (= {:accepted-model-output-readable? true} recovered-readback)
            "a distinct valid Execution recovers intake and reopens the existing Extract fence")
        (is (= 1 (count rows-after)))
        (is (= recovery-fields (set (keys recovery))))
        (is (= expected-recovery-id (:recovery-id recovery))
            "recovery identity is independently derived from failure/new-Execution coordinate")
        (is (= {:failure expected-failure-id
                :run (:run-id valid)
                :pass (:pass-id valid)
                :recovery-execution (:acceptance-id valid)}
               (select-keys recovery
                            [:failure :run :pass :recovery-execution])))
        (is (not= (:execution-trace failure) (:recovery-execution recovery)))
        (is (iso-instant? (:recovered-at recovery)))
        (is (= [failure-event recovery-event]
               (mapv :event/type
                     (domain-events-for ctx (:run-id failed)
                                        #{failure-event recovery-event}))))
        (is (every? #(contains? (:event/tags recovery-event-row) %)
                    [[:evolution-run (:run-id valid)]
                     [:source-pass (:pass-id valid)]
                     [:tick (:acceptance-id valid)]
                     [:producer-input-intake-failure
                      expected-failure-id]
                     [:producer-input-intake-recovery
                      expected-recovery-id]])
            "recovery tags retain the failure and distinct verified Execution")
        (is (= 1 (count (ontology/get-attributed-model-outputs
                         ctx (:run-id failed))))
            "recovery and accepted intake land atomically")
        (is (= [expected-recovery-id]
               (:producer-input-intake-recoveries
                (ontology/get-evolver-run ctx (:run-id failed)))
               (:producer-input-intake-recoveries
                (first (ontology/get-source-passes ctx (:run-id failed))))))
        (is (= failure
               (-> recovered-failure (assoc :recoveries [])))
            "recovery never rewrites the immutable failure")
        (is (> (count after-recovery) (count after-replay))))
      (finally
        (p2-call 'release-run! run)))))

(defn- bounded-failure-case!
  ([ctx author-key expected-reason]
   (bounded-failure-case! ctx author-key expected-reason
                          default-evidence-limits))
  ([ctx author-key expected-reason effective-limits]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology! ctx (name expected-reason))
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (let [evidence (execute-model-evidence! ctx fixtures run author-key)
            before-output-count
            (count (ontology/get-attributed-model-outputs ctx (:run-id evidence)))
            result (reconcile!
                    (assoc ctx :ontology/producer-input-evidence-limits
                           effective-limits)
                    evidence)
            failure (assert-one-failure! ctx evidence expected-reason
                                         effective-limits)]
        (is (nil? (::anom/category result)) (pr-str result))
        (is (= 0 before-output-count
               (count (ontology/get-attributed-model-outputs
                       ctx (:run-id evidence)))))
        (is (empty? (:candidate-axiom-inputs
                     (ontology/get-evolver-run ctx (:run-id evidence))))
            "the whole intake fails without partial occurrences")
        failure)
      (finally
        (p2-call 'release-run! run))))))

(defn- invalid-config-case! [ctx limits]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology! ctx "invalid-config")
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (let [evidence (execute-model-evidence! ctx fixtures run :author)
            before (all-events ctx)
            result (reconcile!
                    (assoc ctx :ontology/producer-input-evidence-limits limits)
                    evidence)]
        (is (= ::anom/incorrect (::anom/category result)))
        (is (= before (all-events ctx)))
        (is (empty? (read-failures ctx (:run-id evidence))))
        (is (empty? (ontology/get-attributed-model-outputs
                     ctx (:run-id evidence)))))
      (finally
        (p2-call 'release-run! run)))))

(defn- transient-file-unavailability-case! []
  (let [storage-root
        (Files/createTempDirectory
         "EV9P3-PROTECTED-TRANSIENT-"
         (make-array java.nio.file.attribute.FileAttribute 0))
        store (file-store/start {:type :local
                                 :storage-dir-path (str storage-root)})]
    (try
      (h/with-async-test-context
        [ctx {:context
              {:orc/value-storage {:type :file-store
                                   :file-store store
                                   :prefix "ev9p3-transient"}
               :orc/file-store store}}]
        ;; This accepted EV-9P2 fixture physically withholds the exact value
        ;; object, proves unavailable/no mutation, restores it, and retries.
        ;; EV-9P3 additionally proves the new failure projection stays empty.
        (p2-call 'transient-first-intake-file-case!
                 ctx store storage-root)
        (is (empty? (filter #(contains? % :intake-failure-id)
                            (all-events ctx))))
        (is (empty? (filter #(contains? % :recovery-id)
                            (all-events ctx)))))
      (finally
        (file-store/stop store)))))

(defn- corrupt-file-evidence-case! []
  (let [storage-root
        (Files/createTempDirectory
         "EV9P3-PROTECTED-CORRUPT-"
         (make-array java.nio.file.attribute.FileAttribute 0))
        store (file-store/start {:type :local
                                 :storage-dir-path (str storage-root)})]
    (try
      (h/with-async-test-context
        [ctx {:context
              {:orc/value-storage {:type :file-store
                                   :file-store store
                                   :prefix "ev9p3-corrupt"}
               :orc/file-store store}}]
        (let [fixtures (p2-call 'publish-fixtures! ctx)
              ontology-id (p2-call 'create-ontology! ctx "corrupt")
              run (p2-call 'start-held-run! ctx ontology-id)]
          (try
            (let [evidence (execute-model-evidence! ctx fixtures run :author)
                  completion (p2-call 'output-completion
                                      ctx (:authored-id evidence)
                                      :candidate-axioms)
                  write-event (p2-call 'output-write-event
                                       ctx (:authored-id evidence) completion
                                       :candidate-axioms)
                  ^Path path (p2-call 'physical-path store write-event)
                  original (Files/readAllBytes path)]
              (Files/write path (byte-array [(byte 1) (byte 2) (byte 3)])
                           (into-array StandardOpenOption
                                       [StandardOpenOption/TRUNCATE_EXISTING
                                        StandardOpenOption/WRITE]))
              (let [result (reconcile! ctx evidence)
                    failure (assert-one-failure!
                             ctx evidence :immutable-evidence-corrupt)]
                (is (nil? (::anom/category result)) (pr-str result))
                (is (empty? (ontology/get-attributed-model-outputs
                             ctx (:run-id evidence))))
                (is (empty? (:recoveries failure))))
              ;; Keep the fixture recoverable and leave physical evidence for
              ;; inspection; restoration is not part of the command outcome.
              (Files/write path original
                           (into-array StandardOpenOption
                                       [StandardOpenOption/TRUNCATE_EXISTING
                                        StandardOpenOption/WRITE])))
            (finally
              (p2-call 'release-run! run)))))
      (finally
        (file-store/stop store)))))

(defn- extraction-failure-and-recovery-case! []
  (let [storage-root
        (Files/createTempDirectory
         "EV9P3-PROTECTED-EXTRACTION-CORRUPT-"
         (make-array java.nio.file.attribute.FileAttribute 0))
        store (file-store/start {:type :local
                                 :storage-dir-path (str storage-root)})]
    (try
      (h/with-async-test-context
        [ctx {:context
              {:orc/value-storage {:type :file-store
                                   :file-store store
                                   :prefix "ev9p3-extraction-corrupt"}
               :orc/file-store store}}]
        ;; Own first delivery synchronously so corruption lands between the
        ;; immutable child write and the public reconciliation command.
        (when-let [processor
                   (get-in ctx [:processors
                                :ontology/reconcile-terminal-container-child])]
          (tp/stop processor))
        (let [{:keys [child-id]} (p1-call 'publish-fixtures! ctx)
              ontology-id (p1-call 'create-ontology! ctx)
              run (p1-call 'start-held-run! ctx ontology-id)]
          (try
            (let [run-id (:run-id run)
                  projected-run (ontology/get-evolver-run ctx run-id)
                  pass (first (ontology/get-source-passes ctx run-id))
                  pass-id (:pass-id pass)
                  selection
                  (ontology/record-container-selection!
                   ctx {:command/id (random-uuid)
                        :pass-id pass-id
                        :selected-containers [(p1-value 'selected-container)]})
                  first-child
                  (orc/execute ctx child-id
                               {:source-pass-id pass-id
                                :container-key "people"}
                               :parent-tick-id
                               (:execution-trace-id projected-run))
                  first-id (:trace-id first-child)
                  completion (p1-call 'output-owning-completion ctx first-id)
                  write-event (p1-call 'completion-write-event
                                       ctx first-id completion
                                       :relationship-drafts)
                  expected-attempt-id
                  (oracle-stable-attempt-id pass-id "people" first-id)
                  expected-container-id
                  (oracle-stable-container-id pass-id "people")
                  expected-failure-id
                  (oracle-stable-failure-id
                   {:run-id run-id :pass-id pass-id
                    :acceptance-id first-id}
                   :extraction-output)
                  expected-digest
                  (oracle-extraction-failure-digest
                   {:ontology-id ontology-id
                    :run-id run-id
                    :pass-id pass-id
                    :attempt-id expected-attempt-id
                    :container-key "people"
                    :execution-trace first-id
                    :completion completion
                    :write-event write-event}
                   :immutable-evidence-corrupt default-evidence-limits)
                  descriptor (:value-reference write-event)
                  ^Path path
                  (Paths/get
                   (str (:file-path
                         (file-store/locate-file
                          store {:file-id (:file-id descriptor)})))
                   (make-array String 0))
                  original (Files/readAllBytes path)]
              (is (nil? (::anom/category selection)) (pr-str selection))
              (Files/write path (byte-array [(byte 9) (byte 8) (byte 7)])
                           (into-array StandardOpenOption
                                       [StandardOpenOption/TRUNCATE_EXISTING
                                        StandardOpenOption/WRITE]))
              (let [failed
                    (ontology/reconcile-container-extraction-attempt!
                     ctx {:command/id (random-uuid)
                          :pass-id pass-id
                          :container-key "people"
                          :execution-trace-id first-id})
                    failure (first (read-failures ctx run-id))]
                (is (nil? (::anom/category failed)) (pr-str failed))
                (is (= {:intake-failure-id expected-failure-id
                        :run run-id :pass pass-id
                        :intake-kind :extraction-output
                        :execution-trace first-id
                        :reason :immutable-evidence-corrupt
                        :evidence-digest expected-digest
                        :recoveries []}
                       (select-keys failure
                                    [:intake-failure-id :run :pass
                                     :intake-kind :execution-trace :reason
                                     :evidence-digest :recoveries])))
                (let [failure-event-row
                      (first (domain-events-for
                              ctx run-id #{failure-event}))]
                  (is (= failure-event (:event/type failure-event-row)))
                  (is (every?
                       #(contains? (:event/tags failure-event-row) %)
                       [[:ontology ontology-id]
                        [:evolution-run run-id]
                        [:source-pass pass-id]
                        [:container-extraction-attempt expected-attempt-id]
                        [:producer-input-container expected-container-id]
                        [:tick first-id]
                        [:producer-input-intake-failure
                         expected-failure-id]])))
                (let [run-after-failure (ontology/get-evolver-run ctx run-id)
                      pass-after-failure
                      (first (ontology/get-source-passes ctx run-id))]
                  (is (= [expected-failure-id]
                         (:producer-input-intake-failures run-after-failure)
                         (:producer-input-intake-failures pass-after-failure)))
                  (is (= []
                         (:producer-input-intake-recoveries run-after-failure)
                         (:producer-input-intake-recoveries pass-after-failure))))
                (is (empty? (ontology/get-attributed-relationship-drafts
                             ctx run-id)))
                (Files/write path original
                             (into-array StandardOpenOption
                                         [StandardOpenOption/TRUNCATE_EXISTING
                                          StandardOpenOption/WRITE]))
                (let [recovery-child
                      (orc/execute ctx child-id
                                   {:source-pass-id pass-id
                                    :container-key "people"}
                                   :parent-tick-id
                                   (:execution-trace-id projected-run))
                      recovery-id (:trace-id recovery-child)
                      recovered
                      (ontology/reconcile-container-extraction-attempt!
                       ctx {:command/id (random-uuid)
                            :pass-id pass-id
                            :container-key "people"
                            :execution-trace-id recovery-id})
                      recovered-failure
                      (first (read-failures ctx run-id))
                      expected-recovery-attempt-id
                      (oracle-stable-attempt-id pass-id "people" recovery-id)
                      expected-recovery-id
                      (oracle-stable-recovery-id expected-failure-id
                                                 recovery-id)
                      failure-and-recovery-events
                      (domain-events-for ctx run-id
                                         #{failure-event recovery-event})
                      recovery-event-row (second failure-and-recovery-events)
                      run-after-recovery (ontology/get-evolver-run ctx run-id)
                      pass-after-recovery
                      (first (ontology/get-source-passes ctx run-id))]
                  (is (nil? (::anom/category recovered)) (pr-str recovered))
                  (is (= [failure-event recovery-event]
                         (mapv :event/type failure-and-recovery-events))
                      "extraction failure precedes its immutable recovery exactly once")
                  (is (= expected-failure-id
                         (:intake-failure-id recovered-failure)))
                  (is (= {:recovery-id expected-recovery-id
                          :failure expected-failure-id
                          :run run-id
                          :pass pass-id
                          :recovery-execution recovery-id}
                         (select-keys (-> recovered-failure :recoveries first)
                                      [:recovery-id :failure :run :pass
                                       :recovery-execution])))
                  (is (every?
                       #(contains? (:event/tags recovery-event-row) %)
                       [[:ontology ontology-id]
                        [:evolution-run run-id]
                        [:source-pass pass-id]
                        [:container-extraction-attempt
                         expected-recovery-attempt-id]
                        [:producer-input-container expected-container-id]
                        [:tick recovery-id]
                        [:producer-input-intake-failure expected-failure-id]
                        [:producer-input-intake-recovery
                         expected-recovery-id]]))
                  (is (= [expected-failure-id]
                         (:producer-input-intake-failures run-after-recovery)
                         (:producer-input-intake-failures pass-after-recovery)))
                  (is (= [expected-recovery-id]
                         (:producer-input-intake-recoveries run-after-recovery)
                         (:producer-input-intake-recoveries pass-after-recovery)))
                  (is (= 3 (count
                            (ontology/get-attributed-relationship-drafts
                             ctx run-id)))))))
            (finally
              (p1-call 'release-held-run! run)))))
      (finally
        (file-store/stop store)))))

(defn- source-pass-and-causal-ordering-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        ontology-id (p2-call 'create-ontology! ctx "public-failure-order")
        source-a (p2-value 'source)
        source-b (p2-value 'foreign-source)
        run (p2-call 'start-held-run! ctx ontology-id [source-a source-b])]
    (try
      (is (true? (:linked? run)))
      (is (true? (:reached? run)))
      (let [run-id (:run-id run)
            [pass-a pass-b :as passes]
            (ontology/get-source-passes ctx run-id)
            ;; Create A1 then A2 causally on the first requested Source pass,
            ;; followed by B1 on the second pass. Delivery below is the exact
            ;; reverse, so query order cannot be append/timestamp order.
            a1 (execute-model-evidence! ctx fixtures run pass-a source-a
                                        :malformed-envelope-author)
            a2 (execute-model-evidence! ctx fixtures run pass-a source-a
                                        :malformed-envelope-author)
            b1 (execute-model-evidence! ctx fixtures run pass-b source-b
                                        :malformed-envelope-author)
            expected-a1 (oracle-stable-failure-id a1 :model-output)
            expected-a2 (oracle-stable-failure-id a2 :model-output)
            expected-b1 (oracle-stable-failure-id b1 :model-output)
            _ (is (= 2 (count passes)))
            delivered-b1 (reconcile! ctx b1)
            delivered-a2 (reconcile! ctx a2)
            delivered-a1 (reconcile! ctx a1)
            failure-event-order
            (mapv :intake-failure-id
                  (domain-events-for ctx run-id #{failure-event}))
            rows-before-recovery (read-failures ctx run-id)
            valid-a (execute-model-evidence! ctx fixtures run pass-a source-a
                                             :author)
            recovered-a (reconcile! ctx valid-a)
            rows (read-failures ctx run-id)
            [row-a1 row-a2 row-b1] rows
            expected-recovery-a1
            (oracle-stable-recovery-id expected-a1
                                       (:acceptance-id valid-a))
            expected-recovery-a2
            (oracle-stable-recovery-id expected-a2
                                       (:acceptance-id valid-a))
            projected-run (ontology/get-evolver-run ctx run-id)
            [projected-pass-a projected-pass-b]
            (ontology/get-source-passes ctx run-id)]
        (is (every? #(nil? (::anom/category %))
                    [delivered-b1 delivered-a2 delivered-a1 recovered-a])
            (pr-str [delivered-b1 delivered-a2 delivered-a1 recovered-a]))
        (is (= [expected-b1 expected-a2 expected-a1]
               failure-event-order)
            "the durable append order is deliberately reverse Source/causal order")
        (is (= [expected-a1 expected-a2 expected-b1]
               (mapv :intake-failure-id rows-before-recovery)
               (mapv :intake-failure-id rows))
            "public read orders by Source request then child causal intake, not delivery")
        (is (= [(:pass-id pass-a) (:pass-id pass-a) (:pass-id pass-b)]
               (mapv :pass rows)))
        (is (= [{:recovery-id expected-recovery-a1
                 :failure expected-a1
                 :run run-id
                 :pass (:pass-id pass-a)
                 :recovery-execution (:acceptance-id valid-a)}]
               (mapv #(select-keys %
                                   [:recovery-id :failure :run :pass
                                    :recovery-execution])
                     (:recoveries row-a1))))
        (is (= [{:recovery-id expected-recovery-a2
                 :failure expected-a2
                 :run run-id
                 :pass (:pass-id pass-a)
                 :recovery-execution (:acceptance-id valid-a)}]
               (mapv #(select-keys %
                                   [:recovery-id :failure :run :pass
                                    :recovery-execution])
                     (:recoveries row-a2))))
        (is (empty? (:recoveries row-b1)))
        (is (every? #(= (:intake-failure-id %)
                        (-> % :recoveries first :failure))
                    [row-a1 row-a2])
            "each nested recovery remains under its exact owning failure")
        (is (= [expected-a1 expected-a2 expected-b1]
               (:producer-input-intake-failures projected-run)))
        (is (= [expected-recovery-a1 expected-recovery-a2]
               (:producer-input-intake-recoveries projected-run)))
        (is (= [expected-a1 expected-a2]
               (:producer-input-intake-failures projected-pass-a)))
        (is (= [expected-recovery-a1 expected-recovery-a2]
               (:producer-input-intake-recoveries projected-pass-a)))
        (is (= [expected-b1]
               (:producer-input-intake-failures projected-pass-b)))
        (is (= [] (:producer-input-intake-recoveries projected-pass-b)))
        (is (every? #(= (:pass-id pass-a) (:pass %))
                    [row-a1 row-a2]))
        (is (= (:pass-id pass-b) (:pass row-b1))))
      (finally
        (p2-call 'release-run! run)))))

(defn- child-start-events [ctx parent-trace-id sheet-id]
  (filterv #(and (= :sheet/tree-tick-started (:event/type %))
                 (= parent-trace-id (:parent-tick-id %))
                 (= sheet-id (:sheet-id %)))
           (all-events ctx)))

(defn- event-index [events target]
  (first (keep-indexed #(when (= %2 target) %1) events)))

(defn- publish-attributed-builder!
  [ctx fixtures author-id extract-id malformed?]
  (let [workflow
        (ontology/attributed-model-extraction-workflow
         {:name (str "ontology-evolution/ev9p3-public-builder@v1/"
                     (random-uuid))
          :blackboard-schema
          {:ontology-id :uuid
           :source schemas/registered-source
           :reasoning :string
           :model-spec model/model-spec-contract-schema
           :candidate-axioms
           (if malformed?
             (get-in model/candidate-axioms-schema [2 2])
             model/candidate-axioms-schema)
           :model-spec-revision-id :uuid
           :carry-forward-reconciled? :boolean
           :carry-forward-status :keyword
           :concept-drafts extract/concept-drafts-schema
           :relationship-drafts extract/relationship-drafts-schema}
          :model-author
          {:target-sheet-id author-id
           :reads [:source-pass-id]
           :writes [:reasoning :model-spec :candidate-axioms]}
          :model-acceptance
          {:target-sheet-id (:recording-acceptance fixtures)
           :reads [:source-pass-id :authored-execution-trace-id
                   :ontology-id :source :model-spec]
           :writes [:model-spec-revision-id :model-spec
                    :carry-forward-reconciled? :carry-forward-status]}
          :extract
          {:target-sheet-id extract-id
           :reads [:source-pass-id]
           :writes [:concept-drafts :relationship-drafts]}
          :readback-timeout-ms 5000})
        workflow-id (orc/build-workflow! ctx workflow)]
    (h/run-and-apply!
     ctx (h/make-publish-version-command
          workflow-id :description "EV-9P3 public failure/recovery Extract fence"))
    workflow-id))

(defn- public-builder-extract-fence-case! [ctx]
  (let [fixtures (p2-call 'publish-fixtures! ctx)
        extract-id (:held-failed-extract fixtures)
        malformed-builder
        (publish-attributed-builder!
         ctx fixtures (:malformed-envelope-author fixtures) extract-id true)
        recovery-builder
        (publish-attributed-builder!
         ctx fixtures (:author fixtures) extract-id false)
        ontology-id (p2-call 'create-ontology! ctx "public-builder-fence")
        run (p2-call 'start-held-run! ctx ontology-id)]
    (try
      (let [run-id (:run-id run)
            pass (first (ontology/get-source-passes ctx run-id))
            pass-id (:pass-id pass)
            root-id (:execution-trace-id (ontology/get-evolver-run ctx run-id))
            inputs {:source-pass-id pass-id
                    :ontology-id ontology-id
                    :source (p2-value 'source)}
            malformed-result
            (orc/execute ctx malformed-builder inputs
                         :parent-tick-id root-id)
            malformed-builder-id (:trace-id malformed-result)
            failure-rows (read-failures ctx run-id)
            outputs-before (ontology/get-attributed-model-outputs ctx run-id)
            extract-before
            (child-start-events ctx malformed-builder-id extract-id)
            reached (CountDownLatch. 1)
            release (CountDownLatch. 1)
            extract-gates (p2-value 'extract-gates)
            _ (swap! extract-gates assoc pass-id
                     {:reached reached :release release})
            recovery-future
            (future
              (orc/execute ctx recovery-builder inputs
                           :parent-tick-id root-id))
            recovery-builder-started?
            (h/settle-until!
             #(= 1 (count (child-start-events ctx root-id recovery-builder)))
             :timeout-ms 5000)
            recovery-builder-id
            (:tick-id (first (child-start-events ctx root-id recovery-builder)))
            extract-reached? (.await reached 10 TimeUnit/SECONDS)
            events-at-extract (all-events ctx)
            extract-starts
            (child-start-events ctx recovery-builder-id extract-id)
            extract-start (first extract-starts)
            output (first (ontology/get-attributed-model-outputs ctx run-id))
            recovered-failure (first (read-failures ctx run-id))
            recovery (first (:recoveries recovered-failure))
            recovery-event-row
            (first (filter #(= recovery-event (:event/type %))
                           events-at-extract))
            output-event-row
            (first (filter #(and (= :ontology/attributed-model-output-recorded
                                    (:event/type %))
                                 (= run-id (:run-id %)))
                           events-at-extract))]
        (try
        (is (= :failure (:status malformed-result)) (pr-str malformed-result))
        (is (= 1 (count failure-rows)))
        (is (empty? (:recoveries (first failure-rows))))
        (is (empty? outputs-before))
        (is (empty? extract-before)
            "the actual configured Extract target has zero durable starts while failure is unrecovered")
        (is recovery-builder-started?)
        (is extract-reached?
            "the real configured Extract target reaches its latch only after recovery/readback")
        (is (= 1 (count extract-starts))
            "the configured real Extract child starts exactly once")
        (is (some? output))
        (is (= 1 (count (:recoveries recovered-failure))))
        (is (= (:acceptance-trace output)
               (:recovery-execution recovery)))
        (is (every? some?
                    [(event-index events-at-extract recovery-event-row)
                     (event-index events-at-extract output-event-row)
                     (event-index events-at-extract extract-start)]))
        (is (< (event-index events-at-extract recovery-event-row)
               (event-index events-at-extract extract-start)))
        (is (< (event-index events-at-extract output-event-row)
               (event-index events-at-extract extract-start)))
        (is (= [(:model-output-id output)]
               (:attributed-model-outputs
                (ontology/get-evolver-run ctx run-id))))
        (.countDown release)
        (let [recovery-result
              (deref recovery-future 10000 ::builder-timeout)]
          (is (not= ::builder-timeout recovery-result))
          ;; The held target deliberately fails after release; the fence proof
          ;; is its one durable start, not parent success.
          (is (= :failure (:status recovery-result))
              (pr-str recovery-result)))
        (is (= 1 (count
                  (child-start-events ctx recovery-builder-id extract-id))))
        (finally
          (.countDown release)
          (swap! extract-gates dissoc pass-id))))
      (finally
        (p2-call 'release-run! run)))))

(deftest producer-input-failure-and-recovery-are-immutable-public-evidence
  (is (= 28 (count ev9p3-obligations)
         (count (distinct ev9p3-obligations))))
  (is (= default-evidence-limits
         {:max-occurrence-bytes 262144 :max-intake-bytes 4194304}))
  (testing "malformed permanent evidence records one failure; exact replay is inert; a new valid Execution recovers"
    (h/with-async-test-context [ctx]
      (permanent-failure-and-recovery-case! ctx)))
  (testing "a terminal owning run rejects the first permanently-invalid intake before trusting failure or output facts"
    (h/with-async-test-context [ctx]
      (terminal-run-first-failure-reconciliation-case! ctx)))
  (testing "a malformed terminal Model author from a foreign run cannot become the owning pass's trusted failure"
    (h/with-async-test-context [ctx]
      (foreign-model-author-first-failure-reconciliation-case! ctx)))
  (testing "a terminal acceptance under a foreign root cannot trust an otherwise-owned malformed Model intake"
    (h/with-async-test-context [ctx]
      (foreign-model-acceptance-first-failure-reconciliation-case! ctx)))
  (testing "a correctly parented but still-running acceptance cannot trust malformed Model intake evidence"
    (h/with-async-test-context [ctx]
      (running-model-acceptance-first-failure-reconciliation-case! ctx)))
  (testing "an already accepted output blocks a distinct malformed intake without recording a failure"
    (h/with-async-test-context [ctx]
      (accepted-output-precedes-failure-reconciliation-case! ctx)))
  (testing "a correctly linked terminal-failed acceptance records malformed authored evidence without trusting a revision"
    (h/with-async-test-context [ctx]
      (terminal-failed-acceptance-failure-case! ctx)))
  (testing "terminal-failed acceptance controls reject valid envelopes and mismatched seeded provenance"
    (h/with-async-test-context [ctx]
      (terminal-failed-acceptance-controls-case! ctx)))
  (testing "a terminal-failed acceptance with exact owning seeds but a foreign parent remains untrusted"
    (h/with-async-test-context [ctx]
      (foreign-parent-terminal-failed-acceptance-control-case! ctx)))
  (testing "same-root terminal-failed siblings cannot cross Source-pass ownership"
    (h/with-async-test-context [ctx]
      (cross-pass-terminal-failed-acceptance-control-case! ctx)))
  (testing "the default per-occurrence bound records one atomic occurrence-too-large failure"
    (h/with-async-test-context [ctx]
      (bounded-failure-case! ctx :oversized-occurrence-author
                             :occurrence-too-large)))
  (testing "the default whole-intake bound records one atomic intake-too-large failure"
    (h/with-async-test-context [ctx]
      (bounded-failure-case! ctx :oversized-intake-author :intake-too-large)))
  (testing "a positive injected bound is part of the immutable failure digest"
    (h/with-async-test-context [ctx]
      (bounded-failure-case! ctx :author :occurrence-too-large
                             {:max-occurrence-bytes 1
                              :max-intake-bytes 1})))
  (testing "configured evidence limits are positive integers with intake not smaller than occurrence"
    (doseq [limits [{:max-occurrence-bytes 0 :max-intake-bytes 1}
                    {:max-occurrence-bytes 1 :max-intake-bytes 0}
                    {:max-occurrence-bytes 2 :max-intake-bytes 1}
                    {:max-occurrence-bytes 1.5 :max-intake-bytes 2}
                    {:max-occurrence-bytes 1 :max-intake-bytes "2"}]]
      (h/with-async-test-context [ctx]
        (invalid-config-case! ctx limits))))
  (testing "transient file-store unavailability records neither failure nor partial intake and remains retryable"
    (transient-file-unavailability-case!))
  (testing "permanent corruption of the immutable value object records one durable failure"
    (corrupt-file-evidence-case!))
  (testing "the existing Relationship reconciliation command owns extraction failure and new-Execution recovery"
    (extraction-failure-and-recovery-case!))
  (testing "failure readback follows Source-pass request order and within-pass causal intake order"
    (h/with-async-test-context [ctx]
      (source-pass-and-causal-ordering-case! ctx)))
  (testing "the public attributed Model→Extract builder starts the real Extract child only after recovery and readback"
    (h/with-async-test-context [ctx]
      (public-builder-extract-fence-case! ctx)))
  (testing "the raw projection is tenant-scoped and never synthesizes mutable status"
    (h/with-async-test-context [ctx]
      (let [run-id (random-uuid)]
        (is (empty? (read-failures ctx run-id)))
        (is (= ::anom/forbidden
               (::anom/category (read-failures (dissoc ctx :tenant-id)
                                               run-id))))))))
