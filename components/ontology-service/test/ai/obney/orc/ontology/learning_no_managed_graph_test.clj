(ns ai.obney.orc.ontology.learning-no-managed-graph-test
  "Learning writes go to the learning ontology alone: a domain-family mint creates its family
   there, minting the same family again creates nothing, and no managed tree-class or
   behavioral-subtree graph is written or projected. Derived from OneLearningOntologyPerTenant,
   LearningWritesStayInTheirOntology and MintDomainFamily."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-no-managed-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. ^String (::cache-dir ctx))))] (.delete ^java.io.File f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(defn- ok! [result]
  (is (not (:cognitect.anomalies/category result)) (pr-str result))
  result)

(defn- managed-concepts
  "Every concept of the tenant outside the learning ontology whose URI is a managed graph's."
  [ctx]
  (filterv #(or (str/starts-with? (str (:uri %)) "tree-class:")
                (str/starts-with? (str (:uri %)) "behavioral-subtree:"))
           (lib/get-concepts ctx {})))

(defn- events-of [ctx type]
  (filterv #(= type (:event/type %)) (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))))

(deftest a-mint-creates-its-family-in-the-learning-ontology-alone
  (with-ctx [ctx]
    (let [parent (random-uuid) child (random-uuid)]
      (ok! (command! ctx :classification/mint-domain-child
                     {:parent-tree-id parent :child-tree-id child :domain-label "invoice-ledger"
                      :birth-description "Turns supplier invoices into ledger postings."}))
      (is (= [] (managed-concepts ctx)) "no managed tree-class graph is written")
      (let [family (lib/get-concept-by-uri ctx learning/learning-ontology-id (logic/learning-target-uri :tree-class child))]
        (is (= learning/learning-domain-family-class (:entity-type family)))
        (is (= "invoice-ledger" (:label family)))
        (is (= "Turns supplier invoices into ledger postings." (:description family)))
        (is (= [(logic/learning-target-uri :tree-class parent)] (vec (:broader family))))))))

(deftest minting-the-same-family-again-creates-nothing
  (with-ctx [ctx]
    (let [parent (random-uuid) child (random-uuid)
          mint {:parent-tree-id parent :child-tree-id child :domain-label "invoice-ledger"
                :birth-description "Turns supplier invoices into ledger postings."}]
      (ok! (command! ctx :classification/mint-domain-child mint))
      (let [domain-events #(into [] (remove (comp #{:grain/tx} :event/type))
                                 (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))
            before (count (domain-events))]
        (ok! (command! ctx :classification/mint-domain-child mint))
        (is (= before (count (domain-events)))
            "the second mint appends nothing but Grain's own transaction record")
        (is (= 1 (count (events-of ctx :classification/domain-child-minted))))))))

(deftest minting-a-family-again-under-another-label-or-description-changes-nothing
  (with-ctx [ctx]
    (let [parent (random-uuid) child (random-uuid)
          uri (logic/learning-target-uri :tree-class child)]
      (ok! (command! ctx :classification/mint-domain-child
                     {:parent-tree-id parent :child-tree-id child :domain-label "invoice-ledger"
                      :birth-description "Turns supplier invoices into ledger postings."}))
      (let [domain-events #(into [] (remove (comp #{:grain/tx} :event/type))
                                 (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))
            before (count (domain-events))
            family-before (lib/get-concept-by-uri ctx learning/learning-ontology-id uri)]
        (ok! (command! ctx :classification/mint-domain-child
                       {:parent-tree-id parent :child-tree-id child :domain-label "supplier-invoices"
                        :birth-description "A freshly generated description of the same family."}))
        (is (= before (count (domain-events)))
            "a family that exists is minted once: a later mint, as the managed graph fence had it, appends nothing")
        (is (= ((juxt :label :description) family-before)
               ((juxt :label :description) (lib/get-concept-by-uri ctx learning/learning-ontology-id uri)))
            "the family keeps the label and birth description it was born with")))))

(deftest a-family-described-before-its-mint-is-still-minted
  (with-ctx [ctx]
    (let [parent (random-uuid) child (random-uuid)]
      (ok! (ontology/record-seed! ctx :tree-class
                                  {:target-id child
                                   :body {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
                                          :avoid-when ["unrelated"] :summary "A description recorded first." :version 1
                                          :consolidated-from-event-count 0}}))
      (ok! (command! ctx :classification/mint-domain-child
                     {:parent-tree-id parent :child-tree-id child :domain-label "invoice-ledger"
                      :birth-description "Turns supplier invoices into ledger postings."}))
      (is (= 1 (count (events-of ctx :classification/domain-child-minted))) "an existing target that is not yet a family is minted")
      (is (= learning/learning-domain-family-class
             (:entity-type (lib/get-concept-by-uri ctx learning/learning-ontology-id (logic/learning-target-uri :tree-class child))))))))

(deftest no-managed-graph-projection-remains
  (is (not-any? #(contains? @tp/processor-registry* %)
                [:ontology/on-tree-description-updated-project-concept
                 :ontology/on-behavioral-subtree-description-updated-project-concept])))
