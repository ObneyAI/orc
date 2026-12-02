(ns ai.obney.orc.ontology.q1-strict-reply-test
  "Q1: the description reranker and the domain-family merge judge answer in
   ORC's strict structured reply mode. The model's reply is a declared set of
   typed fields the provider validates, not JSON written inside a string that
   ORC parses itself. Every test drives the real workflow through the scripted
   provider, so the request ORC builds and the reply ORC decodes are the real
   ones."
  (:require [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.interface]
            [ai.obney.orc.ontology.interface.schemas :as schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.llm.interface :as llm]
            [clojure.test :refer [deftest testing is]]
            [malli.core :as m]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/q1-strict-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        base-ctx (merge {:event-store event-store :cache cache :tenant-id (random-uuid)
                         :event-pubsub ps
                         :command-registry (cp/global-command-registry)
                         :query-registry (qp/global-query-registry)
                         ::cache-dir cache-dir}
                        overrides)
        processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                        :handler-fn handler-fn :context base-ctx})))
                              {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(defmacro ^:private with-scripted [[ctx provider reply] & body]
  `(let [~provider (keyword (str "q1-" (random-uuid)))
         _# (llm/register-provider! ~provider {:provider :scripted :reply-fn (fn [_#] ~reply)})
         ~ctx (create-context {:llm-provider ~provider})]
     (try ~@body (finally (stop-context ~ctx)))))

(def ^:private candidates
  [{:content "Behavior A." :score 0.8 :document-id ":tree-class:#uuid \"5a08300e-0000-0000-0000-000000000000\""
    :document-metadata {:granularity :node-type :target-id "a" :confidence 0.8 :last-update "2026"}}
   {:content "Behavior B." :score 0.6 :document-id "b"
    :document-metadata {:granularity :node-type :target-id "b" :confidence 0.6 :last-update "2026"}}])

(defn- entry [position fitness coverage]
  {:position position
   :reasoning (str "why " (:document-id (nth candidates (dec position))))
   :fitness_score fitness
   :domain_reasoning "the gap" :domain_coverage coverage})

(def ^:private good-reply
  {:domain_description "Planning a multi-week running programme from a goal race and a current mileage."
   :domain_label "marathon-training-plan"
   :ranked [(entry 1 0.95 :partial)
            (entry 2 0.4 :uncovered)]})

(defn- rerank [ctx]
  (logic/reranker-rerank! ctx {:query "q" :intent "i" :candidates candidates}))

(deftest reranker-asks-in-strict-structured-reply-mode
  (with-scripted [ctx provider good-reply]
    (rerank ctx)
    (let [request (first (llm/scripted-provider-requests provider))
          schema (get-in request [:response-format :json_schema :schema])]
      (testing "the request is a strict json_schema request, not a function-calling request with one string"
        (is (= "json_schema" (get-in request [:response-format :type])))
        (is (true? (get-in request [:response-format :json_schema :strict])))
        (is (nil? (:tools request)) "no submit_response tool carrying a JSON string"))
      (testing "the reply contract: the reply-level fields and a closed vector of entries"
        (is (= ["domain_description" "domain_label" "ranked"] (:required schema)))
        (is (= (set ["domain_description" "domain_label" "ranked"]) (set (keys (:properties schema)))))
        (let [item (get-in schema [:properties "ranked" :items])]
          (is (false? (:additionalProperties item)))
          (is (= #{"position" "reasoning" "fitness_score" "domain_reasoning" "domain_coverage"}
                 (set (:required item))))
          (is (= {:type "number" :minimum 0.0 :maximum 1.0} (get-in item [:properties "fitness_score"])))
          (is (= ["covered" "partial" "uncovered" "unknown"]
                 (get-in item [:properties "domain_coverage" :enum]))))))))

(deftest a-valid-structured-reply-classifies-as-a-valid-json-string-did
  (with-scripted [ctx provider good-reply]
    (let [results (rerank ctx)
          top (first results)]
      (is (= 2 (count results)))
      (is (= (:document-id (first candidates)) (:document-id top))
          "the id with quotes and a uuid round-trips exactly")
      (is (= 0.95 (:fitness-score top)))
      (is (= "why :tree-class:#uuid \"5a08300e-0000-0000-0000-000000000000\"" (:reasoning top)))
      (is (= :partial (:domain-coverage top)))
      (is (= "the gap" (:domain-reasoning top)))
      (testing "the reply-level fields ride on every entry"
        (is (every? #(= "marathon-training-plan" (:domain-label %)) results))
        (is (every? #(= (:domain_description good-reply) (:domain-description %)) results)))
      (is (every? #(m/validate schemas/reranked-result %) results)))))

(deftest a-reply-that-breaks-its-contract-is-a-failed-rerank-not-a-parse-guess
  (with-scripted [ctx provider (assoc-in good-reply [:ranked 0 :fitness_score] 1.7)]
    (is (nil? (rerank ctx)) "the out-of-range fitness is refused; the caller takes its fallback path")))

(deftest the-domain-verdict-schema-carries-the-domain-description
  (is (m/validate schemas/domain-verdict
                  {:domain-coverage :partial :domain-label "l" :domain-reasoning "r"
                   :domain-description "d"}))
  (is (not (m/validate schemas/domain-verdict {:domain-description 5}))
      "the field is declared, so a non-string description is refused")
  (is (not (m/validate schemas/reranked-result
                       {:document-id "a" :reasoning "r" :fitness-score 0.5 :domain-description 5}))))

;; --- merge judge ---

(def ^:private merge-reply
  {:merge_reasoning "Both axes match the marathon family."
   :subject_matter_same :yes :output_kind_same :yes
   :verdict :same :family "fam-1"})

(defn- merge! [ctx]
  (logic/merge-family! ctx {:signature "s" :reasoning "r"
                            :candidates [{:id "fam-1" :label "marathon-training-plan" :description "d"}]}))

(deftest the-merge-judge-asks-in-strict-structured-reply-mode
  (with-scripted [ctx provider merge-reply]
    (merge! ctx)
    (let [request (first (llm/scripted-provider-requests provider))
          schema (get-in request [:response-format :json_schema :schema])]
      (is (= "json_schema" (get-in request [:response-format :type])))
      (is (nil? (:tools request)))
      (is (= ["merge_reasoning" "subject_matter_same" "output_kind_same" "verdict" "family"]
             (:required schema))
          "the reasoning is declared, so asked for, first")
      (is (= ["yes" "no"] (get-in schema [:properties "subject_matter_same" :enum])))
      (is (= ["same" "new" "unknown"] (get-in schema [:properties "verdict" :enum]))))))

(deftest a-structured-merge-reply-yields-the-verdict
  (with-scripted [ctx provider merge-reply]
    (is (= {:kind :same :family "fam-1" :reasoning "Both axes match the marathon family."}
           (dissoc (merge! ctx) :usage))))
  (with-scripted [ctx provider (assoc merge-reply :verdict :new :family nil)]
    (is (= :new (:kind (merge! ctx)))))
  (with-scripted [ctx provider (assoc merge-reply :subject_matter_same :no)]
    (is (= :new (:kind (merge! ctx)))
        "a same beside a no on an axis is still held to its own axis answers")))

(deftest the-axis-answers-are-read-as-keywords-too
  (is (= :same (logic/combine-merge-verdict :same :yes :yes)))
  (is (= :new (logic/combine-merge-verdict :same :no :yes)))
  (is (= :new (logic/combine-merge-verdict :same :yes :no)))
  (is (= :unknown (logic/combine-merge-verdict :same nil :yes)))
  (is (= :unknown (logic/combine-merge-verdict :same :maybe :yes))))
