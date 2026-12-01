(ns ai.obney.orc.gepa.code-step-registration-test
  "Every code step a GEPA workflow names resolves through the integrations
   registry, so a persisted workflow finds its step in a fresh process. The step
   names are read from the workflows the public builders produce, in every shape
   a run can take, so a step added without registering it fails here."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.interface]
            [ai.obney.orc.integrations.interface :as integrations]
            [clojure.test :refer [deftest is]]))

(def ^:private contract
  {:input-keys [:question] :output-keys [:answer] :schemas {:answer :string}})

(def ^:private judges
  {:weights {:grounding 1.0} :adapters {:grounding (random-uuid)} :evidence-schemas {}})

(defn- workflows []
  (let [sheet-id (random-uuid)
        round (fn [config components template]
                (logic/round-workflow {:evaluate-sheet-id sheet-id :contract contract
                                       :config (assoc config :reflection-prompt-template template)
                                       :components components}))]
    [(logic/evaluate-example-workflow {:target-sheet-id sheet-id :contract contract})
     (logic/evaluate-example-workflow {:target-sheet-id sheet-id :contract contract :judges judges})
     (logic/judge-adapter-workflow {:dim :grounding :judge-sheet-id sheet-id
                                    :blackboard {:rubric :string}})
     (round {} ["a"] nil)
     (round {:use-merge true} ["a" "b"] {"a" "<curr_param> <side_info>" "b" "<curr_param> <side_info>"})
     (logic/carry-workflow {:evaluate-sheet-id sheet-id :contract contract :config {}})
     (logic/optimization-workflow {:evaluate-sheet-id sheet-id :round-sheet-id sheet-id
                                   :carry-sheet-id sheet-id :contract contract :config {}})]))

(defn- code-steps [workflow]
  (->> (tree-seq coll? seq workflow)
       (filter #(and (string? %) (re-matches #"ai\.obney\.orc\.gepa\.core\.[\w.-]+/[\w-]+" %)))
       set))

(deftest every-code-step-of-the-workflows-is-registered
  (let [steps (into #{} (mapcat code-steps) (workflows))]
    (is (>= (count steps) 20) (pr-str steps))
    (is (contains? steps "ai.obney.orc.gepa.core.todo-processors/tree-merge-child"))
    (doseq [step (sort steps)]
      (is (some? (integrations/code-function (symbol step)))
          (str step " is not registered with the integrations registry")))))
