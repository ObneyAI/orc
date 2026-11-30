(ns ai.obney.orc.ontology.e7-builder-landing-test
  "E7: the evolutionary builder's real landed graph lands through the ontology library's
   public API. The fixture is graph B from the central evolver (701 concepts and 992
   relationships from three sources), landed as the builder lands a source pass:
   - the model-authored predicates and the entity-type classes are registered in the same
     prepared batch as the import;
   - the builder's own host event joins the batch's events in one append, under the batch's
     guard, so a pass whose guard is stale lands nothing;
   - concept and relationship identifiers are chosen by the caller from each URI and edge,
     so landing is deterministic;
   - each edge's confidence class is relationship metadata.
   Re-landing keeps what is stored and reports what differed. The landed graph exports
   losslessly: importing the export into a fresh ontology with the same header reproduces it,
   and a second export is identical."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.schema-util.interface :refer [defschemas]]
            [ai.obney.ontology.grain :as lib-grain]
            [ai.obney.ontology.interface :as lib]))

(defschemas e7-events
  {:e7/source-pass-reconciled [:map [:ontology-id :uuid] [:concept-count :int] [:relationship-count :int]]})

(def ^:private graph-b (delay (edn/read-string (slurp (io/resource "e7/eb12-landed-graph.edn")))))

(def ^:private ontology-id "e7-graph-b")

(defn- context []
  {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil}) :tenant-id (random-uuid)})

