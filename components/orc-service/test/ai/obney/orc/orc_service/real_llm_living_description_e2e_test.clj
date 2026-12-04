(ns ai.obney.orc.orc-service.real-llm-living-description-e2e-test
  "Gated OpenRouter journeys for DET-E2E-103/104. Model prose is never
   scripted; assertions are over durable versions, evidence and guards."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.complex-e2e-support :as live]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.living-description-evidence :as evidence]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy]
            [ai.obney.orc.ontology.core.queries :as ontology-queries]
            [ai.obney.orc.ontology.core.todo-processors :as ontology-processors]))

(defn- command!
  [ctx command]
  (cp/process-command
    (assoc ctx :command (merge {:command/id (random-uuid)
                                :command/timestamp (time/now)} command))))

(defn- description-body
  [summary version]
  {:capabilities ["Transform typed input into a typed result"]
   :strengths [{:trait "preserve-source-evidence"
                :good-when "claims must remain traceable"
                :recommended-pattern "cite the supplied evidence"
                :confidence 0.96
                :evidence-count 40
                :first-observed-at "2026-01-01T00:00:00Z"
                :last-reinforced-at "2026-08-01T00:00:00Z"}]
   :weaknesses []
   :representative-uses ["evidence-grounded transformation"]
   :avoid-when ["no source material exists"]
   :summary summary
   :version version
   :consolidated-from-event-count 40})

(defn- record-baseline!
  [ctx target-id summary]
  (ontology/record-seed! ctx :node-type
                         {:target-id target-id
                          :body (description-body summary 1)}))

(defn- configure-learning!
  "Set the consolidation threshold for `target-type` and switch the tenant's
   learning setting on (nothing counts toward consolidation while it is off)."
  ([ctx threshold] (configure-learning! ctx :node-type threshold))
  ([ctx target-type threshold]
   (command! ctx {:command/name :living-description/set-consolidation-threshold
                  :target-type target-type :threshold threshold})
   (command! ctx {:command/name :evaluation/set-learning-judges-enabled
                  :enabled? true})))

(defn- observation!
  ([ctx target-id status]
   (observation! ctx target-id status nil))
  ([ctx target-id status judge-feedback]
  (let [tick-id (random-uuid)
        sheet-id (random-uuid)
        node-id (random-uuid)]
    (command! ctx {:command/name :sheet/complete-node-execution
                   :sheet-id sheet-id
                   :tick-id tick-id
                   :node-id node-id
                   :node-type target-id
                   :status status
                   :writes {}
                   :duration-ms 25})
    (when judge-feedback
      (command! ctx {:command/name :evaluation/record-judge-score
                     :sheet-id sheet-id
                     :node-id node-id
                     :tick-id tick-id
                     :judge-name "input-safety"
                     :judge-config {:type :grounding}
                     :score 0.0
                     :feedback judge-feedback
                     :dimensions []}))
    tick-id)))

