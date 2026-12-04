(ns ai.obney.orc.ontology.ev5b-unlanded-source-exit-regression-test
  "DET-E2E-226 propagated RED for reactive unreconciled-Source exit classification.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.

   Stable obligation:
   - rule-success.FailRunOnUnlandedSource"
  (:require [ai.obney.grain.event-store-v3.interface.schemas :as event-store-schema]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev5b-terminal-exit-evaluation-dispatch-regression-test
             :as dispatch]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m]))

(def dispatch-event :ontology/evolution-exit-evaluated)
(def terminal-event :ontology/evolution-run-terminal)

(def classification-keys
  [:lifecycle :outcome :termination-reason :failed-stage :completed-at])

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- without-store-envelope [event]
  (dissoc event :event/id :event/timestamp))

(defn- events-after [prior-event-ids events]
  (filterv #(not (contains? prior-event-ids (:event/id %))) events))

(defn- owning-transactions [events event-id]
  (filterv #(and (= :grain/tx (:event/type %))
                 (contains? (:event-ids %) event-id))
           events))

(defn- event-position [events event-id]
  (first
   (keep-indexed (fn [index event]
                   (when (= event-id (:event/id event)) index))
                 events)))

(defn- exit-classification-processors []
  (into []
        (filter (fn [[_ {:keys [topics]}]]
                  (contains? (set topics) dispatch-event)))
        @tp/processor-registry*))

(defn- start-exit-classification-processor! [ctx [processor-name config]]
  (tp/start {:event-pubsub (:event-pubsub ctx)
             :topics (:topics config)
             :handler-fn (:handler-fn config)
             :processor-name processor-name
             :context (dissoc ctx :processors)}))

(deftest unreconciled-source-pass-is-classified-after-durable-exit-dispatch
  (testing "a named Grain processor classifies the persisted dispatch in a later transaction"
    (let [raw-ctx (h/create-async-test-context)
          exit-processors (exit-classification-processors)
          ;; The ordinary async harness starts every registered processor. Stop
          ;; only this trigger before producing it so DET225's synchronous
          ;; boundary can be inspected without racing its later consumer.
          _ (doseq [[processor-name _] exit-processors]
              (tp/stop (get-in raw-ctx [:processors processor-name])))
          ctx (update raw-ctx :processors
                      #(apply dissoc % (map first exit-processors)))
          restarted-processor (atom nil)]
      (try
        (#'dispatch/publish-canonical! ctx)
        (let [ontology-id (#'dispatch/create-ontology! ctx)
              run-id (random-uuid)
              execution
              (ontology/run-evolution!
               ctx (#'dispatch/request ontology-id run-id))
              before (ontology/get-evolver-run ctx run-id)
              trace-id (:execution-trace-id before)
              tick-before (orc/get-tick ctx trace-id)
              passes-before (ontology/get-source-passes ctx run-id)
              all-before (vec (h/read-all-events ctx))
              prior-event-ids (into #{} (map :event/id) all-before)
              result (ontology/evaluate-evolution-exit! ctx run-id)
              returned-events (vec (:events result))
              returned-dispatches (events-of-type returned-events dispatch-event)
              returned-dispatch (first returned-dispatches)
              all-immediate (vec (h/read-all-events ctx))
              immediate-delta (events-after prior-event-ids all-immediate)
              durable-dispatches (events-of-type immediate-delta dispatch-event)
              durable-dispatch (first durable-dispatches)
              immediate-terminals (events-of-type immediate-delta terminal-event)
              dispatch-transactions
              (owning-transactions immediate-delta (:event/id durable-dispatch))
              dispatch-transaction (first dispatch-transactions)
              immediate (ontology/get-evolver-run ctx run-id)
              tick-immediate (orc/get-tick ctx trace-id)
              dispatch-schema (get @schema-util/registry* dispatch-event)]
          ;; Preserve the exact public producer and projected premises accepted
          ;; by DET225. This is a real pending Source pass, not an absent stage.
          (is (= :success (:status execution)))
          (is (= :running (:lifecycle before)))
          (is (= :completed (:status tick-before)))
          (is (= :success (:root-status tick-before)))
          (is (= [:pending] (mapv :outcome passes-before))
              "the Source pass exists but has not successfully reconciled")
          (is (not-any? #(= :confirmed (:confidence %))
                        (:fragmentation-findings before))
              "no confirmed Fragmentation finding outranks the Source cause")

          ;; DET225 remains the complete synchronous command contract: the
          ;; caller supplies only run identity and receives one appendable
          ;; dispatch, while Grain persists that fact alone in its first tx.
          (is (nil? (::anom/category result)) (pr-str result))
          (is (= 1 (count returned-events)) (pr-str returned-events))
          (is (= 1 (count returned-dispatches)) (pr-str returned-events))
          (is (not-any? #(contains? returned-dispatch %)
                        [:event/id :event/timestamp]))
          (is (some? dispatch-schema))
          (is (m/validate dispatch-schema returned-dispatch)
              (pr-str (m/explain dispatch-schema returned-dispatch)))
          (is (= {dispatch-event 1 :grain/tx 1}
                 (frequencies (mapv :event/type immediate-delta)))
              (str "the synchronous boundary persists only its dispatch and "
                   "single transaction envelope: " (pr-str immediate-delta)))
          (is (m/validate ::event-store-schema/event durable-dispatch)
              (pr-str (m/explain ::event-store-schema/event durable-dispatch)))
          (is (= returned-dispatch
                 (without-store-envelope durable-dispatch)))
          (is (= 1 (count dispatch-transactions)) (pr-str immediate-delta))
          (is (= #{(:event/id durable-dispatch)}
                 (:event-ids dispatch-transaction))
              "the public command's first transaction owns only its dispatch")
          (is (empty? immediate-terminals)
              "classification is not folded into the public command append")
          (is (empty? (select-keys returned-dispatch classification-keys))
              "the caller and dispatch fact author no classification")
          (is (= before immediate)
              "the dispatch leaves the complete Evolution projection unchanged")
          (is (= tick-before tick-immediate)
              "the synchronous exit dispatch does not rewrite the linked Tick")

          ;; Select by the durable trigger topic rather than by an implementation
          ;; function. Starting the named Grain processor exercises its standard
          ;; catch-up path over the already-persisted dispatch.
          (is (= 1 (count exit-processors))
              (str "expected one registered Grain processor for " dispatch-event
                   ", found " (mapv first exit-processors)))
          (when (= 1 (count exit-processors))
            (reset! restarted-processor
                    (start-exit-classification-processor!
                     ctx (first exit-processors)))
            (let [settled?
                  (h/settle-until!
                   #(= :terminal
                       (:lifecycle (ontology/get-evolver-run ctx run-id)))
                   :timeout-ms 5000)
                  all-final (vec (h/read-all-events ctx))
                  final-delta (events-after prior-event-ids all-final)
                  final-dispatches (events-of-type final-delta dispatch-event)
                  durable-terminals (events-of-type final-delta terminal-event)
                  durable-terminal (first durable-terminals)
                  terminal-transactions
                  (owning-transactions final-delta (:event/id durable-terminal))
                  terminal-transaction (first terminal-transactions)
                  terminal-schema (get @schema-util/registry* terminal-event)
                  after (ontology/get-evolver-run ctx run-id)
                  tick-after (orc/get-tick ctx trace-id)]
              (is settled? "the real Grain processor must reach terminal projection")
              (is (= 1 (count final-dispatches)) (pr-str final-delta))
              (is (= 1 (count durable-terminals)) (pr-str final-delta))
              (is (= {:run-id run-id
                      :execution-trace-id trace-id
                      :execution-id trace-id
                      :lifecycle :terminal
                      :outcome :partial
                      :termination-reason :unreconciled-source
                      :failed-stage nil}
                     (select-keys durable-terminal
                                  [:run-id :execution-trace-id :execution-id
                                   :lifecycle :outcome :termination-reason
                                   :failed-stage])))
              (is (string? (:completed-at durable-terminal)))
              (is (some? terminal-schema))
              (is (m/validate terminal-schema
                              (without-store-envelope durable-terminal))
                  (pr-str
                   (m/explain terminal-schema
                              (without-store-envelope durable-terminal))))
              (is (m/validate ::event-store-schema/event durable-terminal)
                  (pr-str
                   (m/explain ::event-store-schema/event durable-terminal)))
              (is (contains? (:event/tags durable-terminal)
                             [:evolution-run run-id]))
              (is (contains? (:event/tags durable-terminal) [:tick trace-id]))
              (is (= 1 (count terminal-transactions)) (pr-str final-delta))
              (is (= #{(:event/id durable-terminal)}
                     (:event-ids terminal-transaction))
                  "the server-owned classification command owns only Terminal")
              (is (and dispatch-transaction terminal-transaction
                       (not= (:event/id dispatch-transaction)
                             (:event/id terminal-transaction))
                       (< (event-position all-final
                                          (:event/id dispatch-transaction))
                          (event-position all-final
                                          (:event/id terminal-transaction))))
                  "Terminal is persisted by a distinct, later transaction")
              (is (= (assoc before
                            :lifecycle :terminal
                            :outcome :partial
                            :termination-reason :unreconciled-source
                            :failed-stage nil
                            :completed-at (:completed-at durable-terminal))
                     after)
                  "raw history and public projection agree on only Terminal")
              (is (= (:completed-at durable-terminal) (:completed-at after)))
              (is (= tick-before tick-after)
                  "reactive classification never rewrites the linked Tick"))))
        (finally
          (when-let [processor @restarted-processor]
            (tp/stop processor))
          (h/stop-async-context ctx))))))
