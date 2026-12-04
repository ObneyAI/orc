(ns ai.obney.orc.llm.structured-io-contract-test
  "Propagated SIO-1 contract at ORC's structured-I/O dependency boundary.

   Generated tests are contract. Do not weaken them merely to make the
   implementation pass."
  (:require [clojure.core.async :as async]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [litellm.router :as router]
            [ai.obney.orc.llm.interface :as llm]
            [sio.core :as sio]))

(def nullable-vector-output
  {:outputs [{:name :mentions
              :spec [:maybe [:vector :string]]
              :description "Verbatim supporting mentions, or null."}]})

(deftest truthful-union-rendering-preserves-description
  (let [prompt (sio/spec->prompt
                {:inputs []
                 :instructions "Render the declared contract."
                 :outputs [{:name :score
                            :spec [:maybe [:or :int :double]]
                            :description "Confidence score, or null."}]})]
    (is (str/includes?
         prompt
         "`score` (int or float, or null): Confidence score, or null."))))

(deftest scalar-to-vector-repair-is-transport-equivalent
  (testing "marker"
    (is (= ["Cameron approved."]
           (:mentions (sio/parse-output
                       "[[ ## mentions ## ]]\nCameron approved."
                       nullable-vector-output)))))
  (testing "streaming"
    (is (= ["Cameron approved."]
           (:mentions (sio/parse-streaming-output
                       "[[ ## mentions ## ]]\nCameron approved."
                       nullable-vector-output)))))
  (testing "function call"
    (is (= ["Cameron approved."]
           (:mentions
            (sio/parse-tool-call-response
             {:choices [{:message {:tool-calls
                                   [{:function
                                     {:arguments "{\"mentions\":\"Cameron approved.\"}"}}]}}]}
             (:outputs nullable-vector-output)))))))

(deftest complex-shapes-and-strict-nested-rejection-remain-usable
  (let [outputs [{:name :weights
                  :spec [:map-of :keyword
                         [:map
                          [:score [:or :int :double]]
                          [:evidence [:vector :string]]]]}]
        parsed (sio/parse-output
                "[[ ## weights ## ]]\n{\"cost\":{\"score\":0.8,\"evidence\":[\"quoted\"]}}"
                {:outputs outputs})]
    (is (= {:cost {:score 0.8 :evidence ["quoted"]}} (:weights parsed)))
    (is (= parsed (sio/validate-outputs outputs parsed)))
    (is (thrown? Exception
                 (sio/validate-outputs outputs
                                       {:weights {:cost {:score 0.8}}})))))

(deftest reference-sibling-description-survives
  (let [schema [:schema {:registry {:t/number [:or :int :double]}}
                [:map
                 [:weight [:schema
                           {:description "Strength of preference, 0.0-1.0."}
                           :t/number]]]]
        weight (get-in (sio/malli-spec->json-schema schema)
                       [:properties "weight"])]
    (is (= "number" (:type weight)))
    (is (= "Strength of preference, 0.0-1.0." (:description weight)))))

(deftest missing-required-scalar-output-fails-on-blocking-and-streaming-boundaries
  (let [spec {:inputs []
              :outputs [{:name :required
                         :spec :string
                         :description "A required answer."}]}
        completed-only "[[ ## completed ## ]]"
        stream-ch (async/to-chan!
                   [{:choices [{:delta {:content completed-only}}]}])]
    (with-redefs [router/supports-function-calling? (constantly false)
                  router/completion
                  (fn [_ request]
                    (if (:stream request)
                      stream-ch
                      {:choices [{:message {:content completed-only}}]}))]
      (is (thrown? Exception
                   (llm/predict :test spec {} {:validate? true})))
      (let [events-ch (llm/predict-stream-v2
                       :test spec {} {:validate? true})
            events (loop [acc []]
                     (if-some [event (async/<!! events-ch)]
                       (recur (conj acc event))
                       acc))]
        (is (= :error (:orc/event (last events))))
        (is (not-any? #(= :final (:orc/event %)) events))))))
