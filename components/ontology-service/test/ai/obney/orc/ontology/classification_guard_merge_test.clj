(ns ai.obney.orc.ontology.classification-guard-merge-test
  "A classification commit's guards are merged by the ontology library's helper, reached
   through the :ontology :merge-guards capability, and ORC keeps no composer of its own. The
   merged guard decides exactly as ORC's former composer did. Derived from
   DecisionAndKnowledgeCommitTogether."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.integrations.interface :as integrations]
            [ai.obney.orc.ontology.interface]))

(defn- view
  "Grain's view of a guard over events: its types, all of its tags, after its read position."
  [events {:keys [types tags after as-of reverse? limit]}]
  (let [matches (filter (fn [event]
                          (and (or (nil? types) (contains? types (:event/type event)))
                               (or (nil? tags) (every? (:event/tags event) tags))
                               (or (nil? after) (pos? (compare (:event/id event) after)))
                               (or (nil? as-of) (not (pos? (compare (:event/id event) as-of))))))
                        events)]
    (cond->> matches reverse? reverse limit (take limit))))

(defn- former-composer
  "ORC's composer as it stood before the library's helper replaced it: the oracle."
  [guards]
  (let [guards (vec guards)
        selected-types (when (every? :types guards) (into #{} (mapcat :types) guards))]
    (cond-> {:predicate-fn (fn [existing]
                             (let [events (into [] existing)]
                               (every? (fn [{:keys [predicate-fn] :as guard}] (predicate-fn (view events guard))) guards)))}
      selected-types (assoc :types selected-types))))

(defn- accepts? [guard events] (boolean ((:predicate-fn guard) (view events guard))))

(def ^:private event-types [:a/one :a/two :b/three :b/four])
(def ^:private tag-pool [[:tick 1] [:tick 2] [:target 7] [:target 8]])

(defn- random-events [rng n]
  (vec (for [i (range n)]
         {:event/id (java.util.UUID. 0x0190000000007000 (unchecked-add Long/MIN_VALUE i))
          :event/type (nth event-types (.nextInt rng (count event-types)))
          :event/tags (set (filter (fn [_] (.nextBoolean rng)) tag-pool))})))

(defn- random-guard [rng events]
  (let [predicates [(fn [es] (empty? (into [] es)))
                    (fn [es] (<= (count (into [] es)) 2))
                    (fn [es] (not-any? #(= :a/two (:event/type %)) es))]]
    (cond-> {:predicate-fn (nth predicates (.nextInt rng (count predicates)))}
      (.nextBoolean rng) (assoc :types (set (filter (fn [_] (.nextBoolean rng)) event-types)))
      (.nextBoolean rng) (assoc :tags (cond-> #{(nth tag-pool (.nextInt rng (count tag-pool)))}
                                          (.nextBoolean rng) (conj (nth tag-pool (.nextInt rng (count tag-pool))))))
      (and (seq events) (.nextBoolean rng)) (assoc :after (:event/id (nth events (.nextInt rng (count events))))))))

(deftest the-library-merge-decides-as-the-former-composer-did
  (let [merge-guards (integrations/capability :ontology :merge-guards)
        rng (java.util.Random. 29)]
    (is (ifn? merge-guards) "the ontology provider offers the merge helper as a capability")
    (dotimes [_ 500]
      (let [events (random-events rng (.nextInt rng 12))
            guards (vec (repeatedly (inc (.nextInt rng 3)) #(random-guard rng events)))
            merged (apply merge-guards guards)]
        (is (not (:cognitect.anomalies/category merged)) (pr-str (map #(dissoc % :predicate-fn) guards)))
        (is (= (accepts? (former-composer guards) events) (accepts? merged events))
            (pr-str {:guards (map #(dissoc % :predicate-fn) guards) :events events}))))))

(deftest orc-keeps-no-guard-composer-of-its-own
  (is (nil? (resolve 'ai.obney.orc.orc-service.core.logic/compose-researcher-classification-cas)))
  (is (nil? (resolve 'ai.obney.orc.orc-service.core.logic/cas-filter-events))))
