(ns ai.obney.orc.orc-service.duplicate-delivery-stands-aside-test
  "Two deliveries of one node start can run at once. A delivery that read the
   model-call journal before its own node start finished a backup candidate,
   and claims that candidate afterwards, is behind the delivery that is ahead:
   it sends no request, records no candidate outcome and leaves the node's
   outcome to the delivery that is ahead. A local HTTP server holds the second
   and third candidate requests so the order is forced on every run."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.grain.todo-processor-v2.core :as todo]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.ordinary-transport-failure-e2e-test :as http]
            [ai.obney.orc.orc-service.scoped-model-alternative-e2e-test :as fixture]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [cheshire.core :as json]
            [litellm.router :as router])
  (:import [com.sun.net.httpserver HttpServer HttpHandler HttpExchange]
           [java.net InetSocketAddress]
           [java.util.concurrent CountDownLatch Executors ExecutorService TimeUnit]))

(def ^:private provider-name :duplicate-delivery-fixture)

(defn- await! [^CountDownLatch latch]
  (.await latch 20 TimeUnit/SECONDS))

(defn- start-server!
  "The first candidate fails with HTTP 502. The second is held until
   `:second-release`, then fails with HTTP 502. The third is held until
   `:third-release`, then answers."
  []
  (let [requests (atom [])
        latches {:second-entered (CountDownLatch. 1) :second-release (CountDownLatch. 1)
                 :third-entered (CountDownLatch. 1) :third-release (CountDownLatch. 1)}
        executor (Executors/newFixedThreadPool 4)
        server (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)]
    (.setExecutor server executor)
    (.createContext server "/chat/completions"
      (reify HttpHandler
        (handle [_ exchange]
          (try
            (let [body (json/parse-string (slurp (.getRequestBody ^HttpExchange exchange)) true)
                  inputs (fixture/wire-inputs body)
                  item-id (get-in inputs [:request :item-id])
                  model (:model body)]
              (swap! requests conj model)
              (case model
                "fixture/second" (do (.countDown ^CountDownLatch (:second-entered latches))
                                     (await! (:second-release latches)))
                "fixture/third" (do (.countDown ^CountDownLatch (:third-entered latches))
                                    (await! (:third-release latches)))
                nil)
              (if (= model "fixture/third")
                (http/reply! exchange 200 "application/json"
                  (json/generate-string
                    {:id "duplicate-delivery/third" :model model
                     :choices [{:index 0 :finish_reason "stop"
                                :message {:role "assistant"
                                          :content (json/generate-string
                                                     {:answer-reasoning "Fixture assessment for this item."
                                                      :item-id item-id :answer false})}}]
                     :usage {:prompt_tokens 10 :completion_tokens 10 :total_tokens 20}}))
                (http/reply! exchange 502 "text/html" "<html>fixture gateway unavailable</html>")))
            (finally (.close ^HttpExchange exchange))))))
    (.start server)
    (merge latches
           {:server server :executor executor :requests requests
            :url (str "http://127.0.0.1:" (.getPort (.getAddress server)))})))

(defn- stop-server! [{:keys [^HttpServer server ^ExecutorService executor] :as latches}]
  (doseq [k [:second-release :third-release]]
    (.countDown ^CountDownLatch (get latches k)))
  (.stop server 0)
  (.shutdownNow executor))

(defn- tick-events [ctx tick-id]
  (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id))

(defn- of-type [type events]
  (filterv #(= type (:event/type %)) events))

(deftest a-copy-behind-its-own-node-start-stands-aside
  (let [server (start-server!)
        go (CountDownLatch. 1)]
    (try
      (llm/register-provider! provider-name
        {:provider :openrouter :model "fixture/first"
         :config {:api-base (:url server) :api-key http/fixture-token :timeout 15000}})
      (h/with-async-test-context [ctx {:processor-namespaces #{"sheet"}
                                       :context {:tenant-id (random-uuid) :llm-provider provider-name}}]
        (let [sheet (orc/build-workflow! ctx
                      (orc/workflow (str "duplicate-delivery/" (random-uuid)) (orc/blackboard fixture/board)
                        (orc/llm "models"
                          :model "fixture/first"
                          :fallback-models [{:model "fixture/second"} {:model "fixture/third"}]
                          :instruction fixture/instruction :reads fixture/task-reads
                          :writes fixture/task-writes :options fixture/generation-options)))
              tick-id (random-uuid)
              running (future (orc/execute ctx sheet
                                {:request {:item-id "LATE" :question "Assess"}
                                 :tool-receipt {:operation-id "LATE" :item-id "LATE" :ordinal 1}}
                                :tick-id tick-id :timeout-ms 60000 :max-ticks 1 :llm-call-budget 3))]
          (is (await! (:second-entered server)) "the original delivery reaches the second candidate")
          (let [started (first (of-type :sheet/node-execution-started (tick-events ctx tick-id)))
                _ (is (some? started))
                bind processors/callbacks
                register logic/register-work!
                read-both (CountDownLatch. 2)
                intercepted (atom 0)
                work (atom [])
                replay-context (assoc ctx :event started :processor-name :sheet/execute-leaf-node
                                      :handler-fn processors/execute-leaf-node)]
            (with-redefs [processors/callbacks
                          (fn [& args]
                            (let [bound (apply bind args)]
                              (when (<= (swap! intercepted inc) 2)
                                (.countDown read-both)
                                (await! go))
                              bound))
                          logic/register-work!
                          (fn [t n w] (swap! work conj w) (register t n w))]
              (let [a (future (todo/process-event replay-context))
                    b (future (todo/process-event replay-context))]
                @a @b
                (is (await! read-both) "both copies read the journal while the second candidate is in flight")
                (.countDown ^CountDownLatch (:second-release server))
                (is (await! (:third-entered server))
                    "the original delivery finishes the second candidate and claims the third")
                (is (= 2 (count (of-type :sheet/model-candidate-recorded (tick-events ctx tick-id)))))
                (.countDown go)
                (is (= 2 (count @work)))
                (doseq [w @work]
                  (is (not= ::timed-out (deref w 20000 ::timed-out)) "each copy's work finishes"))))
            (let [events (tick-events ctx tick-id)]
              (is (empty? (of-type :sheet/node-execution-completed events))
                  "neither copy decides the node's outcome while the original delivery is ahead")
              (is (= 2 (count (of-type :sheet/model-candidate-recorded events)))
                  "neither copy records a candidate outcome")
              (is (= ["fixture/first" "fixture/second" "fixture/third"] @(:requests server))
                  "neither copy sends a request"))
            (.countDown ^CountDownLatch (:third-release server))
            (let [result (deref running 30000 ::timed-out)
                  completions (of-type :sheet/node-execution-completed (tick-events ctx tick-id))]
              (is (= :success (:status result)))
              (is (false? (get-in result [:outputs :answer])))
              (is (= 1 (count completions)))
              (is (= :success (:status (first completions))))
              (is (= ["fixture/first" "fixture/second" "fixture/third"] @(:requests server)))))))
      (finally
        (.countDown go)
        (router/unregister! provider-name)
        (stop-server! server)))))
