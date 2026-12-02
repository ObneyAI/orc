(ns ai.obney.orc.ontology.q4-position-reply-test
  "Q4: the reranker names each ranked candidate by its position in the list it
   was offered, not by an id it must copy. A ranking that names no offered
   candidate is a reranker failure that defers visibly; it never mints. Only an
   empty retrieval reaches the fresh mint. Every test drives the real workflow
   through the scripted provider, so the request ORC builds and the reply ORC
   decodes are the real ones."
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
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/q4-position-test-" (random-uuid))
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

(defmacro ^:private with-scripted [[ctx provider reply] & body]
  `(let [~provider (keyword (str "q4-" (random-uuid)))
         _# (llm/register-provider! ~provider {:provider :scripted :reply-fn (fn [_#] ~reply)})
         ~ctx (create-context {:llm-provider ~provider})]
     (try ~@body (finally (stop-context ~ctx)))))

(def ^:private recipe-targets
  ["seed:tree:SequentialPipeline" #uuid "00000000-c1c1-4001-b005-d0c0a0a0a0a5"
   "seed:tree:ParallelIndependent" #uuid "153f1c69-e1d8-3592-8e62-391a7fab2dac"
   "seed:tree:ResearchThenSynthesize" #uuid "fc82d884-b2c7-38a7-9783-ac2bba41237f"
   #uuid "5a08300e-10e3-305a-80c1-17eafea15ff7" #uuid "00000000-c1c1-4001-b001-d0c0a0a0a0a1"
   #uuid "aef71f08-76bf-373c-862a-1250ef23f450" "seed:tree:MapReduce"])

(defn- rows
  "Search rows as `recall-descriptions` makes them, one per target."
  [targets]
  (vec (map-indexed
        (fn [i t]
          (let [{:keys [document-ids document-metadatas]}
                (logic/build-document-collection
                 [{:granularity :tree-class :target-id t :body {:summary (str "Class " i)}
                   :recorded-at "2026"}])]
            {:content (str "Class " i) :score (- 450.0 i) :rank (inc i)
             :document-id (first document-ids)
             :document-metadata (update (first document-metadatas) :target-id logic/search-target-id)}))
        targets)))

(defn- entry [position fitness]
  {:position position :reasoning (str "why " position) :fitness_score fitness
   :domain_reasoning "the gap" :domain_coverage :unknown})

(defn- reply [& entries]
  {:domain_description "Scaling a tested recipe to another batch size."
   :domain_label "recipe-batch-scaling"
   :ranked (vec entries)})

(defn- classify [ctx recalled]
  (with-redefs [queries/recall-descriptions (fn [_ _] recalled)]
    (ontology/classify-task ctx {:task-signature "Scale the recipe and list every quantity"
                                 :threshold 0.7 :walk-down? false})))

;; --- the request names candidates by position ---

(deftest the-request-numbers-each-candidate-and-the-workflow-stays-content-stable
  (with-scripted [ctx provider (reply (entry 1 0.9))]
    (logic/reranker-rerank! ctx {:query "q" :intent "i" :candidates (rows (take 2 recipe-targets))})
    (logic/reranker-rerank! ctx {:query "q" :intent "i" :candidates (rows (take 5 recipe-targets))})
    (let [[r2 r5] (llm/scripted-provider-requests provider)
          text (fn [r] (get-in r [:messages 0 :content]))
          schema (fn [r] (get-in r [:response-format :json_schema :schema]))
          position (fn [r] (get-in (schema r) [:properties "ranked" :items :properties "position"]))]
      (testing "each offered candidate carries its 1-based position"
        (is (str/includes? (text r2) "\"position\":1"))
        (is (str/includes? (text r2) "\"position\":2"))
        (is (not (str/includes? (text r2) "\"position\":3")))
        (is (str/includes? (text r5) "\"position\":5")))
      (testing "the reply names a candidate by a static enum of positions, the same for every request"
        (is (= (vec (range 1 51)) (:enum (position r2))))
        (is (= (position r2) (position r5))))
      (testing "the reply no longer asks for an id to be copied"
        (is (nil? (get-in (schema r2) [:properties "ranked" :items :properties "document_id"])))
        (is (not (str/includes? (text r2) "echo the candidate's document-id")))))))


(deftest a-valid-position-ranking-classifies-as-a-valid-id-ranking-did
  (let [recalled (rows recipe-targets)]
    (with-scripted [ctx provider (apply reply (entry 3 0.95) (entry 1 0.5)
                                        (map #(entry % 0.1) [2 4 5 6 7 8 9 10]))]
      (let [result (classify ctx recalled)]
        (is (= :matched (:outcome result)))
        (is (= (logic/coerce-to-uuid (nth recipe-targets 2)) (:assigned-tree-id result))
            "position 3 is the third candidate offered")
        (is (= 0.95 (:confidence result)))
        (is (false? (boolean (:was-fresh-mint? result))))
        (is (= :reranker (:rerank-source (first (:top-candidates result)))))))))


(deftest a-ranking-naming-no-offered-candidate-defers-it-does-not-mint
  (testing "the recorded failure, as positions: ten candidates offered, the reply names 11..20"
    (with-scripted [ctx provider (apply reply (map #(entry % 0.5) (range 11 21)))]
      (let [result (classify ctx (rows recipe-targets))]
        (is (= :uncertain (:outcome result)))
        (is (nil? (:assigned-tree-id result)) "nothing is assigned")
        (is (not (:was-fresh-mint? result)) "nothing is minted")
        (is (true? (:rerank-fallback? result)))
        (is (not= "No candidates returned; minting fresh task class." (:reasoning result)))
        (is (str/includes? (:reasoning result) "position-out-of-range"))
        (is (str/includes? (:reasoning result) "[11 12 13 14 15 16 17 18 19 20]")
            "the deferral records the positions the reranker named")
        (is (str/includes? (:reasoning result) "10 offered"))
        (is (every? #(= :colbert-fallback (:rerank-source %)) (:top-candidates result))))))
  (testing "a reply that ranks nothing names no offered candidate either"
    (with-scripted [ctx provider (reply)]
      (let [result (classify ctx (rows recipe-targets))]
        (is (= :uncertain (:outcome result)))
        (is (str/includes? (:reasoning result) "names-no-candidate"))))))

(deftest only-an-empty-retrieval-reaches-the-fresh-mint
  (with-scripted [ctx provider (reply (entry 1 0.9))]
    (let [result (classify ctx nil)]
      (is (= :novel (:outcome result)))
      (is (true? (:was-fresh-mint? result)))
      (is (= "No candidates returned; minting fresh task class." (:reasoning result)))
      (is (empty? (llm/scripted-provider-requests provider))
          "no candidates, so the reranker is never asked"))))

(deftest a-position-outside-the-offered-candidates-fails-the-ranking
  (with-scripted [ctx provider (reply (entry 1 0.9) (entry 4 0.5))]
    (let [out (logic/reranker-rerank! ctx {:query "q" :intent "i" :candidates (rows (take 3 recipe-targets))})]
      (is (empty? out))
      (is (= {:reason :position-out-of-range :positions [1 4] :offered 3
              :out-of-range [4] :duplicates []}
             (:rerank-invalid (meta out)))))))

(deftest a-position-named-twice-fails-the-ranking
  (with-scripted [ctx provider (reply (entry 2 0.9) (entry 2 0.5) (entry 1 0.4))]
    (let [out (logic/reranker-rerank! ctx {:query "q" :intent "i" :candidates (rows (take 3 recipe-targets))})]
      (is (empty? out))
      (is (= :duplicate-position (:reason (:rerank-invalid (meta out)))))
      (is (= [2] (:duplicates (:rerank-invalid (meta out))))))
    (let [result (classify ctx (rows (take 3 recipe-targets)))]
      (is (= :uncertain (:outcome result)))
      (is (str/includes? (:reasoning result) "named twice: [2]")))))

;; --- a candidate the ranking leaves out is not a failure ---

(deftest a-candidate-the-ranking-leaves-out-ranks-last-and-is-recorded-unranked
  (with-scripted [ctx provider (reply (entry 2 0.9) (entry 1 0.4))]
    (let [found (with-redefs [queries/recall-descriptions (fn [_ _] (rows (take 3 recipe-targets)))]
                  (ontology/search-descriptions ctx {:query "q" :granularity :tree-class
                                                     :rerank-with-intent "i" :k 5}))]
      (is (= 3 (count found)))
      (is (= [:reranker :reranker :unranked] (mapv :rerank-source found)))
      (is (= (mapv #(logic/search-target-id (nth recipe-targets %)) [1 0 2])
             (mapv #(-> % :document-metadata :target-id) found))
          "ranked candidates in the ranking's order, then the one it left out")
      (is (nil? (:fitness-score (last found))) "no fitness, never a made-up one"))))

;; --- walk-down uses the same join and the same failure rule ---

(defn- children [targets]
  (mapv (fn [t] {:target-id t :scope :tree-class :description {:summary (str "Child " t)}}) targets))

(def ^:private child-ids [#uuid "11111111-0000-0000-0000-000000000001"
                          #uuid "11111111-0000-0000-0000-000000000002"])

(deftest walk-down-picks-a-child-by-position
  (with-scripted [ctx provider (reply (entry 2 0.95) (entry 1 0.2))]
    (with-redefs [logic/get-tree-class-children (fn [_ parent]
                                                  (if (= parent :parent) (children child-ids) []))]
      (let [result (logic/walk-down-from ctx "intent" {:target-id :parent :fitness-score 0.8}
                                         0 0.7 nil nil)]
        (is (= (second child-ids) (:assigned-tree-id result)))
        (is (false? (:was-fresh-mint? result)))))))

(deftest walk-down-miss-is-a-visible-failure-not-a-silent-nil-or-a-mint
  (testing "at the top of a walk: the parent is not assigned on a silent nil"
    (with-scripted [ctx provider (reply (entry 7 0.95) (entry 8 0.2))]
      (with-redefs [logic/get-tree-class-children (fn [_ parent]
                                                    (if (= parent :parent) (children child-ids) []))]
        (let [result (logic/walk-down-from ctx "intent" {:target-id :parent :fitness-score 0.8}
                                           0 0.7 nil nil)]
          (is (= :position-out-of-range (-> result :rerank-failure :reason)))
          (is (= [7 8] (-> result :rerank-failure :positions)))
          (is (false? (:was-fresh-mint? result)))))))
  (testing "deeper in a walk: a failed ranking does not mint a fresh leaf under the ancestor; the walk stops at the matched class"
    (with-scripted [ctx provider (reply (entry 7 0.95))]
      (with-redefs [logic/get-tree-class-children (fn [_ parent]
                                                    (if (= parent :parent) (children child-ids) []))]
        (let [result (logic/walk-down-from ctx "intent" {:target-id :parent :fitness-score 0.8}
                                           1 0.7 :grandparent nil)]
          (is (some? (:rerank-failure result)))
          (is (false? (:was-fresh-mint? result)))
          (is (= :parent (:assigned-tree-id result)) "the matched class stays assigned")
          (is (= :parent (-> result :walk-down-stopped :at)))
          (is (= :position-out-of-range (-> result :walk-down-stopped :failure :reason))))))))

(deftest classification-keeps-the-matched-class-when-the-walk-down-ranking-fails
  (with-scripted [ctx provider (apply reply (entry 1 0.5) (map #(entry % 0.1) (range 2 11)))]
    (let [failure {:reason :position-out-of-range :positions [9]
                   :offered 2 :out-of-range [9] :duplicates []}]
      (with-redefs [logic/walk-down-from
                    (fn [& _] {:assigned-tree-id :x :confidence 0.5
                               :reasoning (logic/walk-down-stopped-reasoning :x failure)
                               :was-fresh-mint? false
                               :rerank-failure failure
                               :walk-down-stopped {:at :x :failure failure}})]
        (let [result (with-redefs [queries/recall-descriptions (fn [_ _] (rows recipe-targets))]
                       (ontology/classify-task ctx {:task-signature "s" :threshold 0.4
                                                    :specificity-threshold 0.99 :walk-down? true}))]
          (is (= :matched (:outcome result)))
          (is (= :x (:assigned-tree-id result)) "the matched class is assigned")
          (is (not (:was-fresh-mint? result)))
          (is (= {:at :x :failure failure} (:walk-down-stopped result)))
          (is (str/includes? (:reasoning result) "position-out-of-range")))))))
