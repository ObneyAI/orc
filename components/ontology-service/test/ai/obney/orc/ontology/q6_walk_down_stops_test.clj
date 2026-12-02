(ns ai.obney.orc.ontology.q6-walk-down-stops-test
  "Q6 (`DeferralIsVisible`): during walk-down a matched class is already
   assigned. When the reranker fails while choosing among its children (it
   times out, returns nothing, or its ranking is unusable), the descent stops
   at the deepest class already matched, the classification records the stop
   and the failure, and nothing is minted. Only children judged and found
   below the threshold mint a new leaf. A failure at the top level, before
   anything is matched, still defers."
  (:require [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.llm.interface :as llm]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/q6-walk-down-test-" (random-uuid))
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

(defmacro ^:private with-scripted [[ctx reply] & body]
  `(let [provider# (keyword (str "q6-" (random-uuid)))
         _# (llm/register-provider! provider# {:provider :scripted :reply-fn (fn [_#] ~reply)})
         ~ctx (create-context {:llm-provider provider#})]
     (try ~@body (finally (stop-context ~ctx)))))

(def ^:private targets
  ["seed:tree:SequentialPipeline" #uuid "00000000-c1c1-4001-b005-d0c0a0a0a0a5"
   "seed:tree:ParallelIndependent"])

(defn- rows [ts]
  (vec (map-indexed
        (fn [i t]
          (let [{:keys [document-ids document-metadatas]}
                (logic/build-document-collection
                 [{:granularity :tree-class :target-id t :body {:summary (str "Class " i)}
                   :recorded-at "2026"}])]
            {:content (str "Class " i) :score (- 450.0 i) :rank (inc i)
             :document-id (first document-ids)
             :document-metadata (update (first document-metadatas) :target-id logic/search-target-id)}))
        ts)))

(defn- entry [position fitness]
  {:position position :reasoning (str "why " position) :fitness_score fitness
   :domain_reasoning "the gap" :domain_coverage :unknown})

(defn- reply [& entries]
  {:domain_description "Scaling a tested recipe to another batch size."
   :domain_label "recipe-batch-scaling"
   :ranked (vec entries)})

(def ^:private top-id (logic/coerce-to-uuid (first targets)))
(def ^:private depth-1 #uuid "11111111-0000-0000-0000-000000000001")
(def ^:private depth-2 #uuid "11111111-0000-0000-0000-000000000002")

(defn- kids [& ids]
  (mapv (fn [t] {:target-id t :scope :tree-class :description {:summary (str "Child " t)}}) ids))

(defn- tree
  "top-id -> [depth-1]; depth-1 -> [depth-2]; depth-2 is a leaf."
  [_ parent]
  (condp = parent
    top-id (kids depth-1)
    depth-1 (kids depth-2)
    []))

(def ^:private timeout-marker (with-meta [] {:rerank-timeout? true}))

(defn- script-calls
  "Redef the reranker so call n (1-based) behaves as (get plan n); a `:real`
   entry delegates to the real reranker (the scripted provider's reply)."
  [plan f]
  (let [real logic/reranker-rerank!
        n (atom 0)]
    (with-redefs [logic/reranker-rerank!
                  (fn [ctx opts]
                    (let [step (get plan (dec (swap! n inc)) :real)]
                      (if (= :real step) (real ctx opts) step)))]
      (f))))

(defn- classify [ctx walk-down?]
  (with-redefs [queries/recall-descriptions (fn [_ _] (rows targets))
                logic/get-tree-class-children tree]
    (ontology/classify-task ctx {:task-signature "Scale the recipe and list every quantity"
                                 :threshold 0.4 :specificity-threshold 0.99
                                 :walk-down? walk-down?})))

(defn- stop-of [result] (:walk-down-stopped result))

(deftest a-timeout-among-the-children-of-a-depth-1-class-stops-there
  (with-scripted [ctx (reply (entry 1 0.5))]
    (let [result (script-calls [:real :real timeout-marker] #(classify ctx true))]
      (is (= :matched (:outcome result)))
      (is (= depth-1 (:assigned-tree-id result)))
      (is (false? (:was-fresh-mint? result)) "nothing is minted")
      (is (= :walk-down (:assigned-via result)))
      (is (= depth-1 (:at (stop-of result))))
      (is (= {:reason :timeout} (:failure (stop-of result))))
      (is (str/includes? (:reasoning result) "timed out")))))

(deftest a-nil-result-among-the-children-stops-there
  (with-scripted [ctx (reply (entry 1 0.5))]
    (let [result (script-calls [:real :real nil] #(classify ctx true))]
      (is (= :matched (:outcome result)))
      (is (= depth-1 (:assigned-tree-id result)))
      (is (false? (:was-fresh-mint? result)))
      (is (= {:reason :no-result} (:failure (stop-of result)))))))

(deftest an-unusable-ranking-during-walk-down-stops-at-the-matched-class
  (with-scripted [ctx (reply (entry 1 0.5))]
    (let [bad (with-meta [] {:rerank-invalid {:reason :position-out-of-range :positions [9]
                                              :offered 1 :out-of-range [9] :duplicates []}})
          result (script-calls [:real :real bad] #(classify ctx true))]
      (is (= :matched (:outcome result)) "the classification does not defer")
      (is (= depth-1 (:assigned-tree-id result)))
      (is (false? (:was-fresh-mint? result)))
      (is (= :position-out-of-range (-> result stop-of :failure :reason))))))

(deftest a-failure-among-the-children-of-the-top-match-stops-at-the-top-match
  (with-scripted [ctx (reply (entry 1 0.5))]
    (let [result (script-calls [:real timeout-marker] #(classify ctx true))]
      (is (= :matched (:outcome result)))
      (is (= top-id (:assigned-tree-id result)))
      (is (= :match (:assigned-via result)))
      (is (false? (:was-fresh-mint? result)))
      (is (= top-id (:at (stop-of result))))
      (is (= {:reason :timeout} (:failure (stop-of result)))))))

(deftest children-judged-below-the-threshold-at-depth-still-mint-a-fresh-leaf
  (with-scripted [ctx (reply (entry 1 0.5))]
    (let [real logic/reranker-rerank!
          n (atom 0)
          result (with-redefs [logic/reranker-rerank!
                               (fn [c o]
                                 (if (<= (swap! n inc) 2)
                                   (real c o)
                                   (with-meta [{:document-id (str depth-2) :fitness-score 0.2
                                                :reasoning "no"}] {})))]
                   (classify ctx true))]
      (is (= :matched (:outcome result)))
      (is (true? (:was-fresh-mint? result)))
      (is (= :mint (:assigned-via result)))
      (is (nil? (stop-of result))))))

(deftest a-top-level-rerank-failure-still-defers-with-nothing-assigned
  (with-scripted [ctx (reply)]
    (let [result (classify ctx true)]
      (is (= :uncertain (:outcome result)))
      (is (nil? (:assigned-tree-id result)))
      (is (not (:was-fresh-mint? result)))
      (is (nil? (stop-of result))))))

(deftest the-stop-is-countable-on-the-classified-event
  (with-scripted [ctx (reply (entry 1 0.5))]
    (let [result (script-calls [:real :real timeout-marker] #(classify ctx true))
          tick (random-uuid)
          out (cp/process-command
               (assoc ctx :command
                      (cond-> {:command/name :classification/assign-task-class
                               :command/id (random-uuid)
                               :command/timestamp (time/now)
                               :source-sheet-id (random-uuid)
                               :source-tick-id tick
                               :source-node-id (random-uuid)
                               :assigned-tree-id (:assigned-tree-id result)
                               :confidence (:confidence result)
                               :top-candidates []
                               :reasoning (:reasoning result)
                               :was-fresh-mint? (:was-fresh-mint? result)
                               :assigned-via (:assigned-via result)
                               :outcome (:outcome result)}
                        (:walk-down-stopped result)
                        (assoc :walk-down-stopped (:walk-down-stopped result)))))
          events (into [] (es/read (:event-store ctx)
                                   {:tenant-id (:tenant-id ctx)
                                    :types #{:classification/task-classified}}))]
      (is (nil? (:grain/anomaly out)) (pr-str (dissoc out :command)))
      (is (nil? (:cognitect.anomalies/category out)) (pr-str (dissoc out :command)))
      (is (= 1 (count events)) (pr-str (dissoc out :command)))
      (is (= {:at depth-1 :failure {:reason :timeout}}
             (:walk-down-stopped (first events)))))))

(deftest a-stop-at-the-top-match-still-runs-the-domain-axis
  (with-scripted [ctx (reply (entry 1 0.5))]
    (let [result (script-calls [:real timeout-marker] #(classify ctx true))]
      (is (= top-id (:at (stop-of result))) "the walk stopped at the top match")
      (is (map? (:domain-verdict result))
          "the domain axis ran after the tree-class match, the top-level verdict having succeeded"))))
