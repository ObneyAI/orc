(ns ai.obney.orc.llm.closed-reply-maps-test
  "ReplyMapsAdmitOnlyDeclaredKeys: every map in a model's reply contract admits
   exactly its declared keys, whether or not the author marked it closed."
  (:require [clojure.test :refer [deftest testing is]]
            [cheshire.core :as json]
            [hato.client :as http]
            [ai.obney.orc.llm.interface :as llm]
            [sio.structured-output :as structured-output]))

(def open-list-spec
  {:instructions "List." :inputs []
   :outputs [{:name :items :spec [:vector [:map [:id :string] [:n :int]]]}]})

(def open-nested-spec
  {:instructions "Describe." :inputs []
   :outputs [{:name :entry :spec [:map [:trait :string]
                                  [:detail [:map [:note :string]]]]}]})

(defn- register! [name]
  (llm/register-provider! name {:provider :openrouter :model "controlled/model"
                                :config {:api-key "synthetic-not-sent"}}))

(defn- sent-request [provider spec options]
  (let [captured (atom nil)]
    (with-redefs [http/post (fn [_ request]
                              (reset! captured (json/parse-string (:body request) true))
                              (future {:status 200
                                       :body {:id "r" :model "controlled/resolved"
                                              :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                                              :choices [{:finish_reason "stop"
                                                         :message {:role "assistant"
                                                                   :content "{\"items\":[]}"}}]}}))]
      (llm/predict provider spec {} (merge {:validate? false} options)))
    @captured))

(defn- all-objects [x]
  (cond (map? x) (concat (when (= "object" (:type x)) [x]) (mapcat all-objects (vals x)))
        (sequential? x) (mapcat all-objects x)
        :else []))

(deftest an-open-list-of-maps-sends-strict-with-closed-items
  (register! :closed-default)
  (let [request (sent-request :closed-default open-list-spec {})
        schema (get-in request [:response_format :json_schema :schema])]
    (is (some? (:response_format request)))
    (is (seq (all-objects schema)))
    (is (every? #(false? (:additionalProperties %)) (all-objects schema)))))

(deftest an-explicit-json-schema-mode-compiles-an-open-nested-map
  (register! :closed-json-schema)
  (let [result (llm/preflight-provider! :closed-json-schema open-nested-spec
                                        {:output-mode :json-schema})]
    (is (= :json-schema (:output-mode result)))))

(deftest an-explicit-function-calling-mode-compiles-an-open-nested-map
  (register! :closed-function)
  (let [result (llm/preflight-provider! :closed-function open-nested-spec
                                        {:output-mode :function-calling})]
    (is (= :function-calling (:output-mode result)))))

(deftest close-reply-maps-closes-every-map-and-keeps-properties
  (is (= [:vector [:map {:closed true} [:id {:optional true :description "d"} :string]
                   [:inner [:maybe [:map {:closed true} [:a :int]]]]]]
         (llm/close-reply-maps
          [:vector [:map [:id {:optional true :description "d"} :string]
                    [:inner [:maybe [:map [:a :int]]]]]])))
  (is (= [:map {:closed true}] (llm/close-reply-maps [:map]))))

(defn- marker-reply [provider items-json]
  (with-redefs [http/post (fn [_ _]
                            (future {:status 200
                                     :body {:id "r" :model "controlled/resolved"
                                            :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                                            :choices [{:finish_reason "stop"
                                                       :message {:role "assistant"
                                                                 :content (str "[[ ## items ## ]]\n" items-json
                                                                               "\n\n[[ ## completed ## ]]")}}]}}))]
    (llm/predict provider open-list-spec {} {:validate? true :output-mode :marker})))

(deftest a-marker-reply-with-an-undeclared-key-is-a-contract-miss
  (register! :closed-marker)
  (is (= {:items [{:id "a" :n 1}]}
         (marker-reply :closed-marker "[{\"id\":\"a\",\"n\":1}]")))
  (is (thrown? Exception (marker-reply :closed-marker "[{\"id\":\"a\",\"n\":1,\"extra\":true}]"))))

(def explicitly-open-spec
  {:instructions "List." :inputs []
   :outputs [{:name :items
              :spec [:vector [:map [:id :string]
                              [:detail [:map {:closed false} [:note :string]]]]]}]})

(defn- marker-reply-for [provider spec items-json]
  (with-redefs [http/post (fn [_ _]
                            (future {:status 200
                                     :body {:id "r" :model "controlled/resolved"
                                            :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                                            :choices [{:finish_reason "stop"
                                                       :message {:role "assistant"
                                                                 :content (str "[[ ## items ## ]]\n" items-json
                                                                               "\n\n[[ ## completed ## ]]")}}]}}))]
    (llm/predict provider spec {} {:validate? true :output-mode :marker})))

(deftest an-explicitly-open-nested-map-admits-an-extra-key-on-arrival
  (register! :open-marker)
  (is (= {:items [{:id "a" :detail {:note "n" :extra true}}]}
         (marker-reply-for :open-marker explicitly-open-spec
                           "[{\"id\":\"a\",\"detail\":{\"note\":\"n\",\"extra\":true}}]"))))

(deftest an-unmarked-map-beside-an-open-map-is-still-a-contract-miss
  (register! :open-marker-sibling)
  (is (thrown? Exception
               (marker-reply-for :open-marker-sibling explicitly-open-spec
                                 "[{\"id\":\"a\",\"extra\":true,\"detail\":{\"note\":\"n\"}}]"))))

(deftest the-strict-request-still-closes-an-explicitly-open-map
  (register! :open-strict)
  (let [request (sent-request :open-strict explicitly-open-spec {})
        schema (get-in request [:response_format :json_schema :schema])]
    (is (seq (all-objects schema)))
    (is (every? #(false? (:additionalProperties %)) (all-objects schema)))))

(def keyword-in-unmarked-map-spec
  {:instructions "Describe." :inputs []
   :outputs [{:name :entry :spec [:map [:kind :keyword]
                                  [:detail [:map [:note :string]]]]}]})

(deftest preflight-reports-a-strict-request-where-a-raw-compile-refuses
  (register! :preflight-vs-raw)
  (testing "preflight-provider! with no mode named reports a strict request"
    (is (= :json-schema
           (:output-mode (llm/preflight-provider! :preflight-vs-raw keyword-in-unmarked-map-spec {})))))
  (testing "the authored contract compiled directly is refused: its map is not closed and its keyword is not plain JSON"
    (is (thrown? Exception (structured-output/compile-contract keyword-in-unmarked-map-spec)))))

(deftest preflight-throws-when-a-named-strict-mode-cannot-compile
  (register! :preflight-unsupported)
  (is (thrown? Exception
               (llm/preflight-provider! :preflight-unsupported
                                        {:instructions "Describe." :inputs []
                                         :outputs [{:name :entry :spec [:fn {:error/message "x"} any?]}]}
                                        {:output-mode :json-schema}))))
