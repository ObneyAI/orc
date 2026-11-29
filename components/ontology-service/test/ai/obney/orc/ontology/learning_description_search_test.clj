(ns ai.obney.orc.ontology.learning-description-search-test
  "Description search reads the learning ontology's Living Descriptions through the library's
   late-interaction index, on the ColBERT companion, and reproduces the old ColBERT description
   index exactly: the same rows, scores, matched passages and metadata, and the same reranking
   and penalties after recall. A description recorded before a search is found by it, and each
   tenant searches its own. Derived from DescriptionsAreSearchedInTheLearningOntology."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(def ^:private encoder
  "One encoder of the default checkpoint for the suite."
  (delay (colbert/encoder {})))

(defn- description-model []
  (colbert/model @encoder ontology/description-model-settings))

(defn- temp-root []
  (.toFile (java.nio.file.Files/createTempDirectory "learning-description-search-" (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- indexed-ctx [& {:keys [root store-id tenant-id]}]
  (parity/fresh-ctx (cond-> {:ontology/store-id (or store-id (parity/id 2))
                             :ontology/index-store (index-store/directory-index-store (or root (temp-root)))
                             :ontology/indexes {ontology/description-index-id
                                                (ontology/description-index-definition (description-model))}
                             :domain-penalty-model (colbert/model @encoder ontology/domain-penalty-model-settings)}
                      tenant-id (assoc :tenant-id tenant-id))))

(defmacro ^:private with-ctx [[sym ctx-form] & body]
  `(let [~sym ~ctx-form] (try ~@body (finally (parity/stop-ctx ~sym)))))

(defn- record-tree-class! [ctx target-id summary]
  (let [result (cp/process-command
                (assoc ctx :command {:command/name :ontology/record-tree-class-description
                                     :command/id (random-uuid)
                                     :command/timestamp (time/now)
                                     :target-id target-id
                                     :body {:capabilities ["a capability"] :strengths [] :weaknesses []
                                            :representative-uses ["a use"] :avoid-when ["the task is unrelated"]
                                            :summary summary :version 1 :consolidated-from-event-count 0}}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "description rejected" {:result result})))
    result))

(deftest the-library-index-reproduces-the-old-colbert-description-search
  (with-ctx [ctx (indexed-ctx)]
    (parity/build-world! ctx)
    (let [expected (:results (parity/read-expected))
          actual (parity/run-matrix ctx)]
      (is (= (set (keys expected)) (set (keys actual))))
      (doseq [[k rows] expected]
        (is (parity/same? rows (get actual k)) (str "the old ColBERT index's results for " (pr-str k)))))))

(deftest a-description-recorded-before-a-search-is-found-by-it
  (with-ctx [ctx (indexed-ctx)]
    (parity/build-world! ctx)
    (is (seq (ontology/search-descriptions ctx {:query "anything" :k 1})) "a first search reads the world")
    (let [invoices (parity/id 20)]
      (record-tree-class! ctx invoices "Translates a spreadsheet of supplier invoices into ledger entries.")
      (is (= (str invoices)
             (-> (ontology/search-descriptions ctx {:query "translate supplier invoices into ledger entries" :k 1})
                 first :document-metadata :target-id))
          "the next search finds it, with no rebuild in between"))))

(deftest each-tenant-searches-only-its-own-descriptions
  (let [root (temp-root)
        store-id (parity/id 3)]
    (with-ctx [a (indexed-ctx :root root :store-id store-id :tenant-id (parity/id 4))]
      (with-ctx [b (indexed-ctx :root root :store-id store-id :tenant-id (parity/id 5))]
        (record-tree-class! a (parity/id 21) "Translates a spreadsheet of supplier invoices into ledger entries.")
        (record-tree-class! b (parity/id 22) "Bakes a sourdough loaf and checks the crumb.")
        (is (= [(str (parity/id 21))]
               (mapv #(-> % :document-metadata :target-id) (ontology/search-descriptions a {:query "invoices" :k 5}))))
        (is (= [(str (parity/id 22))]
               (mapv #(-> % :document-metadata :target-id) (ontology/search-descriptions b {:query "invoices" :k 5}))))))))

(deftest without-a-description-index-a-search-finds-nothing
  (with-ctx [ctx (parity/fresh-ctx {})]
    (parity/build-world! ctx)
    (is (= [] (ontology/search-descriptions ctx {:query "verify the edit" :k 5})))
    (is (= [] (ontology/search-descriptions ctx {:query "verify the edit" :k 5 :rerank-with-intent "fit"})))))

(deftest a-tenant-with-no-descriptions-finds-nothing-and-never-reranks
  (with-ctx [ctx (indexed-ctx)]
    (let [rerank-calls (atom 0)]
      (with-redefs [logic/reranker-rerank! (fn [& _] (swap! rerank-calls inc) [])]
        (is (= [] (ontology/search-descriptions ctx {:query "verify the edit" :k 5})))
        (is (= [] (ontology/search-descriptions ctx {:query "verify the edit" :k 5 :rerank-with-intent "fit"})))
        (testing "nor when its learning ontology exists but holds no description"
          (is (not (:cognitect.anomalies/category (ontology/learning-ontology! ctx))))
          (is (= [] (ontology/search-descriptions ctx {:query "verify the edit" :k 5 :rerank-with-intent "fit"})))))
      (is (zero? @rerank-calls)
          "as when no index had been built, the search returns at once and never asks the reranker to rank nothing"))))

(deftest a-learning-target-uri-names-its-granularity-and-identifier
  (doseq [[granularity id] [[:node-type :llm]
                            [:node-type :orc/code]
                            [:node-instance [(parity/id 6) (parity/id 7)]]
                            [:tree-fingerprint "sha-parity-fingerprint-1"]
                            [:tree-fingerprint "seed:tree:ChunkedExtraction"]
                            [:tree-class (parity/id 8)]
                            [:tree-class "a-string-tree-class"]]]
    (testing (pr-str [granularity id])
      (is (= [granularity id] (logic/learning-target-ref (logic/learning-target-uri granularity id)))))))
