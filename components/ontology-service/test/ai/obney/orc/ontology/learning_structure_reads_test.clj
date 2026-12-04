(ns ai.obney.orc.ontology.learning-structure-reads-test
  "The classifier's walk-down children, the behaviors that compose into a structural context, and
   the harvest's walk to a behavior's top-most ancestor are read from the learning ontology's
   links: an observed tree is an instance of its tree class, a behavior composes into a tree class
   or an observed tree, and a behavior sits under its parent. Derived from BehaviorsAreEntities
   and OneLearningOntologyPerTenant."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries :as queries]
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
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-target-links-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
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


(defn- minted [result]
  (some #(when (= :classification/behavioral-subtree-minted (:event/type %)) (:target-id %)) (:command-result/events result)))

(defn- structure-fixture!
  "A tree class with two observed trees and a family under it; a chain of three behaviors; one
   behavior composing into a context id as a tree class and another inferred for it as an
   observed tree."
  [ctx]
  (let [tree-class (random-uuid) fp-one (str "sha-" (random-uuid)) fp-two (str "sha-" (random-uuid))
        context (random-uuid) classified (random-uuid)]
    (seed! ctx :tree-class {:target-id tree-class :body (body "a tree class")})
    (seed! ctx :tree-fingerprint {:target-id fp-one :body (body "first observed tree" :parent-tree-id tree-class)})
    (seed! ctx :tree-fingerprint {:target-id fp-two :body (body "second observed tree" :parent-tree-id tree-class)})
    (command! ctx :classification/mint-domain-child {:parent-tree-id tree-class :child-tree-id (random-uuid) :domain-label "a family"})
    (let [top (minted (command! ctx :classification/mint-behavioral-subtree {:name "top" :body (body "top") :provenance :agent-minted}))
          middle (minted (command! ctx :classification/mint-behavioral-subtree {:name "middle" :parent-behavior top :body (body "middle") :provenance :agent-minted}))
          leaf (minted (command! ctx :classification/mint-behavioral-subtree {:name "leaf" :parent-behavior middle :body (body "leaf") :provenance :agent-minted}))
          declared (minted (command! ctx :classification/mint-behavioral-subtree
                                     {:name "declared" :body (body "declared" :composes-into [context]) :provenance :agent-minted}))
          inferred (random-uuid)]
      (seed! ctx :tree-fingerprint
                {:target-id context :body (body "the context as an observed tree" :behavioral-subtree-ids [inferred])})
      {:tree-class tree-class :fp-one fp-one :fp-two fp-two :context context :classified classified
       :top top :middle middle :leaf leaf :declared declared :inferred inferred})))

(defn- classify! [ctx {:keys [classified leaf]}]
  (command! ctx :classification/assign-task-class
            {:source-sheet-id (random-uuid) :source-tick-id (random-uuid) :source-node-id (random-uuid)
             :assigned-tree-id classified :confidence 0.9 :top-candidates [] :reasoning "fixture"
             :was-fresh-mint? false :behavioral-subtrees [{:behavior-id leaf :confidence 0.9}]}))

(defn- reads [ctx {:keys [tree-class context classified]}]
  {:children (set (map #(select-keys % [:target-id :scope]) (#'logic/get-tree-class-children ctx tree-class)))
   :composers (logic/structural-composers ctx context)
   :ancestor (queries/nearest-abstract-behavior ctx classified)})

(defn- expected [{:keys [fp-one fp-two declared inferred top]}]
  {:children #{{:target-id fp-one :scope :tree-fingerprint} {:target-id fp-two :scope :tree-fingerprint}}
   :composers #{declared inferred}
   :ancestor (str top)})

(deftest the-structure-reads-answer-from-the-live-path
  (with-ctx [ctx]
    (let [fixture (structure-fixture! ctx)]
      (classify! ctx fixture)
      (is (= (expected fixture) (reads ctx fixture))))))

(deftest the-structure-reads-answer-from-the-learning-ontology-alone
  (testing "ORC's records replayed into a fresh learning ontology, with no managed graph, answer the same"
    (let [[fixture events] (with-ctx [ctx] [(structure-fixture! ctx)
                                            (into [] (remove #(contains? lib/graph-event-types (:event/type %)))
                                                  (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))])]
      (with-ctx [fresh]
        (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh events))))
        (classify! fresh fixture)
        (is (empty? (filter #(some-> (:uri %) (.startsWith "tree-class:")) (lib/get-concepts fresh {})))
            "the fresh store has no managed tree-class graph")
        (is (empty? (filter #(some-> (:uri %) (.startsWith "behavioral-subtree:")) (lib/get-concepts fresh {})))
            "nor a managed behavior graph")
        (is (= (expected fixture) (reads fresh fixture)))))))

(deftest a-behavior-with-no-parent-is-its-own-top-most-ancestor
  (with-ctx [ctx]
    (let [{:keys [top] :as fixture} (structure-fixture! ctx)]
      (command! ctx :classification/assign-task-class
                {:source-sheet-id (random-uuid) :source-tick-id (random-uuid) :source-node-id (random-uuid)
                 :assigned-tree-id (:classified fixture) :confidence 0.9 :top-candidates [] :reasoning "fixture"
                 :was-fresh-mint? false :behavioral-subtrees [{:behavior-id top :confidence 0.9}]})
      (is (= top (queries/nearest-abstract-behavior ctx (:classified fixture)))
          "with no parent the walk returns the classified id as it was recorded"))))
