(ns ai.obney.orc.ontology.target-metadata-test
  "A target's graph metadata (its scope, its parent tree class or behavior, the shells a
   behavior composes into, the behaviors an observed tree is composed of, its domain label)
   is a learning decision of its own, so a target that has claims and no body still has a
   place in the graph. It folds into the target's description the way the keys carried
   forward by an assembly do, and the learning ontology derives the same kinds and links
   from it as from a body. Derived from EveryTargetIsClaimBacked and
   DecisionAndKnowledgeCommitTogether."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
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
  (let [cache-dir (str "/tmp/target-metadata-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. (::cache-dir ctx))))] (.delete f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (let [result (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                               :command/timestamp (time/now)} params)))]
    (is (not (:cognitect.anomalies/category result)) (pr-str [name result]))
    result))

(def ^:private lid learning/learning-ontology-id)
(def ^:private broader "skos:broader")
(def ^:private composes learning/composes-into-property)
(def ^:private instance-of learning/instance-of-property)

(defn- snapshot
  "Every target's kind and every stated hierarchy and composition link."
  [ctx]
  {:kinds (into #{} (map (juxt :uri :entity-type)) (remove #(= learning/learning-claim-class (:entity-type %))
                                                          (lib/get-concepts ctx {:ontology-id lid})))
   :links (into #{} (comp (filter #(contains? #{broader composes instance-of} (:predicate %)))
                          (map (juxt :source-uri :predicate :target-uri)))
                (lib/get-relationships ctx lid))})

(defn- body [& {:as extra}]
  (merge {:capabilities [] :strengths [] :weaknesses [] :representative-uses []
          :avoid-when [] :summary "s" :version 1 :consolidated-from-event-count 0}
         extra))

(def ^:private behavior-id (random-uuid))
(def ^:private fingerprint (str "sha-" (random-uuid)))
(def ^:private shell (random-uuid))
(def ^:private parent-behavior (str (random-uuid)))
(def ^:private parent-class (random-uuid))
(def ^:private composed-behavior (random-uuid))

(def ^:private behavior-metadata
  {:scope :behavioral-subtree :parent-behavior parent-behavior :composes-into [shell]})

(def ^:private tree-metadata
  {:parent-tree-id parent-class :behavioral-subtree-ids [composed-behavior]})

(defn- by-body! [ctx]
  (legacy-history/append-whole-bodies! ctx [[:tree-fingerprint behavior-id (body behavior-metadata)]
                                            [:tree-fingerprint fingerprint (body tree-metadata)]])
  (let [result (ontology/cut-over! ctx)]
    (is (not (:cognitect.anomalies/category result)) (pr-str result))))

(defn- by-metadata! [ctx]
  (command! ctx :living-description/set-target-metadata
            {:granularity :tree-fingerprint :target-identifier behavior-id :metadata behavior-metadata})
  (command! ctx :living-description/set-target-metadata
            {:granularity :tree-fingerprint :target-identifier fingerprint :metadata tree-metadata}))

(deftest metadata-on-a-target-with-no-body-gives-the-kinds-and-links-a-body-gives
  (let [by-a-body (with-ctx [ctx] (by-body! ctx) (snapshot ctx))
        by-metadata (with-ctx [ctx] (by-metadata! ctx) (snapshot ctx))]
    (is (seq (:links by-a-body)) "the body path wrote links to compare")
    (is (= (:kinds by-a-body) (:kinds by-metadata)))
    (is (= (:links by-a-body) (:links by-metadata)))
    (is (contains? (:links by-metadata) [(logic/learning-target-uri :tree-fingerprint behavior-id) broader
                                         (logic/learning-target-uri :tree-fingerprint parent-behavior)]))
    (is (contains? (:links by-metadata) [(logic/learning-target-uri :tree-fingerprint fingerprint) instance-of
                                         (logic/learning-target-uri :tree-class parent-class)]))))

(deftest replay-derives-the-same-kinds-and-links-from-metadata-decisions
  (let [[live log] (with-ctx [ctx]
                     (by-metadata! ctx)
                     [(snapshot ctx)
                      (into [] (remove #(contains? lib/graph-event-types (:event/type %)))
                            (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))])]
    (is (seq (:links live)))
    (with-ctx [fresh]
      (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh log))))
      (is (= live (snapshot fresh))))))

(deftest metadata-is-read-as-the-targets-description-and-survives-its-first-claim
  (with-ctx [ctx]
    (by-metadata! ctx)
    (is (= behavior-metadata (select-keys (ontology/get-description ctx :tree-fingerprint behavior-id)
                                          [:scope :parent-behavior :composes-into])))
    (is (= 0 (ontology/get-claim-set-version ctx :tree-fingerprint behavior-id))
        "metadata is not a claim decision and does not advance the claim-set version")
    (command! ctx :living-description/record-claim-deltas
              {:granularity :tree-fingerprint :target-identifier behavior-id :evidence-event-count 0
               :claim-set-version 0
               :deltas [{:operation :add :kind :capability :content "reads sheets" :episodes []
                         :from-legacy-corpus false :evidence-basis :classification-signature}]})
    (let [assembled (ontology/get-description ctx :tree-fingerprint behavior-id)]
      (is (= ["reads sheets"] (:capabilities assembled)))
      (is (= behavior-metadata (select-keys assembled [:scope :parent-behavior :composes-into]))
          "the assembly carries the metadata forward")
      (is (= (logic/learning-target-uri :tree-fingerprint parent-behavior)
             (some (fn [[_ p t]] (when (= p broader) t))
                   (:links (snapshot ctx))))))))

