(ns ai.obney.orc.ontology.learning-index-processor-test
  "ORC keeps its learning indexes caught up as learning changes arrive, through the library's
   index processor, and runs no reindex processor of its own. Derived from
   DescriptionsAreSearchedInTheLearningOntology."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is]]))

(def ^:private encoder (delay (colbert/encoder {})))

(defn- temp-root []
  (.toFile (java.nio.file.Files/createTempDirectory "learning-index-processor-" (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- indexed-ctx []
  (parity/fresh-ctx {:ontology/store-id (parity/id 2)
                     :ontology/index-store (index-store/directory-index-store (temp-root))
                     :ontology/indexes {ontology/description-index-id
                                        (ontology/description-index-definition
                                         (colbert/model @encoder ontology/description-model-settings))}}))

(defmacro ^:private with-ctx [[sym ctx-form] & body]
  `(let [~sym ~ctx-form] (try ~@body (finally (parity/stop-ctx ~sym)))))

(def ^:private processor-name :ontology/on-learning-change-catch-up-indexes)

(defn- processor [] (get @tp/processor-registry* processor-name))

(defn- deliver!
  "Deliver one event as the tenant poller does: the handler, then the effect it returns."
  [ctx event]
  (let [result ((:handler-fn (processor)) (assoc ctx :event event))]
    (when-let [effect (:result/effect result)] (effect))
    result))

(defn- graph-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types lib/graph-event-types})))

(defn- available
  "The description index as it stands, without the catch-up a search runs first."
  [ctx query]
  (let [result (lib/search ctx learning/learning-ontology-id
                           {:query-text query :signals #{:late-interaction}
                            :late-interaction-index ontology/description-index-id
                            :freshness :available :limit 5})]
    (if (:cognitect.anomalies/category result) result (mapv :uri result))))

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

(deftest the-index-processor-catches-the-learning-indexes-up-as-changes-arrive
  (with-ctx [ctx (indexed-ctx)]
    (is (some? (processor)) "ORC registers the library's index processor")
    (is (= (set lib/graph-event-types) (set (:topics (processor)))) "for every graph change")
    (record-tree-class! ctx (parity/id 30) "Translates a spreadsheet of supplier invoices into ledger entries.")
    (is (= [] (available ctx "supplier invoices into ledger entries")) "before delivery the index stands where it was")
    (doseq [event (graph-events ctx)] (deliver! ctx event))
    (is (= [(logic/learning-target-uri :tree-class (parity/id 30))]
           (available ctx "supplier invoices into ledger entries"))
        "after delivery the description is indexed, with no search having caught it up")))

(deftest the-index-processor-ignores-changes-to-other-ontologies
  (with-ctx [ctx (indexed-ctx)]
    (let [other (:ontology-id (lib/create-ontology! ctx {:name "Another" :scope :domain}))]
      (lib/create-concept! ctx other {:uri "urn:other" :label "other" :description "supplier invoices"})
      (let [events (filterv #(= other (:ontology-id %)) (graph-events ctx))]
        (is (seq events))
        (is (every? #(= {} (deliver! ctx %)) events) "no effect for an ontology ORC does not search")))))

(deftest no-reindex-processor-of-orcs-own-remains
  (is (not-any? #(contains? @tp/processor-registry* %)
                [:ontology/on-description-updated-maybe-reindex :ontology/on-behavioral-subtree-minted-force-rebuild])))
