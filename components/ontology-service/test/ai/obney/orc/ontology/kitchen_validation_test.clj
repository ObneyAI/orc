(ns ai.obney.orc.ontology.kitchen-validation-test
  "A kitchen assistant answers substitution questions from a recipe graph.
   The substitute shares no words with the question and is reachable only
   through kitchen:substitutesFor."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [litellm.router :as router]))

(def graph-id "kitchen")

(defn- unwrap! [result]
  (if (and (map? result) (:cognitect.anomalies/category result))
    (throw (ex-info (:cognitect.anomalies/message result) result))
    result))

(defn- build-kitchen! [ctx]
  (unwrap! (ontology/create-ontology! ctx {:name "Kitchen" :ontology-id graph-id}))
  (doseq [p [{:predicate "kitchen:usedIn" :policy {}}
             {:predicate "kitchen:foldedInto" :policy {:refines ["kitchen:usedIn"]}}
             {:predicate "kitchen:substitutesFor" :policy {:symmetric? true}}]]
    (unwrap! (ontology/register-predicate! ctx graph-id p)))
  (doseq [[uri label desc]
          [["kitchen:buttermilk" "Buttermilk" "Tangy cultured dairy liquid"]
           ["kitchen:pancakes" "Pancakes" "Griddled breakfast cakes"]
           ["kitchen:flour" "Flour" "Milled wheat powder"]
           ["kitchen:soured-milk" "Lemon-soured milk" "Whole milk acidified with lemon juice"]
           ["kitchen:tomato-soup" "Tomato soup" "Simmered puree from ripe fruit"]]]
    (unwrap! (ontology/create-concept! ctx graph-id {:uri uri :label label :description desc})))
  (doseq [[s p t] [["kitchen:buttermilk" "kitchen:usedIn" "kitchen:pancakes"]
                   ["kitchen:flour" "kitchen:foldedInto" "kitchen:pancakes"]
                   ["kitchen:soured-milk" "kitchen:substitutesFor" "kitchen:buttermilk"]]]
    (unwrap! (ontology/create-relationship!
              ctx {:source-ontology-id graph-id :source-uri s
                   :target-ontology-id graph-id :target-uri t :predicate p}))))

(defn- render-context [context concepts relationships]
  (let [cmap (unwrap! (ontology/get-concept-map context {:ontology-ids [graph-id]}))]
    (str/join
     "\n"
     (concat
      (for [{:keys [uri ontology-id]} concepts
            :let [c (get cmap [ontology-id uri])]]
        (str "concept " uri ": " (:label c) " - " (:description c)))
      (for [{:keys [source-uri predicate target-uri]} relationships]
        (str "relationship " source-uri " " predicate " " target-uri))))))

(defn graph-context-node [{:keys [inputs] :as context}]
  (let [hits (unwrap! (ontology/search context graph-id
                                       {:query-text (:question inputs)
                                        :signals #{:lexical}
                                        :limit 3}))
        {:keys [concepts relationships]}
        (when (seq hits)
          (unwrap! (ontology/subgraph context graph-id
                                      {:seeds (mapv :uri hits)
                                       :properties ["kitchen:usedIn" "kitchen:substitutesFor"]
                                       :max-depth 2
                                       :max-concepts 10})))
        reached (remove #(zero? (:depth %)) concepts)
        fused (ontology/fuse {:search hits :graph reached})]
    {:graph-context (render-context context
                                    (take 6 fused)
                                    relationships)}))

(def definition
  (sheet/workflow
   "kitchen-main"
   (sheet/blackboard {:question :string :graph-context :string :answer :string})
   (sheet/sequence
    "main"
    (sheet/code "graph-context"
                :fn "ai.obney.orc.ontology.kitchen-validation-test/graph-context-node"
                :reads [:question] :writes [:graph-context])
    (sheet/llm "answer"
               :instruction "Answer the question from the graph context."
               :reads [:question :graph-context] :writes [:answer]
               :options {:use-function-calling? true}))))

(def question "What can I use instead of buttermilk in pancakes?")

(deftest substitution-only-ingredient-reaches-the-prompt
  (h/with-async-test-context [ctx]
    (build-kitchen! ctx)
    (testing "fixture: soured milk is invisible to lexical search"
      (let [hits (unwrap! (ontology/search ctx graph-id {:query-text question
                                                         :signals #{:lexical}
                                                         :limit 10}))]
        (is (= "kitchen:buttermilk" (:uri (first hits))))
        (is (not-any? #(= "kitchen:soured-milk" (:uri %)) hits))))
    (let [requests (atom [])
          sheet-id (sheet/build-workflow! ctx definition)]
      (with-redefs [router/supports-function-calling? (constantly true)
                    router/completion
                    (fn [_provider request]
                      (swap! requests conj request)
                      {:id "response" :model "fake/model"
                       :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                       :choices [{:finish-reason "tool_calls"
                                  :message {:tool-calls [{:function {:name "submit_response"
                                                                     :arguments "{\"answer\":\"Lemon-soured milk\"}"}}]}}]})]
        (let [result (sheet/execute (assoc ctx :llm-provider :deterministic-provider)
                                    sheet-id {:question question})
              prompt (pr-str @requests)]
          (is (= :success (:status result)) (pr-str (:error result)))
          (is (= 1 (count @requests)))
          (is (str/includes? prompt "Lemon-soured milk"))
          (is (str/includes? prompt "kitchen:substitutesFor"))
          (is (str/includes? prompt "Flour"))
          (is (not (str/includes? prompt "Tomato soup")) prompt)
          (is (string? (get-in result [:outputs :graph-context])))
          (is (= "Lemon-soured milk" (get-in result [:outputs :answer]))))))))
