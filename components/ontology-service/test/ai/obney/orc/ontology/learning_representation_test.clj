(ns ai.obney.orc.ontology.learning-representation-test
  "The learning-ontology representation of a description target (slice 27a): today's
   fold value maps to concepts and relationships and back unchanged, and the
   difference between a stored representation and a fold value is the minimal set of
   library operations. Derived from LivingDescriptionIsDerived,
   DescriptionClaimsAreLinkedNodes and WholesaleTargetsKeepTheirBodies."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.ontology.grain :as grain]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.interface :as ontology]))

(defn- start []
  {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
   :tenant-id (random-uuid)})

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (start)] (try ~@body (finally (es/stop (:event-store ~sym))))))

(defn- category [result] (:cognitect.anomalies/category result))

(defn- graph-event-count [ctx]
  (count (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types lib/graph-event-types}))))

(defn- store!
  "Write a target's fold value as the difference from what the ontology holds, in one
   commit. Returns the operations it committed."
  [ctx granularity target-id value]
  (ontology/learning-ontology! ctx)
  (let [operations (logic/representation-operations
                    (read-models/read-representation ctx granularity target-id) granularity target-id value)]
    (when (seq operations)
      (let [prepared (grain/prepare ctx operations)
            result (if (category prepared)
                     prepared
                     (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                                    :events (vec (:command-result/events prepared))
                                                    :cas (:command-result/cas prepared)}))]
        (assert (nil? (category result)) (pr-str result))))
    operations))

(def live-claim
  {:claim-id "e1#0" :kind :strength :content "Handles retries" :context-guard nil
   :recommendation "use backoff" :support 3 :status :candidate
   :supporting-episodes ["ep1" nil "ep1"] :contradicting-episodes []
   :legacy-provenance false :evidence-basis nil
   :created-at "2026-11-27T18:44:45.779515-06:00" :updated-at "2026-11-27T18:45:00.000001-06:00"})

(def corroborated-claim
  (assoc live-claim :claim-id "e1#1" :kind :guard :content "Avoid empty input"
         :evidence-basis :campaign-verdict :verdict-corroborations 2))

(def retired-claim
  (assoc live-claim :claim-id "e0#0" :kind :weakness :content "Slow"
         :contradicting-episodes ["ep9"]))

(def claim-value
  {:current {:summary "s" :version 4 :capabilities [] :strengths [{:principle "Handles retries"}]
             :scope nil :consolidated-from-event-count 7}
   :claims [live-claim corroborated-claim]
   :retired-claims [{:claim retired-claim :reason :support-exhausted
                     :retired-at "2026-11-27T18:46:00.000000-06:00"}]
   :updated-at "2026-11-27T18:46:00.000000-06:00"})

(deftest a-fold-value-maps-to-a-representation-and-back-unchanged
  (testing "a claim-backed target with live claims, a retired claim, nil basis, duplicate and nil episodes"
    (let [representation (logic/description->representation :node-type "tool-a" claim-value)]
      (is (= claim-value (logic/representation->description representation)))
      (is (= "learning-target:node-type:tool-a" (get-in representation [:target :uri])))
      (is (= ["claim:e1#0" "claim:e1#1" "claim:e0#0"] (mapv :uri (:claims representation))))
      (is (not (contains? (get-in representation [:claims 0 :attributes]) :kind)))
      (is (not (contains? (get-in representation [:claims 0 :attributes]) :verdict-corroborations))
          "a claim never corroborated has no corroboration attribute")))
  (testing "a wholesale target keeps its body and has no claim fields"
    (let [value {:current {:summary "whole" :nested {:xs [1 nil 1]}}}]
      (is (= value (logic/representation->description
                    (logic/description->representation :tree-class "tc" value)))))))

