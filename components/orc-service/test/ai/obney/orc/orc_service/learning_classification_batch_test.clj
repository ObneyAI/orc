(ns ai.obney.orc.orc-service.learning-classification-batch-test
  "A checkpointed classification commit prepares all its learning-ontology writes once, so
   a domain-family mint and its birth claims land in one append under one merged guard: the
   family's target is created exactly once, as a domain family under its parent, with its
   birth claims, and the commit's guard holds the guard of every effect. Derived from
   DecisionAndKnowledgeCommitTogether, OneLearningOntologyPerTenant and
   LearningWritesStayInTheirOntology. Built on the fixtures of the RS-3 durable test."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.rs3-domain-child-durable-test :as rs3]
            [ai.obney.orc.orc-service.core.todo-processors :as tp]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as ontology-logic]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]))

(def ^:private create-context @#'rs3/create-context)
(def ^:private stop-context @#'rs3/stop-context)
(def ^:private node @#'rs3/node)
(def ^:private tree-class-candidate @#'rs3/tree-class-candidate)
(def ^:private stage-through-wedge! @#'rs3/stage-through-wedge!)
(def ^:private claim-frontier! @#'rs3/claim-frontier!)

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (create-context)] (try ~@body (finally (stop-context ~sym)))))

(defmacro ^:private with-candidate [candidate & body]
  `(with-redefs [ontology/search-descriptions (fn [_# _#] [~candidate])
                 ai.obney.orc.ontology.core.queries/get-consolidation-total* (fn [_# _# _#] 0)]
     ~@body))

(def ^:private lid learning/learning-ontology-id)
(def ^:private category :cognitect.anomalies/category)

(defn- commit-command [ctx node-map staged]
  {:command/name :sheet/commit-researcher-classification
   :command/id (random-uuid)
   :command/timestamp (time/now)
   :sheet-id (:sheet-id ctx)
   :tick-id (:tick-id ctx)
   :node-id (:id node-map)
   :ownership-epoch 1
   :effects (mapv :command staged)})

(defn- prepared-commit
  "The commit's result as its handler gives it, before anything is appended."
  [ctx node-map staged]
  ((:handler-fn (get (cp/global-command-registry) :sheet/commit-researcher-classification))
   (assoc ctx :command (commit-command ctx node-map staged))))

(defn- append! [ctx {:command-result/keys [events cas]}]
  (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events (vec events) :cas cas}))

(defn- staged-mint
  "A frontier claimed and a domain-child mint staged through the live wedge."
  [ctx]
  (let [parent (random-uuid)
        n (node)
        candidate (tree-class-candidate parent 0.95
                    :domain-coverage :partial :domain-label "Marathon Training Plan"
                    :domain-reasoning "Shares subject matter but not the output kind.")]
    (claim-frontier! ctx n)
    {:parent parent :node n
     :staged (with-candidate candidate (stage-through-wedge! ctx n))}))

(defn- family-uri [id] (ontology-logic/learning-target-uri :tree-class id))

(defn- family-id [staged]
  (some #(when (= :classification/mint-domain-child (get-in % [:command :command/name]))
           (get-in % [:command :child-tree-id]))
        staged))

(deftest a-mint-and-its-birth-claims-land-in-one-append-creating-the-family-once
  (with-ctx [ctx]
    (let [{:keys [parent node staged]} (staged-mint ctx)
          family (family-id staged)
          uri (family-uri family)
          result (prepared-commit ctx node staged)
          events (:command-result/events result)
          learning-created (filter #(and (= :ontology/concept-created (:event/type %)) (= lid (:ontology-id %))) events)]
      (is (not (get result category)) (pr-str (select-keys result [category :cognitect.anomalies/message])))
      (is (= [:domain-child-mint :convergence-capture :classification-outcome] (mapv :kind staged)))
      (testing "the family's target is created exactly once, as a domain family"
        (is (= [learning/learning-domain-family-class]
               (mapv :entity-type (filter #(= uri (:uri %)) learning-created)))))
      (testing "its birth claims and its link to its parent are in the same prepared append"
        (is (= 2 (count (filter #(= learning/learning-claim-class (:entity-type %)) learning-created))))
        (is (some #(and (= :ontology/relationship-created (:event/type %))
                        (= uri (:source-uri %)) (= "skos:broader" (:predicate %))
                        (= (family-uri parent) (:target-uri %)))
                  events)))
      (testing "the mint event, the claims' event and the outcome are in it too"
        (is (= #{:classification/domain-child-minted :living-description/claim-deltas-recorded
                 :classification/task-classified}
               (into #{} (comp (map :event/type)
                               (filter #{:classification/domain-child-minted :living-description/claim-deltas-recorded
                                         :classification/task-classified}))
                     events))))
      (testing "the one append is accepted and the stored graph holds the family once, under its parent, with its claims"
        (is (not (get (append! ctx result) category)))
        (let [concept (lib/get-concept-by-uri ctx lid uri)]
          (is (= learning/learning-domain-family-class (:entity-type concept))))
        (is (= #{["skos:broader" (family-uri parent)]}
               (into #{} (comp (filter #(= uri (:source-uri %)))
                               (filter #(= "skos:broader" (:predicate %)))
                               (map (juxt :predicate :target-uri)))
                     (lib/get-relationships ctx lid {:concept uri :direction :outgoing}))))
        (is (= #{:capability :representative-use} (set (map :kind (ontology/get-claims ctx :tree-class family)))))
        (is (= 1 (count (filter #(= uri (:uri %))
                                (lib/get-concepts ctx {:ontology-id lid})))))))))

(defn- fresh-commit
  "A staged mint, its commit prepared and not appended: [ctx-bits result]."
  [ctx]
  (let [{:keys [node staged parent]} (staged-mint ctx)]
    {:node node :staged staged :parent parent :family (family-id staged) :result (prepared-commit ctx node staged)}))

(deftest the-commits-merged-guard-holds-every-effects-guard
  (testing "without a concurrent decision the commit's append is accepted"
    (with-ctx [ctx]
      (let [{:keys [result]} (fresh-commit ctx)]
        (is (not (get result category)))
        (is (not (get (append! ctx result) category))))))

  (testing "a concurrent claim decision on the captured target, through the real command, refuses the append"
    (with-ctx [ctx]
      (let [{:keys [result family]} (fresh-commit ctx)
            concurrent (cp/process-command
                        (assoc ctx :command
                               {:command/name :living-description/record-claim-deltas
                                :command/id (random-uuid) :command/timestamp (time/now)
                                :granularity :tree-class :target-identifier family
                                :evidence-event-count 0 :claim-set-version 0
                                :deltas [{:operation :add :kind :capability :content "a concurrent claim"
                                          :episodes [] :from-legacy-corpus false
                                          :evidence-basis :classification-signature}]}))]
        (is (not (get concurrent category)) (pr-str concurrent))
        (is (= :cognitect.anomalies/conflict (get (append! ctx result) category))))))

  (testing "a claim event only the claim effect's guard sees refuses the append: the commit holds that guard"
    (with-ctx [ctx]
      (let [{:keys [result family]} (fresh-commit ctx)
            raw (es/append (:event-store ctx)
                         {:tenant-id (:tenant-id ctx)
                          :events [(es/->event
                                    {:type :living-description/claim-deltas-recorded
                                     :tags #{[:claim-target (ontology-logic/claim-target-uuid :tree-class family)]}
                                     :body {:granularity :tree-class :target-identifier family
                                            :deltas [] :evidence-event-count 0 :claim-set-version 0 :recorded-at "1970-01-01T00:00:01Z"}})]})]
        (is (not (get raw category)) (pr-str raw))
        (is (= :cognitect.anomalies/conflict (get (append! ctx result) category))))))

  (testing "a concurrent description of the captured target, which only the prepared learning guard sees, refuses the append"
    (with-ctx [ctx]
      (let [{:keys [result family]} (fresh-commit ctx)
            concurrent (cp/process-command
                        (assoc ctx :command
                               {:command/name :living-description/record-tree-class-description
                                :command/id (random-uuid) :command/timestamp (time/now)
                                :target-id family
                                :body {:capabilities ["a"] :strengths [] :weaknesses [] :representative-uses ["u"]
                                       :avoid-when ["g"] :summary "s" :version 1 :consolidated-from-event-count 0}}))]
        (is (not (get concurrent category)) (pr-str concurrent))
        (is (= :cognitect.anomalies/conflict (get (append! ctx result) category))))))

  (testing "a concurrent expiry of the classification, which the fence alone guards, refuses the append"
    (with-ctx [ctx]
      (let [{:keys [result node]} (fresh-commit ctx)
            expired (cp/process-command
                     (assoc ctx :command
                            {:command/name :sheet/expire-researcher-classification
                             :command/id (random-uuid) :command/timestamp (time/now)
                             :sheet-id (:sheet-id ctx) :tick-id (:tick-id ctx) :node-id (:id node)
                             :ownership-epoch 1 :expired-at "1970-01-01T00:00:03Z"}))]
        (is (not (get expired category)) (pr-str expired))
        (is (= :cognitect.anomalies/conflict (get (append! ctx result) category))))))

  (testing "a concurrent mint of the same family, which writes the family's target in the learning ontology, refuses the append"
    (with-ctx [ctx]
      (let [{:keys [result family parent]} (fresh-commit ctx)
            concurrent (cp/process-command
                        (assoc ctx :command
                               {:command/name :classification/mint-domain-child
                                :command/id (random-uuid) :command/timestamp (time/now)
                                :parent-tree-id parent :child-tree-id family
                                :domain-label "Marathon Training Plan"}))]
        (is (not (get concurrent category)) (pr-str concurrent))
        (is (some? (lib/get-concept-by-uri ctx lid (family-uri family)))
            "the concurrent mint wrote the family's target in the learning ontology")
        (is (= :cognitect.anomalies/conflict (get (append! ctx result) category)))))))
