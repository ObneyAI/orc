(ns ai.obney.orc.gepa.interface.schemas
  "Schema definitions for GEPA: the events a run records, the commands that
   record them and the queries that read them.

   Key concepts:
   - Candidate: a set of instructions, one per model component of the workflow
   - Round: one reflective mutation or merge, decided from recorded choices
   - Pareto frontier: the best score per validation example and its candidates
   - Continuation: a run carries the candidates and recorded scores of an
     earlier run, whichever runtime recorded it"
  (:require [ai.obney.grain.schema-util.interface :refer [defschemas]]))

(defschemas types
  {:gepa/timestamp
   [:or :time/offset-date-time :time/instant
    [:fn (fn [value]
           (and (string? value)
                (try (java.time.Instant/parse value)
                     true
                     (catch java.time.format.DateTimeParseException _ false))))]]

   :gepa/random-state
   [:map [:mt [:vector :int]] [:index :int]]

   :gepa/minibatch-entry
   [:map [:index :int] [:fingerprint :string]]

   :gepa/sampler-state
   [:map [:epoch :int] [:shuffled [:vector :int]] [:size :int]]

   :gepa/round-kind
   [:enum :reflective :merge]

   :gepa/merge-component
   [:map [:component :string] [:candidate-id :uuid]]

   :gepa/example-value
   [:or :nil :boolean :string char? :keyword :symbol number? :uuid inst?
    :time/offset-date-time
    [:sequential [:ref :gepa/example-value]]
    [:set [:ref :gepa/example-value]]
    [:map-of [:ref :gepa/example-value] [:ref :gepa/example-value]]]

   :gepa/metric-descriptor
   [:map
    [:kind [:enum :default :judges :custom :exact-match :contains]]
    [:metric-id :string] [:revision :string] [:configuration :map]
    [:retry-safe? :boolean] [:max-attempts pos-int?] [:timeout-ms pos-int?]]

   :gepa/optimization-config
   [:map
    [:max-metric-calls {:default 50} :int]
    [:reflection-minibatch-size {:default 3} :int]
    [:reflection-lm {:optional true :default "anthropic/claude-sonnet-4"} :string]
    [:reflection-options {:optional true} :map]
    [:reflection-prompt-template {:optional true} [:or :string [:map-of :string :string]]]
    [:max-reflection-tokens {:optional true} [:maybe :int]]
    [:use-merge {:optional true :default false} :boolean]
    [:max-merge-invocations {:optional true :default 5} :int]
    [:val-overlap-floor {:optional true :default 5} :int]
    [:skip-perfect-score {:optional true :default true} :boolean]
    [:perfect-score {:optional true} [:maybe :double]]
    [:seed {:optional true :default 0} :int]
    [:parallel {:optional true :default 4} :int]
    [:runtime {:optional true} [:enum :tree]]]})

