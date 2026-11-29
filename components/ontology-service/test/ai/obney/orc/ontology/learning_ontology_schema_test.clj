(ns ai.obney.orc.ontology.learning-ontology-schema-test
  "ORC's learning ontology: one per tenant, declared with its schema in one commit, and
   enforced by the ontology library for every writer. Derived from
   OneLearningOntologyPerTenant, LearningWritesStayInTheirOntology, BehaviorsAreEntities,
   DescriptionClaimsAreLinkedNodes and EvidenceBasisIsWriteOnce."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.ontology.grain :as grain]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.ontology.interface :as ontology]))

(defn- start [] {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
                 :tenant-id (random-uuid)})

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (start)] (try ~@body (finally (es/stop (:event-store ~sym))))))

(defn- category [result] (:cognitect.anomalies/category result))
(defn- ok? [result] (nil? (category result)))
(defn- commit! [ctx prepared]
  (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                 :events (vec (:command-result/events prepared))
                                 :cas (:command-result/cas prepared)}))
(defn- learn!
  "Prepare and commit one learning write, as ORC's learning commands will."
  [ctx operations]
  (let [prepared (grain/prepare ctx operations)]
    (if (category prepared) prepared (commit! ctx prepared))))
(defn- graph-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types lib/graph-event-types})))
(defn- learning-id [ctx] (:ontology-id (ontology/learning-ontology! ctx)))
(defn- target [granularity id]
  {:uri (ontology/learning-target-uri granularity id) :label (str id) :description (str "Target " id)
   :entity-type (ontology/learning-target-class granularity)})
(defn- claim [id basis]
  {:uri (str "claim:" id) :label id :description (str "Claim " id)
   :entity-type ontology/learning-claim-class :attributes {:evidence-basis basis}})
(defn- create-op [oid concept] [:create-concept (assoc concept :ontology-id oid)])
(defn- link-op [oid subject predicate object]
  [:create-relationship {:source-ontology-id oid :source-uri subject :target-ontology-id oid
                         :target-uri object :predicate predicate}])
(defn- relationship-id [ctx oid subject object]
  (:relationship-id (first (filter #(and (= subject (:source-uri %)) (= object (:target-uri %)))
                                   (lib/get-relationships ctx oid)))))

