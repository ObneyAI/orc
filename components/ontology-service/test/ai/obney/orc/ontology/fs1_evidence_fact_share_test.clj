(ns ai.obney.orc.ontology.fs1-evidence-fact-share-test
  "FS-1 (spec invariant BoundedReflectionEvidence, entity ConsolidationPolicy
   `evidence_fact_share`, config `default_evidence_fact_share`) — the facts of
   a reflection's window take at most the evidence fact share of the evidence
   budget when facts and chosen runs together exceed it; the chosen runs are
   guaranteed the rest; space either side leaves unused goes to the other.

   Spec text, VERBATIM:
     \"When the facts and the chosen runs together exceed the budget, the facts
     take at most the evidence fact share of it, half unless the tenant sets
     another share from 0 to 1, and the chosen runs are guaranteed the rest;
     space one side leaves unused goes to the other.\"

   OBLIGATION PROVENANCE: contract-level invariants derive zero obligations
   from `allium plan`, so these tests are seeded from the spec text above.

   The pure half runs at one char per token with no overhead, so every size is
   a count of characters the test can compute itself."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.test-helpers :as th]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]))

(defn- set-share! [ctx share]
  (cp/process-command
    (assoc ctx :command {:command/name :living-description/set-evidence-fact-share
                         :command/id (random-uuid)
                         :command/timestamp (time/now)
                         :share share})))

(deftest the-tenant-sets-the-evidence-fact-share
  (th/with-test-context [ctx]
    (testing "nothing set reads the default, half"
      (is (= 0.5 logic/default-evidence-fact-share))
      (is (= 0.5 (ontology/get-evidence-fact-share ctx))))
    (testing "a share set is the share read"
      (is (nil? (:cognitect.anomalies/category (set-share! ctx 0.3))))
      (is (= 0.3 (ontology/get-evidence-fact-share ctx))))
    (testing "the ends of the range are allowed"
      (is (nil? (:cognitect.anomalies/category (set-share! ctx 0))))
      (is (= 0 (ontology/get-evidence-fact-share ctx)) "a share of nothing is a share, not an absent one")
      (is (nil? (:cognitect.anomalies/category (set-share! ctx 1))))
      (is (= 1 (ontology/get-evidence-fact-share ctx))))
    (testing "a share outside 0 to 1, or not a number, is refused and the range is named"
      (doseq [bad [1.5 -0.1 "half"]]
        (let [result (set-share! ctx bad)]
          (is (some? (:cognitect.anomalies/category result)) (str bad " refused"))
          (is (str/includes? (pr-str result) "0 to 1") (str bad " names the range"))))
      (is (= 1 (ontology/get-evidence-fact-share ctx)) "a refused share changes nothing"))))

(def ^:private constants {:chars-per-token 1.0 :overhead-chars 0})
(def ^:private fs-constants constants)

(defn- fact
  "A fact in the shape of the window's facts (the ld2 learning-evidence tests),
   padded to a stable size."
  [n status score]
  (cond-> {:event/type :sheet/node-execution-completed
           :tick-id (java.util.UUID/nameUUIDFromBytes (.getBytes (str "fs1-tick-" n) "UTF-8"))
           :status status
           :timestamp (format "2026-08-01T10:%02d:00Z" n)
           :pad (apply str (repeat 60 \f))}
    (some? score) (assoc :judge-scores [{:judge-name "j" :score score :feedback "f"}])))

(defn- window
  "`n` facts, oldest first. The newest is the lowest scored, the one before the
   highest scored; the others are unscored successes."
  [n]
  (mapv (fn [i] (cond (= i (dec n)) (fact i :success 0.1)
                      (= i (- n 2)) (fact i :success 0.9)
                      :else (fact i :success nil)))
        (range n)))

(def ^:private counts {:failed 0 :lowest-scored 1 :highest-scored 1})
(def ^:private fs-counts counts)

