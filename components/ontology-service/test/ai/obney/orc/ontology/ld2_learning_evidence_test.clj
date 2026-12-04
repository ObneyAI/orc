(ns ai.obney.orc.ontology.ld2-learning-evidence-test
  "LD-2 (spec contract ClaimConsolidation) — the consolidation's learning
   evidence through the PRODUCTION path.

   Runs are real: a code workflow is executed through `orc/execute`, so every
   completion carries the value log's pointers (`:read-sources`,
   `:write-sources`) exactly as a production run does; judge scores are real
   `:evaluation/record-judge-score` commands; the consolidation is requested
   through `:living-description/request-consolidation` with `:on-demand? true`; the
   reflection model is the scripted provider, whose captured requests are the
   reflection's recorded inputs.

   Spec invariants, VERBATIM:
     ReflectionEvidenceUsesRecordedValues — \"Every run in a reflection's
     window contributes facts ... A few chosen runs, the lowest scored, the
     highest scored and the failed, contribute every node's recorded inputs
     and outputs in order, read verbatim from the store. A reflection
     describes patterns and causes; it never copies recorded data into a
     description.\"
     BoundedReflectionEvidence — \"... Every event excluded by the budget is
     OBSERVABLE ... A value is never cut short, and every narrowing and
     exclusion is recorded.\"

   The one hand-built event is the `:sheet/rlm-tree-execution-completed`
   bookend in the multi-node test: producing it for real needs a live
   researcher."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.orc-service.interface :as orc]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

(defn answer
  "The code node: echoes the question as the answer, or fails when the question
   begins with FAIL."
  [{:keys [inputs]}]
  (let [q (:question inputs)]
    (when (str/starts-with? q "FAIL")
      (throw (ex-info "ld2 recorded failure message" {})))
    {:answer (str "OUT " q)}))

(defn produce [{:keys [inputs]}] {:draft (str "DRAFT " (:question inputs))})
(defn side [{:keys [inputs]}] {:side (str "SIDE " (:question inputs) (:padding inputs))})
(defn finalize [{:keys [inputs]}] {:answer (str "FINAL " (:draft inputs))})

(def ^:private reply
  {:capabilities ["c"] :strengths [] :weaknesses []
   :representative-uses ["u"] :avoid-when ["a"] :summary "s"})

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/ld2-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        base-ctx (merge {:event-store event-store :cache cache :tenant-id (random-uuid)
                         :event-pubsub ps
                         :command-registry (cp/global-command-registry)
                         :query-registry (qp/global-query-registry)
                         ::cache-dir cache-dir}
                        overrides)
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

