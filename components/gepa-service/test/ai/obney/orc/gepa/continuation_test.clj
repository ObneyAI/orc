(ns ai.obney.orc.gepa.continuation-test
  "Generated from specs/gepa.allium: ExactContinuation,
   InheritedScoresOnlyForTheSameEvidence and ContinuesFromEarlierRuntimeRuns.
   Every test drives the public gepa/optimize!, ORC's own
   recovery or gepa/resume!, and reads GEPA's events and read model back. The
   target model and the proposal step are a scripted provider whose reply is
   computed from the request: the instruction LEVEL-k answers question n
   correctly when k >= n, and a proposal raises the level by one. The metric is
   a deterministic custom function with a stable identity."
  (:require [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.gepa.tree-recovery-test :as recovery]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

;; =============================================================================
;; Fixtures
;; =============================================================================

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- proposal-request? [text]
  (str/includes? text "write a new instruction"))

(defn- level-of [text]
  (some->> (re-seq #"LEVEL-(\d+)" text) (map (comp parse-long second)) (reduce max)))

(defn- question-of [text]
  (some-> (re-find #"(?:question|shifted): (\d+)" text) second parse-long))

(defn- level-reply [world]
  (fn [request]
    (let [text (request-text request)]
      (if (proposal-request? text)
        (let [n (swap! (:proposals world) inc)]
          (recovery/park! world {:kind :proposal :n n})
          {:reasoning "Raise the level."
           :new-instruction (str "Answer the question. LEVEL-" (inc (level-of text)))})
        (let [call (swap! (:target-calls world) inc)
              question (question-of text)]
          (recovery/park! world {:kind :target :n call :question question})
          {:answer (if (>= (level-of text) question) "right" "wrong")})))))

(defn- level-workflow
  ([] (level-workflow "Answer the question. LEVEL-0"))
  ([instruction]
   (sheet/workflow "continuation-level"
     (sheet/blackboard {:question :string :answer :string})
     (sheet/llm "answer" :instruction instruction :reads [:question] :writes [:answer]))))

(defn shift-fn [{:keys [inputs]}]
  {:shifted (str (+ 3 (parse-long (str (:question inputs)))))})

(defn- shifted-workflow []
  (sheet/workflow "continuation-level"
    (sheet/blackboard {:question :string :shifted :string :answer :string})
    (sheet/sequence "root"
      (sheet/code "shift" :fn "ai.obney.orc.gepa.continuation-test/shift-fn"
                  :reads [:question] :writes [:shifted])
      (sheet/llm "answer" :instruction "Answer the question. LEVEL-0"
                 :reads [:shifted] :writes [:answer]))))

(defn- example [n] {"question" (str n)})

(defn- level-metric [world]
  (fn [input output]
    (let [total (reduce + (vals (swap! (:metric-calls world) update (get input "question")
                                       (fnil inc 0))))
          fail-at @(:fail-at world)]
      (when (= fail-at total)
        (throw (ex-info "scripted metric failure" {:total total})))
      {:score (if (= "right" (str (or (:answer output) (get output "answer")))) 1.0 0.0)
       :feedback (str "the assistant said " (or (:answer output) (get output "answer")))})))

(def ^:private level-fixture
  {:workflow level-workflow
   :trainset (mapv example (range 1 9))
   :valset (mapv example (range 1 9))
   :reply level-reply
   :metric level-metric
   :config {:seed 7}})

(defn- merge-reply [world]
  (fn [request]
    (let [text (request-text request)]
      (if (proposal-request? text)
        (do (swap! (:proposals world) inc)
            {:reasoning "Switch the marker on."
             :new-instruction (cond
                                (str/includes? text "A-OFF") "Part A. A-ON"
                                (str/includes? text "B-OFF") "Part B. B-ON"
                                (str/includes? text "A-ON") "Part A. A-ON again"
                                :else "Part B. B-ON again")})
        (do (swap! (:target-calls world) inc)
            (if (str/includes? text "Part A")
              {:part-a (if (str/includes? text "A-ON") "on" "off")}
              {:part-b (if (str/includes? text "B-ON") "on" "off")}))))))

(defn- merge-metric [world]
  (fn [input output]
    (swap! (:metric-calls world) update (get input "question") (fnil inc 0))
    (let [a (= "on" (:part-a output))
          b (= "on" (:part-b output))
          score (case (get input "kind")
                  "p" (cond (and a b) 1.0 a 1.0 :else 0.5)
                  "q" (cond (and a b) 1.0 b 1.0 :else 0.5)
                  "r" (if (or a b) 0.5 1.0))]
      {:score score :feedback (str "kind " (get input "kind"))})))

(def ^:private merge-fixture
  {:workflow (fn []
               (sheet/workflow "continuation-merge"
                 (sheet/blackboard {:question :string :part-a :string :part-b :string})
                 (sheet/sequence "target"
                   (sheet/llm "part-a" :instruction "Part A. A-OFF"
                              :reads [:question] :writes [:part-a])
                   (sheet/llm "part-b" :instruction "Part B. B-OFF"
                              :reads [:question] :writes [:part-b]))))
   :trainset (vec (map-indexed (fn [i kind] {"question" (str i) "kind" kind})
                               ["p" "q" "r" "p" "q" "r" "p" "q" "r"]))
   :valset (vec (map-indexed (fn [i kind] {"question" (str i) "kind" kind})
                             ["p" "q" "r" "p" "q" "r"]))
   :reply merge-reply
   :metric merge-metric
   :config {:seed 3 :use-merge true :max-merge-invocations 5}})

;; =============================================================================
;; Harness
;; =============================================================================

(defn- new-world []
  (assoc (recovery/new-world) :fail-at (atom nil)))

(defn- start-context [world fixture & [extra]]
  (let [provider (keyword (str "gepa-continuation-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn ((:reply fixture) world)})
    (h/create-async-test-context
      {:context (merge {:llm-provider provider :orc/instance-id (random-uuid)} extra)})))

(defn- with-world* [fixture f]
  (let [world (new-world)
        ctx (start-context world fixture)]
    (try
      (f world ctx (sheet/build-workflow! ctx ((:workflow fixture))))
      (finally (h/stop-async-context ctx)))))

(defn- run!
  "One optimization of the workflow. Anything passed beside :budget is an
   option of optimize!; an option given overrides the fixture's."
  [ctx world fixture sheet-id {:keys [budget config] :or {budget 30} :as extra}]
  (gepa/optimize!
    ctx (merge {:sheet-id sheet-id
                :trainset (:trainset fixture)
                :valset (:valset fixture)
                :metric-fn ((:metric fixture) world)
                :metric-id "continuation/metric"
                :block? true
                :timeout-ms 240000}
               (dissoc extra :budget :config)
               {:config (merge {:max-metric-calls budget :reflection-minibatch-size 3
                                :parallel 4}
                               (:config fixture)
                               config)})))

(defn- run-events [ctx optimization-id]
  (filterv #(= optimization-id (:optimization-id %)) (h/read-all-events ctx)))

(defn- of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- state-of [ctx optimization-id]
  (rm/get-tree-state ctx optimization-id))

(defn- counters [world]
  {:target-calls @(:target-calls world)
   :proposals @(:proposals world)
   :metric-invocations (reduce + (vals @(:metric-calls world)))})

(defn- rounds-decided [state]
  (+ (:round-offset state 0) (count (:rounds state))))

(defn- carried-view
  "What a run carries from the run it continues, as one run's state."
  [state]
  (-> (select-keys state [:candidates :valset-scores :frontier :random-state :sampler
                          :merges-due :merges-tested :last-iteration-found-new-program?
                          :merges-performed])
      (assoc :rounds-decided (rounds-decided state)
             :metric-calls-spent (+ (:carried-metric-calls state 0) (:metric-calls state 0)))))

(defn- start-view
  "A run's state before it decided or scored anything of its own."
  [ctx optimization-id]
  (carried-view
    (reduce logic/tree-state nil
            (filter #(contains? #{:gepa/optimization-started :gepa/datasets-stored
                                  :gepa/run-continued} (:event/type %))
                    (run-events ctx optimization-id)))))

(defn- signature
  "What a chain of runs ended in, without the ids that differ between runs:
   candidates with their ancestry by position, every round's choices and
   outcome, the frontier, scores, random stream, merge counters and the winner."
  [ctx optimization-ids]
  (let [final (state-of ctx (last optimization-ids))
        index-of (into {} (map-indexed (fn [i c] [(:candidate-id c) i])) (:candidates final))
        ix #(get index-of %)
        events (into [] (mapcat #(run-events ctx %)) optimization-ids)
        rounds (sort-by :round-index (of-type events :gepa/round-started))
        settled (sort-by :round-index (of-type events :gepa/round-settled))
        best (logic/tree-best-candidate-id final)]
    {:candidates (mapv (fn [c] {:instructions (:instructions c)
                                :parents (mapv ix (:parent-ids c))
                                :generation (:generation c)
                                :rotation (:rotation c)})
                       (:candidates final))
     :rounds (mapv (fn [e]
                     (-> (select-keys e [:round-index :kind :component :merge-attempted?])
                         (assoc :parent (ix (:parent-id e))
                                :parents (mapv ix (:parent-ids e))
                                :ancestor (ix (:ancestor-id e))
                                :taken (mapv (fn [c] [(:component c) (ix (:candidate-id c))])
                                             (:components e))
                                :minibatch (mapv :index (:minibatch e))
                                :subsample (mapv :index (:subsample e))
                                :stream (hash (:random-state e)))))
                   rounds)
     :settled (mapv (fn [e] (-> (select-keys e [:round-index :outcome :kind :perfect?
                                                :reached-reflection?])
                                (assoc :child (ix (:child-id e)))))
                    settled)
     :frontier (into (sorted-map)
                     (map (fn [[i {:keys [score candidate-ids]}]]
                            [i {:score score :ids (mapv ix candidate-ids)}]))
                     (:frontier final))
     :valset-scores (into (sorted-map)
                          (map (fn [[id scores]] [(ix id) (into (sorted-map) scores)]))
                          (:valset-scores final))
     :stream (hash (:random-state final))
     :sampler (:sampler final)
     :merges {:due (:merges-due final) :tested (:merges-tested final)
              :found? (:last-iteration-found-new-program? final)
              :performed {:ancestors (mapv #(mapv ix %) (get-in final [:merges-performed :ancestors]))
                          :descriptions (mapv (fn [[a b taken]] [(ix a) (ix b) (mapv ix taken)])
                                              (get-in final [:merges-performed :descriptions]))}}
     :totals {:rounds (rounds-decided final)
              :metric-calls (+ (:carried-metric-calls final 0) (:metric-calls final))}
     :best {:index (ix best) :instructions (:instructions (logic/tree-candidate final best))}}))

(defn- chain!
  "Run the budgets in turn on one workflow, each continuing the one before."
  [fixture budgets]
  (with-world* fixture
    (fn [world ctx sheet-id]
      (let [results (mapv (fn [budget] (run! ctx world fixture sheet-id {:budget budget})) budgets)
            ids (mapv :optimization-id results)]
        {:statuses (mapv :status results)
         :ids ids
         :signature (signature ctx ids)
         :finals (mapv #(carried-view (state-of ctx %)) ids)
         :starts (mapv #(start-view ctx %) (rest ids))
         :continues (mapv #(get-in (state-of ctx %) [:continuation :continues]) ids)
         :debts (mapv #(:budget-debt (state-of ctx %) 0) ids)
         :own-calls (mapv #(:metric-calls (state-of ctx %)) ids)
         :counters (counters world)}))))

(def ^:private single-level-120 (delay (chain! level-fixture [120])))
(def ^:private single-merge-120 (delay (chain! merge-fixture [120])))

(defn- assert-chain-equals-single [single chain]
  (is (every? #{:completed} (:statuses single)) (pr-str (:statuses single)))
  (is (every? #{:completed} (:statuses chain)) (pr-str (:statuses chain)))
  (is (= (:signature single) (:signature chain))
      "the chain ended in the state one run of the total budget ends in")
  (is (= (:counters single) (:counters chain))
      "the chain called the target, the proposal step and the metric as often as one run")
  (is (= (:continues chain) (into [nil] (butlast (:ids chain))))
      "each run continued the run before it")
  (doseq [[earlier later] (map vector (:finals chain) (:starts chain))]
    (is (= earlier later) "a continuing run starts from exactly the state the earlier run ended in"))
  (println "CONTINUATION-COUNTS"
           (pr-str {:runs (count (:ids chain))
                    :candidates (count (get-in chain [:signature :candidates]))
                    :rounds (count (get-in chain [:signature :rounds]))
                    :merge-rounds (count (filter #(= :merge (:kind %))
                                                 (get-in chain [:signature :rounds])))
                    :metric-calls (get-in chain [:signature :totals :metric-calls])
                    :own-calls (:own-calls chain) :debts (:debts chain)
                    :counters (:counters chain)})))

;; =============================================================================
;; ExactContinuation
;; =============================================================================

(deftest four-runs-of-30-make-the-choices-of-one-run-of-120
  (let [single @single-level-120
        chain (chain! level-fixture [30 30 30 30])]
    (is (< 6 (count (get-in single [:signature :rounds]))) "the run is long enough to compare")
    (assert-chain-equals-single single chain)))

(deftest two-runs-of-60-make-the-choices-of-one-run-of-120
  (assert-chain-equals-single @single-level-120 (chain! level-fixture [60 60])))

(deftest a-merge-enabled-chain-makes-the-merges-of-one-run
  (let [single @single-merge-120
        chain (chain! merge-fixture [30 30 30 30])]
    (is (seq (filter #(= :merge (:kind %)) (get-in single [:signature :rounds])))
        "the run merges, so the chain has merge choices to match")
    (assert-chain-equals-single single chain)))

(deftest two-merge-enabled-runs-of-60-make-the-merges-of-one-run
  (assert-chain-equals-single @single-merge-120 (chain! merge-fixture [60 60])))

;; =============================================================================
;; InheritedScoresOnlyForTheSameEvidence
;; =============================================================================

(defn- expected-scores
  "The scores a candidate's instructions give on examples, by position."
  [instruction questions]
  (let [text (if (map? instruction) (get instruction "answer") instruction)]
    (mapv (fn [n] (if (>= (level-of text) n) 1.0 0.0)) questions)))

(defn- changed-valset
  "The validation set with its last two examples replaced by two new ones."
  []
  (-> (subvec (:valset level-fixture) 0 6) (conj (example 9) (example 10))))

(defn- program-scores [state]
  (into {} (map (fn [c] [(:candidate-id c)
                         [(:instructions c)
                          (into (sorted-map) (get-in state [:valset-scores (:candidate-id c)]))]]))
        (logic/evaluated-candidates state)))

(defn- carried-scored-events [ctx optimization-id]
  (filterv #(and (= :valset (:scope %)) (nil? (:round-index %)))
           (of-type (run-events ctx optimization-id) :gepa/candidate-scored)))

(deftest a-valset-that-gained-and-changed-examples-evaluates-only-those
  (with-world* level-fixture
    (fn [world ctx sheet-id]
      (let [first-run (run! ctx world level-fixture sheet-id {:budget 30})
            before (state-of ctx (:optimization-id first-run))
            programs (program-scores before)
            changed (changed-valset)
            invocations (:metric-invocations (counters world))
            second-run (run! ctx world level-fixture sheet-id {:budget 1 :valset changed})
            after (state-of ctx (:optimization-id second-run))]
        (is (= :completed (:status second-run)))
        (is (< 1 (count programs)) "the first run left several evaluated candidates")
        (is (= (* 2 (count programs)) (:metric-calls after))
            "one metric call per new or changed example for each carried candidate")
        (is (= (* 2 (count programs)) (- (:metric-invocations (counters world)) invocations))
            "the metric ran for those examples only")
        (doseq [[id [instructions scores]] programs]
          (is (= (select-keys scores [0 1 2 3 4 5]) (select-keys (get-in after [:valset-scores id]) [0 1 2 3 4 5]))
              "an unchanged example keeps the score recorded for it")
          (is (= (zipmap [6 7] (expected-scores instructions [9 10]))
                 (select-keys (get-in after [:valset-scores id]) [6 7]))
              "a changed example is scored on the changed example"))
        (is (= (count programs) (count (carried-scored-events ctx (:optimization-id second-run)))))
        (is (every? #(= #{6 7} (set (keys (:scores %)))) (carried-scored-events ctx (:optimization-id second-run))))
        (is (every? #(= #{6 7} (set (keys (:fingerprints %)))) (carried-scored-events ctx (:optimization-id second-run))))
        (is (empty? (of-type (run-events ctx (:optimization-id second-run)) :gepa/round-started)))
        (is (= (* 6 (count programs))
               (:reused-scores (:continuation after))))))))

(deftest a-reordered-valset-reuses-scores-by-example-never-by-position
  (with-world* level-fixture
    (fn [world ctx sheet-id]
      (let [first-run (run! ctx world level-fixture sheet-id {:budget 30})
            before (state-of ctx (:optimization-id first-run))
            programs (program-scores before)
            invocations (:metric-invocations (counters world))
            reordered (vec (reverse (:valset level-fixture)))
            second-run (run! ctx world level-fixture sheet-id {:budget 1 :valset reordered})
            after (state-of ctx (:optimization-id second-run))]
        (is (= :completed (:status second-run)))
        (is (zero? (:metric-calls after)) "no example is new, so nothing is charged")
        (is (= invocations (:metric-invocations (counters world))) "the metric did not run")
        (doseq [[id [instructions scores]] programs]
          (is (= (into (sorted-map) (map-indexed vector (reverse (vals scores))))
                 (into (sorted-map) (get-in after [:valset-scores id])))
              "each score moved with its example to the example's new position")
          (is (= (into (sorted-map) (map-indexed vector (expected-scores instructions (range 8 0 -1))))
                 (into (sorted-map) (get-in after [:valset-scores id])))))))))

(defn- charged-after-edit
  "Run 30, then a continuing run of budget 1 after `edit!`, which changes the
   workflow or the options of the second run."
  [edit second-options]
  (with-world* level-fixture
    (fn [world ctx sheet-id]
      (let [first-run (run! ctx world level-fixture sheet-id {:budget 30})
            before (state-of ctx (:optimization-id first-run))
            _ (edit ctx)
            invocations (:metric-invocations (counters world))
            second-run (run! ctx world level-fixture sheet-id (merge {:budget 1} second-options))
            after (state-of ctx (:optimization-id second-run))]
        {:programs (count (logic/evaluated-candidates before))
         :candidates-before (count (:candidates before))
         :candidates-after (count (:candidates after))
         :charged (:metric-calls after)
         :invocations (- (:metric-invocations (counters world)) invocations)
         :reused (:reused-scores (:continuation after))
         :continues (:continues (:continuation after))
         :first-id (:optimization-id first-run)
         :after after
         :scores (program-scores after)
         :status (:status second-run)}))))

(deftest an-edited-instruction-reuses-no-score
  (let [r (charged-after-edit
            (fn [ctx] (sheet/build-workflow! ctx (level-workflow "Answer the question carefully. LEVEL-1")))
            {})]
    (is (= :completed (:status r)))
    (is (= (:first-id r) (:continues r)) "the run still continues the earlier run")
    (is (zero? (:reused r)))
    (is (= (* 8 (inc (:programs r))) (:charged r))
        "every carried candidate and the edited workflow's own starting candidate are evaluated on the whole validation set")
    (is (= (:charged r) (:invocations r)))
    (is (= (inc (:candidates-before r)) (:candidates-after r))
        "the edited workflow's instruction is a starting candidate of the run")
    (doseq [[_ [instructions scores]] (:scores r)]
      (is (= (expected-scores instructions (range 1 9)) (vec (vals scores)))))))

(deftest an-edited-structure-reuses-no-score
  (let [r (charged-after-edit (fn [ctx] (sheet/build-workflow! ctx (shifted-workflow))) {})]
    (is (= :completed (:status r)))
    (is (zero? (:reused r)))
    (is (= (* 8 (:programs r)) (:charged r)))
    (is (= (:charged r) (:invocations r)))
    (doseq [[_ [instructions scores]] (:scores r)]
      (is (= (expected-scores instructions (range 4 12)) (vec (vals scores)))
          "the scores are those of the edited workflow"))))

(deftest a-different-metric-reuses-no-score
  (doseq [options [{:metric-id "continuation/another-metric"}
                   {:metric-revision "2"}]]
    (let [r (charged-after-edit (fn [_]) options)]
      (is (= :completed (:status r)) (pr-str options))
      (is (zero? (:reused r)) (pr-str options))
      (is (= (* 8 (:programs r)) (:charged r)) (pr-str options))
      (is (= (:charged r) (:invocations r)) (pr-str options)))))

(deftest the-same-evidence-reuses-every-score
  (let [r (charged-after-edit (fn [_]) {})]
    (is (= :completed (:status r)))
    (is (zero? (:charged r)))
    (is (zero? (:invocations r)))
    (is (= (* 8 (:programs r)) (:reused r)))))

;; =============================================================================
;; Choosing the run to continue
;; =============================================================================

(deftest the-switches-choose-what-a-run-continues
  (with-world* level-fixture
    (fn [world ctx sheet-id]
      (let [run (fn [extra] (:optimization-id (run! ctx world level-fixture sheet-id extra)))
            a (run {})
            b (run {})
            seeded-top (run {:inherit-from-previous false})
            seeded-config (run {:config {:inherit-from-previous false}})
            default (run {})
            named (run {:inherit-from a})
            named-text (run {:inherit-from (str b)})
            named-in-config (run {:config {:inherit-from a}})
            continues #(get-in (state-of ctx %) [:continuation :continues])]
        (is (nil? (continues a)) "a run with nothing to continue starts from the seed")
        (is (= a (continues b)))
        (is (nil? (continues seeded-top)) "the option beside the others turns continuation off")
        (is (nil? (continues seeded-config)) "so does the option inside :config")
        (is (= (signature ctx [a]) (signature ctx [seeded-top]))
            "a run that continues nothing makes the choices of a first run")
        (is (= (signature ctx [a]) (signature ctx [seeded-config])))
        (is (= seeded-config (continues default))
            "the default continues the latest completed run of the workflow")
        (is (= a (continues named)) "a named run is the one continued")
        (is (= b (continues named-text)) "the name may be given as text")
        (is (= a (continues named-in-config)))
        (is (= (rounds-decided (state-of ctx a)) (:round-offset (state-of ctx named)))
            "the named run's schedule position, not the latest run's, is carried")
        (is (= (count (:candidates (state-of ctx a)))
               (count (:candidates (reduce logic/tree-state nil
                                           (filter #(contains? #{:gepa/optimization-started
                                                                 :gepa/datasets-stored
                                                                 :gepa/run-continued}
                                                               (:event/type %))
                                                   (run-events ctx named)))))))))))

(deftest only-a-completed-run-is-continued-unless-a-failed-run-is-named
  (with-world* level-fixture
    (fn [world ctx sheet-id]
      (let [a (:optimization-id (run! ctx world level-fixture sheet-id {}))
            _ (reset! (:fail-at world) (+ 16 (:metric-invocations (counters world))))
            failed (run! ctx world level-fixture sheet-id {})
            f (:optimization-id failed)
            _ (reset! (:fail-at world) nil)
            fs (state-of ctx f)
            settled (count (of-type (run-events ctx f) :gepa/round-settled))
            abandoned (filter (fn [e] (not-any? #(= (:round-index e) (:round-index %))
                                                (of-type (run-events ctx f) :gepa/round-settled)))
                              (of-type (run-events ctx f) :gepa/round-started))
            default (:optimization-id (run! ctx world level-fixture sheet-id {:budget 1}))
            named (:optimization-id (run! ctx world level-fixture sheet-id {:budget 1 :inherit-from f}))
            ds (state-of ctx default)
            ns (state-of ctx named)]
        (is (= :failed (:status failed)) (pr-str (dissoc failed :best-candidate)))
        (is (= :failed (:status fs)))
        (is (pos? settled) "the failed run settled a round before it failed")
        (is (= 1 (count abandoned)) "and failed inside the next one")
        (is (= a (get-in ds [:continuation :continues])) "a failed run is not continued by default")
        (is (= f (get-in ns [:continuation :continues])) "a named failed run is continued")
        (is (= (+ (rounds-decided (state-of ctx a)) settled) (:round-offset ns))
            "from the point its last round settled, not from the round it failed inside")
        (is (not-any? #(= (logic/candidate-identity f (:round-index (first abandoned))) (:candidate-id %))
                      (:candidates ns))
            "nothing the abandoned round created is carried")
        (let [carried (filterv #(contains? (into #{} (map :candidate-id) (:candidates fs)) (:candidate-id %))
                               (:candidates ns))]
          (is (= carried (take (count carried) (:candidates fs)))
              "the candidates carried are the failed run's, in its order"))))))

;; =============================================================================
;; Crash recovery of a continuing run
;; =============================================================================

(defn- continuing-pair
  "A first run, then a continuing run on a valset with two new examples,
   uninterrupted."
  []
  (with-world* level-fixture
    (fn [world ctx sheet-id]
      (let [first-run (run! ctx world level-fixture sheet-id {:budget 30 :config {:parallel 1}})
            first-counters (counters world)
            second-run (run! ctx world level-fixture sheet-id
                             {:budget 30 :valset (changed-valset) :config {:parallel 1}})
            ids [(:optimization-id first-run) (:optimization-id second-run)]]
        {:first-counters first-counters
         :programs (count (logic/evaluated-candidates (state-of ctx (first ids))))
         :signature (signature ctx ids)
         :own-calls (:metric-calls (state-of ctx (second ids)))
         :counters (counters world)}))))

(defn- crash-continuing-run
  "Run 30, then a continuing run that is parked where `crash-at` names (a target
   call counted from the continuing run's first), crash, restart against the
   same store and let `recover!` finish it."
  [first-counters crash-at recover!]
  (let [world (new-world)
        ctx (start-context world level-fixture {:orc/execution-lease-ms 400})
        base (dissoc ctx :processors)
        recovered (atom nil)]
    (try
      (let [sheet-id (sheet/build-workflow! ctx (level-workflow))
            first-run (run! ctx world level-fixture sheet-id {:budget 30 :config {:parallel 1}})
            first-id (:optimization-id first-run)
            target-base @(:target-calls world)
            _ (reset! (:park-when world)
                      #(and (= :target (:kind %)) (= (+ target-base crash-at) (:n %))))
            started (run! ctx world level-fixture sheet-id
                          {:budget 30 :valset (changed-valset) :config {:parallel 1} :block? false})
            second-id (:optimization-id started)
            crashed (deref (:crashed world) 120000 ::never-reached)]
        (is (not= ::never-reached crashed) "the continuing run reached the crash point")
        (@#'recovery/crash! ctx)
        (reset! (:park-when world) nil)
        (let [revived (@#'recovery/restart base)]
          (reset! recovered revived)
          (let [stop (recover! revived second-id)]
            (try
              (let [status (recovery/await-status revived second-id #{:completed :failed} 120000)]
                {:status status
                 :signature (when (= :completed status) (signature revived [first-id second-id]))
                 :own-calls (:metric-calls (state-of revived second-id))
                 :counters (counters world)
                 :again (gepa/resume! revived second-id)
                 :signature-after (when (= :completed status) (signature revived [first-id second-id]))})
              (finally (when (fn? stop) (stop)))))))
      (finally
        (deliver (:gate world) ::released)
        (h/stop-async-context (or @recovered ctx))))))

(deftest a-continuing-run-that-crashes-resumes-to-the-uninterrupted-run
  (let [reference (continuing-pair)
        programs (:programs reference)]
    (is (< 1 programs))
    (doseq [[label crash-at]
            [["mid carried evaluation: the first new example of a carried candidate" 1]
             ["the last carried evaluation" (* 2 programs)]
             ["mid parent minibatch of the first round" (+ (* 2 programs) 2)]
             ["mid child evaluation of the first round" (+ (* 2 programs) 5)]]]
      (testing label
        (let [result (crash-continuing-run (:first-counters reference) crash-at
                                           (fn [revived optimization-id]
                                             (gepa/resume! revived optimization-id)
                                             nil))]
          (is (= :completed (:status result)))
          (is (= (:signature reference) (:signature result))
              "the resumed run ended in the uninterrupted run's state")
          (is (= (:own-calls reference) (:own-calls result)) "no metric call was charged twice")
          (is (= (:metric-invocations (:counters reference)) (:metric-invocations (:counters result)))
              "no completed grading call ran again")
          (is (= (:proposals (:counters reference)) (:proposals (:counters result))))
          (is (= (inc (:target-calls (:counters reference))) (:target-calls (:counters result)))
              "only the interrupted model call ran again")
          (is (= :already-terminal (:status (:again result))))
          (is (= (:signature result) (:signature-after result)))
          (println "CONTINUATION-CRASH"
                   (pr-str {:point label :own-calls (:own-calls result)
                            :reference-own-calls (:own-calls reference)
                            :counters (:counters result)})))))))

;; =============================================================================
;; ContinuesFromEarlierRuntimeRuns
;; =============================================================================

(def ^:private tenant #uuid "11111111-1111-1111-1111-111111111111")

(defn- copy-of-earlier-runtime-store
  "A copy of the committed store the earlier runtime wrote (see the README
   beside it), so the test never changes the committed file."
  []
  (let [dir (.toFile (java.nio.file.Files/createTempDirectory
                       "gepa-continuation" (make-array java.nio.file.attribute.FileAttribute 0)))
        copy (io/file dir "events.db")]
    (io/copy (io/file "components/gepa-service/test/resources/earlier_runtime_store/events.db") copy)
    (str copy)))

(defn- with-sqlite* [db provider f]
  (h/with-async-test-context
    [ctx {:event-store-conn {:type :sqlite :database-file db :maximum-pool-size 2}
          :context {:tenant-id tenant :llm-provider provider}}]
    (f ctx)))

(defn- legacy-evidence [events optimization-id]
  (let [mine (filterv #(= optimization-id (:optimization-id %)) events)
        evaluated (of-type mine :gepa/candidate-evaluated)]
    {:events mine
     :created (of-type mine :gepa/candidate-created)
     :traced (remove #(empty? (:trace-ids %)) evaluated)
     :unrecorded (filter #(empty? (:trace-ids %)) evaluated)
     :mutations (of-type mine :gepa/subsample-evaluated)}))

(defn- continue-in-new-process!
  "Open the store the earlier runtime wrote in a fresh context and run the tree
   runtime on its workflow, as a restarted process would."
  [db f]
  (let [world (new-world)
        provider (keyword (str "gepa-continuation-resumed-" (random-uuid)))
        _ (sheet/register-provider! provider {:provider :scripted :reply-fn ((:reply level-fixture) world)})]
    (with-sqlite* db provider
      (fn [ctx]
        (f ctx world (sheet/build-workflow! ctx (level-workflow)) (h/read-all-events ctx))))))

(deftest a-run-continues-an-optimization-the-earlier-runtime-recorded
  (let [db (copy-of-earlier-runtime-store)]
    (continue-in-new-process!
      db
      (fn [ctx world sheet-id events]
        (let [[a b] (mapv :optimization-id (of-type events :gepa/optimization-started))]
          (is (some #(= a (:optimization-id %)) (of-type events :gepa/optimization-completed))
              "the first run completed")
          (let [earlier (legacy-evidence events a)
                inheriting (legacy-evidence events b)
                latest (:optimization-id (last (of-type events :gepa/optimization-completed)))]
            (is (not-any? #(= :tree (get-in % [:config :runtime])) (of-type events :gepa/optimization-started))
                "both runs were recorded by the earlier runtime")
            (is (seq (:unrecorded inheriting))
                "the run that inherited candidates holds scores recorded without an execution of their own")
            (is (seq (:traced inheriting)) "and scores recorded by executions")
            (testing "a recorded evaluation links to the executions that produced it"
              (doseq [evaluation (:traced earlier)
                      :let [candidate (some #(when (= (:candidate-id evaluation) (:candidate-id %)) %)
                                            (:created earlier))]
                      trace-id (:trace-ids evaluation)
                      :let [tick (some #(when (and (= trace-id (:tick-id %)) (:execution-snapshot %)) %)
                                       (of-type events :sheet/tree-tick-started))]]
                (is (some? tick) "the trace id is a tick whose start recorded its workflow")
                (is (= (:instructions candidate) (:instructions tick))
                    "and the instructions it applied")))
            (testing "the latest completed run is continued, and every score it recorded is identified"
              (let [c (run! ctx world level-fixture sheet-id {:budget 1})
                    cs (state-of ctx (:optimization-id c))
                    cont (first (of-type (run-events ctx (:optimization-id c)) :gepa/run-continued))
                    source (legacy-evidence events latest)]
                (is (= :completed (:status c)) (pr-str (dissoc c :best-candidate)))
                (is (= latest (:continues (:continuation cs)))
                    "by default, the latest completed run is continued, whichever runtime recorded it")
                (is (= (* 8 (count (:unrecorded source)))
                       (transduce (comp (filter #(and (= :valset (:scope %))
                                                      (some (fn [c] (= (:candidate-id c) (:candidate-id %)))
                                                            (:created source))))
                                        (map :metric-calls))
                                  + 0 (of-type (run-events ctx (:optimization-id c)) :gepa/candidate-scored)))
                    "a score whose executions are found is identified; any other is evaluated again")
                (is (= :legacy (:continues-runtime (:continuation cs))))
                (is (= (count (:created source))
                       (count (filter (fn [candidate] (some #(= (:candidate-id %) (:candidate-id candidate))
                                                            (:created source)))
                                      (:candidates cs))))
                    "every candidate comes along")
                (is (= (* 8 (count (:traced source))) (:reused-scores (:continuation cs))))
                (is (= (mapv :parent-ids (:created source))
                       (mapv :parent-ids (take (count (:created source)) (:candidates cs))))
                    "with its ancestry")
                (is (= (mapv :instructions (:created source))
                       (mapv :instructions (take (count (:created source)) (:candidates cs)))))
                (is (nil? (:random-state cont)) "no seeded stream was recorded to carry")
                (is (nil? (:sampler cont)))
                (is (zero? (:round-offset cs)))
                (is (= (count (:mutations source)) (count (get-in cs [:continuation :history :mutations])))
                    "the mutation history is kept as evidence")
                (testing "the evidence is queryable"
                  (let [evidence (:query/result (gepa/get-continuation ctx (:optimization-id c)))
                        progress (:query/result (gepa/get-progress ctx (:optimization-id c)))]
                    (is (= latest (:continues evidence)))
                    (is (= :legacy (:continues-runtime evidence)))
                    (is (= (:reused-scores (:continuation cs)) (:reused-scores evidence)))
                    (is (= (:unidentified-scores (:continuation cs)) (:unidentified-scores evidence)))
                    (is (= (count (:carry-programs cs)) (:carried-candidates evidence)))
                    (is (= 0 (:carried-rounds evidence)))
                    (is (= (count (:mutations source)) (count (get-in evidence [:history :mutations])))
                        "every recorded subsample evaluation is a mutation of the history")
                    (is (= (count (of-type (:events source) :gepa/crossover-performed))
                           (count (get-in evidence [:history :merges]))))
                    (is (= latest (:continues progress)))))
                (testing "a run the earlier runtime recorded is not queried as a run of this runtime"
                  (doseq [result [(gepa/get-progress ctx latest)
                                  (gepa/get-population ctx latest)
                                  (gepa/get-pareto-frontier ctx latest)
                                  (gepa/get-continuation ctx latest)]]
                    (is (= :cognitect.anomalies/incorrect (:cognitect.anomalies/category result))
                        (pr-str result))
                    (is (str/includes? (str (:cognitect.anomalies/message result)) "earlier runtime"))))))
            (testing "a score whose workflow cannot be identified is evaluated again"
              (let [before (:metric-invocations (counters world))
                    c (run! ctx world level-fixture sheet-id {:budget 1 :inherit-from b})
                    cs (state-of ctx (:optimization-id c))
                    unrecorded (count (:unrecorded inheriting))]
                (is (= :completed (:status c)) (pr-str (dissoc c :best-candidate)))
                (is (= b (:continues (:continuation cs))))
                (is (pos? unrecorded))
                (is (= (* 8 unrecorded) (:metric-calls cs)) "only the unidentified scores are charged")
                (is (= (* 8 unrecorded) (- (:metric-invocations (counters world)) before)))
                (is (= (* 8 unrecorded) (:unidentified-scores (:continuation cs))))
                (is (= (* 8 (count (:traced inheriting))) (:reused-scores (:continuation cs))))
                (doseq [evaluation (:traced inheriting)]
                  (is (= (zipmap (range) (:scores evaluation))
                         (get-in cs [:valset-scores (:candidate-id evaluation)]))
                      "an identified score is the one the earlier run recorded"))
                (doseq [evaluation (:unrecorded inheriting)
                        :let [candidate (logic/tree-candidate cs (:candidate-id evaluation))]]
                  (is (= (zipmap (range) (expected-scores (get-in candidate [:instructions "answer"])
                                                          (range 1 9)))
                         (get-in cs [:valset-scores (:candidate-id evaluation)]))
                      "the score evaluated again is the candidate's score on the example"))
                (let [d (run! ctx world level-fixture sheet-id {:budget 30 :inherit-from (:optimization-id c)})
                      first-round (first (sort-by :round-index
                                                  (of-type (run-events ctx (:optimization-id d))
                                                           :gepa/round-started)))]
                  (is (= :completed (:status d)))
                  (is (zero? (:round-index first-round))
                      "the run continuing it decides its rounds from the start of its own schedule")
                  (is (= 0 (get-in first-round [:sampler :epoch]))))))))))))
