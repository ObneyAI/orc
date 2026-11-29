(ns ai.obney.orc.orc-service.provider-reason-e2e-test
  "A provider's refusal of a strict request reaches the node completion event,
   the persisted evidence and the published trace with the provider's reason."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [hato.client :as http]
            [malli.core :as m]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas :as schemas]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [litellm.router :as router]))

(def ^:private provider-name :provider-reason-e2e)

(def ^:private union-limit-400
  "{\"error\":{\"message\":\"Provider returned error\",\"code\":400,\"metadata\":{\"raw\":\"{\\\"type\\\":\\\"error\\\",\\\"error\\\":{\\\"type\\\":\\\"invalid_request_error\\\",\\\"message\\\":\\\"Schemas contains too many parameters with union types (20 parameters with type arrays or anyOf). Reduce the number of nullable or union-typed parameters (limit: 16 parameters with unions).\\\"}}\",\"provider_name\":\"Google\",\"previous_errors\":[{\"code\":400,\"raw\":\"SECRET-PREVIOUS\"}]}}}")

(deftest a-refused-strict-request-keeps-the-provider-reason-through-storage
  (llm/register-provider! provider-name
                          {:provider :openrouter :model "controlled/model"
                           :config {:api-key "synthetic-api-key-not-sent"}})
  (try
    (with-redefs [http/post (fn [_ _] (future {:status 400 :body union-limit-400}))]
      (h/with-async-test-context
        [ctx {:context {:llm-provider provider-name :tenant-id (random-uuid)}}]
        (let [workflow (orc/build-workflow! ctx
                         (orc/workflow "provider-reason"
                           (orc/blackboard {:request [:string {:description "Request."}]
                                            :answer [:string {:description "Answer."}]})
                           (orc/llm "answer" :model "controlled/model"
                             :instruction "Answer."
                             :reads [:request] :writes [:answer]
                             :retry {:max-attempts 1 :backoff-ms []}
                             :options {:max-retries 0 :timeout-ms 10000})))
              tick-id (random-uuid)
              result (orc/execute ctx workflow {:request "hello"}
                                  :tick-id tick-id :timeout-ms 120000 :max-ticks 1 :llm-call-budget 1)
              events (orc/value-log-read-tick-events ctx (:tenant-id ctx) tick-id)
              completion (first (filter #(= :sheet/node-execution-completed (:event/type %)) events))
              _ (h/settle-until! #(some? (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                                                 [:query/result :trace])))
              trace (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                            [:query/result :trace])]
          (is (some? completion) "the node completion event was persisted")
          (is (= :transport-failure (:failure-kind completion)))
          (is (str/includes? (:error completion) "too many parameters with union types"))
          (is (str/includes? (:error completion) ":output-mode :marker"))
          (is (= "Schemas contains too many parameters with union types (20 parameters with type arrays or anyOf). Reduce the number of nullable or union-typed parameters (limit: 16 parameters with unions)."
                 (get-in completion [:provider-evidence :transport :provider-error :upstream-message])))
          (is (= "Google" (get-in completion [:provider-evidence :transport :provider-error :provider-name])))
          (is (m/validate schemas/provider-failure-evidence (:provider-evidence completion)))
          (is (some? trace) "the trace is published")
          (is (not (str/includes? (pr-str events) "SECRET-PREVIOUS"))))))
    (finally (router/unregister! provider-name))))
