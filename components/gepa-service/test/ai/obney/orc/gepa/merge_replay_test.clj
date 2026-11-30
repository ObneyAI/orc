(ns ai.obney.orc.gepa.merge-replay-test
  "Generated from specs/gepa.allium (CommonAncestorCrossover, MergeAcceptance,
   SeededChoicesMatchTheReference, RoundRobinComponents,
   OneMutationRoundAtATime): GEPA's tree events are replayed from the golden
   merge runs of the Python gepa 0.1.4 library. At every iteration the round
   kind, the parent or merge pair, the ancestor, the components, the subsample
   and minibatch, the acceptance and the metric calls equal what the library
   recorded, with every draw taken from the one seeded stream and every fact
   read back through the real tree-state fold."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [cheshire.core :as json]
            [clojure.test :refer [deftest is]]))

(def run-names ["c_merge_seed0" "c2_merge_seed16"])

(defn- load-run [run-name]
  (json/parse-string
    (slurp (str "components/gepa-service/test/resources/gepa_reference/" run-name ".json"))))

(defn- uuid-of [& parts]
  (java.util.UUID/nameUUIDFromBytes (.getBytes (pr-str parts) "UTF-8")))

(defn- row [example]
  {"input" (get example "input")})

(defn- fold [events]
  (reduce logic/tree-state nil events))

(defn- scored-by-index [rows scores]
  {:scores (into {} (map-indexed (fn [index score] [index (double score)])) scores)
   :fingerprints (into {} (map-indexed (fn [index row] [index (logic/example-fingerprint row)]))
                       rows)})

