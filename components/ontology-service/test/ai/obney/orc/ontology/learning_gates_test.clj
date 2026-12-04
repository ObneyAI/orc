(ns ai.obney.orc.ontology.learning-gates-test
  "What counts toward consolidation (spec ontology WhatCountsTowardConsolidation,
   RequestThresholdConsolidation, ReadWriteOptInSeparation): nothing counts while
   the learning setting is off; a REPL researcher's completions count toward its
   own targets; any other node counts only through its learning judges' results
   that carry feedback; work done for an assessment or an optimization never
   counts. Every counted event is a durable relevant-learning event."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.time.interface :as time]))

(defn leaf [{:keys [inputs]}] {:answer (str "leaf:" (:request inputs))})
(defn judge-with-feedback [_] {:score 0.5 :feedback "fine"})
(defn judge-without-feedback [_] {:score 0.5})

(def ^:private seen-by-custom-judge (atom []))

(defn record-host-outputs [{:keys [inputs]}]
  (swap! seen-by-custom-judge conj (:host-outputs inputs))
  {:score 0.5 :feedback "recorded"})

(def ^:private io [:map-of :keyword [:string {:description "any value"}]])

(def ^:private judge-inputs
  {:host-inputs io :host-outputs io
   :host-instruction [:string {:description "Host instruction"}]
   :host-trace [:vector [:map [:node-id {:optional true} :uuid]]]})

(defn- judge-workflow [fn-name feedback?]
  (orc/workflow (str "ld1-judge-" (random-uuid))
    (orc/blackboard (cond-> (assoc judge-inputs :score :double)
                      feedback? (assoc :feedback [:string {:description "Feedback"}])))
    (orc/code "judge-step" :fn (str "ai.obney.orc.ontology.learning-gates-test/" fn-name)
      :reads [:host-inputs :host-outputs :host-instruction :host-trace]
      :writes (if feedback? [:score :feedback] [:score]))))

(def ^:private bb {:request [:string {:description "Input"}]
                   :answer [:string {:description "Output"}]})

(defn- judged-workflow [judge-sheet judge-config]
  (orc/workflow (str "ld1-judged-" (random-uuid))
    (orc/blackboard bb)
    (orc/judges {:j (assoc judge-config :sheet-id judge-sheet)})
    (orc/code "leaf" :fn "ai.obney.orc.ontology.learning-gates-test/leaf"
      :reads [:request] :writes [:answer] :judges ["j"])))

(defn- plain-workflow []
  (orc/workflow (str "ld1-plain-" (random-uuid))
    (orc/blackboard bb)
    (orc/sequence "steps"
      (orc/llm "ask" :instruction "Answer the request." :reads [:request] :writes [:answer])
      (orc/code "leaf" :fn "ai.obney.orc.ontology.learning-gates-test/leaf"
        :reads [:request] :writes [:answer]))))

(def ^:private reflection-reply
  {:answer "ok"
   :operations []
   :capabilities ["x"]
   :strengths [{:trait "x" :good-when "x" :recommended-pattern "x" :confidence 1.0
                :evidence-count 1 :first-observed-at "2026-06-08T00:00:00Z"
                :last-reinforced-at "2026-06-08T00:00:00Z"}]
   :weaknesses []
   :representative-uses ["x"]
   :avoid-when []
   :summary "scripted"})