(deftest a-target-written-to-the-ontology-reads-back-as-the-fold-value
  (with-ctx [ctx]
    (store! ctx :node-type "tool-a" claim-value)
    (is (= claim-value (ontology/learning-description ctx :node-type "tool-a")))
    (testing "a wholesale target reads back as its body alone"
      (let [value {:current {:summary "whole" :nested {:xs [1 nil 1]} :k nil}}]
        (store! ctx :tree-class "tc" value)
        (is (= value (ontology/learning-description ctx :tree-class "tc")))))
    (testing "an unknown target reads as nil"
      (is (nil? (ontology/learning-description ctx :node-type "nobody"))))))

(defn- claim-links
  "The relationships from a target to its claims: `[claim-uri predicate]` pairs."
  [ctx granularity target-id]
  (->> (lib/get-relationships ctx (:ontology-id (ontology/learning-ontology! ctx))
                              {:property ontology/description-claim-property
                               :concept (ontology/learning-target-uri granularity target-id)})
       (map (juxt :target-uri :predicate))
       set))

(deftest a-kind-change-replaces-the-relationship-in-one-batch
  (with-ctx [ctx]
    (store! ctx :node-type "tool-a" claim-value)
    (let [edited (-> claim-value
                     (assoc-in [:claims 0 :kind] :capability)
                     (assoc-in [:claims 0 :content] "Reworded"))
          before (lib/get-revision ctx (:ontology-id (ontology/learning-ontology! ctx)))
          operations (store! ctx :node-type "tool-a" edited)]
      (is (= [:update-concept :retract-relationship :create-relationship] (mapv first operations)))
      (is (= (inc before) (lib/get-revision ctx (:ontology-id (ontology/learning-ontology! ctx))))
          "the change is one commit")
      (is (= edited (ontology/learning-description ctx :node-type "tool-a")))
      (let [links (claim-links ctx :node-type "tool-a")]
        (is (contains? links ["claim:e1#0" (ontology/claim-property :capability)]))
        (is (not (contains? links ["claim:e1#0" (ontology/claim-property :strength)])))
        (is (= 3 (count links)) "each claim has exactly one relationship")))))

(deftest a-retirement-keeps-the-status-marks-the-claim-retired-and-keeps-its-order
  (with-ctx [ctx]
    (let [retiring (assoc live-claim :claim-id "e2#0" :kind :capability :content "Soon gone")
          before (assoc claim-value
                        :claims [live-claim corroborated-claim retiring]
                        :retired-claims [])
          after (assoc claim-value
                       :claims [live-claim corroborated-claim]
                       :retired-claims [{:claim (assoc retiring :contradicting-episodes ["ep7"] :updated-at "2026-11-28T00:00:00.000000+00:00")
                                         :reason :support-exhausted :retired-at "2026-11-28T00:00:00.000000+00:00"}])]
      (store! ctx :node-type "tool-a" before)
      (let [operations (store! ctx :node-type "tool-a" after)
            claim (lib/get-concept-by-uri ctx (:ontology-id (ontology/learning-ontology! ctx)) "claim:e2#0")]
        (is (= [:update-concept] (mapv first operations)) "retirement only changes the claim's attributes")
        (is (= :candidate (get-in claim [:attributes :status])) "the status at retirement is kept")
        (is (true? (get-in claim [:attributes :retired?])))
        (is (= 2 (get-in claim [:attributes :position])) "the claim keeps its creation position")
        (is (= after (ontology/learning-description ctx :node-type "tool-a")))))))

(deftest equal-values-have-no-difference
  (with-ctx [ctx]
    (is (seq (store! ctx :node-type "tool-a" claim-value)))
    (let [before (graph-event-count ctx)]
      (is (= [] (store! ctx :node-type "tool-a" claim-value)))
      (is (= before (graph-event-count ctx)) "writing an equal value appends nothing"))))

(deftest a-changed-evidence-basis-is-refused
  (with-ctx [ctx]
    (store! ctx :node-type "tool-a" claim-value)
    (is (thrown-with-msg? clojure.lang.ExceptionInfo #"write-once"
                          (store! ctx :node-type "tool-a" (assoc-in claim-value [:claims 0 :evidence-basis] :authored))))))