(defn- programs-of [state]
  (filterv #(contains? (:valset-scores state) (:candidate-id %)) (:candidates state)))

(defn- program-index [state candidate-id]
  (.indexOf ^java.util.List (mapv :candidate-id (programs-of state)) candidate-id))

(defn- config-of [kwargs]
  {:seed (get kwargs "seed" 0)
   :runtime :tree
   :max-metric-calls (get kwargs "max_metric_calls")
   :reflection-minibatch-size (get kwargs "reflection_minibatch_size" 3)
   :skip-perfect-score (get kwargs "skip_perfect_score" true)
   :use-merge (get kwargs "use_merge" false)
   :max-merge-invocations (get kwargs "max_merge_invocations" 5)})

(defn- start-events [run]
  (let [inputs (get run "inputs")
        kwargs (get inputs "optimize_kwargs")
        trainset (mapv row (get inputs "trainset"))
        valset (mapv row (get inputs "valset"))
        seed-id (uuid-of (get run "run_id") :seed)
        optimization-id (uuid-of (get run "run_id"))
        initial (scored-by-index valset (get-in run ["initial" "seed_valset_evaluation" "scores_by_val_id"]))]
    [{:event/type :gepa/optimization-started
      :optimization-id optimization-id
      :config (config-of kwargs)}
     {:event/type :gepa/datasets-stored :optimization-id optimization-id
      :trainset trainset :valset valset}
     {:event/type :gepa/candidate-created :candidate-id seed-id
      :instructions (get inputs "seed_candidate") :parent-ids [nil] :generation 0}
     {:event/type :gepa/candidate-scored :candidate-id seed-id :scope :valset
      :scores (:scores initial) :fingerprints (:fingerprints initial)
      :metric-calls (count valset)}]))

(defn- merge-iteration? [iteration]
  (contains? #{"merge_accepted" "merge_rejected"} (get iteration "outcome")))

(defn- merge-events [run iteration choice]
  (let [valset (mapv row (get-in run ["inputs" "valset"]))
        round-index (dec (get iteration "iteration"))
        child-id (uuid-of (get run "run_id") round-index)
        golden (get iteration "merge")
        accepted? (= "merge_accepted" (get iteration "outcome"))
        subsample (get golden "subsample_ids")
        full (scored-by-index valset (get-in iteration ["valset_evaluation" "scores_by_val_id"]))]
    (concat
      [(assoc choice :event/type :gepa/round-started :round-index round-index)
       {:event/type :gepa/candidate-created :candidate-id child-id
        :instructions (get golden "merged_candidate")
        :parent-ids (:parent-ids choice) :generation 1}
       {:event/type :gepa/candidate-scored :candidate-id child-id :scope :subsample
        :round-index round-index
        :scores (zipmap subsample (map double (get golden "new_program_subsample_scores")))
        :fingerprints (zipmap subsample (map #(logic/example-fingerprint (nth valset %)) subsample))
        :metric-calls (count subsample)}]
      (when accepted?
        [{:event/type :gepa/candidate-scored :candidate-id child-id :scope :valset
          :scores (:scores full) :fingerprints (:fingerprints full)
          :metric-calls (count valset)}])
      [{:event/type :gepa/round-settled :round-index round-index :kind :merge
        :outcome (if accepted? :accepted :rejected)
        :parent-ids (:parent-ids choice) :child-id child-id
        :perfect? false :reached-reflection? false}])))

(defn- reflective-events [run iteration choice]
  (let [valset (mapv row (get-in run ["inputs" "valset"]))
        outcome (get iteration "outcome")
        parent-id (:parent-id choice)
        round-index (dec (get iteration "iteration"))
        skipped? (some? (get iteration "skipped"))
        child-id (uuid-of (get run "run_id") round-index)
        reflected? (and (not skipped?) (not= "no_proposal" outcome))
        proposed? (contains? #{"reflective_accepted" "reflective_rejected"} outcome)
        accepted? (= "reflective_accepted" outcome)
        full (scored-by-index valset (get-in iteration ["valset_evaluation" "scores_by_val_id"]))]
    (concat
      [(assoc choice :event/type :gepa/round-started :round-index round-index)
       {:event/type :gepa/candidate-scored :candidate-id parent-id :scope :minibatch
        :round-index round-index :scores {}
        :metric-calls (count (get iteration "minibatch_ids"))}]
      (when proposed?
        [{:event/type :gepa/candidate-scored :candidate-id child-id :scope :minibatch
          :round-index round-index :scores {}
          :metric-calls (count (get iteration "minibatch_ids"))}
         {:event/type :gepa/candidate-created :candidate-id child-id
          :instructions (get-in iteration ["child" "candidate"])
          :parent-ids [parent-id] :generation 1}])
      (when accepted?
        [{:event/type :gepa/candidate-scored :candidate-id child-id :scope :valset
          :scores (:scores full) :fingerprints (:fingerprints full)
          :metric-calls (count valset)}])
      [{:event/type :gepa/round-settled :round-index round-index :kind :reflective
        :outcome (cond accepted? :accepted proposed? :rejected :else :skipped)
        :parent-id parent-id
        :child-id (when proposed? child-id)
        :perfect? skipped?
        :reached-reflection? reflected?}])))

(defn- replay [run]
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
              choice (logic/choose-iteration
                       {:state state
                        :trainset-fingerprints (mapv logic/example-fingerprint trainset)
                        :valset-fingerprints (mapv logic/example-fingerprint valset)
                        :component-names names
                        :minibatch-size (get kwargs "reflection_minibatch_size" 3)
                        :round-index (dec (get iteration "iteration"))
                        :seed (get kwargs "seed" 0)})
              round-events (if (merge-iteration? iteration)
                             (merge-events run iteration choice)
                             (reflective-events run iteration choice))]
          (recur (into events round-events)
                 (rest iterations)
                 (conj out {:iteration iteration :state state :choice choice
                            :after (fold (into events round-events))})))
        {:steps out :final-state (fold events)}))))

(def replays
  (delay (into {} (map (fn [n] (let [run (load-run n)] [n {:run run :replay (replay run)}]))) run-names)))

(defn- steps [] (for [[run-name {:keys [replay]}] @replays
                      step (:steps replay)]
                  (assoc step :run-name run-name)))

(deftest a-round-is-a-merge-round-exactly-when-the-library-merges
  (doseq [{:keys [run-name iteration choice]} (steps)]
    (is (= (merge-iteration? iteration) (= :merge (:kind choice)))
        (str run-name " iteration " (get iteration "iteration") " round kind"))))

(deftest a-merge-is-attempted-exactly-when-the-library-invokes-one
  (doseq [{:keys [run-name iteration state choice]} (steps)]
    (is (= (some? (get iteration "merge")) (logic/merge-scheduled? state))
        (str run-name " iteration " (get iteration "iteration") " scheduled"))
    (is (= (some? (get iteration "merge"))
           (boolean (or (= :merge (:kind choice)) (:merge-attempted? choice))))
        (str run-name " iteration " (get iteration "iteration") " invoked"))))

(deftest a-merge-round-picks-the-pair-ancestor-components-and-subsample-the-library-picked
  (let [checked (atom 0)]
    (doseq [{:keys [run-name iteration state choice]} (steps)
            :when (merge-iteration? iteration)
            :let [golden (get iteration "merge")
                  label (str run-name " iteration " (get iteration "iteration"))]]
      (swap! checked inc)
      (is (= [(get golden "id1") (get golden "id2")]
             (mapv #(program-index state %) (:parent-ids choice))) (str label " pair"))
      (is (= (get golden "ancestor") (program-index state (:ancestor-id choice)))
          (str label " ancestor"))
      (is (= (get golden "subsample_ids") (mapv :index (:subsample choice)))
          (str label " subsample"))
      (is (= [(mapv double (get golden "id1_subsample_scores"))
              (mapv double (get golden "id2_subsample_scores"))]
             (:parent-subsample-scores choice))
          (str label " parent scores on the subsample"))
      (is (= (get golden "merged_candidate")
             (into {} (map (fn [{:keys [component candidate-id]}]
                             [component (get-in (logic/tree-candidate state candidate-id)
                                                [:instructions component])]))
                   (:components choice)))
          (str label " merged instructions"))
      (is (= (mapv (fn [component] [component (get-in (logic/tree-candidate state (:ancestor-id choice))
                                                      [:instructions component])])
                   (map :component (:components choice)))
             (mapv (fn [component] [component (get-in (logic/tree-candidate state (:ancestor-id choice))
                                                      [:instructions component])])
                   (keys (get golden "merged_candidate"))))
          (str label " every component is covered")))
    (is (= 4 @checked) "two merge rounds in each golden run")))

(deftest a-merge-is-accepted-when-its-subsample-sum-reaches-the-better-parents
  (doseq [{:keys [run-name iteration choice]} (steps)
          :when (merge-iteration? iteration)
          :let [golden (get iteration "merge")]]
    (is (= (get golden "accepted")
           (logic/merge-accepted? (:parent-subsample-scores choice)
                                  (mapv double (get golden "new_program_subsample_scores"))))
        (str run-name " iteration " (get iteration "iteration") " acceptance"))))

(deftest a-reflective-round-draws-what-the-library-drew-even-after-a-merge-search
  (doseq [{:keys [run-name iteration state choice]} (steps)
          :when (not (merge-iteration? iteration))]
    (let [label (str run-name " iteration " (get iteration "iteration"))]
      (is (= :reflective (:kind choice)) label)
      (is (= (get-in iteration ["parent" "index"]) (program-index state (:parent-id choice)))
          (str label " parent"))
      (is (= (get iteration "minibatch_ids") (mapv :index (:minibatch choice)))
          (str label " minibatch"))
      (when (seq (get iteration "component"))
        (is (= (first (get iteration "component")) (:component choice))
            (str label " component"))))))

(deftest the-random-stream-after-each-round-is-recorded-and-carried-forward
  (doseq [[run-name {:keys [replay]}] @replays
          [before after] (partition 2 1 (:steps replay))]
    (is (= (get-in after [:state :random-state]) (:random-state (:choice before)))
        (str run-name " iteration " (get-in before [:iteration "iteration"])))
    (is (not= (:random-state (:choice before)) (get-in before [:state :random-state])))))

(deftest metric-calls-and-the-merge-counters-follow-the-library
  (doseq [[run-name {:keys [run replay]}] @replays]
    (doseq [{:keys [iteration state]} (:steps replay)]
      (is (= (get iteration "total_metric_calls_before") (:metric-calls state))
          (str run-name " iteration " (get iteration "iteration") " metric calls"))
      (is (not (logic/tree-budget-reached? state))))
    (let [final (:final-state replay)
          outcomes (frequencies (map #(get % "outcome") (get run "iterations")))]
      (is (= (get-in run ["final" "total_metric_calls"]) (:metric-calls final)))
      (is (logic/tree-budget-reached? final))
      (is (= (get outcomes "merge_accepted" 0) (:merges-tested final)) "merges tested are accepted merges")
      (is (= (+ (get outcomes "merge_accepted" 0) (get outcomes "merge_rejected" 0))
             (count (get-in final [:merges-performed :ancestors])))
          "every evaluated merge is remembered so it is not drawn again"))))

(deftest the-merge-counters-move-as-the-library-moves-them
  (doseq [[run-name {:keys [replay]}] @replays
          {:keys [iteration state after]} (:steps replay)
          :let [outcome (get iteration "outcome")
                label (str run-name " iteration " (get iteration "iteration"))]]
    (case outcome
      "reflective_accepted"
      (do (is (true? (:last-iteration-found-new-program? after)) label)
          (is (= (inc (:merges-due state)) (:merges-due after)) label))
      "merge_accepted"
      (do (is (false? (:last-iteration-found-new-program? after)) label)
          (is (= (dec (:merges-due state)) (:merges-due after)) label)
          (is (= (inc (:merges-tested state)) (:merges-tested after)) label))
      "merge_rejected"
      (do (is (false? (:last-iteration-found-new-program? after)) label)
          (is (= (:merges-due state) (:merges-due after)) label)
          (is (= (:merges-tested state) (:merges-tested after)) label))
      (do (is (false? (:last-iteration-found-new-program? after)) label)
          (is (= (:merges-due state) (:merges-due after)) label)))))

(deftest the-best-program-is-the-one-the-library-reports
  (doseq [[run-name {:keys [run replay]}] @replays
          :let [state (:final-state replay)]]
    (is (= (get-in run ["final" "best_program_index"])
           (program-index state (logic/tree-best-candidate-id state)))
        (str run-name " best program"))
    (is (= (mapv double (get-in run ["final" "val_aggregate_scores"]))
           (mapv #(logic/candidate-aggregate state (:candidate-id %)) (programs-of state))))
    (is (= (get-in run ["final" "parents"])
           (mapv (fn [program] (mapv #(when % (program-index state %)) (:parent-ids program)))
                 (programs-of state)))
        (str run-name " lineage"))))

(deftest a-merged-child-takes-the-larger-rotation-pointer-of-its-parents
  (doseq [[run-name {:keys [replay]}] @replays
          {:keys [iteration after choice]} (:steps replay)
          :when (merge-iteration? iteration)
          :let [merged (logic/tree-candidate after (uuid-of (get-in @replays [run-name :run "run_id"])
                                                            (dec (get iteration "iteration"))))
                parents (map #(logic/tree-candidate after %) (:parent-ids choice))]]
    (is (= (apply max (map :rotation parents)) (:rotation merged))
        (str run-name " iteration " (get iteration "iteration")))
    (is (every? #(< (:rotation %) 2) (cons merged parents)) "pointers stay below the component count")))

(deftest the-runs-exercise-an-accepted-merge-a-rejected-merge-and-the-tie-break
  (doseq [[run-name {:keys [run]}] @replays
          :let [outcomes (frequencies (map #(get % "outcome") (get run "iterations")))]]
    (is (= 1 (get outcomes "merge_accepted")) run-name)
    (is (= 1 (get outcomes "merge_rejected")) run-name))
  (let [merges (for [it (get-in @replays ["c2_merge_seed16" :run "iterations"])
                     :when (merge-iteration? it)]
                 (get it "merge"))]
    (is (some #(= (first (get % "parent_average_scores")) (second (get % "parent_average_scores")))
              merges)
        "a merge of parents with equal averages")
    (is (some (fn [m] (some (fn [[_ r]] (and (not (get r "id1_equals_ancestor"))
                                             (not (get r "id2_equals_ancestor"))
                                             (not (get r "id1_equals_id2"))))
                            (get m "component_relations")))
              merges)
        "a component both parents changed differently")))
