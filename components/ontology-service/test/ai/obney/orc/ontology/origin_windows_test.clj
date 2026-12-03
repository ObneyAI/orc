(ns ai.obney.orc.ontology.origin-windows-test
  "Work done for an assessment or an optimization never feeds a Living
   Description (spec ontology WhatCountsTowardConsolidation: \"Work done for an
   assessment or an optimization, every child run of it, and a consolidation's
   own reflection never count.\"; glossary, Optimization origin: \"work under it
   is never assessed automatically and never feeds Living Descriptions\").

   Every evidence window and every aggregate baseline holds the plain run's
   observations only, for every target type of the evidence windows here
   (node type, node instance, tree fingerprint, tree class). A run under an origin is not a
   candidate, so it is not an exclusion either.

   Runs are real: the three runs (plain, under an optimization origin, under an
   assessment origin) are executed through `orc/execute`, so their origins are
   recorded on their starts. A researcher's completion, a tree bookend and a
   task classification are produced by the real commands that record them, each
   against one of those runs' ticks: producing them from a live researcher needs
   a model."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]))

(defn leaf [{:keys [inputs]}] {:answer (str "leaf:" (:request inputs))})

(def ^:private reflection-reply
  {:answer "ok" :operations []
   :capabilities ["x"] :strengths [] :weaknesses []
   :representative-uses ["x"] :avoid-when [] :summary "scripted"})

(defmacro ^:private with-ctx [[sym provider] & body]
  `(let [~provider (keyword (str "ow-" (random-uuid)))
         _# (orc/register-provider! ~provider {:provider :scripted :reply-fn (fn [_#] reflection-reply)})]
     (h/with-async-test-context [~sym {:context {:llm-provider ~provider}}]
       ~@body)))

(defn- command! [ctx command]
  (h/run-and-apply! ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)} command)))

(def ^:private leaf-workflow
  (orc/workflow "ow-leaf"
    (orc/blackboard {:request [:string {:description "Input"}]
                     :answer [:string {:description "Output"}]})
    (orc/code "leaf" :fn "ai.obney.orc.ontology.origin-windows-test/leaf"
      :reads [:request] :writes [:answer])))

(defn- run-tick!
  "Execute one real run; returns its tick id. `origin-opts` are the origin options."
  [ctx sheet & origin-opts]
  (let [result (apply orc/execute ctx sheet {:request "x"} :timeout-ms 30000 origin-opts)]
    (is (= :success (:status result)) (pr-str result))
    (:trace-id result)))

(defn- three-ticks!
  "A plain run, a run under an optimization origin and a run under an assessment
   origin. Returns {:sheet :plain :optimization :assessment} (tick ids)."
  [ctx]
  (let [sheet (orc/build-workflow! ctx leaf-workflow)
        plain (run-tick! ctx sheet)
        optimization (run-tick! ctx sheet :optimization-origin {:optimization-id (random-uuid)})
        assessment (run-tick! ctx sheet :assessment-origin {:assessment-id (random-uuid)})]
    (is (nil? (orc/optimization-origin ctx plain)))
    (is (some? (orc/optimization-origin ctx optimization)))
    (is (some? (orc/assessment-origin ctx assessment)))
    {:sheet sheet :plain plain :optimization optimization :assessment assessment}))

(defn- complete-researcher!
  "A REPL researcher's completion on `tick`, marked by its duration."
  [ctx sheet node tick duration-ms]
  (command! ctx {:command/name :sheet/complete-node-execution
                 :sheet-id sheet :tick-id tick :node-id node
                 :node-type :repl-researcher :status :success :writes {}
                 :duration-ms duration-ms}))

(defn- durations [facts] (into #{} (keep :duration-ms) facts))

(defn- aggregate [ctx target-type target-id]
  (#'processors/gather-aggregate-metrics ctx target-type target-id))

(defn- exclusions [ctx target-type target-id]
  (ontology/get-reflection-evidence-exclusions ctx target-type target-id))

(defn- reflection-text [provider]
  (->> (orc/scripted-provider-requests provider)
       (map (fn [r] (->> (:messages r)
                         (map (fn [m] (let [c (:content m)]
                                        (if (string? c) c (apply str (keep :text c)))))))))
       (map #(str/join "\n" %))
       (filter #(or (str/includes? % "consolidating an evolving description")
                    (str/includes? % "updating an accumulated set of CLAIMS")))
       (str/join "\n")))

(deftest a-researcher-under-an-origin-is-not-in-its-node-type-or-node-instance-window
  (with-ctx [ctx _provider]
    (let [{:keys [plain optimization assessment]} (three-ticks! ctx)
          sheet (random-uuid)
          node (random-uuid)]
      (complete-researcher! ctx sheet node plain 11)
      (complete-researcher! ctx sheet node optimization 22)
      (complete-researcher! ctx sheet node assessment 33)
      (testing "node-instance window"
        (let [ev (processors/gather-learning-evidence ctx :node-instance [sheet node])]
          (is (= #{11} (durations (:recent-events ev))))
          (is (= 1 (count (:recent-events ev))))))
      (testing "node-type window"
        (let [ev (processors/gather-learning-evidence ctx :node-type :repl-researcher)]
          (is (= #{11} (durations (:recent-events ev))))
          (is (= 1 (count (:recent-events ev))))))
      (testing "the node-type aggregate baseline counts the plain run only"
        (let [agg (aggregate ctx :node-type :repl-researcher)]
          (is (= 1 (:success-count agg)))
          (is (= 0 (:failure-count agg)))
          (is (= 11 (:total-duration agg)))
          (is (= 1 (count (:executions agg))))))
      (testing "an origin run is not a candidate, so it is no exclusion"
        (is (empty? (exclusions ctx :node-instance [sheet node])))
        (is (empty? (exclusions ctx :node-type :repl-researcher)))))))

(deftest only-origin-runs-leave-an-empty-window-and-no-baseline
  (with-ctx [ctx _provider]
    (let [{:keys [optimization assessment]} (three-ticks! ctx)
          sheet (random-uuid)
          node (random-uuid)]
      (complete-researcher! ctx sheet node optimization 22)
      (complete-researcher! ctx sheet node assessment 33)
      (is (empty? (:recent-events (processors/gather-learning-evidence ctx :node-type :repl-researcher))))
      (is (nil? (aggregate ctx :node-type :repl-researcher))))))

(deftest a-consolidation-reflection-never-sees-an-origin-researcher-completion
  (with-ctx [ctx provider]
    (let [{:keys [plain optimization assessment]} (three-ticks! ctx)
          sheet (random-uuid)
          node (random-uuid)]
      (complete-researcher! ctx sheet node plain 1111)
      (complete-researcher! ctx sheet node optimization 2222)
      (complete-researcher! ctx sheet node assessment 3333)
      (command! ctx {:command/name :living-description/request-consolidation
                     :target-type :node-type :target-id :repl-researcher :on-demand? true})
      (is (h/settle-until! #(seq (orc/scripted-provider-requests provider)) :timeout-ms 60000)
          "the reflection ran")
      (let [text (reflection-text provider)]
        (is (str/includes? text "1111") "the plain run is in the prompt")
        (is (not (str/includes? text (str optimization))) "no optimization run")
        (is (not (str/includes? text (str assessment))) "no assessment run")
        (is (not (str/includes? text "2222")))
        (is (not (str/includes? text "3333")))))))

(defn- bookend!
  "A tree bookend carrying `fingerprint`, completed in `tick` for the campaign
   `source-tick`, marked by its duration."
  [ctx sheet tick source-tick fingerprint duration-ms]
  (command! ctx {:command/name :sheet/record-rlm-tree-execution-completion
                 :sheet-id sheet :tick-id tick :trajectory [] :total-usage {:total-tokens 0}
                 :tree-fingerprint fingerprint :status :success :duration-ms duration-ms
                 :source-sheet-id sheet :source-tick-id source-tick}))

(deftest a-tree-fingerprint-window-and-baseline-hold-the-plain-run-only
  (with-ctx [ctx _provider]
    (let [{:keys [sheet plain optimization assessment]} (three-ticks! ctx)
          fp "ow-fp"]
      (bookend! ctx sheet plain plain fp 11)
      (testing "a bookend whose own run is under an origin"
        (bookend! ctx sheet optimization plain fp 22))
      (testing "a bookend done for a researcher run under an origin"
        (bookend! ctx sheet plain assessment fp 33))
      (let [ev (processors/gather-learning-evidence ctx :tree-fingerprint fp)
            agg (aggregate ctx :tree-fingerprint fp)]
        (is (= #{11} (durations (:recent-events ev))))
        (is (= 1 (count (:recent-events ev))))
        (is (= 1 (:success-count agg)))
        (is (= 11 (:total-duration agg)))
        (is (empty? (exclusions ctx :tree-fingerprint fp)))))))

(defn- classify!
  "A task classified into `tree-class`, for the campaign of `tick`, with its
   Phase-2 bookend marked by `duration-ms`."
  [ctx sheet tick tree-class duration-ms]
  (command! ctx {:command/name :classification/assign-task-class
                 :source-sheet-id sheet :source-tick-id tick :source-node-id (random-uuid)
                 :assigned-tree-id tree-class :confidence 0.9 :top-candidates []
                 :reasoning "ow" :was-fresh-mint? false})
  (bookend! ctx sheet (random-uuid) tick (str "fp-" duration-ms) duration-ms))

(deftest a-tree-class-window-and-baseline-hold-the-plain-run-only
  (with-ctx [ctx _provider]
    (let [{:keys [sheet plain optimization assessment]} (three-ticks! ctx)
          tree-class (random-uuid)]
      (classify! ctx sheet plain tree-class 11)
      (classify! ctx sheet optimization tree-class 22)
      (classify! ctx sheet assessment tree-class 33)
      (let [ev (processors/gather-learning-evidence ctx :tree-class tree-class)
            agg (aggregate ctx :tree-class tree-class)]
        (is (= [plain] (mapv :source-tick-id (:recent-events ev))))
        (is (= #{11} (into #{} (keep #(get-in % [:execution :duration-ms])) (:recent-events ev))))
        (is (= 1 (:total-assignments agg)))
        (is (= 1 (:success-count agg)))
        (is (= 1 (:distinct-tree-shapes agg)))
        (is (empty? (exclusions ctx :tree-class tree-class)))))))

(deftest the-workflow-window-still-holds-the-plain-run-only
  (with-ctx [ctx _provider]
    (let [{:keys [sheet plain]} (three-ticks! ctx)
          ev (processors/gather-learning-evidence ctx :workflow sheet)]
      (is (= [plain] (mapv :tick-id (:recent-events ev)))))))
