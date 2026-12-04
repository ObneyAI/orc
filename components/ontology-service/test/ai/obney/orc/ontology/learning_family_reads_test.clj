(ns ai.obney.orc.ontology.learning-family-reads-test
  "A domain family is known by its kind in the learning ontology, and carries the domain label
   it was born with and its birth description. Every read that tells a family apart, finds a
   parent's families, lists the tenant's families or labels a class reads the learning
   ontology. Derived from DomainChildIdentityIsStable, DomainChildrenAreAlwaysConsidered and
   OneLearningOntologyPerTenant."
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

(defn- families-fixture!
  "Two families under one parent, one under another, and an ordinary tree class."
  [ctx]
  (let [parent (random-uuid) other-parent (random-uuid)
        marathon (random-uuid) sprint (random-uuid) essay (random-uuid) ordinary (random-uuid)]
    (seed! ctx :tree-class {:target-id ordinary :body (body "an ordinary tree class")})
    (mint! ctx parent marathon "marathon training plan" "Plans marathon training from a runner's history.")
    (Thread/sleep 5)
    (mint! ctx parent sprint "sprint interval plan")
    (Thread/sleep 5)
    (mint! ctx other-parent essay "persuasive essay outline" "Outlines a persuasive essay.")
    {:parent parent :other-parent other-parent :marathon marathon :sprint sprint :essay essay :ordinary ordinary}))

(deftest a-minted-family-carries-its-label-and-birth-description
  (with-ctx [ctx]
    (let [{:keys [marathon sprint parent]} (families-fixture! ctx)
          concept (lib/get-concept-by-uri ctx lid (logic/learning-target-uri :tree-class marathon))
          plain (lib/get-concept-by-uri ctx lid (logic/learning-target-uri :tree-class sprint))]
      (is (= learning/learning-domain-family-class (:entity-type concept)))
      (is (= "marathon training plan" (:label concept)))
      (is (= "Plans marathon training from a runner's history." (:description concept)))
      (is (= "sprint interval plan" (:label plain)))
      (is (= (str "Domain child of " parent) (:description plain))
          "without a birth description the family is described as the managed graph described it"))))

(defn- reads [ctx {:keys [parent other-parent marathon sprint essay ordinary]}]
  {:families (ontology/existing-domain-families ctx)
   :children (#'logic/default-domain-children-fn ctx parent)
   :child-labels (logic/existing-domain-child-labels ctx parent)
   :other-child-labels (logic/existing-domain-child-labels ctx other-parent)
   :label (#'logic/domain-label-for ctx marathon)
   :ordinary-label (#'logic/domain-label-for ctx ordinary)
   :family-parent (logic/default-domain-family-parent-fn ctx sprint)
   :ordinary-parent (logic/default-domain-family-parent-fn ctx ordinary)
   :newborn? (logic/default-newborn?-fn ctx essay)
   :ordinary-newborn? (logic/default-newborn?-fn ctx ordinary)})

(defn- expected [{:keys [parent other-parent marathon sprint essay]}]
  {:families [{:target-id essay :domain-label "persuasive essay outline" :parent-id other-parent}
              {:target-id sprint :domain-label "sprint interval plan" :parent-id parent}
              {:target-id marathon :domain-label "marathon training plan" :parent-id parent}]
   :children #{{:target-id marathon :domain-label "marathon training plan"}
               {:target-id sprint :domain-label "sprint interval plan"}}
   :child-labels ["marathon training plan" "sprint interval plan"]
   :other-child-labels ["persuasive essay outline"]
   :label "marathon training plan"
   :ordinary-label nil
   :family-parent {:parent-id parent :domain-label "sprint interval plan"}
   :ordinary-parent nil
   :newborn? true
   :ordinary-newborn? false})

(defn- comparable [r]
  (-> r
      (update :families (fn [fs] (mapv #(select-keys % [:target-id :domain-label :parent-id]) fs)))
      (update :children set)))

(deftest every-family-read-answers-from-the-live-path
  (with-ctx [ctx]
    (let [fixture (families-fixture! ctx)]
      (is (= (expected fixture) (comparable (reads ctx fixture)))))))

(deftest every-family-read-answers-from-the-learning-ontology-alone
  (testing "a store holding only ORC's records, replayed into the learning ontology and with no managed graph, answers the same"
    (let [[fixture events] (with-ctx [ctx] [(families-fixture! ctx) (tenant-events ctx)])]
      (with-ctx [fresh]
        (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh events))))
        (is (empty? (filter #(= "tree-class" (some-> (:uri %) (subs 0 (min 10 (count (:uri %))))))
                            (lib/get-concepts fresh {})))
            "the fresh store has no managed tree-class graph")
        (is (= (expected fixture) (comparable (reads fresh fixture))))))))

(deftest a-family-recorded-before-its-mint-takes-its-label-and-description-at-the-mint
  (with-ctx [ctx]
    (let [parent (random-uuid) family (random-uuid)]
      (command! ctx :living-description/record-claim-deltas
                {:granularity :tree-class :target-identifier family :evidence-event-count 0 :claim-set-version 0
                 :deltas [{:operation :add :kind :capability :content "plans a race block" :episodes []
                           :from-legacy-corpus false :evidence-basis :classification-signature}]})
      (mint! ctx parent family "race block plan" "Plans a block of race training.")
      (let [concept (lib/get-concept-by-uri ctx lid (logic/learning-target-uri :tree-class family))]
        (is (= learning/learning-domain-family-class (:entity-type concept)))
        (is (= "race block plan" (:label concept)))
        (is (= "Plans a block of race training." (:description concept)))))))

(deftest replay-restores-each-familys-label-and-description
  (let [[fixture live events] (with-ctx [ctx]
                                (let [f (families-fixture! ctx)]
                                  [f (into {} (for [k [:marathon :sprint :essay]]
                                                [k (select-keys (lib/get-concept-by-uri ctx lid (logic/learning-target-uri :tree-class (k f)))
                                                                [:label :description :entity-type])]))
                                   (tenant-events ctx)]))]
    (with-ctx [fresh]
      (is (not (:cognitect.anomalies/category (ontology/learning-replay! fresh events))))
      (is (= live (into {} (for [k [:marathon :sprint :essay]]
                             [k (select-keys (lib/get-concept-by-uri fresh lid (logic/learning-target-uri :tree-class (k fixture)))
                                             [:label :description :entity-type])])))))))

