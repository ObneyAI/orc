(ns ai.obney.orc.ontology.fs3-fact-share-unrepresentable-run-test
  "FS-3 (spec invariant BoundedReflectionEvidence) — the evidence fact share and
   the representability guard together.

   Spec, VERBATIM: \"A chosen run whose recorded values cannot be sent to the
   model as they are is left out whole and recorded, by the same rule the model
   call applies.\" and \"When the facts and the chosen runs together exceed the
   budget, the facts take at most the evidence fact share of it, half unless the
   tenant sets another share from 0 to 1, and the chosen runs are guaranteed the
   rest; space one side leaves unused goes to the other.\"

   With facts and chosen runs over the budget, a chosen run the model call
   cannot represent (a map keyed by a uuid) is still left out whole and recorded,
   its facts are still sent, and the share applies to the chosen runs that
   remain. Runs are real (`orc/execute`); the evidence is gathered through the
   production gatherer."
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

(def ^:private keyed-id #uuid "11111111-2222-3333-4444-555555555555")

(defn answer
  "The code node: echoes the question as the answer, or fails when the question
   begins with FAIL."
  [{:keys [inputs]}]
  (let [q (:question inputs)]
    (when (str/starts-with? q "FAIL")
      (throw (ex-info "fs3 recorded failure message" {})))
    {:answer (str "OUT " q)}))

(defn keyed [{:keys [inputs]}] {:answer {keyed-id (str "KEYED-OUT " (:question inputs))}})

(def ^:private reply
  {:capabilities ["c"] :strengths [] :weaknesses []
   :representative-uses ["u"] :avoid-when ["a"] :summary "s"})

(defn- create-context [provider]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/fs3-test-" (random-uuid))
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
  `(let [provider# (keyword (str "fs3-" (random-uuid)))
         _# (llm/register-provider! provider# {:provider :scripted :reply-fn (fn [_#] reply)})
         ~ctx (create-context provider#)]
     (try (quiet-thresholds! ~ctx) ~@body (finally (stop-context ~ctx)))))

(defn- await-pred [f timeout-ms]
  (let [deadline (+ (System/currentTimeMillis) timeout-ms)]
    (loop []
      (or (f)
          (when (< (System/currentTimeMillis) deadline)
            (Thread/sleep 50)
            (recur))))))

(def ^:private plain-workflow
  (orc/workflow "fs3-plain"
    (orc/blackboard {:question :string :answer :string})
    (orc/code "answer-it" :fn "ai.obney.orc.ontology.fs3-fact-share-unrepresentable-run-test/answer"
              :reads [:question] :writes [:answer])))

(def ^:private keyed-workflow
  (orc/workflow "fs3-keyed"
    (orc/blackboard {:question :string :answer [:map-of :uuid :string]})
    (orc/code "answer-it" :fn "ai.obney.orc.ontology.fs3-fact-share-unrepresentable-run-test/keyed"
              :reads [:question] :writes [:answer])))

(defn- long-text [marker n]
  (str marker " " (apply str (repeat (quot n 12) "alpha-bravo-1 ")) marker "-END"))

(defn- seed-run! [ctx sheet-id question score]
  (let [result (orc/execute ctx sheet-id {:question question})
        node-id (:node-id (first (:node-trace result)))]
    (when score
      (cmd! ctx {:command/name :evaluation/record-judge-score
                 :sheet-id sheet-id :node-id node-id :tick-id (:trace-id result)
                 :judge-name "outcome" :judge-config {} :score score
                 :feedback (str "fs3 judge feedback for score " score)
                 :dimensions []}))
    (:trace-id result)))

(def ^:private budget 12000)
(def ^:private padding-runs 40)

(defn- seed-target!
  "Many unscored plain runs, then the newest three chosen runs: one failed, the
   lowest scored (the run the model call cannot represent), the highest scored.
   Their facts and values together exceed the budget."
  [ctx]
  (cmd! ctx {:command/name :living-description/set-learning-run-selection
             :failed 1 :lowest-scored 1 :highest-scored 1})
  (cmd! ctx {:command/name :living-description/set-evidence-token-budget :budget-tokens budget})
  (let [plain (orc/build-workflow! ctx plain-workflow)
        keyed-wf (orc/build-workflow! ctx keyed-workflow)]
    (doseq [i (range padding-runs)]
      (seed-run! ctx plain (str "padding question number " i) nil))
    {:failed (seed-run! ctx plain (long-text "FAIL-CHOSEN" 700) nil)
     :low (seed-run! ctx keyed-wf (long-text "LOW-KEYED" 700) 0.1)
     :high (seed-run! ctx plain (long-text "HIGH-CHOSEN" 700) 0.9)}))

(deftest an-unrepresentable-chosen-run-is-left-out-whole-and-the-share-applies-to-what-remains
  (with-ctx [ctx]
    (let [{:keys [failed low high]} (seed-target! ctx)
          ev (processors/gather-learning-evidence ctx :node-type :leaf)
          sent-ticks (set (map :tick-id (:recent-events ev)))
          [entry :as entries] (ontology/get-reflection-evidence-exclusions ctx :node-type :leaf)
          [left-out] (:excluded-runs ev)]
      (testing "the run the model call cannot represent is left out whole, with its reason"
        (is (= 1 (count (:excluded-runs ev))))
        (is (= :values-not-representable (:reason left-out)))
        (is (= :lowest-scored (:class left-out)))
        (is (= low (:tick-id left-out)))
        (is (not (str/includes? (pr-str (:learning-runs ev)) "LOW-KEYED")))
        (is (not (str/includes? (pr-str (:learning-runs ev)) (str keyed-id)))))
      (testing "it is recorded, by identity and class, never its value"
        (is (= 1 (count entries)))
        (is (= 3 (:chosen-run-count entry)))
        (is (= 2 (:chosen-runs-included entry)))
        (is (= 1 (:chosen-runs-excluded entry)))
        (is (not (str/includes? (pr-str entry) "LOW-KEYED"))))
      (testing "the share applies to what remains: the other chosen runs are sent whole"
        (is (= #{:failed :highest-scored} (set (map :class (:learning-runs ev)))))
        (is (str/includes? (pr-str (:learning-runs ev)) "FAIL-CHOSEN-END"))
        (is (str/includes? (pr-str (:learning-runs ev)) "HIGH-CHOSEN-END")))
      (testing "the facts were cut to make the room, and every chosen run's facts are still sent"
        (is (< (count (:recent-events ev)) (+ padding-runs 3)))
        (is (= (- (+ padding-runs 3) (count (:recent-events ev))) (:excluded-count entry)))
        (is (every? sent-ticks [failed low high])))
      (testing "the whole fits the budget"
        (is (<= (:predicted-prompt-tokens ev) budget))))))

(deftest a-share-of-one-leaves-the-remaining-chosen-runs-no-room-and-still-records-the-unrepresentable-one
  (with-ctx [ctx]
    (seed-target! ctx)
    (cmd! ctx {:command/name :living-description/set-evidence-fact-share :share 1})
    (is (await-pred #(= 1 (ontology/get-evidence-fact-share ctx)) 5000))
    (let [ev (processors/gather-learning-evidence ctx :node-type :leaf)]
      (is (empty? (:learning-runs ev)) "facts first: no chosen run fits")
      (is (= [:lowest-scored]
             (mapv :class (filter #(= :values-not-representable (:reason %)) (:excluded-runs ev))))
          "the unrepresentable run keeps its own reason")
      (is (= 3 (count (:excluded-runs ev)))))))
