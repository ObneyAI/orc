(ns ai.obney.orc.orc-service.ev4q-judge-version-isolation-test
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.evaluation.core.judges :as judges]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(defn answer-question [{:keys [inputs]}]
  {:answer (str "answered: " (:question inputs))})

(defn- enable-evaluation! [ctx]
  (let [result (cp/process-command
                (assoc ctx :command
                       {:command/name :ontology/set-living-description-enabled
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :enabled? true}))]
    (is (not (h/is-anomaly? result)))
    (is (h/settle-until! #(ontology/get-living-description-enabled? ctx)))))

(defn- score-events [ctx tick-id]
  (filterv #(and (= :judge/score-emitted (:event/type %))
                 (= tick-id (:tick-id %)))
           (h/read-all-events ctx)))

(deftest exact-published-version-evaluates-with-its-immutable-judge-attachment
  (testing "exact v1 evaluation ignores a later live-draft judge attachment"
    (h/with-async-test-context [ctx]
      (enable-evaluation! ctx)
      (let [v1-config {:type :grounding
                       :criteria "Version one criteria."}
            v2-config {:type :instruction-following
                       :criteria "Changed draft criteria."}
            workflow (orc/workflow
                      "ev4q/version-isolated-judge-resolution"
                      (orc/blackboard {:question :string :answer :string})
                      (orc/judges {:quality-v1 v1-config
                                   :quality-v2 v2-config})
                      (orc/code "answer"
                        :fn "ai.obney.orc.orc-service.ev4q-judge-version-isolation-test/answer-question"
                        :reads [:question]
                        :writes [:answer]
                        :judges ["quality-v1"]))
            sheet-id (orc/build-workflow! ctx workflow)
            draft-node-id (:id (orc/get-root-node ctx sheet-id))
            published (h/run-and-apply!
                       ctx
                       (h/make-publish-version-command sheet-id
                                                       :description "judge v1"))]
        (is (not (h/is-anomaly? published)))
        (is (not (h/is-anomaly?
                  (h/run-and-apply!
                   ctx
                   (h/make-set-node-judges-command
                    sheet-id draft-node-id ["quality-v2"])))))
        (is (= ["quality-v2"]
               (:judges (orc/get-root-node ctx sheet-id)))
            "the live draft control now selects v2")
        (is (= ["quality-v1"]
               (get-in (orc/get-version ctx sheet-id 1)
                       [:snapshot :nodes :judges]))
            "immutable v1 still selects v1")
        (with-redefs [judges/grounding-judge
                      (fn [_]
                        {:grounding-result
                         {:score 0.2 :feedback "v1 durable evidence"}})
                      judges/instruction-following-judge
                      (fn [_]
                        {:instruction-result
                         {:score 0.8 :feedback "v2 mutable evidence"}})]
          (let [result (orc/execute ctx sheet-id {:question "Which version?"}
                                    :use-version 1)
                _ (is (= :success (:status result)))
                _ (is (= 1 (:executed-version result)))
                _ (is (h/settle-until!
                       #(= 1 (count (score-events ctx (:trace-id result))))
                       :timeout-ms 15000))
                score (first (score-events ctx (:trace-id result)))
                projected (evaluation/get-judge-scores
                           ctx sheet-id (:node-id score) (:trace-id result))]
            (is (= "quality-v1" (:judge-name score)))
            (is (= v1-config (:judge-config score)))
            (is (= 0.2 (:score score)))
            (is (= "v1 durable evidence" (:feedback score)))
            (is (= [(select-keys score
                                 [:sheet-id :tick-id :node-id :judge-name
                                  :judge-config :score :feedback :dimensions
                                  :emitted-at])]
                   projected)
                "the public durable projection retains v1 score evidence")))))))
