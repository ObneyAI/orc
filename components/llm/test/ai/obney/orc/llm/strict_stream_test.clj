(ns ai.obney.orc.llm.strict-stream-test
  "StreamedReplyFieldsAreStructured and RequestModeFollowsCapability for a
   caller that streams: a strict reply streams as JSON text, its field events
   carry the values as they arrive, and its terminal rules match a blocking
   call's."
  (:require [clojure.core.async :as async]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [cheshire.core :as json]
            [hato.client :as http]
            [litellm.router :as router]
            [ai.obney.orc.llm.interface :as llm]))

(def spec
  {:instructions "Answer."
   :inputs []
   :outputs [{:name :answer :spec :string}
             {:name :items :spec [:vector [:map {:closed true} [:id :string] [:n :int]]]}]})

(def reply
  "{\"answer\":\"Paris is nice\",\"items\":[{\"id\":\"a\",\"n\":1},{\"id\":\"b\",\"n\":22}]}")

(defn- register! []
  (llm/register-provider! :strict-stream
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-not-sent"}}))

(defn- sse [deltas finish-reason & [extra-delta]]
  (str (str/join (map (fn [delta]
                        (str "data: " (json/generate-string
                                       {:id "strict-stream-1" :model "controlled/resolved"
                                        :choices [{:index 0 :delta {:content delta}}]})
                            "\n\n"))
                      deltas))
       "data: " (json/generate-string
                 {:id "strict-stream-1" :model "controlled/resolved"
                  :choices [{:index 0 :delta (or extra-delta {}) :finish_reason finish-reason}]
                  :usage {:prompt_tokens 10 :completion_tokens 5 :total_tokens 15}})
       "\n\ndata: [DONE]\n\n"))

(defn- by-char [text] (mapv str text))

(defn- stream-events
  "Events and the request body sent for a streamed reply."
  [the-spec options body]
  (register!)
  (let [sent (atom nil)]
    (with-redefs [http/post (fn [_ request]
                              (reset! sent (json/parse-string (:body request) true))
                              {:status 200 :body (java.io.ByteArrayInputStream. (.getBytes ^String body "UTF-8"))})]
      (let [ch (llm/predict-stream-v2 :strict-stream the-spec {}
                                      (merge {:validate? true :debounce-ms 0} options))
            events (loop [events []]
                     (if-let [event (async/<!! ch)] (recur (conj events event)) events))]
        {:events events :request @sent}))))

(defn- blocking-outputs [json-text]
  (register!)
  (with-redefs [http/post (fn [& _]
                            (future {:status 200
                                     :body {:id "b" :model "controlled/resolved"
                                            :choices [{:finish_reason "stop"
                                                       :message {:role "assistant" :content json-text}}]}}))]
    (llm/predict :strict-stream spec {} {:validate? true})))

(deftest a-streaming-caller-with-no-mode-gets-a-strict-request-and-structured-fields
  (let [{:keys [events request]} (stream-events spec {} (sse (by-char reply) "stop"))
        deltas (filter #(= :delta (:orc/event %)) events)
        fields (map :fields (filter #(= :fields (:orc/event %)) events))
        final (last events)]
    (testing "the request is strict and streamed"
      (is (= "json_schema" (get-in request [:response_format :type])))
      (is (true? (:stream request))))
    (testing "the raw stream carries the JSON text exactly as it arrived"
      (is (= reply (apply str (map :text deltas)))))
    (testing "text grows as it arrives"
      (let [answers (keep :answer fields)]
        (is (some #{"Pari"} answers))
        (is (= "Paris is nice" (last answers)))
        (is (every? #(str/starts-with? "Paris is nice" %) answers))))
    (testing "a list is a structured value whose item in progress shows its fields so far"
      (is (some #{[{:id "a" :n 1} {:id "b"}]} (keep :items fields)))
      (is (some #{[{:id "a" :n 1} {:id "b" :n 2}]} (keep :items fields)))
      (is (some #{[{:id "a" :n 1} {:id "b" :n 22}]} (keep :items fields)))
      (is (every? vector? (keep :items fields)))
      (is (not-any? #(some string? %) (keep :items fields))))
    (testing "the final answer is what a blocking call returns for the same reply"
      (is (= :final (:orc/event final)))
      (is (= (blocking-outputs reply) (:outputs final)))
      (is (= reply (:raw-response final))))))

(defn- terminal [{:keys [events]}] (last events))

(def one-field-spec
  {:instructions "Answer." :inputs []
   :outputs [{:name :answer :spec :string}]})

(deftest a-strict-stream-cut-off-at-the-length-limit-never-admits-its-value
  (testing "no field produced is a truncated reply"
    (let [result (stream-events one-field-spec {:max-tokens 64}
                                (sse (by-char "{\"ans") "length"))
          event (terminal result)]
      (is (= :error (:orc/event event)))
      (is (= :reply-truncated (get-in event [:error :failure-kind])))
      (is (str/includes? (get-in event [:error :message]) ":max-tokens"))
      (is (not-any? #(= :final (:orc/event %)) (:events result)))))
  (testing "a complete value is still not admitted"
    (let [result (stream-events one-field-spec {}
                                (sse (by-char "{\"answer\":\"Paris\"}") "length"))
          event (terminal result)]
      (is (= :error (:orc/event event)))
      (is (= :schema-validation-failed (get-in event [:error :failure-kind])))
      (is (= "Provider did not complete the strict response" (get-in event [:error :message])))
      (is (not-any? #(= :final (:orc/event %)) (:events result))))))

(deftest a-strict-stream-content-filter-or-provider-error-is-a-failure
  (let [filtered (terminal (stream-events one-field-spec {}
                                          (sse (by-char "{\"answer\":\"x\"}") "content_filter")))
        errored (terminal (stream-events one-field-spec {}
                                         (sse (by-char "{\"answer\":\"x\"}") "error")))]
    (is (= :schema-validation-failed (get-in filtered [:error :failure-kind])))
    (is (= "Provider did not complete the strict response" (get-in filtered [:error :message])))
    (is (= :provider-finish-error (get-in errored [:error :failure-kind])))))

(deftest a-strict-stream-refusal-delta-is-an-incomplete-strict-response
  (register!)
  (with-redefs [router/completion
                (fn [& _]
                  (let [ch (async/chan 3)]
                    (async/onto-chan! ch [{:choices [{:delta {:refusal "I cannot help"}}]}
                                          {:choices [{:delta {} :finish-reason :stop}]}])
                    ch))]
    (let [ch (llm/predict-stream-v2 :strict-stream one-field-spec {} {:debounce-ms 0})
          events (loop [events []]
                   (if-let [event (async/<!! ch)] (recur (conj events event)) events))]
      (is (= :error (:orc/event (last events))))
      (is (= "Provider did not complete the strict response" (get-in (last events) [:error :message])))
      (is (= :schema-validation-failed (get-in (last events) [:error :failure-kind]))))))

(deftest a-strict-stream-reply-that-breaks-the-contract-is-a-schema-failure
  (let [event (terminal (stream-events one-field-spec {} (sse (by-char "{\"answer\":1}") "stop")))]
    (is (= :error (:orc/event event)))
    (is (= :schema-validation-failed (get-in event [:error :failure-kind])))))

(deftest a-marker-stream-shows-lists-and-maps-as-structured-values
  (let [marker-reply (str "[[ ## answer ## ]]\nParis\n\n[[ ## items ## ]]\n"
                          "[{\"id\": \"a\", \"n\": 1}, {\"id\": \"b\", \"n\": 22}]\n\n[[ ## completed ## ]]")
        {:keys [events request]} (stream-events spec {:output-mode :marker}
                                                (sse (by-char marker-reply) "stop"))
        fields (map :fields (filter #(= :fields (:orc/event %)) events))
        item-values (keep :items fields)]
    (is (nil? (:response_format request)))
    (is (true? (:stream request)))
    (is (some #{[{:id "a" :n 1} {:id "b"}]} item-values))
    (is (every? vector? item-values))
    (is (not-any? #(some string? %) item-values))
    (is (= {:answer "Paris" :items [{:id "a" :n 1} {:id "b" :n 22}]}
           (:outputs (terminal {:events events}))))))

(deftest a-marker-stream-shows-a-single-map-field-as-a-structured-value
  (let [map-spec {:instructions "x" :inputs []
                  :outputs [{:name :record :spec [:map {:closed true} [:id :string] [:n :int]]}]}
        marker-reply "[[ ## record ## ]]\n{\"id\": \"ab\", \"n\": 12}\n\n[[ ## completed ## ]]"
        {:keys [events]} (stream-events map-spec {:output-mode :marker}
                                        (sse (by-char marker-reply) "stop"))
        values (keep (comp :record :fields) (filter #(= :fields (:orc/event %)) events))]
    (is (some #{{:id "ab" :n 1}} values))
    (is (every? map? values))))

(deftest function-call-replies-do-not-stream
  (doseq [options [{:output-mode :function-calling} {:use-function-calling? true}]]
    (let [calls (atom 0)
          result (with-redefs [http/post (fn [& _] (swap! calls inc) (throw (java.io.IOException. "no")))]
                   (stream-events one-field-spec options ""))
          event (terminal result)]
      (is (= :error (:orc/event event)) (pr-str options))
      (is (= :schema-validation-failed (get-in event [:error :failure-kind])))
      (is (str/includes? (get-in event [:error :message]) "do not stream"))
      (is (zero? @calls)))))

(deftest a-strict-stream-the-endpoint-refuses-names-the-marker-setting
  (register!)
  (with-redefs [router/completion
                (fn [& _]
                  (let [ch (async/chan 1)]
                    (async/onto-chan! ch [{:type :error :error-type :litellm/invalid-request
                                           :http-status 400 :message "SYNTHETIC-PRIVATE"}])
                    ch))]
    (let [ch (llm/predict-stream-v2 :strict-stream one-field-spec {} {})
          event (async/<!! ch)]
      (is (= :error (:orc/event event)))
      (is (= :transport-failure (get-in event [:error :failure-kind])))
      (is (str/includes? (get-in event [:error :message]) ":output-mode :marker"))
      (is (= :json-schema (get-in event [:error :provider-evidence :request-mode])))
      (is (not (str/includes? (pr-str event) "SYNTHETIC-PRIVATE"))))))

(deftest a-marker-stream-cut-off-at-the-length-limit-is-explained
  (testing "no field produced is a truncated reply, never a final"
    (let [result (stream-events spec {:output-mode :marker :max-tokens 64}
                                (sse (by-char "I will think about") "length"))
          event (terminal result)]
      (is (= :error (:orc/event event)))
      (is (= :reply-truncated (get-in event [:error :failure-kind])))
      (is (str/includes? (get-in event [:error :message]) ":max-tokens"))
      (is (not-any? #(= :final (:orc/event %)) (:events result)))))
  (testing "a field produced before the cut is kept, as a blocking call keeps it"
    (let [result (stream-events one-field-spec {:output-mode :marker}
                                (sse (by-char "[[ ## answer ## ]]\nPari") "length"))]
      (is (= {:answer "Pari"} (:outputs (terminal result)))))))

(def map-spec
  {:instructions "Answer." :inputs []
   :outputs [{:name :scores :spec [:map-of {:description "Scores."} :string :int]}]})

(deftest a-strict-stream-shows-a-map-of-field-as-a-growing-map
  (let [text "{\"scores\":[{\"key\":\"alpha\",\"value\":1},{\"key\":\"beta\",\"value\":22}]}"
        {:keys [events]} (stream-events map-spec {} (sse (by-char text) "stop"))
        values (keep (comp :scores :fields) (filter #(= :fields (:orc/event %)) events))]
    (is (seq values))
    (is (every? map? values))
    (is (some #{{"alpha" 1}} values))
    (is (some #{{"alpha" 1 "beta" 2}} values))
    (is (not-any? #(contains? % :key) values))
    (is (= {:scores {"alpha" 1 "beta" 22}} (:outputs (terminal {:events events}))))))

(def nested-map-spec
  {:instructions "Answer." :inputs []
   :outputs [{:name :items
              :spec [:vector [:map [:id :string] [:tags [:map-of :string :int]]]]}
             {:name :groups
              :spec [:map-of :string [:map-of :string :int]]}]})

(deftest a-strict-stream-shows-map-of-fields-as-maps-at-every-depth
  (let [text (str "{\"items\":[{\"id\":\"a\",\"tags\":[{\"key\":\"x\",\"value\":1}]},"
                  "{\"id\":\"b\",\"tags\":[{\"key\":\"y\",\"value\":22}]}],"
                  "\"groups\":[{\"key\":\"g\",\"value\":[{\"key\":\"k\",\"value\":5}]}]}")
        {:keys [events]} (stream-events nested-map-spec {} (sse (by-char text) "stop"))
        fields (map :fields (filter #(= :fields (:orc/event %)) events))
        item-tags (for [items (keep :items fields) item items :when (contains? item :tags)]
                    (:tags item))
        groups (keep :groups fields)]
    (is (seq item-tags))
    (is (every? map? item-tags))
    (is (some #{[{:id "a" :tags {"x" 1}} {:id "b" :tags {"y" 2}}]} (keep :items fields)))
    (is (every? map? groups))
    (is (every? #(every? map? (vals %)) groups))
    (is (some #{{"g" {"k" 5}}} groups))
    (is (= {:items [{:id "a" :tags {"x" 1}} {:id "b" :tags {"y" 22}}]
            :groups {"g" {"k" 5}}}
           (:outputs (terminal {:events events}))))))
