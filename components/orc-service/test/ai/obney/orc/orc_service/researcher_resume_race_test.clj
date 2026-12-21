(ns ai.obney.orc.orc-service.researcher-resume-race-test
  "A checkpointed researcher quantum can be started twice: recovery appends a
   second start for the same quantum while the first is queued or running.
   Delivery is at-least-once, so the protocol has to tolerate it. Exactly one
   execution claims the frontier; a duplicate start that loses the claim leaves
   its start event in the tick's history, and that trace must not harm the
   execution that owns the frontier.

   Each test stages the researcher's starts instead of letting the processor
   run them, then delivers them in a fixed order."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.core.commands :as service-commands]
            [ai.obney.orc.orc-service.core.todo-processors :as processors]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def ^:private deliver-start
  "The researcher's real start handler, captured before a test stages it."
  processors/execute-repl-researcher-node)

(defn- researcher-workflow [name]
  (sheet/workflow name
    (sheet/blackboard {:summary :string})
    (sheet/repl-researcher "researcher"
      :instruction "persist a memo, then finish from it"
      :writes [:summary]
      :max-iterations 4
      :rlm {:checkpointed? true
            :quantum {:max-iterations 1}
            :timeouts {:provider-ms 5000 :iteration-ms 8000 :campaign-ms 30000}})))

(defn- command! [ctx command-name body]
  (h/run-and-apply!
   ctx (merge {:command/id (random-uuid)
               :command/timestamp (time/now)
               :command/name command-name}
              body)))

(defn- researcher-starts [ctx tick-id node-id]
  (filterv #(and (= :sheet/node-execution-started (:event/type %))
                 (= node-id (:node-id %)))
           (h/read-tick-events ctx tick-id)))

(defn- claimed-epochs [ctx tick-id]
  (mapv :ownership-epoch
        (filter #(= :rlm/researcher-frontier-claimed (:event/type %))
                (h/read-tick-events ctx tick-id))))

(defn- provider-response [call]
  (if (= 1 call)
    {:outputs {:code "(store! :memo \"first\")"}
     :reasoning "reasoning-one"
     :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}
    {:outputs {:code "(final! {:summary (get-var :memo)})"}
     :reasoning "reasoning-two"
     :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}))

