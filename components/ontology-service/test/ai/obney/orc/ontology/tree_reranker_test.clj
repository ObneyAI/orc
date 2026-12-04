(ns ai.obney.orc.ontology.tree-reranker-test
  "Any ORC tree can rerank a library search. `tree-reranker` builds a library reranker from a tree
   and explicit pointers into its declared blackboard contract: where the query and candidates
   go, which key holds its per-candidate judgments, which field is the score and which marks a
   candidate unfit. It checks the declared contract when it is built and refuses a mismatch,
   naming it. On a search it runs the tree; the judgments order the results, unfit candidates
   leave them, and every other declared judgment field returns as the result's annotations."
  (:require [ai.obney.ontology.index-store :as index-store]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private graph-id "tree-reranker-workshop")

(defn- build-workshop! [ctx]
  (lib/create-ontology! ctx {:ontology-id graph-id :name "Workshop"})
  (doseq [[uri label description] [["urn:blade" "Bandsaw blade" "A thin band of steel."]
                                   ["urn:table" "Bandsaw table" "Holds work square to the bandsaw blade."]
                                   ["urn:guard" "Bandsaw guard" "An obsolete cover for a bandsaw."]
                                   ["urn:glue" "Glue pot" "Keeps hide glue warm."]]]
    (lib/create-concept! ctx graph-id {:uri uri :label label :description description})))

(defn judge-candidates
  "A judging tree's code node, standing in for any decision model: each candidate's fitness is
   the number of query words in its label, it is unfit when its description says obsolete, and
   the reason says what matched."
  [{:keys [inputs]}]
  (let [words (set (str/split (str/lower-case (:query inputs)) #"\W+"))]
    {:judgments (mapv (fn [{:keys [uri label description]}]
                        (let [hits (count (filter words (str/split (str/lower-case label) #"\W+")))]
                          {:uri uri :fitness (double hits) :unfit? (str/includes? description "obsolete")
                           :reason (str "matches " hits " query words")}))
                      (:candidates inputs))}))

(defn judge-that-fails [_] (throw (ex-info "the judge is down" {})))

(def ^:private candidate-schema [:vector [:map [:uri :string] [:label :string] [:description :string]]])

(defn- judge-tree
  [code-fn & {:keys [judgments] :or {judgments [:vector [:map [:uri :string] [:fitness :double]
                                                         [:unfit? :boolean] [:reason :string]]]}}]
  (sheet/workflow "fit-judge"
    (sheet/blackboard {:query :string :candidates candidate-schema :judgments judgments})
    (sheet/sequence "main"
      (sheet/code "judge" :fn (str "ai.obney.orc.ontology.tree-reranker-test/" code-fn)
                  :reads [:query :candidates] :writes [:judgments]))))

(def ^:private pointers {:id "fit-judge" :query :query :candidates :candidates :ranked :judgments
                         :score :fitness :exclude :unfit?})

(defn- uris [results] (mapv :uri results))

(def ^:private request {:query-text "bandsaw table" :signals #{:lexical} :rerank "fit-judge" :rerank-depth 10})

(deftest a-tree-reranks-a-search
  (h/with-async-test-context [ctx]
    (build-workshop! ctx)
    (let [ctx (assoc ctx :ontology/rerankers {"fit-judge" (ontology/tree-reranker ctx (assoc pointers :tree (judge-tree "judge-candidates")))})
          results (lib/search ctx graph-id request)]
      (is (= ["urn:table" "urn:blade"] (take 2 (uris results))) "the tree's fitness orders the results")
      (is (not (some #{"urn:guard"} (uris results))) "the candidate the tree judged unfit leaves the results")
      (is (= {:reason "matches 2 query words"} (:rerank-annotations (first results)))
          "every other declared judgment field returns as annotations")
      (is (= 2.0 (:rerank-score (first results))) "the score field is the rerank score"))))

(deftest a-tree-whose-contract-does-not-fit-is-refused-when-built
  (h/with-async-test-context [ctx]
    (doseq [[label judgments expected] [["no URI" [:vector [:map [:fitness :double] [:unfit? :boolean]]] #"uri"]
                                        ["a score that is not a number" [:vector [:map [:uri :string] [:fitness :string] [:unfit? :boolean]]] #"fitness"]
                                        ["an exclusion that is not a boolean" [:vector [:map [:uri :string] [:fitness :double] [:unfit? :string]]] #"unfit"]
                                        ["judgments that are not a collection of maps" :string #"judgments"]]]
      (testing label
        (let [thrown (try (ontology/tree-reranker ctx (assoc pointers :tree (judge-tree "judge-candidates" :judgments judgments)))
                          nil
                          (catch clojure.lang.ExceptionInfo e e))]
          (is (some? thrown) "the reranker is refused when built")
          (is (re-find expected (str (ex-message thrown) " " (pr-str (ex-data thrown)))) "naming the mismatch"))))
    (testing "a pointer to a key the tree does not declare"
      (is (thrown? clojure.lang.ExceptionInfo
                   (ontology/tree-reranker ctx (assoc pointers :tree (judge-tree "judge-candidates") :ranked :verdicts)))))))

(deftest a-tree-that-fails-fails-the-rerank
  (h/with-async-test-context [ctx]
    (build-workshop! ctx)
    (let [ctx (assoc ctx :ontology/rerankers {"fit-judge" (ontology/tree-reranker ctx (assoc pointers :tree (judge-tree "judge-that-fails")))})
          fused (uris (lib/search ctx graph-id (dissoc request :rerank :rerank-depth)))
          failed (lib/search ctx graph-id request)
          partial (lib/search ctx graph-id (assoc request :on-signal-failure :partial))]
      (is (:cognitect.anomalies/category failed) "the search fails")
      (is (re-find #"fit-judge" (pr-str failed)) "naming the reranker")
      (is (= fused (uris (:results partial))) "a partial search keeps the fused order"))))

(defn judge-then-fail
  "A later step of the judging tree that fails after the judgments were written."
  [_] (throw (ex-info "the step after judging is down" {})))

(deftest a-tree-that-fails-after-judging-fails-the-rerank
  (h/with-async-test-context [ctx]
    (build-workshop! ctx)
    (let [tree (sheet/workflow "fit-judge"
                 (sheet/blackboard {:query :string :candidates candidate-schema
                                    :judgments [:vector [:map [:uri :string] [:fitness :double] [:unfit? :boolean] [:reason :string]]]
                                    :done :string})
                 (sheet/sequence "main"
                   (sheet/code "judge" :fn "ai.obney.orc.ontology.tree-reranker-test/judge-candidates"
                               :reads [:query :candidates] :writes [:judgments])
                   (sheet/code "after" :fn "ai.obney.orc.ontology.tree-reranker-test/judge-then-fail"
                               :reads [:judgments] :writes [:done])))
          ctx (assoc ctx :ontology/rerankers {"fit-judge" (ontology/tree-reranker ctx (assoc pointers :tree tree))})
          failed (lib/search ctx graph-id request)]
      (is (:cognitect.anomalies/category failed)
          "judgments written before the tree failed are not used: a run that does not succeed is a failed rerank"))))
