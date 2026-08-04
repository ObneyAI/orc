(ns ai.obney.orc.orc-service.node-trace-scope-test
  "The node-trace read must be scoped to the tick's lifetime, not the tenant's.

   build-node-trace (todo_processors) assembles the :node-trace delivered on
   every tick completion. It intentionally reads completions across tick-ids
   (Phase-2 child ticks carry their own tick-id) — but the read must be
   CURSOR-BOUNDED to events appended after this tick's tree-tick-started
   event. An unbounded {:types #{:sheet/node-execution-completed}} read scans
   and decodes EVERY completion the tenant ever recorded; on a multi-source
   accretion store that is minutes-to-hours of Fressian decode per delivered
   tick, executed before the completion promise is delivered — the caller's
   deref burns its whole budget and the run reads as a hang (the 2026-07
   pseo survey-hang root cause)."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.todo-processors :as tps]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.pubsub.interface :as pubsub]))

(def ^:private build-node-trace #'tps/build-node-trace)

(defn- store []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})]
    {:ps ps
     :es (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})}))

(defn- append! [event-store tenant-id events]
  (let [r (es/append event-store {:tenant-id tenant-id :events events})]
    (when (:cognitect.anomalies/category r)
      (throw (ex-info "test append rejected" r)))
    r))

(defn- completed-event [tick-id node-id extra]
  (es/->event {:type :sheet/node-execution-completed
               :tags #{[:tick tick-id] [:node node-id]}
               :body (merge {:tick-id tick-id :node-id node-id
                             :sheet-id (random-uuid) :status :success}
                            extra)}))

(deftest node-trace-is-cursor-bounded-to-the-ticks-lifetime
  (let [{:keys [ps es]} (store)
        tenant (random-uuid)
        prior-tick (random-uuid)
        this-tick (random-uuid)
        child-tick (random-uuid)
        node-a (random-uuid) node-b (random-uuid) node-c (random-uuid)
        sheet-id (random-uuid)
        ;; --- a PRIOR run: started + completions (one with a heavy payload) ---
        _ (append! es tenant
                   [(es/->event {:type :sheet/tree-tick-started
                                 :tags #{[:tick prior-tick]}
                                 :body {:sheet-id sheet-id :tick-id prior-tick}})
                    (completed-event prior-tick node-a
                                     {:writes {:bulk (vec (range 1000))}})
                    (completed-event prior-tick node-b {})])
        ;; --- THIS tick: started, own completion, a Phase-2 CHILD tick's
        ;; completion (different tick-id — the cross-tick case the trace
        ;; exists to capture), then tree completion ---
        started (es/->event {:type :sheet/tree-tick-started
                             :tags #{[:tick this-tick]}
                             :body {:sheet-id sheet-id :tick-id this-tick}})
        _ (append! es tenant
                   [started
                    (completed-event this-tick node-a {})
                    (completed-event child-tick node-c {})
                    (es/->event {:type :sheet/tree-tick-completed
                                 :tags #{[:tick this-tick]}
                                 :body {:sheet-id sheet-id :tick-id this-tick
                                        :root-status :success}})])
        queries (atom [])
        orig-read es/read
        trace (with-redefs [es/read (fn [store q]
                                      (swap! queries conj q)
                                      (orig-read store q))]
                (build-node-trace es tenant this-tick))]
    (try
      (testing "trace covers this tick + its Phase-2 child, never the prior run"
        (is (= #{[this-tick node-a] [child-tick node-c]}
               (set (map (juxt :tick-id :node-id) trace)))))
      (testing "the cross-tick completions read is cursor-bounded (:after the
                tick's started event) — never an unbounded tenant scan"
        ;; Storage-amp: the read now also pulls :sheet/execution-value-written
        ;; (values rehydrate from the write log), so it is a dual-type read —
        ;; but STILL cursor-bounded. Match the completions-bearing read and
        ;; assert the :after cursor is intact (the load-bearing guarantee).
        (let [completions-q (first (filter #(and (contains? (set (:types %))
                                                            :sheet/node-execution-completed)
                                                 (nil? (:tags %)))
                                           @queries))]
          (is (some? completions-q) "the cross-tick completions read exists")
          (is (= (:event/id started) (:after completions-q))
              "the read must carry :after = this tick's tree-tick-started id;
               without it every completion the tenant ever recorded is decoded
               on every tick delivery (O(store), the accretion-hang root cause)")))
      (finally
        (es/stop es)
        (pubsub/stop ps)))))
