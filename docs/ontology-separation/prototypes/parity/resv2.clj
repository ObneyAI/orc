(require '[clojure.edn :as edn])
(let [o (edn/read-string {:default (fn [_ v] v)} (slurp (first *command-line-args*)))
      r (first (:reservation-refusals o)) res (:reservation r) evs (:events r)]
  (println "reservation node-start-id" (:node-start-id res) "iteration" (:iteration-index res) "epoch" (:ownership-epoch res))
  (println "starts of the node, in order:")
  (doseq [[i e] (map-indexed vector evs) :when (and (= :sheet/node-execution-started (first e)) (= (:node-id res) (nth e 2)))]
    (println "  #" i (last e) (if (= (:node-start-id res) (second (last e))) "<== the reservation's start" "")))
  (println "effect claims at the reservation's epoch:" (filterv #(and (= :rlm/researcher-effect-claimed (first %)) (some #{[:epoch (:ownership-epoch res)]} %)) evs))
  (println "position of each reservation event:" (keep-indexed #(when (= :sheet/provider-call-reserved (first %2)) %1) evs))
  (println "last 8 events:") (doseq [e (take-last 8 evs)] (println "  " e)))
