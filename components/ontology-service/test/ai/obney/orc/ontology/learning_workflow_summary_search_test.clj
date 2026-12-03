(ns ai.obney.orc.ontology.learning-workflow-summary-search-test
  "A workflow's tree summary is a description-search document of its own kind
   (DescriptionsAreSearchedInTheLearningOntology): a search names the kinds it wants, and the
   library narrows to them before ranking, so a tree summary is found by a `:workflow` search
   or one that names no kind, and by no search that names other kinds, the classifiers' among
   them."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(def ^:private encoder (delay (colbert/encoder {})))

(defn- temp-root []
  (.toFile (java.nio.file.Files/createTempDirectory "learning-workflow-summary-search-" (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- indexed-ctx []
  (parity/fresh-ctx {:ontology/store-id (parity/id 2)
                     :ontology/index-store (index-store/directory-index-store (temp-root))
                     :ontology/indexes {ontology/description-index-id
                                        (ontology/description-index-definition
                                         (colbert/model @encoder ontology/description-model-settings))}
                     :domain-penalty-model (colbert/model @encoder ontology/domain-penalty-model-settings)}))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (indexed-ctx)] (try ~@body (finally (parity/stop-ctx ~sym)))))

(defn- body [summary]
  {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
   :avoid-when ["the task is unrelated"] :summary summary :version 1 :consolidated-from-event-count 0})

(defn- record! [ctx command-name target-id summary]
  (let [result (cp/process-command
                (assoc ctx :command {:command/name command-name :command/id (random-uuid)
                                     :command/timestamp (time/now)
                                     :target-id target-id :body (body summary)}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "description rejected" {:result result})))))

(def ^:private text "Translates a spreadsheet of supplier invoices into ledger entries.")

(def ^:private class-supers
  "Each class the learning ontology declares, with its super-classes."
  (into {} (keep (fn [[operation request]]
                   (when (= :declare-class operation) [(:class request) (set (:super-classes request))])))
        learning/schema-operations))

(defn- ancestors-of [class]
  (let [direct (get class-supers class)]
    (into direct (mapcat ancestors-of) direct)))

(deftest the-description-index-covers-every-description-target-class
  (let [covered (set (:classes (ontology/description-index-definition nil)))
        covered? (fn [class] (or (contains? covered class) (boolean (some covered (ancestors-of class)))))
        targets (filter #(contains? (ancestors-of %) learning/target-class) (keys class-supers))
        abstract #{learning/shape-class}]
    (is (= #{"learning:TreeClass" "learning:NodeType" "learning:TreeFingerprint" "learning:NodeInstance"
             "learning:Workflow"}
           covered)
        "the classes of the description-search documents, the workflow's tree summary among them")
    (is (contains? (set targets) (ontology/learning-target-class :workflow))
        "the workflow class is a description target")
    (is (empty? (into #{} (remove covered?) (remove abstract targets)))
        "every concrete description target class is covered, itself or through a super-class")))

(deftest a-recorded-tree-summary-is-a-description-search-document-of-its-own-kind
  (with-ctx [ctx]
    (let [tree-class (parity/id 20)
          workflow (parity/id 21)
          q "translate supplier invoices into ledger entries"]
      (record! ctx :living-description/record-tree-class-description tree-class text)
      (record! ctx :living-description/record-workflow-description workflow text)
      (is (= text (:summary (ontology/get-description ctx :workflow workflow))) "the tree summary is recorded")
      (testing "a search that names no kind finds the tree class and the tree summary"
        (is (= #{(str tree-class) (str workflow)}
               (set (map #(-> % :document-metadata :target-id) (ontology/search-descriptions ctx {:query q :k 50}))))))
      (testing "a search for the tree class's kind finds the tree class alone"
        (is (= [(str tree-class)]
               (mapv #(-> % :document-metadata :target-id)
                     (ontology/search-descriptions ctx {:query q :k 50 :granularity :tree-class})))))
      (testing "the index holds both"
        (let [uris (set (map :uri (lib/index-entries ctx learning/learning-ontology-id ontology/description-index-id)))]
          (is (= #{(ontology/learning-target-uri :tree-class tree-class)
                   (ontology/learning-target-uri :workflow workflow)}
                 uris)))))))

(deftest a-recorded-tree-summary-is-found-by-a-workflow-search-at-once
  (with-ctx [ctx]
    (let [workflow (parity/id 31)]
      (record! ctx :living-description/record-workflow-description workflow text)
      (let [rows (ontology/search-descriptions ctx {:query "translate supplier invoices into ledger entries"
                                                    :k 5 :granularity :workflow})]
        (is (= [1] (mapv :rank rows)))
        (is (= [:workflow] (mapv #(-> % :document-metadata :granularity) rows)))
        (is (= [(str workflow)] (mapv #(-> % :document-metadata :target-id) rows))
            "the row names the tree summary's sheet")))))

(deftest a-converted-tree-summary-is-found-as-the-whole-body-was
  (with-ctx [ctx]
    (let [workflows (mapv #(parity/id (+ 400 %)) (range 3))
          texts ["Translates a spreadsheet of supplier invoices into ledger entries."
                 "Classifies incoming support tickets by urgency and product area."
                 "Extracts the parties and dates from a signed contract."]
          search (fn [q] (mapv #(-> % :document-metadata :target-id)
                               (ontology/search-descriptions ctx {:query q :k 5 :granularity :workflow})))
          queries ["translate supplier invoices into ledger entries" "classify support tickets by urgency"
                   "extract parties and dates from a contract"]]
      (doseq [[id text] (map vector workflows texts)]
        (record! ctx :living-description/record-workflow-description id text))
      (let [before (mapv search queries)]
        (is (every? seq before))
        (is (not (:cognitect.anomalies/category (ontology/bring-up-to-date! ctx))))
        (is (every? #(seq (ontology/get-claims ctx :workflow %)) workflows) "each tree summary is converted to claims")
        (is (= before (mapv search queries))
            "the same members in the same order: a converted tree summary reads as its whole body did")
        (is (= (mapv str workflows) (mapv (comp first search) queries)) "and each query's top result is its own summary")))))

(defn- stub-reranker
  "A deterministic stand-in for the LLM reranker: each candidate's fitness follows from its
   document id, in the candidates' order."
  [_ctx {:keys [candidates]}]
  (mapv (fn [{:keys [document-id]}]
          {:document-id document-id
           :fitness-score (/ (double (mod (Math/abs (long (.hashCode ^String document-id))) 1000)) 1000.0)
           :reasoning (str "stub reasoning for " document-id)})
        candidates))

(def ^:private minted (java.util.UUID. 0 77))

(defn- classifications
  "What the two classifiers answer for each parity query, with a fixed mint and a stubbed reranker."
  [ctx]
  (with-redefs [logic/reranker-rerank! stub-reranker
                random-uuid (constantly minted)]
    (into (sorted-map)
          (for [[query-key q] parity/queries]
            [query-key {:task (ontology/classify-task ctx {:task-signature q :threshold 0.5})
                        :behaviors (ontology/classify-behaviors ctx {:task-signature q :threshold 0.0 :top-n 2})}]))))

(deftest tree-summaries-change-no-classification
  (with-ctx [ctx]
    (parity/build-world! ctx)
    (let [before (classifications ctx)]
      (doseq [[n [query-key q]] (map-indexed vector parity/queries)]
        (record! ctx :living-description/record-workflow-description (parity/id (+ 100 n)) q)
        (record! ctx :living-description/record-workflow-description (parity/id (+ 200 n)) (str q " " q)))
      (testing "the tree summaries are in the index, and a search that names no kind finds them first"
        (doseq [[query-key q] parity/queries]
          (is (= :workflow (-> (ontology/search-descriptions ctx {:query q :k 1}) first :document-metadata :granularity))
              (str "a tree summary equal to the query outranks the world's descriptions, " query-key))))
      (testing "the classifiers answer exactly as they did with no tree summaries"
        (is (= before (classifications ctx)))))))

(deftest a-search-that-names-other-kinds-never-returns-a-tree-summary
  (with-ctx [ctx]
    (parity/build-world! ctx)
    (let [q (:verify parity/queries)
          all-before (ontology/search-descriptions ctx {:query q :k 50})]
      (is (not-any? #{:workflow} (map #(-> % :document-metadata :granularity) all-before)))
      (record! ctx :living-description/record-workflow-description (parity/id 301) q)
      (testing ":all returns the tree summary alongside the other kinds, and never fewer than exist"
        (let [rows (ontology/search-descriptions ctx {:query q :k 50})
              kinds (set (map #(-> % :document-metadata :granularity) rows))]
          (is (contains? kinds :workflow))
          (is (every? kinds [:tree-class :tree-fingerprint :behavioral-subtree :node-type :node-instance]))
          (is (= (inc (count all-before)) (count rows)))
          (is (= (range 1 (inc (count rows))) (map :rank rows)))))
      (testing "a search that names other kinds never returns one"
        (doseq [granularity [:tree-class :tree-fingerprint :behavioral-subtree :node-type :node-instance
                             #{:tree-class :tree-fingerprint} #{:tree-fingerprint :behavioral-subtree}]]
          (let [rows (ontology/search-descriptions ctx {:query q :k 50 :granularity granularity})]
            (is (seq rows) (str granularity))
            (is (not-any? #{:workflow} (map #(-> % :document-metadata :granularity) rows)) (str granularity))))))))