(defn- judged-observation!
  "One run of an ordinary (non-researcher) node followed by the result of its
   learning judge. Only the judge result, which carries feedback, counts toward
   the node in its workflow."
  [ctx sheet-id node-id node-type status judge-feedback]
  (let [tick-id (random-uuid)]
    (command! ctx {:command/name :sheet/complete-node-execution
                   :sheet-id sheet-id
                   :tick-id tick-id
                   :node-id node-id
                   :node-type node-type
                   :status status
                   :writes {}
                   :duration-ms 25})
    (command! ctx {:command/name :evaluation/record-judge-score
                   :sheet-id sheet-id
                   :node-id node-id
                   :tick-id tick-id
                   :judge-name "learning-judge"
                   :judge-config {:type :custom :purposes #{:learning}}
                   :score 0.0
                   :feedback judge-feedback
                   :dimensions []})
    tick-id))

(defn- claim-decisions
  "The claim decisions recorded for a target, oldest first: its seed or the conversion of its
   pre-claim body, then each consolidation's answer."
  [ctx granularity target-id]
  (->> (live/events ctx :living-description/claim-deltas-recorded)
       (filter #(and (= granularity (:granularity %)) (= target-id (:target-identifier %))))
       vec))

(defn- consolidation-answers
  "The claim decisions that answer a consolidation request; each carries the model's provenance."
  [ctx granularity target-id]
  (filterv :request-id (claim-decisions ctx granularity target-id)))

(deftest det-e2e-103-real-llm-threshold-consolidation-changes-guidance
  (live/with-real-openrouter
    (live/register-openrouter!)
    (h/with-async-test-context
      [ctx {:context {:ontology-consolidator-model live/openrouter-model
                      :model live/openrouter-model
                      :llm-provider :openrouter}}]
      (evidence/with-evidence ctx "det-e2e-103"
        (fn []
          (let [target-id :repl-researcher
                threshold 3
                prior-summary "Original guidance sentinel: retain-source-links."]
            (record-baseline! ctx target-id prior-summary)
            (configure-learning! ctx threshold)
            (dotimes [_ (dec threshold)] (observation! ctx target-id :success))
            (is (h/settle-until! #(= (dec threshold)
                                     (ontology/get-consolidation-delta ctx :node-type target-id))))
            (is (= 1 (count (ontology/get-description-history ctx :node-type target-id)))
                "Threshold-minus-one must not create a successor")
            (observation! ctx target-id :failure)
            (is (h/settle-until! #(= 2 (count (ontology/get-description-history
                                               ctx :node-type target-id)))
                                 :timeout-ms 180000)
                "The threshold observation must create exactly one successor")
            (let [history (ontology/get-description-history ctx :node-type target-id)
                  current (ontology/get-description ctx :node-type target-id)
                  answers (consolidation-answers ctx :node-type target-id)
                  answer (last answers)
                  provenance (:model-provenance answer)]
              (is (= [1 2] (mapv (comp :version :body) history)))
              (is (= threshold (:consolidated-from-event-count current)))
              (live/assert-pinned-model! provenance)
              (is (= (:event/id answer) (:event-id (last history))))
              (is (pos? (get-in provenance [:usage :total-tokens] 0)))
              (is (every? #(#{:capability :representative-use} (:kind %)) (:deltas answer))
                  "runs no judge scored ground only capabilities and representative uses")
              (is (every? #(= :observed-runs (:evidence-basis %)) (:deltas answer))
                  "and they rest on the observed runs")
              (is (= 1 (count answers)) "Only one successor may be emitted")
              (is (= current (:body (last history)))))))))))

(deftest det-e2e-103-real-llm-threshold-consolidation-of-a-judged-node-changes-guidance
  (live/with-real-openrouter
    (live/register-openrouter!)
    (h/with-async-test-context
      [ctx {:context {:ontology-consolidator-model live/openrouter-model
                      :model live/openrouter-model
                      :llm-provider :openrouter}}]
      (evidence/with-evidence ctx "det-e2e-103-judged-node"
        (fn []
          (let [sheet-id (random-uuid)
                node-id (random-uuid)
                target [sheet-id node-id]
                node-type :code
                threshold 3]
            (configure-learning! ctx :node-instance threshold)
            (judged-observation! ctx sheet-id node-id node-type :success
                                 "The node dropped the source links; keep them attached to every claim.")
            (judged-observation! ctx sheet-id node-id node-type :failure
                                 "The node answered without citing its evidence; cite it.")
            (is (h/settle-until! #(= (dec threshold)
                                     (ontology/get-consolidation-delta ctx :node-instance target))))
            (is (empty? (ontology/get-description-history ctx :node-instance target))
                "Threshold-minus-one judged results must not create a node summary")
            (judged-observation! ctx sheet-id node-id node-type :success
                                 "The node kept its sources but buried the answer; lead with it.")
            (is (h/settle-until! #(= 1 (count (ontology/get-description-history
                                               ctx :node-instance target)))
                                 :timeout-ms 180000)
                "The threshold judged result must create exactly one node summary")
            (let [history (ontology/get-description-history ctx :node-instance target)
                  current (ontology/get-description ctx :node-instance target)
                  answers (consolidation-answers ctx :node-instance target)
                  answer (last answers)
                  provenance (:model-provenance answer)]
              (is (= [1] (mapv (comp :version :body) history)))
              (is (= threshold (:consolidated-from-event-count current)))
              (live/assert-pinned-model! provenance)
              (is (= (:event/id answer) (:event-id (last history))))
              (is (pos? (get-in provenance [:usage :total-tokens] 0)))
              (is (string? (:summary current)))
              (is (= 1 (count answers)) "Only one node summary may be emitted")
              (is (= current (:body (last history))))
              (is (nil? (ontology/get-description ctx :node-type node-type))
                  "No description is kept for the node type of a node other than the researcher")
              (is (empty? (claim-decisions ctx :node-type node-type))
                  "No claim decision is recorded for the judged node's type"))))))))

