(ns ai.obney.orc.gepa.tree-recovery-test
  "Generated from specs/gepa.allium: ResumeFromRecordedBoundary,
   ExclusiveEvaluationOwnership, RecoverOriginalExecution, AutomaticTaskRecovery,
   PreserveMetricIdentity, BoundedSafeMetricRecovery,
   AttemptAccountingSurvivesRecovery and CompleteComparisonsOnly for the tree
   runtime. Every test drives the public gepa/optimize! (:runtime :tree), ORC's
   own recovery (the registered periodic recovery scan, or gepa/resume!) and
   GEPA's queries and events. A crash is a process that stops where a scripted
   hook parks it: its processors are stopped, a new instance with a later clock
   restarts them against the same event store, and recovery finishes the run.
   Recovery here runs on pubsub-driven test processors; the production
   tenant-poller path is exercised by the two-JVM harness."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.periodic-task.interface :as periodic]
            [ai.obney.orc.gepa.core.commands :as commands]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.core.read-models :as rm]
            [ai.obney.orc.gepa.core.todo-processors :as todo]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- proposal-request? [text]
  (str/includes? text "write a new instruction"))

(defn- times-of [text]
  (some-> (re-find #"TIMES-(\d+)" text) second parse-long))

(defn- question-of [text]
  (some-> (re-find #"question: (\d+)" text) second parse-long))

(defn new-world []
  {:target-calls (atom 0)
   :child-calls (atom 0)
   :proposals (atom 0)
   :metric-calls (atom {})
   :steps (atom {})
   :park-when (atom nil)
   :crashed (promise)
   :gate (promise)
   :metric-script (atom (fn [_question _nth] nil))})

(defn park! [world event]
  (when-let [pred @(:park-when world)]
    (when (and (not (realized? (:crashed world))) (pred event))
      (deliver (:crashed world) event)
      @(:gate world)
      (throw (ex-info "released after the crash" {})))))

(defn world-reply [world]
  (fn [request]
    (let [text (request-text request)]
      (if (proposal-request? text)
        (do (swap! (:proposals world) inc)
            (park! world {:kind :proposal :n @(:proposals world)})
            {:reasoning "The answers should be three times the question."
             :new-instruction "Answer the question. TIMES-3"})
        (let [n (question-of text)
              times (or (times-of text) 1)
              call (swap! (:target-calls world) inc)
              of-times (when (= 3 times) (swap! (:child-calls world) inc))]
          (park! world {:kind :target :n call :times times :child-n of-times :question n})
          {:answer (str (* times n))})))))

(defn metric-for [world]
  (fn [input output]
    (let [question (get input "question")
          nth-call (get (swap! (:metric-calls world) update question (fnil inc 0)) question)]
      (park! world {:kind :metric :question question :n nth-call
                    :total (reduce + (vals @(:metric-calls world)))})
      (case (@(:metric-script world) question nth-call)
        :throw (throw (ex-info "scripted metric failure" {:question question}))
        :hang (Thread/sleep 60000)
        nil)
      (let [expected (get input "answer")
            actual (or (:answer output) (get output "answer"))]
        {:score (if (= expected (str actual)) 1.0 0.0)
         :feedback (str "expected " expected " but the assistant said " actual)}))))

(defn row [n]
  {"question" (str n) "answer" (str (* 3 n))})

(defn target-workflow [workflow-name]
  (sheet/workflow workflow-name
    (sheet/blackboard {:question :string :answer :string})
    (sheet/llm "answer" :instruction "Answer the question. TIMES-1"
               :reads [:question] :writes [:answer])))

(def trainset (mapv row [1 2 3]))
(def valset (mapv row [4 5 6 7]))

(def base-config
  {:max-metric-calls 15 :reflection-minibatch-size 3 :parallel 1 :seed 0})

(defn later-clock [] #(.plusSeconds (java.time.Instant/now) 3600))

(defn- start-context [world & [extra]]
  (let [provider (keyword (str "gepa-recovery-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn (world-reply world)})
    (h/create-async-test-context
      {:context (merge {:llm-provider provider
                        :orc/instance-id (random-uuid)
                        :orc/execution-lease-ms 400}
                       extra)})))

(defn- forget-process-work!
  "A thread cannot be killed in-process, so the parked work is forgotten the way
   a dead process's would be: it is no longer live or leased by this process."
  []
  (doseq [var-name ["live-work" "queued"]]
    (when-let [registry (find-var (symbol "ai.obney.orc.orc-service.core.logic" var-name))]
      (reset! @registry {}))))

(defn- crash! [ctx]
  (h/stop-test-processors! ctx)
  (forget-process-work!)
  (dissoc ctx :processors))

(defn- restart [base]
  (let [recovered (assoc base :orc/instance-id (random-uuid) :orc/clock-fn (later-clock))]
    (assoc recovered :processors (h/start-test-processors recovered))))

(defn- optimize-options [world sheet-id extra]
  (merge {:sheet-id sheet-id :trainset trainset :valset valset
          :metric-fn (metric-for world)
          :config base-config
          :runtime :tree
          :inherit-from-previous false}
         extra))

(defn await-status [ctx optimization-id statuses timeout-ms]
  (h/settle-until!
    #(contains? statuses (:status (:query/result (gepa/get-progress ctx optimization-id))))
    :timeout-ms timeout-ms)
  (:status (:query/result (gepa/get-progress ctx optimization-id))))

(defn opt-events [ctx optimization-id]
  (filterv #(= optimization-id (:optimization-id %)) (h/read-all-events ctx)))

(defn run-signature
  "What a finished run recorded, without the ids that differ between two runs:
   the candidates by instructions, each round's choices, every score set, each
   round's outcome and the winner."
  [ctx optimization-id]
  (let [events (opt-events ctx optimization-id)
        by-type (group-by :event/type events)
        instructions (into {} (map (juxt :candidate-id :instructions))
                           (:gepa/candidate-created by-type))
        named #(get instructions %)]
    {:candidates (mapv (juxt :instructions (comp count :parent-ids)) (:gepa/candidate-created by-type))
     :rounds (mapv #(-> (select-keys % [:round-index :component :minibatch])
                        (assoc :random-state (hash (:random-state %)))
                        (assoc :parent (named (:parent-id %))))
                   (:gepa/round-started by-type))
     :scored (mapv #(-> (select-keys % [:scope :round-index :scores :fingerprints :metric-calls])
                        (assoc :candidate (named (:candidate-id %))))
                   (:gepa/candidate-scored by-type))
     :settled (mapv #(-> (select-keys % [:round-index :outcome :perfect? :reached-reflection?])
                         (assoc :child (named (:child-id %))))
                    (:gepa/round-settled by-type))
     :winner (named (:best-candidate-id (first (:gepa/optimization-completed by-type))))
     :counts (frequencies (remove #{:gepa/metric-attempt-started} (map :event/type events)))}))

(defn tick-starts [ctx]
  (count (filter #(= :sheet/tree-tick-started (:event/type %)) (h/read-all-events ctx))))

(defn root-starts
  "How many times the engine recorded the root execution's ticks starting."
  [ctx optimization-id]
  (count (filter #(and (= :sheet/tree-tick-started (:event/type %))
                       (= (logic/root-tick-id optimization-id) (:tick-id %)))
                 (h/read-all-events ctx))))

(defn reference-run
  "The same run, uninterrupted."
  [extra]
  (let [world (new-world)
        ctx (start-context world)]
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-ref-" (random-uuid))))
            result (gepa/optimize! ctx (optimize-options world sheet-id
                                                         (merge {:block? true :timeout-ms 60000} extra)))]
        (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
        {:signature (run-signature ctx (:optimization-id result))
         :target-calls @(:target-calls world)
         :proposals @(:proposals world)
         :metric-calls (reduce + (vals @(:metric-calls world)))
         :tick-starts (tick-starts ctx)
         :root-starts (root-starts ctx (:optimization-id result))})
      (finally (h/stop-async-context ctx)))))

(defn start-recovery-scan!
  "ORC's registered periodic recovery scan against the recovered process."
  [ctx]
  (let [unregister (sheet/register-recovery-scan-context-fn! (constantly ctx))
        triggers (periodic/start-periodic-triggers!
                   {:append-fn #(es/append (:event-store ctx) %)
                    :tenant-ids-fn #(set (keys (es/tenants (:event-store ctx))))})]
    (fn []
      (periodic/stop-periodic-triggers! triggers)
      (unregister))))

(defn- crash-run
  "Start the run without blocking, park it where `pred` matches, crash, restart
   against the same store and let `recover!` bring it back. `before-restart`
   runs between the crash and the restart."
  [pred recover! & [{:keys [extra metric-script before-restart]}]]
  (let [world (new-world)
        ctx (start-context world)
        base (dissoc ctx :processors)
        recovered (atom nil)
        wrap (fn [step-key original]
               (fn [step-ctx]
                 (park! world {:kind :step :step step-key
                               :n (get (swap! (:steps world) update step-key (fnil inc 0)) step-key)})
                 (original step-ctx)))]
    (when metric-script (reset! (:metric-script world) metric-script))
    (try
      (with-redefs [todo/tree-account (wrap :account todo/tree-account)
                    todo/tree-begin (wrap :begin todo/tree-begin)]
        (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-crash-" (random-uuid))))
              _ (reset! (:park-when world) pred)
              started (gepa/optimize! ctx (optimize-options world sheet-id extra))
              optimization-id (:optimization-id started)
              crashed (deref (:crashed world) 60000 ::never-reached)]
          (is (not= ::never-reached crashed) "the run reached the crash point")
          (let [before (opt-events ctx optimization-id)
                _ (crash! ctx)
                _ (reset! (:park-when world) nil)
                _ (when before-restart (before-restart ctx optimization-id))
                revived (restart base)]
            (reset! recovered revived)
            (let [recover (recover! revived optimization-id)]
              (try
                (let [status (await-status revived optimization-id #{:completed :failed} 60000)]
                  {:optimization-id optimization-id
                   :crashed crashed
                   :before before
                   :status status
                   :events (opt-events revived optimization-id)
                   :state (rm/get-tree-state revived optimization-id)
                   :signature (when (= :completed status) (run-signature revived optimization-id))
                   :resume-again (when (= :completed status)
                                   (gepa/resume! revived optimization-id))
                   :signature-after-resume (when (= :completed status)
                                             (run-signature revived optimization-id))
                   :target-calls @(:target-calls world)
                   :proposals @(:proposals world)
                   :metric-calls (reduce + (vals @(:metric-calls world)))
                   :question-calls @(:metric-calls world)
                   :tick-starts (tick-starts revived)})
                (finally (when (fn? recover) (recover))))))))
      (finally
        (deliver (:gate world) ::released)
        (h/stop-async-context (or @recovered ctx))))))

(defn- scan-recovery [revived _optimization-id]
  (start-recovery-scan! revived))

(def ^:private crash-points
  [["mid seed evaluation: the second seed example was running"
    #(and (= :target (:kind %)) (= 2 (:n %))) true]
   ["after the seed was recorded, before the first round"
    #(and (= :step (:kind %)) (= :account (:step %)) (= 1 (:n %))) false]
   ["mid parent minibatch: the second parent example was running"
    #(and (= :target (:kind %)) (= 6 (:n %))) true]
   ["after the proposal step completed, before the child was evaluated"
    #(and (= :target (:kind %)) (= 3 (:times %)) (= 1 (:child-n %))) true]
   ["mid child evaluation: the second child example was running"
    #(and (= :target (:kind %)) (= 3 (:times %)) (= 2 (:child-n %))) true]
   ["mid full valset evaluation: the second valset example was running"
    #(and (= :target (:kind %)) (= 3 (:times %)) (= 5 (:child-n %))) true]
   ["between a settled round and the next round"
    #(and (= :step (:kind %)) (= :begin (:step %)) (= 2 (:n %))) false]])

(defn- assert-resumed-like-reference [reference result extra-target]
  (let [signature (:signature result)]
    (is (= (:signature reference) signature)
        "the resumed run reached the uninterrupted run's final state")
    (is (= (:counts (:signature reference)) (:counts signature))
        "every GEPA fact was recorded once")
    (is (= (+ (:target-calls reference) extra-target) (:target-calls result))
        "only the interrupted model call ran again")
    (is (= (:proposals reference) (:proposals result))
        "no completed proposal was repeated")
    (is (= (:tick-starts reference) (:tick-starts result))
        "no replacement run was started for any example")))

(deftest a-non-blocking-start-dispatches-the-root-run-durably-before-it-returns
  (let [world (new-world)
        ctx (start-context world)
        original future-call
        test-thread (Thread/currentThread)]
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-start-" (random-uuid))))
            started (with-redefs [future-call (fn [f]
                                                (if (identical? test-thread (Thread/currentThread))
                                                  (throw (ex-info "optimize! started a thread of its own" {}))
                                                  (original f)))]
                      (gepa/optimize! ctx (optimize-options world sheet-id {})))
            optimization-id (:optimization-id started)]
        (is (= :running (:status started)) (pr-str started))
        (is (= 1 (count (filter #(and (= :sheet/tree-tick-started (:event/type %))
                                      (nil? (:parent-tick-id %)))
                                (h/read-all-events ctx))))
            "the root run's start is already durable when optimize! returns")
        (is (= :completed (await-status ctx optimization-id #{:completed :failed} 60000))))
      (finally (h/stop-async-context ctx)))))

(deftest a-run-whose-root-fails-is-recorded-failed-without-its-starter
  (let [world (new-world)
        ctx (start-context world)]
    (reset! (:metric-script world) (fn [question _] (when (= "5" question) :throw)))
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-fail-" (random-uuid))))
            started (gepa/optimize! ctx (optimize-options world sheet-id {}))
            optimization-id (:optimization-id started)]
        (is (= :failed (await-status ctx optimization-id #{:completed :failed} 60000)))
        (is (= 1 (count (filter #(= :gepa/optimization-failed (:event/type %))
                                (opt-events ctx optimization-id)))))
        (is (empty? (filter #(= :gepa/candidate-scored (:event/type %))
                            (opt-events ctx optimization-id)))
            "no incomplete comparison was recorded")
        (is (str/includes? (str (:error-message (rm/get-tree-state ctx optimization-id)))
                           "metric")))
      (finally (h/stop-async-context ctx)))))

(deftest a-crash-at-every-boundary-resumes-to-the-uninterrupted-run
  (let [reference (reference-run {})]
    (is (= 17 (:target-calls reference)))
    (is (= 1 (:proposals reference)))
    (is (= 17 (:metric-calls reference)))
    (doseq [[label pred interrupted-model-call?] crash-points]
      (testing label
        (let [result (crash-run pred scan-recovery)]
          (is (= :completed (:status result)) (pr-str (:crashed result)))
          (println "RECOVERY-COUNTS"
                   (pr-str {:point label
                            :gepa-events-before-crash (count (:before result))
                            :gepa-events-after (count (:events result))
                            :target-calls (:target-calls result)
                            :proposals (:proposals result)
                            :metric-calls (:metric-calls result)
                            :reference (select-keys reference [:target-calls :proposals :metric-calls])}))
          (when (= :completed (:status result))
            (assert-resumed-like-reference reference result (if interrupted-model-call? 1 0))
            (is (= (:metric-calls reference) (:metric-calls result))
                "no completed grading call was repeated")))))))

(deftest gepa-resume-continues-a-tree-run-from-its-recorded-boundary
  (let [reference (reference-run {})
        pred #(and (= :target (:kind %)) (= 3 (:times %)) (= 1 (:child-n %)))
        resumed (atom nil)
        result (crash-run pred
                          (fn [revived optimization-id]
                            (reset! resumed (gepa/resume! revived optimization-id))
                            nil))]
    (is (= :resumed (:status @resumed)) (pr-str @resumed))
    (is (= :completed (:status result)))
    (assert-resumed-like-reference reference result 1)
    (is (= :already-terminal (:status (:resume-again result))))
    (is (= (:signature result) (:signature-after-resume result))
        "resuming a finished run recorded nothing")))

(defn- blocking-run [extra metric-script]
  (let [world (new-world)
        ctx (start-context world)]
    (reset! (:metric-script world) metric-script)
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-metric-" (random-uuid))))
            result (gepa/optimize! ctx (optimize-options world sheet-id
                                                         (merge {:block? true :timeout-ms 60000} extra)))]
        {:result result
         :world world
         :signature (when (= :completed (:status result))
                      (run-signature ctx (:optimization-id result)))
         :events (opt-events ctx (:optimization-id result))
         :metric-calls (reduce + (vals @(:metric-calls world)))
         :question-calls @(:metric-calls world)})
      (finally (h/stop-async-context ctx)))))

(deftest a-metric-declared-safe-to-repeat-is-retried-within-its-attempts
  (let [reference (reference-run {:metric-retry-safe? true})
        run (blocking-run {:metric-retry-safe? true}
                          (fn [question n] (when (and (= "5" question) (<= n 2)) :throw)))]
    (is (= :completed (:status (:result run))) (pr-str (dissoc (:result run) :best-candidate)))
    (is (= (:signature reference) (:signature run))
        "retries are invisible in what the optimization records")
    (is (= (+ (:metric-calls reference) 2) (:metric-calls run))
        "the failed attempts were extra invocations, not extra metric calls")
    (is (= 4 (get (:question-calls run) "5")))))

(deftest a-metric-safe-to-repeat-fails-the-evaluation-after-its-default-three-attempts
  (let [run (blocking-run {:metric-retry-safe? true} (fn [question _] (when (= "5" question) :throw)))]
    (is (= :failed (:status (:result run))))
    (is (= 3 (get (:question-calls run) "5")))
    (is (empty? (filter #(= :gepa/candidate-scored (:event/type %)) (:events run)))
        "a failed evaluation never becomes a zero score")))

(deftest the-configured-attempt-limit-bounds-the-retries
  (let [run (blocking-run {:metric-retry-safe? true
                           :config (assoc base-config :metric-max-attempts 2)}
                          (fn [question _] (when (= "5" question) :throw)))]
    (is (= :failed (:status (:result run))))
    (is (= 2 (get (:question-calls run) "5")))))

(deftest a-metric-not-declared-safe-to-repeat-is-never-retried
  (let [run (blocking-run {} (fn [question n] (when (and (= "5" question) (= 1 n)) :throw)))]
    (is (= :failed (:status (:result run))))
    (is (= 1 (get (:question-calls run) "5")))
    (is (empty? (filter #(= :gepa/candidate-scored (:event/type %)) (:events run))))))

(deftest an-attempt-that-outlives-its-timeout-is-retried-when-safe
  (let [reference (reference-run {:metric-retry-safe? true})
        run (blocking-run {:metric-retry-safe? true
                           :config (assoc base-config :metric-timeout-ms 400)}
                          (fn [question n] (when (and (= "5" question) (= 1 n)) :hang)))]
    (is (= :completed (:status (:result run))) (pr-str (dissoc (:result run) :best-candidate)))
    (is (= (:signature reference) (:signature run)))
    (is (= 3 (get (:question-calls run) "5")))))

(def ^:private mid-metric
  #(and (= :metric (:kind %)) (= 3 (:total %))))

(deftest a-crash-inside-a-safe-metric-retries-it-once-more-and-resumes-exactly
  (let [reference (reference-run {:metric-retry-safe? true})
        result (crash-run mid-metric scan-recovery {:extra {:metric-retry-safe? true}})]
    (is (= :completed (:status result)))
    (assert-resumed-like-reference reference result 0)
    (is (= (inc (:metric-calls reference)) (:metric-calls result))
        "only the interrupted grading call ran again")))

(deftest a-crash-inside-an-unsafe-metric-requires-recovery-attention
  (let [result (crash-run mid-metric scan-recovery)]
    (is (= :failed (:status result)))
    (is (= 1 (get (:question-calls result) "6"))
        "the metric was not run again on an unknown outcome")
    (is (str/includes? (str (:error-message (:state result))) "unknown"))
    (is (empty? (filter #(= :gepa/candidate-scored (:event/type %)) (:events result))))))

(deftest a-custom-metric-lost-in-a-restart-is-reported-never-replaced-by-a-default
  (let [forget (fn [ctx optimization-id]
                 (logic/unregister! ctx (:metric-descriptor (rm/get-tree-state ctx optimization-id))))
        result (crash-run (fn [event] (and (= :step (:kind event)) (= :account (:step event))
                                           (= 1 (:n event))))
                          scan-recovery
                          {:before-restart forget})
        scored #(count (filter (fn [e] (= :gepa/candidate-scored (:event/type e))) %))]
    (is (= :failed (:status result)))
    (is (str/includes? (str (:error-message (:state result))) "metric-registration-missing"))
    (is (= (scored (:before result)) (scored (:events result)))
        "nothing was scored with a substitute metric")
    (is (= 4 (:metric-calls result))
        "the original metric ran for the seed only")))

(deftest resume-dispatches-a-root-that-was-never-started-and-the-run-completes-exactly
  (let [reference (reference-run {})
        world (new-world)
        ctx (start-context world)]
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-undispatched-" (random-uuid))))
            started (with-redefs [commands/dispatch-root! (fn [& _] nil)]
                      (gepa/optimize! ctx (optimize-options world sheet-id {})))
            optimization-id (:optimization-id started)
            root-starts #(root-starts ctx optimization-id)]
        (is (= :running (:status started)))
        (is (zero? (root-starts)) "the crash left optimization-started without a root run")
        (let [stop-scan (start-recovery-scan! ctx)]
          (try
            (Thread/sleep 3000)
            (finally (stop-scan))))
        (is (zero? (root-starts))
            "neither ORC's recovery scan nor GEPA's can see a run whose root never started")
        (let [resumed (gepa/resume! ctx optimization-id)]
          (is (= :resumed (:status resumed)))
          (is (= :root-dispatch (:boundary resumed))))
        (is (= :completed (await-status ctx optimization-id #{:completed :failed} 60000)))
        (is (= (:root-starts reference) (root-starts)) "the root was dispatched once: its ticks match the uninterrupted run")
        (is (= (:signature reference) (run-signature ctx optimization-id)))
        (is (= (:target-calls reference) @(:target-calls world)))
        (is (= (:proposals reference) @(:proposals world)))
        (is (= (:metric-calls reference) (reduce + (vals @(:metric-calls world)))))
        (let [before (run-signature ctx optimization-id)]
          (is (= :already-terminal (:status (gepa/resume! ctx optimization-id))))
          (is (= before (run-signature ctx optimization-id)))
          (is (= (:root-starts reference) (root-starts)))))
      (finally (h/stop-async-context ctx)))))

(defn- gepa-scan-beat!
  "One scheduler beat of GEPA's registered periodic recovery, as Grain performs it."
  [ctx]
  (let [handler (:handler-fn (get @periodic/periodic-trigger-registry* :gepa/recover-evaluations))
        result (handler (:tenant-id ctx) (java.time.Instant/now))]
    (when-let [events (:result/events result)]
      (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx) :events events}))
    result))

(deftest gepas-periodic-recovery-dispatches-a-root-that-was-never-started
  (let [reference (reference-run {})
        world (new-world)
        ctx (start-context world {:gepa/root-dispatch-grace-ms 1500})]
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-scan-" (random-uuid))))
            started (with-redefs [commands/dispatch-root! (fn [& _] nil)]
                      (gepa/optimize! ctx (optimize-options world sheet-id {})))
            optimization-id (:optimization-id started)
            starts #(root-starts ctx optimization-id)]
        (gepa-scan-beat! ctx)
        (Thread/sleep 300)
        (is (zero? (starts)) "a run that is only now starting is left to its starter")
        (Thread/sleep 1500)
        (run! deref (mapv (fn [_] (future (gepa-scan-beat! ctx))) (range 3)))
        (is (= :completed (await-status ctx optimization-id #{:completed :failed} 60000)))
        (is (= (:root-starts reference) (starts))
            "scans racing each other dispatched the root once")
        (is (= (:signature reference) (run-signature ctx optimization-id)))
        (is (= (:target-calls reference) @(:target-calls world)))
        (is (= (:proposals reference) @(:proposals world)))
        (is (= (:metric-calls reference) (reduce + (vals @(:metric-calls world)))))
        (gepa-scan-beat! ctx)
        (Thread/sleep 500)
        (is (= (:counts (:signature reference)) (:counts (run-signature ctx optimization-id)))
            "a scan of a finished run records nothing")
        (is (= :already-terminal (:status (gepa/resume! ctx optimization-id)))))
      (finally (h/stop-async-context ctx)))))

(deftest a-duplicate-dispatch-by-scans-and-resume-is-harmless
  (let [reference (reference-run {})
        world (new-world)
        ctx (start-context world {:gepa/root-dispatch-grace-ms 200})]
    (try
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow (str "recovery-scan-" (random-uuid))))
            started (with-redefs [commands/dispatch-root! (fn [& _] nil)]
                      (gepa/optimize! ctx (optimize-options world sheet-id {})))
            optimization-id (:optimization-id started)
            starts #(root-starts ctx optimization-id)]
        (Thread/sleep 400)
        (let [beats (mapv (fn [_] (future (gepa-scan-beat! ctx))) (range 3))
              resume (future (gepa/resume! ctx optimization-id))]
          (run! deref beats)
          (deref resume))
        (is (= :completed (await-status ctx optimization-id #{:completed :failed} 60000)))
        (is (= (:root-starts reference) (starts))
            "scans racing each other and resume! dispatched the root once")
        (is (= (:signature reference) (run-signature ctx optimization-id)))
        (is (= (:target-calls reference) @(:target-calls world)))
        (is (= (:proposals reference) @(:proposals world)))
        (is (= (:metric-calls reference) (reduce + (vals @(:metric-calls world)))))
        (gepa-scan-beat! ctx)
        (Thread/sleep 500)
        (is (= (:counts (:signature reference)) (:counts (run-signature ctx optimization-id)))
            "a scan of a finished run records nothing")
        (is (= :already-terminal (:status (gepa/resume! ctx optimization-id)))))
      (finally (h/stop-async-context ctx)))))
