(ns ai.obney.orc.gepa.library-primitives-test
  "Generated from specs/gepa.allium (SeededChoicesMatchTheReference,
   PerExampleDiversity): the pure selection, batch sampling, averaging and best
   program functions reproduce the Python gepa 0.1.4 library on randomized
   cases recorded from the library itself (development/gepa_reference/
   record_selection_cases.py)."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [cheshire.core :as json]
            [clojure.test :refer [deftest is testing]]))

(def cases
  (delay (json/parse-string
           (slurp "components/gepa-service/test/resources/gepa_reference/selection_cases.json"))))

(defn- bits->double [^String hex]
  (Double/longBitsToDouble (Long/parseUnsignedLong hex 16)))

(defn- fronts-of
  "The per-example fronts as the library builds them: a front is replaced by a
   better program and extended by a tie, the seed program first."
  [scores]
  (let [n-val (count (first scores))]
    (mapv (fn [v]
            (reduce (fn [{:keys [best front]} p]
                      (let [s (get-in scores [p v])]
                        (cond (> s best) {:best s :front [p]}
                              (= s best) {:best best :front (conj front p)}
                              :else {:best best :front front})))
                    {:best (get-in scores [0 v]) :front [0]}
                    (range 1 (count scores)))) 
          (range n-val))))

(defn- in-example-order [program]
  (vec (vals (into (sorted-map-by (fn [a b] (compare (parse-long a) (parse-long b)))) program))))

(defn- averages-of [scores]
  (mapv logic/library-average scores))

(deftest parent-selection-draws-the-same-programs-as-the-library
  (let [failures (atom [])]
    (doseq [c (get @cases "selection")]
      (let [scores (get c "scores")
            fronts (mapv :front (fronts-of scores))
            averages (averages-of scores)
            pool (logic/parent-selection-pool fronts averages)
            [chosen rng] (logic/select-parent (logic/py-random-seed (get c "seed")) fronts averages)
            [words _] (reduce (fn [[acc st] _]
                                (let [[w st'] (logic/py-random-getrandbits st 32)]
                                  [(conj acc w) st']))
                              [[] rng] (range 3))]
        (when-not (and (= (get c "pool") pool)
                       (= (get c "chosen") chosen)
                       (= (get c "next_words") words))
          (swap! failures conj (get c "id")))))
    (is (empty? @failures) (str "cases that differ from the library: " (take 10 @failures)))
    (testing "the cases reach the sizes where CPython set order is not ascending"
      (is (some #(> (count (get % "scores")) 8) (get @cases "selection"))))))

(deftest the-minibatch-sampler-shares-the-random-stream-like-the-library
  (let [failures (atom [])]
    (doseq [c (get @cases "sampler")]
      (let [size (get c "trainset_size")
            batch (get c "minibatch_size")
            result (reduce
                     (fn [{:keys [rng sampler out]} [iteration n]]
                       (let [[_ rng'] (logic/py-random-randbelow rng (long n))
                             r (logic/next-minibatch {:rng rng' :sampler sampler
                                                      :trainset-size size :minibatch-size batch
                                                      :iteration iteration})]
                         {:rng (:rng r) :sampler (:sampler r) :out (conj out (:ids r))}))
                     {:rng (logic/py-random-seed (get c "seed")) :sampler nil :out []}
                     (map vector (iterate inc 1) (get c "draw_sizes")))
            [word _] (logic/py-random-getrandbits (:rng result) 32)]
        (when-not (and (= (get c "minibatches") (:out result))
                       (= (get c "next_word") word))
          (swap! failures conj (get c "id")))))
    (is (empty? @failures) (str "cases that differ from the library: " (take 10 @failures)))))

(deftest the-average-sums-floats-as-cpython-3-12-does
  (doseq [c (get @cases "best")]
    (is (= (get c "average_hex")
           (mapv (fn [p]
                   (when (seq p)
                     (let [a (logic/library-average (in-example-order p))]
                       (format "%016x" (Double/doubleToRawLongBits a)))))
                 (get c "programs")))
        (str "case " (get c "id")))))

(deftest the-best-program-is-the-highest-average-then-widest-coverage-then-first
  (let [failures (atom [])]
    (doseq [c (get @cases "best")]
      (let [programs (mapv in-example-order (get c "programs"))]
        (when-not (= (get c "best") (logic/best-program-index programs))
          (swap! failures conj (get c "id")))))
    (is (empty? @failures) (str "cases that differ from the library: " (take 10 @failures)))))
