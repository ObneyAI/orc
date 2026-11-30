(ns ai.obney.orc.gepa.tree-cold-recovery-test
  "Two separate JVMs prove the tree runtime recovers from a real process death.
   `prepare-<point>` runs a tree optimization on a SQLite store until its
   scripted target or step reaches the crash point, records what had happened,
   and halts the JVM there. `recover-<point>` is a new JVM on the same store:
   ORC's periodic recovery scan brings the run back and it must finish exactly
   as an uninterrupted run, repeating only the interrupted call."
  (:require [ai.obney.grain.event-store-sqlite-v3.interface]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.core.todo-processors :as todo]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.gepa.tree-recovery-test :as t]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.test :as test :refer [is]])
  (:import [java.nio.file Files]))

(def ^:private metric-options
  {:metric-id "cold/tree-metric" :metric-revision "1" :metric-retry-safe? true})

(def ^:private points
  {"seed" {:interrupted-model-call? false
           :pred #(and (= :step (:kind %)) (= :account (:step %)) (= 1 (:n %)))}
   "proposal" {:interrupted-model-call? true
               :pred #(and (= :target (:kind %)) (= 3 (:times %)) (= 1 (:child-n %)))}
   "valset" {:interrupted-model-call? true
             :pred #(and (= :target (:kind %)) (= 3 (:times %)) (= 5 (:child-n %)))}})

(defn- sqlite-context [database tenant-id world extra]
  (let [provider (keyword (str "gepa-cold-tree-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn (t/world-reply world)})
    (h/create-async-test-context
      {:event-store-conn {:type :sqlite :database-file database :maximum-pool-size 2}
       :context (merge {:tenant-id tenant-id
                        :llm-provider provider
                        :orc/instance-id (random-uuid)
                        :orc/execution-lease-ms 400}
                       extra)})))

(defn- poller-context
  "A context whose processors will run on Grain's tenant poller, as in
   production: the test pubsub processors are stopped before any event exists."
  [database tenant-id world extra]
  (let [ctx (sqlite-context database tenant-id world extra)]
    (h/stop-test-processors! ctx)
    (dissoc ctx :processors)))

(defn- start-poller! [ctx]
  (tp/start-tenant-poller {:event-store (:event-store ctx)
                           :tenant-ids #{(:tenant-id ctx)}
                           :context (dissoc ctx :tenant-id :event-store)
                           :poll-interval-ms 50}))

(defn- event-counts [ctx optimization-id]
  (frequencies (map :event/type (t/opt-events ctx optimization-id))))

(defn prepare! [point manifest-path poller?]
  (when (.exists (io/file manifest-path))
    (throw (ex-info "Refusing to replace an existing recovery manifest" {:path manifest-path})))
  (let [{:keys [pred]} (get points point)
        dir (.toFile (Files/createTempDirectory "orc-gepa-tree-cold-"
                       (make-array java.nio.file.attribute.FileAttribute 0)))
        database (str (io/file dir "events.db"))
        tenant-id (random-uuid)
        world (t/new-world)
        ctx (if poller?
              (poller-context database tenant-id world {})
              (sqlite-context database tenant-id world {}))
        poller (when poller? (start-poller! ctx))
        original-account todo/tree-account
        gate-step (fn [step-key original]
                    (fn [step-ctx]
                      (t/park! world {:kind :step :step step-key
                                      :n (get (swap! (:steps world) update step-key (fnil inc 0)) step-key)})
                      (original step-ctx)))]
    (with-redefs [todo/tree-account (gate-step :account original-account)]
      (let [sheet-id (sheet/build-workflow! ctx (t/target-workflow "gepa-tree-cold-recovery"))
            _ (reset! (:park-when world) pred)
            started (gepa/optimize! ctx (merge {:sheet-id sheet-id :trainset t/trainset :valset t/valset
                                                :metric-fn (t/metric-for world)
                                                :config t/base-config
                                                :runtime :tree
                                                :inherit-from-previous false}
                                               metric-options))
            optimization-id (:optimization-id started)
            reached (deref (:crashed world) 60000 ::never-reached)]
        (is (= :running (:status started)))
        (is (not= ::never-reached reached) "the run reached the crash point")
        (let [counts (event-counts ctx optimization-id)]
          (is (= 1 (get counts :gepa/optimization-started)))
          (is (nil? (get counts :gepa/optimization-completed)))
          (spit manifest-path
                (pr-str {:database database :tenant-id tenant-id :point point
                         :prepare-pid (.pid (java.lang.ProcessHandle/current))
                         :optimization-id optimization-id
                         :reached (select-keys reached [:kind :step :n :times :child-n :question])
                         :before {:target-calls @(:target-calls world)
                                  :proposals @(:proposals world)
                                  :metric-calls (reduce + (vals @(:metric-calls world)))
                                  :tick-starts (t/tick-starts ctx)
                                  :event-counts counts}}))
          (prn {:manifest manifest-path :database database :point point :reached reached
                :event-counts counts :poller? (boolean poller)}))))
    (flush)
    nil))

(defn recover! [point manifest-path poller?]
  (let [{:keys [database tenant-id prepare-pid optimization-id before]}
        (edn/read-string (slurp manifest-path))
        {:keys [interrupted-model-call?]} (get points point)
        reference (t/reference-run metric-options)
        world (t/new-world)
        ctx (if poller?
              (poller-context database tenant-id world {})
              (sqlite-context database tenant-id world {:orc/clock-fn (t/later-clock)}))
        poller (atom nil)]
    (try
      (is (not= prepare-pid (.pid (java.lang.ProcessHandle/current)))
          "Recovery must run in a separate JVM")
      (let [state (rm/get-tree-state ctx optimization-id)]
        (is (= :running (:status state)) "the run was unfinished when its process died")
        (is (= {:kind :custom :metric-id "cold/tree-metric" :revision "1" :retry-safe? true}
               (select-keys (:metric-descriptor state) [:kind :metric-id :revision :retry-safe?])))
        (is (= :metric-registration-missing
               (:reason (logic/resolve-metric ctx (:metric-descriptor state))))
            "the new process has no metric registration until it restores the identity")
        (gepa/register-metric! ctx (:metric-descriptor state) (t/metric-for world)))
      (is (= (:event-counts before) (event-counts ctx optimization-id))
          "the new JVM sees exactly what the dead one recorded")
      (when poller? (reset! poller (start-poller! ctx)))
      (let [stop-scan (t/start-recovery-scan! ctx)]
        (try
          (is (= :completed (t/await-status ctx optimization-id #{:completed :failed} 90000)))
          (finally (stop-scan))))
      (let [signature (t/run-signature ctx optimization-id)
            target-after @(:target-calls world)
            metric-after (reduce + (vals @(:metric-calls world)))]
        (is (= (:signature reference) signature)
            "the resumed run reached the uninterrupted run's final state")
        (is (= (:counts (:signature reference)) (:counts signature))
            "every GEPA fact was recorded exactly once")
        (is (= (+ (- (:target-calls reference) (:target-calls before))
                  (if interrupted-model-call? 1 0))
               target-after)
            "only the interrupted model call was repeated; no completed evaluation ran again")
        (is (= (- (:proposals reference) (:proposals before)) @(:proposals world))
            "no completed proposal ran again")
        (is (= (- (:metric-calls reference) (:metric-calls before)) metric-after)
            "no completed grading call ran again")
        (is (= (:tick-starts reference) (t/tick-starts ctx))
            "no replacement run was started for any example")
        (let [again (gepa/resume! ctx optimization-id)]
          (is (= :already-terminal (:status again))))
        (is (= signature (t/run-signature ctx optimization-id))
            "resuming the finished run recorded nothing")
        (prn {:point point :target-calls-recover target-after :metric-calls-recover metric-after
              :proposals-recover @(:proposals world)
              :before (select-keys before [:target-calls :proposals :metric-calls])
              :reference (select-keys reference [:target-calls :proposals :metric-calls :tick-starts])}))
      (finally
        (when @poller (tp/stop-tenant-poller @poller))
        (h/stop-async-context ctx)))))

(defn -main [mode manifest-path]
  (let [watchdog (doto (Thread. (fn [] (Thread/sleep 240000) (System/exit 2)))
                   (.setDaemon true) (.start))
        [action named] (let [i (.indexOf ^String mode "-")]
                         [(subs mode 0 i) (subs mode (inc i))])
        poller? (.startsWith ^String named "poller-")
        point (if poller? (subs named (count "poller-")) named)
        counts (binding [test/*report-counters* (ref test/*initial-report-counters*)]
                 (try
                   (when-not (contains? points point)
                     (throw (ex-info "Unknown crash point" {:point point :known (keys points)})))
                   (case action
                     "prepare" (prepare! point manifest-path poller?)
                     "recover" (recover! point manifest-path poller?)
                     (throw (ex-info "Expected prepare-<point> or recover-<point>" {:mode mode})))
                   (catch Throwable e
                     (test/do-report {:type :error :message "Tree cold recovery CLI failed"
                                      :expected :success :actual e})))
                 @test/*report-counters*)
        failed? (pos? (+ (:fail counts) (:error counts)))]
    (prn {:mode mode :assertions (+ (:pass counts) (:fail counts) (:error counts)) :counts counts})
    (flush)
    (if (= "prepare" action)
      (.halt (Runtime/getRuntime) (if failed? 1 0))
      (do (shutdown-agents)
          (System/exit (if failed? 1 0))))))
