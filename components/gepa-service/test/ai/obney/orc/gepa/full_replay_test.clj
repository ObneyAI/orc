(ns ai.obney.orc.gepa.full-replay-test
  "Generated from specs/gepa.allium (SeededChoicesMatchTheReference,
   RoundRobinComponents, CommonAncestorCrossover, MergeAcceptance,
   OneMutationRoundAtATime, FailedProposalSkipsTheRound): each golden run of the
   Python gepa 0.1.4 library (components/gepa-service/test/resources/gepa_reference,
   recorded by development/gepa_reference) is replayed end to end through the
   public gepa/optimize! on a workflow of two model steps, `planner` and `writer`.
   The target steps answer from the instruction text their request carries, the
   proposal step answers from the golden's scripted reflection responses in call
   order, and the metric is the task's keyword score with the library's feedback
   text. Every round, candidate, score, metric-call total and frontier entry that
   GEPA recorded is compared with what the library recorded.

   Differences by design, each compared in its ORC form:
   - The library hands its proposer one prompt string; ORC's proposal step reads
     the instruction and the examples block as two typed inputs. The examples are
     compared as the block the request carries, rendered from the library's
     recorded inputs, outputs and feedback. The library's one outputs string
     names both components' keywords; the two target steps write one key each, so
     the rendered outputs are those two values.
   - A candidate-scored event keys scores by dataset index, so a minibatch that
     repeats an example (padding) holds one score for it; the library's list
     holds that score once per position. Both are compared, and the repeated
     positions must agree.
   - The library numbers programs from 0 in acceptance order; ORC identifies
     candidates by id, and the replay numbers the evaluated ones in the order
     their validation scores were recorded."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [hato.client :as http]
            [litellm.router :as router]))

;; ---------------------------------------------------------------------------
;; The task
;; ---------------------------------------------------------------------------

(def ^:private vocabulary ["verify" "cite" "units" "round" "sign" "order"])
(def ^:private components ["planner" "writer"])

(defn- load-run [run-name]
  (json/parse-string
    (slurp (str "components/gepa-service/test/resources/gepa_reference/" run-name ".json"))))

