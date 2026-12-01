(ns ai.obney.orc.ontology.learning-nearest-families-test
  "Domain-family nearest reads the learning ontology through the library's public API: a graph
   signal spread from the ranking's tree classes over hierarchy links, and a late-interaction
   signal over a derived index of the families' full descriptions, fused by reciprocal rank as before.
   The mint no longer embeds into the managed graph. Derived from DomainFamilyDescribesItselfFromBirth,
   DomainFamilyMergeIsJudged and DerivedIndexes."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.interface :as lib]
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

(def ^:private vocabulary ["recipe" "bake" "batch" "scale" "marathon" "running" "race" "chess" "opening"])

(defn- rows-model
  "A late-interaction model whose rows for a text are `(rows-of text)`, a vector of float arrays.
   Each text is one passage."
  [model-name rows-of]
  (reify li/LateInteractionModel
    (model-id [_] model-name)
    (encode-documents [_ texts]
      (mapv (fn [t] (let [rows (rows-of t)] [{:rows rows :skip (boolean-array (count rows))}])) texts))
    (encode-query [_ text] {:rows (rows-of text)})))

(defn- word-model
  "A deterministic late-interaction model over a fixed vocabulary: one one-hot row per vocabulary
   word the text has, or a single zero row; MaxSim counts the query's words that a passage has."
  []
  (rows-model "fixture-words"
              (fn [t]
                (let [low (str/lower-case (str t))
                      rows (keep (fn [w] (when (str/includes? low w)
                                           (float-array (map #(if (= w %) 1.0 0.0) vocabulary))))
                                 vocabulary)]
                  (if (seq rows) (vec rows) [(float-array (count vocabulary))])))))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-nearest-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :ontology/store-id (random-uuid)
     :ontology/index-store (index-store/directory-index-store
                            (.toFile (java.nio.file.Files/createTempDirectory "learning-nearest-index-" (make-array java.nio.file.attribute.FileAttribute 0))))
     :ontology/indexes {logic/family-index-id (logic/family-index-definition (word-model))}
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (let [dir (java.io.File. (::cache-dir ctx))]
    (doseq [f (reverse (file-seq dir))] (.delete f))))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (let [result (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                               :command/timestamp (time/now)} params)))]
    (is (not (:cognitect.anomalies/category result)) (pr-str [name result]))
    result))

(defn- body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
          :avoid-when ["a guard"] :summary summary :version 1 :consolidated-from-event-count 0}
         extra))


(def ^:private lid learning/learning-ontology-id)

(defn- mint! [ctx parent child label & [birth]]
  (command! ctx :classification/mint-domain-child
            (cond-> {:parent-tree-id parent :child-tree-id child :domain-label label}
              birth (assoc :birth-description birth))))

