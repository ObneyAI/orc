(require '[clojure.edn :as edn])
(let [a (edn/read-string {:default (fn [_ v] v)} (slurp "t1/search-main.edn"))
      b (edn/read-string {:default (fn [_ v] v)} (slurp "t1/search-branch.edn"))
      row (fn [r] [(:rank r) (get-in r [:document-metadata :granularity]) (str (get-in r [:document-metadata :target-id])) (:score r)])]
  (doseq [[qa qb] (map vector a b)]
    (let [ra (mapv row (:result qa)) rb (mapv row (:result qb))
          ida (mapv #(subvec % 1 3) ra) idb (mapv #(subvec % 1 3) rb)]
      (println "query:" (subs (:query qa) 0 50))
      (println "  same documents?" (= (set ida) (set idb)) " same order?" (= ida idb)
               " same scores in order?" (= (map last ra) (map last rb)))
      (println "  first ranks main" (mapv first (take 6 ra)) "branch" (mapv first (take 6 rb)))
      (doseq [i (range (count ra)) :when (not= (nth ida i) (nth idb i nil))]
        (println "   pos" i "main" (nth ra i) "\n         branch" (nth rb i nil))))))