(deftest each-tenant-has-exactly-one-learning-ontology
  (with-ctx [ctx]
    (let [oid (learning-id ctx)
          events (count (graph-events ctx))]
      (is (uuid? oid))
      (is (= 1 (lib/get-revision ctx oid)) "the ontology and its schema are one commit")
      (is (= oid (learning-id ctx)) "declaring it again returns the same ontology")
      (is (= events (count (graph-events ctx))) "and changes nothing")
      (testing "racing first declarations in a new tenant create one ontology"
        (let [fresh (assoc ctx :tenant-id (random-uuid))
              ids (into #{} (map (comp :ontology-id deref)) (doall (repeatedly 4 #(future (ontology/learning-ontology! fresh)))))]
          (is (= 1 (count ids)))
          (is (= 1 (count (filter #(= (first ids) (:ontology-id %)) (lib/list-ontologies fresh)))))
          (is (= 1 (lib/get-revision fresh (first ids))))))
      (testing "each tenant has its own"
        (let [other (assoc ctx :tenant-id (random-uuid))]
          (is (nil? (lib/get-ontology other oid)) "another tenant does not see it")
          (is (some? (learning-id other))))))))

(deftest targets-are-distinguished-by-class-and-qualified-by-granularity
  (with-ctx [ctx]
    (let [oid (learning-id ctx)
          classes (:classes (lib/get-ontology ctx oid))]
      (doseq [granularity [:node-type :node-instance :tree-fingerprint :tree-class :behavioral-subtree]]
        (is (contains? classes (ontology/learning-target-class granularity)) (str granularity)))
      (is (contains? classes ontology/learning-claim-class))
      (is (= [(ontology/learning-target-class :tree-class)] (get-in classes [ontology/learning-domain-family-class :super-classes]))
          "a domain family is a tree class")
      (is (not= (ontology/learning-target-uri :tree-class "x") (ontology/learning-target-uri :tree-fingerprint "x")))
      (is (ok? (learn! ctx [(create-op oid (target :tree-class "x")) (create-op oid (target :tree-fingerprint "x"))]))
          "one identifier recorded at two granularities is two targets")
      (is (= 2 (count (filter #(= "x" (:label %)) (lib/get-concepts ctx {:ontology-id oid}))))))))

(deftest claims-link-to-exactly-one-target-by-their-kind
  (with-ctx [ctx]
    (let [oid (learning-id ctx)
          policies (:predicate-policies (lib/get-ontology ctx oid))
          t1 (ontology/learning-target-uri :tree-class "t1")
          t2 (ontology/learning-target-uri :tree-class "t2")]
      (doseq [kind [:capability :strength :weakness :guard :representative-use]]
        (is (= [ontology/description-claim-property] (get-in policies [(ontology/claim-property kind) :refines])) (str kind)))
      (is (ok? (learn! ctx [(create-op oid (target :tree-class "t1")) (create-op oid (target :tree-class "t2"))])))
      (is (ok? (learn! ctx [(create-op oid (claim "c1" :authored))
                            (link-op oid t1 (ontology/claim-property :strength) "claim:c1")]))
          "a claim arrives with its target relationship")
      (is (some? (category (learn! ctx [(create-op oid (claim "c2" :authored))]))) "a claim without a target")
      (is (some? (category (learn! ctx [(link-op oid t2 (ontology/claim-property :guard) "claim:c1")])))
          "a second target, through any kind")
      (is (some? (category (learn! ctx [(create-op oid (claim "c3" :authored))
                                        (link-op oid "claim:c1" (ontology/claim-property :strength) "claim:c3")])))
          "a claim is not a description target")
      (testing "a change of kind replaces one relationship with the other in one commit"
        (is (ok? (learn! ctx [[:retract-relationship {:ontology-id oid :relationship-id (relationship-id ctx oid t1 "claim:c1")}]
                              (link-op oid t1 (ontology/claim-property :weakness) "claim:c1")])))
        (is (= (ontology/claim-property :weakness)
               (:predicate (first (filter #(= "claim:c1" (:target-uri %)) (lib/get-relationships ctx oid))))))))))

(deftest a-claims-evidence-basis-is-write-once
  (with-ctx [ctx]
    (let [oid (learning-id ctx)
          t1 (ontology/learning-target-uri :tree-class "t1")]
      (is (ok? (learn! ctx [(create-op oid (target :tree-class "t1")) (create-op oid (claim "c1" :judged-occurrences))
                            (link-op oid t1 (ontology/claim-property :capability) "claim:c1")])))
      (let [claim-id (:concept-id (lib/get-concept-by-uri ctx oid "claim:c1"))]
        (is (some? (category (lib/update-concept! ctx oid claim-id {:changes {:attributes {:evidence-basis :authored}}})))
            "any writer is held to it")
        (is (ok? (lib/update-concept! ctx oid claim-id {:changes {:attributes {:evidence-basis :judged-occurrences :support 3}}}))
            "other claim attributes may change")))))

(deftest behaviors-compose-into-tree-classes
  (with-ctx [ctx]
    (let [oid (learning-id ctx)
          uri ontology/learning-target-uri
          composes ontology/composes-into-property]
      (is (ok? (learn! ctx (mapv #(create-op oid %) [(target :behavioral-subtree "b1") (target :behavioral-subtree "b2")
                                                     (target :tree-class "t1") (target :tree-class "t2")]))))
      (is (ok? (learn! ctx [(link-op oid (uri :behavioral-subtree "b1") composes (uri :tree-class "t1"))
                            (link-op oid (uri :behavioral-subtree "b1") composes (uri :tree-class "t2"))
                            (link-op oid (uri :behavioral-subtree "b2") composes (uri :tree-class "t1"))]))
          "a behavior composes into many tree classes and a tree class is composed by many behaviors")
      (is (some? (category (learn! ctx [(link-op oid (uri :tree-class "t1") composes (uri :behavioral-subtree "b1"))])))
          "only a behavior composes into a tree class")
      (is (some #(and (= (uri :tree-class "t1") (:source-uri %)) (= (uri :behavioral-subtree "b1") (:target-uri %))
                      (= ontology/composed-of-property (:predicate %)))
                (lib/get-relationships ctx oid))
          "the inverse reads from the tree class")
      (is (ok? (learn! ctx [(link-op oid (uri :tree-class "t1") "skos:broader" (uri :tree-class "t2"))]))
          "hierarchy is broader and narrower within the learning ontology"))))

(deftest a-learning-write-never-blocks-another-ontologys-write
  (with-ctx [ctx]
    (let [oid (learning-id ctx)
          other (:ontology-id (lib/create-ontology! ctx {:name "Custom"}))
          learning-write (grain/prepare ctx [(create-op oid (target :tree-class "t9"))])]
      (is (ok? (lib/create-concept! ctx other {:uri "urn:x" :label "x" :description "x"})))
      (is (ok? (commit! ctx learning-write)) "a concurrent write to another ontology does not block a learning write")
      (let [other-write (grain/prepare ctx [[:create-concept {:ontology-id other :uri "urn:y" :label "y" :description "y"}]])]
        (is (ok? (learn! ctx [(create-op oid (target :tree-class "t10"))])))
        (is (ok? (commit! ctx other-write)) "nor does a learning write block one")))))

(deftest a-tree-is-an-instance-of-at-most-one-tree-class
  (with-ctx [ctx]
    (let [oid (learning-id ctx)
          uri ontology/learning-target-uri
          instance-of ontology/instance-of-property]
      (is (ok? (learn! ctx (mapv #(create-op oid %) [(target :tree-fingerprint "f1") (target :tree-fingerprint "f2")
                                                     (target :tree-class "t1") (target :tree-class "t2")]))))
      (is (ok? (learn! ctx [(link-op oid (uri :tree-fingerprint "f1") instance-of (uri :tree-class "t1"))])))
      (is (some? (category (learn! ctx [(link-op oid (uri :tree-fingerprint "f1") instance-of (uri :tree-class "t2"))])))
          "a second tree class")
      (is (some? (category (learn! ctx [(link-op oid (uri :tree-class "t1") instance-of (uri :tree-class "t2"))])))
          "only a tree is an instance of a tree class")
      (is (some? (lib/get-concept-by-uri ctx oid (uri :tree-fingerprint "f2"))) "a tree not yet classified is allowed"))))