(defn- name-uuid [s] (java.util.UUID/nameUUIDFromBytes (.getBytes ^String s "UTF-8")))
(defn- entity-type [uri] (first (str/split uri #"/")))
(defn- relationship-id [{:keys [source-uri predicate target-uri]}]
  (name-uuid (str "e7-relationship:" source-uri "|" predicate "|" target-uri)))

(defn- concept-entry
  "A landed concept as an import entry. The builder holds :broader as a set; the library takes
   parents as a vector, here sorted so the entry is deterministic."
  [concept]
  (-> (select-keys concept [:uri :label :description :scope :indicators :attributes])
      (assoc :broader (vec (sort (:broader concept)))
             :entity-type (entity-type (:uri concept))
             :concept-id (name-uuid (str "e7-concept:" (:uri concept))))))

(defn- relationship-entry [relationship]
  {:source-uri (:source-uri relationship) :target-uri (:target-uri relationship)
   :predicate (:predicate relationship) :relationship-id (relationship-id relationship)
   :metadata {:confidence-class (:confidence-class relationship)}})

(defn- import-operation [graph contribution-id on-existing]
  [:import-contribution {:ontology-id ontology-id :contribution-id contribution-id
                         :source {:source-id (name-uuid "e7-source:graph-b") :content-hash "eb12"}
                         :concepts (mapv concept-entry (:concepts graph))
                         :relationships (mapv relationship-entry (:relationships graph))
                         :on-existing on-existing}])

(defn- first-pass
  "The operations of the first source pass: the graph, its predicates and classes, and the import."
  [graph]
  (vec (concat [[:create-ontology {:ontology-id ontology-id :name "Graph B" :request-id (name-uuid "e7-ontology")}]]
               (for [p (sort (distinct (map :predicate (:relationships graph))))]
                 [:register-predicate {:ontology-id ontology-id :predicate p :policy {}}])
               (for [c (sort (distinct (map (comp entity-type :uri) (:concepts graph))))]
                 [:declare-class {:ontology-id ontology-id :class c}])
               [(import-operation graph (name-uuid "e7-contribution:1") :replace)])))

(defn- host-event [graph]
  (es/->event {:type :e7/source-pass-reconciled :tags #{[:e7-run (name-uuid "e7-run")]}
               :body {:ontology-id (name-uuid ontology-id) :concept-count (count (:concepts graph))
                      :relationship-count (count (:relationships graph))}}))

(defn- land!
  "Prepare the operations and append their events with the host event, under the prepared guard.
   Returns {:prepared :append}, or the prepare anomaly."
  [ctx operations graph]
  (let [prepared (lib-grain/prepare ctx operations)]
    (if (:cognitect.anomalies/category prepared)
      prepared
      {:prepared prepared
       :append (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                              :events (conj (vec (:command-result/events prepared)) (host-event graph))
                                              :cas (:command-result/cas prepared)})})))

(defn- host-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types #{:e7/source-pass-reconciled}})))

(defn- concept-ids [ctx] (into {} (map (juxt :uri :concept-id)) (lib/get-concepts ctx {:ontology-id ontology-id})))
(defn- relationships [ctx] (lib/get-relationships ctx ontology-id))
(defn- import-result [{:keys [prepared]}] (last (get-in prepared [:command-result/data :results])))

(deftest the-builders-graph-lands-in-one-append-with-its-host-event
  (let [graph @graph-b
        ctx (context)
        landed (land! ctx (first-pass graph) graph)]
    (is (nil? (:cognitect.anomalies/category (:append landed))) "the append committed")
    (is (= 701 (count (concept-ids ctx))))
    (is (= 992 (count (relationships ctx))))
    (is (= 1 (count (host-events ctx))) "the host event committed with the graph")
    (is (every? (fn [[uri id]] (= id (name-uuid (str "e7-concept:" uri)))) (concept-ids ctx))
        "every concept holds the identifier the caller chose")
    (is (= (set (map relationship-id (:relationships graph))) (set (map :relationship-id (relationships ctx))))
        "every relationship holds the identifier the caller chose")
    (is (= (frequencies (map :confidence-class (:relationships graph)))
           (frequencies (map (comp :confidence-class :metadata) (relationships ctx))))
        "each edge's confidence class is its metadata")
    (is (= "educationalinstitution" (:entity-type (lib/get-concept-by-uri ctx ontology-id "educationalinstitution/107992"))))
    (is (= #{"educationalinstitution/107992"}
           (into #{} (comp (filter #(= "107992" (get-in % [:attributes :UNITID]))) (map :uri))
                 (lib/get-concepts ctx {:ontology-id ontology-id :class "educationalinstitution"})))
        "the source's attributes survive, and a class read finds the instance")))

(deftest a-source-pass-whose-guard-is-stale-lands-nothing
  (let [graph @graph-b
        ctx (context)
        _ (land! ctx (first-pass graph) graph)
        relabelled (update graph :concepts (fn [cs] (mapv #(if (= "cipcode/01.0904" (:uri %)) (assoc % :label "CIP 01.0904") %) cs)))
        prepared (lib-grain/prepare ctx [(import-operation relabelled (name-uuid "e7-contribution:2") :replace)])
        concurrent (lib/update-concept! ctx ontology-id (name-uuid "e7-concept:cipcode/01.0904")
                                        {:changes {:description "Changed by a concurrent writer."}})
        appended (try (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                     :events (conj (vec (:command-result/events prepared)) (host-event graph))
                                                     :cas (:command-result/cas prepared)})
                      (catch Exception e {:thrown (ex-message e)}))]
    (is (nil? (:cognitect.anomalies/category concurrent)) "the concurrent write committed")
    (is (or (:thrown appended) (:cognitect.anomalies/category appended)) "the stale pass was refused")
    (is (= 1 (count (host-events ctx))) "the refused pass's host event is not recorded")
    (is (= "01.0904" (:label (lib/get-concept-by-uri ctx ontology-id "cipcode/01.0904")))
        "and neither is its graph change")))

(deftest landing-the-same-graph-is-deterministic
  (let [graph @graph-b
        a (context)
        b (context)]
    (land! a (first-pass graph) graph)
    (land! b (first-pass graph) graph)
    (is (= (concept-ids a) (concept-ids b)))
    (is (= (set (map :relationship-id (relationships a))) (set (map :relationship-id (relationships b)))))
    (is (= (:checksum (lib/export-snapshot a ontology-id)) (:checksum (lib/export-snapshot b ontology-id)))
        "two tenants that land the same graph export the same snapshot")))

(deftest re-landing-keeps-what-is-stored-and-reports-what-differed
  (let [graph @graph-b
        ctx (context)
        _ (land! ctx (first-pass graph) graph)
        targets (set (map :uri (take 5 (filter #(str/starts-with? (:uri %) "educationalinstitution/") (:concepts graph)))))
        relabelled (update graph :concepts (fn [cs] (mapv #(if (targets (:uri %)) (update % :label str " (relabelled)") %) cs)))
        stored-labels (into {} (map (juxt :uri :label)) (filter (comp targets :uri) (:concepts graph)))
        kept (land! ctx [(import-operation relabelled (name-uuid "e7-contribution:keep") :keep)] relabelled)]
    (is (nil? (:cognitect.anomalies/category (:append kept))))
    (is (= stored-labels (into {} (map (fn [uri] [uri (:label (lib/get-concept-by-uri ctx ontology-id uri))])) targets))
        ":keep keeps every stored label")
    (is (= (set (for [uri targets] [uri :label])) (set (map (juxt :uri :field) (:conflicts (import-result kept)))))
        "the conflict report names each differing label, and nothing else")
    (is (= 2 (count (host-events ctx))))
    (let [failed (lib-grain/prepare ctx [(import-operation relabelled (name-uuid "e7-contribution:fail") :fail)])]
      (is (= :cognitect.anomalies/conflict (:cognitect.anomalies/category failed)) ":fail refuses the pass")
      (is (= targets (set (map :uri (:conflicts failed)))) "and names every conflicting concept"))
    (let [unchanged (land! ctx [(import-operation graph (name-uuid "e7-contribution:same") :keep)] graph)]
      (is (= [] (:conflicts (import-result unchanged))) "the same graph again differs in nothing"))))

(deftest relationship-metadata-and-retraction-keep-identifiers
  (let [graph @graph-b
        ctx (context)
        _ (land! ctx (first-pass graph) graph)
        [r1 r2] (:relationships graph)
        id1 (relationship-id r1)
        id2 (relationship-id r2)]
    (is (nil? (:cognitect.anomalies/category (lib/update-relationship! ctx ontology-id id1 {:metadata {:confidence-class :verified}}))))
    (is (= {:confidence-class :verified} (:metadata (first (filter #(= id1 (:relationship-id %)) (relationships ctx))))))
    (is (nil? (:cognitect.anomalies/category (lib/retract-relationship! ctx ontology-id id2 {}))))
    (is (= 991 (count (relationships ctx))))
    (is (= :cognitect.anomalies/conflict
           (:cognitect.anomalies/category (lib-grain/prepare ctx [(import-operation graph (name-uuid "e7-contribution:again") :keep)])))
        "a retracted identifier is never reused, so re-landing the edge under it conflicts")))

(deftest the-landed-graph-returns-from-an-export-unchanged
  (let [graph @graph-b
        a (context)
        _ (land! a (first-pass graph) graph)
        snapshot (lib/export-snapshot a ontology-id)
        b (context)]
    (is (string? (:ttl-output snapshot)) "every value the builder landed can be written exactly")
    (lib/create-ontology! b {:ontology-id ontology-id :name "Graph B"})
    (let [imported (lib/import-rdf! b ontology-id {:content (:ttl-output snapshot) :contribution-id (name-uuid "e7-reimport")
                                                    :source {:source-id (name-uuid "e7-source:export") :content-hash "export"}})
          concepts (fn [ctx] (into {} (map (juxt :uri #(dissoc % :created-at :updated-at :provenance :source-id :ontology-id)))
                                   (lib/get-concepts ctx {:ontology-id ontology-id})))
          stored (fn [ctx] (set (map #(select-keys % [:relationship-id :source-uri :predicate :target-uri :metadata])
                                     (relationships ctx))))
          schema (fn [ctx] (select-keys (lib/get-ontology ctx ontology-id) [:classes :predicate-policies]))]
      (is (not (:cognitect.anomalies/category imported)) (pr-str imported))
      (is (= (count (:concepts graph)) (count (concepts b))))
      (is (= (concepts a) (concepts b)) "every concept returns with its identifier, entity type and attributes")
      (is (= (stored a) (stored b)) "every relationship returns with its identifier and confidence class")
      (is (= (schema a) (schema b)) "the model-authored predicates and the entity-type classes return")
      (is (= (:ttl-output snapshot) (:ttl-output (lib/export-snapshot b ontology-id))) "a second export is identical"))))
