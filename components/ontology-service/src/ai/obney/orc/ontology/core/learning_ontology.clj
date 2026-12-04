(ns ai.obney.orc.ontology.core.learning-ontology
  "ORC's learning ontology: one per tenant, holding every description target, every
   description claim and their relationships. The schema is plain data; declaring it
   creates the ontology and its whole schema in one append (see the logic namespace).")

(def learning-ontology-id
  "The ontology identifier of the learning ontology, the same name-based UUID in every
   tenant. The library scopes ontology identifiers to a tenant."
  (java.util.UUID/nameUUIDFromBytes (.getBytes "orc:learning-ontology" "UTF-8")))

(def learning-target-classes
  "The class of each description target, by granularity."
  {:node-type "learning:NodeType"
   :node-instance "learning:NodeInstance"
   :tree-fingerprint "learning:TreeFingerprint"
   :tree-class "learning:TreeClass"
   :behavioral-subtree "learning:BehavioralSubtree"
   :workflow "learning:Workflow"})

(def learning-claim-class
  "The class of a description claim."
  "learning:DescriptionClaim")

(def learning-domain-family-class
  "The class of a domain family, a kind of tree class."
  "learning:DomainFamily")

(def description-claim-property
  "The general relationship from a description target to one of its claims."
  "learning:hasDescriptionClaim")

(def claim-properties
  "The relationship for each claim kind, each a refinement of the general one."
  {:capability "learning:hasCapability"
   :strength "learning:hasStrength"
   :weakness "learning:hasWeakness"
   :guard "learning:hasGuard"
   :representative-use "learning:hasRepresentativeUse"})

(def composes-into-property
  "The relationship from a behavior to a shape it composes into: a tree class or an observed tree."
  "learning:composesInto")

(def composed-of-property
  "The relationship from a shape to a behavior that composes into it."
  "learning:composedOf")

(def instance-of-property
  "The relationship from a tree fingerprint to its tree class."
  "learning:instanceOf")

(def has-instance-property
  "The relationship from a tree class to a tree fingerprint that is an instance of it: the
   inverse of `learning:instanceOf`, so a step down it weighs as a step down a hierarchy."
  "learning:hasInstance")

(def target-class
  "The class of every description target."
  "learning:DescriptionTarget")

(def shape-class
  "The class of the targets a behavior composes into: tree classes and observed trees."
  "learning:Shape")

(def description-search-classes
  "The classes the description index covers: the description targets that are
   description-search documents. The index covers the instances of each class and of
   its subclasses, so a behavior (a tree fingerprint) and a domain family (a tree
   class) are covered through theirs. A workflow's tree summary is a description-search
   document of its own kind, `workflow-class`, so a search that names no kind finds it
   and a search that names other kinds does not. A class declared under `target-class`
   is not covered until it is named here."
  [(:tree-class learning-target-classes)
   (:node-type learning-target-classes)
   (:tree-fingerprint learning-target-classes)
   (:node-instance learning-target-classes)
   (:workflow learning-target-classes)])

(def workflow-class
  "The class of a workflow's tree summary."
  (:workflow learning-target-classes))

(def workflow-class-operation
  "The schema operation that declares the workflow class, `[operation request]` without
   its ontology identifier. A tenant whose learning ontology was created before the class
   existed gains it with this operation, committed with the first write that needs it."
  [:declare-class {:class workflow-class :super-classes [target-class] :uri-stable? true}])

(def schema-operations
  "The schema as ordered library operations, each `[operation request]` without its
   ontology identifier. Predicates follow the classes they name, and the exactly-once
   restriction on a claim follows the property it counts."
  [[:declare-class {:class target-class}]
   [:declare-class {:class shape-class :super-classes [target-class]}]
   [:declare-class {:class (:tree-class learning-target-classes) :super-classes [shape-class] :uri-stable? true}]
   [:declare-class {:class (:node-type learning-target-classes) :super-classes [target-class] :uri-stable? true}]
   [:declare-class {:class (:tree-fingerprint learning-target-classes) :super-classes [shape-class] :uri-stable? true}]
   [:declare-class {:class (:behavioral-subtree learning-target-classes)
                    :super-classes [(:tree-fingerprint learning-target-classes)]
                    :uri-stable? true}]
   [:declare-class {:class (:node-instance learning-target-classes) :super-classes [target-class] :uri-stable? true}]
   workflow-class-operation
   [:declare-class {:class learning-domain-family-class :super-classes [(:tree-class learning-target-classes)]}]
   [:declare-class {:class learning-claim-class :disjoint-with [target-class]
                    :write-once [[:attributes :evidence-basis]]}]
   [:register-predicate {:predicate description-claim-property
                         :policy {:domain target-class :range learning-claim-class}}]
   [:register-predicate {:predicate (:capability claim-properties) :policy {:refines [description-claim-property]}}]
   [:register-predicate {:predicate (:strength claim-properties) :policy {:refines [description-claim-property]}}]
   [:register-predicate {:predicate (:weakness claim-properties) :policy {:refines [description-claim-property]}}]
   [:register-predicate {:predicate (:guard claim-properties) :policy {:refines [description-claim-property]}}]
   [:register-predicate {:predicate (:representative-use claim-properties) :policy {:refines [description-claim-property]}}]
   [:register-predicate {:predicate composes-into-property
                         :policy {:domain (:behavioral-subtree learning-target-classes)
                                  :range shape-class
                                  :inverse composed-of-property}}]
   [:register-predicate {:predicate composed-of-property
                         :policy {:domain shape-class
                                  :range (:behavioral-subtree learning-target-classes)
                                  :inverse composes-into-property}}]
   [:register-predicate {:predicate instance-of-property
                         :policy {:domain (:tree-fingerprint learning-target-classes)
                                  :range (:tree-class learning-target-classes)
                                  :functional? true
                                  :inverse has-instance-property}}]
   [:register-predicate {:predicate has-instance-property
                         :policy {:domain (:tree-class learning-target-classes)
                                  :range (:tree-fingerprint learning-target-classes)
                                  :inverse instance-of-property}}]
   [:update-class {:class learning-claim-class
                   :exactly-once [{:property description-claim-property :direction :incoming}]}]])