(deftest a-duplicate-start-that-loses-the-claim-cannot-fail-the-frontier-owner
  (testing "the winner's provider-call reservation is admitted although the loser's start is the node's latest"
    (let [staged (atom [])
          calls (atom 0)]
      (with-redefs [processors/execute-repl-researcher-node #(swap! staged conj %)
                    llm/predict (fn [& _] (provider-response (swap! calls inc)))]
        (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
          (let [sheet-id (sheet/build-workflow! ctx (researcher-workflow "resume-race-winner"))
                node-id (:id (first (sheet/get-nodes-for-sheet ctx sheet-id)))
                tick-id (random-uuid)]
            (command! ctx :sheet/tick-tree
                      {:sheet-id sheet-id :tick-id tick-id :inputs {}
                       :options {:timeout-ms 30000 :llm-call-budget 5}})
            (is (h/settle-until! #(= 1 (count @staged)) :timeout-ms 5000))
            (let [winner (first @staged)
                  duplicate-result
                  (command! ctx :sheet/resume-node-execution
                            {:sheet-id sheet-id :tick-id tick-id :node-id node-id
                             :original-start-event-id (get-in winner [:event :event/id])
                             :inputs {}
                             :researcher-ownership-epoch 1})]
              (is (nil? (:cognitect.anomalies/category duplicate-result))
                  (pr-str duplicate-result))
              (is (h/settle-until! #(= 2 (count @staged)) :timeout-ms 5000))
              (let [loser (second @staged)]
                (is (= (get-in winner [:event :event/id])
                       (get-in loser [:event :resumed-from-event-id]))
                    "the second start is the recovery duplicate of the first")
                (is (= (get-in loser [:event :event/id])
                       (:event/id (last (researcher-starts ctx tick-id node-id)))))
                (deliver-start (assoc ctx :event (:event winner)))
                (is (h/settle-until! #(= [1] (claimed-epochs ctx tick-id)) :timeout-ms 5000))
                (deliver-start (assoc ctx :event (:event loser)))
                (is (h/settle-until! #(= 3 (count @staged)) :timeout-ms 10000)
                    "the winner appended the start of its next quantum")
                (when (= 3 (count @staged))
                  (deliver-start (assoc ctx :event (:event (nth @staged 2)))))
                (is (h/settle-until!
                     #(some? (service-commands/durable-terminal-result ctx tick-id))
                     :timeout-ms 10000)
                    "the run reaches a terminal result")
                (let [terminal (service-commands/durable-terminal-result ctx tick-id)]
                  (is (= :success (:status terminal)) (pr-str terminal))
                  (is (= "first" (get-in terminal [:outputs :summary])) (pr-str terminal)))
                (is (= [1 2] (claimed-epochs ctx tick-id))
                    "the duplicate never owned a frontier; the winner claimed epochs 1 and 2")))))))))

(deftest recovery-does-not-resume-a-researcher-start-that-is-still-queued
  (testing "the start a quantum appends for its successor is owned from the moment it is recorded"
    (let [staged (atom [])
          calls (atom 0)]
      (with-redefs [processors/execute-repl-researcher-node #(swap! staged conj %)
                    llm/predict (fn [& _] (provider-response (swap! calls inc)))]
        (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
          (let [sheet-id (sheet/build-workflow! ctx (researcher-workflow "resume-race-queued"))
                node-id (:id (first (sheet/get-nodes-for-sheet ctx sheet-id)))
                tick-id (random-uuid)]
            (command! ctx :sheet/tick-tree
                      {:sheet-id sheet-id :tick-id tick-id :inputs {}
                       :options {:timeout-ms 30000 :llm-call-budget 5}})
            (is (h/settle-until! #(= 1 (count @staged)) :timeout-ms 5000))
            (deliver-start (assoc ctx :event (:event (first @staged))))
            (is (h/settle-until! #(= 2 (count @staged)) :timeout-ms 10000)
                "the first quantum appended the start of the next quantum")
            (let [queued (:event (second @staged))
                  scan (sheet/resume-in-progress! ctx)]
              (is (true? (:researcher-resume? queued)))
              (is (empty? (filter :resumed? scan))
                  "a scan finds no abandoned work while the successor start is queued")
              (is (= 2 (count (researcher-starts ctx tick-id node-id)))
                  "the scan appended no duplicate start"))))))))

(deftest a-fenced-duplicates-refused-commit-leaves-the-owners-next-prompt-whole
  (testing "the next quantum's prompt lists the reasoning of every durable iteration"
    (let [staged (atom [])
          calls (atom 0)
          histories (atom [])
          release-stale (promise)
          stale-entered (promise)]
      (with-redefs [processors/execute-repl-researcher-node #(swap! staged conj %)
                    llm/predict
                    (fn [_ _ inputs _]
                      (let [call (swap! calls inc)]
                        (swap! histories conj [call (str (:history inputs))])
                        (case call
                          1 {:outputs {:code "(store! :memo \"first\")"}
                             :reasoning "reasoning-zero"
                             :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}
                          2 (do (deliver stale-entered true)
                                @release-stale
                                {:outputs {:code "(store! :memo \"stale\")"}
                                 :reasoning "reasoning-stale"
                                 :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})
                          3 {:outputs {:code "(store! :memo \"second\")"}
                             :reasoning "reasoning-one"
                             :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}}
                          {:outputs {:code "(final! {:summary (get-var :memo)})"}
                           :reasoning "reasoning-final"
                           :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}})))]
        (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
          (let [sheet-id (sheet/build-workflow! ctx (researcher-workflow "resume-race-fenced"))
                node-id (:id (first (sheet/get-nodes-for-sheet ctx sheet-id)))
                tick-id (random-uuid)
                supersede!
                (fn [original epoch]
                  (command! ctx :sheet/resume-node-execution
                            {:sheet-id sheet-id :tick-id tick-id :node-id node-id
                             :original-start-event-id (get-in original [:event :event/id])
                             :inputs {}
                             :researcher-ownership-epoch epoch}))]
            (command! ctx :sheet/tick-tree
                      {:sheet-id sheet-id :tick-id tick-id :inputs {}
                       :options {:timeout-ms 30000 :llm-call-budget 8}})
            (is (h/settle-until! #(= 1 (count @staged)) :timeout-ms 5000))
            (deliver-start (assoc ctx :event (:event (first @staged))))
            (is (h/settle-until! #(= 2 (count @staged)) :timeout-ms 10000)
                "quantum one yields the start of quantum two")
            (deliver-start (assoc ctx :event (:event (second @staged))))
            (is (true? (deref stale-entered 10000 false)))
            (is (nil? (:cognitect.anomalies/category (supersede! (second @staged) 3))))
            (is (h/settle-until! #(= 3 (count @staged)) :timeout-ms 5000))
            (deliver-start (assoc ctx :event (:event (nth @staged 2))))
            (is (h/settle-until! #(= 4 (count @staged)) :timeout-ms 10000)
                "the new owner commits iteration one and yields")
            (deliver release-stale true)
            (is (h/settle-until! #(= [1 2 3] (claimed-epochs ctx tick-id)) :timeout-ms 5000))
            (deliver-start (assoc ctx :event (:event (nth @staged 3))))
            (is (h/settle-until!
                 #(some? (service-commands/durable-terminal-result ctx tick-id))
                 :timeout-ms 10000))
            (let [terminal (service-commands/durable-terminal-result ctx tick-id)
                  final-history (some (fn [[call history]] (when (= 4 call) history)) @histories)]
              (is (= :success (:status terminal)) (pr-str terminal))
              (is (= "second" (get-in terminal [:outputs :summary])) (pr-str terminal))
              (is (and final-history
                       (re-find #"reasoning-zero" final-history)
                       (re-find #"reasoning-one" final-history))
                  (str "the final prompt lists both durable iterations: " final-history))
              (is (not (re-find #"reasoning-stale" (str final-history)))
                  "the refused iteration is not in the prompt"))))))))

(defn- deliver-and-await! [ctx start]
  (let [finished (promise)]
    (deliver-start (assoc ctx :event start
                          :researcher-worker-finished-fn #(deliver finished true)))
    (is (true? (deref finished 10000 false)) "the worker finished its delivery")))

(deftest a-redelivered-start-cannot-claim-the-successor-after-a-yield
  (let [staged (atom [])
        calls (atom 0)]
    (with-redefs [processors/execute-repl-researcher-node #(swap! staged conj (:event %))
                  llm/predict (fn [& _] (provider-response (swap! calls inc)))]
      (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
        (let [sheet-id (sheet/build-workflow! ctx (researcher-workflow "redelivery-after-yield"))
              tick-id (random-uuid)]
          (command! ctx :sheet/tick-tree
                    {:sheet-id sheet-id :tick-id tick-id :inputs {}
                     :options {:timeout-ms 30000 :llm-call-budget 5}})
          (is (h/settle-until! #(= 1 (count @staged)) :timeout-ms 5000))
          (let [original (first @staged)]
            (deliver-and-await! ctx original)
            (is (h/settle-until! #(= 2 (count @staged)) :timeout-ms 5000))
            (is (= [1] (claimed-epochs ctx tick-id)))
            (is (= 1 @calls))
            (let [successor (second @staged)]
              (is (:researcher-resume? successor))
              (deliver-and-await! ctx original)
              (is (= [1] (claimed-epochs ctx tick-id))
                  "a delayed copy of the first start cannot take the queued quantum")
              (is (= 1 @calls) "the duplicate must not dispatch the next model call")
              (deliver-and-await! ctx successor)
              (is (h/settle-until! #(sheet/get-execution-result ctx tick-id)
                                   :timeout-ms 10000))
              (let [terminal (sheet/get-execution-result ctx tick-id)]
                (is (= :success (:status terminal)))
                (is (= "first" (get-in terminal [:outputs :summary]))))
              (is (= 2 @calls))
              (is (= [1 2] (claimed-epochs ctx tick-id))))))))))

(deftest a-redelivered-successor-cannot-claim-an-epoch-after-completion
  (let [calls (atom 0)]
    (with-redefs [llm/predict (fn [& _] (provider-response (swap! calls inc)))]
      (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
        (let [sheet-id (sheet/build-workflow! ctx (researcher-workflow "redelivery-after-completion"))
              result (sheet/execute ctx sheet-id {} :timeout-ms 30000)
              tick-id (:trace-id result)
              node-id (:id (first (sheet/get-nodes-for-sheet ctx sheet-id)))
              starts (researcher-starts ctx tick-id node-id)
              terminal (sheet/get-execution-result ctx tick-id)]
          (is (= :success (:status result)))
          (is (= "first" (get-in terminal [:outputs :summary])))
          (is (= 2 (count starts)))
          (is (:researcher-resume? (last starts)))
          (is (= [1 2] (claimed-epochs ctx tick-id)))
          (doseq [start (reverse starts)]
            (deliver-and-await! ctx start)
            (is (= [1 2] (claimed-epochs ctx tick-id)))
            (is (= 2 @calls))
            (is (= terminal (sheet/get-execution-result ctx tick-id)))))))))

(deftest only-the-start-that-can-claim-the-next-epoch-can-fail-it
  (doseq [failed-start [:original :successor]]
    (testing (name failed-start)
      (let [staged (atom [])
            calls (atom 0)
            failures (atom 0)
            process-command cp/process-command]
        (with-redefs [processors/execute-repl-researcher-node #(swap! staged conj (:event %))
                      llm/predict (fn [& _] (provider-response (swap! calls inc)))]
          (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
            (let [sheet-id (sheet/build-workflow! ctx (researcher-workflow "claim-error-after-yield"))
                  tick-id (random-uuid)]
              (command! ctx :sheet/tick-tree
                        {:sheet-id sheet-id :tick-id tick-id :inputs {}
                         :options {:timeout-ms 30000 :llm-call-budget 5}})
              (is (h/settle-until! #(= 1 (count @staged)) :timeout-ms 5000))
              (deliver-and-await! ctx (first @staged))
              (is (h/settle-until! #(= 2 (count @staged)) :timeout-ms 5000))
              (let [[original successor] @staged
                    stale? (= :original failed-start)]
                (with-redefs [cp/process-command
                              (fn [context]
                                (if (= :sheet/claim-researcher-frontier
                                       (get-in context [:command :command/name]))
                                  (do (swap! failures inc)
                                      {:cognitect.anomalies/category :cognitect.anomalies/incorrect
                                       :cognitect.anomalies/message "cannot record claim"})
                                  (process-command context)))]
                  (deliver-and-await! ctx (if stale? original successor)))
                (is (= 1 @failures))
                (is (= [1] (claimed-epochs ctx tick-id)))
                (is (= 1 @calls))
                (when stale?
                  (is (not-any? #(= :sheet/node-execution-completed (:event/type %))
                                (h/read-tick-events ctx tick-id))
                      "a stale failure cannot close the queued successor")
                  (deliver-and-await! ctx successor))
                (is (h/settle-until! #(sheet/get-execution-result ctx tick-id) :timeout-ms 10000))
                (let [result (sheet/get-execution-result ctx tick-id)]
                  (if stale?
                    (do (is (= :success (:status result)))
                        (is (= "first" (get-in result [:outputs :summary])))
                        (is (= [1 2] (claimed-epochs ctx tick-id)))
                        (is (= 2 @calls)))
                    (do (is (= :failure (:status result)))
                        (is (re-find #"cannot record claim" (or (:error result) "")))
                        (is (= 1 @calls)))))))))))))
