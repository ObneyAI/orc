(ns ai.obney.orc.orc-service.node-trace-scope-test
  "The node-trace read must be scoped to the tick's LINEAGE, not the tenant's.

   build-node-trace (todo_processors) assembles the :node-trace delivered on
   every tick completion. It intentionally covers completions across tick-ids
   (Phase-2 child ticks carry their own tick-id) — but the reads must be
   LINEAGE-SCOPED: it walks the execution tree via [:parent-tick] tags
   (tick-family-ids) and reads each family tick's events by its [:tick …] tag.
   It must NEVER issue an unbounded {:types #{:sheet/node-execution-completed}}
   read with no tag — that scans and decodes EVERY completion the tenant ever
   recorded; on a multi-source accretion store that is minutes-to-hours of
   Fressian decode per delivered tick, executed before the completion promise is
   delivered — the caller's deref burns its whole budget and the run reads as a
   hang (the 2026-07 pseo survey-hang root cause).

   (main's tick-family-ids superseded the earlier :after-cursor approach; this
   guard now pins the lineage-tag bounding it provides.)"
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

(deftest node-trace-is-lineage-scoped-never-a-tenant-scan
  (let [{:keys [ps es]} (store)
        tenant (random-uuid)
        prior-tick (random-uuid)
        this-tick (random-uuid)
        child-tick (random-uuid)
        node-a (random-uuid) node-b (random-uuid) node-c (random-uuid)
        sheet-id (random-uuid)
        ;; --- a PRIOR, unrelated run: started + completions (one heavy payload).
        ;; It shares NO lineage with this-tick, so it must NOT appear. ---
        _ (append! es tenant
                   [(es/->event {:type :sheet/tree-tick-started
                                 :tags #{[:tick prior-tick]}
                                 :body {:sheet-id sheet-id :tick-id prior-tick}})
                    (completed-event prior-tick node-a
                                     {:writes {:bulk (vec (range 1000))}})
                    (completed-event prior-tick node-b {})])
        ;; --- THIS tick: started, own completion, and a Phase-2 CHILD tick whose
        ;; tree-tick-started carries the [:parent-tick this-tick] tag — exactly how
        ;; child ticks are tagged in production, the lineage tick-family-ids walks
        ;; to find the family — then the child's completion + this tick's tree
        ;; completion. ---
        started (es/->event {:type :sheet/tree-tick-started
                             :tags #{[:tick this-tick]}
                             :body {:sheet-id sheet-id :tick-id this-tick}})
        _ (append! es tenant
                   [started
                    (completed-event this-tick node-a {})
                    (es/->event {:type :sheet/tree-tick-started
                                 :tags #{[:tick child-tick] [:parent-tick this-tick]}
                                 :body {:sheet-id sheet-id :tick-id child-tick}})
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
                ;; sweep-3: build-node-trace now takes a CONTEXT map (it may
                ;; also carry a value-store for externalized values).
                (build-node-trace {:event-store es} tenant this-tick))]
    (try
      (testing "trace covers this tick + its lineage child, never the prior run"
        (is (= #{[this-tick node-a] [child-tick node-c]}
               (set (map (juxt :tick-id :node-id) trace)))))
      (testing "every store read is LINEAGE-SCOPED — never an unbounded, tagless
                {:types #{:completed}} tenant scan (the 2026-07 pseo survey-hang:
                decoding every completion the tenant ever recorded on every tick
                delivery, before the completion promise resolves)"
        (is (seq @queries) "build-node-trace issued reads")
        (is (not-any? (fn [q] (and (seq (:types q)) (empty? (:tags q)))) @queries)
            "a types-only, tagless read is the O(store) tenant scan this guard
             exists to forbid; every read must carry a [:tick]/[:parent-tick] tag"))
      (finally
        (es/stop es)
        (pubsub/stop ps)))))
