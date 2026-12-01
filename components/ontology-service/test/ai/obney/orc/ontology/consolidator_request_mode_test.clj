(ns ai.obney.orc.ontology.consolidator-request-mode-test
  "A consolidation's reflection runs in the configured consolidator request
   mode (:marker, :json-schema or :function-calling), else the request mode the
   provider would choose for any model step. The mode is read from the scripted
   provider's received requests; with none configured the reflection workflows
   are exactly those built without the setting."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.orc-service.interface :as orc]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(def ^:private body-reply
  {:capabilities ["c"] :strengths [] :weaknesses []
   :representative-uses ["u"] :avoid-when ["a"] :summary "scripted summary"})

(def ^:private claim-reply {:operations []})

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/crm-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        base-ctx (merge {:event-store event-store :cache cache :tenant-id (random-uuid)
                         :event-pubsub ps
                         :command-registry (cp/global-command-registry)
                         :query-registry (qp/global-query-registry)
                         ::cache-dir cache-dir}
                        overrides)
        processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                        :handler-fn handler-fn :context base-ctx})))
                              {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defn- wire-mode [request]
  (cond (get-in request [:response-format :type]) :strict
        (seq (:tools request)) :function
        :else :marker))

(defn- consolidated-wire-modes
  "Consolidate one target of `target-type` on a scripted provider with the
   context overrides, returning the set of request modes the reflection used."
  [target-type reply overrides]
  (let [provider (keyword (str "crm-" (random-uuid)))
        _ (llm/register-provider! provider {:provider :scripted :reply-fn (fn [_] reply)})
        ctx (create-context (merge {:llm-provider provider} overrides))]
    (try
      (processors/consolidate! ctx target-type (if (= :tree-class target-type) (random-uuid) :crm-node))
      (let [requests (llm/scripted-provider-requests provider)]
        (is (seq requests) "the reflection reached the model")
        (set (map wire-mode requests)))
      (finally (stop-context ctx)))))

(deftest a-node-summary-reflects-in-the-configured-request-mode
  (is (= #{:marker} (consolidated-wire-modes :node-type body-reply
                                             {:ontology-consolidator-output-mode :marker})))
  (is (= #{:function} (consolidated-wire-modes :node-type body-reply
                                               {:ontology-consolidator-output-mode :function-calling}))))

(deftest a-claim-reflection-uses-the-configured-request-mode
  (is (= #{:marker} (consolidated-wire-modes :tree-class claim-reply
                                             {:ontology-consolidator-output-mode :marker}))))

