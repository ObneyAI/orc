(require '[clojure.edn :as edn] '[clojure.string :as str])
(defn ts [e] (some->> (:event/timestamp e) str (re-find #"\d{4}-\d{2}-\d{2}T[0-9:.]+Z") java.time.Instant/parse .toEpochMilli))
(doseq [f *command-line-args*]
  (let [o (edn/read-string {:default (fn [_ v] v)} (slurp f))
        s (first (filter #(= "r5-5k" (:label %)) (:steps o)))
        evs (sort-by ts (:events s))
        t0 (some #(when (re-find #"rlm-tree-execution-completed" (str (:event/type %))) (ts %)) evs)]
    (println "==" (str/replace f #".*/runs/" ""))
    (doseq [e evs :when (re-find #"rlm-tree-execution-completed|claim-deltas-recorded|occurrence-recorded|node-execution-completed" (str (:event/type e)))
            :when (or (not (re-find #"node-execution-completed" (str (:event/type e)))) (= :repl-researcher (:node-type e)))]
      (println "  +" (- (ts e) t0) "ms" (name (:event/type e))
               (some->> (:deltas e) (map (juxt :op :kind :evidence-basis)) vec)))))
