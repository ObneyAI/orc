(ns ai.obney.orc.ontology.reflection-workflow-identity-test
  "Every distinct reflection definition owns its own workflow, so building or
   running one never rebuilds the sheet another consolidation is executing."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.orc-service.interface :as orc]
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

(def ^:private reply
  {:operations [{:operation :add :kind :capability :content "c"}]})

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/rwi-test-" (random-uuid))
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

(defmacro ^:private with-ctx [[ctx] & body]
  `(let [provider# (keyword (str "rwi-" (random-uuid)))
         _# (llm/register-provider! provider# {:provider :scripted :reply-fn (fn [_#] reply)})
         ~ctx (create-context {:llm-provider provider#})]
     (try ~@body (finally (stop-context ~ctx)))))

(defn- cmd! [ctx command]
  (cp/process-command
    (assoc ctx :command (assoc command
                               :command/id (random-uuid)
                               :command/timestamp (time/now)))))

(defn- all-events [ctx types]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types types})))

(defn- name-of [wf] (:workflow-name wf))

(deftest distinct-reflection-definitions-have-distinct-workflow-names
  (let [names [(name-of (logic/claim-reflection-workflow nil))
               (name-of (logic/claim-reflection-workflow "model-a"))
               (name-of (logic/claim-reflection-workflow "model-b"))
               (name-of (logic/claim-reflection-workflow "model-a" nil :workflow))
               (name-of (logic/claim-reflection-workflow "model-a" nil :node-type))]]
    (is (= (count names) (count (set names))) (pr-str names))))

(deftest the-same-reflection-definition-keeps-one-name
  (is (= (name-of (logic/claim-reflection-workflow "model-a" nil :workflow))
         (name-of (logic/claim-reflection-workflow "model-a" nil :workflow))))
  (is (= (name-of (logic/claim-reflection-workflow "model-a"))
         (name-of (logic/claim-reflection-workflow "model-a")))))

(deftest distinct-definitions-build-distinct-sheets-and-rebuilding-one-is-a-no-op
  (with-ctx [ctx]
    (let [defs [(logic/claim-reflection-workflow nil)
                (logic/claim-reflection-workflow "model-a")
                (logic/claim-reflection-workflow "model-a" nil :workflow)]
          sheets (mapv #(orc/build-workflow! ctx %) defs)
          events-after-first (count (all-events ctx nil))
          again (mapv #(orc/build-workflow! ctx %) defs)]
      (is (= (count sheets) (count (set sheets))) "one sheet per definition")
      (is (= sheets again) "building the same definition again returns the same sheet")
      (is (= events-after-first (count (all-events ctx nil)))
          "building the same definitions again appends no events"))))

(defn- settle [pred timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (or (pred)
          (when (< (System/currentTimeMillis) deadline)
            (Thread/sleep 25)
            (recur))))))

(def ^:private iterations 20)

(defn- judge-a-run!
  "One run of a node of `node-type` with one substantive judge score against it, so the claims
   a consolidation proposes over it are grounded."
  [ctx node-type]
  (let [sheet-id (random-uuid) tick-id (random-uuid)]
    (cmd! ctx {:command/name :sheet/complete-node-execution
               :sheet-id sheet-id :tick-id tick-id :node-id (random-uuid)
               :node-type node-type :status :success :writes {} :duration-ms 100})
    (cmd! ctx {:command/name :evaluation/record-judge-score
               :sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
               :judge-name "verified-work" :judge-config {} :score 0.8
               :feedback "The execution preserved the verified evidence and its supporting source."
               :dimensions []})))

(deftest overlapping-consolidations-on-two-models-each-land-a-description
  (with-ctx [ctx]
    (cmd! ctx {:command/name :living-description/set-consolidation-budget
               :target-type :node-type :budget 100000})
    (let [outcomes
          (doall
            (for [i (range iterations)]
              (let [node-c (keyword (str "rwi-c-" i))
                    node-a (keyword (str "rwi-a-" i))
                    node-b (keyword (str "rwi-b-" i))
                    _ (doseq [node [node-a node-b node-c]] (judge-a-run! ctx node))
                    run (fn [model target-type target-id]
                          (future
                            (try (processors/consolidate!
                                   (assoc ctx :ontology-consolidator-model model)
                                   target-type target-id)
                                 :ok
                                 (catch Throwable t t))))
                    futs [(run "model-a" :node-type node-a)
                          (run "model-a" :node-type node-c)
                          (run "model-b" :node-type node-b)]
                    deadline (+ (System/currentTimeMillis) 20000)
                    results (mapv #(deref % (max 1 (- deadline (System/currentTimeMillis))) :timeout) futs)
                    landed? (settle #(and (ontology/get-description ctx :node-type node-a)
                                          (ontology/get-description ctx :node-type node-b)
                                          (ontology/get-description ctx :node-type node-c))
                                    20000)]
                {:iteration i :results results :landed? (boolean landed?)})))
          failures (all-events ctx #{:living-description/consolidation-failed})]
      (is (every? #(= [:ok :ok :ok] (:results %)) outcomes) (pr-str (remove #(= [:ok :ok :ok] (:results %)) outcomes)))
      (is (every? :landed? outcomes) (pr-str (remove :landed? outcomes)))
      (is (empty? failures) (pr-str (map #(select-keys % [:target-type :reason :error]) failures))))))
