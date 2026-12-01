(ns ai.obney.orc.ontology.learning-target-links-test
  "Targets in the learning ontology carry their kind and their links: a minted domain family
   is a DomainFamily under its parent tree class, a behavior is a BehavioralSubtree under its
   parent behavior that composes into the tree classes it serves, and a tree class sits under
   its parent and is composed of its behaviors. Links mirror the managed graphs, which add
   links and never remove them. Replay derives the same kinds and links from the logs.
   Derived from OneLearningOntologyPerTenant, BehaviorsAreEntities and
   DecisionAndKnowledgeCommitTogether."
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

(defn- body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
          :avoid-when ["a guard"] :summary summary :version 1 :consolidated-from-event-count 0}
         extra))

(def ^:private lid learning/learning-ontology-id)
(def ^:private behavior-class (:behavioral-subtree learning/learning-target-classes))
(def ^:private broader "skos:broader")
(def ^:private composes learning/composes-into-property)
(def ^:private instance-of learning/instance-of-property)

(defn- class-of [ctx uri] (:entity-type (lib/get-concept-by-uri ctx lid uri)))

(defn- links
  "The [predicate target] of every stated link from uri: hierarchy and composition."
  [ctx uri]
  (into #{} (comp (filter #(= uri (:source-uri %)))
                  (filter #(contains? #{broader composes instance-of} (:predicate %)))
                  (map (juxt :predicate :target-uri)))
        (lib/get-relationships ctx lid {:concept uri :direction :outgoing})))

(defn- snapshot
  "Every target's kind and every stated hierarchy and composition link."
  [ctx]
  {:kinds (into #{} (map (juxt :uri :entity-type)) (remove #(= learning/learning-claim-class (:entity-type %))
                                                          (lib/get-concepts ctx {:ontology-id lid})))
   :links (into #{} (comp (filter #(contains? #{broader composes instance-of} (:predicate %)))
                          (map (juxt :source-uri :predicate :target-uri)))
                (lib/get-relationships ctx lid))})

(defn- target [granularity id] (logic/learning-target-uri granularity id))

