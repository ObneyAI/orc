(require '[clojure.edn :as edn] '[clojure.data :as data])
(let [r (edn/read-string (slurp (first *command-line-args*)))
      st (:state r)]
  (println "targets only on main:" (:targets-only-a st))
  (println "targets only on branch:" (:targets-only-b st))
  (doseq [[k fields] (:target-diffs st)]
    (println "== target" k)
    (doseq [[f {:keys [a b]}] fields]
      (let [[x y] (data/diff a b)]
        (println "  field" f) (println "    main-only:  " (subs (pr-str x) 0 (min 700 (count (pr-str x)))))
        (println "    branch-only:" (subs (pr-str y) 0 (min 700 (count (pr-str y)))))))))
