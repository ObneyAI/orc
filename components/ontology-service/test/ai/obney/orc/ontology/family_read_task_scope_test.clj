(ns ai.obney.orc.ontology.family-read-task-scope-test
  "The domain-family list the reranker and the family landing see: a failed read of it fails the
   rerank, and when the host defines the family index it holds the families nearest the task, so
   an older relevant family is never pushed out of the bound by newer ones."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.late-interaction :as li]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private vocabulary ["recipe" "bake" "batch" "scale" "chess" "opening"])

(defn- rows-model [model-name rows-of query-fails?]
  (reify li/LateInteractionModel
    (model-id [_] model-name)
    (encode-documents [_ texts]
      (mapv (fn [t] (let [rows (rows-of t)] [{:rows rows :skip (boolean-array (count rows))}])) texts))
    (encode-query [_ text]
      (when query-fails? (throw (ex-info "the family query encoder is down" {})))
      {:rows (rows-of text)})))

(defn- word-model [query-fails?]
  (rows-model "fixture-words"
              (fn [t]
                (let [low (str/lower-case (str t))
                      rows (keep (fn [w] (when (str/includes? low w)
                                           (float-array (map #(if (= w %) 1.0 0.0) vocabulary))))
                                 vocabulary)]
                  (if (seq rows) (vec rows) [(float-array (count vocabulary))])))
              query-fails?))

(defn- fresh-ctx [indexes]
  (let [cache-dir (str "/tmp/family-read-task-scope-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :ontology/store-id (random-uuid)
     :ontology/index-store (index-store/directory-index-store
                            (.toFile (java.nio.file.Files/createTempDirectory "family-read-task-scope-index-" (make-array java.nio.file.attribute.FileAttribute 0))))
     :ontology/indexes indexes
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (let [dir (java.io.File. ^String (::cache-dir ctx))]
    (doseq [f (reverse (file-seq dir))] (.delete ^java.io.File f))))

(defmacro ^:private with-ctx [[sym indexes] & body]
  `(let [~sym (fresh-ctx ~indexes)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (let [result (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                               :command/timestamp (time/now)} params)))]
    (is (not (:cognitect.anomalies/category result)) (pr-str [name result]))
    result))

(defn- mint! [ctx parent child label birth]
  (command! ctx :classification/mint-domain-child
            {:parent-tree-id parent :child-tree-id child :domain-label label :birth-description birth}))

(def ^:private task "scale my bread recipe for a bigger bake batch")

(defn- sixty-families!
  "The oldest family is the recipe family; the 59 newer ones are chess families. Returns the
   recipe family's label."
  [ctx]
  (let [shape (random-uuid)]
    (mint! ctx shape (random-uuid) "recipe-scaling" "Scale a tested recipe to a new batch for a bake.")
    (doseq [i (range 59)]
      (mint! ctx shape (random-uuid) (str "chess-opening-" i) (str "Study chess opening number " i ".")))
    "recipe-scaling"))

(defn- labels [families] (mapv :domain-label families))

(deftest with-the-family-index-the-older-relevant-family-is-in-the-bounded-list
  (with-ctx [ctx {logic/family-index-id (logic/family-index-definition (word-model false))}]
    (let [recipe (sixty-families! ctx)
          listed (labels (ontology/existing-domain-families ctx task))]
      (is (= logic/family-label-list-bound (count listed)) "the list is bounded as before")
      (is (some #{recipe} listed) "the family nearest the task is listed although it is the oldest"))))

(deftest without-the-family-index-the-list-is-the-newest-families
  (with-ctx [ctx {}]
    (let [recipe (sixty-families! ctx)
          listed (labels (ontology/existing-domain-families ctx task))]
      (is (= logic/family-label-list-bound (count listed)))
      (is (not-any? #{recipe} listed) "the newest 50 leave the oldest family out, as today")
      (is (= (labels (ontology/existing-domain-families ctx)) listed)
          "a list with no task is the same newest list"))))

(deftest the-reranker-and-the-landing-are-given-the-nearest-families
  (with-ctx [ctx {logic/family-index-id (logic/family-index-definition (word-model false))}]
    (let [recipe (sixty-families! ctx)
          candidate {:content "x" :score 0.8 :rank 1 :document-id "a"
                     :document-metadata {:granularity :tree-class :target-id (str (random-uuid))
                                         :confidence 0.9 :last-update "2026"}}
          offered (atom nil)]
      (with-redefs [logic/reranker-rerank! (fn [_ opts]
                                             (reset! offered (:existing-domain-labels opts))
                                             [{:document-id "a" :reasoning "fits" :fitness-score 0.8}])]
        (#'queries/apply-rerank ctx [candidate] "intent" task 5 nil))
      (is (some #{recipe} @offered) "the reranker is offered the recipe family")
      (is (some #{recipe} (labels (logic/default-domain-families-fn (assoc ctx :family-task-text task))))
          "the landing's default family read is task-scoped from the same text"))))

(deftest a-failed-family-read-fails-the-rerank
  (with-ctx [ctx {logic/family-index-id (logic/family-index-definition (word-model true))}]
    (sixty-families! ctx)
    (let [candidates [{:content "x" :score 0.8 :rank 1 :document-id "a"
                       :document-metadata {:granularity :tree-class :target-id (str (random-uuid))
                                           :confidence 0.9 :last-update "2026"}}
                      {:content "y" :score 0.7 :rank 2 :document-id "b"
                       :document-metadata {:granularity :tree-class :target-id (str (random-uuid))
                                           :confidence 0.9 :last-update "2026"}}]
          calls (atom 0)]
      (with-redefs [logic/reranker-rerank! (fn [_ _]
                                             (swap! calls inc)
                                             [{:document-id "b" :reasoning "coins a label" :fitness-score 0.9
                                               :domain-coverage :uncovered :domain-label "a-duplicate-family"}])]
        (let [results (#'queries/apply-rerank ctx candidates "intent" task 5 nil)]
          (is (zero? @calls) "no label is coined by a reranker that was never shown the families")
          (is (= ["a" "b"] (mapv :document-id results)) "the fused order stands")
          (is (every? #(= :colbert-fallback (:rerank-source %)) results) "the rerank is recorded as failed")
          (is (every? #(nil? (:domain-label %)) results)))))))

(defn- newest-labels [ctx]
  (set (labels (ontology/existing-domain-families ctx))))

(deftest a-failed-family-read-leaves-the-classification-uncertain-and-mints-no-family
  (with-ctx [ctx {logic/family-index-id (logic/family-index-definition (word-model true))
                  ontology/description-index-id (ontology/description-index-definition (word-model false))}]
    (sixty-families! ctx)
    (let [shape (random-uuid)
          seeded (ontology/record-seed! ctx :tree-class
                                        {:target-id shape
                                         :body {:capabilities ["a capability"] :strengths [] :weaknesses []
                                                :representative-uses ["a use"] :avoid-when ["unrelated"]
                                                :summary "scales a recipe to a bake batch" :version 1
                                                :consolidated-from-event-count 0}})
          before (newest-labels ctx)
          calls (atom 0)]
      (is (not (:cognitect.anomalies/category seeded)) (pr-str seeded))
      (with-redefs [logic/reranker-rerank! (fn [_ opts]
                                             (swap! calls inc)
                                             [{:document-id (:document-id (first (:candidates opts)))
                                               :reasoning "coins a label" :fitness-score 0.9
                                               :domain-coverage :uncovered :domain-label "a-duplicate-family"}])]
        (let [result (ontology/classify-task ctx {:task-signature task :threshold 0.7 :walk-down? false})]
          (is (zero? @calls) "the reranker is not asked without the families")
          (is (true? (:rerank-fallback? result)) "the classification records the rerank failure")
          (is (= :uncertain (:outcome result)))
          (is (nil? (:assigned-tree-id result)))
          (is (nil? (:domain-deferral result)))
          (is (= before (newest-labels ctx)) "no domain family is minted")
          (is (= :family-read-failed (get-in result [:top-candidates 0 :rerank-failure :reason]))
              "the stored candidates say why the rerank fell back")
          (is (str/includes? (:reasoning result) "domain families")
              "the stored reasoning names the failed family read"))))))

(deftest a-reranker-that-throws-leaves-its-reason-on-the-classification
  (with-ctx [ctx {logic/family-index-id (logic/family-index-definition (word-model false))
                  ontology/description-index-id (ontology/description-index-definition (word-model false))}]
    (let [shape (random-uuid)]
      (ontology/record-seed! ctx :tree-class
                             {:target-id shape
                              :body {:capabilities ["a capability"] :strengths [] :weaknesses []
                                     :representative-uses ["a use"] :avoid-when ["unrelated"]
                                     :summary "scales a recipe to a bake batch" :version 1
                                     :consolidated-from-event-count 0}})
      (with-redefs [logic/reranker-rerank! (fn [_ _] (throw (ex-info "the provider refused the call" {})))]
        (let [result (ontology/classify-task ctx {:task-signature task :threshold 0.7 :walk-down? false})]
          (is (true? (:rerank-fallback? result)))
          (is (= :uncertain (:outcome result)))
          (is (= {:reason :rerank-error :message "the provider refused the call"}
                 (get-in result [:top-candidates 0 :rerank-failure])))
          (is (str/includes? (:reasoning result) "the provider refused the call")
              "the stored reasoning carries the error"))))))
