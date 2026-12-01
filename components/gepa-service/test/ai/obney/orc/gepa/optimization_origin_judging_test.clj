(ns ai.obney.orc.gepa.optimization-origin-judging-test
  "Generated from specs/gepa.allium (OptimizationRunsCarryTheirOrigin) and
   specs/evaluation.allium (OptimizationWorkIsNotAutoAssessed): the target
   workflow's runs under an optimization are never assessed by an attached
   judge and never counted toward a Living Description, while the same workflow
   run normally is. This namespace loads the evaluation and ontology processors,
   so it runs in its own JVM, apart from the timing-sensitive runtime tests."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn judge-body [_] {:score 0.5 :feedback "fine"})

(def ^:private io [:map-of :keyword [:string {:description "any value"}]])

(defn- judge-workflow []
  (sheet/workflow (str "gepa-origin-judge-" (random-uuid))
    (sheet/blackboard {:host-inputs io :host-outputs io
                       :host-instruction [:string {:description "Host instruction"}]
                       :host-trace [:vector [:map [:node-id {:optional true} :uuid]]]
                       :score :double
                       :feedback [:string {:description "Feedback"}]})
    (sheet/code "judge" :fn "ai.obney.orc.gepa.optimization-origin-judging-test/judge-body"
      :reads [:host-inputs :host-outputs :host-instruction :host-trace]
      :writes [:score :feedback])))

(defn- judged-target [judge-sheet]
  (sheet/workflow (str "gepa-origin-judged-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string})
    (sheet/judges {:j {:type :custom :purposes #{:learning} :sheet-id judge-sheet}})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer] :judges ["j"])))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(def ^:private reflection-reply
  {:answer "ok" :operations [] :capabilities ["x"]
   :strengths [{:trait "x" :good-when "x" :recommended-pattern "x" :confidence 1.0
                :evidence-count 1 :first-observed-at "2026-06-08T00:00:00Z"
                :last-reinforced-at "2026-06-08T00:00:00Z"}]
   :weaknesses [] :representative-uses ["x"] :avoid-when [] :summary "scripted"})

(defn- reply [request]
  (let [text (request-text request)]
    (cond
      (str/includes? text "write a new instruction")
      {:reasoning "Three times." :new-instruction "Answer the question. TIMES-3"}

      (re-find #"question: (\d+)" text)
      (let [n (parse-long (second (re-find #"question: (\d+)" text)))
            times (or (some-> (re-find #"TIMES-(\d+)" text) second parse-long) 1)]
        {:answer (str (* times n))})

      :else reflection-reply)))

(defn- row [n] {"question" (str n) "answer" (str (* 3 n))})

(defn- metric [input output]
  (let [actual (or (:answer output) (get output "answer"))]
    {:score (if (= (get input "answer") (str actual)) 1.0 0.0) :feedback "multiply"}))

(defmacro ^:private with-world [[ctx sheet-id] & body]
  `(let [provider# (keyword (str "gepa-origin-judging-" (random-uuid)))]
     (sheet/register-provider! provider# {:provider :scripted :reply-fn reply})
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       (let [judge# (sheet/build-workflow! ~ctx (judge-workflow))
             ~sheet-id (sheet/build-workflow! ~ctx (judged-target judge#))]
         ~@body))))

(defn- events-of [ctx types]
  (into [] (es/read (:event-store ctx) {:types types :tenant-id (:tenant-id ctx)})))

(defn- assessments [ctx] (events-of ctx #{:evaluation/assessment-requested}))
(defn- relevant [ctx] (events-of ctx #{:ontology/relevant-learning-event-recorded}))
(defn- quiesce! [] (Thread/sleep 2500))

(defn- set-learning! [ctx]
  (h/run-and-apply! ctx {:command/id (random-uuid) :command/timestamp (time/now)
                         :command/name :ontology/set-living-description-enabled :enabled? true})
  (is (h/settle-until! #(true? (ontology/get-living-description-enabled? ctx)))))

(defn- optimize! [ctx sheet-id]
  (gepa/optimize! ctx {:sheet-id sheet-id
                       :trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
                       :metric-fn metric
                       :config {:max-metric-calls 15 :reflection-minibatch-size 3 :parallel 1 :seed 0}
                       :runtime :tree :inherit-from-previous false
                       :block? true :timeout-ms 60000}))

(deftest an-attached-judge-assesses-a-normal-run-but-nothing-an-optimization-runs
  (with-world [ctx sheet-id]
    (let [result (optimize! ctx sheet-id)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (< 10 (count (filter #(= sheet-id (:sheet-id %))
                               (events-of ctx #{:sheet/tree-tick-started}))))
          "the target workflow ran many times under the optimization")
      (quiesce!)
      (is (empty? (assessments ctx)) "no run of the optimization was assessed")
      (is (empty? (events-of ctx #{:evaluation/assessment-scored :judge/score-emitted}))))
    (testing "the same workflow run normally is assessed"
      (let [before (count (assessments ctx))
            r (sheet/execute ctx sheet-id {:question "2"} :timeout-ms 60000)]
        (is (= :success (:status r)) (pr-str r))
        (is (h/settle-until! #(< before (count (assessments ctx))) :timeout-ms 30000))))))

(deftest an-optimization-records-no-relevant-learning-events
  (with-world [ctx sheet-id]
    (set-learning! ctx)
    (let [result (optimize! ctx sheet-id)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (quiesce!)
      (is (empty? (relevant ctx)) "no Living Description learns from an optimization's runs"))
    (testing "the same workflow run normally is counted"
      (let [before (count (relevant ctx))]
        (dotimes [i 3]
          (is (= :success (:status (sheet/execute ctx sheet-id {:question (str i)} :timeout-ms 60000)))))
        (is (h/settle-until! #(< before (count (relevant ctx))) :timeout-ms 30000))))))
