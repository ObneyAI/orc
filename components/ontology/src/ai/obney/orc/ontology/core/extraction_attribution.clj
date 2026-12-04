(ns ai.obney.orc.ontology.core.extraction-attribution
  "EV-7A producer that reconciles attributed terminal Container children."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :refer [defprocessor]]
            [ai.obney.orc.ontology.core.evolution-review :as evolution-review]
            [ai.obney.orc.ontology.core.read-models :as rm]
            [ai.obney.orc.orc-service.interface :as orc]
            [clojure.string :as str]))

(defn- reconciliation-command-id [trace-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "container-extraction-attempt/" trace-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- wave-command-id [pass-id attempt-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "extraction-wave/" pass-id "/" attempt-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- pre-attempt-failure-command-id [trace-id node-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "pre-attempt-execution-failure/" trace-id "/" node-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- retry-command-id [attempt-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "container-extraction-retry/" attempt-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- retry-trace-id [attempt-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "container-extraction-retry-child/" attempt-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- recovery-command-id [pass-id frontier-attempt-ids]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "zero-draft-extraction-wave/" pass-id "/"
                   (str/join "," frontier-attempt-ids))
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- recovery-trace-id [attempt-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "container-extraction-recovery-child/" attempt-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- policy-command-id [kind failure-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "evolution-failure-policy/" (name kind) "/" failure-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- exit-classification-command-id [run-id execution-trace-id]
  (java.util.UUID/nameUUIDFromBytes
   (.getBytes (str "evolution-exit-classification/" run-id "/"
                   execution-trace-id)
              java.nio.charset.StandardCharsets/UTF_8)))

(defn- exact-failed-node [ctx trace-id]
  (first
   (into []
         (comp (filter #(= :sheet/node-execution-completed (:event/type %)))
               (filter #(= :failure (:status %))))
         (es/read (:event-store ctx)
                  {:tenant-id (:tenant-id ctx)
                   :tags #{[:tick trace-id]}}))))

(defn reconcile-terminal-extraction-wave
  [{:keys [event] :as ctx}]
  (when-let [pass-id (:pass-id event)]
    (cp/process-command
     (assoc ctx :ontology/public-api? true
            :command
            {:command/id (wave-command-id pass-id (:attempt-id event))
             :command/timestamp (time/now)
             :command/name :ontology/reconcile-extraction-wave
             :pass-id pass-id}))))

(defn request-failed-container-retry
  [{:keys [event] :as ctx}]
  (when (= :failed (:outcome event))
    (cp/process-command
     (assoc ctx :ontology/public-api? true
            :command
            {:command/id (retry-command-id (:attempt-id event))
             :command/timestamp (time/now)
             :command/name :ontology/request-container-extraction-retry
             :pass-id (:pass-id event)
             :attempt-id (:attempt-id event)}))))

(defn- durable-events
  [{:keys [event-store tenant-id]} event-types tag]
  (into []
        (es/read event-store
                 {:tenant-id tenant-id
                  :types event-types
                  :tags #{tag}})))

(defn- originating-tree-start
  [event-store tenant-id trace-id]
  (some #(when (:execution-snapshot %) %)
        (into []
              (es/read event-store
                       {:tenant-id tenant-id
                        :types #{:sheet/tree-tick-started}
                        :tags #{[:tick trace-id]}}))))

(defn- node-input-keys
  "Return every blackboard key a published node structurally consumes.
   Most nodes declare inputs through :reads. Static conditions consume their
   check key directly, and map-each consumes its source collection directly."
  [node]
  (cond-> (set (:reads node))
    (get-in node [:check :key])
    (conj (get-in node [:check :key]))

    (:source-key node)
    (conj (:source-key node))))

(defn- original-read-inputs
  [ctx tenant-id started]
  (let [nodes (vals (get-in started [:execution-snapshot :nodes-by-id]))
        input-keys (into #{} (mapcat node-input-keys) nodes)]
    (reduce-kv
     (fn [inputs key source]
       (if (contains? input-keys key)
         (assoc inputs key
                (orc/value-log-resolve-source
                 ctx tenant-id source))
         inputs))
     {}
     (:seed-sources started))))

(defn- current-cause-consumption-ledger
  "Resolve retry/recovery permission from authoritative tenant-scoped history.
   A durable cause names intent, but the current pass ledger decides whether
   its exact prior attempt can still start work."
  [ctx event]
  (let [run-id (:run-id event)
        pass-id (:pass-id event)
        container-key (:container-key event)
        prior-attempt-id (:prior-attempt-id event)
        run-events (durable-events
                    ctx #{:ontology/evolution-run-started
                          :ontology/evolution-run-terminal}
                    [:evolution-run run-id])
        run-started (first (filter #(= :ontology/evolution-run-started
                                       (:event/type %))
                                   run-events))
        terminal? (some #(= :ontology/evolution-run-terminal (:event/type %))
                        run-events)
        pass-created (first
                      (durable-events
                       ctx #{:ontology/evolution-source-pass-created}
                       [:source-pass pass-id]))
        attempts (durable-events
                  ctx #{:ontology/container-extraction-attempt-recorded}
                  [:source-pass pass-id])
        same-key-attempts
        (filterv #(and (= run-id (:run-id %))
                       (= pass-id (:pass-id %))
                       (= container-key (:container-key %)))
                 attempts)
        prior-attempt
        (first (filter #(= prior-attempt-id (:attempt-id %))
                       same-key-attempts))
        linked-failure
        (when prior-attempt
          (first
           (filter #(and (= run-id (:run-id %))
                         (= pass-id (:pass-id %))
                         (= prior-attempt-id (:attempt-id %))
                         (= (:execution-trace-id prior-attempt)
                            (:execution-trace-id %)))
                   (durable-events
                    ctx #{:ontology/execution-failure-recorded}
                    [:container-extraction-attempt prior-attempt-id]))))
        ceiling (:max-container-extraction-attempts run-started)]
    {:running? (and run-started
                    (= :running (:lifecycle run-started))
                    (not terminal?)
                    pass-created
                    (= run-id (:run-id pass-created)))
     :ceiling ceiling
     :same-key-attempts same-key-attempts
     :prior-attempt
     (when (and prior-attempt
                (= (:prior-execution-trace-id event)
                   (:execution-trace-id prior-attempt)))
       prior-attempt)
     :linked-failure linked-failure}))

(defn execute-requested-container-retry
  [{:keys [event event-store tenant-id] :as ctx}]
  (let [{:keys [running? ceiling same-key-attempts prior-attempt
                linked-failure]}
        (current-cause-consumption-ledger ctx event)
        prior-trace-id (:execution-trace-id prior-attempt)
        retry-authorized?
        (and running?
             (pos-int? ceiling)
             prior-attempt
             (= :failed (:outcome prior-attempt))
             linked-failure
             (< (count same-key-attempts) ceiling)
             (not-any? #(= :succeeded (:outcome %)) same-key-attempts))
        started (when retry-authorized?
                  (originating-tree-start event-store tenant-id prior-trace-id))
        inputs (when started
                 (original-read-inputs event-store tenant-id started))]
    (when (and retry-authorized? started (seq inputs))
      (when-let [before-execution
                 (:ontology/before-container-retry-execution-fn ctx)]
        (before-execution event))
      (orc/execute ctx (:sheet-id started) inputs
                   :tick-id (retry-trace-id (:attempt-id prior-attempt))
                   :parent-tick-id (:parent-tick-id started)
                   :use-version (:version-number started)))))

(defn reconcile-zero-draft-wave
  [{:keys [event] :as ctx}]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command
          {:command/id (recovery-command-id
                        (:pass-id event) (:frontier-attempt-ids event))
           :command/timestamp (time/now)
           :command/name :ontology/reconcile-zero-draft-extraction-wave
           :pass-id (:pass-id event)
           :frontier-attempt-ids (:frontier-attempt-ids event)})))

(defn execute-requested-container-recovery
  [{:keys [event event-store tenant-id] :as ctx}]
  (let [{:keys [running? ceiling same-key-attempts prior-attempt]}
        (current-cause-consumption-ledger ctx event)
        prior-trace-id (:execution-trace-id prior-attempt)
        recovery-authorized?
        (and running?
             (pos-int? ceiling)
             prior-attempt
             (= :succeeded (:outcome prior-attempt))
             (zero? (:drafts-produced prior-attempt))
             (< (count same-key-attempts) ceiling)
             (not-any? #(and (= :succeeded (:outcome %))
                             (pos? (:drafts-produced %)))
                       same-key-attempts))
        started (when recovery-authorized?
                  (originating-tree-start event-store tenant-id prior-trace-id))
        original-inputs (when started
                          (original-read-inputs
                           ctx tenant-id started))
        bb (when started
             (orc/get-tick-blackboard ctx prior-trace-id))
        prior-values (when (seq bb)
                       (orc/value-log-resolve-values
                        ctx tenant-id prior-trace-id bb
                        [:extraction-report]))
        prior-report (:extraction-report prior-values)
        inputs (when (some? prior-report)
                 (assoc original-inputs
                        :prior-extraction-report prior-report))]
    (when (and recovery-authorized? started (seq inputs))
      (orc/execute ctx (:sheet-id started) inputs
                   :tick-id (recovery-trace-id (:attempt-id prior-attempt))
                   :parent-tick-id (:parent-tick-id started)
                   :use-version (:version-number started)))))

(defn reconcile-terminal-container-child
  "When a terminal child durably names a Source pass and Container key, invoke
   the same closed public-domain command used for explicit crash reconciliation.
   Unattributed ordinary ORC ticks are intentionally ignored."
  [{:keys [event event-store tenant-id] :as ctx}]
  (let [trace-id (:tick-id event)
        bb (orc/get-tick-blackboard ctx trace-id)
        values (when (seq bb)
                 (orc/value-log-resolve-values
                  ctx tenant-id trace-id bb
                  [:source-pass-id :container-key :evolution-stage]))
        pass-id (:source-pass-id values)
        container-key (:container-key values)
        stage (:evolution-stage values)
        failed-node (when (= :failure (:root-status event))
                      (exact-failed-node ctx trace-id))]
    (cond
      (and (uuid? pass-id) (string? container-key))
      (let [_ (when-let [before-reconciliation
                         (:ontology/before-extraction-reconciliation-fn ctx)]
                (before-reconciliation event))
            result
            (cp/process-command
             (assoc ctx :ontology/public-api? true
                    :command
                    {:command/id (reconciliation-command-id trace-id)
                     :command/timestamp (time/now)
                     :command/name :ontology/reconcile-container-extraction-attempt
                     :pass-id pass-id
                     :container-key container-key
                     :execution-trace-id trace-id}))]
        (when-let [after-append (:ontology/after-extraction-reconciliation-fn ctx)]
          (after-append result))
        result)

      (and (uuid? pass-id) (keyword? stage) failed-node)
      (cp/process-command
       (assoc ctx :ontology/public-api? true
              :command
              {:command/id (pre-attempt-failure-command-id
                            trace-id (:node-id failed-node))
               :command/timestamp (time/now)
               :command/name :ontology/record-pre-attempt-execution-failure
               :pass-id pass-id
               :stage stage
               :execution-trace-id trace-id
               :failed-node-id (:node-id failed-node)})))))

(defn reconcile-evolution-stage-failure
  "Consume one durable stage-failure cause through the idempotent policy command."
  [{:keys [event] :as ctx}]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command
          {:command/id (policy-command-id :request (:failure-id event))
           :command/timestamp (time/now)
           :command/name :ontology/reconcile-evolution-stage-failure
           :run-id (:run-id event)
           :failure-id (:failure-id event)})))

(defn complete-attributed-extraction-stage
  "Revalidate the run-wide extraction contract from a durable wave stimulus."
  [{:keys [event] :as ctx}]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command
          {:command/id
           (java.util.UUID/nameUUIDFromBytes
            (.getBytes (str "complete-attributed-extraction/" (:run-id event))
                       java.nio.charset.StandardCharsets/UTF_8))
           :command/timestamp (time/now)
           :command/name :ontology/record-evolution-stage
           :run-id (:run-id event)
           :stage :extraction})))

(defn- confirm-root-failure!
  [ctx request]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command
          {:command/id (policy-command-id :confirm (:failure-id request))
           :command/timestamp (time/now)
           :command/name :ontology/confirm-evolution-root-failure
           :run-id (:run-id request)
           :failure-id (:failure-id request)})))

(defn confirm-evolution-root-failure
  "Confirm a request after its exact linked root has durably failed."
  [{:keys [event] :as ctx}]
  (case (:event/type event)
    :ontology/evolution-root-failure-requested
    (confirm-root-failure! ctx event)

    :sheet/tree-tick-completed
    (when (and (= :failure (:root-status event))
               (uuid? (:tick-id event)))
      (doseq [request
              (durable-events
               ctx #{:ontology/evolution-root-failure-requested}
               [:tick (:tick-id event)])]
        (confirm-root-failure! ctx request)))
    nil))

(defn finalize-mandatory-stage-failure
  "Write the immutable domain terminal only after durable root confirmation."
  [{:keys [event] :as ctx}]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command
          {:command/id (policy-command-id :terminal (:failure-id event))
           :command/timestamp (time/now)
           :command/name :ontology/finalize-evolution-terminal
           :run-id (:run-id event)
           :execution-trace-id (:execution-trace-id event)
           :cause :mandatory-stage-failure
           :failure-id (:failure-id event)})))

(defn finalize-evaluated-evolution-exit
  "Classify one durable exit evaluation through the existing Terminal writer."
  [{:keys [event] :as ctx}]
  (when (= :running
           (:lifecycle (rm/get-evolver-run ctx (:run-id event))))
    (cp/process-command
     (assoc ctx :ontology/public-api? true
            :command
            {:command/id
             (exit-classification-command-id (:run-id event)
                                             (:execution-trace-id event))
             :command/timestamp (time/now)
             :command/name :ontology/finalize-evolution-terminal
             :run-id (:run-id event)
             :execution-trace-id (:execution-trace-id event)
             :cause :natural-completion}))))

(defn confirm-review-hold
  "Consume only an exact linked root block payload into a confirmed hold fact."
  [{:keys [event] :as ctx}]
  (let [{:keys [kind run-id review-case-id hold-id]} (:block-payload event)]
    (when (and (= :blocked (:root-status event))
               (= :ontology-review-hold kind)
               (every? uuid? [run-id review-case-id hold-id]))
      (cp/process-command
       (assoc ctx :ontology/public-api? true
              :command
              {:command/id
               (java.util.UUID/nameUUIDFromBytes
                (.getBytes (str "confirm-review-hold/" hold-id)
                           java.nio.charset.StandardCharsets/UTF_8))
               :command/timestamp (time/now)
               :command/name :ontology/confirm-review-hold
               :run-id run-id
               :execution-trace-id (:tick-id event)
               :review-case-id review-case-id
               :hold-id hold-id})))))

(defn finalize-confirmed-review-hold
  [{:keys [event] :as ctx}]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command
          {:command/id
           (java.util.UUID/nameUUIDFromBytes
            (.getBytes (str "terminal-review-hold/" (:hold-id event))
                       java.nio.charset.StandardCharsets/UTF_8))
           :command/timestamp (time/now)
           :command/name :ontology/finalize-evolution-terminal
           :run-id (:run event)
           :execution-trace-id (:execution-trace-id event)
           :cause :review-hold
           :hold-id (:hold-id event)})))

(defn finalize-natural-evolution-completion
  "Account for a successfully completed linked Evolution root exactly once."
  [{:keys [event] :as ctx}]
  (when (= :success (:root-status event))
    (when-let [link
               (first
                (durable-events
                 ctx #{:ontology/evolution-execution-linked}
                 [:tick (:tick-id event)]))]
      (let [run-id (:run-id link)
            requested-hold?
            (some #(= :requested (:status %))
                  (evolution-review/get-review-holds ctx run-id))
            active-correction?
            (some? (first (durable-events
                           ctx #{:ontology/review-correction-started}
                           [:corrective-evolution-run run-id])))
            source-passes (rm/get-source-passes ctx run-id)
            all-sources-attempted?
            (and (seq source-passes)
                 (every? #(seq (:extraction-attempts %)) source-passes))]
        ;; The general exit gate owns ordinary Evolution completion.  This
        ;; reconciliation exists only for EV-8 state that can otherwise be
        ;; stranded when a successful root crosses the Review boundary.
        (when (and all-sources-attempted?
                   (or requested-hold? active-correction?))
          (cp/process-command
           (assoc ctx :ontology/public-api? true
                  :command
                  {:command/id
                   (java.util.UUID/nameUUIDFromBytes
                    (.getBytes (str "terminal-natural/" run-id)
                               java.nio.charset.StandardCharsets/UTF_8))
                   :command/timestamp (time/now)
                   :command/name :ontology/finalize-evolution-terminal
                   :run-id run-id
                   :execution-trace-id (:tick-id event)
                   :cause :natural-completion})))))))

(defn resolve-review-hold-lost-race
  "Resolve a requested hold after any non-Review terminal cause wins."
  [{:keys [event] :as ctx}]
  (when (and (= :ontology/evolution-run-terminal (:event/type event))
             (not= :review-required (:termination-reason event)))
    (doseq [{:keys [hold-id review status]}
            (evolution-review/get-review-holds ctx (:run-id event))
            :when (= :requested status)]
      (cp/process-command
       (assoc ctx :ontology/public-api? true
              :command
              {:command/id
               (java.util.UUID/nameUUIDFromBytes
                (.getBytes (str "review-hold-lost-race/" hold-id)
                           java.nio.charset.StandardCharsets/UTF_8))
               :command/timestamp (time/now)
               :command/name :ontology/record-review-hold-lost-race
               :run-id (:run-id event)
               :execution-trace-id (:execution-trace-id event)
               :review-case-id review
               :hold-id hold-id})))))

(defn reconcile-review-correction-terminal
  "Consume only the correction whose durable identity names this terminal run."
  [{:keys [event] :as ctx}]
  (when (= :ontology/evolution-run-terminal (:event/type event))
    (when-let [correction
               (first
                (durable-events
                 ctx #{:ontology/review-correction-started}
                 [:corrective-evolution-run (:run-id event)]))]
      (cp/process-command
       (assoc ctx :ontology/public-api? true
              :command
              {:command/id
               (java.util.UUID/nameUUIDFromBytes
                (.getBytes (str "reconcile-review-correction/"
                                (:correction-id correction))
                           java.nio.charset.StandardCharsets/UTF_8))
               :command/timestamp (time/now)
               :command/name :ontology/reconcile-review-correction-terminal
               :correction-id (:correction-id correction)
               :run-id (:run-id event)
               :execution-trace-id (:execution-trace-id event)})))))

(defprocessor :ontology reconcile-terminal-container-child
  {:topics #{:sheet/tree-tick-completed}}
  "Reconcile an attributed terminal Container child exactly once."
  [ctx]
  (when (not= :running (get-in ctx [:event :root-status]))
    (reconcile-terminal-container-child ctx)))

(defprocessor :ontology confirm-review-hold
  {:topics #{:sheet/tree-tick-completed}}
  "Confirm exact blocked root evidence for a requested Review hold."
  [ctx]
  (confirm-review-hold ctx))

(defprocessor :ontology finalize-confirmed-review-hold
  {:topics #{:ontology/review-hold-confirmed}}
  "Terminalize the original Evolution run through its existing writer."
  [ctx]
  (finalize-confirmed-review-hold ctx))

(defprocessor :ontology finalize-natural-evolution-completion
  {:topics #{:sheet/tree-tick-completed}}
  "Write the natural terminal account from an exact linked successful root."
  [ctx]
  (finalize-natural-evolution-completion ctx))

(defprocessor :ontology resolve-review-hold-lost-race
  {:topics #{:ontology/evolution-run-terminal}}
  "Resolve any requested hold after a different terminal cause wins."
  [ctx]
  (resolve-review-hold-lost-race ctx))

(defprocessor :ontology reconcile-review-correction-terminal
  {:topics #{:ontology/evolution-run-terminal}}
  "Resolve the owning Review case from its exact corrective terminal."
  [ctx]
  (reconcile-review-correction-terminal ctx))

(defprocessor :ontology reconcile-evolution-stage-failure
  {:topics #{:ontology/evolution-stage-failed}}
  "Apply failure policy from the durable stage-failure fact."
  [ctx]
  (reconcile-evolution-stage-failure ctx))

(defprocessor :ontology complete-attributed-extraction-stage
  {:topics #{:ontology/extraction-wave-reconciled}}
  "Complete extraction once the authoritative run-wide contract is eligible."
  [ctx]
  (complete-attributed-extraction-stage ctx))

(defprocessor :ontology confirm-evolution-root-failure
  {:topics #{:ontology/evolution-root-failure-requested
             :sheet/tree-tick-completed}}
  "Confirm exact root failure from request and durable root-tick evidence."
  [ctx]
  (confirm-evolution-root-failure ctx))

(defprocessor :ontology finalize-mandatory-stage-failure
  {:topics #{:ontology/evolution-root-failure-confirmed}}
  "Terminalize the run through its existing immutable terminal writer."
  [ctx]
  (finalize-mandatory-stage-failure ctx))

(defprocessor :ontology finalize-evaluated-evolution-exit
  {:topics #{:ontology/evolution-exit-evaluated}}
  "Classify a durable exit evaluation through the immutable Terminal writer."
  [ctx]
  (finalize-evaluated-evolution-exit ctx))

(defprocessor :ontology reconcile-terminal-extraction-wave
  {:topics #{:ontology/container-extraction-attempt-recorded}}
  "Emit one wave-level stimulus after the final terminal attributed attempt."
  [ctx]
  (reconcile-terminal-extraction-wave ctx))

(defprocessor :ontology request-failed-container-retry
  {:topics #{:ontology/container-extraction-attempt-recorded}}
  "Persist a retry cause below the accepted per-key attempt ceiling."
  [ctx]
  (request-failed-container-retry ctx))

(defprocessor :ontology execute-requested-container-retry
  {:topics #{:ontology/container-extraction-retry-requested}}
  "Start the same published child from the durable retry cause."
  [ctx]
  (execute-requested-container-retry ctx))

(defprocessor :ontology reconcile-zero-draft-wave
  {:topics #{:ontology/extraction-wave-reconciled}}
  "Recover an all-success/zero-draft frontier or record its exhausted refusal."
  [ctx]
  (reconcile-zero-draft-wave ctx))

(defprocessor :ontology execute-requested-container-recovery
  {:topics #{:ontology/container-extraction-recovery-requested}}
  "Re-run the exact published child with its prior extraction report."
  [ctx]
  (execute-requested-container-recovery ctx))
