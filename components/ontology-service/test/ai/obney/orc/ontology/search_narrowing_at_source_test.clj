(ns ai.obney.orc.ontology.search-narrowing-at-source-test
  "Description search narrows at the source: the library's search takes the classes a
   granularity names, so a search returns the top k of what was asked for, ranked 1 to k, whatever
   else the index holds. Runs on the library's late-interaction index over the ColBERT companion,
   on the parity world (see `description-search-parity`)."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.set]
            [clojure.test :refer [deftest is testing]]))

(def ^:private encoder (delay (colbert/encoder {})))

(defn- indexed-ctx []
  (parity/fresh-ctx
   {:ontology/store-id (parity/id 2)
    :ontology/index-store (index-store/directory-index-store
                           (.toFile (java.nio.file.Files/createTempDirectory
                                     "search-narrowing-" (make-array java.nio.file.attribute.FileAttribute 0))))
    :ontology/indexes {ontology/description-index-id
                       (ontology/description-index-definition
                        (colbert/model @encoder ontology/description-model-settings))}
    :domain-penalty-model (colbert/model @encoder ontology/domain-penalty-model-settings)}))

(defmacro ^:private with-ctx [[sym form] & body]
  `(let [~sym ~form] (try ~@body (finally (parity/stop-ctx ~sym)))))

(defn- ranks [rows] (mapv :rank rows))
(defn- granularities [rows] (mapv #(-> % :document-metadata :granularity) rows))
(defn- target-ids [rows] (mapv #(-> % :document-metadata :target-id) rows))

(deftest a-narrowed-search-is-not-short-of-what-the-index-holds
  (with-ctx [ctx (indexed-ctx)]
    (parity/build-world! ctx)
    (doseq [[query-key q] parity/queries]
      (testing (str "query " query-key)
        (let [behaviours (ontology/search-descriptions ctx {:query q :k 2 :granularity :behavioral-subtree})
              node-types (ontology/search-descriptions ctx {:query q :k 2 :granularity :node-type})]
          (is (= 2 (count behaviours)) "the index holds two behaviours, and k is 2")
          (is (= [:behavioral-subtree :behavioral-subtree] (granularities behaviours)))
          (is (= 2 (count node-types)) "the index holds two node types, and k is 2")
          (is (= [:node-type :node-type] (granularities node-types))))))))

(deftest ranks-run-from-1-to-k-in-a-narrowed-search
  (with-ctx [ctx (indexed-ctx)]
    (parity/build-world! ctx)
    (doseq [[query-key q] parity/queries]
      (testing (str "query " query-key)
        (is (= [1 2] (ranks (ontology/search-descriptions ctx {:query q :k 2 :granularity :behavioral-subtree}))))
        (is (= [1 2] (ranks (ontology/search-descriptions ctx {:query q :k 2 :granularity :node-type}))))
        (is (= [1 2 3 4] (ranks (ontology/search-descriptions
                                 ctx {:query q :k 4 :granularity #{:tree-fingerprint :tree-class}}))))))))

(deftest a-fingerprint-search-returns-no-behaviours
  (with-ctx [ctx (indexed-ctx)]
    (parity/build-world! ctx)
    (doseq [[query-key q] parity/queries]
      (testing (str "query " query-key)
        (let [rows (ontology/search-descriptions ctx {:query q :k 10 :granularity :tree-fingerprint})]
          (is (= [:tree-fingerprint] (granularities rows))
              "the world has one observed tree, and the three behaviours are not it")
          (is (= [parity/fingerprint] (target-ids rows)))))
      (testing (str "a set that names both axes keeps the behaviours out too, " query-key)
        (let [rows (ontology/search-descriptions ctx {:query q :k 10 :granularity #{:tree-fingerprint :tree-class}})]
          (is (not-any? #{:behavioral-subtree} (granularities rows))))))))

(deftest a-set-that-names-behaviours-and-fingerprints-returns-both
  (with-ctx [ctx (indexed-ctx)]
    (parity/build-world! ctx)
    (let [rows (ontology/search-descriptions
                ctx {:query "retry a failed tool call" :k 10 :granularity #{:tree-fingerprint :behavioral-subtree}})]
      (is (= #{:tree-fingerprint :behavioral-subtree} (set (granularities rows))))
      (is (= 2 (count (filter #{:behavioral-subtree} (granularities rows))))))))

;; --- Domain families ---

(defn- mint-family! [ctx counter parent child label description]
  (let [result (cp/process-command
                (assoc ctx :command {:command/name :ontology/mint-domain-child
                                     :command/id (parity/id (+ 95000 (swap! counter inc)))
                                     :command/timestamp (time/now)
                                     :parent-tree-id parent :child-tree-id child
                                     :domain-label label :birth-description description
                                     :source-sheet-id (parity/id 9101) :source-tick-id (parity/id 9102)
                                     :source-node-id (parity/id 9103)}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "mint rejected" {:result result})))
    result))

(defn- describe-family!
  "Give the family a Living Description, as the claims of tasks that landed on it do: the family
   is then a description-search document."
  [ctx counter family content]
  (let [result (cp/process-command
                (assoc ctx :command {:command/name :ontology/record-claim-deltas
                                     :command/id (parity/id (+ 96000 (swap! counter inc)))
                                     :command/timestamp (time/now)
                                     :granularity :tree-class :target-identifier family
                                     :deltas [{:operation :add :kind :capability :content content :episodes []
                                               :from-legacy-corpus false :evidence-basis :authored}]
                                     :evidence-event-count 0 :claim-set-version 0}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "claim rejected" {:result result})))))

(defn- family-world!
  "The parity world and three domain families, each described. The third carries the marker a
   target holds before it is described: it is a family by class."
  [ctx]
  (parity/build-world! ctx)
  (let [counter (atom 0)
        recipes (parity/id 41) marathon (parity/id 42) undescribed (parity/id 43)]
    (mint-family! ctx counter parity/tree-class-recipe recipes "recipe-scaling"
                  "Domain family \"recipe-scaling\". Purpose: scale a tested baking recipe to a new batch size.")
    (mint-family! ctx counter parity/tree-class-recipe marathon "marathon-training-plan"
                  "Domain family \"marathon-training-plan\". Purpose: build a weekly running schedule toward a race.")
    (mint-family! ctx counter parity/tree-class-recipe undescribed "chess-opening-study"
                  "Domain family \"chess-opening-study\". Purpose: schedule opening study for a club player.")
    (describe-family! ctx counter recipes "scales a tested baking recipe to a new batch size")
    (describe-family! ctx counter marathon "builds a weekly running schedule toward a race")
    (describe-family! ctx counter undescribed "schedules opening study for a club player")
    (let [uri (logic/learning-target-uri :tree-class undescribed)
          concept (lib/get-concept-by-uri ctx learning/learning-ontology-id uri)
          result (lib/update-concept! ctx learning/learning-ontology-id (:concept-id concept)
                                      {:changes {:attributes (assoc (:attributes concept) logic/undescribed-attribute false)}})]
      (when (:cognitect.anomalies/category result) (throw (ex-info "marker rejected" {:result result}))))
    {:recipes recipes :marathon marathon :undescribed undescribed}))

(def ^:private shape-axes #{:tree-fingerprint :tree-class})

(deftest family-exclusion-at-the-source-drops-the-families-and-keeps-the-generic-seeds
  (with-ctx [ctx (indexed-ctx)]
    (let [{:keys [recipes marathon undescribed]} (family-world! ctx)
          q "scale a recipe and keep the oven temperature"
          families #{(str recipes) (str marathon) (str undescribed)}
          generic #{(str parity/tree-class-claims) (str parity/tree-class-recipe)
                    (str parity/tree-class-short) parity/fingerprint}
          unexcluded (set (target-ids (ontology/search-descriptions
                                       ctx {:query q :k 100 :granularity shape-axes})))
          excluded (set (target-ids (ontology/search-descriptions
                                     ctx {:query q :k 100 :granularity shape-axes
                                          :exclude-classes [learning/learning-domain-family-class]})))]
      (testing "without the exclusion the families and the generic seeds are all indexed documents"
        (is (= (into families generic) unexcluded)))
      (testing "the exclusion drops every family, the one not yet described included"
        (is (empty? (clojure.set/intersection families excluded))))
      (testing "the exclusion keeps every generic seed"
        (is (= generic excluded))))))

(deftest classify-task-hands-the-search-no-family-and-no-behaviour
  (with-ctx [ctx (indexed-ctx)]
    (let [{:keys [recipes marathon undescribed]} (family-world! ctx)
          asked (atom nil)
          real queries/recall-descriptions]
      (with-redefs [queries/recall-descriptions (fn [c opts] (reset! asked opts) (real c opts))
                    logic/reranker-rerank! (fn [_ {:keys [candidates]}]
                                             (mapv (fn [c] {:document-id (:document-id c) :fitness-score 0.5 :reasoning "stub"})
                                                   candidates))]
        (let [result (ontology/classify-task ctx {:task-signature "scale a recipe" :threshold 0.7})]
          (is (= #{"learning:TreeClass" "learning:TreeFingerprint"} (set (:classes @asked))))
          (is (= #{"learning:BehavioralSubtree" "learning:DomainFamily"} (set (:exclude-classes @asked))))
          (is (not-any? #{(str recipes) (str marathon) (str undescribed)}
                        (map #(str (:target-id %)) (:ranked-candidates result)))))))))
