(ns ai.obney.orc.ontology.learning-workflow-class-test
  "A workflow that has a tree summary is a description target of the learning ontology, of
   its own class, a sub-class of the description-target class. A tenant whose learning
   ontology predates the class gains it by a schema change committed with the first write
   that needs it, and a replayed workflow description lands under it. Derived from
   OneLearningOntologyPerTenant: \"workflows that have a tree summary ... A tenant whose
   learning ontology predates a target class gains it by a schema change committed with the
   first write that needs it.\""
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.ontology.grain :as grain]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(def ^:private category :cognitect.anomalies/category)

(def ^:private workflow-class "learning:Workflow")

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-workflow-class-" (random-uuid))]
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

(defn- append! [ctx events]
  (store-protocol/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events (vec events)}))

(defn- events-of [ctx types]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types types})))

(defn- transactions [ctx] (count (events-of ctx #{:grain/tx})))

(defn- class-declarations [ctx] (events-of ctx #{:ontology/class-declared}))

(defn- body [summary]
  {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
   :avoid-when ["the task is unrelated"] :summary summary :version 1 :consolidated-from-event-count 0})

(defn- record-workflow! [ctx sheet-id summary]
  (ontology/record-seed! ctx :workflow {:target-id sheet-id :body (body summary)}))

(def ^:private oid learning/learning-ontology-id)

(defn- classes
  "The classes the tenant's learning ontology declares, read without ensuring or cutting
   over anything."
  [ctx]
  (:classes (lib/get-ontology ctx oid)))

(defn- create-ontology-before-the-workflow-class!
  "The learning ontology as an earlier ORC declared it: the whole schema but the class of a
   workflow, in one append."
  [ctx]
  (let [operations (remove (fn [[_ request]] (= workflow-class (:class request)))
                           (logic/learning-ontology-operations))
        prepared (grain/prepare ctx (vec operations))]
    (is (not (category prepared)) (pr-str prepared))
    (let [result (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                :events (vec (:command-result/events prepared))
                                                :cas (:command-result/cas prepared)})]
      (is (not (category result)) (pr-str result)))
    (is (not (contains? (classes ctx) workflow-class)) "the ontology predates the class")))


(deftest the-workflow-class-is-a-uri-stable-sub-class-of-the-description-target-class
  (with-ctx [ctx]
    (ontology/learning-ontology! ctx)
    (let [workflow (get (classes ctx) workflow-class)]
      (is (= workflow-class (ontology/learning-target-class :workflow)))
      (is (= ["learning:DescriptionTarget"] (:super-classes workflow)))
      (is (true? (:uri-stable? workflow))))))

(deftest a-tenant-whose-learning-ontology-predates-the-class-gains-it-with-its-first-tree-summary
  (with-ctx [ctx]
    (create-ontology-before-the-workflow-class! ctx)
    (let [first-sheet (random-uuid)
          second-sheet (random-uuid)
          revision (lib/get-revision ctx oid)
          appends (transactions ctx)
          declared (count (class-declarations ctx))
          result (record-workflow! ctx first-sheet "The first tree summary.")]
      (is (not (category result)) (pr-str result))
      (testing "the class commits with the first write of the seed, which takes no append or revision of its own"
        (is (= (+ appends 2) (transactions ctx)) "the seed's metadata decision and its claim decision, two appends")
        (is (= (+ revision 2) (lib/get-revision ctx oid)) "two revisions of the learning ontology, one for each")
        (is (= (inc declared) (count (class-declarations ctx))) "the class was declared once")
        (is (= 1 (count (events-of ctx #{:living-description/target-metadata-set})))
            "with ORC's metadata decision event, which is that append's own")
        (is (= 1 (count (events-of ctx #{:living-description/claim-deltas-recorded})))
            "and the seed's claim decision after it"))
      (testing "the target is of the new class, a sub-class of the description targets"
        (let [workflow (get (classes ctx) workflow-class)
              concept (lib/get-concept-by-uri ctx oid (ontology/learning-target-uri :workflow first-sheet))]
          (is (= ["learning:DescriptionTarget"] (:super-classes workflow)))
          (is (= workflow-class (:entity-type concept)))
          (is (= "The first tree summary." (:summary (ontology/get-description ctx :workflow first-sheet))))))
      (testing "a second tree summary declares nothing"
        (let [declared-after (count (class-declarations ctx))
              revision-after (lib/get-revision ctx oid)
              result (record-workflow! ctx second-sheet "The second tree summary.")]
          (is (not (category result)) (pr-str result))
          (is (= declared-after (count (class-declarations ctx))))
          (is (= (+ revision-after 2) (lib/get-revision ctx oid)) "just its own two appends")
          (is (= "The second tree summary." (:summary (ontology/get-description ctx :workflow second-sheet))))
          (is (= "The first tree summary." (:summary (ontology/get-description ctx :workflow first-sheet)))))))))

(deftest a-tenant-created-with-the-class-declares-nothing-for-its-first-tree-summary
  (with-ctx [ctx]
    (let [_ (ontology/learning-ontology! ctx)
          declared (count (class-declarations ctx))]
      (is (contains? (classes ctx) workflow-class) "a new ontology is declared with the class")
      (is (not (category (record-workflow! ctx (random-uuid) "A tree summary."))))
      (is (= declared (count (class-declarations ctx))))
      (is (= 3 (lib/get-revision ctx oid)) "the ontology with its schema is revision 1; the seed's metadata decision is revision 2 and its claim decision revision 3"))))

(defn- history-event [sheet-id summary]
  (es/->event {:type :living-description/tree-description-updated
               :tags #{[:sheet sheet-id]
                       [:description-target (logic/stable-uuid-from (str "workflow:" sheet-id))]}
               :body {:target-type :workflow :target-id sheet-id :body (body summary)
                      :recorded-at (logic/now-str)}}))

(deftest a-workflow-description-replayed-by-cutover-lands-under-the-workflow-class
  (testing "a tenant with no learning ontology yet"
    (with-ctx [ctx]
      (let [sheet-id (random-uuid)]
        (append! ctx [(history-event sheet-id "Recorded before the learning ontology existed.")])
        (let [result (ontology/cut-over! ctx)
              concept (lib/get-concept-by-uri ctx oid (ontology/learning-target-uri :workflow sheet-id))]
          (is (not (category result)) (pr-str result))
          (is (pos? (:batches result)))
          (is (= workflow-class (:entity-type concept)))
          (is (= "Recorded before the learning ontology existed."
                 (:summary (ontology/get-description ctx :workflow sheet-id))))
          (is (= {:batches 0} (ontology/cut-over! ctx)) "cutting over again appends nothing")))))
  (testing "a tenant whose learning ontology predates the class"
    (with-ctx [ctx]
      (let [sheet-id (random-uuid)]
        (append! ctx [(history-event sheet-id "Recorded before the ontology and its class.")])
        (create-ontology-before-the-workflow-class! ctx)
        (let [result (ontology/cut-over! ctx)
              concept (lib/get-concept-by-uri ctx oid (ontology/learning-target-uri :workflow sheet-id))]
          (is (not (category result)) (pr-str result))
          (is (contains? (classes ctx) workflow-class) "the replay declared the class with its first write")
          (is (= workflow-class (:entity-type concept)))
          (is (= "Recorded before the ontology and its class."
                 (:summary (ontology/get-description ctx :workflow sheet-id))))
          (is (= {:batches 0} (ontology/cut-over! ctx))))))))
