(ns ai.obney.orc.gepa.optimization-origin-test
  "Generated from specs/gepa.allium (OptimizationRunsCarryTheirOrigin): every
   workflow run an optimization starts, its own steps and every run of the
   target workflow with candidate instructions, carries the optimization as its
   origin. Every test drives the public gepa/optimize! and gepa/resume! and
   reads the origin back through ORC's own `optimization-origin` query."
  (:require [ai.obney.orc.gepa.core.commands :as commands]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- world-reply [request]
  (let [text (request-text request)]
    (if (str/includes? text "write a new instruction")
      {:reasoning "Three times." :new-instruction "Answer the question. TIMES-3"}
      (let [n (some-> (re-find #"question: (\d+)" text) second parse-long)
            times (or (some-> (re-find #"TIMES-(\d+)" text) second parse-long) 1)]
        {:answer (str (* times n))}))))

(defn- row [n] {"question" (str n) "answer" (str (* 3 n))})

(defn- metric [input output]
  (let [actual (or (:answer output) (get output "answer"))]
    {:score (if (= (get input "answer") (str actual)) 1.0 0.0)
     :feedback "check the multiplier"}))

(defn- target-workflow []
  (sheet/workflow (str "gepa-origin-target-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(defmacro ^:private with-world [[ctx sheet-id] & body]
  `(let [provider# (keyword (str "gepa-origin-" (random-uuid)))]
     (sheet/register-provider! provider# {:provider :scripted :reply-fn world-reply})
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       (let [~sheet-id (sheet/build-workflow! ~ctx (target-workflow))]
         ~@body))))

(defn- options [sheet-id extra]
  (merge {:sheet-id sheet-id
          :trainset (mapv row [1 2 3]) :valset (mapv row [4 5 6 7])
          :metric-fn metric
          :config {:max-metric-calls 15 :reflection-minibatch-size 3 :parallel 1 :seed 0}
          :runtime :tree :inherit-from-previous false}
         extra))

(defn- tick-starts [ctx]
  (filterv #(= :sheet/tree-tick-started (:event/type %)) (h/read-all-events ctx)))

(defn- assert-every-run-carries-the-origin [ctx optimization-id]
  (let [starts (tick-starts ctx)
        origin {:optimization-id optimization-id}]
    (is (seq starts))
    (testing "every run the optimization started reads the optimization back as its origin"
      (is (every? #(= origin (sheet/optimization-origin ctx (:tick-id %))) starts)
          (pr-str (mapv (juxt :sheet-id #(sheet/optimization-origin ctx (:tick-id %))) starts))))
    (testing "the root, the rounds, the evaluations and the target's delegated runs are all among them"
      (is (some #(= (logic/root-tick-id optimization-id) (:tick-id %)) starts) "the root run")
      (is (< 10 (count (filter :parent-tick-id starts))) "many delegated child runs")
      (is (every? (fn [[_ starts]] (some #(= origin (get-in % [:options :optimization-origin])) starts))
                  (group-by :tick-id (remove :parent-tick-id starts)))
          "every run GEPA itself starts records the origin on its own start"))))

(deftest every-run-of-an-optimization-carries-its-origin
  (with-world [ctx sheet-id]
    (let [result (gepa/optimize! ctx (options sheet-id {:block? true :timeout-ms 60000}))]
      (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
      (assert-every-run-carries-the-origin ctx (:optimization-id result))
      (testing "the target workflow ran with candidate instructions under the origin"
        (let [target-starts (filter #(= sheet-id (:sheet-id %)) (tick-starts ctx))]
          (is (seq target-starts))
          (is (every? #(some? (sheet/optimization-origin ctx (:tick-id %))) target-starts)))))))

(deftest a-root-dispatched-by-resume-carries-the-origin
  (with-world [ctx sheet-id]
    (let [started (with-redefs [commands/dispatch-root! (fn [& _] nil)]
                    (gepa/optimize! ctx (options sheet-id {})))
          optimization-id (:optimization-id started)]
      (is (empty? (tick-starts ctx)) "the crash left optimization-started without a root run")
      (is (= :root-dispatch (:boundary (gepa/resume! ctx optimization-id))))
      (is (h/settle-until! #(= :completed (:status (:query/result (gepa/get-progress ctx optimization-id))))
                           :timeout-ms 60000))
      (assert-every-run-carries-the-origin ctx optimization-id))))
