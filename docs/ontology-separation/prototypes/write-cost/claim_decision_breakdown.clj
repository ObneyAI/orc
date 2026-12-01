(require 'clojure.test)
(require 'ai.obney.orc.ontology.learning-live-path-test)
(require '[ai.obney.grain.event-store-v3.interface :as es])
(def T 'ai.obney.orc.ontology.learning-live-path-test)
(def fresh-ctx @(ns-resolve T 'fresh-ctx))
(def stop-ctx @(ns-resolve T 'stop-ctx))
(def record-deltas! @(ns-resolve T 'record-deltas!))

(def timed-vars
  ['ai.obney.orc.ontology.core.commands/recorded-claim-delta-count
   'ai.obney.orc.ontology.core.queries/evidence-verdict
   'ai.obney.orc.ontology.core.commands/learning-ontology!
   'ai.obney.orc.ontology.core.commands/target-events
   'ai.obney.orc.ontology.core.logic/decision-values
   'ai.obney.orc.ontology.core.logic/learning-operations
   'ai.obney.orc.ontology.core.read-models/read-representation
   'ai.obney.orc.ontology.core.read-models/read-target-state
   'ai.obney.ontology.interface/get-concept-by-uri
   'ai.obney.ontology.interface/get-relationships
   'ai.obney.ontology.interface/get-concepts
   'ai.obney.ontology.grain/prepare
   'ai.obney.grain.event-store-v3.interface/append
   'ai.obney.grain.event-store-v3.interface/read])

(def acc (atom {}))
(defn wrap [sym]
  (let [v (resolve sym) f @v]
    [v (fn [& args]
         (let [t0 (System/nanoTime)]
           (try (apply f args)
                (finally (swap! acc update sym (fnil + 0) (- (System/nanoTime) t0))))))]))

(defn median [xs] (let [s (vec (sort xs))] (if (seq s) (nth s (quot (count s) 2)) 0)))
(defn ms [ns] (/ (Math/round (/ ns 1e4)) 100.0))

(let [ctx (fresh-ctx)
      target (random-uuid)
      n 160
      rows (atom [])]
  (try
    (dotimes [i n]
      (reset! acc {})
      (let [wrapped (mapv wrap timed-vars)
            t0 (System/nanoTime)
            result (with-redefs-fn (into {} wrapped)
                     #(record-deltas! ctx target [{:operation :add :kind :strength :content (str "claim " i)
                                                   :episodes [] :from-legacy-corpus false
                                                   :evidence-basis :classification-signature}]))
            total (- (System/nanoTime) t0)]
        (when (:cognitect.anomalies/category result) (println "ANOMALY at" i result))
        (swap! rows conj (assoc @acc :total total))))
    (doseq [[label lo hi] [["claims 1-80" 0 80] ["claims 81-160" 80 160]]]
      (let [rs (subvec @rows lo hi)]
        (println "==" label "median ms per decision (inclusive; nested calls overlap)")
        (println "  TOTAL" (ms (median (map :total rs))))
        (doseq [s timed-vars]
          (println " " (name s) (ms (median (map #(get % s 0) rs)))))))
    (finally (stop-ctx ctx))))
(shutdown-agents)
(System/exit 0)
