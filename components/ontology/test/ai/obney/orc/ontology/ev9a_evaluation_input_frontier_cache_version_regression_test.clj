(ns ai.obney.orc.ontology.ev9a-evaluation-input-frontier-cache-version-regression-test
  "EV-9A durable cache regression for entity-fields.CompetencyQuestionEvaluation."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.fressian-util.interface :as fressian-util]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.read-model-processor-v2.core :as rmp-core]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- project-question-evidence [events]
  (reduce read-models/question-evidence* {} events))

(defn- pre-canonical-input-frontier-state [state]
  (update-vals
   state
   (fn [questions]
     (mapv (fn [question]
             (update question :evaluations
                     #(mapv (fn [evaluation]
                              (dissoc evaluation :input-frontier))
                            %)))
           questions))))

(deftest changed-evaluation-shape-invalidates-persisted-version-two-cache
  (testing "a pre-change v2 projection cannot mask canonical frontier replay"
    (h/with-async-test-context [ctx]
      (let [seed "evaluation-input-frontier-cache-version"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A Evaluation cache version" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [result (ownership/settle-and-evaluate!
                        ctx fixture ontology-id seed scenario)
                events (into []
                             (es/read (:event-store ctx)
                                      {:tenant-id (:tenant-id ctx)
                                       :types read-models/question-evidence-events}))
                rebuilt-state (project-question-evidence events)
                stale-state (pre-canonical-input-frontier-state rebuilt-state)
                watermark (:event/id (peek events))
                cache-key
                (rmp-core/format-scoped-key
                 "evolution-question-evidence" 2 (:tenant-id ctx))
                events-before (h/read-all-events ctx)
                _ (rmp/l1-clear!)
                _ (kv/put! (:cache ctx)
                           {:k cache-key
                            :v (fressian-util/encode
                                {:data stale-state :watermark watermark})})
                _ (rmp/l1-clear!)
                persisted
                (fressian-util/decode
                 (kv/get! (:cache ctx) {:k cache-key}))
                question
                (ontology/get-evolution-competency-question
                 ctx (:run-id scenario)
                 (get-in scenario [:question :question-id]))
                evaluation (first (:evaluations question))
                frontier (:producer-input-frontier result)
                rebuilt-evaluation
                (get-in rebuilt-state
                        [(:run-id scenario) 0 :evaluations 0])]
            (is (seq events) "historical Question evidence is durable")
            (is (uuid? watermark) "the persisted cache is caught up to the log")
            (is (= frontier (:input-frontier rebuilt-evaluation))
                "replaying the historical events with the current reducer restores the canonical field")
            (is (nil? (get-in stale-state
                              [(:run-id scenario) 0 :evaluations 0 :input-frontier]))
                "the seeded version-2 cache has the exact pre-change Evaluation shape")
            (is (= stale-state (:data persisted))
                "the pre-change projection is persisted in the real L2 cache")
            (is (= watermark (:watermark persisted)))
            (is (= frontier (:producer-input-frontier evaluation))
                "the stale projection still carries the legacy compatibility field")
            (is (= events-before (h/read-all-events ctx))
                "projection recovery is read-only")
            (is (= frontier (:input-frontier evaluation))
                "the read-model version must invalidate v2 so public projection replays the durable frontier events"))
          (finally
            (ownership/release-run! scenario)))))))
