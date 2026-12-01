(require '[clojure.edn :as edn] '[clojure.data :as data])
(let [[f step n] *command-line-args*
      r (edn/read-string (slurp f))
      s (if (= step "setup") (:setup r) (:events (first (filter #(= step (:label %)) (:steps r)))))
      as (get-in s [:orc :only-a]) bs (get-in s [:orc :only-b])]
  (println "types only-a" (frequencies (map :event/type as)))
  (doseq [t (take (Integer/parseInt n) (distinct (map :event/type as)))]
    (let [a (first (filter #(= t (:event/type %)) as))
          b (first (sort-by #(count (str (first (data/diff a %)))) (filter #(= t (:event/type %)) bs)))
          [x y] (data/diff a b)]
      (println "==" t) (println "  a-only:" (subs (pr-str x) 0 (min 500 (count (pr-str x)))))
      (println "  b-only:" (subs (pr-str y) 0 (min 500 (count (pr-str y))))))))
