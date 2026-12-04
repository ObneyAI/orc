(ns ai.obney.orc.ontology.ld2-unrepresentable-run-test
  "LD-2 (spec invariant BoundedReflectionEvidence) — a chosen run whose
   recorded values the model call cannot carry.

   Spec, VERBATIM: \"A chosen run whose recorded values cannot be sent to the
   model as they are is left out whole and recorded, by the same rule the
   model call applies.\"

   The model call refuses an input it cannot represent losslessly (a map keyed
   by a uuid, a number or a vector, for example). A chosen run that holds such a
   recorded value still fits the run's declared schema, so without the rule the
   whole reflection fails on input identity. Runs are real: a code workflow
   executed through `orc/execute`; the consolidation is requested through
   `:living-description/request-consolidation`; the reflection model is the
   scripted provider, whose captured requests are the reflection's inputs."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.orc-service.interface :as orc]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

(def ^:private keyed-id #uuid "11111111-2222-3333-4444-555555555555")

(defn plain [{:keys [inputs]}] {:answer (str "OUT " (:question inputs))})

(defn keyed [{:keys [inputs]}] {:answer {keyed-id (str "KEYED-OUT " (:question inputs))}})

(def ^:private reply
  {:capabilities ["c"] :strengths [] :weaknesses []
   :representative-uses ["u"] :avoid-when ["a"] :summary "s"})

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/ld2-unrep-test-" (random-uuid))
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

(defn- cmd! [ctx command]
  (cp/process-command
    (assoc ctx :command (assoc command
                               :command/id (random-uuid)
                               :command/timestamp (time/now)))))

(defn- quiet-thresholds! [ctx]
  (doseq [target-type [:node-type :node-instance :tree-fingerprint :tree-class]]
    (cmd! ctx {:command/name :living-description/set-consolidation-threshold
               :target-type target-type :threshold 1000000})))

(defn- await-pred [f timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (or (f)
          (when (< (System/currentTimeMillis) deadline)
            (Thread/sleep 50)
            (recur))))))

(def ^:private plain-workflow
  (orc/workflow "ld2-unrep-plain"
    (orc/blackboard {:question :string :answer :string})
    (orc/code "answer-it" :fn "ai.obney.orc.ontology.ld2-unrepresentable-run-test/plain"
              :reads [:question] :writes [:answer])))

(def ^:private keyed-workflow
  (orc/workflow "ld2-unrep-keyed"
    (orc/blackboard {:question :string :answer [:map-of :uuid :string]})
    (orc/code "answer-it" :fn "ai.obney.orc.ontology.ld2-unrepresentable-run-test/keyed"
              :reads [:question] :writes [:answer])))

(defn- seed-run! [ctx sheet-id question score]
  (let [result (orc/execute ctx sheet-id {:question question})
        node-trace (first (:node-trace result))
        run {:sheet-id sheet-id :tick-id (:trace-id result)
             :node-id (:node-id node-trace) :question question}]
    (is (= :success (:status result)) "the seeded run succeeded")
    (cmd! ctx {:command/name :evaluation/record-judge-score
               :sheet-id sheet-id :node-id (:node-id run) :tick-id (:tick-id run)
               :judge-name "outcome" :judge-config {} :score score
               :feedback (str "judge feedback " score) :dimensions []})
    run))

(defn- request-text [provider]
  (->> (llm/scripted-provider-requests provider)
       (mapcat :messages)
       (map (fn [m] (let [c (:content m)]
                      (if (string? c) c (apply str (keep :text c))))))
       (str/join "\n")))

(deftest a-chosen-run-keyed-by-a-uuid-is-left-out-whole-and-recorded-and-the-reflection-runs
  (let [provider (keyword (str "ld2-unrep-" (random-uuid)))
        _ (llm/register-provider! provider {:provider :scripted :reply-fn (fn [_] reply)})
        ctx (create-context {:llm-provider provider})]
    (try
      (quiet-thresholds! ctx)
      (cmd! ctx {:command/name :living-description/set-learning-run-selection
                 :failed 0 :lowest-scored 1 :highest-scored 1 :recent 0 :on-demand? true})
      (let [plain-id (orc/build-workflow! ctx plain-workflow)
            keyed-wf (orc/build-workflow! ctx keyed-workflow)
            low (seed-run! ctx keyed-wf "KEYED-QUESTION" 0.1)
            high (seed-run! ctx plain-id "PLAIN-QUESTION" 0.9)]
        (cmd! ctx {:command/name :living-description/request-consolidation
                   :target-type :node-type :target-id :leaf :on-demand? true})
        (is (await-pred #(seq (llm/scripted-provider-requests provider)) 30000)
            "the reflection ran with the runs the model call can carry")
        (let [text (request-text provider)]
          (testing "the run the model call can carry is sent whole"
            (is (str/includes? text "PLAIN-QUESTION"))
            (is (str/includes? text "OUT PLAIN-QUESTION")))
          (testing "the run it cannot carry is left out whole: no part of it is sent"
            (is (not (str/includes? text "KEYED-OUT")))
            (is (not (str/includes? text (str keyed-id))))))
        (testing "the reflection did not fail on input identity"
          (is (empty? (into [] (es/read (:event-store ctx)
                                        {:types #{:living-description/consolidation-failed}
                                         :tenant-id (:tenant-id ctx)})))))
        (testing "the left-out run is recorded with its reason, identity and class, never its value"
          (let [[entry :as entries] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf)
                [left-out] (:excluded-runs entry)]
            (is (= 1 (count entries)))
            (is (= 2 (:chosen-run-count entry)))
            (is (= 1 (:chosen-runs-included entry)))
            (is (= 1 (:chosen-runs-excluded entry)))
            (is (= 0 (:excluded-count entry)) "every run still contributed facts")
            (is (= :values-not-representable (:reason left-out)))
            (is (= :lowest-scored (:class left-out)))
            (is (= (:tick-id low) (:tick-id left-out)))
            (is (not (str/includes? (pr-str entry) "KEYED-OUT")))
            (is (not= (:tick-id high) (:tick-id left-out))))))
      (finally (stop-context ctx)))))

(deftest gather-leaves-the-unrepresentable-run-out-and-keeps-the-rest
  (let [provider (keyword (str "ld2-unrep-" (random-uuid)))
        _ (llm/register-provider! provider {:provider :scripted :reply-fn (fn [_] reply)})
        ctx (create-context {:llm-provider provider})]
    (try
      (quiet-thresholds! ctx)
      (cmd! ctx {:command/name :living-description/set-learning-run-selection
                 :failed 0 :lowest-scored 1 :highest-scored 1})
      (let [keyed-wf (orc/build-workflow! ctx keyed-workflow)
            plain-id (orc/build-workflow! ctx plain-workflow)
            _ (seed-run! ctx keyed-wf "KEYED-QUESTION" 0.1)
            high (seed-run! ctx plain-id "PLAIN-QUESTION" 0.9)
            ev (processors/gather-learning-evidence ctx :node-type :leaf)]
        (is (= 2 (count (:recent-events ev))) "both runs contribute facts")
        (is (= [(:tick-id high)] (mapv #(get-in % [:run :tick-id]) (:learning-runs ev))))
        (is (= [:values-not-representable] (mapv :reason (:excluded-runs ev)))))
      (finally (stop-context ctx)))))
