(ns ai.obney.orc.gepa.queries-test
  "Generated from specs/gepa.allium (the queries over a run's recorded state):
   every public query reads the state of a run that optimize! ran as workflows,
   including a run that continued another. The target and the proposal step are
   a scripted provider whose reply is computed from the request, and the metric
   is a deterministic custom function."
  (:require [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- times-of [text]
  (some-> (re-find #"TIMES-(\d+)" text) second parse-long))

(defn- question-of [text]
  (some-> (re-find #"question: (\d+)" text) second parse-long))

(defn- reply [request]
  (let [text (request-text request)]
    (if (str/includes? text "write a new instruction")
      {:reasoning "The answers should be three times the question."
       :new-instruction "Answer the question. TIMES-3"}
      {:answer (str (* (or (times-of text) 1) (question-of text)))})))

(defn- row [n]
  {"question" (str n) "answer" (str (* 3 n))})

(defn- metric [input output]
  (let [expected (get input "answer")
        actual (or (:answer output) (get output "answer"))]
    {:score (if (= expected (str actual)) 1.0 0.0)
     :feedback (str "expected " expected " but the assistant said " actual)}))

(defn- target-workflow []
  (sheet/workflow (str "gepa-queries-target-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(defmacro ^:private with-world [[ctx sheet-id] & body]
  `(let [provider# (keyword (str "gepa-queries-" (random-uuid)))]
     (sheet/register-provider! provider# {:provider :scripted :reply-fn reply})
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       (let [~sheet-id (sheet/build-workflow! ~ctx (target-workflow))]
         ~@body))))

(defn- optimize-once! [ctx sheet-id & {:as options}]
  (gepa/optimize! ctx (merge {:sheet-id sheet-id
                              :trainset (mapv row [1 2 3])
                              :valset (mapv row [4 5])
                              :metric-fn metric
                              :metric-id "queries/metric"
                              :config {:max-metric-calls 5 :reflection-minibatch-size 3}
                              :block? true
                              :timeout-ms 30000}
                             options)))

(defn- anomaly-category [result]
  (:cognitect.anomalies/category result))

(deftest the-queries-describe-a-completed-run
  (with-world [ctx sheet-id]
    (let [result (optimize-once! ctx sheet-id :inherit-from-previous false)
          id (:optimization-id result)
          population (:query/result (gepa/get-population ctx id))
          frontier (:query/result (gepa/get-pareto-frontier ctx id))
          best (gepa/get-best-candidate ctx id)
          progress (:query/result (gepa/get-progress ctx id))
          summary (gepa/get-optimization-summary ctx id)
          [seed child] (:candidates population)]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (testing "the population lists every candidate with its ancestry and scores"
        (is (= 2 (:total population)))
        (is (= 2 (:evaluated population)))
        (is (= [nil] (:parent-ids seed)))
        (is (= [(:candidate-id seed)] (:parent-ids child)))
        (is (= {"answer" "Answer the question. TIMES-3"} (:instructions child)))
        (is (= :evaluated (:status child)))
        (is (= 1.0 (:aggregate-score child)))
        (is (= {0 1.0 1 1.0} (:scores child)))
        (is (= (get-in progress [:metric-calls :used]) (:total-metric-calls population))))
      (testing "the frontier holds the candidates best on an example"
        (is (= [(:candidate-id child)] (mapv :candidate-id (:members frontier))))
        (is (= 1 (:frontier-size frontier)))
        (is (= {0 1.0 1 1.0} (:max-scores frontier)))
        (is (= {0 #{(:candidate-id child)} 1 #{(:candidate-id child)}} (:best-at frontier))))
      (testing "the best candidate is the winner of the run"
        (is (= (:candidate-id child) (:candidate-id best)))
        (is (= (:candidate-id child) (get-in result [:best-candidate :candidate-id]))))
      (testing "progress reports the budget, the candidates and the best score"
        (is (= :completed (:status progress)))
        (is (= 5 (get-in progress [:metric-calls :budget])))
        (is (= 2 (get-in progress [:candidates :total])))
        (is (= 1.0 (:best-score progress)))
        (is (= (:candidate-id child) (:best-candidate-id progress)))
        (is (nil? (:continues progress)) "a run that continues nothing names no run"))
      (testing "the summary names the run, its workflow and its metric"
        (is (= id (:optimization-id summary)))
        (is (= sheet-id (:sheet-id summary)))
        (is (= :completed (:status summary)))
        (is (= "queries/metric" (get-in summary [:metric-descriptor :metric-id])))
        (is (= (:candidate-id child) (:best-candidate-id summary)))
        (is (= 2 (:total-candidates summary)))
        (is (= (get-in progress [:metric-calls :used]) (:total-metric-calls summary)))))))

(deftest the-queries-report-a-run-that-does-not-exist
  (with-world [ctx _sheet-id]
    (let [unknown (random-uuid)]
      (doseq [result [(gepa/get-progress ctx unknown)
                      (gepa/get-population ctx unknown)
                      (gepa/get-pareto-frontier ctx unknown)
                      (gepa/get-continuation ctx unknown)]]
        (is (= :cognitect.anomalies/not-found (anomaly-category result)) (pr-str result)))
      (is (nil? (gepa/get-best-candidate ctx unknown)))
      (is (nil? (gepa/get-optimization-summary ctx unknown))))))

(deftest runs-are-listed-by-workflow-and-status
  (with-world [ctx sheet-id]
    (let [a (:optimization-id (optimize-once! ctx sheet-id :inherit-from-previous false))
          b (:optimization-id (optimize-once! ctx sheet-id))
          listed (:query/result (gepa/list-optimizations ctx :sheet-id sheet-id))
          completed (:query/result (gepa/list-optimizations ctx :sheet-id sheet-id :status :completed))
          failed (:query/result (gepa/list-optimizations ctx :sheet-id sheet-id :status :failed))
          limited (:query/result (gepa/list-optimizations ctx :sheet-id sheet-id :limit 1))
          previous (gepa/get-previous-optimizations ctx sheet-id)]
      (is (= #{a b} (set (map :optimization-id (:optimizations listed)))))
      (is (= 2 (:total listed)))
      (is (= #{a b} (set (map :optimization-id
                              (:optimizations (:query/result (gepa/list-optimizations ctx))))))
          "without a workflow, every run of the tenant is listed")
      (is (= 2 (:total completed)))
      (is (= 0 (:total failed)))
      (is (= 1 (count (:optimizations limited))))
      (is (= [b a] (mapv :optimization-id previous)) "the most recent run comes first")
      (is (= [b] (mapv :optimization-id (gepa/get-previous-optimizations ctx sheet-id :limit 1)))))))

(deftest a-continuing-run-reports-what-it-continued
  (with-world [ctx sheet-id]
    (let [first-run (optimize-once! ctx sheet-id :inherit-from-previous false)
          a (:optimization-id first-run)
          second-run (optimize-once! ctx sheet-id)
          b (:optimization-id second-run)
          evidence (:query/result (gepa/get-continuation ctx b))
          progress (:query/result (gepa/get-progress ctx b))
          fresh (:query/result (gepa/get-continuation ctx a))]
      (is (= :completed (:status second-run)) (pr-str (dissoc second-run :best-candidate)))
      (is (= {:optimization-id a :continues nil} fresh)
          "a run that continues nothing says so")
      (is (= a (:continues progress)) "progress names the run it continues")
      (is (= b (:optimization-id evidence)))
      (is (= a (:continues evidence)))
      (is (= :tree (:continues-runtime evidence)))
      (is (= 4 (:reused-scores evidence)) "the scores of the two candidates on two examples are reused")
      (is (= 0 (:unidentified-scores evidence)))
      (is (= 2 (:carried-candidates evidence)))
      (is (pos? (:carried-metric-calls evidence)))
      (is (pos? (:carried-rounds evidence)))
      (is (nil? (:history evidence)) "a tree run's history is its own events, not an earlier runtime's"))))

(deftest the-frontier-members-are-the-non-dominated-candidates
  (with-world [ctx _sheet-id]
    (let [id (random-uuid)
          [a b c] (repeatedly 3 random-uuid)
          ;; b ties for best on example 0 but a scores >= everywhere and > on 1
          scores {a {0 1.0 1 0.5} b {0 1.0 1 0.0} c {0 0.0 1 1.0}}
          state {:optimization-id id
                 :config {:runtime :tree}
                 :candidates (mapv (fn [cid] {:candidate-id cid :instructions {}}) [a b c])
                 :candidate-index {a 0 b 1 c 2}
                 :valset-scores scores
                 :frontier {0 {:score 1.0 :candidate-ids [a b]}
                            1 {:score 1.0 :candidate-ids [c]}}}]
      (with-redefs [rm/get-tree-state (fn [_ _] state)]
        (let [frontier (:query/result (gepa/get-pareto-frontier ctx id))]
          (is (= #{a c} (set (map :candidate-id (:members frontier)))))
          (is (= 2 (:frontier-size frontier)))
          (is (= {0 1.0 1 1.0} (:max-scores frontier)))
          (is (= {0 #{a} 1 #{c}} (:best-at frontier))))))))