(defn- provider! []
  (let [provider (keyword (str "ld1-" (random-uuid)))]
    (orc/register-provider! provider {:provider :scripted :reply-fn (fn [_] reflection-reply)})
    provider))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [provider# (provider!)]
     (h/with-async-test-context [~sym {:context {:llm-provider provider#
                                                 ::provider provider#}}]
       ~@body)))

(defn- events-of [ctx types]
  (into [] (es/read (:event-store ctx) {:types types :tenant-id (:tenant-id ctx)})))

(defn- relevant [ctx] (events-of ctx #{:living-description/relevant-learning-event-recorded}))
(defn- requests [ctx] (events-of ctx #{:living-description/consolidation-requested}))
(defn- skips [ctx] (events-of ctx #{:living-description/consolidation-skipped}))

(defn- command! [ctx command]
  (h/run-and-apply! ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)} command)))

(defn- set-learning! [ctx on?]
  (command! ctx {:command/name :evaluation/set-learning-judges-enabled :enabled? on?})
  (is (h/settle-until! #(= on? (evaluation/get-learning-judges-enabled? ctx)))))

(defn- run-n! [ctx sheet n]
  (dotimes [i n]
    (let [r (orc/execute ctx sheet {:request (str "r" i)} :timeout-ms 60000)]
      (is (= :success (:status r)) (pr-str r)))))

(defn- quiesce! [] (Thread/sleep 2000))

(defn- complete-node! [ctx sheet-id tick-id node-id node-type]
  (command! ctx {:command/name :sheet/complete-node-execution
                 :sheet-id sheet-id :tick-id tick-id :node-id node-id
                 :node-type node-type :status :success :writes {} :duration-ms 10}))

(defn- targets [events] (into #{} (map (juxt :target-type :target-id)) events))

(defn- node-id-of [ctx sheet-id node-name]
  (:id (first (filter #(= node-name (:name %)) (orc/get-nodes-for-sheet ctx sheet-id)))))

(deftest plain-nodes-without-judges-never-count
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [sheet (orc/build-workflow! ctx (plain-workflow))]
      (run-n! ctx sheet 12)
      (quiesce!)
      (is (empty? (relevant ctx)) "no completion of an llm or code node is a relevant learning event")
      (is (empty? (requests ctx)) "so no consolidation is requested, however many complete"))))

(deftest ten-feedback-bearing-learning-judge-results-request-one-consolidation-for-the-node
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [judge (orc/build-workflow! ctx (judge-workflow "judge-with-feedback" true))
          sheet (orc/build-workflow! ctx (judged-workflow judge {:type :custom :purposes #{:learning}}))
          node-id (node-id-of ctx sheet "leaf")]
      (run-n! ctx sheet 10)
      (is (h/settle-until! #(= 10 (count (events-of ctx #{:judge/score-emitted}))) :timeout-ms 60000))
      (is (h/settle-until! #(seq (requests ctx)) :timeout-ms 30000) "the tenth scored result crosses the threshold")
      (quiesce!)
      (is (= 1 (count (requests ctx))))
      (is (= [[:node-instance [sheet node-id]]] (mapv (juxt :target-type :target-id) (requests ctx))))
      (is (= 10 (count (relevant ctx))))
      (is (= #{[:node-instance [sheet node-id]]} (targets (relevant ctx)))
          "only the judged node's instance counts; never a :node-type target for a non-researcher node")
      (is (every? :source-event-id (relevant ctx)) "each counted event names the source event"))))

(deftest monitoring-only-judge-results-never-count
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [judge (orc/build-workflow! ctx (judge-workflow "judge-with-feedback" true))
          sheet (orc/build-workflow! ctx (judged-workflow judge {:type :custom :purposes #{:monitoring}}))]
      (run-n! ctx sheet 10)
      (is (h/settle-until! #(= 10 (count (events-of ctx #{:evaluation/assessment-scored}))) :timeout-ms 60000))
      (quiesce!)
      (is (empty? (relevant ctx)))
      (is (empty? (requests ctx))))))

(deftest a-learning-judge-result-without-feedback-never-counts
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [judge (orc/build-workflow! ctx (judge-workflow "judge-without-feedback" false))
          sheet (orc/build-workflow! ctx (judged-workflow judge {:type :custom :purposes #{:learning}}))]
      (run-n! ctx sheet 10)
      (is (h/settle-until! #(= 10 (count (events-of ctx #{:evaluation/assessment-scored}))) :timeout-ms 60000))
      (quiesce!)
      (is (empty? (relevant ctx)))
      (is (empty? (requests ctx))))))

(deftest nothing-counts-while-the-learning-setting-is-off
  (with-ctx [ctx]
    (let [judge (orc/build-workflow! ctx (judge-workflow "judge-with-feedback" true))
          sheet (orc/build-workflow! ctx (judged-workflow judge {:type :custom :purposes #{:learning}}))
          researcher-sheet (random-uuid)
          researcher-node (random-uuid)]
      (is (false? (evaluation/get-learning-judges-enabled? ctx)))
      (run-n! ctx sheet 10)
      (dotimes [_ 10] (complete-node! ctx researcher-sheet (random-uuid) researcher-node :repl-researcher))
      (is (h/settle-until! #(= 10 (count (events-of ctx #{:judge/score-emitted}))) :timeout-ms 60000))
      (quiesce!)
      (is (empty? (relevant ctx)))
      (is (empty? (requests ctx))))))

(deftest a-researcher-counts-toward-its-node-type-and-its-node-in-its-workflow
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [sheet-id (random-uuid)
          node-id (random-uuid)]
      (dotimes [_ 10] (complete-node! ctx sheet-id (random-uuid) node-id :repl-researcher))
      (is (h/settle-until! #(= #{[:node-type :repl-researcher] [:node-instance [sheet-id node-id]]}
                               (targets (requests ctx)))
                           :timeout-ms 30000))
      (quiesce!)
      (is (= 2 (count (requests ctx))) "one request per target")
      (is (= 20 (count (relevant ctx))) "each completion counted toward both targets"))))

(deftest a-researcher-counts-toward-its-emitted-tree-and-its-task-family
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [tree-class (random-uuid)]
      (dotimes [_ 10]
        (command! ctx {:command/name :sheet/record-rlm-tree-execution-completion
                       :sheet-id (random-uuid) :tick-id (random-uuid) :trajectory []
                       :total-usage {:total-tokens 0} :tree-fingerprint "fp-ld1"
                       :status :success :duration-ms 10})
        (let [tick (random-uuid)]
          (es/append (:event-store ctx)
                     {:tenant-id (:tenant-id ctx)
                      :events [(es/->event
                                {:type :harvest/tree-class-occurrence-recorded
                                 :tags #{[:tick tick] [:description-target tree-class]}
                                 :body {:source-sheet-id (random-uuid) :source-tick-id tick
                                        :source-node-id (random-uuid)
                                        :source-completion-event-id (random-uuid)
                                        :assigned-tree-id tree-class :verdict :success
                                        :recorded-at (str (time/now))}})]})))
      (is (h/settle-until! #(= #{[:tree-fingerprint "fp-ld1"] [:tree-class tree-class]}
                               (targets (requests ctx)))
                           :timeout-ms 30000))
      (quiesce!)
      (is (= 2 (count (requests ctx)))))))

(deftest researcher-completions-under-an-assessment-or-optimization-origin-never-count
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [sheet (orc/build-workflow! ctx (orc/workflow (str "ld1-origin-" (random-uuid))
                                           (orc/blackboard bb)
                                           (orc/code "leaf" :fn "ai.obney.orc.ontology.learning-gates-test/leaf"
                                             :reads [:request] :writes [:answer])))
          _ (orc/execute ctx sheet {:request "a"} :timeout-ms 30000
                         :optimization-origin {:optimization-id (random-uuid)})
          optimization-tick (:tick-id (first (events-of ctx #{:sheet/tree-tick-started})))
          _ (orc/execute ctx sheet {:request "b"} :timeout-ms 30000
                         :assessment-origin {:assessment-id (random-uuid)})
          assessment-tick (:tick-id (second (events-of ctx #{:sheet/tree-tick-started})))]
      (is (some? (orc/optimization-origin ctx optimization-tick)))
      (is (some? (orc/assessment-origin ctx assessment-tick)))
      (dotimes [_ 10]
        (complete-node! ctx (random-uuid) optimization-tick (random-uuid) :repl-researcher)
        (complete-node! ctx (random-uuid) assessment-tick (random-uuid) :repl-researcher))
      (quiesce!)
      (is (empty? (relevant ctx)))
      (is (empty? (requests ctx))))))

(deftest a-judged-run-under-an-optimization-origin-is-neither-assessed-nor-counted
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [judge (orc/build-workflow! ctx (judge-workflow "judge-with-feedback" true))
          sheet (orc/build-workflow! ctx (judged-workflow judge {:type :custom :purposes #{:learning}}))]
      (dotimes [_ 10]
        (orc/execute ctx sheet {:request "x"} :timeout-ms 60000
                     :optimization-origin {:optimization-id (random-uuid)}))
      (quiesce!)
      (is (empty? (events-of ctx #{:evaluation/assessment-requested})))
      (is (empty? (relevant ctx)))
      (is (empty? (requests ctx))))))

(deftest nodes-inside-a-judge-workflow-never-count
  (with-ctx [ctx]
    (set-learning! ctx true)
    (let [judge (orc/build-workflow! ctx (judge-workflow "judge-with-feedback" true))
          sheet (orc/build-workflow! ctx (judged-workflow judge {:type :custom :purposes #{:learning}}))]
      (run-n! ctx sheet 10)
      (is (h/settle-until! #(= 10 (count (events-of ctx #{:judge/score-emitted}))) :timeout-ms 60000))
      (quiesce!)
      (is (some? (seq (relevant ctx))))
      (is (not-any? #(= judge (first (:target-id %))) (filter #(= :node-instance (:target-type %)) (relevant ctx)))
          "no node of the judge's own workflow is a target")
      (let [judge-ticks (into #{} (comp (filter #(= judge (:sheet-id %))) (map :tick-id))
                              (events-of ctx #{:sheet/tree-tick-started}))]
        (is (seq judge-ticks) "the judge ran")
        (is (every? #(some? (orc/assessment-origin ctx %)) judge-ticks))
        (dotimes [_ 10] (complete-node! ctx judge (first judge-ticks) (random-uuid) :repl-researcher))
        (quiesce!)
        (is (not-any? #(= :node-type (:target-type %)) (relevant ctx)))))))

(deftest a-queued-threshold-request-handled-after-switching-off-is-skipped
  (with-ctx [ctx]
    (let [provider (::provider ctx)]
      (is (false? (evaluation/get-learning-judges-enabled? ctx)))
      (command! ctx {:command/name :living-description/request-consolidation
                     :target-type :node-type :target-id :llm :on-demand? false})
      (is (h/settle-until! #(seq (skips ctx)) :timeout-ms 30000))
      (let [[skip] (skips ctx)
            [request] (requests ctx)]
        (is (= :learning-off (:reason skip)))
        (is (= (:event/id request) (:request-id skip)) "the skip answers the request")
        (is (empty? (events-of ctx #{:living-description/node-type-description-updated})))
        (is (empty? (orc/scripted-provider-requests provider)) "no model call")))))

(deftest an-on-demand-request-is-honoured-while-the-setting-is-off
  (with-ctx [ctx]
    (let [provider (::provider ctx)]
      (is (false? (evaluation/get-learning-judges-enabled? ctx)))
      (command! ctx {:command/name :living-description/request-consolidation
                     :target-type :node-type :target-id :llm :on-demand? true})
      (is (h/settle-until! #(some (comp #{:no-operations-proposed} :reason) (skips ctx)) :timeout-ms 60000)
          "the claim reflection ran and proposed nothing")
      (is (empty? (filter #(= :learning-off (:reason %)) (skips ctx))))
      (is (seq (orc/scripted-provider-requests provider)))
      (let [[request] (requests ctx)]
        (is (true? (:on-demand? request)) "a plain node with no judges, setting off")
        (is (= :skipped
               (:status (ontology/get-consolidation-outcome ctx (:event/id request)))))))))

(deftest a-consolidations-own-reflection-never-counts
  (with-ctx [ctx]
    (set-learning! ctx true)
    (command! ctx {:command/name :living-description/request-consolidation
                   :target-type :node-type :target-id :llm :on-demand? true})
    (is (h/settle-until! #(some (comp #{:no-operations-proposed} :reason) (skips ctx)) :timeout-ms 60000))
    (is (h/settle-until! #(seq (events-of ctx #{:sheet/node-execution-completed})) :timeout-ms 10000)
        "the reflection ran as an ordinary workflow")
    (quiesce!)
    (is (empty? (relevant ctx)))))

(deftest completion-history-of-other-nodes-requests-no-consolidation
  (with-ctx [ctx]
    (let [sheet-id (random-uuid)
          node-id (random-uuid)
          completion (fn [node-type]
                       (es/->event {:type :sheet/node-execution-completed
                                    :tags #{[:tick (random-uuid)]}
                                    :body {:sheet-id sheet-id :tick-id (random-uuid) :node-id node-id
                                           :node-type node-type :status :success :writes {}
                                           :duration-ms 10}}))]
      (is (not (:cognitect.anomalies/category
                 (es/append (:event-store ctx)
                            {:tenant-id (:tenant-id ctx)
                             :events (vec (for [t [:llm :code :llm :code :llm :code :llm :code :llm :code
                                                   :llm :code :llm :code :llm :code :llm :code :llm :code
                                                   :llm :code :llm :code :llm :code :llm :code :llm :code]]
                                            (completion t)))}))))
      (set-learning! ctx true)
      (quiesce!)
      (is (= 0 (ontology/get-consolidation-delta ctx :node-type :llm))
          "the history of a non-researcher node counts toward nothing")
      (is (= 0 (ontology/get-consolidation-delta ctx :node-instance [sheet-id node-id])))
      (dotimes [_ 10] (complete-node! ctx sheet-id (random-uuid) node-id :llm))
      (quiesce!)
      (is (empty? (relevant ctx)))
      (is (empty? (requests ctx)) "so no consolidation is requested for those nodes"))))

(deftest a-threshold-request-skipped-as-learning-off-never-replays-history
  (with-ctx [ctx]
    (let [cut-overs (atom 0)
          real-cut-over! commands/cut-over!]
      (with-redefs [commands/cut-over! (fn [& args] (swap! cut-overs inc) (apply real-cut-over! args))]
        (is (false? (evaluation/get-learning-judges-enabled? ctx)))
        (command! ctx {:command/name :living-description/request-consolidation
                       :target-type :node-type :target-id :llm :on-demand? false})
        (is (h/settle-until! #(seq (skips ctx)) :timeout-ms 30000))
        (quiesce!)
        (is (= :learning-off (:reason (first (skips ctx)))))
        (is (zero? @cut-overs) "the skip is decided before the tenant's history is cut over")
        (is (empty? (events-of ctx #{:living-description/learning-history-replayed}))
            "no history was replayed")))))

;; --- The crossing identity of the relevant-learning counter ---

(defn- crossing-tag [event]
  (some (fn [[k v]] (when (= :crossing k) v)) (:event/tags event)))

(deftest the-first-threshold-of-relevant-events-requests-despite-an-old-counters-crossings
  (testing "a store whose old counter recorded crossing 1 (one threshold of every completion)
            for the researcher node type"
    (with-ctx [ctx]
      (set-learning! ctx true)
      (let [old-identity (logic/stable-uuid-from (str "node-type" ":" :repl-researcher ":crossing-" 1))
            old-request (es/->event {:type :living-description/consolidation-requested
                                     :tags #{[:description-target (logic/stable-uuid-from "node-type:repl-researcher")]
                                             [:crossing old-identity]}
                                     :body {:target-type :node-type :target-id :repl-researcher
                                            :on-demand? false :requested-at (logic/now-str)}})]
        (is (not (:cognitect.anomalies/category
                   (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events [old-request]}))))
        (is (= 1 (count (requests ctx))))
        (dotimes [_ 10] (complete-node! ctx (random-uuid) (random-uuid) (random-uuid) :repl-researcher))
        (is (h/settle-until! #(= 2 (count (filter (comp #{:repl-researcher} :target-id) (requests ctx))))
                             :timeout-ms 30000)
            "the first threshold of relevant events requests a consolidation")
        (quiesce!)
        (let [[_ new-request :as node-type-requests]
              (filter (comp #{:repl-researcher} :target-id) (requests ctx))]
          (is (= 2 (count node-type-requests)) "exactly one new request")
          (is (not= old-identity (crossing-tag new-request))
              "the new counter's crossing has its own identity"))))))

(def ^:private researcher-tree-code
  "(emit-tree! [:sequence [:llm {:instruction \"Answer\" :writes [:out]}] [:final {:keys [:out]}]])")

(defn- fake-judge-reply [module]
  {:outputs (into {}
                  (map (fn [{:keys [name spec]}]
                         [name (cond
                                 (= :band name) 4
                                 (= :feedback name) "fine"
                                 (and (vector? spec) (= :vector (first spec))) []
                                 :else "ok")]))
                  (:outputs module))
   :usage {:total-tokens 1}
   :model "fake-judge-model"})

(deftest an-attached-judge-grades-answer-and-tree-with-learning-off-and-nothing-is-learned
  (testing "learning off, a judge attached to a researcher: the answer and the emitted tree are graded and scored, and no learning event follows"
    (with-ctx [ctx]
      (let [calls (atom 0)
            sheet (orc/build-workflow!
                    ctx
                    (orc/workflow (str "ld1-researcher-" (random-uuid))
                      (orc/blackboard {:out [:string {:description "Output"}]})
                      (orc/judges {:answer {:type :completeness :criteria "The output is present."}
                                   :shape {:type :heuristic-structural}})
                      (orc/repl-researcher "researcher"
                        :instruction "Produce the output"
                        :writes [:out]
                        :judges ["answer" "shape"]
                        :rlm {:recursive? false})))]
        (is (false? (evaluation/get-learning-judges-enabled? ctx)))
        (with-redefs [llm/predict
                      (fn [_provider module _inputs _options]
                        (cond
                          (some #(= :band (:name %)) (:outputs module))
                          (fake-judge-reply module)
                          (= 1 (swap! calls inc))
                          {:outputs {:code researcher-tree-code :out "x"}
                           :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}
                          :else
                          {:outputs {:code "(final! {:out \"x\"})" :out "x"}
                           :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}))]
          (let [result (orc/execute ctx sheet {} :timeout-ms 30000)]
            (is (= :success (:status result)) (pr-str result))
            (is (seq (events-of ctx #{:rlm/tree-generated})) "the researcher emitted a tree")
            (is (h/settle-until! #(= #{"answer" "shape"}
                                     (into #{} (map :judge-name) (events-of ctx #{:evaluation/assessment-scored})))
                                 :timeout-ms 30000))
            (quiesce!)
            (is (= #{"answer" "shape"}
                   (into #{} (map :judge-name) (events-of ctx #{:evaluation/assessment-scored})))
                (pr-str (events-of ctx #{:evaluation/assessment-failed :evaluation/assessment-ungradable})))
            (is (empty? (relevant ctx)))
            (is (empty? (requests ctx)))
            (is (empty? (events-of ctx #{:living-description/claim-deltas-recorded})))))))))

(deftest a-custom-judge-declared-with-the-public-schema-grades-a-researcher-answer-and-tree
  (testing "learning off, a custom code judge whose :host-outputs uses the public host-values schema is attached to a researcher: it receives the answer and the generated tree and scores"
    (with-ctx [ctx]
      (reset! seen-by-custom-judge [])
      (let [calls (atom 0)
            judge-sheet (orc/build-workflow!
                          ctx
                          (orc/workflow (str "ld1-public-schema-judge-" (random-uuid))
                            (orc/blackboard
                              {:host-inputs (evaluation/host-values "Values the assessed node read")
                               :host-outputs (evaluation/host-values "Values the assessed node wrote")
                               :host-instruction [:string {:description "Host instruction"}]
                               :score :double
                               :feedback [:string {:description "Feedback"}]})
                            (orc/code "judge-step"
                              :fn "ai.obney.orc.ontology.learning-gates-test/record-host-outputs"
                              :reads [:host-inputs :host-outputs :host-instruction]
                              :writes [:score :feedback])))
            sheet (orc/build-workflow!
                    ctx
                    (orc/workflow (str "ld1-researcher-custom-" (random-uuid))
                      (orc/blackboard {:out [:string {:description "Output"}]})
                      (orc/judges {:custom {:type :custom :sheet-id judge-sheet}})
                      (orc/repl-researcher "researcher"
                        :instruction "Produce the output"
                        :writes [:out]
                        :judges ["custom"]
                        :rlm {:recursive? false})))]
        (is (false? (evaluation/get-learning-judges-enabled? ctx)))
        (with-redefs [llm/predict
                      (fn [_provider _module _inputs _options]
                        (if (= 1 (swap! calls inc))
                          {:outputs {:code researcher-tree-code :out "x"}
                           :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}
                          {:outputs {:code "(final! {:out \"x\"})" :out "x"}
                           :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}))]
          (let [result (orc/execute ctx sheet {} :timeout-ms 30000)]
            (is (= :success (:status result)) (pr-str result))
            (is (seq (events-of ctx #{:rlm/tree-generated})) "the researcher emitted a tree")
            (is (h/settle-until! #(seq (events-of ctx #{:evaluation/assessment-scored})) :timeout-ms 30000)
                (pr-str (events-of ctx #{:evaluation/assessment-failed :evaluation/assessment-ungradable})))
            (quiesce!)
            (let [seen (first @seen-by-custom-judge)]
              (is (= "x" (:out seen)) (pr-str seen))
              (is (= :sequence (first (:generated-tree-raw seen))) (pr-str (keys seen)))
              (is (vector? (:iterations seen)) (pr-str (keys seen))))
            (is (empty? (relevant ctx)))))))))
