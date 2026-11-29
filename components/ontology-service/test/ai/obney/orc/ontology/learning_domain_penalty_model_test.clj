(ns ai.obney.orc.ontology.learning-domain-penalty-model-test
  "The domain penalty scores the task against the candidates' guards through a late-interaction
   model the host puts in the context, and the consolidator's query budget comes from a
   truncation report the host supplies, so ORC's components carry no ColBERT dependency. Without
   the model the penalty degrades exactly as it did when ColBERT was absent. Derived from
   DescriptionsAreSearchedInTheLearningOntology (the same reranking and penalties after recall)."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.late-interaction :as li]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private task "refactor: extract a pure helper from the request handler")

(def ^:private candidates
  [{:document-id "A" :fitness-score 0.95
    :avoid-when ["extract or refactor, not a pure rename"]
    :content "behavior-preserving pure rename of a symbol"
    :strengths [{:good-when "a pure rename across files"}]}
   {:document-id "B" :fitness-score 0.80
    :avoid-when ["a one-line config tweak"]
    :content "build/extract/refactor code structure into a helper"
    :strengths [{:good-when "extract a pure helper from a handler"}]}])

(defn- recording-model
  "A late-interaction model that records every text it encodes; a text mentioning \"refactor\"
   matches the query's one row."
  [seen]
  (reify li/LateInteractionModel
    (model-id [_] "recording")
    (encode-query [_ text]
      (swap! seen update :queries (fnil conj []) text)
      {:rows [(float-array [1.0 0.0])]})
    (encode-documents [_ texts]
      (swap! seen update :documents (fnil into []) texts)
      (mapv (fn [t] [{:rows [(float-array [(if (str/includes? t "refactor") 1.0 0.25) 0.5])]
                      :skip (boolean-array 1)}])
            texts))))

(deftest the-penalty-scores-the-guards-through-the-contexts-model
  (let [seen (atom {})
        ctx {:domain-penalty-model (recording-model seen)}
        penalized (logic/penalize-candidates ctx candidates task logic/default-penalty-config)]
    (is (= 2 (count penalized)))
    (is (= [task] (:queries @seen)) "the task is the one query, encoded once for the whole pass")
    (is (every? (set (:documents @seen)) ["extract or refactor, not a pure rename" "a one-line config tweak"])
        "every candidate's guard is scored by the context's model")
    (is (every? #(number? (:cos-avoid %)) penalized) "each candidate is stamped with its guard score")))

(deftest without-a-penalty-model-the-default-config-degrades-to-embeddings
  (let [embedded (atom 0)]
    (with-redefs [logic/embedding-embed-text (fn [s & _] (swap! embedded inc) [(double (count (str s))) 1.0])]
      (let [penalized (logic/penalize-candidates {} candidates task logic/default-penalty-config)]
        (is (= 2 (count penalized)))
        (is (pos? @embedded) "the embedding backend scored the pass, as when ColBERT was absent")))))

(deftest the-query-budget-comes-from-the-hosts-truncation-report
  (is (nil? (logic/query-fits-fn {})) "without the host's report there is no budget to enforce")
  (let [fits? (logic/query-fits-fn {:description-query-truncation (fn [q] {:truncated? (> (count q) 10)})})]
    (is (fits? "short"))
    (is (not (fits? "a query longer than ten characters")))))

(deftest the-penalty-model-keeps-each-guard-whole-as-the-old-rerank-did
  (with-open [encoder ^java.lang.AutoCloseable (colbert/encoder {})]
    (let [ctx {:domain-penalty-model (colbert/model encoder logic/domain-penalty-model-settings)}
          filler (str/join " " (repeat 320 "word"))
          ending " then refactor the request handler into a pure helper"
          scored (into {} (map (juxt :content :score))
                       (logic/penalty-model-rerank ctx {:query "refactor the request handler into a pure helper"
                                                        :documents [filler (str filler ending)]}))]
      (is (= (scored filler) (scored (str filler ending)))
          "a guard longer than the document length is cut, not split, so its ending never scores"))))

(deftest normalization-clamps-to-the-ceiling-and-falls-back-loudly
  (is (= 1.0 (logic/normalize-colbert-score 40.0 :max-score 32.0)) "a score above the ceiling is 1.0")
  (is (= 0.0 (logic/normalize-colbert-score -1.0 :max-score 32.0)) "a negative score is 0.0")
  (is (= 0.5 (logic/normalize-colbert-score 16.0 :max-score 32.0)))
  (is (= 0.5 (logic/normalize-colbert-score 16.0 :max-score 32.0 :method :sigmoid)) "the sigmoid is centred on half the ceiling")
  (is (= (/ 232.0 464.0) (logic/normalize-colbert-score 232.0))
      "without a ceiling, the configured query rows")
  (is (= 464.0 (logic/results-maxsim-ceiling [])) "a collection with no report falls back to the configured query rows"))