(defn- minted-id [result]
  (some #(when (= :classification/behavioral-subtree-minted (:event/type %)) (:target-id %)) (:command-result/events result)))

(defn- drive-mints-and-links!
  "A behavior minted under a parent behavior, composing into a shell; a tree class with a
   parent and behaviors; a domain family minted under that tree class; birth claims on it."
  [ctx]
  (let [shell (random-uuid) parent-behavior (str (random-uuid)) other-behavior (random-uuid)
        tree-class (random-uuid) parent-class (random-uuid) family (random-uuid) fingerprint (str "sha-" (random-uuid))
        behavior (minted-id (command! ctx :classification/mint-behavioral-subtree
                                      {:name "reads a spreadsheet" :parent-behavior parent-behavior
                                       :body (body "a minted behavior" :composes-into [shell])
                                       :provenance :agent-minted}))]
    (command! ctx :living-description/record-tree-class-description
              {:target-id tree-class :body (body "a tree class")})
    (command! ctx :living-description/record-tree-description
              {:target-id fingerprint :body (body "an observed tree" :parent-tree-id parent-class
                                                  :behavioral-subtree-ids [other-behavior])})
    (command! ctx :classification/mint-domain-child
              {:parent-tree-id tree-class :child-tree-id family :domain-label "marathon training plan"
               :birth-description "Plans marathon training from a runner's history."})
    (command! ctx :living-description/record-claim-deltas
              {:granularity :tree-class :target-identifier family :evidence-event-count 0 :claim-set-version 0
               :deltas [{:operation :add :kind :capability :content "plans a marathon block" :episodes []
                         :from-legacy-corpus false :evidence-basis :classification-signature}]})
    {:shell shell :parent-behavior parent-behavior :other-behavior other-behavior :behavior behavior
     :tree-class tree-class :parent-class parent-class :family family :fingerprint fingerprint}))

(deftest a-minted-behavior-is-a-behavior-under-its-parent-composing-into-its-shells
  (with-ctx [ctx]
    (let [{:keys [behavior parent-behavior shell]} (drive-mints-and-links! ctx)
          uri (target :tree-fingerprint behavior)]
      (is (= behavior-class (class-of ctx uri)))
      (is (= #{[broader (target :tree-fingerprint parent-behavior)] [composes (target :tree-class shell)]} (links ctx uri)))
      (is (= behavior-class (class-of ctx (target :tree-fingerprint parent-behavior)))
          "the parent behavior exists as a behavior, even before it has a description")
      (is (= (:tree-class learning/learning-target-classes) (class-of ctx (target :tree-class shell)))))))

(deftest an-observed-tree-is-an-instance-of-its-tree-class-and-composed-of-its-behaviors
  (with-ctx [ctx]
    (let [{:keys [fingerprint parent-class other-behavior tree-class]} (drive-mints-and-links! ctx)
          uri (target :tree-fingerprint fingerprint)]
      (is (= (:tree-fingerprint learning/learning-target-classes) (class-of ctx uri)))
      (is (= #{[instance-of (target :tree-class parent-class)]} (links ctx uri)))
      (is (= (:tree-class learning/learning-target-classes) (class-of ctx (target :tree-class parent-class))))
      (is (= #{[composes uri]} (links ctx (target :tree-fingerprint other-behavior)))
          "a behavior the consolidator inferred for an observed tree composes into that tree")
      (is (= behavior-class (class-of ctx (target :tree-fingerprint other-behavior))))
      (is (empty? (links ctx (target :tree-class tree-class))) "a tree class's description states no links of its own"))))

(deftest a-minted-domain-family-is-a-family-under-its-parent-with-its-birth-claims
  (with-ctx [ctx]
    (let [{:keys [family tree-class]} (drive-mints-and-links! ctx)
          uri (target :tree-class family)]
      (is (= learning/learning-domain-family-class (class-of ctx uri)) "the birth claims did not reset the family's kind")
      (is (= #{[broader (target :tree-class tree-class)]} (links ctx uri)))
      (is (= ["plans a marathon block"] (mapv :content (ontology/get-claims ctx :tree-class family)))))))

(deftest links-are-added-and-never-removed-as-the-managed-graphs-do
  (with-ctx [ctx]
    (let [b (random-uuid) first-shell (random-uuid) second-shell (random-uuid)
          link-events #(count (filter (fn [e] (= :ontology/relationship-created (:event/type e)))
                                      (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))))
          behavior (minted-id (command! ctx :classification/mint-behavioral-subtree
                                        {:name "sticky links" :body (body "b" :composes-into [first-shell]) :provenance :agent-minted}))]
      (command! ctx :living-description/record-tree-description
                {:target-id behavior :body (body "b" :scope :behavioral-subtree :composes-into [first-shell] :version 2)})
      (let [after-restating (link-events)]
        (command! ctx :living-description/record-tree-description
                  {:target-id behavior :body (body "b" :scope :behavioral-subtree :composes-into [first-shell] :version 3)})
        (is (= after-restating (link-events)) "restating a link writes nothing"))
      (command! ctx :living-description/record-tree-description
                {:target-id behavior :body (body "b" :scope :behavioral-subtree :composes-into [second-shell] :version 4)})
      (is (= #{[composes (target :tree-class first-shell)] [composes (target :tree-class second-shell)]}
             (links ctx (target :tree-fingerprint behavior)))
          "a later body that omits a shell leaves its link"))))

(deftest an-observed-tree-moved-to-another-tree-class-is-an-instance-of-the-new-one-only
  (with-ctx [ctx]
    (let [fingerprint (str "sha-" (random-uuid)) first-class (random-uuid) second-class (random-uuid)]
      (command! ctx :living-description/record-tree-description {:target-id fingerprint :body (body "t" :parent-tree-id first-class)})
      (command! ctx :living-description/record-tree-description {:target-id fingerprint :body (body "t" :parent-tree-id second-class :version 2)})
      (is (= #{[instance-of (target :tree-class second-class)]} (links ctx (target :tree-fingerprint fingerprint)))))))

(deftest a-parent-tree-id-on-another-granularity-states-no-link
  (with-ctx [ctx]
    (let [t (random-uuid)]
      (command! ctx :living-description/record-tree-class-description {:target-id t :body (body "c" :parent-tree-id (random-uuid))})
      (is (empty? (links ctx (target :tree-class t))) "only an observed tree's parent tree class is a link, as the managed graph projects it"))))

(deftest replay-derives-the-same-kinds-and-links
  (let [[live events] (with-ctx [ctx]
                        (drive-mints-and-links! ctx)
                        [(snapshot ctx)
                         (into [] (remove #(contains? lib/graph-event-types (:event/type %)))
                               (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))])]
    (is (seq (:links live)) "the live path wrote links to compare")
    (with-ctx [fresh]
      (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh events))))
      (is (= live (snapshot fresh))))))
