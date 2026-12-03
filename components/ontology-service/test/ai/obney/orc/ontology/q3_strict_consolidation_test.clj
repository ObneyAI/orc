(ns ai.obney.orc.ontology.q3-strict-consolidation-test
  "Q3: the consolidation reply is a declared structured output that ORC's
   strict reply mode carries, and ORC decodes none of it by hand. Strengths and
   weaknesses arrive as typed entries; a string in their place is a contract
   failure, never decoded. The reflection instruction describes the declared
   fields, and the model is not asked for what assembly derives. The evidence
   verifier answers one closed enum field. Every test drives the real workflow
   through the scripted provider."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.llm.interface :as llm]
            [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/q3-strict-test-" (random-uuid))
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

(defmacro ^:private with-scripted [[ctx provider reply & [overrides]] & body]
  `(let [~provider (keyword (str "q3-" (random-uuid)))
         _# (llm/register-provider! ~provider {:provider :scripted :reply-fn (fn [_#] ~reply)})
         ~ctx (create-context (merge {:llm-provider ~provider} ~overrides))]
     (try ~@body (finally (stop-context ~ctx)))))

(defn- operations-reply [operations]
  {:operations operations})

(def ^:private add-operation
  {:operation :add :kind :strength :content "bounds the fan-out of a map"
   :context-guard "the items are independent" :recommendation "[:map-each {:max-concurrency 3}]"})

(defn- events-of [ctx type]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types #{type}})))

(defn- judge-a-run!
  "One run of a node of `node-type` with one substantive judge score against it, so the
   claims a consolidation proposes over it are grounded."
  [ctx node-type]
  (let [sheet-id (random-uuid) tick-id (random-uuid)]
    (cp/process-command
      (assoc ctx :command {:command/name :sheet/complete-node-execution
                           :command/id (random-uuid) :command/timestamp (time/now)
                           :sheet-id sheet-id :tick-id tick-id :node-id (random-uuid)
                           :node-type node-type :status :success :writes {} :duration-ms 100}))
    (cp/process-command
      (assoc ctx :command {:command/name :evaluation/record-judge-score
                           :command/id (random-uuid) :command/timestamp (time/now)
                           :sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
                           :judge-name "verified-work" :judge-config {} :score 0.8
                           :feedback "The execution preserved the verified evidence and its supporting source."
                           :dimensions []}))))

(defn- consolidate! [ctx]
  (judge-a-run! ctx :q3-node)
  (processors/consolidate! ctx :node-type :q3-node))

(deftest a-typed-reply-is-stored-as-it-arrived
  (doseq [mode [nil :marker :function-calling :json-schema]]
    (with-scripted [ctx provider (operations-reply [add-operation])
                    (when mode {:ontology-consolidator-output-mode mode})]
      (consolidate! ctx)
      (let [claims (ontology/get-claims ctx :node-type :q3-node)]
        (is (= 1 (count (events-of ctx :living-description/claim-deltas-recorded))) (str mode))
        (is (= [(select-keys add-operation [:kind :content :context-guard :recommendation])]
               (mapv #(select-keys % [:kind :content :context-guard :recommendation]) claims))
            (str mode))))))

(deftest a-string-in-place-of-the-entries-is-a-contract-failure-never-decoded
  (doseq [[mode wrong] [[nil (json/generate-string [add-operation])]
                        [:json-schema (pr-str [add-operation])]
                        [:function-calling (json/generate-string [add-operation])]
                        [:marker (pr-str [add-operation])]
                        [:marker "not a vector"]]]
    (with-scripted [ctx provider (operations-reply wrong)
                    (when mode {:ontology-consolidator-output-mode mode})]
      (consolidate! ctx)
      (is (empty? (events-of ctx :living-description/claim-deltas-recorded))
          (str mode " " (pr-str wrong) ": nothing is stored"))
      (is (= 1 (count (events-of ctx :living-description/consolidation-failed)))
          (str mode " " (pr-str wrong) ": the failure is recorded")))))

(deftest nothing-in-ontology-decodes-a-description-reply-by-hand
  (is (nil? (resolve 'ai.obney.orc.ontology.core.logic/parse-vector-of-maps))))

(deftest the-model-is-not-asked-for-what-assembly-derives
  (with-scripted [ctx provider (operations-reply [add-operation])]
    (consolidate! ctx)
    (let [request (first (llm/scripted-provider-requests provider))
          schema (get-in request [:response-format :json_schema :schema])
          operation-keys (set (keys (get-in schema [:properties "operations" :items :properties])))]
      (is (= #{"operation" "target-claim" "kind" "content" "context-guard" "recommendation"} operation-keys)
          "an operation names no confidence, no episode, no timestamp and no evidence count: the system supplies them")
      (is (= (set (map name logic/derived-principle-entry-keys))
             #{"pattern-reads" "pattern-writes" "pattern-outputs" "verdict-corroborations"})))))

(deftest the-reflection-instruction-describes-the-declared-fields-in-every-mode
  (doseq [instruction [@#'logic/reflection-instruction @#'logic/workflow-reflection-instruction]]
    (doseq [field [":capabilities" ":strengths" ":weaknesses" ":representative-uses" ":avoid-when" ":summary"]]
      (is (str/includes? instruction field) field))
    (testing "no field the reply does not declare, and no EDN example"
      (is (not (str/includes? instruction ":version")))
      (is (not (str/includes? instruction ":consolidated-from-event-count")))
      (is (not (str/includes? instruction ":description-body")))
      (is (not (str/includes? instruction "EXAMPLE OUTPUT"))))))

;; --- evidence verifier ---

(defn- verify [ctx] (logic/default-explanation-verifier ctx {:explanation "cites section 4.2"}))

(deftest the-verifier-asks-for-one-closed-enum-field-in-strict-mode
  (with-scripted [ctx provider {:grounded-verdict "true"}]
    (is (true? (verify ctx)))
    (let [request (first (llm/scripted-provider-requests provider))
          schema (get-in request [:response-format :json_schema :schema])]
      (is (= "json_schema" (get-in request [:response-format :type])))
      (is (nil? (:tools request)) "no forced function call")
      (is (false? (:additionalProperties schema)))
      (is (= ["grounded-verdict"] (:required schema)))
      (is (= ["true" "false"] (get-in schema [:properties "grounded-verdict" :enum]))))))

(deftest the-verifier-reads-the-enum-and-fails-closed-on-anything-else
  (with-scripted [ctx provider {:grounded-verdict "false"}]
    (is (false? (verify ctx))))
  (with-scripted [ctx provider {:grounded-verdict "Verdict: true, because section 4.2 is cited"}]
    (is (false? (verify ctx)) "prose breaks the contract; the verifier fails closed")))
