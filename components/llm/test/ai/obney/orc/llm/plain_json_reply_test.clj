(ns ai.obney.orc.llm.plain-json-reply-test
  "ReplyValuesTravelInPlainJsonForm: a reply contract type with a plain JSON
   form is requested in that form and converted to its declared type on
   arrival, then checked against the whole declared schema."
  (:require [clojure.test :refer [deftest is]]
            [cheshire.core :as json]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]))

(defn- register! [name]
  (llm/register-provider! name {:provider :openrouter :model "controlled/model"
                                :config {:api-key "synthetic-not-sent"}}))

(defn- spec-of [schema]
  {:instructions "Answer." :inputs [] :outputs [{:name :v :spec schema}]})

(defn- ask [provider schema reply options]
  (let [captured (atom nil)]
    (with-redefs [http/post (fn [_ request]
                              (reset! captured (json/parse-string (:body request) true))
                              (future {:status 200
                                       :body {:id "r" :model "controlled/resolved"
                                              :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                                              :choices [{:finish_reason "stop"
                                                         :message {:role "assistant"
                                                                   :content (json/generate-string {:v reply})}}]}}))]
      (let [result (try (llm/predict provider (spec-of schema) {} (merge {:validate? true} options))
                        (catch Exception e e))]
        {:request @captured :result result}))))

(defn- wire-schema [request]
  (get-in request [:response_format :json_schema :schema :properties :v]))

(defn- strict? [request] (some? (:response_format request)))

(deftest a-keyword-list-inside-a-map-list-travels-as-text
  (register! :pj-keyword)
  (let [schema [:vector [:map [:trait :string] [:reads [:vector :keyword]]]]
        {:keys [request result]} (ask :pj-keyword schema [{:trait "t" :reads ["read" "write"]}] {})]
    (is (strict? request))
    (is (= "string" (get-in (wire-schema request) [:items :properties :reads :items :type])))
    (is (= {:v [{:trait "t" :reads [:read :write]}]} result))))

(deftest a-uuid-travels-as-text-and-a-bad-one-is-a-contract-miss
  (register! :pj-uuid)
  (let [good (ask :pj-uuid :uuid "6f1c1f0e-8c53-4c5b-9a53-0d7a3a0f6a11" {})
        bad (ask :pj-uuid :uuid "not-a-uuid" {})]
    (is (= "string" (:type (wire-schema (:request good)))))
    (is (= {:v #uuid "6f1c1f0e-8c53-4c5b-9a53-0d7a3a0f6a11"} (:result good)))
    (is (instance? Exception (:result bad)))))

(deftest a-set-travels-as-an-array-and-duplicates-collapse
  (register! :pj-set)
  (let [{:keys [request result]} (ask :pj-set [:set :string] ["a" "b" "a"] {})]
    (is (= "array" (:type (wire-schema request))))
    (is (= {:v #{"a" "b"}} result))))

(deftest constrained-values-travel-as-their-base-type
  (register! :pj-constrained)
  (doseq [[schema type] [[[:and :int [:> 0]] "integer"] [pos-int? "integer"] [[:re #"^a+$"] "string"]]]
    (let [{:keys [request]} (ask :pj-constrained schema (if (= "string" type) "aa" 3) {})]
      (is (strict? request) (pr-str schema))
      (is (= type (:type (wire-schema request))) (pr-str schema))))
  (is (instance? Exception (:result (ask :pj-constrained [:and :int [:> 0]] -2 {}))))
  (is (instance? Exception (:result (ask :pj-constrained [:re #"^a+$"] "bbb" {})))))

(deftest a-custom-function-or-a-tuple-keeps-marker-and-refuses-explicit-strict
  (register! :pj-unplain)
  (doseq [schema [[:fn {:error/message "opaque"} string?] [:tuple :int :int]]]
    (is (nil? (:output-mode (llm/preflight-provider! :pj-unplain (spec-of schema) {}))) (pr-str schema))
    (is (thrown-with-msg? Exception #"Unsupported strict output contract"
                          (llm/preflight-provider! :pj-unplain (spec-of schema)
                                                   {:output-mode :json-schema})))))
