;; For each emitted-tree completion in step r3: the first tree-class claim decision after it,
;; and the tree-class description reads around it (ms relative to the completion).
(require '[clojure.edn :as edn])
(doseq [f *command-line-args*]
  (let [o (edn/read-string {:default (fn [_ v] v)} (slurp f))
        apps (filter #(= "r3-sourdough" (:step %)) (:append-times o))
        reads (filter #(= "r3-sourdough" (:step %)) (:desc-reads o))
        ms (fn [a b] (/ (Math/round (/ (- a b) 1e5)) 10.0))]
    (doseq [b (filter #(re-find #"rlm-tree" (str (:type %))) apps)]
      (let [claim (first (filter #(and (re-find #"claim" (str (:type %))) (> (:nanos %) (:nanos b))) apps))
            later-reads (filter #(> (:nanos %) (:nanos b)) reads)]
        (println f "claim +" (some-> claim :nanos (ms (:nanos b))) "ms; reads after the completion (ms, strengths):"
                 (vec (take 6 (map (fn [r] [(ms (:nanos r) (:nanos b)) (:read-strengths r)]) later-reads))))))))
