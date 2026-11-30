(ns ai.obney.orc.gepa.merge-primitives-test
  "Generated from specs/gepa.allium (CommonAncestorCrossover, MergeAcceptance,
   SeededChoicesMatchTheReference): the merge's pure choices reproduce the
   Python gepa 0.1.4 library on randomized cases recorded from the library
   itself (development/gepa_reference/record_merge_cases.py), including the
   CPython set order the library iterates and the position of the shared
   random stream after each case."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [cheshire.core :as json]
            [clojure.test :refer [deftest is testing]]))

(def cases
  (delay (json/parse-string
           (slurp "components/gepa-service/test/resources/gepa_reference/merge_cases.json"))))

(defn- next-word [stream]
  (first (logic/py-random-getrandbits stream 32)))

(defn- averages-of [scores]
  (mapv logic/library-average scores))

(defn- fronts-of [scores]
  (let [n-val (count (first scores))]
    (mapv (fn [v]
            (:front
              (reduce (fn [{:keys [best front]} p]
                        (let [s (get-in scores [p v])]
                          (cond (> s best) {:best s :front [p]}
                                (= s best) {:best best :front (conj front p)}
                                :else {:best best :front front})))
                      {:best (get-in scores [0 v]) :front [0]}
                      (range 1 (count scores)))))
          (range n-val))))

(deftest the-merge-draws-from-the-dominators-in-the-order-the-library-lists-them
  (let [failures (atom [])]
    (doseq [c (get @cases "dominators")]
      (let [scores (get c "scores")]
        (when-not (= (get c "dominators")
                     (logic/merge-candidates (fronts-of scores) (averages-of scores)))
          (swap! failures conj (get c "id")))))
    (is (empty? @failures) (str "cases that differ from the library: " (pr-str (take 10 @failures))))
    (is (some #(> (count (get % "scores")) 8) (get @cases "dominators"))
        "the cases reach the sizes where CPython set order is not ascending")))

(defn- run-attempts [c]
  (let [texts (get c "texts")
        instructions (mapv #(into {} %) texts)
        blocked (into #{} (map vec) (get c "blocked"))
        input {:candidates (get c "candidates")
               :parent-lists (mapv #(vec %) (get c "parents"))
               :agg-scores (mapv double (get c "agg_scores"))
               :instructions instructions
               :components (get c "components")
               :overlapping? (fn [a b] (not (contains? blocked (vec (sort [a b])))))}]
    (loop [stream (logic/py-random-seed (get c "seed"))
           performed {:ancestors #{} :descriptions #{}}
           remaining (get c "calls")
           out []]
      (if (empty? remaining)
        {:results out :stream stream}
        (let [[attempt stream] (logic/attempt-merge stream (assoc input :performed performed))]
          (recur stream
                 (if attempt
                   (let [[id1 id2 ancestor] (:ids attempt)]
                     (-> performed
                         (update :ancestors conj [id1 id2 ancestor])
                         (update :descriptions conj [id1 id2 (:taken attempt)])))
                   performed)
                 (rest remaining)
                 (conj out (when attempt
                             {:ids (:ids attempt)
                              :taken (:taken attempt)
                              :program (zipmap (get c "components")
                                               (map (fn [component from]
                                                      (get-in instructions [from component]))
                                                    (get c "components") (:taken attempt)))}))))))))

(deftest the-merged-program-pair-and-ancestor-are-the-ones-the-library-found
  (let [failures (atom [])]
    (doseq [c (get @cases "attempts")]
      (let [{:keys [results stream]} (run-attempts c)
            golden (get c "calls")]
        (when-not (and (= (count golden) (count results))
                       (every? true?
                               (map (fn [g r]
                                      (if (nil? g)
                                        (nil? r)
                                        (boolean (and r
                                                      (= (get g "ids") (:ids r))
                                                      (= (get g "description") (:taken r))
                                                      (= (get g "program") (:program r))))))
                                    golden results))
                       (= (get c "next_word") (next-word stream)))
          (swap! failures conj (get c "id")))))
    (is (empty? @failures) (str "cases that differ from the library: " (pr-str (take 10 @failures))))
    (testing "the cases find merges, find none, repeat and are refused"
      (let [calls (mapcat #(get % "calls") (get @cases "attempts"))]
        (is (> (count (remove nil? calls)) 300))
        (is (> (count (filter nil? calls)) 100))
        (is (some #(> (count (get % "parents")) 20) (get @cases "attempts")))))))

(deftest the-validation-subsample-is-the-library-drawn-from-the-same-stream
  (let [failures (atom [])]
    (doseq [c (get @cases "subsamples")]
      (let [scores (fn [m] (into {} (map (fn [[k v]] [(parse-long k) (double v)])) m))
            [chosen stream] (logic/select-merge-subsample (logic/py-random-seed (get c "seed"))
                                                          (scores (get c "first"))
                                                          (scores (get c "second")))]
        (when-not (and (= (get c "chosen") chosen)
                       (= (get c "next_word") (next-word stream)))
          (swap! failures conj (get c "id")))))
    (is (empty? @failures) (str "cases that differ from the library: " (pr-str (take 10 @failures))))
    (is (every? #(= 5 (count (get % "chosen"))) (get @cases "subsamples")))))

(deftest a-merge-is-accepted-when-it-ties-the-better-parent
  (is (true? (logic/merge-accepted? [[1.0 0.5] [0.75 0.75]] [1.0 0.5])))
  (is (true? (logic/merge-accepted? [[1.0 0.5] [0.75 0.75]] [1.0 1.0])))
  (is (false? (logic/merge-accepted? [[1.0 0.5] [0.75 0.75]] [0.75 0.5]))))

(deftest a-merge-needs-a-positive-validation-overlap-floor
  (is (some? (logic/invalid-merge-config {:use-merge true :val-overlap-floor 0})))
  (is (nil? (logic/invalid-merge-config {:use-merge true :val-overlap-floor 5})))
  (is (nil? (logic/invalid-merge-config {:use-merge false :val-overlap-floor 0}))))
