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

(defn- seed! [ctx granularity seed]
  (let [result (ontology/record-seed! ctx granularity seed)]
    (is (not (:cognitect.anomalies/category result)) (pr-str result))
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

(deftest the-nearest-families-are-narrowed-at-the-source
  (with-ctx [ctx]
    (let [{:keys [shape recipe marathon chess]} (families-fixture! ctx)
          asked (atom nil)
          real lib/search
          found (with-redefs [lib/search (fn [c oid request]
                                           (reset! asked request)
                                           (let [result (real c oid request)]
                                             (swap! asked assoc ::result-classes
                                                    (into #{} (map :entity-type) result))
                                             result))]
                  (ids (logic/nearest-families ctx (query shape))))]
      (is (= [recipe marathon chess] found))
      (is (= [learning/learning-domain-family-class] (:classes @asked))
          "the search is asked for families alone, in both signals")
      (is (= 5 (:limit @asked)) "limited to the merge candidate count, with no over-fetch")
      (is (= #{learning/learning-domain-family-class} (::result-classes @asked))
          "no other class of target is a candidate"))))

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
      (seed! ctx :tree-fingerprint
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

(deftest a-step-up-an-instance-link-weighs-as-a-step-up-a-hierarchy-link
  (testing "the graph signal ranks the families alone. Four families are each reached in one
            step and none by meaning: two by a step up an instance link (an observed tree to its
            family) and two by a step up a hierarchy link (a family to its parent family). The
            two links weigh alike, so the four tie, and the tie breaks by URI. The instance
            family comes before the hierarchy family in one pair and after it in the other, so a
            weight that differs either way reorders the answer. A family is the end of a step
            up either link, and of no step down an instance link (that link ends at an observed
            tree), so the up steps are the two that can be compared at a family"
    (with-ctx [base]
      (let [id #(java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" %))
            ctx (assoc-in base [:ontology/indexes logic/family-index-id :model]
                          (rows-model "fixture-ranked"
                                      (fn [t] [(float-array (if (str/includes? (str t) "opposite-family") [-1.0 0.0] [1.0 0.0]))])))
            shape-a (id 91) shape-b (id 92)
            instance-a (id 201) hierarchy-a (id 202) hierarchy-b (id 203) instance-b (id 204)
            child-a (id 301) child-b (id 302)]
        (doseq [[family label] [[instance-a "instance-a"] [hierarchy-a "hierarchy-a"]
                                [hierarchy-b "hierarchy-b"] [instance-b "instance-b"]]]
          (mint! ctx (random-uuid) family label "opposite-family"))
        (mint! ctx hierarchy-a child-a "child-a" "opposite-family")
        (mint! ctx hierarchy-b child-b "child-b" "opposite-family")
        (seed! ctx :tree-fingerprint
                  {:target-id shape-a :body (body "the first shape as an observed tree" :parent-tree-id instance-a)})
        (seed! ctx :tree-fingerprint
                  {:target-id shape-b :body (body "the second shape as an observed tree" :parent-tree-id instance-b)})
        (is (= [instance-a hierarchy-a hierarchy-b instance-b]
               (->> (logic/nearest-families (assoc ctx :merge-candidate-count 10)
                                            {:signature "the query" :reasoning ""
                                             :ranking (mapv (fn [target] {:document-metadata {:granularity :tree-class :target-id target}})
                                                            [shape-a child-a shape-b child-b])})
                    ids
                    (remove #{child-a child-b})))
            "the two seed families lead the graph signal, being their own first results, and are not compared")))))