(defmacro ^:private with-ctx
  "Binds ctx to a fresh context whose reflection provider is a scripted provider
   named `provider` (a keyword bound in the body)."
  [[ctx provider & [overrides]] & body]
  `(let [~provider (keyword (str "ld2-" (random-uuid)))
         _# (llm/register-provider! ~provider {:provider :scripted :reply-fn (fn [_#] reply)})
         ~ctx (create-context (merge {:llm-provider ~provider} ~overrides))]
     (try (quiet-thresholds! ~ctx) ~@body (finally (stop-context ~ctx)))))

(defn- cmd! [ctx command]
  (cp/process-command
    (assoc ctx :command (assoc command
                               :command/id (random-uuid)
                               :command/timestamp (time/now)))))

(defn- quiet-thresholds!
  "Raise every target type's automatic consolidation threshold out of reach, so
   only the requested consolidation runs and the reflection's own node
   completions are not counted toward an automatic one."
  [ctx]
  (doseq [target-type [:node-type :node-instance :tree-fingerprint :tree-class]]
    (cmd! ctx {:command/name :living-description/set-consolidation-threshold
               :target-type target-type :threshold 1000000})))

(defn- await-pred [f timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (or (f)
          (when (< (System/currentTimeMillis) deadline)
            (Thread/sleep 50)
            (recur))))))

(def ^:private simple-workflow
  (orc/workflow "ld2-simple"
    (orc/blackboard {:question :string :answer :string})
    (orc/code "answer-it" :fn "ai.obney.orc.ontology.ld2-learning-evidence-test/answer"
              :reads [:question] :writes [:answer])))

(defn- seed-run!
  "Execute one real run; record a judge score against it when `score` is given.
   Returns {:sheet-id :tick-id :node-id :question}."
  [ctx sheet-id question score]
  (let [result (orc/execute ctx sheet-id {:question question})
        node-trace (first (:node-trace result))
        run {:sheet-id sheet-id :tick-id (:trace-id result)
             :node-id (:node-id node-trace) :question question}]
    (when score
      (cmd! ctx {:command/name :evaluation/record-judge-score
                 :sheet-id sheet-id :node-id (:node-id run) :tick-id (:tick-id run)
                 :judge-name "outcome" :judge-config {} :score score
                 :feedback (str "ld2 judge feedback for score " score)
                 :dimensions []}))
    run))

(defn- long-text
  "A distinctive value of about `n` chars made only of letters, digits, spaces
   and hyphens, so every renderer carries it verbatim; it starts and ends with
   a marker so a cut value is detectable at both ends."
  [marker n]
  (str marker " "
       (apply str (repeat (quot n 12) "alpha-bravo-1 "))
       marker "-END"))

(defn- request-text [provider]
  (->> (llm/scripted-provider-requests provider)
       (mapcat :messages)
       (map (fn [m] (let [c (:content m)]
                      (if (string? c) c (apply str (keep :text c))))))
       (str/join "\n")))

(defn- request-consolidation! [ctx target-type target-id]
  (cmd! ctx {:command/name :living-description/request-consolidation
             :target-type target-type :target-id target-id :on-demand? true}))

(defn- consolidate-and-read! [ctx provider target-type target-id]
  (request-consolidation! ctx target-type target-id)
  (is (await-pred #(seq (llm/scripted-provider-requests provider)) 30000)
      "the reflection ran")
  (request-text provider))

(deftest chosen-runs-contribute-complete-verbatim-values-and-others-contribute-facts
  (with-ctx [ctx provider]
    (cmd! ctx {:command/name :living-description/set-learning-run-selection
               :target-type :node-type :failed 1 :lowest-scored 1 :highest-scored 1
               :recent 0 :on-demand? true})
    (let [sheet-id (orc/build-workflow! ctx simple-workflow)
          qs {:failed (long-text "FAIL-CHOSEN" 6000)
              :low (long-text "LOW-CHOSEN" 6000)
              :high (long-text "HIGH-CHOSEN" 6000)
              :mid1 (long-text "MID-ONE" 6000)
              :mid2 (long-text "MID-TWO" 6000)}
          _ (seed-run! ctx sheet-id (:mid1 qs) 0.5)
          _ (seed-run! ctx sheet-id (:low qs) 0.1)
          _ (seed-run! ctx sheet-id (:failed qs) nil)
          _ (seed-run! ctx sheet-id (:high qs) 0.9)
          _ (seed-run! ctx sheet-id (:mid2 qs) 0.6)
          text (consolidate-and-read! ctx provider :node-type :leaf)]
      (testing "each chosen run's recorded input and output appear complete, verbatim"
        (doseq [k [:failed :low :high]]
          (is (str/includes? text (get qs k))
              (str k " question, whole"))))
      (testing "the chosen successful runs' recorded outputs appear whole too"
        (is (str/includes? text (str "OUT " (:low qs))))
        (is (str/includes? text (str "OUT " (:high qs)))))
      (testing "unchosen runs contribute facts only: no recorded value, anywhere, whole or partial"
        (doseq [marker ["MID-ONE" "MID-TWO"]]
          (is (not (str/includes? text marker)) marker)))
      (testing "unchosen runs still contribute their facts"
        (is (str/includes? text "input-profile") "value shapes are carried")
        (is (str/includes? text "duration-ms")))
      (testing "the failed run's failure message is a fact and appears in the chosen run"
        (is (str/includes? text "ld2 recorded failure message")))
      (testing "the judge's score and feedback accompany the chosen run"
        (is (str/includes? text "ld2 judge feedback for score 0.1"))))))

(deftest gather-returns-the-chosen-runs-with-resolved-inputs-outputs-in-order
  (with-ctx [ctx _provider]
    (cmd! ctx {:command/name :living-description/set-learning-run-selection
               :failed 0 :lowest-scored 1 :highest-scored 1})
    (let [sheet-id (orc/build-workflow! ctx simple-workflow)
          low (seed-run! ctx sheet-id "low question" 0.1)
          _ (seed-run! ctx sheet-id "mid question" 0.5)
          high (seed-run! ctx sheet-id "high question" 0.9)
          ev (processors/gather-learning-evidence ctx :node-type :leaf)
          runs (:learning-runs ev)
          by-class (group-by :class runs)]
      (is (= 3 (count (:recent-events ev))) "every run contributes facts")
      (is (= [:lowest-scored :highest-scored] (mapv :class runs)))
      (let [low-run (first (:lowest-scored by-class))]
        (is (= (:tick-id low) (get-in low-run [:run :tick-id])))
        (is (= 0.1 (:score low-run)))
        (is (= [{:node-id (:node-id low)
                 :status :success
                 :inputs {:question "low question"}
                 :outputs {:answer "OUT low question"}}]
               (mapv #(select-keys % [:node-id :status :inputs :outputs]) (:nodes low-run)))))
      (is (= "OUT high question"
             (get-in (first (:highest-scored by-class)) [:nodes 0 :outputs :answer])
             )
          (str (:tick-id high))))))

(deftest a-value-larger-than-the-budget-leaves-its-run-out-whole-and-records-it
  (with-ctx [ctx provider]
    (cmd! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 30000})
    (let [sheet-id (orc/build-workflow! ctx simple-workflow)
          huge (long-text "HUGE-VALUE" 200000)
          _ (seed-run! ctx sheet-id (long-text "SMALL-LOW" 2000) 0.1)
          _ (seed-run! ctx sheet-id huge 0.2)
          _ (seed-run! ctx sheet-id (long-text "SMALL-HIGH" 2000) 0.9)
          text (consolidate-and-read! ctx provider :node-type :leaf)]
      (testing "the small chosen runs are present whole"
        (is (str/includes? text "SMALL-LOW-END"))
        (is (str/includes? text "SMALL-HIGH-END")))
      (testing "the oversized run's value appears nowhere, partially or otherwise"
        (is (not (str/includes? text "HUGE-VALUE")))
        (is (not (str/includes? text "HUGE-VALUE-END"))))
      (testing "the exclusion is recorded with counts and says which run"
        (let [[entry :as entries] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf)]
          (is (= 1 (count entries)))
          (is (= 3 (:chosen-run-count entry)))
          (is (= 2 (:chosen-runs-included entry)))
          (is (= 1 (:chosen-runs-excluded entry)))
          (is (= 0 (:excluded-count entry)) "every run still contributed facts")
          (is (= [:lowest-scored] (mapv :class (:excluded-runs entry))))
          (is (pos? (:predicted-tokens (first (:excluded-runs entry))))
              "the record says how large the left-out run was")
          (is (not (str/includes? (pr-str entry) "HUGE-VALUE"))
              "the record carries identity and counts, never the value")
          (is (<= (:predicted-prompt-tokens entry) 30000)))))))

(deftest a-window-that-fits-records-nothing
  (with-ctx [ctx provider]
    (let [sheet-id (orc/build-workflow! ctx simple-workflow)]
      (seed-run! ctx sheet-id "tiny one" 0.2)
      (seed-run! ctx sheet-id "tiny two" 0.8)
      (consolidate-and-read! ctx provider :node-type :leaf)
      (is (= [] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf))))))

(deftest selection-counts-are-event-recorded-per-target-type-or-tenant
  (with-ctx [ctx _provider]
    (is (= {:failed 2 :lowest-scored 2 :highest-scored 2}
           (ontology/get-learning-run-selection ctx :node-type)))
    (cmd! ctx {:command/name :living-description/set-learning-run-selection
               :failed 5 :lowest-scored 1 :highest-scored 1})
    (is (= {:failed 5 :lowest-scored 1 :highest-scored 1}
           (ontology/get-learning-run-selection ctx :tree-class)) "tenant-wide")
    (cmd! ctx {:command/name :living-description/set-learning-run-selection
               :target-type :tree-class :failed 0 :lowest-scored 3 :highest-scored 0})
    (is (= {:failed 0 :lowest-scored 3 :highest-scored 0}
           (ontology/get-learning-run-selection ctx :tree-class)) "per target type wins")
    (is (= {:failed 5 :lowest-scored 1 :highest-scored 1}
           (ontology/get-learning-run-selection ctx :node-type)))))

(deftest a-context-length-rejection-becomes-an-explicit-durable-failure
  (let [provider (keyword (str "ld2-reject-" (random-uuid)))
        rejection "This endpoint's maximum context length is 1048576 tokens. However, you requested about 1571414 tokens"]
    (llm/register-provider! provider {:provider :scripted
                                      :reply-fn (fn [_] (throw (ex-info rejection {})))})
    (let [ctx (create-context {:llm-provider provider :ontology-consolidator-model "ld2-model"})]
      (try
        (quiet-thresholds! ctx)
        (cmd! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 123456})
        (let [sheet-id (orc/build-workflow! ctx simple-workflow)]
          (seed-run! ctx sheet-id "one" 0.5)
          (request-consolidation! ctx :node-type :leaf)
          (let [failure (await-pred
                          #(first (into [] (es/read (:event-store ctx)
                                                    {:types #{:living-description/consolidation-failed}
                                                     :tenant-id (:tenant-id ctx)})))
                          60000)]
            (is (some? failure) "a durable failure record landed")
            (is (= :provider-rejected (:reason failure)))
            (doseq [part ["exceeded the model's context limit" "ld2-model"
                          "Evidence budget in force: 123456 tokens"
                          "Predicted prompt tokens: "
                          ":living-description/set-evidence-token-budget"
                          "model with a larger context" rejection]]
              (is (str/includes? (str (:error failure)) part) part))))
        (finally (stop-context ctx))))))

(deftest an-unjudged-node-on-demand-gets-as-many-complete-runs-as-fit
  (with-ctx [ctx provider]
    (cmd! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 14000})
    (let [sheet-id (orc/build-workflow! ctx simple-workflow)
          names ["RUN-A" "RUN-B" "RUN-C" "RUN-D" "RUN-E" "RUN-F" "RUN-G" "RUN-H"]
          _ (doseq [nm names]
              (seed-run! ctx sheet-id (long-text (if (= nm "RUN-B") "FAIL-RUN-B" nm) 2000) nil))
          text (consolidate-and-read! ctx provider :node-type :leaf)
          [entry] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf)
          priority ["FAIL-RUN-B" "RUN-H" "RUN-G" "RUN-F" "RUN-E" "RUN-D" "RUN-C" "RUN-A"]
          included (:chosen-runs-included entry)
          present (set (filter #(str/includes? text (str % "-END")) priority))]
      (is (some? entry) "the left-out runs are recorded")
      (is (= 8 (:chosen-run-count entry)) "every run is a candidate: nothing is judged")
      (is (< 1 included 8) "a small budget admits some complete runs and not all")
      (is (= (+ included (:chosen-runs-excluded entry)) 8))
      (is (= (set (take included priority)) present)
          "the failed run first, then the most recent, each complete — added until the next would not fit")
      (testing "a run left out contributes no part of any value"
        (doseq [nm (drop included priority)]
          (is (not (str/includes? text nm)) nm)))
      (testing "every run still contributes facts"
        (is (= 0 (:excluded-count entry))))
      (is (every? #(= :recent (:class %)) (:excluded-runs entry))))))

(def ^:private multi-workflow
  (orc/workflow "ld2-multi"
    (orc/blackboard {:question :string :padding :string :draft :string :side :string :answer :string})
    (orc/sequence "pipeline"
      (orc/code "produce" :fn "ai.obney.orc.ontology.ld2-learning-evidence-test/produce"
                :reads [:question] :writes [:draft])
      (orc/code "side" :fn "ai.obney.orc.ontology.ld2-learning-evidence-test/side"
                :reads [:question :padding] :writes [:side])
      (orc/code "finalize" :fn "ai.obney.orc.ontology.ld2-learning-evidence-test/finalize"
                :reads [:draft] :writes [:answer]))))

(deftest a-multi-node-chosen-run-is-narrowed-before-it-is-left-out
  (with-ctx [ctx provider]
    (cmd! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens 30000})
    (let [sheet-id (orc/build-workflow! ctx multi-workflow)
          result (orc/execute ctx sheet-id {:question (long-text "PRODUCER-INPUT" 4000)
                                            :padding (long-text "UNRELATED-SIDE" 90000)})
          tick-id (:trace-id result)
          final-node (:node-id (last (:node-trace result)))]
      (is (= :success (:status result)))
      (es/append (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :events [(es/->event {:type :sheet/rlm-tree-execution-completed
                                        :tags #{[:tick tick-id] [:sheet sheet-id]}
                                        :body {:sheet-id sheet-id :tick-id tick-id
                                               :trajectory [] :total-usage {}
                                               :tree-fingerprint "ld2-fp"
                                               :status :success :duration-ms 10
                                               :timestamp (java.util.Date.)}})]})
      (cmd! ctx {:command/name :evaluation/record-judge-score
                 :sheet-id sheet-id :node-id final-node :tick-id tick-id
                 :judge-name "outcome" :judge-config {} :score 0.3
                 :feedback "ld2 multi feedback" :dimensions []})
      (let [text (consolidate-and-read! ctx provider :tree-fingerprint "ld2-fp")]
        (testing "the producer of what the judged node reads, and the judged node, keep full values"
          (is (str/includes? text "PRODUCER-INPUT-END"))
          (is (str/includes? text "FINAL DRAFT PRODUCER-INPUT")))
        (testing "the rest of the run is kept as facts: the unrelated node's value is absent"
          (is (not (str/includes? text "UNRELATED-SIDE"))))
        (testing "the narrowing is recorded"
          (let [[entry] (ontology/get-reflection-evidence-exclusions ctx :tree-fingerprint "ld2-fp")]
            (is (= 1 (:chosen-runs-narrowed entry)))
            (is (= 0 (:chosen-runs-excluded entry)))
            (is (= tick-id (:tick-id (first (:narrowed-runs entry)))))))))))

(defn- measure! [label ev]
  (println (format "LD2-MEASURE %-34s facts=%d chosen=%d excluded=%d predicted-prompt-tokens=%d budget=%d"
                   label (count (:recent-events ev)) (count (:learning-runs ev))
                   (count (:excluded-runs ev)) (:predicted-prompt-tokens ev) (:budget-tokens ev))))

(deftest measured-prompt-sizes
  (testing "a small window"
    (with-ctx [ctx _provider]
      (let [sheet-id (orc/build-workflow! ctx simple-workflow)]
        (dotimes [n 5] (seed-run! ctx sheet-id (str "small question " n) (/ n 10.0)))
        (let [ev (processors/gather-learning-evidence ctx :node-type :leaf)]
          (measure! "small window (5 runs)" ev)
          (is (<= (:predicted-prompt-tokens ev) (:budget-tokens ev)))))))
  (testing "a researcher-like window of many large runs"
    (with-ctx [ctx _provider]
      (let [sheet-id (orc/build-workflow! ctx simple-workflow)]
        (dotimes [n 60]
          (seed-run! ctx sheet-id (long-text (str (if (#{7 33} n) "FAIL-R-" "RESEARCHER-") n) 18000) (/ (mod n 10) 10.0)))
        (let [ev (processors/gather-learning-evidence ctx :node-type :leaf)]
          (measure! "researcher-like (60 x ~36KB)" ev)
          (is (= 60 (count (:recent-events ev))) "every run still contributes facts")
          (is (= 6 (count (:learning-runs ev))))
          (is (<= (:predicted-prompt-tokens ev) (:budget-tokens ev)))))))
  (testing "an oversized single chosen run"
    (with-ctx [ctx _provider]
      (let [sheet-id (orc/build-workflow! ctx simple-workflow)]
        (seed-run! ctx sheet-id (long-text "OVERSIZED" 1500000) 0.1)
        (let [ev (processors/gather-learning-evidence ctx :node-type :leaf)]
          (measure! "oversized single chosen run" ev)
          (is (= [] (:learning-runs ev)))
          (is (= 1 (count (:excluded-runs ev))))
          (is (<= (:predicted-prompt-tokens ev) (:budget-tokens ev))))))))
