(ns ai.obney.orc.ontology.learning-budget-and-counts-test
  "The hourly consolidation budget counts only the claim decisions that answer a
   consolidation request, and a consolidation request the budget gate skips gives
   back the count it cleared."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(defn- delta [basis]
  {:operation :add :kind :capability :content "x" :episodes []
   :from-legacy-corpus false :evidence-basis basis})

(defn- decision [basis request-id]
  (cond-> {:event/type :living-description/claim-deltas-recorded
           :event/timestamp (java.time.Instant/now)
           :granularity :node-type
           :deltas [(delta basis)]}
    request-id (assoc :request-id request-id)))

(defn- recent [events]
  (get (logic/recent-consolidations {} events) :node-type []))

(deftest a-mechanical-claim-decision-is-not-a-consolidation
  (doseq [basis [:emitted-artifact-outcome :classification-signature :campaign-verdict]]
    (is (empty? (recent [(decision basis nil)]))
        (str "a " basis " decision answers no consolidation request"))))

(deftest a-claim-decision-answering-a-request-is-a-consolidation
  (is (= 1 (count (recent [(decision :observed-runs (random-uuid))])))))

(deftest a-failure-still-counts
  (is (= 1 (count (recent [{:event/type :living-description/consolidation-failed
                            :event/timestamp (java.time.Instant/now)
                            :granularity :node-type}])))))

(defn- fresh-ctx []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/learning-budget-counts-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        base-ctx {:event-store event-store :cache cache :tenant-id (random-uuid)
                  :event-pubsub ps
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        started (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                             (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                     :handler-fn handler-fn :context base-ctx})))
                           {} @tp/processor-registry*)]
    (rmp/l1-clear!)
    (assoc base-ctx :processors started)))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. (::cache-dir ctx))))] (.delete f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(defn- events [ctx types]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types types})))

(defn- eventually [expected f]
  (let [deadline (+ (System/currentTimeMillis) 10000)]
    (loop []
      (let [v (f)]
        (if (or (= expected v) (> (System/currentTimeMillis) deadline))
          v
          (do (Thread/sleep 25) (recur)))))))

(deftest mechanical-decisions-do-not-exhaust-the-budget-of-real-consolidations
  (with-ctx [ctx]
    (command! ctx :living-description/set-consolidation-budget {:target-type :node-type :budget 2})
    (doseq [[target basis] [[:alpha :emitted-artifact-outcome] [:beta :classification-signature]]]
      (command! ctx :living-description/record-claim-deltas
                {:granularity :node-type :target-identifier target :evidence-event-count 0
                 :claim-set-version 0 :deltas [(delta basis)]}))
    (is (zero? (ontology/get-recent-consolidation-count ctx :node-type))
        "two mechanical decisions leave the budget untouched")
    (with-redefs [llm/predict (fn [& _] {:outputs {:operations []} :usage {:total-tokens 1} :model "stub"})]
      (command! ctx :living-description/request-consolidation
                {:target-type :node-type :target-id :gamma :on-demand? true})
      (is (= 1 (eventually 1 #(count (events ctx #{:living-description/consolidation-skipped}))))
          "the real consolidation request is answered")
      (is (not-any? #(= :budget-exhausted (:reason %))
                    (events ctx #{:living-description/consolidation-skipped}))
          "and it is not skipped for an exhausted budget"))))

(defn- count-events [events target-type target-id]
  (->> events (filter #(and (= target-type (:target-type %)) (= target-id (:target-id %)))) count))

(deftest a-skipped-request-gives-back-the-count-it-cleared
  (with-ctx [ctx]
    (command! ctx :living-description/set-consolidation-threshold {:target-type :node-type :threshold 3})
    (command! ctx :living-description/set-consolidation-budget {:target-type :node-type :budget 0})
    (command! ctx :evaluation/set-learning-judges-enabled {:enabled? true})
    (Thread/sleep 100)
    (let [complete! (fn []
                      (command! ctx :sheet/complete-node-execution
                                {:sheet-id (random-uuid) :tick-id (random-uuid) :node-id (random-uuid)
                                 :node-type :repl-researcher :status :success :writes {} :duration-ms 1}))
          requests #(count-events (events ctx #{:living-description/consolidation-requested}) :node-type :repl-researcher)]
      (dotimes [_ 3] (complete!))
      (is (= 1 (eventually 1 requests)) "the third event requests a consolidation")
      (is (= 1 (eventually 1 #(count (events ctx #{:living-description/consolidation-skipped}))))
          "the exhausted budget skips it")
      (is (= 3 (eventually 3 #(ontology/get-consolidation-delta ctx :node-type :repl-researcher)))
          "the skipped request gives its count back")
      (complete!)
      (is (= 2 (eventually 2 requests))
          "the next relevant event requests again"))))

(deftest a-consolidation-that-completes-leaves-the-count-cleared
  (with-ctx [ctx]
    (command! ctx :living-description/set-consolidation-threshold {:target-type :node-type :threshold 3})
    (command! ctx :evaluation/set-learning-judges-enabled {:enabled? true})
    (Thread/sleep 100)
    (with-redefs [llm/predict (fn [& _] {:outputs {:operations []} :usage {:total-tokens 1} :model "stub"})]
      (dotimes [_ 3]
        (command! ctx :sheet/complete-node-execution
                  {:sheet-id (random-uuid) :tick-id (random-uuid) :node-id (random-uuid)
                   :node-type :repl-researcher :status :success :writes {} :duration-ms 1}))
      (is (= 1 (eventually 1 #(count (events ctx #{:living-description/consolidation-requested})))))
      (is (= 1 (eventually 1 #(count (events ctx #{:living-description/consolidation-skipped}))))
          "the consolidation ran and proposed nothing")
      (is (= 0 (ontology/get-consolidation-delta ctx :node-type :repl-researcher))
          "a request answered by a run leaves the count cleared"))))

(defn- relevant [] {:event/type :living-description/relevant-learning-event-recorded
                    :target-type :node-type :target-id :t})
(defn- requested [id] {:event/type :living-description/consolidation-requested :event/id id
                       :target-type :node-type :target-id :t})
(defn- skipped [rid reason] {:event/type :living-description/consolidation-skipped
                             :target-type :node-type :target-id :t :request-id rid :reason reason})
(defn- delta-of [events]
  (get-in (logic/consolidation-delta-counters {} events) [:node-type :t :delta] 0))

(deftest give-back-edge-cases
  (let [r1 (random-uuid) r2 (random-uuid)]
    (testing "two requests in flight give back what each cleared"
      (is (= 2 (delta-of [(relevant) (relevant) (requested r1) (relevant) (requested r2)
                          (skipped r1 :budget-exhausted)])))
      (is (= 3 (delta-of [(relevant) (relevant) (requested r1) (relevant) (requested r2)
                          (skipped r1 :budget-exhausted) (skipped r2 :budget-exhausted)]))))
    (testing "a skip of a request the fold does not know changes nothing"
      (is (= 1 (delta-of [(relevant) (skipped (random-uuid) :budget-exhausted)])))
      (is (= 0 (delta-of [(relevant) (requested r1) (skipped nil :budget-exhausted)]))))
    (testing "a skip is given back once"
      (is (= 2 (delta-of [(relevant) (relevant) (requested r1)
                          (skipped r1 :budget-exhausted) (skipped r1 :budget-exhausted)]))))
    (testing "a run that proposed nothing keeps the count cleared"
      (is (= 0 (delta-of [(relevant) (relevant) (requested r1) (skipped r1 :no-operations-proposed)]))))))
