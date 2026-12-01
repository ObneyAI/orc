;; Which learning behaviours fired, per step: counts of the learning event types.
(require '[clojure.edn :as edn] '[clojure.string :as str])
(let [o (edn/read-string {:default (fn [_ v] v)} (slurp (first *command-line-args*)))
      interesting #"consolidat|claim-deltas|description-updated|minted|occurrence|harvest|classified|deferred|domain-child|assessment-scored|score-emitted|shape-coherence|reflection|refused|excluded|skipped"]
  (doseq [s (:steps o)]
    (println (:label s) (:status s)
             (into (sorted-map) (frequencies (keep #(let [t (str (:event/type %))] (when (re-find interesting t) (subs t 1))) (:events s))))))
  (println "harvested mints:" (count (filter #(and (re-find #"behavioral-subtree-minted" (str (:event/type %))) (= :harvested (:provenance %))) (mapcat :events (:steps o)))))
  (println "consolidation outcomes:" (frequencies (map #(subs (str (:event/type %)) 1) (filter #(re-find #"consolidation-skipped|description-consolidation-failed|claim-deltas-refused" (str (:event/type %))) (mapcat :events (:steps o))))))
  (println "targets with descriptions:" (frequencies (map :granularity (filter :description (get-in o [:state :targets]))))))
