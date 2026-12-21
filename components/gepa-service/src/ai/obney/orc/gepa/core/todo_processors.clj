(ns ai.obney.orc.gepa.core.todo-processors
  "Code steps and processors of GEPA's optimization workflows.

   An optimization runs as ORC workflows (see `logic/optimization-workflow`):
   the tree's code steps below record each decision as a GEPA event through a
   command whose identity derives from the optimization and the fact, so a step
   that runs again records nothing twice. Two processors keep a run moving: one
   records the failure of a root run that ended without completing the
   optimization, and one dispatches the root of a run that was never started."
  (:require [ai.obney.grain.event-store-v3.interface :as event-store]
            [ai.obney.grain.todo-processor-v2.interface :refer [defprocessor]]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.gepa.core.commands :as commands]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [clojure.string :as str]))

(defn- trace-model-provenance
  [ctx trace-id]
  (let [calls (into []
                    (filter #(and (= trace-id (:tick-id %)) (:model %)))
                    (event-store/read (:event-store ctx)
                                      {:tenant-id (:tenant-id ctx)
                                       :tags #{[:tick trace-id]}
                                       :types #{:sheet/node-execution-completed}}))]
    (when (seq calls)
      {:model (:model (first calls))
       :tick-id trace-id
       :node-id (:node-id (first calls))
       :usage (reduce (fn [total call]
                        (merge-with + total (logic/normalize-usage (:usage call))))
                      {:prompt-tokens 0 :completion-tokens 0 :total-tokens 0}
                      calls)})))

(defn resume!
  "Resume a GEPA run from its recorded boundary. The run is an ordinary durable
   execution, so ORC's recovery resumes its abandoned frontiers; a root that was
   never dispatched is dispatched, and a root that ended without completing the
   optimization records the failure. Safe to call repeatedly: command guards and
   terminal events remain authoritative, and a step that completed is never run
   again.

   The result also reports `:reflection-tokens-used`, the tokens recorded by
   the optimization's proposal steps."
  [ctx optimization-id]
  (assoc (commands/resume-tree! ctx optimization-id)
         :reflection-tokens-used (rm/get-reflection-tokens-used ctx optimization-id)))

;; =============================================================================
;; Tree Runtime Code Steps
;; =============================================================================

(defn- tree-state-of [ctx]
  (rm/get-tree-state ctx (get-in ctx [:inputs :gepa-optimization-id])))

(defn- tree-example-row [ctx {:keys [scope index fingerprint]}]
  (let [datasets (rm/get-datasets ctx (get-in ctx [:inputs :gepa-optimization-id]))
        rows (if (= "train" scope) (:trainset datasets) (:valset datasets))
        row (nth rows index nil)]
    (when-not row
      (throw (ex-info (str "The " scope " set has no example at index " index)
                      {:scope scope :index index})))
    (when-not (= fingerprint (logic/example-fingerprint row))
      (throw (ex-info (str "The " scope " example at index " index
                           " no longer has the content that was recorded for it")
                      {:scope scope :index index})))
    row))

(defn tree-unpack
  "Code step: write the target's input keys from the example this run evaluates."
  [{:keys [inputs node] :as ctx}]
  (let [row (tree-example-row ctx (:gepa-example inputs))]
    (into {}
          (map (fn [k]
                 (let [value (get row (name k) ::missing)]
                   (when (= ::missing value)
                     (throw (ex-info (str "The example has no field " (name k)) {:key k})))
                   [k value])))
          (:writes node))))

(defn tree-grade
  "Code step: grade the target's outputs on the example with the run's metric.
   Every attempt is recorded before the metric runs, so an attempt a crash cut
   short stays counted with an unknown outcome. A metric declared safe to
   repeat is attempted again on a failed or unknown outcome within its attempts;
   any other metric, or a metric that produces no valid grade, fails the step.
   No score is invented."
  [{:keys [inputs node tick-id] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        state (tree-state-of ctx)
        descriptor (:metric-descriptor state)
        row (tree-example-row ctx (:gepa-example inputs))
        output (select-keys inputs (logic/grading-output-keys (:reads node)))
        resolved (logic/resolve-metric ctx descriptor)
        prior (commands/metric-attempts ctx tick-id)]
    (when-not (= :ready (:status resolved))
      (throw (logic/unusable-metric resolved)))
    (loop [made prior
           outcome (when (pos? prior) {:status :unknown :reason :interrupted-attempt})]
      (when (and outcome (not (logic/retry-allowed? descriptor made outcome)))
        (throw (if (= :interrupted-attempt (:reason outcome))
                 (ex-info (str "The outcome of the metric's attempt " made
                               " is unknown after an interruption, and the metric is not"
                               " declared safe to repeat within its attempts:"
                               " recovery attention is required")
                          {:outcome outcome :attempts made})
                 (logic/unusable-metric outcome))))
      (let [attempt (inc made)
            _ (commands/start-metric-attempt! ctx optimization-id tick-id attempt)
            result (logic/invoke-once! ctx descriptor row output)]
        (if (= :completed (:status result))
          {:gepa-grade {:score (:score (:result result))
                        :feedback (:feedback (:result result))
                        :run-id tick-id
                        :output output}}
          (recur attempt result))))))

(defn tree-judge-evidence
  "Code step: lay out what the built-in judges grade: the stable grading task
   and the target's outputs."
  [{:keys [inputs node] :as ctx}]
  (let [task (get-in (tree-state-of ctx) [:metric-descriptor :configuration :task])
        output (select-keys inputs (logic/grading-output-keys (:reads node)))]
    {:host-instruction task
     :host-outputs (evaluation/host-value output)
     :original-task {}}))

(defn tree-judge-attempt
  "Code step: record, before a built-in judge grades the example, that this
   attempt of that judge started, so an attempt a crash cut short stays counted."
  [{:keys [inputs node tick-id] :as ctx}]
  (let [[dim attempt] (logic/judge-step-attempt node "-record")]
    (commands/start-metric-attempt! ctx (:gepa-optimization-id inputs) tick-id dim attempt)
    {(logic/judge-attempt-key dim) attempt}))

(defn tree-judge-exhausted
  "Code step: every attempt of a built-in judge failed. Fail the evaluation
   naming the judge and its last failure; no grade is invented."
  [{:keys [node tick-id] :as ctx}]
  (let [dim (keyword (subs (:name node) 0 (- (count (:name node)) (count "-exhausted"))))
        family (sheet/get-execution-family ctx tick-id)
        last-failure (->> family
                          (filter #(and (:failure %) (str/starts-with? (str (:node-name %)) (str (name dim) "-judge"))))
                          last :failure :message)]
    (throw (ex-info (str "The " (name dim) " judge produced no grade after "
                         (commands/metric-attempts ctx tick-id dim) " attempts"
                         (when last-failure (str "; its last failure: " last-failure)))
                    {:judge dim :reason :judge-attempts-exhausted}))))

(defn tree-judge-grade
  "Code step: weight the judges' scores into one score and join their feedback
   from the weakest score to the strongest."
  [{:keys [inputs node tick-id] :as ctx}]
  (let [weights (get-in (tree-state-of ctx) [:metric-descriptor :configuration :weights])
        results (mapv (fn [[dim weight]]
                        (assoc (get inputs (logic/judge-result-key dim)) :dim dim :weight weight))
                      (sort-by key weights))
        output (select-keys inputs (logic/grading-output-keys
                                     (remove #(str/starts-with? (name %) "gepa-judge-") (:reads node))))]
    {:gepa-grade {:score (logic/weighted-combine results)
                  :feedback (logic/format-judge-feedback results)
                  :run-id tick-id
                  :output output}}))

(defn tree-record-seed
  "Code step: create the seed candidate and record its scores on the validation set."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        results (logic/graded-results "Seed evaluation on the validation set"
                                      (:gepa-seed-results inputs))
        candidate-id (logic/candidate-identity optimization-id :seed)]
    (commands/create-tree-candidate!
      ctx optimization-id {:candidate-id candidate-id
                           :instructions (:gepa-candidate-instructions inputs)
                           :parent-ids [nil]
                           :mutation-reason nil})
    (commands/record-scores!
      ctx optimization-id (assoc (logic/results->scores results)
                                 :candidate-id candidate-id :scope :valset))
    {:gepa-seeded? true}))

(defn tree-carry-begin
  "Code step: take the first carried candidate that lacks a score on some
   validation example of this run, with the examples it lacks and its
   instructions, so those examples are evaluated for it."
  [{:keys [inputs] :as ctx}]
  (let [state (tree-state-of ctx)
        [candidate-id missing] (first (logic/carry-missing state))]
    {:gepa-carry-candidate candidate-id
     :gepa-carry-items (mapv (fn [index]
                               {:scope "val" :index index
                                :fingerprint (nth (:valset-fingerprints state) index)})
                             missing)
     :gepa-candidate-instructions (:instructions (logic/tree-candidate state candidate-id))}))

(defn tree-carry-record
  "Code step: record a carried candidate's scores on the examples it lacked,
   once, and whether every carried candidate now has its scores."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        results (logic/graded-results "Carried candidate evaluation on the validation set"
                                      (:gepa-carry-results inputs))]
    (commands/record-scores!
      ctx optimization-id (assoc (logic/results->scores results)
                                 :candidate-id (:gepa-carry-candidate inputs)
                                 :scope :valset))
    {:gepa-carried? (empty? (logic/carry-missing (tree-state-of ctx)))}))

(defn tree-account
  "Code step: whether the metric budget or the reflection token budget is
   reached, checked before each round, so before each proposal."
  [ctx]
  (let [state (tree-state-of ctx)]
    {:gepa-finished? (boolean (or (logic/tree-budget-reached? state)
                                  (logic/tree-reflection-budget-reached?
                                    state (rm/get-reflection-tokens-used
                                            ctx (get-in ctx [:inputs :gepa-optimization-id])))))}))

(defn tree-complete
  "Code step: complete the optimization with its best candidate."
  [ctx]
  {:gepa-best-candidate-id
   (:best-candidate-id (commands/complete-tree! ctx (get-in ctx [:inputs :gepa-optimization-id])))})

(defn tree-begin
  "Code step: start the next round, or take up the round a crash left undecided.
   Choose it as the library does, a merge when one is scheduled and found,
   otherwise a reflective mutation, and record the choices."
  [{:keys [inputs node] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        state (tree-state-of ctx)
        round (or (logic/unsettled-round state)
                  (let [index (logic/next-round-index state)
                        components (logic/model-components
                                     (sheet/get-nodes-for-sheet ctx (:sheet-id state))
                                     (:root-node-id (sheet/get-sheet ctx (:sheet-id state))))
                        choices (logic/choose-iteration
                                  {:state state
                                   :trainset-fingerprints (mapv logic/example-fingerprint
                                                                (rm/get-trainset ctx optimization-id))
                                   :valset-fingerprints (:valset-fingerprints state)
                                   :component-names (mapv :name components)
                                   :minibatch-size (get-in state [:config :reflection-minibatch-size])
                                   :round-index index
                                   :seed (get-in state [:config :seed] 0)})
                        round (assoc choices :round-index index)]
                    (commands/start-round! ctx optimization-id round)
                    round))
        merge? (= :merge (:kind round))
        parent (when-not merge? (logic/tree-candidate state (:parent-id round)))]
    (cond-> {:gepa-round-index (:round-index round)
             :gepa-minibatch (if merge?
                               (mapv #(assoc % :scope "val") (:subsample round))
                               (mapv #(assoc % :scope "train") (:minibatch round)))
             :gepa-candidate-instructions (if merge?
                                            (logic/merged-instructions state round)
                                            (:instructions parent))}
      (some #{:gepa-round-kind} (:writes node))
      (assoc :gepa-round-kind (name (or (:kind round) :reflective))))))

(defn tree-reflect
  "Code step: record the parent's scores on the minibatch, then build what the
   proposer sees from that evaluation alone."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        state (tree-state-of ctx)
        round (logic/round-of state inputs)
        parent (logic/tree-candidate state (:parent-id round))
        results (logic/graded-results "Parent evaluation on the training minibatch"
                                      (:gepa-parent-results inputs))
        trainset (rm/get-trainset ctx optimization-id)
        valset (rm/get-valset ctx optimization-id)
        contract (logic/target-contract (sheet/get-nodes-for-sheet ctx (:sheet-id state))
                                        (sheet/get-blackboard-for-sheet ctx (:sheet-id state))
                                        (concat trainset valset))
        plan (logic/reflection-plan {:trainset trainset
                                     :input-keys (:input-keys contract)
                                     :results results
                                     :config (:config state)})]
    (commands/record-scores!
      ctx optimization-id (assoc (logic/results->scores results)
                                 :candidate-id (:candidate-id parent)
                                 :scope :minibatch
                                 :round-index (:round-index round)))
    {:gepa-perfect? (:perfect? plan)
     :gepa-worth-proposing? (:worth-proposing? plan)
     :current-instruction (get (:instructions parent) (:component round))
     :examples-with-feedback (:formatted plan)}))

(defn tree-select-component
  "Code step: the component this round reflects on, so the proposal step for
   that component's reflection template runs."
  [{:keys [inputs] :as ctx}]
  {:gepa-component (str (:component (logic/round-of (tree-state-of ctx) inputs)))})

(defn tree-mark-proposed
  "Code step: the round has a proposal. Record the reflection model call's
   tokens, once, against the reflection token budget. An empty proposal is a
   proposal: its child is evaluated, as the library evaluates it."
  [{:keys [inputs tick-id] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        state (tree-state-of ctx)
        round (logic/round-of state inputs)
        provenance (trace-model-provenance ctx tick-id)
        response (str (:new-instruction inputs))]
    (when-not provenance
      (throw (ex-info (str "Optimization " optimization-id " round " (:round-index round)
                           ": the proposal's model call left no record of its model and usage")
                      {:optimization-id optimization-id :round-index (:round-index round)})))
    (commands/record-proposal!
      ctx optimization-id
      {:round-index (:round-index round)
       :parent-candidate-id (:parent-id round)
       :component (str (:component round))
       :provider (or (:llm-provider ctx) :unknown)
       :model (:model provenance)
       :usage (:usage provenance)
       :response response
       :response-sha256 (logic/sha256-string response)
       :proposal-tick-id (:tick-id provenance)
       :proposal-node-id (:node-id provenance)})
    {:gepa-proposed? true}))

(defn tree-child
  "Code step: create the child candidate, the parent's instructions with the
   selected component replaced by the proposal."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        state (tree-state-of ctx)
        round (logic/round-of state inputs)
        parent (logic/tree-candidate state (:parent-id round))
        instructions (assoc (:instructions parent) (:component round)
                            (logic/proposed-instruction (:new-instruction inputs)))]
    (commands/create-tree-candidate!
      ctx optimization-id
      {:candidate-id (logic/candidate-identity optimization-id (:round-index round))
       :instructions instructions
       :parent-ids [(:candidate-id parent)]
       :mutation-reason (str "Reflective mutation of " (:component round))})
    {:gepa-candidate-instructions instructions}))

(defn tree-decide
  "Code step: record the child's scores on the minibatch and accept it only when
   its score sum is strictly greater than the parent's on the same examples."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        round (logic/round-of (tree-state-of ctx) inputs)
        parents (logic/graded-results "Parent evaluation on the training minibatch"
                                      (:gepa-parent-results inputs))
        children (logic/graded-results "Child evaluation on the training minibatch"
                                       (:gepa-child-results inputs))]
    (commands/record-scores!
      ctx optimization-id (assoc (logic/results->scores children)
                                 :candidate-id (logic/candidate-identity optimization-id
                                                                         (:round-index round))
                                 :scope :minibatch
                                 :round-index (:round-index round)))
    {:gepa-accepted? (logic/strictly-improves? (logic/result-scores parents)
                                               (logic/result-scores children))}))

(defn tree-record-valset
  "Code step: record an accepted child's scores on the whole validation set."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        round (logic/round-of (tree-state-of ctx) inputs)
        results (logic/graded-results "Child evaluation on the validation set"
                                      (:gepa-valset-results inputs))]
    (commands/record-scores!
      ctx optimization-id (assoc (logic/results->scores results)
                                 :candidate-id (logic/candidate-identity optimization-id
                                                                         (:round-index round))
                                 :scope :valset))
    {:gepa-valset-recorded? true}))

(defn tree-settle-attempt
  "Code step: settle a round whose proposal was evaluated, accepted or rejected."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        round (logic/round-of (tree-state-of ctx) inputs)
        outcome (if (:gepa-accepted? inputs) :accepted :rejected)]
    (commands/settle-round!
      ctx optimization-id {:round-index (:round-index round)
                           :outcome outcome
                           :kind :reflective
                           :parent-id (:parent-id round)
                           :child-id (logic/candidate-identity optimization-id (:round-index round))
                           :perfect? false
                           :reached-reflection? true})
    {:gepa-round-outcome (name outcome)}))

