(ns ai.obney.orc.ontology.fs2-evidence-fact-share-gather-test
  "FS-2 (spec invariant BoundedReflectionEvidence) — the evidence fact share
   through the PRODUCTION gatherer, on a store-backed target whose window facts
   alone exceed the evidence budget.

   Runs are real: a code workflow is executed through `orc/execute`, so every
   completion carries the value log's pointers; judge scores are real
   `:evaluation/record-judge-score` commands.

   Spec text, VERBATIM: \"When the facts and the chosen runs together exceed
   the budget, the facts take at most the evidence fact share of it, half
   unless the tenant sets another share from 0 to 1, and the chosen runs are
   guaranteed the rest; space one side leaves unused goes to the other.\"
   TreeSummariesAreSwitchedOnPerWorkflow: \"A narrowed chosen run carries only
   the values it keeps; its facts are already in the window.\""
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.orc-service.interface :as orc]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

(defn answer
  "The code node: echoes the question as the answer, or fails when the question
   begins with FAIL."
  [{:keys [inputs]}]
  (let [q (:question inputs)]
    (when (str/starts-with? q "FAIL")
      (throw (ex-info "fs2 recorded failure message" {})))
    {:answer (str "OUT " q)}))

(def ^:private reply
  {:capabilities ["c"] :strengths [] :weaknesses []
   :representative-uses ["u"] :avoid-when ["a"] :summary "s"})

(defn- create-context [provider]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/fs2-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        base-ctx {:event-store event-store :cache cache :tenant-id (random-uuid)
                  :event-pubsub ps
                  :llm-provider provider
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                        :handler-fn handler-fn :context base-ctx})))
                              {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defn- cmd! [ctx command]
  (cp/process-command
    (assoc ctx :command (assoc command
                               :command/id (random-uuid)
                               :command/timestamp (time/now)))))

(defn- quiet-thresholds!
  "Raise every target type's automatic consolidation threshold out of reach, so
   no consolidation runs but the one the test gathers evidence for."
  [ctx]
  (doseq [target-type [:node-type :node-instance :tree-fingerprint :tree-class]]
    (cmd! ctx {:command/name :living-description/set-consolidation-threshold
               :target-type target-type :threshold 1000000})))