(defschemas events
  {:gepa/recovery-scan-triggered [:map [:triggered-at :string]]

   :gepa/optimization-started
   [:map
    [:metric-descriptor {:optional true} :gepa/metric-descriptor]
    [:optimization-id :uuid]
    [:sheet-id :uuid]
    [:workflow-fingerprint {:optional true} :string]
    [:config :gepa/optimization-config]
    [:trainset-size :int]
    [:valset-size :int]
    [:started-at :gepa/timestamp]]

   :gepa/datasets-stored
   [:map
    [:optimization-id :uuid]
    [:trainset [:vector [:map-of :string :gepa/example-value]]]
    [:valset [:vector [:map-of :string :gepa/example-value]]]
    [:stored-at :gepa/timestamp]]

   :gepa/candidate-created
   [:map
    [:optimization-id :uuid]
    [:candidate-id :uuid]
    [:instructions [:map-of :string :string]]
    [:parent-ids [:vector [:maybe :uuid]]]
    [:generation :int]
    [:mutation-reason [:maybe :string]]
    [:source-optimization-id {:optional true} [:maybe :uuid]]
    [:historical-val-subscores {:optional true} [:maybe [:map-of :int :double]]]
    [:created-at :gepa/timestamp]]

   :gepa/candidate-evaluated
   [:map
    [:accounting-mode {:optional true} [:enum :tasks]]
    [:task-call-ids {:optional true} [:vector :uuid]]
    [:optimization-id :uuid]
    [:candidate-id :uuid]
    [:scores [:vector :double]]
    [:aggregate-score :double]
    [:trace-ids [:vector :uuid]]
    [:feedbacks {:optional true} [:map-of :int :string]]
    [:outputs {:optional true} [:map-of :int [:map-of [:or :string :keyword] :gepa/example-value]]]
    [:metric-calls :int]
    [:evaluated-at :gepa/timestamp]]

   :gepa/proposer-call-completed
   [:map
    [:optimization-id :uuid]
    [:parent-candidate-id :uuid]
    [:component :string]
    [:call-id :uuid]
    [:provider :keyword]
    [:model :string]
    [:usage [:map
             [:prompt-tokens :int]
             [:completion-tokens :int]
             [:total-tokens :int]
             [:cost {:optional true} :double]]]
    [:prompt {:optional true} :string]
    [:response :string]
    [:prompt-sha256 {:optional true} :string]
    [:response-sha256 :string]
    [:proposal-tick-id {:optional true} :uuid]
    [:proposal-node-id {:optional true} :uuid]
    [:completed-at :gepa/timestamp]]

   :gepa/proposal-ready
   [:map
    [:optimization-id :uuid]
    [:proposal-id :uuid]
    [:parent-id :uuid]
    [:proposed-instructions [:map-of :string :string]]
    [:component-updated :string]
    [:subsample-indices [:vector :int]]
    [:iteration :int]
    [:ready-at :gepa/timestamp]]

   :gepa/winner-applied
   [:map
    [:optimization-id :uuid]
    [:candidate-id :uuid]
    [:sheet-id :uuid]
    [:source-version :int]
    [:target-version :int]
    [:source-fingerprint :string]
    [:target-fingerprint :string]
    [:applied-at :gepa/timestamp]]

   :gepa/subsample-evaluated
   [:map
    [:parent-perfect-skip? {:optional true} :boolean]
    [:accounting-mode {:optional true} [:enum :tasks]]
    [:task-call-ids {:optional true} [:vector :uuid]]
    [:optimization-id :uuid]
    [:parent-id :uuid]
    [:proposed-instructions [:map-of :string :string]]
    [:component-updated :string]
    [:subsample-indices [:vector :int]]
    [:iteration {:optional true} :int]
    [:parent-scores [:vector :double]]
    [:proposed-scores [:vector :double]]
    [:parent-sum :double]
    [:proposed-sum :double]
    [:accepted? :boolean]
    [:metric-calls :int]
    [:evaluated-at :gepa/timestamp]]

   :gepa/merge-attempted
   [:map
    [:optimization-id :uuid]
    [:id1 :int]
    [:id2 :int]
    [:ancestor :int]
    [:merge-desc {:optional true} [:vector :int]]
    [:attempted-at :gepa/timestamp]]

   :gepa/crossover-performed
   [:map
    [:optimization-id :uuid]
    [:parent1-id :uuid]
    [:parent2-id :uuid]
    [:ancestor-id {:optional true} :uuid]
    [:child-candidate-id :uuid]
    [:merged-instructions [:map-of :string :string]]
    [:performed-at :gepa/timestamp]]

   :gepa/optimization-completed
   [:map
    [:optimization-id :uuid]
    [:best-candidate-id :uuid]
    [:final-score :double]
    [:total-metric-calls :int]
    [:num-candidates :int]
    [:improvement :double]
    [:completed-at :gepa/timestamp]]

   :gepa/optimization-failed
   [:map
    [:optimization-id :uuid]
    [:error-message :string]
    [:failed-at :gepa/timestamp]]

   :gepa/run-continued
   [:map
    [:optimization-id :uuid]
    [:continues :uuid]
    [:continues-runtime [:enum :tree :legacy]]
    [:candidates [:vector [:map
                           [:candidate-id :uuid]
                           [:instructions [:map-of :string :string]]
                           [:parent-ids [:vector [:maybe :uuid]]]
                           [:generation :int]
                           [:mutation-reason [:maybe :string]]
                           [:rotation :int]]]]
    [:programs [:vector :uuid]]
    [:valset-scores [:map-of :uuid [:map-of :int :double]]]
    [:random-state {:optional true} :gepa/random-state]
    [:sampler {:optional true} :gepa/sampler-state]
    [:round-offset :int]
    [:merges-due :int]
    [:merges-tested :int]
    [:last-iteration-found-new-program? :boolean]
    [:merges-performed [:map
                        [:ancestors [:vector [:vector :uuid]]]
                        [:descriptions [:vector [:tuple :uuid :uuid [:vector :uuid]]]]]]
    [:carried-metric-calls :int]
    [:budget-debt :int]
    [:reused-scores :int]
    [:unidentified-scores :int]
    [:history {:optional true} [:map
                                [:mutations [:vector :map]]
                                [:merges [:vector :map]]]]
    [:continued-at :gepa/timestamp]]

   :gepa/round-started
   [:map
    [:optimization-id :uuid]
    [:round-index :int]
    [:kind {:optional true} :gepa/round-kind]
    [:parent-id {:optional true} :uuid]
    [:component {:optional true} :string]
    [:minibatch {:optional true} [:vector :gepa/minibatch-entry]]
    [:merge-attempted? {:optional true} :boolean]
    [:parent-ids {:optional true} [:vector :uuid]]
    [:ancestor-id {:optional true} :uuid]
    [:components {:optional true} [:vector :gepa/merge-component]]
    [:subsample {:optional true} [:vector :gepa/minibatch-entry]]
    [:parent-subsample-scores {:optional true} [:vector [:vector :double]]]
    [:random-state :gepa/random-state]
    [:sampler {:optional true} :gepa/sampler-state]
    [:started-at :gepa/timestamp]]

   :gepa/candidate-scored
   [:map
    [:optimization-id :uuid]
    [:candidate-id :uuid]
    [:scope [:enum :valset :minibatch :subsample]]
    [:round-index {:optional true} :int]
    [:scores [:map-of :int :double]]
    [:run-ids [:map-of :int :uuid]]
    [:fingerprints [:map-of :int :string]]
    [:metric-calls :int]
    [:scored-at :gepa/timestamp]]

   :gepa/metric-attempt-started
   [:map
    [:optimization-id :uuid]
    [:run-id :uuid]
    [:judge {:optional true} :keyword]
    [:attempt :int]
    [:started-at :gepa/timestamp]]

   :gepa/round-settled
   [:map
    [:optimization-id :uuid]
    [:round-index :int]
    [:outcome [:enum :accepted :rejected :skipped]]
    [:kind {:optional true} :gepa/round-kind]
    [:parent-id {:optional true} :uuid]
    [:parent-ids {:optional true} [:vector :uuid]]
    [:child-id {:optional true} :uuid]
    [:parent-sums {:optional true} [:vector :double]]
    [:merged-sum {:optional true} :double]
    [:perfect? :boolean]
    [:reached-reflection? :boolean]
    [:settled-at :gepa/timestamp]]})