(defn tree-merge-child
  "Code step: create the merged candidate, its components taken from its two
   parents as the round chose them."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        state (tree-state-of ctx)
        round (logic/round-of state inputs)
        instructions (logic/merged-instructions state round)]
    (commands/create-tree-candidate!
      ctx optimization-id
      {:candidate-id (logic/candidate-identity optimization-id (:round-index round))
       :instructions instructions
       :parent-ids (:parent-ids round)
       :mutation-reason "Merge of two programs through their common ancestor"})
    {:gepa-candidate-instructions instructions}))

(defn tree-decide-merge
  "Code step: record the merged candidate's scores on the validation subsample
   and accept it when their sum reaches the better of its parents' sums there."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        round (logic/round-of (tree-state-of ctx) inputs)
        results (logic/graded-results "Merged candidate evaluation on the validation subsample"
                                      (:gepa-child-results inputs))]
    (commands/record-scores!
      ctx optimization-id (assoc (logic/results->scores results)
                                 :candidate-id (logic/candidate-identity optimization-id
                                                                         (:round-index round))
                                 :scope :subsample
                                 :round-index (:round-index round)))
    {:gepa-accepted? (logic/merge-accepted? (:parent-subsample-scores round)
                                            (logic/result-scores results))}))

(defn tree-settle-merge
  "Code step: settle a merge round, accepted or rejected, with the sums the
   decision compared."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        round (logic/round-of (tree-state-of ctx) inputs)
        outcome (if (:gepa-accepted? inputs) :accepted :rejected)
        merged (logic/result-scores (logic/graded-results "Merged candidate evaluation on the validation subsample"
                                                          (:gepa-child-results inputs)))]
    (commands/settle-round!
      ctx optimization-id {:round-index (:round-index round)
                           :outcome outcome
                           :kind :merge
                           :parent-ids (:parent-ids round)
                           :child-id (logic/candidate-identity optimization-id (:round-index round))
                           :parent-sums (mapv logic/py-float-sum (:parent-subsample-scores round))
                           :merged-sum (logic/py-float-sum merged)
                           :perfect? false
                           :reached-reflection? false})
    {:gepa-round-outcome (name outcome)}))