(deftest with-no-request-mode-configured-the-reflection-asks-the-way-any-model-step-does
  (is (= #{:strict} (consolidated-wire-modes :node-type body-reply {})))
  (is (= #{:strict} (consolidated-wire-modes :tree-class claim-reply {}))))

(deftest with-no-request-mode-the-reflection-workflows-are-the-ones-built-without-the-setting
  (doseq [model [nil "model-a"]]
    (is (= (logic/reflection-workflow model) (logic/reflection-workflow model nil)))
    (is (= (logic/claim-reflection-workflow model) (logic/claim-reflection-workflow model nil))))
  (let [names [(:workflow-name (logic/reflection-workflow nil nil))
               (:workflow-name (logic/reflection-workflow nil :marker))
               (:workflow-name (logic/reflection-workflow nil :function-calling))
               (:workflow-name (logic/claim-reflection-workflow nil :marker))]]
    (is (= (count names) (count (set names))) "each request mode owns its own workflow name")))

(defn- request-consolidation! [ctx target-type target-id]
  (cp/process-command
    (assoc ctx :command {:command/name :living-description/request-consolidation
                         :command/id (random-uuid) :command/timestamp (time/now)
                         :target-type target-type :target-id target-id
                         :on-demand? true}))
  (->> (es/read (:event-store ctx) {:types #{:living-description/consolidation-requested}
                                    :tenant-id (:tenant-id ctx)})
       (into [])
       (filter #(= target-id (:target-id %)))
       last
       :event/id))

(defn- await-outcome [ctx rid]
  (let [deadline (+ (System/currentTimeMillis) 20000)]
    (loop []
      (let [outcome (ontology/get-consolidation-outcome ctx rid)]
        (if (or (not= :none (:status outcome)) (> (System/currentTimeMillis) deadline))
          outcome
          (do (Thread/sleep 50) (recur)))))))

(defn- failures-of [ctx rid]
  (->> (es/read (:event-store ctx) {:types #{:living-description/consolidation-failed}
                                    :tenant-id (:tenant-id ctx)})
       (into [])
       (filter #(= rid (:request-id %)))))

(deftest an-invalid-request-mode-ends-the-request-in-one-invalid-setting-outcome
  (doseq [target-type [:node-type :tree-class]]
    (let [provider (keyword (str "crm-" (random-uuid)))
          _ (llm/register-provider! provider {:provider :scripted :reply-fn (fn [_] body-reply)})
          ctx (create-context {:llm-provider provider :ontology-consolidator-output-mode :bogus})
          target (if (= :tree-class target-type) (random-uuid) :crm-node)]
      (try
        (let [rid (request-consolidation! ctx target-type target)
              outcome (await-outcome ctx rid)
              [failure :as failures] (failures-of ctx rid)]
          (is (= :failed (:status outcome)) (str target-type " " (pr-str outcome)))
          (is (= 1 (count failures)) (str target-type " exactly one failure record"))
          (is (= :invalid-setting (:reason failure)))
          (is (= 0 (:attempts failure)))
          (is (str/includes? (str (:error failure)) ":ontology-consolidator-output-mode"))
          (is (str/includes? (str (:error failure)) ":bogus"))
          (is (empty? (llm/scripted-provider-requests provider)) "no model call was made")
          (processors/sweep-orphaned-consolidation-requests! ctx {:older-than-ms 0})
          (is (= 1 (count (failures-of ctx rid))) "the sweep adds no second outcome")
          (is (= 1 (count (:events (ontology/get-consolidation-outcome ctx rid))))))
        (finally (stop-context ctx))))))

(defn- record-legacy-claim!
  "A claim an earlier ORC recorded for a tree class under its earlier event name,
   before the learning ontology existed: a history that is not cut over."
  [ctx target]
  (store-protocol/append
   (:event-store ctx)
   {:tenant-id (:tenant-id ctx)
    :events [(es/->event {:type :ontology/claim-deltas-recorded
                          :tags #{[:claim-target (logic/claim-target-uuid :tree-class target)]}
                          :body {:granularity :tree-class :target-identifier target
                                 :deltas [{:operation :add :kind :capability :content "Reconciles payments."
                                           :episodes [] :from-legacy-corpus true}]
                                 :evidence-event-count 0 :claim-set-version 0
                                 :recorded-at "2026-01-01T00:00:00Z"}})]}))

(deftest an-invalid-request-mode-is-refused-before-the-history-is-cut-over
  (let [provider (keyword (str "crm-" (random-uuid)))
        _ (llm/register-provider! provider {:provider :scripted :reply-fn (fn [_] claim-reply)})
        ctx (create-context {:llm-provider provider :ontology-consolidator-output-mode :bogus})
        target (random-uuid)
        cut-over-calls (atom 0)
        real-cut-over commands/cut-over!]
    (try
      (record-legacy-claim! ctx target)
      (with-redefs [commands/cut-over! (fn [c] (swap! cut-over-calls inc) (real-cut-over c))]
        (processors/consolidate! ctx :tree-class target))
      (let [read-type (fn [t] (into [] (es/read (:event-store ctx) {:types #{t} :tenant-id (:tenant-id ctx)})))
            failures (read-type :living-description/consolidation-failed)]
        (is (= [:invalid-setting] (mapv :reason failures)))
        (is (= [0] (mapv :attempts failures)))
        (is (empty? (read-type :living-description/consolidation-skipped))
            "an invalid setting is a failure, not a :history-not-cut-over skip")
        (is (zero? @cut-over-calls) "the history is not replayed for a refused setting")
        (is (empty? (read-type :living-description/learning-history-replayed))
            "no replay marker or batch was appended")
        (is (empty? (llm/scripted-provider-requests provider)) "no model call was made"))
      (finally (stop-context ctx)))))