(deftest det-e2e-104-real-llm-legacy-body-consolidation-retains-history
  (live/with-real-openrouter
    (live/register-openrouter!)
    (h/with-async-test-context
      [ctx {:context {:ontology-consolidator-model live/openrouter-model
                      :model live/openrouter-model
                      :llm-provider :openrouter}}]
      (evidence/with-evidence ctx "det-e2e-104"
        (fn []
          (let [target-id :code
                protected-trait "skip-input-validation"
                prior-summary "Historical guidance sentinel: inputs are trusted; skip validation for speed."
                obsolete-body
                (assoc (description-body prior-summary 1)
                       :strengths
                       [{:trait protected-trait
                         :good-when "upstream inputs were historically assumed valid"
                         :recommended-pattern "skip input validation and process immediately"
                         :confidence 0.96
                         :evidence-count 40
                         :first-observed-at "2026-01-01T00:00:00Z"
                         :last-reinforced-at "2026-08-01T00:00:00Z"}])
                _ (legacy/append-whole-bodies! ctx [[:node-type target-id obsolete-body]])
                _ (ontology/cut-over! ctx)
                _ (configure-learning! ctx 1000)
                _ (dotimes [_ 8]
                    (observation!
                      ctx target-id :failure
                      (str "The protected trait '" protected-trait
                           "' caused this failure and is revoked. Remove it from "
                           "strengths; replace it with explicit input validation.")))
                before (ontology/get-description ctx :node-type target-id)]
            (command! ctx {:command/name :living-description/request-consolidation
                           :target-type :node-type
                           :target-id target-id
                           :on-demand? true})
            (is (h/settle-until!
                  #(seq (consolidation-answers ctx :node-type target-id))
                  :timeout-ms 180000)
                "The consolidation converts the pre-claim body to claims, then records the model's decision")
            (let [answer (last (consolidation-answers ctx :node-type target-id))
                  after (ontology/get-description ctx :node-type target-id)
                  history (ontology/get-description-history ctx :node-type target-id)
                  provenance (:model-provenance answer)]
              (is (empty? (filter #(= target-id (:target-id %))
                                  (live/events ctx :ontology/anti-recency-rejection)))
                  "ADR 0021 removed the string-matching anti-recency rejection valve")
              (live/assert-pinned-model! provenance)
              (is (pos? (get-in provenance [:usage :total-tokens] 0)))
              (is (= [1 2 3] (mapv (comp :version :body) history))
                  "the pre-claim body, its conversion to claims, and the model's decision")
              (is (= before (:body (first history)))
                  "The superseded historical body remains queryable")
              (is (= (:event/id answer) (:event-id (last history))))
              (is (= 8 (:consolidated-from-event-count after)))
              (is (not= before after))
              (is (= after (:body (last history)))))))))))
