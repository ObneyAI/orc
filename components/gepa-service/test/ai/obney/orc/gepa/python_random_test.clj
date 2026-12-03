(ns ai.obney.orc.gepa.python-random-test
  "Golden tests: the pure port must match CPython 3.12 random.Random exactly.
   Goldens come from development/gepa_golden/generate_python_random_golden.py."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [cheshire.core :as json]
            [clojure.edn :as edn]
            [clojure.test :refer [deftest testing is]]))

(def golden
  (delay (json/parse-string
          (slurp "components/gepa-service/test/resources/python_random_golden/golden.json"))))

(defn- big [s] (biginteger (BigInteger. ^String s)))

(defn- bits->double [^String hex]
  (Double/longBitsToDouble (Long/parseUnsignedLong hex 16)))

(defn- raw-bits [d] (Double/doubleToRawLongBits (double d)))

(defn- same-int? [expected actual]
  (= (big (str expected)) (biginteger actual)))

(defn- state->golden-shape [state]
  {"mt" (mapv str (:mt state)) "index" (:index state)})

(defn- thread-n
  "Call (f state) n times, returning [results final-state]."
  [f state n]
  (loop [i 0 st state acc []]
    (if (= i n)
      [acc st]
      (let [[v st'] (f st)]
        (recur (inc i) st' (conj acc v))))))

(defn- run-op
  "Run one golden op against the Clojure port. Returns [state' failures]."
  [state {:strs [op] :as m}]
  (case op
    "getstate"
    [state (when-not (= (state->golden-shape state) (get m "state"))
             [{:op op :why "state differs"}])]

    "uint32"
    (let [[vs st] (thread-n logic/py-random-uint32 state (get m "count"))]
      [st (when-not (= (mapv str vs) (get m "results")) [{:op op}])])

    "random"
    (let [[vs st] (thread-n logic/py-random-random state (get m "count"))]
      [st (when-not (= (mapv raw-bits vs) (mapv (comp raw-bits bits->double) (get m "results")))
            [{:op op}])])

    "getrandbits"
    (let [[v st] (logic/py-random-getrandbits state (get m "k"))]
      [st (when-not (same-int? (get m "result") v) [{:op op :k (get m "k")}])])

    "randbelow"
    (let [[v st] (logic/py-random-randbelow state (big (get m "n")))]
      [st (when-not (same-int? (get m "result") v) [{:op op :n (get m "n")}])])

    "randrange"
    (let [[v st] (logic/py-random-randbelow state (big (get m "n")))]
      [st (when-not (same-int? (get m "result") v) [{:op op :n (get m "n")}])])

    "randint"
    (let [[v st] (logic/py-random-randbelow state (long (inc (- (get m "b") (get m "a")))))]
      [st (when-not (same-int? (get m "result") (+ (get m "a") v)) [{:op op}])])

    "choice"
    (let [[v st] (logic/py-random-choice state (get m "population"))]
      [st (when-not (= (get m "result") v) [{:op op}])])

    "choices"
    (let [weights (some->> (get m "weights") (mapv bits->double))
          [vs st] (logic/py-random-choices state (get m "population") (get m "k") weights)]
      [st (when-not (= (get m "results") vs) [{:op op :population (get m "population")}])])

    "sample"
    (let [[vs st] (logic/py-random-sample state (get m "population") (get m "k"))]
      [st (when-not (= (get m "results") vs)
            [{:op op :n (count (get m "population")) :k (get m "k")}])])

    "shuffle"
    (let [[vs st] (logic/py-random-shuffle state (get m "population"))]
      [st (when-not (= (get m "results") vs)
            [{:op op :n (count (get m "population"))}])])))

(defn- run-ops [state ops]
  (reduce (fn [[st fails] op]
            (let [[st' f] (run-op st op)]
              [st' (into fails f)]))
          [state []]
          ops))

(defn- run-script [{:strs [seed ops]}]
  (run-ops (logic/py-random-seed (big seed)) ops))

(deftest golden-coverage-is-present
  (let [scripts (get @golden "scripts")]
    (is (= "3.12" (subs (get @golden "python_version") 0 4)))
    (is (= 48 (count scripts)))
    (is (= #{"0" "1" "42" "4294967301" "18446744073709551615"
             "12345678901234567890123456789012345678901234567890"}
           (set (map #(get % "seed") scripts))))))

(deftest every-golden-script-matches-cpython
  (doseq [{:strs [name seed] :as script} (get @golden "scripts")]
    (testing (str name " seed " seed)
      (let [[_ failures] (run-script script)]
        (is (empty? failures) (pr-str (take 3 failures)))))))

(deftest seeding-matches-cpython-initial-state
  (let [st (logic/py-random-seed 0)]
    (is (= 624 (count (:mt st))))
    (is (= 624 (:index st)))))

(deftest state-is-plain-data-and-round-trips-mid-stream
  (doseq [{:strs [name seed ops] :as script} (get @golden "scripts")
          :when (#{"uint32-stream" "gepa-interleaved" "sample" "choice-choices"} name)]
    (testing (str name " seed " seed)
      (let [half (quot (count ops) 2)
            [head tail] (split-at (max 1 half) ops)
            [st-mid f1] (run-ops (logic/py-random-seed (big seed)) head)
            via-edn (edn/read-string (pr-str st-mid))
            via-json (let [m (json/parse-string (json/generate-string st-mid) true)]
                       {:mt (mapv long (:mt m)) :index (long (:index m))})
            [_ f2] (run-ops via-edn tail)
            [_ f3] (run-ops via-json tail)]
        (is (= st-mid via-edn))
        (is (= st-mid via-json))
        (is (empty? f1))
        (is (empty? f2))
        (is (empty? f3))))))

(deftest resumes-from-a-cpython-captured-state
  (let [script (some #(when (and (= "gepa-interleaved" (get % "name")) (= "42" (get % "seed"))) %)
                     (get @golden "scripts"))
        ops (get script "ops")
        idx (first (keep-indexed (fn [i o] (when (= "getstate" (get o "op")) i)) ops))
        py-state (get-in (nth ops idx) ["state"])
        restored {:mt (mapv #(Long/parseLong %) (get py-state "mt")) :index (get py-state "index")}
        [_ failures] (run-ops restored (drop (inc idx) ops))]
    (is (pos? (count (drop (inc idx) ops))))
    (is (empty? failures))))

(deftest seed-must-be-non-negative-and-state-is-not-mutated
  (let [st (logic/py-random-seed 7)
        snapshot (pr-str st)]
    (logic/py-random-uint32 st)
    (logic/py-random-shuffle st [1 2 3 4 5])
    (is (= snapshot (pr-str st)))
    (is (thrown? IllegalArgumentException (logic/py-random-seed -1)))))
