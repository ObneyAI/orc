(ns ai.obney.orc.ontology.learning-workflow-summary-search-test
  "A workflow's tree summary is a learning target and not a description-search document
   (spec contract LearningOntology): the description index covers exactly the classes it
   covered before workflows had a class, so no description search returns a tree summary and
   a tree summary never occupies the classifier's fetch window, whatever it says."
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

(deftest the-description-index-covers-no-workflow-class
  (let [covered (set (:classes (ontology/description-index-definition nil)))
        covered? (fn [class] (or (contains? covered class) (boolean (some covered (ancestors-of class)))))
        targets (filter #(contains? (ancestors-of %) learning/target-class) (keys class-supers))
        abstract #{learning/shape-class}]
    (is (= #{"learning:TreeClass" "learning:NodeType" "learning:TreeFingerprint" "learning:NodeInstance"}
           covered)
        "the classes of the targets that were description-search documents before workflows had a class")
    (is (contains? (set targets) (ontology/learning-target-class :workflow))
        "the workflow class is a description target")
    (is (= #{(ontology/learning-target-class :workflow)}
           (into #{} (remove covered?) (remove abstract targets)))
        "every concrete description target class but the workflow's is covered, itself or through a super-class")))

(deftest a-recorded-tree-summary-is-in-no-description-search-result
  (with-ctx [ctx]
    (let [tree-class (parity/id 20)
          workflow (parity/id 21)]
      (record! ctx :living-description/record-tree-class-description tree-class text)
      (record! ctx :living-description/record-workflow-description workflow text)
      (is (= text (:summary (ontology/get-description ctx :workflow workflow))) "the tree summary is recorded")
      (testing "a search for exactly its text finds the tree class and never the tree summary"
        (let [ids (mapv #(-> % :document-metadata :target-id)
                        (ontology/search-descriptions ctx {:query "translate supplier invoices into ledger entries" :k 50}))]
          (is (= [(str tree-class)] ids))
          (is (not-any? #{(str workflow)} ids))))
      (testing "the index holds the tree class alone: the tree summary is not a document"
        (let [uris (set (map :uri (lib/index-entries ctx learning/learning-ontology-id ontology/description-index-id)))]
          (is (= #{(ontology/learning-target-uri :tree-class tree-class)} uris)))))))