(defschemas commands
  {:gepa/start-optimization
   [:map
    [:metric-descriptor {:optional true} :gepa/metric-descriptor]
    [:optimization-id {:optional true} :uuid]
    [:sheet-id :uuid]
    [:trainset [:vector [:map-of :string :gepa/example-value]]]
    [:valset [:vector [:map-of :string :gepa/example-value]]]
    [:config {:optional true} :map]
    [:inherit-from-previous {:optional true :default true} :boolean]
    [:inherit-from {:optional true} [:maybe :uuid]]]

   :gepa/start-tree-round
   [:map
    [:optimization-id :uuid]
    [:round-index :int]
    [:kind {:optional true} :gepa/round-kind]
    [:parent-id {:optional true} :uuid]
    [:component {:optional true} :string]
    [:minibatch {:optional true} [:vector :gepa/minibatch-entry]]
    [:merge-attempted? {:optional true} :boolean]
    [:parent-ids {:optional true} [:vector :uuid]]
    [:ancestor-id {:optional true} :uuid]
    [:components {:optional true} [:vector :gepa/merge-component]]
    [:subsample {:optional true} [:vector :gepa/minibatch-entry]]
    [:parent-subsample-scores {:optional true} [:vector [:vector :double]]]
    [:random-state :gepa/random-state]
    [:sampler {:optional true} :gepa/sampler-state]]

   :gepa/record-candidate-scores
   [:map
    [:optimization-id :uuid]
    [:candidate-id :uuid]
    [:scope [:enum :valset :minibatch :subsample]]
    [:round-index {:optional true} :int]
    [:scores [:map-of :int :double]]
    [:run-ids [:map-of :int :uuid]]
    [:fingerprints [:map-of :int :string]]
    [:metric-calls :int]]

   :gepa/settle-tree-round
   [:map
    [:optimization-id :uuid]
    [:round-index :int]
    [:outcome [:enum :accepted :rejected :skipped]]
    [:kind {:optional true} :gepa/round-kind]
    [:parent-id {:optional true} :uuid]
    [:parent-ids {:optional true} [:vector :uuid]]
    [:child-id {:optional true} :uuid]
    [:parent-sums {:optional true} [:vector :double]]
    [:merged-sum {:optional true} :double]
    [:perfect? :boolean]
    [:reached-reflection? :boolean]]

   :gepa/complete-tree-optimization
   [:map [:optimization-id :uuid]]

   :gepa/start-metric-attempt
   [:map
    [:optimization-id :uuid]
    [:run-id :uuid]
    [:judge {:optional true} :keyword]
    [:attempt :int]]

   :gepa/create-candidate
   [:map
    [:optimization-id :uuid]
    [:candidate-id :uuid]
    [:instructions [:map-of :string :string]]
    [:parent-ids [:vector [:maybe :uuid]]]
    [:mutation-reason [:maybe :string]]]

   :gepa/record-proposer-call
   [:map
    [:optimization-id :uuid]
    [:parent-candidate-id :uuid]
    [:component :string]
    [:call-id :uuid]
    [:provider :keyword]
    [:model :string]
    [:usage [:map
             [:prompt-tokens :int]
             [:completion-tokens :int]
             [:total-tokens :int]
             [:cost {:optional true} :double]]]
    [:prompt {:optional true} :string]
    [:response :string]
    [:prompt-sha256 {:optional true} :string]
    [:response-sha256 :string]
    [:proposal-tick-id {:optional true} :uuid]
    [:proposal-node-id {:optional true} :uuid]]

   :gepa/record-winner-application
   [:map
    [:optimization-id :uuid]
    [:candidate-id :uuid]
    [:sheet-id :uuid]
    [:source-version :int]
    [:target-version :int]
    [:source-fingerprint :string]
    [:target-fingerprint :string]]

   :gepa/fail-optimization
   [:map
    [:optimization-id :uuid]
    [:error-message :string]]})

(defschemas queries
  {:gepa/get-optimization-progress
   [:map [:optimization-id :uuid]]

   :gepa/get-population
   [:map
    [:optimization-id :uuid]]

   :gepa/get-pareto-frontier
   [:map
    [:optimization-id :uuid]]

   :gepa/get-best-candidate
   [:map
    [:optimization-id :uuid]]

   :gepa/get-continuation
   [:map
    [:optimization-id :uuid]]

   :gepa/list-optimizations
   [:map
    [:sheet-id {:optional true} :uuid]
    [:status {:optional true} [:enum :running :completed :failed]]
    [:limit {:optional true :default 20} :int]]

})

