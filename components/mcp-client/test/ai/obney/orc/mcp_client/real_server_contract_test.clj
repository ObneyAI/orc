(ns ai.obney.orc.mcp-client.real-server-contract-test
  "A tool result the server marks `isError` fails the call
   (McpToolTransport ToolErrorsFailTheCall)."
  (:require [ai.obney.orc.mcp-client.interface :as mcp]
            [cheshire.core :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]])
  (:import (com.sun.net.httpserver HttpExchange HttpHandler HttpServer)
           (java.net InetSocketAddress)
           (java.nio.charset StandardCharsets)
           (java.util.concurrent Executors)))

(defn- response! [^HttpExchange exchange status headers body]
  (doseq [[name value] headers] (.add (.getResponseHeaders exchange) name value))
  (let [bytes (.getBytes (or body "") StandardCharsets/UTF_8)]
    (.sendResponseHeaders exchange status (long (count bytes)))
    (with-open [out (.getResponseBody exchange)] (.write out bytes))))

(defn- erroring-server []
  (let [server (HttpServer/create (InetSocketAddress. "127.0.0.1" 0) 0)]
    (.createContext server "/mcp"
                    (reify HttpHandler
                      (handle [_ exchange]
                        (let [method (.getRequestMethod exchange)
                              body (slurp (.getRequestBody exchange))
                              request (when-not (empty? body) (json/parse-string body true))
                              reply #(response! exchange 200 {"Content-Type" "application/json"
                                                              "Mcp-Session-Id" "s-1"}
                                                (json/generate-string {:jsonrpc "2.0" :id (:id request)
                                                                       :result %}))]
                          (cond
                            (= method "DELETE") (response! exchange 204 {} "")
                            (= "notifications/initialized" (:method request)) (response! exchange 202 {} "")
                            (= "initialize" (:method request))
                            (reply {:protocolVersion "2025-03-26" :capabilities {:tools {}}
                                    :serverInfo {:name "erroring" :version "1"}})
                            (= "tools/list" (:method request))
                            (reply {:tools [{:name "read_text_file" :inputSchema {:type "object"}}]})
                            (= "tools/call" (:method request))
                            (reply {:isError true
                                    :content [{:type "text" :text "ENOENT: no such file, open '/data/q4.txt'"}]})
                            :else (response! exchange 400 {} "bad request"))))))
    (.setExecutor server (Executors/newCachedThreadPool))
    (.start server)
    server))

(deftest a-tool-result-marked-as-an-error-fails-the-call
  (let [server (erroring-server)
        conn (mcp/connect {:type :streamable-http :server-id "erroring"
                           :url (str "http://127.0.0.1:" (.getPort (.getAddress server)) "/mcp")})]
    (try
      (let [outcome (try (mcp/call-tool conn "read_text_file" {:path "/data/q4.txt"})
                         (catch clojure.lang.ExceptionInfo e e))]
        (is (instance? clojure.lang.ExceptionInfo outcome)
            (str "an isError result must not be returned as a value: " (pr-str outcome)))
        (when (instance? clojure.lang.ExceptionInfo outcome)
          (is (str/includes? (str (:orc.tool/message (ex-data outcome))) "no such file")
              "the server's error text is the message the tool shares with its caller")
          (is (str/includes? (ex-message outcome) "read_text_file"))))
      (finally (mcp/close conn) (.stop server 0)))))
