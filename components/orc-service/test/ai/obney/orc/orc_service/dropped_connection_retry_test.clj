(ns ai.obney.orc.orc-service.dropped-connection-retry-test
  "A connection that drops before any HTTP response is a temporary transport
   failure: a model step's default provider retry recovers it, `:max-retries 0`
   leaves it a typed connection error, and a permanent refusal is never
   retried. A local HTTP server drops or answers each request; no paid calls."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cheshire.core :as json]
            [litellm.router :as router])
  (:import [com.sun.net.httpserver HttpServer HttpHandler HttpExchange]
           [java.net InetSocketAddress]
           [java.nio.charset StandardCharsets]
           [java.util.concurrent Executors ExecutorService TimeUnit]))

(def ^:private fixture-token "sk-or-PROTOTYPE-NOT-A-CREDENTIAL-dropped-connection")
(def ^:private provider-name :dropped-connection-fixture)

(defn- reply! [^HttpExchange exchange status body]
  (let [bytes (.getBytes ^String body StandardCharsets/UTF_8)]
    (.set (.getResponseHeaders exchange) "Content-Type" "application/json")
    (.sendResponseHeaders exchange status (alength bytes))
    (with-open [out (.getResponseBody exchange)] (.write out bytes))))

(def ^:private marker-reply
  (json/generate-string
    {:id "fixture-marker-reply" :model "fixture/model"
     :choices [{:index 0 :finish_reason "stop"
                :message {:role "assistant"
                          :content "[[ ## answer ## ]]\nITEM-7\n\n[[ ## completed ## ]]"}}]
     :usage {:prompt_tokens 12 :completion_tokens 6 :total_tokens 18}}))

(defn- start-server!
  "Answer each request with the next planned response: `:drop` closes the
   connection before any response, `:bad-request` answers HTTP 400 and `:ok`
   answers a marker reply."
  [plan]
  (let [requests (atom 0)
        plan (atom plan)
        executor (Executors/newFixedThreadPool 2)
        server (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)]
    (.setExecutor server executor)
    (.createContext server "/chat/completions"
      (reify HttpHandler
        (handle [_ exchange]
          (slurp (.getRequestBody exchange))
          (swap! requests inc)
          (let [step (or (first @plan) :ok)]
            (swap! plan rest)
            (case step
              :drop (throw (ex-info "fixture drops the connection" {}))
              :bad-request (do (reply! exchange 400 "{\"error\":{\"message\":\"fixture refuses the request\"}}")
                               (.close exchange))
              :ok (do (reply! exchange 200 marker-reply)
                      (.close exchange)))))))
    (.start server)
    {:server server :executor executor :requests requests
     :url (str "http://127.0.0.1:" (.getPort (.getAddress server)))}))

(defn- stop-server! [{:keys [^HttpServer server ^ExecutorService executor]}]
  (.stop server 0)
  (.shutdown executor)
  (.awaitTermination executor 10 TimeUnit/SECONDS))

(defn- run-step
  "Run one marker-mode model step against `plan` and return its result, the
   number of requests the server received and the step's durable completion."
  [plan node-options]
  (let [server (start-server! plan)]
    (try
      (llm/register-provider! provider-name
        {:provider :openrouter :model "fixture/model"
         :config {:api-base (:url server) :api-key fixture-token :timeout 10000}})
      (h/with-async-test-context [ctx {:context {:llm-provider provider-name :tenant-id (random-uuid)}}]
        (let [workflow (orc/build-workflow! ctx
                         (orc/workflow (str "dropped-connection/" (random-uuid))
                           (orc/blackboard {:request [:string {:description "The requested item."}]
                                            :answer [:string {:description "The item identifier."}]})
                           (orc/llm "answer" :model "fixture/model"
                             :instruction "Return the requested item identifier."
                             :reads [:request] :writes [:answer]
                             :options (merge {:output-mode :marker :timeout-ms 10000} node-options))))
              tick-id (random-uuid)
              result (orc/execute ctx workflow {:request "ITEM-7"} :tick-id tick-id :timeout-ms 60000)
              events (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id)
              completion (first (filter #(= :sheet/node-execution-completed (:event/type %)) events))]
          {:result result :requests @(:requests server) :completion completion}))
      (finally
        (router/unregister! provider-name)
        (stop-server! server)))))

(deftest a-dropped-connection-is-retried-by-the-default-provider-retry
  (let [{:keys [result requests]} (run-step [:drop :ok] {})]
    (is (= :success (:status result)))
    (is (= "ITEM-7" (get-in result [:outputs :answer])))
    (is (= 2 requests) "the dropped request and one retry")))

(deftest without-retries-a-dropped-connection-is-a-typed-connection-error
  (let [{:keys [result requests completion]} (run-step [:drop :ok] {:max-retries 0})]
    (is (= :failure (:status result)))
    (is (= 1 requests))
    (is (= :transport-failure (:failure-kind completion)))
    (is (= {:type :litellm/connection-error}
           (get-in completion [:provider-evidence :transport])))))

(deftest a-permanent-refusal-is-not-retried
  (testing "the default provider retry ends on an HTTP 400"
    (let [{:keys [result requests completion]} (run-step [:bad-request :ok] {})]
      (is (= :failure (:status result)))
      (is (= 1 requests))
      (is (= :litellm/invalid-request (get-in completion [:provider-evidence :transport :type]))))))