(defn- tenant-events [ctx]
  (into [] (remove #(contains? lib/graph-event-types (:event/type %)))
        (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))



(defn- mint! [ctx parent child label birth]
  (command! ctx :classification/mint-domain-child
            {:parent-tree-id parent :child-tree-id child :domain-label label :birth-description birth}))

(defn- families-fixture! [ctx]
  (let [id #(java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" %))
        shape (id 90) other-shape (id 91)
        recipe (id 301) marathon (id 302) chess (id 303)]
    (mint! ctx shape recipe "recipe-scaling" "Scale a tested recipe to a new batch for a bake.")
    (mint! ctx shape marathon "marathon-training-plan" "Build a running schedule toward a marathon race.")
    (mint! ctx other-shape chess "chess-opening-study" "Schedule chess opening study.")
    {:shape shape :recipe recipe :marathon marathon :chess chess}))

(defn- query [shape]
  {:signature "scale my bread recipe for a bigger batch" :reasoning "a baking recipe at a larger batch"
   :ranking [{:document-metadata {:granularity :tree-class :target-id shape}}]})

(defn- ids [families] (mapv :id families))

(deftest the-nearest-families-rank-a-shapes-families-by-graph-and-meaning
  (with-ctx [ctx]
    (let [{:keys [shape recipe marathon chess]} (families-fixture! ctx)]
      (is (= [recipe marathon chess] (ids (logic/nearest-families ctx (query shape))))
          "the shape's families are reached by the graph and every family with a similarity of at
           least 0.0 by meaning; the recipe family leads on both, and the shape's other family is
           ahead of the family it reaches by meaning alone")
      (is (= [recipe marathon] (ids (logic/nearest-families (assoc ctx :merge-candidate-count 2) (query shape))))
          "bounded by the merge candidate count")
      (is (= [chess recipe] (ids (logic/nearest-families (assoc ctx :merge-candidate-count 2) (assoc (query shape) :proposed chess))))
          "a proposed family is always first, within the bound")
      (is (= "recipe-scaling" (:label (first (logic/nearest-families ctx (query shape))))))
      (is (= "Scale a tested recipe to a new batch for a bake." (:description (first (logic/nearest-families ctx (query shape)))))))))

(deftest the-nearest-families-answer-from-the-learning-ontology-alone
  (let [[fixture live events] (with-ctx [ctx]
                                (let [f (families-fixture! ctx)]
                                  [f (logic/nearest-families ctx (query (:shape f)))
                                   (into [] (remove #(contains? lib/graph-event-types (:event/type %)))
                                         (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))]))]
    (with-ctx [fresh]
      (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh events))))
      (is (empty? (filter #(some-> (:uri %) (.startsWith "tree-class:")) (lib/get-concepts fresh {}))))
      (is (= live (logic/nearest-families fresh (query (:shape fixture))))))))

(deftest a-shape-reaches-its-parents-families-through-its-observed-tree
  (with-ctx [ctx]
    (let [parent (random-uuid) shape (random-uuid) cousin (random-uuid)]
      (command! ctx :living-description/record-tree-description
                {:target-id shape :body (body "the shape as an observed tree" :parent-tree-id parent)})
      (mint! ctx parent cousin "chess-opening-study" "Schedule chess opening study.")
      (is (= [cousin] (ids (logic/nearest-families (dissoc ctx :ontology/indexes) (query shape))))
          "the managed graph reached the parent and its families within two steps; so does this"))))

(deftest a-family-below-the-similarity-floor-is-not-ranked-by-meaning
  (with-ctx [base]
    (let [signed (rows-model "fixture-signed"
                             (fn [t] [(float-array (if (str/includes? (str t) "opposite") [-1.0 0.0] [1.0 0.0]))]))
          ctx (assoc-in base [:ontology/indexes logic/family-index-id :model] signed)
          near (random-uuid) far (random-uuid)]
      (mint! ctx (random-uuid) near "near-family" "a near family")
      (mint! ctx (random-uuid) far "far-family" "an opposite family")
      (is (= [near] (ids (logic/nearest-families ctx {:signature "a query" :reasoning "" :ranking []})))
          "a family whose meaning score is below 0.0 is not a candidate, as before"))))

(deftest the-mint-embeds-the-birth-description-into-the-family-index-only
  (with-ctx [ctx]
    (let [{:keys [recipe]} (families-fixture! ctx)
          events (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))]
      (is (not-any? #(= :ontology/concept-embedded (:event/type %)) events) "no managed embedding event")
      (is (not-any? :embedding (lib/get-concepts ctx {})) "no concept carries a stored vector")
      (lib/catch-up-index! ctx learning/learning-ontology-id logic/family-index-id)
      (is (= 3 (:indexed (lib/index-status ctx learning/learning-ontology-id logic/family-index-id)))
          "the three families are indexed")
      (is (some? recipe)))))

(deftest without-a-family-index-the-graph-signal-alone-ranks
  (with-ctx [ctx]
    (let [{:keys [shape recipe marathon]} (families-fixture! ctx)]
      (is (= #{recipe marathon} (set (ids (logic/nearest-families (dissoc ctx :ontology/indexes) (query shape)))))))))

(deftest a-step-down-an-instance-link-weighs-as-a-step-down-a-hierarchy-link
  (testing "as in the managed graph, a step down to an observed tree weighs 0.85, like a step
            down to a family, so at equal depth an observed tree and a family tie and the
            family keeps its graph rank; a family whose fused score then ties another breaks
            the tie by URI"
    (with-ctx [base]
      (let [id #(java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" %))
            vectors {"c-one" [1.0 0.0] "c-two" [0.9 0.4358898943540674] "c-three" [0.8 0.6]
                     "y-family" [0.7 0.714142842854285] "b-family" [-1.0 0.0]}
            ranked (rows-model "fixture-ranked"
                               (fn [t] [(float-array (or (some (fn [[k v]] (when (str/includes? (str t) k) v)) vectors)
                                                         [1.0 0.0]))]))
            ctx (assoc-in base [:ontology/indexes logic/family-index-id :model] ranked)
            shape (id 90) parent (id 80) b (id 101) y (id 201) c1 (id 301) c2 (id 302) c3 (id 303)]
        (command! ctx :living-description/record-tree-class-description {:target-id shape :body (body "the shape")})
        (command! ctx :living-description/record-tree-description
                  {:target-id shape :body (body "the shape as an observed tree" :parent-tree-id parent)})
        (command! ctx :living-description/record-tree-description
                  {:target-id (str (id 102)) :body (body "a sibling observed tree" :parent-tree-id parent)})
        (mint! ctx parent b "b" "b-family")
        (mint! ctx (random-uuid) y "y" "y-family")
        (mint! ctx (random-uuid) c1 "c1" "c-one")
        (mint! ctx (random-uuid) c2 "c2" "c-two")
        (mint! ctx (random-uuid) c3 "c3" "c-three")
        (is (= [c1 c2 c3 b y]
               (ids (logic/nearest-families ctx {:signature "the query" :reasoning ""
                                                 :ranking [{:document-metadata {:granularity :tree-class :target-id shape}}]}))))))))

