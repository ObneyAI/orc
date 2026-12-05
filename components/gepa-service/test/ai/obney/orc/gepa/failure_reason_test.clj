(ns ai.obney.orc.gepa.failure-reason-test
  "Generated from specs/gepa.allium (the failure an optimization records names
   its cause): when the optimization workflow does not complete, the recorded
   reason is the real cause. A fallback whose first branch failed and whose next
   branch succeeded is not a cause, and a timeout is reported as a timeout.
   Every test drives gepa/optimize!, gepa/resume! and GEPA's own state."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.core.commands :as orc-commands]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- world-reply
  "The target multiplies by the instruction's TIMES. The first request that runs
   a candidate with TIMES-3 on a validation question parks on `gate`, which
   happens after the round's settle fallback absorbed a failed first branch."
  [{:keys [gate parked]}]
  (fn [request]
    (let [text (request-text request)]
      (if (str/includes? text "write a new instruction")
        {:reasoning "Three times." :new-instruction "Answer the question. TIMES-3"}
        (let [n (some-> (re-find #"question: (\d+)" text) second parse-long)
              times (or (some-> (re-find #"TIMES-(\d+)" text) second parse-long) 1)]
          (when (and gate (= 3 times) (<= 4 n) (not (realized? parked)))
            (deliver parked true)
            @gate)
          {:answer (str (* times n))})))))

(defn- row [n] {"question" (str n) "answer" (str (* 3 n))})

(defn- metric [input output]
  (let [actual (or (:answer output) (get output "answer"))]
    {:score (if (= (get input "answer") (str actual)) 1.0 0.0) :feedback "multiply"}))

(defn- failing-metric [input output]
  (when (= "5" (get input "question"))
    (throw (ex-info "scripted metric failure for question five" {})))
  (metric input output))

(defmacro ^:private with-world [[ctx sheet-id] world & body]
  `(let [provider# (keyword (str "gepa-fr-" (random-uuid)))]
     (sheet/register-provider! provider# {:provider :scripted :reply-fn (world-reply ~world)})
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       (let [~sheet-id (sheet/build-workflow!
                         ~ctx
                         (sheet/workflow (str "gepa-fr-target-" (random-uuid))
                           (sheet/blackboard {:question :string :answer :string})
                           (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
                                      :reads [:question] :writes [:answer])))]
         ~@body))))

(defn- options [sheet-id extra]
  (merge {:sheet-id sheet-id
          :trainset (mapv row [1 2 3]) :valset (mapv row [4 5])
          :metric-fn metric
          :config {:max-metric-calls 10 :reflection-minibatch-size 3 :parallel 1 :seed 0}
          :inherit-from-previous false}
         extra))

(defn- recorded-reason [ctx optimization-id]
  (:error-message (rm/get-tree-state ctx optimization-id)))

(defn- absorbed-failures?
  "The root run's family holds a failed first branch that a fallback absorbed."
  [ctx optimization-id]
  (boolean (some #(and (= :sequence (:node-type %)) (:failure %))
                 (sheet/get-execution-family ctx (logic/root-tick-id optimization-id)))))

(deftest a-timeout-is-reported-as-a-timeout-not-as-the-first-branches-of-fallbacks
  (let [world {:gate (promise) :parked (promise)}]
    (with-world [ctx sheet-id] world
      (try
        (let [started (gepa/optimize! ctx (options sheet-id {}))
              optimization-id (:optimization-id started)
              root (logic/root-tick-id optimization-id)]
          (is (= :running (:status started)))
          (is (true? (deref (:parked world) 30000 :never)) "the run reached the validation comparison")
          (is (absorbed-failures? ctx optimization-id)
              "the run holds failed first branches that fallbacks absorbed")
          (orc-commands/timeout-execution! ctx sheet-id root {} 1000)
          (gepa/resume! ctx optimization-id)
          (let [reason (recorded-reason ctx optimization-id)]
            (is (= :failed (:status (rm/get-tree-state ctx optimization-id))))
            (is (str/includes? (str reason) "timed out in step")
                (str "the reason says it timed out and names the step it was in: " (pr-str reason)))
            (is (str/includes? (str reason) "run-target")
                (str "the step named is the one running when the run was cut off: " (pr-str reason)))
            (is (not (str/includes? (str reason) "Condition")) (pr-str reason))
            (is (not (str/includes? (str reason) "profile")) (pr-str reason))))
        (finally (deliver (:gate world) true))))))

(deftest a-failing-step-is-reported-and-the-absorbed-first-branches-are-not
  (with-world [ctx sheet-id] {}
    (let [result (gepa/optimize! ctx (options sheet-id {:metric-fn failing-metric
                                                         :block? true :timeout-ms 60000}))
          optimization-id (:optimization-id result)]
      (is (= :failed (:status result)) (pr-str (dissoc result :best-candidate)))
      (is (absorbed-failures? ctx optimization-id)
          "fallbacks absorbed failed first branches earlier in the same run")
      (let [reason (recorded-reason ctx optimization-id)]
        (is (str/includes? (str reason) "scripted metric failure for question five") (pr-str reason))
        (testing "no absorbed first branch is named"
          (is (not (str/includes? (str reason) "Condition")) (pr-str reason))
          (is (not (str/includes? (str reason) "skipped")) (pr-str reason))
          (is (not (str/includes? (str reason) "profile")) (pr-str reason)))))))

(defn primary-breaks [_] (throw (ex-info "primary branch broke" {})))
(defn backup-answers [_] {:answer "from backup"})

(deftest a-fast-path-fallback-that-absorbed-a-leaf-failure-is-not-a-cause
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow!
                     ctx
                     (sheet/workflow (str "gepa-fr-fast-" (random-uuid))
                       (sheet/blackboard {:question :string :answer :string})
                       (sheet/fallback "settle"
                         (sheet/code "primary" :fn "ai.obney.orc.gepa.failure-reason-test/primary-breaks"
                           :reads [:question] :writes [:answer])
                         (sheet/code "backup" :fn "ai.obney.orc.gepa.failure-reason-test/backup-answers"
                           :reads [:question] :writes [:answer]))))
          result (sheet/execute ctx sheet-id {:question "q"} :timeout-ms 60000)
          family (sheet/get-execution-family ctx (:trace-id result))
          nodes-by-sheet {sheet-id (into {} (map (juxt :id identity))
                                         (sheet/get-nodes-for-sheet ctx sheet-id))}]
      (is (= :success (:status result)) (pr-str result))
      (is (some #(and (= "primary" (:node-name %)) (= :failure (:status %))) family)
          "the family records the absorbed leaf failure")
      (is (empty? (logic/unabsorbed-failures family nodes-by-sheet))
          (pr-str (mapv #(select-keys % [:node-name :status :failure]) family))))))