(deftest a-later-metadata-decision-adds-to-what-was-set
  (with-ctx [ctx]
    (command! ctx :living-description/set-target-metadata
              {:granularity :tree-fingerprint :target-identifier behavior-id :metadata {:scope :behavioral-subtree}})
    (command! ctx :living-description/set-target-metadata
              {:granularity :tree-fingerprint :target-identifier behavior-id :metadata {:domain-label "marathon"}})
    (is (= {:scope :behavioral-subtree :domain-label "marathon"}
           (ontology/get-description ctx :tree-fingerprint behavior-id)))))

(deftest only-graph-metadata-keys-are-accepted
  (with-ctx [ctx]
    (let [result (cp/process-command
                  (assoc ctx :command {:command/name :living-description/set-target-metadata
                                       :command/id (random-uuid) :command/timestamp (time/now)
                                       :granularity :tree-fingerprint :target-identifier fingerprint
                                       :metadata {:summary "a body field is not metadata"}}))]
      (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result))))))

;; --- The name of a target is the label of its concept ---

(defn- label-in-library [ctx granularity target]
  (:label (lib/get-concept-by-uri ctx lid (logic/learning-target-uri granularity target))))

(deftest a-targets-name-is-the-label-of-its-concept
  (with-ctx [ctx]
    (command! ctx :living-description/set-target-metadata
              {:granularity :tree-fingerprint :target-identifier behavior-id :name "reads a spreadsheet"
               :metadata behavior-metadata})
    (is (= "reads a spreadsheet" (label-in-library ctx :tree-fingerprint behavior-id))
        "the library's own concept label, not an attribute that imitates it")
    (is (= "reads a spreadsheet" (ontology/learning-target-label ctx :tree-fingerprint behavior-id)))
    (is (not (contains? (:attributes (lib/get-concept-by-uri ctx lid (logic/learning-target-uri :tree-fingerprint behavior-id)))
                        :name)))))

(deftest a-target-with-no-name-is-labelled-by-its-identifier
  (with-ctx [ctx]
    (by-metadata! ctx)
    (is (= (str behavior-id) (ontology/learning-target-label ctx :tree-fingerprint behavior-id)))
    (is (nil? (ontology/learning-target-label ctx :tree-fingerprint (random-uuid)))
        "a target the learning ontology does not hold has no label")))

(deftest a-name-renames-a-target-that-already-has-a-body-and-claims-keep-it
  (with-ctx [ctx]
    (let [result (ontology/record-seed! ctx :tree-fingerprint {:target-id fingerprint :body (body tree-metadata)})]
      (is (not (:cognitect.anomalies/category result)) (pr-str result)))
    (command! ctx :living-description/set-target-metadata
              {:granularity :tree-fingerprint :target-identifier fingerprint :name "first name"})
    (command! ctx :living-description/set-target-metadata
              {:granularity :tree-fingerprint :target-identifier fingerprint :name "second name"})
    (command! ctx :living-description/record-claim-deltas
              {:granularity :tree-fingerprint :target-identifier fingerprint :evidence-event-count 0 :claim-set-version 0
               :deltas [{:operation :add :kind :capability :content "c" :episodes []
                         :from-legacy-corpus false :evidence-basis :classification-signature}]})
    (is (= "second name" (ontology/learning-target-label ctx :tree-fingerprint fingerprint)))
    (is (= tree-metadata (select-keys (ontology/get-description ctx :tree-fingerprint fingerprint)
                                      [:parent-tree-id :behavioral-subtree-ids])))))

(deftest names-replay-and-replaying-again-writes-nothing
  (let [[live log] (with-ctx [ctx]
                     (command! ctx :living-description/set-target-metadata
                               {:granularity :tree-fingerprint :target-identifier behavior-id :name "first"})
                     (command! ctx :living-description/set-target-metadata
                               {:granularity :tree-fingerprint :target-identifier behavior-id :name "second"
                                :metadata behavior-metadata})
                     (command! ctx :living-description/set-target-metadata
                               {:granularity :node-type :target-identifier :llm :name "the llm node"})
                     [(mapv #(ontology/learning-target-label ctx (first %) (second %))
                            [[:tree-fingerprint behavior-id] [:node-type :llm]])
                      (into [] (remove #(contains? lib/graph-event-types (:event/type %)))
                            (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)}))])]
    (is (= ["second" "the llm node"] live))
    (with-ctx [fresh]
      (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh log))))
      (is (= live (mapv #(ontology/learning-target-label fresh (first %) (second %))
                        [[:tree-fingerprint behavior-id] [:node-type :llm]])))
      (let [graph-events #(count (into [] (es/read (:event-store fresh) {:tenant-id (:tenant-id fresh)
                                                                          :types lib/graph-event-types})))
            before (graph-events)]
        (ontology/learning-replay! fresh log)
        (is (= before (graph-events)) "a second replay appends nothing")))))

(deftest a-decision-that-states-nothing-is-refused
  (with-ctx [ctx]
    (let [result (cp/process-command
                  (assoc ctx :command {:command/name :living-description/set-target-metadata
                                       :command/id (random-uuid) :command/timestamp (time/now)
                                       :granularity :tree-fingerprint :target-identifier fingerprint :metadata {}}))]
      (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result))))))
