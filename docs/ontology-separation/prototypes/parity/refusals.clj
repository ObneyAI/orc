(require '[clojure.edn :as edn])
(let [[f step] *command-line-args*
      o (edn/read-string {:default (fn [_ v] v)} (slurp f))]
  (doseq [s (:steps o)] (println (:label s) (:status s) (pr-str (:error s))))
  (println "refusal types per step:")
  (doseq [[st rs] (group-by :step (:refusals o))]
    (println " " st (frequencies (map :types rs))))
  (println "--- refusals in" step "that are not trace/tick bookkeeping:")
  (doseq [r (:refusals o)
          :when (= step (:step r))
          :when (not (#{[:sheet/tree-tick-completed] [:sheet/execution-traced] [:sheet/execution-trace-refreshed]} (:types r)))]
    (println (pr-str (dissoc r :stack)))
    (doseq [fr (take 14 (:stack r))] (println "     " fr))))
