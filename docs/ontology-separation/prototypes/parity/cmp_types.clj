(require '[clojure.edn :as edn])
(let [r (edn/read-string (slurp (first *command-line-args*)))]
  (println "setup only-a types" (frequencies (map :event/type (get-in r [:setup :orc :only-a]))))
  (println "setup only-b types" (frequencies (map :event/type (get-in r [:setup :orc :only-b]))))
  (println "setup library count diffs" (get-in r [:setup :library-type-counts]))
  (doseq [s (:steps r)]
    (println (:label s) "only-a types" (frequencies (map :event/type (get-in s [:events :orc :only-a]))))
    (println (:label s) "only-b types" (frequencies (map :event/type (get-in s [:events :orc :only-b]))))))
