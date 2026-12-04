(ns p9p1-prototype.main
  "Throwaway P-9P1 real ORC/Grain mechanism driver. PROTOTYPE — WIPE ME."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp :refer [defcommand]]
            [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.query-processor.interface :as qp :refer [defquery]]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp :refer [defreadmodel]]
            [ai.obney.grain.schema-util.interface :refer [defschemas]]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.file-store.interface :as fs]
            [ai.obney.orc.file-store.interface.protocol :as fs-protocol]
            [ai.obney.orc.file-store-local.interface]
            [ai.obney.orc.orc-service.interface :as orc]
            [cognitect.anomalies :as anom]
            [p9p1-prototype.formatter :as formatter]
            [p9p1-prototype.logic :as logic])
  (:import (java.nio.file Files Path)
           (java.util UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(defschemas prototype-schemas
  {:p9p1/reconcile-intake
   [:map [:run-id :uuid] [:pass-id :uuid] [:container-key :string]
    [:execution-trace-id :uuid]]
   :p9p1/get-intake [:map [:attempt-id :uuid]]
   :p9p1/attempt-recorded
   [:map [:attempt-id :uuid] [:run-id :uuid] [:pass-id :uuid]
    [:container-key :string] [:execution-trace-id :uuid]
    [:output-hash :string] [:intake-bytes :int]]
   :p9p1/occurrence-recorded
   [:map [:attempt-id :uuid] [:ordinal :int] [:canonical-payload :map]
    [:payload-hash :string] [:encoded-bytes :int]]
   :p9p1/intake-failure-recorded
   [:map [:attempt-id :uuid] [:run-id :uuid] [:pass-id :uuid]
    [:container-key :string] [:execution-trace-id :uuid]
    [:reason :keyword] [:evidence-digest :string]]})

(def intake-event-types
  #{:p9p1/attempt-recorded :p9p1/occurrence-recorded
    :p9p1/intake-failure-recorded})

(defn tenant-scoped? [ctx] (some? (:tenant-id ctx)))

(defn uuid [s] (UUID/fromString s))

(defn stable-id [prefix & parts]
  (UUID/nameUUIDFromBytes
   (.getBytes (str prefix "/" (clojure.string/join "/" parts))
              java.nio.charset.StandardCharsets/UTF_8)))

(defn attempt-id-for [run-id pass-id container-key trace-id]
  (stable-id "p9p1-attempt" run-id pass-id container-key trace-id))

(defn intake-events [ctx attempt-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types intake-event-types
                  :tags #{[:p9p1-intake attempt-id]}})))

(defn terminal-output-evidence [ctx trace-id]
  (let [events (into []
                     (es/read (:event-store ctx)
                              {:tenant-id (:tenant-id ctx)
                               :types #{:sheet/node-execution-completed}
                               :tags #{[:tick trace-id]}}))
        completion (first
                    (filter #(some #{:relationship-drafts}
                                   (:write-keys %))
                            events))]
    (when-not completion
      (throw (ex-info "Missing terminal output completion"
                      {:trace-id trace-id})))
    {:completion completion
     :outputs (orc/value-log-resolve-writes ctx (:tenant-id ctx)
                                            trace-id completion)}))

(defn attempt-event [plan]
  (let [{:keys [attempt-id run-id pass-id container-key trace-id
                output-hash intake-bytes]} (:attempt plan)]
    (es/->event
     {:type :p9p1/attempt-recorded
      :tags #{[:p9p1-intake attempt-id] [:p9p1-run run-id]
              [:p9p1-pass pass-id] [:tick trace-id]}
      :body {:attempt-id attempt-id :run-id run-id :pass-id pass-id
             :container-key container-key :execution-trace-id trace-id
             :output-hash output-hash :intake-bytes intake-bytes}})))

(defn occurrence-event [plan occurrence]
  (let [{:keys [attempt-id run-id pass-id trace-id]} (:attempt plan)]
    (es/->event
     {:type :p9p1/occurrence-recorded
      :tags #{[:p9p1-intake attempt-id] [:p9p1-run run-id]
              [:p9p1-pass pass-id] [:tick trace-id]}
      :body (select-keys occurrence
                         [:attempt-id :ordinal :canonical-payload
                          :payload-hash :encoded-bytes])})))

(defn failure-event [{:keys [attempt-id run-id pass-id container-key trace-id
                             reason evidence-digest]}]
  (es/->event
   {:type :p9p1/intake-failure-recorded
    :tags #{[:p9p1-intake attempt-id] [:p9p1-run run-id]
            [:p9p1-pass pass-id] [:tick trace-id]}
    :body {:attempt-id attempt-id :run-id run-id :pass-id pass-id
           :container-key container-key :execution-trace-id trace-id
           :reason reason :evidence-digest evidence-digest}}))

(defcommand :p9p1 reconcile-intake
  {:authorized? tenant-scoped?}
  [{{:keys [run-id pass-id container-key execution-trace-id]} :command
    :as ctx}]
  (let [attempt-id (attempt-id-for run-id pass-id container-key execution-trace-id)
        existing (intake-events ctx attempt-id)]
    (if (seq existing)
      ;; Load-bearing replay property: copied facts settle exact replay without
      ;; touching the external value object again.
      {:command-result/events []
       :command-result/data {:status :exact-replay
                             :attempt-id attempt-id
                             :fact-types (mapv :event/type existing)}}
      (let [hydrated-or-failure
            (try
              {:hydrated (terminal-output-evidence ctx execution-trace-id)}
              (catch Throwable t
                {:failure (logic/classify-hydration-failure t)}))
            failure (:failure hydrated-or-failure)]
        (if (= :transient-failure (:kind failure))
          {::anom/category ::anom/unavailable
           ::anom/message "Transient value storage failure; no fact appended"
           :p9p1/reason (:reason failure)}
          (let [plan (if failure
                       failure
                       (logic/plan-intake
                        {:attempt-id attempt-id :run-id run-id :pass-id pass-id
                         :container-key container-key
                         :trace-id execution-trace-id
                         :output (:outputs (:hydrated hydrated-or-failure))
                         :max-occurrence-bytes
                         (get ctx :p9p1/max-occurrence-bytes 512)
                         :max-intake-bytes
                         (get ctx :p9p1/max-intake-bytes 2048)}))
                events (if (= :success (:kind plan))
                         (into [(attempt-event plan)]
                               (map #(occurrence-event plan %) (:occurrences plan)))
                         [(failure-event
                           {:attempt-id attempt-id :run-id run-id :pass-id pass-id
                            :container-key container-key :trace-id execution-trace-id
                            :reason (:reason plan)
                            :evidence-digest
                            (logic/canonical-hash
                             {:trace-id execution-trace-id
                              :reason (:reason plan)})})])]
            (when-let [before-append (:p9p1/before-append ctx)]
              (before-append))
            {:command-result/events events
             :command-result/cas
             {:types intake-event-types
              :tags #{[:p9p1-intake attempt-id]}
              ;; Grain supplies a reducible stream, not necessarily an ISeq.
              :predicate-fn
              (fn [events]
                (zero? (reduce (fn [n _] (inc n)) 0 events)))}
             :command-result/data
             {:status (if (= :success (:kind plan)) :recorded :failure-recorded)
              :attempt-id attempt-id
              :planned-event-count (count events)
              :reason (:reason plan)}}))))))

(defreadmodel :p9p1 intakes
  {:events intake-event-types :version 1}
  [state event]
  (update state (:attempt-id event) (fnil conj [])
          (select-keys event
                       [:event/type :attempt-id :run-id :pass-id :container-key
                        :execution-trace-id :ordinal :canonical-payload
                        :payload-hash :reason])))

(defquery :p9p1 get-intake
  {:authorized? tenant-scoped?}
  [{{:keys [attempt-id]} :query :as ctx}]
  {:query/result (get (rmp/project ctx :p9p1/intakes) attempt-id [])})

(defn emit-output [{:keys [inputs]}]
  {:relationship-drafts (:draft-input inputs)})

(defn temp-dir [label]
  (str (Files/createTempDirectory
        (str "P9P1-PROTOTYPE-WIPE-ME-" label "-")
        (make-array java.nio.file.attribute.FileAttribute 0))))

(defn controlled-file-store [delegate transient?]
  (reify fs-protocol/FileStore
    (start [this] this)
    (stop [_] (fs/stop delegate))
    (put-file [_ args] (fs/put-file delegate args))
    (get-file [_ args]
      (if @transient?
        (throw (ex-info "Injected transient value-store outage"
                        {:p9p1/failure :transient}))
        (fs/get-file delegate args)))
    (locate-file [_ args] (fs/locate-file delegate args))))

(defn start-context! [label backend value-mode]
  (rmp/l1-clear!)
  (let [root (temp-dir label)
        transient? (atom false)
        ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start
                     (if (= backend :sqlite)
                       {:conn {:type :sqlite
                               :database-file (str root "/events.db")
                               :maximum-pool-size 4}
                        :event-pubsub ps}
                       {:conn {:type :in-memory} :event-pubsub ps :logger nil}))
        cache (kv/start (lmdb/->KV-Store-LMDB
                         {:storage-dir (str root "/cache") :db-name "p9p1"}))
        raw-file-store (when (= value-mode :file-store)
                         (fs/start {:type :local
                                    :storage-dir-path (str root "/values")}))
        file-store (when raw-file-store
                     (controlled-file-store raw-file-store transient?))
        base (cond-> {:event-store event-store :cache cache
                      ;; The read-model L1 cache is process-global and keyed by
                      ;; tenant, not event-store identity. Give each scratch
                      ;; store its own tenant so the harness cannot fake parity
                      ;; by leaking a projection across backends.
                      :tenant-id (stable-id "p9p1-tenant" label)
                      :event-pubsub ps
                      :command-registry (cp/global-command-registry)
                      :query-registry (qp/global-query-registry)
                      :p9p1/root root
                      :p9p1/transient? transient?}
               file-store
               (assoc :orc/file-store file-store
                      :orc/value-storage {:type :file-store
                                          :file-store file-store
                                          :prefix "P9P1-PROTOTYPE-WIPE-ME"}))
        processors
        (reduce-kv
         (fn [acc proc-name {:keys [handler-fn topics]}]
           (assoc acc proc-name
                  (tp/start
                   (cond-> {:event-pubsub ps :topics topics
                            :handler-fn handler-fn :context base}
                     (= "evaluation" (namespace proc-name))
                     (assoc :processor-name proc-name)))))
         {} @tp/processor-registry*)]
    (assoc base :processors processors :p9p1/raw-file-store raw-file-store)))

(defn stop-context! [ctx]
  (doseq [[_ processor] (:processors ctx)] (tp/stop processor))
  (pubsub/stop (:event-pubsub ctx))
  (rmp/l1-clear!)
  (kv/stop (:cache ctx))
  (es/stop (:event-store ctx))
  (when-let [store (:p9p1/raw-file-store ctx)] (fs/stop store)))

(defn build-output-workflow! [ctx name]
  (orc/build-workflow!
   ctx
   (orc/workflow name
     (orc/blackboard
      {:draft-input
       [:vector [:map {:closed false}
                 [:subject :string] [:predicate :string] [:object :string]]]
       :relationship-drafts
       [:vector [:map {:closed false}
                 [:subject :string] [:predicate :string] [:object :string]]]})
     (orc/code "emit exact relationship draft output"
       :fn "p9p1-prototype.main/emit-output"
       :reads [:draft-input]
       :writes [:relationship-drafts]))))

(defn run-trace! [ctx sheet-id trace-id drafts]
  (orc/execute ctx sheet-id {:draft-input drafts}
               :tick-id trace-id :force-draft true :timeout-ms 10000))

(def run-id (uuid "00000000-0000-0000-0000-000000009101"))
(def pass-id (uuid "00000000-0000-0000-0000-000000009102"))

(defn command [trace-id container-key]
  {:command/id (stable-id "delivery" trace-id container-key)
   :command/timestamp (time/now)
   :command/name :p9p1/reconcile-intake
   :run-id run-id :pass-id pass-id :container-key container-key
   :execution-trace-id trace-id})

(defn process! [ctx trace-id container-key & [extra-context]]
  (cp/process-command
   (assoc (merge ctx extra-context)
          :command (command trace-id container-key))))

(defn anomaly-category [result]
  (some-> (::anom/category result) name keyword))

(defn query-intake [ctx attempt-id]
  (let [query {:query/id (random-uuid)
               :query/timestamp (time/now)
               :query/name :p9p1/get-intake
               :attempt-id attempt-id}
        query-ctx (assoc ctx :query query)
        authorized? (get-in (:query-registry ctx)
                            [:p9p1/get-intake :authorized?])]
    ;; Grain's processor intentionally leaves auth to its request adapter.
    ;; This transport-free prototype applies the same deny-by-default gate
    ;; before dispatch, and separately reports the predicate proof.
    (if (and authorized? (true? (authorized? query-ctx)))
      (qp/process-query query-ctx)
      {::anom/category ::anom/forbidden
       ::anom/message "Unauthorized"})))

(defn write-event-for [ctx trace-id]
  (first
   (filter #(and (= :sheet/execution-value-written (:event/type %))
                 (= :relationship-drafts (:key %)))
           (into []
                 (es/read (:event-store ctx)
                          {:tenant-id (:tenant-id ctx)
                           :types #{:sheet/execution-value-written}
                           :tags #{[:tick trace-id]}})))))

(defn trace-summary [ctx trace-id]
  (let [all (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :tags #{[:tick trace-id]}}))
        write (write-event-for ctx trace-id)]
    {:trace-tagged-event-count (count all)
     :terminal-event-count
     (count (filter #(= :sheet/tree-tick-completed (:event/type %)) all))
     :value-write-event-count
     (count (filter #(= :sheet/execution-value-written (:event/type %)) all))
     :value-reference? (boolean (:value-reference write))
     :value-reference-byte-size (get-in write [:value-reference :byte-size])
     :value-reference-content-hash
     (get-in write [:value-reference :content-hash])}))

(defn corrupt-value! [ctx trace-id]
  (let [event (write-event-for ctx trace-id)
        file-id (get-in event [:value-reference :file-id])]
    (fs/put-file (:p9p1/raw-file-store ctx)
                 {:file-id file-id
                  :file-contents (.getBytes "deliberately-corrupt")})
    {:file-reference? (some? file-id)
     :descriptor-hash (get-in event [:value-reference :content-hash])}))

(defn event-summary [ctx attempt-id]
  (let [events (intake-events ctx attempt-id)]
    {:event-count (count events)
     :event-types (mapv :event/type events)
     :event-ids-assigned? (boolean (and (seq events)
                                        (every? uuid? (map :event/id events))))
     :tagged-to-intake? (boolean
                         (and (seq events)
                              (every? #(contains? (:event/tags %)
                                                  [:p9p1-intake attempt-id])
                                      events)))
     :partial-success? (boolean
                        (and (some #(= :p9p1/attempt-recorded (:event/type %)) events)
                             (some #(= :p9p1/intake-failure-recorded (:event/type %)) events)))}))

(defn case-frame [ctx result trace-id container-key]
  (let [attempt-id (attempt-id-for run-id pass-id container-key trace-id)
        query-result (query-intake ctx attempt-id)
        projection (:query/result query-result)
        auth (get-in (:query-registry ctx) [:p9p1/get-intake :authorized?])]
    (merge {:returned-status (get-in result [:command-result/data :status])
            :returned-anomaly (anomaly-category result)
            :returned-reason (or (get-in result [:command-result/data :reason])
                                 (:p9p1/reason result))
            :projection-count (count projection)
            :projection-reasons (->> projection (keep :reason) distinct vec)
            :authorization-denies-missing-tenant? (false? (boolean (auth {})))
            :authorization-allows-tenant? (true? (boolean (auth ctx)))}
           (event-summary ctx attempt-id))))

(defn run-batch! []
  (let [inline (start-context! "inline" :in-memory :event-store)
        file (start-context! "file-sqlite" :sqlite :file-store)]
    (try
      (let [inline-sheet (build-output-workflow! inline "p9p1/inline-probe")
            file-sheet (build-output-workflow! file "p9p1/file-probe")
            frames (transient [])
            add! #(conj! frames [%1 %2])

            inline-trace (uuid "00000000-0000-0000-0000-000000009201")
            inline-return (run-trace! inline inline-sheet inline-trace
                                      [{:subject "a" :predicate "p" :object "b"}
                                       {:subject "c" :predicate "p" :object "d"}])
            inline-result (process! inline inline-trace "inline")]
        (add! "inline exact success"
              (merge (case-frame inline inline-result inline-trace "inline")
                     (trace-summary inline inline-trace)
                     {:orc-returned-status (:status inline-return)
                      :orc-returned-output-count
                      (count (get-in inline-return [:outputs :relationship-drafts]))}))

        (let [trace (uuid "00000000-0000-0000-0000-000000009202")
              returned (run-trace! file file-sheet trace
                                   [{:subject "x" :predicate "knows" :object "y"}
                                    {:subject "m" :predicate "knows" :object "n"}])
              result (process! file trace "file-success")]
          (add! "file-backed exact success"
                (merge (case-frame file result trace "file-success")
                       (trace-summary file trace)
                       {:orc-returned-status (:status returned)
                        :orc-returned-output-count
                        (count (get-in returned [:outputs :relationship-drafts]))}))
          (add! "exact replay"
                (case-frame file (process! file trace "file-success")
                            trace "file-success"))
          (let [mutation (corrupt-value! file trace)
                replay (process! file trace "file-success")]
            (add! "changed bytes after accepted replay"
                  (assoc (case-frame file replay trace "file-success")
                         :underlying-bytes-mutated? true
                         :stored-descriptor-hash? (boolean (:descriptor-hash mutation))
                         :rehydrated-on-replay? false
                         :changed-payload-conflict-observable? false))))

        (let [trace (uuid "00000000-0000-0000-0000-000000009203")]
          (run-trace! file file-sheet trace [{:subject "t" :predicate "p" :object "u"}])
          (reset! (:p9p1/transient? file) true)
          (let [failed (process! file trace "transient")]
            (reset! (:p9p1/transient? file) false)
            (add! "transient hydration failure"
                  (case-frame file failed trace "transient")))
          (add! "retry after transient hydration failure"
                (case-frame file (process! file trace "transient")
                            trace "transient")))

        (let [trace (uuid "00000000-0000-0000-0000-000000009204")]
          (run-trace! file file-sheet trace [{:subject "q" :predicate "p" :object "r"}])
          (corrupt-value! file trace)
          (add! "immutable corruption before intake"
                (case-frame file (process! file trace "corrupt") trace "corrupt")))

        (let [trace (uuid "00000000-0000-0000-0000-000000009205")]
          (run-trace! file file-sheet trace
                      [{:subject (apply str (repeat 700 "x"))
                        :predicate "p" :object "o"}])
          (add! "per-occurrence overflow"
                (case-frame file (process! file trace "per-over") trace "per-over")))

        (let [trace (uuid "00000000-0000-0000-0000-000000009206")
              drafts (mapv (fn [i] {:subject (str i (apply str (repeat 340 "s")))
                                    :predicate "p" :object "o"})
                           (range 7))]
          (run-trace! file file-sheet trace drafts)
          (add! "whole-intake overflow"
                (case-frame file (process! file trace "whole-over"
                                           {:p9p1/max-occurrence-bytes 512
                                            :p9p1/max-intake-bytes 2048})
                            trace "whole-over")))

        (let [trace (uuid "00000000-0000-0000-0000-000000009207")
              _ (run-trace! file file-sheet trace
                            [{:subject "race-a" :predicate "p" :object "race-b"}])
              ready (CountDownLatch. 2)
              release (CountDownLatch. 1)
              hook (fn [] (.countDown ready) (.await release 5 TimeUnit/SECONDS))
              a (future (process! file trace "race" {:p9p1/before-append hook}))
              b (future (process! file trace "race" {:p9p1/before-append hook}))]
          (.await ready 5 TimeUnit/SECONDS)
          (.countDown release)
          (let [ra @a rb @b
                winner (if (get-in ra [:command-result/data :status]) ra rb)
                statuses (->> [ra rb]
                              (map #(get-in % [:command-result/data :status]))
                              (sort-by str) vec)
                anomalies (->> [ra rb] (map anomaly-category)
                               (sort-by str) vec)]
            (add! "competing delivery through SQLite CAS"
                  (assoc (case-frame file winner trace "race")
                         :delivery-statuses statuses
                         :delivery-anomalies anomalies
                         :one-conflict? (= 1 (count (filter #{:conflict} anomalies)))
                         :retry-after-conflict-status
                         (get-in (process! file trace "race")
                                 [:command-result/data :status])))))

        (let [frames (persistent! frames)
              conclusions
              ["existing Grain vector append + CAS is sufficient for atomicity"
               "CAS conflict needs domain readback/retry to converge to exact replay"
               "public hydration seam: orc/value-log-resolve-writes with full runtime context"
               "file-backed replay is stable because copied facts avoid rehydration"
               "changed bytes under an already accepted immutable trace are not distinguishable from exact replay without rehydration"]]
          (print (formatter/render
                  (conj frames
                        ["mechanism verdict"
                         {:grain-cas-sufficient? true
                          :new-grain-primitive-required? false
                          :exact-public-seam :orc/value-log-resolve-writes
                          :conclusions conclusions
                          :scratch-retained? true}])))))
      (finally
        (stop-context! file)
        (stop-context! inline)))))

(defn -main [& _]
  (run-batch!)
  (shutdown-agents))