(defmacro ^:private with-ctx [[ctx] & body]
  `(let [provider# (keyword (str "fs2-" (random-uuid)))
         _# (llm/register-provider! provider# {:provider :scripted :reply-fn (fn [_#] reply)})
         ~ctx (create-context provider#)]
     (try (quiet-thresholds! ~ctx) ~@body (finally (stop-context ~ctx)))))

(def ^:private simple-workflow
  (orc/workflow "fs2-simple"
    (orc/blackboard {:question :string :answer :string})
    (orc/code "answer-it" :fn "ai.obney.orc.ontology.fs2-evidence-fact-share-gather-test/answer"
              :reads [:question] :writes [:answer])))

(defn- long-text
  "A distinctive value of about `n` chars that starts and ends with a marker, so
   a cut value is detectable at both ends."
  [marker n]
  (str marker " " (apply str (repeat (quot n 12) "alpha-bravo-1 ")) marker "-END"))

(defn- seed-run! [ctx sheet-id question score]
  (let [result (orc/execute ctx sheet-id {:question question})
        node-id (:node-id (first (:node-trace result)))]
    (when score
      (cmd! ctx {:command/name :evaluation/record-judge-score
                 :sheet-id sheet-id :node-id node-id :tick-id (:trace-id result)
                 :judge-name "outcome" :judge-config {} :score score
                 :feedback (str "fs2 judge feedback for score " score)
                 :dimensions []}))
    (:trace-id result)))

(def ^:private budget 12000)
(def ^:private workflow-budget
  "A tree summary's prompt spends more of the budget before any evidence."
  20000)
(def ^:private padding-runs 40)

(defn- seed-big-target!
  "Many unscored runs, then the three runs the selection chooses, the newest:
   one failed, the lowest scored, the highest scored. Their facts alone exceed
   the budget."
  [ctx budget]
  (cmd! ctx {:command/name :living-description/set-learning-run-selection
             :failed 1 :lowest-scored 1 :highest-scored 1})
  (cmd! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens budget})
  (let [sheet-id (orc/build-workflow! ctx simple-workflow)]
    (doseq [i (range padding-runs)]
      (seed-run! ctx sheet-id (str "padding question number " i) nil))
    {:failed (seed-run! ctx sheet-id (long-text "FAIL-CHOSEN" 700) nil)
     :low (seed-run! ctx sheet-id (long-text "LOW-CHOSEN" 700) 0.1)
     :high (seed-run! ctx sheet-id (long-text "HIGH-CHOSEN" 700) 0.9)}))

(defn- await-pred [f timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (or (f)
          (when (< (System/currentTimeMillis) deadline)
            (Thread/sleep 50)
            (recur))))))

(deftest a-window-whose-facts-exceed-the-budget-still-sends-its-chosen-runs
  (with-ctx [ctx]
    (seed-big-target! ctx budget)
    (let [ev (processors/gather-learning-evidence ctx :node-type :leaf)
          runs (:learning-runs ev)
          window-ticks (set (map :tick-id (:recent-events ev)))
          [entry :as entries] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf)]
      (is (= #{:failed :lowest-scored :highest-scored} (set (map :class runs)))
          "the three chosen runs are sent")
      (testing "their recorded values are verbatim and complete"
        (doseq [marker ["FAIL-CHOSEN" "LOW-CHOSEN" "HIGH-CHOSEN"]]
          (is (str/includes? (pr-str runs) (str marker "-END")) marker)))
      (testing "every chosen run's facts are in the window sent"
        (is (every? #(contains? window-ticks (get-in % [:run :tick-id])) runs)))
      (testing "the window was cut: older runs' facts are left out and counted"
        (is (< (count (:recent-events ev)) (+ padding-runs 3)))
        (is (= 1 (count entries)))
        (is (= (- (+ padding-runs 3) (count (:recent-events ev))) (:excluded-count entry)))
        (is (= 3 (:chosen-runs-included entry)))
        (is (= 0 (:chosen-runs-excluded entry))))
      (testing "the whole fits the budget"
        (is (<= (:predicted-prompt-tokens ev) budget))
        (is (= budget (:budget-tokens ev)))))))

(deftest the-tenants-share-is-the-one-the-gatherer-uses
  (with-ctx [ctx]
    (seed-big-target! ctx budget)
    (cmd! ctx {:command/name :living-description/set-evidence-fact-share :share 1})
    (is (await-pred #(= 1 (ontology/get-evidence-fact-share ctx)) 5000))
    (let [ev (processors/gather-learning-evidence ctx :node-type :leaf)
          [entry] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf)]
      (testing "a share of 1 is facts first: the facts fill the budget and no chosen run fits"
        (is (empty? (:learning-runs ev)))
        (is (= 3 (:chosen-runs-excluded entry)))
        (is (= 3 (count (:excluded-runs ev)))))
      (testing "the window is the newest suffix that fits the whole budget"
        (is (< (count (:recent-events ev)) (+ padding-runs 3)))))
    (cmd! ctx {:command/name :living-description/set-evidence-fact-share :share 0.5})
    (is (await-pred #(= 0.5 (ontology/get-evidence-fact-share ctx)) 5000))
    (let [ev (processors/gather-learning-evidence ctx :node-type :leaf)]
      (is (= 3 (count (:learning-runs ev))) "the share moved to half: the runs are sent"))))

(deftest a-workflow-window-reads-each-run-once-and-still-sends-its-chosen-runs
  (let [examined (atom [])]
    (with-ctx [ctx]
      (let [ctx (assoc ctx :on-workflow-run-examined #(swap! examined conj %))]
        (seed-big-target! ctx workflow-budget)
        (let [sheet-id (first (into [] (comp (map :sheet-id) (distinct))
                                    (es/read (:event-store ctx) {:types #{:sheet/node-execution-completed}
                                                                 :tenant-id (:tenant-id ctx)})))]
          (reset! examined [])
          (let [ev (processors/gather-learning-evidence ctx :workflow sheet-id)
                window-ticks (set (map :tick-id (:recent-events ev)))]
            (is (= #{:failed :lowest-scored :highest-scored} (set (map :class (:learning-runs ev)))))
            (is (every? #(contains? window-ticks (get-in % [:run :tick-id])) (:learning-runs ev))
                "every chosen run's facts are in the window sent")
            (is (< (count (:recent-events ev)) (+ padding-runs 3)))
            (is (= (count @examined) (count (distinct @examined)))
                "no run is read twice, though the window is selected twice")
            (is (<= (:predicted-prompt-tokens ev) workflow-budget))))))))

(deftest a-chosen-run-older-than-the-capped-facts-is-sent-with-its-facts
  (with-ctx [ctx]
    (cmd! ctx {:command/name :living-description/set-learning-run-selection
               :failed 1 :lowest-scored 1 :highest-scored 1})
    (cmd! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens budget})
    (let [sheet-id (orc/build-workflow! ctx simple-workflow)
          pad! (fn [prefix n] (mapv #(seed-run! ctx sheet-id (str prefix " " %) nil) (range n)))
          early (pad! "early padding" 18)
          failed (seed-run! ctx sheet-id (long-text "FAIL-OLD" 700) nil)
          late (pad! "late padding" 12)
          low (seed-run! ctx sheet-id (long-text "LOW-NEW" 700) 0.1)
          high (seed-run! ctx sheet-id (long-text "HIGH-NEW" 700) 0.9)
          order (vec (concat early [failed] late [low high]))
          ev (processors/gather-learning-evidence ctx :node-type :leaf)
          sent-ticks (mapv :tick-id (:recent-events ev))
          [entry] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf)]
      (is (= #{:failed :lowest-scored :highest-scored} (set (map :class (:learning-runs ev)))))
      (is (str/includes? (pr-str (:learning-runs ev)) "FAIL-OLD-END"))
      (is (every? (set sent-ticks) [failed low high]) "each chosen run's facts are sent")
      (is (= sent-ticks (filterv (set sent-ticks) order)) "in chronological order")
      (is (= (- (count order) (count sent-ticks)) (:excluded-count entry)))
      (is (<= (:predicted-prompt-tokens ev) budget)))))
