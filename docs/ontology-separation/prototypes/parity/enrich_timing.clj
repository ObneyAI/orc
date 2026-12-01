;; For each emitted-tree completion: ms until the next claim-delta decision and
;; ms until the next provider-call reservation (the researcher's next model call).
(require '[clojure.edn :as edn] '[clojure.string :as str])
(defn ts [e] (some->> (:event/timestamp e) str (re-find #"\d{4}-\d{2}-\d{2}T[0-9:.]+Z") java.time.Instant/parse .toEpochMilli))
(def claim-types #{:ontology/claim-deltas-recorded :living-description/claim-deltas-recorded})
(doseq [f *command-line-args*]
  (let [o (edn/read-string {:default (fn [_ v] v)} (slurp f))]
    (doseq [s (:steps o)]
      (let [evs (vec (sort-by ts (:events s)))]
        (doseq [[i b] (map-indexed vector evs) :when (= :sheet/rlm-tree-execution-completed (:event/type b))]
          (let [after (subvec evs (inc i))
                claim (first (filter #(claim-types (:event/type %)) after))
                call (first (filter #(= :sheet/provider-call-reserved (:event/type %)) after))]
            (println (format "%-55s %-13s status %-9s claim +%5s ms  next-call +%5s ms %s"
                             (str/replace f #".*/runs/" "") (:label s) (:status b)
                             (some-> claim ts (- (ts b))) (some-> call ts (- (ts b)))
                             (if (and claim call (> (ts claim) (ts call))) "CLAIM-AFTER-CALL" "")))))))))