(defn- run-builder
  "The candidates of the chosen runs of a window: each `run-chars` long, and
   narrowable to `narrowed-chars` when that is given."
  [run-chars narrowed-chars]
  (fn [selected chosen]
    (mapv (fn [{:keys [index class]}]
            (let [tick (:tick-id (nth selected index))]
              (cond-> {:id {:tick-id tick} :class class :index index
                       :record {:class class :run {:tick-id tick}
                                :pad (apply str (repeat run-chars \r))}}
                narrowed-chars (assoc :narrowed-record {:class class :run {:tick-id tick}
                                                        :pad (apply str (repeat narrowed-chars \n))}))))
          chosen)))

(defn- split
  [{:keys [facts budget share build constants counts]}]
  (let [constants (or constants fs-constants)]
    (logic/split-evidence-window
      {:select-window (fn [tokens] (logic/select-evidence-window facts constants tokens))
       :build-runs build
       :counts (or counts fs-counts)
       :constants constants
       :budget budget
       :share share})))

(defn- cost [records] (count (pr-str (vec records))))

(defn- ticks [records] (into #{} (map #(:tick-id %)) records))

(defn- run-ticks [result] (into #{} (map #(get-in % [:run :tick-id])) (:learning-runs (:fit result))))

(def ^:private facts-20 (window 20))
(def ^:private budget 4000)

(deftest facts-that-fill-the-budget-leave-the-chosen-runs-half-of-it
  (let [build (run-builder 600 nil)
        facts-first (logic/split-evidence-window
                      {:select-window #(logic/select-evidence-window facts-20 constants %)
                       :build-runs build :counts counts :constants constants :budget budget :share 1})]
    (is (< budget (cost facts-20)) "the facts alone exceed the budget")
    (is (empty? (:learning-runs (:fit facts-first)))
        "the facts take the whole budget: no chosen run is admitted")
    (let [result (split {:facts facts-20 :budget budget :share 0.5 :build build})
          selected (:selected result)]
      (testing "both chosen runs are admitted"
        (is (= 2 (count (:learning-runs (:fit result)))))
        (is (empty? (:excluded (:fit result)))))
      (testing "the facts take what the runs leave, and are the newest suffix"
        (is (<= (cost selected) (- budget (cost (mapv :record (build selected [{:index 0 :class :lowest-scored}
                                                                            {:index 1 :class :highest-scored}]))))))
        (is (= selected (subvec facts-20 (- 20 (count selected)))))
        (is (seq (:excluded result)) "events left out by the cap are returned as excluded")
        (is (= 20 (+ (count selected) (count (:excluded result))))))
      (testing "every chosen run comes from the window that is sent"
        (is (= 2 (count (run-ticks result))))
        (is (every? (ticks selected) (run-ticks result))
            "the chosen runs' facts are among the facts"))
      (testing "the whole fits the budget"
        (is (<= (:predicted-prompt-tokens (:fit result)) budget))))))

(deftest share-one-is-facts-first-as-before
  (let [build (run-builder 600 nil)
        result (split {:facts facts-20 :budget budget :share 1 :build build})
        today-window (logic/select-evidence-window facts-20 constants budget)
        today-chosen (logic/choose-learning-runs (:selected today-window) counts)
        today-fit (logic/fit-learning-runs (:selected today-window)
                                           (build (:selected today-window) today-chosen)
                                           constants budget)]
    (is (= (:selected today-window) (:selected result)))
    (is (= (:excluded today-window) (:excluded result)))
    (is (= today-fit (:fit result)))))

(deftest share-zero-gives-the-chosen-runs-priority
  (let [build (run-builder 1400 nil)
        at-half (split {:facts facts-20 :budget budget :share 0.5 :build build})
        at-zero (split {:facts facts-20 :budget budget :share 0 :build build})
        need (cost (mapv :record (build facts-20 [{:index 19 :class :lowest-scored}
                                                  {:index 18 :class :highest-scored}])))]
    (is (< (quot budget 2) need) "the two runs need more than half of the budget")
    (is (= 1 (count (:learning-runs (:fit at-half)))) "at half the second run does not fit its half")
    (is (= 2 (count (:learning-runs (:fit at-zero)))) "at nothing the runs come first")
    (is (<= (cost (:selected at-zero)) (- budget need)) "the facts take what the runs leave")
    (is (< (count (:selected at-zero)) (count (:selected at-half))))))

(deftest runs-that-need-less-than-their-half-leave-the-rest-to-the-facts
  (let [build (run-builder 100 nil)
        result (split {:facts facts-20 :budget budget :share 0.5 :build build})
        need (cost (mapv :record (build facts-20 [{:index 19 :class :lowest-scored}
                                                  {:index 18 :class :highest-scored}])))
        facts-cap (- budget need)]
    (is (= 2 (count (:learning-runs (:fit result)))))
    (is (= (:selected (logic/select-evidence-window facts-20 constants facts-cap))
           (:selected result))
        "the facts window is the one the whole budget less the runs' need holds")
    (is (< (quot budget 2) (cost (:selected result))) "more than half of the budget")))

(deftest facts-that-need-less-than-their-share-leave-the-rest-to-the-runs
  (let [facts (window 5)
        build (run-builder 1300 nil)
        facts-need (cost facts)
        budget (+ facts-need 1300 600)
        result (split {:facts facts :budget budget :share 0.2 :build build})]
    (is (< budget (+ facts-need (* 2 1300))) "facts and the chosen runs together exceed the budget")
    (is (< (* 0.2 budget) facts-need) "the facts need more than their share here")
    (is (= facts (:selected result)) "yet every fact is kept: the runs could not use the space")
    (is (empty? (:excluded result)))
    (is (= 1 (count (:learning-runs (:fit result)))) "the runs take all the space the facts leave")
    (is (= 1 (count (:excluded (:fit result)))))
    (is (<= (:predicted-prompt-tokens (:fit result)) budget))))

(deftest a-run-too-large-for-its-half-is-narrowed-then-left-out-whole
  (let [build (fn [selected chosen]
                (let [[a b] ((run-builder 6000 nil) selected chosen)]
                  [(assoc a :narrowed-record {:class (:class a) :run (:id a) :pad (apply str (repeat 1200 \n))})
                   b]))
        result (split {:facts facts-20 :budget budget :share 0.5 :build build})
        fit (:fit result)]
    (is (= 1 (count (:narrowed fit))) "the first run is narrowed")
    (is (= 1 (count (:learning-runs fit))))
    (is (= [:highest-scored] (mapv :class (:excluded fit))) "the second, too large, is left out whole")
    (is (pos? (:predicted-tokens (first (:excluded fit)))))
    (is (not-any? #(str/includes? (pr-str %) (apply str (repeat 6000 \r))) (:learning-runs fit))
        "a value is never cut: the left-out run is absent")
    (is (<= (:predicted-prompt-tokens fit) budget))))

(deftest everything-that-fits-is-unchanged
  (let [facts (window 5)
        build (run-builder 100 nil)
        big 100000
        result (split {:facts facts :budget big :share 0.5 :build build})
        today (logic/fit-learning-runs facts (build facts (logic/choose-learning-runs facts counts))
                                       constants big)]
    (is (= facts (:selected result)))
    (is (= [] (:excluded result)))
    (is (= today (:fit result)))))

(defn- small-fact
  "A failed run's fact of about 100 chars."
  [n]
  {:tick-id (java.util.UUID/nameUUIDFromBytes (.getBytes (str "fs1-small-" n) "UTF-8"))
   :status :failure
   :pad (apply str (repeat 22 \s))})

(def ^:private overhead-5000 {:chars-per-token 1.0 :overhead-chars 5000})

(defn- stable-order? [facts selected]
  (= selected (filterv (set selected) facts)))

(deftest the-fixed-prompt-overhead-never-leaves-a-reflection-without-evidence
  (let [facts (mapv small-fact (range 20))
        build (run-builder 1400 nil)
        args {:facts facts :constants overhead-5000 :counts {:failed 2} :build build}
        today (split (assoc args :budget 7000 :share 1))
        result (split (assoc args :budget 7000 :share 0.5))
        run-ticks-of (fn [r] (into #{} (map #(get-in % [:run :tick-id])) (:learning-runs (:fit r))))
        sent-ticks (into #{} (map :tick-id) (:selected result))]
    (is (seq (:selected today)) "today's result has facts")
    (is (seq (:selected result)) "the facts are never left empty")
    (is (not (and (empty? (:selected result)) (empty? (:learning-runs (:fit result))))))
    (testing "the chosen runs' facts are among the facts sent, in chronological order"
      (is (= 2 (count (:chosen result))))
      (is (every? #(contains? sent-ticks (:tick-id (nth facts (:index %)))) (:chosen result)))
      (is (stable-order? facts (:selected result))))
    (testing "the whole fits the budget"
      (is (<= (:predicted-prompt-tokens (:fit result)) 7000)))
    (testing "a budget with room for one of the runs admits it"
      (let [roomy (split (assoc args :budget 9000 :share 0.5))]
        (is (<= 1 (count (run-ticks-of roomy))))
        (is (<= (:predicted-prompt-tokens (:fit roomy)) 9000))))
    (testing "runs that fit their share are admitted"
      (let [small (split (assoc args :budget 7000 :share 0.5 :build (run-builder 400 nil)))]
        (is (= 2 (count (:learning-runs (:fit small)))))
        (is (seq (:selected small)))
        (is (<= (:predicted-prompt-tokens (:fit small)) 7000))))))

(deftest the-share-is-taken-of-what-the-budget-leaves-after-the-fixed-prompt
  (let [facts (mapv small-fact (range 60))
        build (run-builder 1400 nil)
        constants {:chars-per-token 1.0 :overhead-chars 4000}
        result (split {:facts facts :constants constants :counts {:failed 2} :build build
                       :budget 10000 :share 0.5})
        facts-chars (cost (:selected result))
        fact-size (count (pr-str (first facts)))]
    (is (= 2 (count (:learning-runs (:fit result)))) "the runs fill their share")
    (is (<= (Math/abs (- facts-chars 3000)) fact-size)
        "the facts take about half of the 6000 the overhead leaves")
    (is (<= (:predicted-prompt-tokens (:fit result)) 10000))))

(deftest at-share-zero-the-chosen-runs-come-with-their-own-facts
  (let [facts (vec (map-indexed (fn [i f] (if (contains? #{2 3} i) f (assoc f :status :success)))
                                (map small-fact (range 20))))
        build (run-builder 600 nil)
        result (split {:facts facts :constants overhead-5000 :counts {:failed 2} :build build
                       :budget 7000 :share 0})
        sent (:selected result)
        sent-ticks (into #{} (map :tick-id) sent)]
    (is (= (into #{} (map :tick-id) [(nth facts 2) (nth facts 3)])
           (into #{} (map #(get-in % [:run :tick-id])) (:learning-runs (:fit result))))
        "the failed runs are the old ones")
    (is (every? #(contains? sent-ticks (:tick-id (nth facts %))) [2 3])
        "their facts are sent although the capped facts do not reach them")
    (is (= 2 (count (:learning-runs (:fit result)))) "both runs are admitted")
    (is (stable-order? facts sent) "the facts are in chronological order")
    (is (= (- 20 (count sent)) (count (:excluded result)))
        "the lines added for the chosen runs are no longer counted as excluded")
    (is (not-any? (set sent) (:excluded result)))
    (is (<= (:predicted-prompt-tokens (:fit result)) 7000)
        "the facts added for the runs are paid for out of the facts' side")))
