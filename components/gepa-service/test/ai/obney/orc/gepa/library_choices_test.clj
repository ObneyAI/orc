(ns ai.obney.orc.gepa.library-choices-test
  "Generated from specs/gepa.allium (SeededChoicesMatchTheReference,
   PerExampleDiversity, RoundRobinComponents, ReflectiveExamplesFollowTheReference,
   ReflectionFromTheParentsTrainingMinibatch): GEPA's tree events are replayed
   from the golden runs of the Python gepa 0.1.4 library, and at every
   iteration the pure choices, taken from the run's seeded random stream, equal
   what the library recorded. Rejected children exist as candidates, as the
   tree runtime creates them, so the replay also proves that only evaluated
   programs count."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [cheshire.core :as json]
            [clojure.test :refer [deftest is testing]]))

(def run-names
  ["a_defaults_seed0" "b_defaults_seed1" "d_no_skip_perfect_seed0" "e_minibatch2_seed0"
   "f_duplicate_rows_seed0"])

(defn- load-run [run-name]
  (json/parse-string
    (slurp (str "components/gepa-service/test/resources/gepa_reference/" run-name ".json"))))

(defn- uuid-of [& parts]
  (java.util.UUID/nameUUIDFromBytes (.getBytes (pr-str parts) "UTF-8")))

(defn- row [example]
  {"input" (get example "input")})

(defn- fold [events]
  (reduce logic/tree-state nil events))

(defn- scored-by-index
  "The scores of one evaluation keyed by dataset index, each index carrying the
   content fingerprint of its example."
  [rows scores]
  {:scores (into {} (map-indexed (fn [index score] [index (double score)])) scores)
   :fingerprints (into {} (map-indexed (fn [index row] [index (logic/example-fingerprint row)]))
                       rows)})