(defn- tokens [text]
  (set (re-seq #"[a-z]+" (str/lower-case (str text)))))

(defn- covers
  "The vocabulary keywords an instruction contains, in vocabulary order."
  [instruction]
  (let [found (filterv (tokens instruction) vocabulary)]
    (if (seq found) (str/join ", " found) "(none)")))

(defn- covered [text]
  (if (= "(none)" text) #{} (set (str/split (str text) #", "))))

(defn- proposal-request? [text]
  (str/includes? text "Your task is to write a new instruction for the assistant."))

(defn- instruction-of
  "The instruction a target request opens with."
  [text]
  (second (re-find #"(?s)\A(.*?)\n*Your input fields are:" text)))

(defn- python-str
  "A score as the library's f-string prints it."
  [score]
  (str (double score)))

(defn- metric [input output]
  (let [needs (get input "needs")
        found (fn [component]
                (covered (or (get output (keyword (str component "-covers")))
                             (get output (str component "-covers")))))
        required (into {} (map (fn [c] [c (vec (get needs c []))])) components)
        total (reduce + (map count (vals required)))
        missing (into {} (map (fn [[c kws]] [c (vec (remove (found c) kws))])) required)
        present (- total (reduce + (map count (vals missing))))
        score (if (zero? total) 1.0 (/ (double present) total))]
    {:score score
     :feedback (if (= present total)
                 (str "All " total " required keywords are present (score " (python-str score) ").")
                 (str "Score " (python-str score) ". Missing required keywords - "
                      (str/join "; " (for [c components :when (seq (missing c))]
                                       (str c ": " (str/join ", " (missing c)))))
                      "."))}))

(defn- target-workflow [seed]
  (sheet/workflow (str "gepa-full-replay-" (random-uuid))
    (sheet/blackboard {:input :string :planner-covers :string :writer-covers :string})
    (sheet/sequence "task"
      (sheet/llm "planner" :instruction (get seed "planner") :reads [:input] :writes [:planner-covers])
      (sheet/llm "writer" :instruction (get seed "writer") :reads [:input] :writes [:writer-covers]))))

;; ---------------------------------------------------------------------------
;; The scripted provider
;; ---------------------------------------------------------------------------

(defn- calls-of
  "Every reflection call of the golden run in call order: its index, the
   iteration it belongs to, the library's scripted failure message (or nil) and,
   for the call that succeeded, the instruction the library took from it."
  [run]
  (vec (for [iteration (get run "iterations")
             call (get iteration "reflection_calls")
             :let [component (first (get iteration "component"))]]
         {:index (get call "call_index")
          :iteration (get iteration "iteration")
          :component component
          :prompt (get call "prompt")
          :error (get call "error")
          :extracted (when-not (get call "error")
                       (get-in iteration ["proposed_instruction" component]))})))

(defn- body-text [opts]
  (let [body (json/parse-string (:body opts) true)]
    (str/join "\n" (map (fn [{:keys [content]}]
                          (if (string? content) content (str/join "\n" (keep :text content))))
                        (:messages body)))))

(defn- completion [content]
  {:status 200
   :body {:id "r" :model "controlled/model"
          :choices [{:index 0 :finish_reason "stop"
                     :message {:role "assistant" :content (json/generate-string content)}}]
          :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}})

(defn- unavailable [message]
  {:status 503 :body (str "{\"error\":{\"message\":" (json/generate-string message) "}}")})

(defn- world
  "The transport the run's provider sends to. A target request is answered from
   the instruction it carries. A proposal request takes the next scripted
   reflection response: a scripted failure is a temporary provider failure,
   which the proposal step attempts once more, as the library retries a failed
   reflection once; any other response is the instruction the library took from
   it."
  [run provider-calls]
  (let [script (get-in run ["inputs" "scripted_reflection_responses"])
        calls (calls-of run)
        next-call (atom -1)]
    (fn [opts]
      (let [text (body-text opts)]
        (cond
          (proposal-request? text)
          (let [n (swap! next-call inc)
                call (nth calls n nil)
                entry (nth script n nil)]
            (swap! provider-calls conj {:index n :text text})
            (cond
              (nil? call) (unavailable (str "the library made no reflection call " n))
              (= "raise" (get entry "kind")) (unavailable (get entry "message"))
              :else (completion {"reasoning" "reasoned" "new-instruction" (:extracted call)})))

          (str/includes? text "\"planner-covers\"")
          (completion {"planner-covers" (covers (instruction-of text))})

          :else (completion {"writer-covers" (covers (instruction-of text))}))))))

;; ---------------------------------------------------------------------------
;; Running a golden run through optimize!
;; ---------------------------------------------------------------------------

(defn- config-of [kwargs]
  (cond-> {:seed (get kwargs "seed" 0)
           :max-metric-calls (get kwargs "max_metric_calls")
           :reflection-lm "controlled/model"}
    (contains? kwargs "use_merge") (assoc :use-merge (get kwargs "use_merge"))
    (contains? kwargs "max_merge_invocations") (assoc :max-merge-invocations (get kwargs "max_merge_invocations"))
    (contains? kwargs "skip_perfect_score") (assoc :skip-perfect-score (get kwargs "skip_perfect_score"))
    (contains? kwargs "reflection_minibatch_size")
    (assoc :reflection-minibatch-size (get kwargs "reflection_minibatch_size"))))

(defn- row [example]
  (select-keys example ["input" "needs"]))

(defn- run-golden [run]
  (let [inputs (get run "inputs")
        provider (keyword (str "gepa-full-replay-" (random-uuid)))
        provider-calls (atom [])
        transport (world run provider-calls)]
    (sheet/register-provider! provider {:provider :openrouter :model "controlled/model"
                                        :config {:api-key "synthetic-api-key-not-sent"}})
    (try
      (with-redefs [http/post (fn [_ opts] (future (transport opts)))]
        (h/with-async-test-context [ctx {:context {:llm-provider provider :tenant-id (random-uuid)}}]
          (let [sheet-id (sheet/build-workflow! ctx (target-workflow (get inputs "seed_candidate")))
                result (gepa/optimize! ctx {:sheet-id sheet-id
                                            :trainset (mapv row (get inputs "trainset"))
                                            :valset (mapv row (get inputs "valset"))
                                            :metric-fn metric
                                            :config (config-of (get inputs "optimize_kwargs"))
                                            :inherit-from-previous false
                                            :block? true
                                            :timeout-ms 900000})
                optimization-id (:optimization-id result)
                events (filterv #(and (= "gepa" (namespace (:event/type %)))
                                      (= optimization-id (:optimization-id %)))
                                (h/read-all-events ctx))]
            {:result result
             :events events
             :provider-calls @provider-calls
             :population (:query/result (gepa/get-population ctx optimization-id))
             :progress (:query/result (gepa/get-progress ctx optimization-id))
             :frontier (:query/result (gepa/get-pareto-frontier ctx optimization-id))
             :best (gepa/get-best-candidate ctx optimization-id)})))
      (finally (router/unregister! provider)))))

;; ---------------------------------------------------------------------------
;; Reading GEPA's record
;; ---------------------------------------------------------------------------

(defn- of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- programs
  "The evaluated candidates' ids in the order their validation scores were
   recorded: the library's program numbering."
  [events]
  (vec (distinct (map :candidate-id (filter #(= :valset (:scope %))
                                            (of-type events :gepa/candidate-scored))))))

(defn- scored [events round-index scope candidate-id]
  (first (filter #(and (= scope (:scope %))
                       (= candidate-id (:candidate-id %))
                       (= round-index (:round-index %)))
                 (of-type events :gepa/candidate-scored))))

(defn- by-position
  "The golden's list of scores by position, as ORC's index-keyed map: a repeated
   example must have one score."
  [ids scores]
  (let [pairs (map vector ids (map double scores))
        grouped (group-by first pairs)]
    {:map (into {} (map (fn [[id ps]] [id (second (first ps))])) grouped)
     :consistent? (every? (fn [[_ ps]] (= 1 (count (distinct (map second ps))))) grouped)}))

(defn- valset-vector [scores size]
  (mapv #(get scores %) (range size)))

;; ---------------------------------------------------------------------------
;; The examples a proposal request carries
;; ---------------------------------------------------------------------------

(defn- parse-outputs
  "The library's outputs string as the two keys the target's steps write."
  [text]
  (into {} (map (fn [part]
                  (let [[_ component kws] (re-matches #"(\w+) covers: (.*)" part)]
                    [(str component "-covers") kws])))
        (str/split text #"; ")))

(defn- expected-examples [dataset]
  (logic/format-reflective-examples
    (mapv (fn [record]
            {"Inputs" {"input" (get record "Inputs")}
             "Generated Outputs" (parse-outputs (get record "Generated Outputs"))
             "Feedback" (get record "Feedback")})
          dataset)))

(defn- request-parts [text]
  (let [[_ instruction examples] (re-find #"(?s)current-instruction: (.*?)\n\nexamples-with-feedback: (.*?)\n\nOutput contract" text)]
    {:instruction instruction :examples examples}))

;; ---------------------------------------------------------------------------
;; The replay
;; ---------------------------------------------------------------------------

(defn- compare-run [run-name]
  (let [run (load-run run-name)
        inputs (get run "inputs")
        valset-size (count (get inputs "valset"))
        {:keys [result events provider-calls population progress frontier best]} (run-golden run)
        programs (programs events)
        program-of (into {} (map-indexed (fn [i id] [id i])) programs)
        index-of (fn [id] (get program-of id))
        created (into {} (map (juxt :candidate-id identity)) (of-type events :gepa/candidate-created))
        started-of (into {} (map (juxt :round-index identity)) (of-type events :gepa/round-started))
        settled-of (into {} (map (juxt :round-index identity)) (of-type events :gepa/round-settled))
        golden-calls (calls-of run)
        by-call (into {} (map (juxt :index :iteration)) golden-calls)
        spent-after (let [scored-or-settled (filter #(#{:gepa/candidate-scored :gepa/round-settled} (:event/type %)) events)]
                      (loop [events scored-or-settled total 0 out {}]
                        (if-let [e (first events)]
                          (if (= :gepa/candidate-scored (:event/type e))
                            (recur (rest events) (+ total (:metric-calls e)) out)
                            (recur (rest events) total (assoc out (:round-index e) total)))
                          out)))
        label (fn [iteration & parts] (str/join " " (cons (str run-name " iteration " (get iteration "iteration")) parts)))]
    (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
    (is (= (count (get run "iterations")) (count (of-type events :gepa/round-settled)))
        (str run-name ": rounds"))
    (is (= (count golden-calls) (count provider-calls)) (str run-name ": reflection calls"))
    (doseq [iteration (get run "iterations")
            :let [round-index (dec (get iteration "iteration"))
                  started (get started-of round-index)
                  settled (get settled-of round-index)
                  outcome (get iteration "outcome")
                  merge? (contains? #{"merge_accepted" "merge_rejected"} outcome)
                  golden-merge (get iteration "merge")]]
      (is (some? started) (label iteration "round started"))
      (is (some? settled) (label iteration "round settled"))
      ;; the round kind and whether a merge was tried
      (is (= (if merge? :merge :reflective) (:kind started)) (label iteration "kind"))
      (is (= (some? golden-merge) (boolean (or (= :merge (:kind started)) (:merge-attempted? started))))
          (label iteration "a merge was invoked"))
      (is (= (:kind started) (:kind settled)) (label iteration "settled kind"))
      (is (= (get iteration "total_metric_calls_after") (get spent-after round-index))
          (label iteration "metric calls after the round"))
      (if merge?
        ;; ----- a merge round
        (let [child-id (:child-id settled)
              child (get created child-id)
              accepted? (= "merge_accepted" outcome)
              subsample (get golden-merge "subsample_ids")
              sub (scored events round-index :subsample child-id)
              full (some #(when (and (= child-id (:candidate-id %)) (= :valset (:scope %))) %)
                         (of-type events :gepa/candidate-scored))]
          (is (= [(get golden-merge "id1") (get golden-merge "id2")]
                 (mapv index-of (:parent-ids started)))
              (label iteration "merge pair"))
          (is (= (get golden-merge "ancestor") (index-of (:ancestor-id started))) (label iteration "ancestor"))
          (is (= subsample (mapv :index (:subsample started))) (label iteration "subsample ids"))
          (is (= [(mapv double (get golden-merge "id1_subsample_scores"))
                  (mapv double (get golden-merge "id2_subsample_scores"))]
                 (:parent-subsample-scores started))
              (label iteration "parents' subsample scores"))
          (is (= (get golden-merge "merged_candidate") (:instructions child))
              (label iteration "merged instructions"))
          (is (= (get golden-merge "merged_candidate")
                 (into {} (map (fn [{:keys [component candidate-id]}]
                                 [component (get-in created [candidate-id :instructions component])]))
                       (:components started)))
              (label iteration "each component comes from the parent the round named"))
          (is (= (:parent-ids started) (:parent-ids child)) (label iteration "merged candidate's parents"))
          (let [{golden-map :map consistent? :consistent?}
                (by-position subsample (get golden-merge "new_program_subsample_scores"))]
            (is consistent? (label iteration "subsample positions agree"))
            (is (= golden-map (:scores sub)) (label iteration "merged candidate's subsample scores"))
            (is (= (count subsample) (:metric-calls sub)) (label iteration "subsample metric calls")))
          (is (= (get golden-merge "accepted") accepted?) (label iteration "golden accepted flag"))
          (is (= (if accepted? :accepted :rejected) (:outcome settled)) (label iteration "merge outcome"))
          (is (= (some? full) accepted?) (label iteration "full evaluation only when accepted"))
          (when accepted?
            (is (= (mapv double (get-in iteration ["valset_evaluation" "scores_by_val_id"]))
                   (valset-vector (:scores full) valset-size))
                (label iteration "validation scores"))
            (is (= (get-in iteration ["valset_evaluation" "candidate_index"]) (index-of child-id))
                (label iteration "new program number"))))
        ;; ----- a reflective round
        (let [skipped? (some? (get iteration "skipped"))
              ids (get iteration "minibatch_ids")
              parent-id (:parent-id started)
              component (first (get iteration "component"))
              child-id (:child-id settled)
              child (get created child-id)
              parent-scores (by-position ids (get iteration "parent_minibatch_scores"))
              parent-event (scored events round-index :minibatch parent-id)
              child-event (scored events round-index :minibatch child-id)
              full (some #(when (and child-id (= child-id (:candidate-id %)) (= :valset (:scope %))) %)
                         (of-type events :gepa/candidate-scored))
              proposed? (contains? #{"reflective_accepted" "reflective_rejected"} outcome)
              accepted? (= "reflective_accepted" outcome)]
          (is (= (get-in iteration ["parent" "index"]) (index-of parent-id)) (label iteration "parent"))
          (is (= (get-in iteration ["parent" "candidate"]) (:instructions (get created parent-id)))
              (label iteration "parent's instructions"))
          (is (= ids (mapv :index (:minibatch started))) (label iteration "minibatch ids"))
          (when component
            (is (= component (:component started)) (label iteration "component")))
          (is (:consistent? parent-scores) (label iteration "minibatch positions agree"))
          (is (= (:map parent-scores) (:scores parent-event)) (label iteration "parent's minibatch scores"))
          (is (= (count ids) (:metric-calls parent-event)) (label iteration "parent's minibatch metric calls"))
          ;; the examples each proposal request carried
          (let [calls (filter #(= (get iteration "iteration") (:iteration %)) golden-calls)]
            (is (= (count calls)
                   (count (filter #(= (get iteration "iteration") (by-call (:index %))) provider-calls)))
                (label iteration "proposal requests"))
            (doseq [{call-index :index} calls
                    :let [{:keys [text]} (nth provider-calls call-index nil)
                          {:keys [instruction examples]} (request-parts (str text))]]
              (is (= (get-in iteration ["parent" "candidate" component]) instruction)
                  (label iteration "call" call-index "current instruction"))
              (is (= (expected-examples (get-in iteration ["reflective_dataset" component])) examples)
                  (label iteration "call" call-index "examples"))))
          (cond
            skipped?
            (do (is (= :skipped (:outcome settled)) (label iteration "skipped"))
                (is (true? (:perfect? settled)) (label iteration "perfect"))
                (is (nil? child-id) (label iteration "no child")))

            proposed?
            (let [{child-map :map consistent? :consistent?}
                  (by-position ids (get-in iteration ["child" "minibatch_scores"]))]
              (is (= (get-in iteration ["child" "candidate"]) (:instructions child))
                  (label iteration "child's instructions"))
              (is (= (get-in iteration ["proposed_instruction" component])
                     (get-in child [:instructions component]))
                  (label iteration "proposed instruction"))
              (is (= [parent-id] (:parent-ids child)) (label iteration "child's parent"))
              (is consistent? (label iteration "child's minibatch positions agree"))
              (is (= child-map (:scores child-event)) (label iteration "child's minibatch scores"))
              (is (= (count ids) (:metric-calls child-event)) (label iteration "child's minibatch metric calls"))
              (is (= (if accepted? :accepted :rejected) (:outcome settled)) (label iteration "outcome"))
              (is (= (some? full) accepted?) (label iteration "full evaluation only when accepted"))
              (when accepted?
                (is (= (mapv double (get-in iteration ["valset_evaluation" "scores_by_val_id"]))
                       (valset-vector (:scores full) valset-size))
                    (label iteration "validation scores"))
                (is (= (get-in iteration ["valset_evaluation" "candidate_index"]) (index-of child-id))
                    (label iteration "new program number"))))

            :else
            (do (is (= "reflection_failed_no_proposal" outcome) (label iteration "the only other outcome"))
                (is (= :skipped (:outcome settled)) (label iteration "no proposal settles skipped"))
                (is (false? (:perfect? settled)) (label iteration "not perfect"))
                (is (nil? child-id) (label iteration "no child")))))))
    ;; ----- the end of the run
    (let [final (get run "final")
          candidates (into {} (map (juxt :candidate-id identity)) (:candidates population))
          members (mapv candidates programs)]
      (is (= (get final "candidates") (mapv :instructions members)) (str run-name ": candidates"))
      (is (= (get final "parents")
             (mapv (fn [m] (mapv #(when % (index-of %)) (:parent-ids m))) members))
          (str run-name ": parents"))
      (is (= (mapv double (get final "val_aggregate_scores")) (mapv :aggregate-score members))
          (str run-name ": validation aggregate scores"))
      (is (= (mapv (fn [subscores] (mapv double subscores)) (get final "val_subscores"))
             (mapv #(valset-vector (:scores %) valset-size) members))
          (str run-name ": validation subscores"))
      (is (= (get final "best_program_index") (index-of (:candidate-id best))) (str run-name ": best program"))
      (is (= (get final "best_candidate") (:instructions best)) (str run-name ": best candidate"))
      (is (= (get final "best_candidate") (:instructions (:best-candidate result)))
          (str run-name ": best candidate returned"))
      (is (= (double (get final "best_val_aggregate_score")) (double (:best-score result)))
          (str run-name ": best score returned"))
      (is (= (get final "total_metric_calls") (get-in progress [:metric-calls :used]))
          (str run-name ": metric calls"))
      (is (= (get final "num_full_val_evals") (count programs)) (str run-name ": full validation evaluations"))
      (is (= (get final "per_val_instance_best_candidates")
             (mapv (fn [i] (vec (sort (map index-of (get-in frontier [:best-at i]))))) (range valset-size)))
          (str run-name ": the frontier per validation example, ties included"))
      (is (= (mapv (fn [i] (apply max (map #(double (nth % i)) (get final "val_subscores"))))
                   (range valset-size))
             (mapv #(double (get-in frontier [:max-scores %])) (range valset-size)))
          (str run-name ": best score per validation example")))))

(deftest a-defaults-seed-0-replays-the-library-run
  (compare-run "a_defaults_seed0"))

(deftest b-defaults-seed-1-replays-the-library-run
  (compare-run "b_defaults_seed1"))

(deftest c-merge-seed-0-replays-the-library-run
  (compare-run "c_merge_seed0"))

(deftest c2-merge-seed-16-replays-the-library-run
  (compare-run "c2_merge_seed16"))

(deftest d-no-skip-perfect-seed-0-replays-the-library-run
  (compare-run "d_no_skip_perfect_seed0"))

(deftest e-minibatch-2-seed-0-replays-the-library-run
  (compare-run "e_minibatch2_seed0"))

(deftest f-duplicate-rows-seed-0-replays-the-library-run
  (compare-run "f_duplicate_rows_seed0"))
