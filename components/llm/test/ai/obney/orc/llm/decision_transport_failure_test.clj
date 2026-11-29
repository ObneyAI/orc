(ns ai.obney.orc.llm.decision-transport-failure-test
  "A decision call's transport failure carries the same failure type a chat call's
   does, so step retries and model fallback treat the two alike. Public
   `predict` with a controlled `:decision-transport`; no outbound HTTP."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [ai.obney.orc.llm.interface :as llm]))

(def spec {:inputs [{:name :request :spec :string :description "Owned request."}]
           :outputs [{:name :answer :spec :boolean :description "Bounded decision."}]
           :instructions "Return the bounded decision."})

(def canary "DECISION-TRANSPORT-PRIVATE-CANARY")

(defn- failure-of [thrown]
  (let [provider (keyword (str "decision-transport-failure-" (random-uuid)))
        calls (atom 0)]
    (llm/register-provider! provider
      {:provider :openrouter :protocol :decision :model "fixture/transport-failure"
       :config {:api-key "LOCAL-FIXTURE-NOT-A-CREDENTIAL"
                :decision-transport (fn [_] (swap! calls inc) (throw thrown))}})
    (let [e (try (llm/predict provider spec {:request "owned"}) nil
                 (catch clojure.lang.ExceptionInfo e e))]
      (is (some? e))
      (is (= 1 @calls))
      (is (= :transport-failure (:failure-kind (ex-data e))))
      (is (nil? (ex-cause e)))
      (is (not (str/includes? (str (ex-message e) (pr-str (ex-data e))) canary)))
      e)))

(defn- transport [thrown] (get-in (ex-data (failure-of thrown)) [:provider-evidence :transport]))

(deftest a-dropped-connection-is-typed-as-a-connection-error
  (doseq [thrown [(java.io.IOException. canary)
                  (java.net.ConnectException. canary)
                  (java.net.UnknownHostException. canary)
                  (javax.net.ssl.SSLException. canary)
                  (ex-info canary {:unrelated canary} (java.io.IOException. canary))]]
    (is (= {:type :litellm/connection-error} (transport thrown)) (str (class thrown)))))

(deftest an-http-status-is-typed-like-a-chat-call
  (doseq [[status type] [[429 :litellm/rate-limit] [503 :litellm/server-error]
                         [400 :litellm/invalid-request] [401 :litellm/authentication-error]
                         [403 :litellm/authorization-error] [404 :litellm/model-not-found]]
          key [:status :http-status]]
    (is (= {:type type :http-status status} (transport (ex-info canary {key status :body canary})))
        (str key " " status))))

(deftest a-quota-body-reads-as-quota-exceeded
  (is (= {:type :litellm/quota-exceeded :http-status 429}
         (transport (ex-info "x" {:status 429 :body "quota exceeded"})))))

(deftest an-explicit-litellm-type-beats-a-wrapped-connection-error
  (is (= {:type :litellm/invalid-request}
         (transport (ex-info canary {:type :litellm/invalid-request} (java.io.IOException. canary))))))

(deftest an-unrelated-exception-stays-untyped
  (is (nil? (transport (IllegalStateException. canary))))
  (is (nil? (get-in (ex-data (failure-of (IllegalStateException. canary))) [:provider-evidence :transport :type]))))