(defn- programs-of [state]
  (filterv #(contains? (:valset-scores state) (:candidate-id %)) (:candidates state)))

(defn- program-index [state candidate-id]
  (.indexOf ^java.util.List (mapv :candidate-id (programs-of state)) candidate-id))

(defn- start-events [run]
  (let [inputs (get run "inputs")
        kwargs (get inputs "optimize_kwargs")
        trainset (mapv row (get inputs "trainset"))
        valset (mapv row (get inputs "valset"))
        seed-id (uuid-of (get run "run_id") :seed)
        optimization-id (uuid-of (get run "run_id"))
        initial (get-in run ["initial" "seed_valset_evaluation"])]
    [{:event/type :gepa/optimization-started
      :optimization-id optimization-id
      :config {:seed (get kwargs "seed" 0)
               :max-metric-calls (get kwargs "max_metric_calls")
               :reflection-minibatch-size (get kwargs "reflection_minibatch_size" 3)
               :skip-perfect-score (get kwargs "skip_perfect_score" true)}}
     {:event/type :gepa/datasets-stored :optimization-id optimization-id
      :trainset trainset :valset valset}
     {:event/type :gepa/candidate-created :candidate-id seed-id
      :instructions (get inputs "seed_candidate") :parent-ids [nil] :generation 0}
     {:event/type :gepa/candidate-scored :candidate-id seed-id :scope :valset
      :scores (:scores (scored-by-index valset (get initial "scores_by_val_id")))
      :fingerprints (:fingerprints (scored-by-index valset (get initial "scores_by_val_id")))
      :metric-calls (count valset)}]))

(defn- iteration-events
  "The events the tree runtime records for one library iteration, given the
   round the pure function chose."
  [run iteration choice parent-id]
  (let [valset (mapv row (get-in run ["inputs" "valset"]))
        outcome (get iteration "outcome")
        round-index (dec (get iteration "iteration"))
        skipped? (some? (get iteration "skipped"))
        child-id (uuid-of (get run "run_id") round-index)
        reflected? (and (not skipped?) (not= "no_proposal" outcome))
        proposed? (contains? #{"reflective_accepted" "reflective_rejected"} outcome)
        accepted? (= "reflective_accepted" outcome)]
    (concat
      [(assoc choice :event/type :gepa/round-started :round-index round-index)
       {:event/type :gepa/candidate-scored :candidate-id parent-id :scope :minibatch
        :round-index round-index :scores {}
        :metric-calls (count (get iteration "minibatch_ids"))}]
      (when proposed?
        [{:event/type :gepa/candidate-scored :candidate-id child-id :scope :minibatch
          :round-index round-index :scores {}
          :metric-calls (count (get iteration "minibatch_ids"))}])
      (when proposed?
        [{:event/type :gepa/candidate-created :candidate-id child-id
          :instructions (get-in iteration ["child" "candidate"])
          :parent-ids [parent-id] :generation 1}])
      (when accepted?
        [{:event/type :gepa/candidate-scored :candidate-id child-id :scope :valset
          :scores (:scores (scored-by-index
                             valset (get-in iteration ["valset_evaluation" "scores_by_val_id"])))
          :fingerprints (:fingerprints (scored-by-index
                                         valset (get-in iteration ["valset_evaluation" "scores_by_val_id"])))
          :metric-calls (count valset)}])
      [{:event/type :gepa/round-settled :round-index round-index
        :outcome (cond accepted? :accepted proposed? :rejected :else :skipped)
        :parent-id parent-id
        :child-id (when proposed? child-id)
        :perfect? skipped?
        :reached-reflection? reflected?}])))

(defn- replay
  "Replay a golden run. Returns one map per iteration: the golden iteration,
   the state before it and the pure choice."
  [run]
  (let [inputs (get run "inputs")
        kwargs (get inputs "optimize_kwargs")
        trainset (mapv row (get inputs "trainset"))
        valset (mapv row (get inputs "valset"))
        names (vec (keys (get inputs "seed_candidate")))]
    (loop [events (start-events run)
           iterations (get run "iterations")
           out []]
      (if-let [iteration (first iterations)]
        (let [state (fold events)
              choice (logic/choose-round
                       {:state state
                        :trainset-fingerprints (mapv logic/example-fingerprint trainset)
                        :component-names names
                        :minibatch-size (get kwargs "reflection_minibatch_size" 3)
                        :round-index (dec (get iteration "iteration"))
                        :seed (get kwargs "seed" 0)})]
          (recur (into events (iteration-events run iteration choice (:parent-id choice)))
                 (rest iterations)
                 (conj out {:iteration iteration :state state :choice choice})))
        {:steps out :final-state (fold events)}))))

(def replays
  (delay (into {} (map (fn [n] (let [run (load-run n)] [n {:run run :replay (replay run)}]))) run-names)))

(deftest every-iteration-draws-the-parent-the-library-drew
  (doseq [[run-name {:keys [replay]}] @replays
          {:keys [iteration state choice]} (:steps replay)]
    (is (= (get-in iteration ["parent" "index"])
           (program-index state (:parent-id choice)))
        (str run-name " iteration " (get iteration "iteration") " parent"))))

(deftest every-iteration-draws-the-sampling-pool-the-library-built
  (doseq [[run-name {:keys [replay]}] @replays
          {:keys [iteration state]} (:steps replay)]
    (is (= (get iteration "selection_pool_at_start")
           (let [{:keys [fronts scores]} (@#'logic/state-selection-input state)]
             (logic/parent-selection-pool fronts scores)))
        (str run-name " iteration " (get iteration "iteration") " pool"))))

(deftest every-iteration-selects-the-component-the-library-selected
  (doseq [[run-name {:keys [replay]}] @replays
          {:keys [iteration choice]} (:steps replay)
          :when (seq (get iteration "component"))]
    (is (= (first (get iteration "component")) (:component choice))
        (str run-name " iteration " (get iteration "iteration") " component"))))

(deftest every-iteration-samples-the-minibatch-the-library-sampled
  (doseq [[run-name {:keys [replay]}] @replays
          {:keys [iteration choice]} (:steps replay)]
    (is (= (get iteration "minibatch_ids") (mapv :index (:minibatch choice)))
        (str run-name " iteration " (get iteration "iteration") " minibatch"))))

(deftest the-minibatch-entries-carry-the-fingerprint-of-their-training-example
  (let [{:keys [run replay]} (get @replays "a_defaults_seed0")
        trainset (mapv row (get-in run ["inputs" "trainset"]))]
    (doseq [{:keys [choice]} (:steps replay)
            {:keys [index fingerprint]} (:minibatch choice)]
      (is (= (logic/example-fingerprint (nth trainset index)) fingerprint)))))

(deftest the-random-stream-after-each-round-is-recorded-and-carried-forward
  (doseq [[run-name {:keys [replay]}] @replays
          [before after] (partition 2 1 (:steps replay))]
    (is (= (get-in after [:state :random-state]) (:random-state (:choice before)))
        (str run-name " iteration " (get-in before [:iteration "iteration"])))
    (is (not= (:random-state (:choice before)) (get-in before [:state :random-state])))))

(deftest a-skipped-round-consumes-exactly-what-the-library-consumes
  (doseq [[run-name {:keys [run replay]}] @replays
          :let [skipped (keep-indexed (fn [i s] (when (get-in s [:iteration "skipped"]) i)) (:steps replay))]
          i skipped
          :when (< (inc i) (count (:steps replay)))]
    (let [next-step (nth (:steps replay) (inc i))]
      (is (= (get-in next-step [:iteration "minibatch_ids"])
             (mapv :index (get-in next-step [:choice :minibatch])))
          (str run-name " the round after skipped iteration " (inc i))))
    (is (some? run))))

(deftest the-runs-exercise-skips-reflection-failures-and-the-whole-component-rotation
  (let [outcomes (frequencies (for [[_ {:keys [run]}] @replays
                                    it (get run "iterations")]
                                (get it "outcome")))]
    (is (pos? (get outcomes "skipped_all_scores_perfect" 0)))
    (is (pos? (get outcomes "reflection_failed_no_proposal" 0)))
    (is (pos? (get outcomes "reflective_accepted" 0)))
    (is (pos? (get outcomes "reflective_rejected" 0))))
  (is (= #{"planner" "writer"}
         (into #{} (for [[_ {:keys [replay]}] @replays {:keys [choice]} (:steps replay)]
                     (:component choice))))))

(deftest the-budget-is-spent-and-checked-as-the-library-does
  (doseq [[run-name {:keys [run replay]}] @replays]
    (doseq [{:keys [iteration state]} (:steps replay)]
      (is (= (get iteration "total_metric_calls_before") (:metric-calls state))
          (str run-name " iteration " (get iteration "iteration") " metric calls"))
      (is (not (logic/tree-budget-reached? state))
          (str run-name " iteration " (get iteration "iteration") " runs while budget remains")))
    (is (= (get-in run ["final" "total_metric_calls"]) (:metric-calls (:final-state replay))))
    (is (logic/tree-budget-reached? (:final-state replay))
        (str run-name " stops when the budget is reached"))))

(deftest the-best-candidate-is-the-one-the-library-reports
  (doseq [[run-name {:keys [run replay]}] @replays
          :let [state (:final-state replay)]]
    (is (= (get-in run ["final" "best_program_index"])
           (program-index state (logic/tree-best-candidate-id state)))
        (str run-name " best program"))
    (is (= (mapv double (get-in run ["final" "val_aggregate_scores"]))
           (mapv #(logic/candidate-aggregate state (:candidate-id %)) (programs-of state)))
        (str run-name " aggregate scores"))))

(defn- graded [iteration trainset]
  (let [component (first (get iteration "component"))
        records (get (get iteration "reflective_dataset") component)]
    (mapv (fn [index score record]
            {:index index
             :fingerprint (logic/example-fingerprint (nth trainset index))
             :gepa-grade {:score score
                          :feedback (get record "Feedback")
                          :output {:response (get record "Generated Outputs")}}})
          (get iteration "minibatch_ids")
          (get iteration "parent_minibatch_scores")
          records)))

(deftest the-reflective-examples-are-the-ones-the-library-handed-its-proposer
  (let [checked (atom 0)]
    (doseq [[run-name {:keys [run]}] @replays
            :let [trainset (mapv #(select-keys % ["input" "needs"]) (get-in run ["inputs" "trainset"]))]
            iteration (get run "iterations")
            :when (seq (get iteration "reflective_dataset"))]
      (let [component (first (get iteration "component"))
            golden (get (get iteration "reflective_dataset") component)
            examples (logic/reflective-examples {:trainset trainset
                                                 :input-keys [:input]
                                                 :results (graded iteration trainset)})]
        (swap! checked inc)
        (is (= (count golden) (count examples)))
        (is (= (mapv #(get % "Inputs") golden) (mapv #(get (get % "Inputs") "input") examples))
            (str run-name " iteration " (get iteration "iteration") " inputs"))
        (is (every? #(= #{"input"} (set (keys (get % "Inputs")))) examples)
            "an example carries the target's input keys only, never the expected answer")
        (is (= (mapv #(get % "Generated Outputs") golden)
               (mapv #(get (get % "Generated Outputs") "response") examples)))
        (is (= (mapv #(get % "Feedback") golden) (mapv #(get % "Feedback") examples)))))
    (is (> @checked 80))))

(deftest reflective-examples-keep-minibatch-order-whatever-the-scores
  (let [trainset [{"input" "a"} {"input" "b"} {"input" "c"}]
        results (mapv (fn [index score]
                        {:index index :gepa-grade {:score score :feedback (str "f" index)
                                                   :output {:response (str "o" index)}}})
                      [2 0 1] [1.0 0.0 0.5])]
    (is (= ["c" "a" "b"]
           (mapv #(get (get % "Inputs") "input")
                 (logic/reflective-examples {:trainset trainset :input-keys [:input]
                                             :results results}))))))

(deftest the-duplicate-row-run-holds-identical-examples-and-keeps-them-apart
  (let [{:keys [run replay]} (get @replays "f_duplicate_rows_seed0")
        valset (mapv row (get-in run ["inputs" "valset"]))
        fingerprints (mapv logic/example-fingerprint valset)
        state (:final-state replay)]
    (is (< (count (distinct fingerprints)) (count fingerprints)) "the valset has identical rows")
    (is (< (count (distinct (map logic/example-fingerprint
                                 (mapv row (get-in run ["inputs" "trainset"])))))
           (count (get-in run ["inputs" "trainset"]))) "the trainset has identical rows")
    (is (= (count valset) (count (:frontier state))) "one frontier entry per dataset index")
    (is (= (count valset) (count (get-in state [:valset-scores (:candidate-id (first (:candidates state)))]))))
    (is (= (range (count valset)) (sort (keys (:frontier state)))))))