(defn tree-settle-skip
  "Code step: settle a round that made no proposal: the parent was perfect on
   its minibatch, it had no reflective examples, or the proposal step failed."
  [{:keys [inputs] :as ctx}]
  (let [optimization-id (:gepa-optimization-id inputs)
        state (tree-state-of ctx)
        round (logic/round-of state inputs)
        perfect? (boolean (:gepa-perfect? inputs))
        perfect-skip? (and perfect? (get-in state [:config :skip-perfect-score] true))]
    (commands/settle-round!
      ctx optimization-id {:round-index (:round-index round)
                           :outcome :skipped
                           :kind :reflective
                           :parent-id (:parent-id round)
                           :perfect? perfect?
                           :reached-reflection? (not perfect-skip?)})
    {:gepa-round-outcome "skipped"}))

;; =============================================================================
;; Todo Processor Registry
;; =============================================================================

;; =============================================================================
;; Todo Processor Registry
;; =============================================================================

(defprocessor :gepa on-tree-root-completed
  {:topics #{:sheet/tree-tick-completed}}
  "A tick completed: when it is a tree run's root and it ended without
   completing the optimization, record the optimization failed."
  [context]
  (commands/fail-root-completion! context (:event context))
  {})

(defprocessor :gepa on-recovery-scan-triggered
  {:topics #{:gepa/recovery-scan-triggered}}
  "Dispatch the root run of an optimization that was recorded and never started."
  [context]
  (commands/recover-in-progress! context)
  {})
