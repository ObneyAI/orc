(ns ai.obney.orc.ontology.consolidator-test
  "Tests for C-2a-3b: consolidator processor + LLM reflection.

   The consolidator subscribes to :living-description/consolidation-requested
   events. For each, it pulls the target's current description, recent
   events, accumulated metrics, and structural context, runs a single
   structured-output LLM reflection call, and emits the matching
   :*-description-updated event with the validated body.

   Tests fake the LLM call via `with-redefs` on llm/predict so no
   real network calls happen during dev iteration. The HITL live-verify
   uses a real LLM."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.commands :as commands]
            [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

;; =============================================================================
;; Test context helpers
;; =============================================================================

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/c2a3b-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        tenant-id (random-uuid)
        base-ctx {:event-store event-store
                  :cache cache
                  :tenant-id tenant-id
                  :event-pubsub ps
                  :llm-provider :openrouter
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        processors (reduce-kv
                     (fn [acc proc-name {:keys [handler-fn topics]}]
                       (assoc acc proc-name
                              (tp/start {:event-pubsub ps :topics topics
                                         :handler-fn handler-fn :context base-ctx})))
                     {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [es (:event-store ctx)] (es/stop es))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)]
     (try ~@body (finally (stop-context ~sym)))))

(defn- settle-until!
  "Wait for an asynchronous durable condition without assuming processor
   scheduling latency. Returns the predicate's truthy value or nil on timeout."
  [pred]
  (let [deadline (+ (System/currentTimeMillis) 15000)]
    (loop []
      (or (pred)
          (when (< (System/currentTimeMillis) deadline)
            (Thread/sleep 25)
            (recur))))))


(def fake-description-body
  "A minimal but well-formed description-body that the fake LLM returns.
   Used by tests that don't care about content, only orchestration."
  {:capabilities ["x"]
   :strengths [{:trait "stable structured output"
                :good-when "structured output desired"
                :recommended-pattern "[:llm {:output-schemas {...}}]"
                :confidence 1.0
                :evidence-count 1
                :first-observed-at "2026-05-26T00:00:00Z"
                :last-reinforced-at "2026-05-26T00:00:00Z"}]
   :weaknesses [{:trait "rate-limit risk under unbounded concurrency"
                 :avoid-when "high event rates AND no :max-concurrency cap"
                 :recommended-alternative "bound :max-concurrency to 3 on :map-each"
                 :confidence 1.0
                 :evidence-count 1
                 :first-observed-at "2026-05-26T00:00:00Z"
                 :last-reinforced-at "2026-05-26T00:00:00Z"}]
   :representative-uses ["per-chunk extraction"]
   :avoid-when ["work is deterministic — use :code"]
   :summary "Sample LLM-authored description body."
   :version 99
   :consolidated-from-event-count 99
   })

(defn- with-faked-llm
  "Run body with llm/predict stubbed to return a synthetic well-formed
   description body. The fake returns one :outputs entry PER U11 :writes
   key — matching the consolidator's six-key structured-output contract
   (capabilities / strengths / weaknesses / representative-uses /
   avoid-when / summary). The :version + :consolidated-from-event-count
   values in `response` are ignored — the consolidator computes them."
  [response f]
  (with-redefs [llm/predict (fn [_provider _module _inputs _options]
                                  {:outputs (select-keys response
                                                          [:capabilities
                                                           :strengths
                                                           :weaknesses
                                                           :representative-uses
                                                           :avoid-when
                                                           :summary])
                                   :usage {:total-tokens 100}
                                   :model "fake-model"})]
    (f)))

(defn- with-faked-claim-reflection
  "CC-5: the stub for the CLAIM path. `:tree-class` targets no longer ask the
   LLM for a body — they ask it for OPERATIONS over the target's claim set, so
   a tree-class test stubs this instead of `with-faked-llm`."
  [ops f]
  (with-redefs [llm/predict (fn [& _]
                                 {:outputs {:operations ops}
                                  :usage {:total-tokens 100}
                                  :model "fake-model"})]
    (f)))


(def ^:private fake-claim-operations
  "The operations the fake claim reflection proposes: one new capability."
  [{:operation :add :kind :capability :content "calls the model once with the prompt it is given"}])

(defn- complete-judged-node-event!
  "One run of a node of `node-type` with one substantive judge score against its occurrence:
   a window a consolidation's claims are grounded in. Returns the run's identifiers."
  ([ctx node-type] (complete-judged-node-event! ctx node-type (random-uuid) (random-uuid)))
  ([ctx node-type sheet-id node-id]
   (let [tick-id (random-uuid)]
     (cp/process-command
       (assoc ctx :command
              {:command/name :sheet/complete-node-execution
               :command/id (random-uuid)
               :command/timestamp (time/now)
               :sheet-id sheet-id :tick-id tick-id :node-id node-id
               :node-type node-type :status :success :writes {} :duration-ms 100}))
     (cp/process-command
       (assoc ctx :command
              {:command/name :evaluation/record-judge-score
               :command/id (random-uuid)
               :command/timestamp (time/now)
               :sheet-id sheet-id :node-id node-id :tick-id tick-id
               :judge-name "verified-work" :judge-config {} :score 0.8
               :feedback "The execution preserved the verified evidence and its supporting source."
               :dimensions []}))
     {:sheet-id sheet-id :tick-id tick-id :node-id node-id})))

(defn- request-on-demand! [ctx target-type target-id]
  (cp/process-command
    (assoc ctx :command
           {:command/name :living-description/request-consolidation
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :target-type target-type
            :target-id target-id
            :on-demand? true})))

(deftest consolidator-receives-consolidation-requested-event
  (testing "After an on-demand consolidation-requested, the consolidator records the claims the reflection proposes, and the description is assembled from them"
    (with-test-ctx [ctx]
      (complete-judged-node-event! ctx :llm)
      (Thread/sleep 200)
      (with-faked-claim-reflection fake-claim-operations
        (fn []
          (request-on-demand! ctx :node-type :llm)
          (let [body (loop [waited 0]
                       (or (ontology/get-description ctx :node-type :llm)
                           (when (< waited 10000)
                             (Thread/sleep 50)
                             (recur (+ waited 50)))))]
            (is (some? body)
                "Consolidator should have recorded a :living-description/claim-deltas-recorded decision")
            (is (str/includes? (:summary body) "calls the model once with the prompt it is given")
                "Description body is assembled from the reflection's claim")))))))


(deftest first-consolidation-emits-version-1
  (testing "With no prior description in the store, the first claim decision assembles :version 1"
    (with-test-ctx [ctx]
      (complete-judged-node-event! ctx :code)
      (Thread/sleep 200)
      (with-faked-claim-reflection fake-claim-operations
        (fn []
          (request-on-demand! ctx :node-type :code)
          (Thread/sleep 500)
          (let [body (ontology/get-description ctx :node-type :code)]
            (is (= 1 (:version body))
                "The version is derived: the first decision assembles :version 1")))))))

(deftest subsequent-consolidation-increments-version
  (testing "With a prior whole body at version 3, its conversion to claims is a decision (:version 4) and the consolidation another (:version 5)"
    (with-test-ctx [ctx]
      (legacy-history/append-whole-bodies!
        ctx [[:node-type :map-each (assoc fake-description-body
                                          :version 3
                                          :summary "Prior body at v3")]])
      (ontology/cut-over! ctx)
      (complete-judged-node-event! ctx :map-each)
      (Thread/sleep 200)
      (is (= 3 (:version (ontology/get-description ctx :node-type :map-each)))
          "Sanity: prior body is at v3")
      (with-faked-claim-reflection fake-claim-operations
        (fn []
          (request-on-demand! ctx :node-type :map-each)
          (Thread/sleep 1500)
          (let [body (ontology/get-description ctx :node-type :map-each)]
            (is (= 5 (:version body))
                "Prior 3, the conversion of the whole body 4, the consolidation 5: the version is derived")
            (is (str/includes? (:summary body) "calls the model once with the prompt it is given")
                "Body otherwise reflects the reflection's claim")
            (is (some #{"x"} (:capabilities body))
                "the converted body's knowledge is kept")))))))


(defn- complete-node-event! [ctx node-type]
  (cp/process-command
    (assoc ctx :command
           {:command/name :sheet/complete-node-execution
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :sheet-id (random-uuid)
            :tick-id (random-uuid)
            :node-id (random-uuid)
            :node-type node-type
            :status :success
            :writes {}
            :duration-ms 100})))

(deftest consolidated-from-event-count-matches-recent-events
  (testing "After 3 node-execution-completed events for the target, the assembled body has :consolidated-from-event-count 3"
    (with-test-ctx [ctx]
      (dotimes [_ 3] (complete-judged-node-event! ctx :sequence))
      (Thread/sleep 200)
      (with-faked-claim-reflection fake-claim-operations
        (fn []
          (request-on-demand! ctx :node-type :sequence)
          (Thread/sleep 2000)
          (let [body (ontology/get-description ctx :node-type :sequence)]
            (is (= 3 (:consolidated-from-event-count body))
                "The claim decision carries the count of the events its window was gathered from")))))))


(def malformed-description-body
  "LLM output that's missing required keys (:strengths). Used to verify
   that the U11 :output-schemas Malli validation catches it and the
   consolidator aborts cleanly."
  {:capabilities ["x"]
   :summary "Malformed body."})

(deftest malformed-llm-output-aborts-without-emitting
  (testing "When the LLM returns a malformed body, no :*-description-updated event is emitted"
    (with-test-ctx [ctx]
      (with-faked-llm malformed-description-body
        (fn []
          (cp/process-command
            (assoc ctx :command
                   {:command/name :living-description/request-consolidation
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :target-type :node-type
                    :target-id :parallel
                    :on-demand? true}))
          (Thread/sleep 1500)
          (is (nil? (ontology/get-description ctx :node-type :parallel))
              "Malformed LLM output should produce NO description event"))))))


(deftest fan-out-to-all-three-target-types
  (testing "Consolidator records the claims the reflection proposes for each target type, and each description is assembled from them"
    (with-test-ctx [ctx]
      (let [sheet-id (random-uuid)
            node-id (random-uuid)
            node-instance-target [sheet-id node-id]
            tree-fp "fp-consolidator-fan-out"
            source-sheet (random-uuid)
            source-tick (random-uuid)]
        (complete-judged-node-event! ctx :final)
        (complete-judged-node-event! ctx :code sheet-id node-id)
        (cp/process-command
          (assoc ctx :command
                 {:command/name :sheet/record-rlm-tree-execution-completion
                  :command/id (random-uuid) :command/timestamp (time/now)
                  :sheet-id (random-uuid) :tick-id (random-uuid)
                  :source-sheet-id source-sheet :source-tick-id source-tick
                  :trajectory [] :total-usage {:total-tokens 0} :tree-fingerprint tree-fp
                  :status :success :duration-ms 1
                  :generated-tree [:sequence] :generated-tree-source "[:sequence]"}))
        (cp/process-command
          (assoc ctx :command
                 {:command/name :evaluation/record-judge-score
                  :command/id (random-uuid) :command/timestamp (time/now)
                  :sheet-id source-sheet :node-id (random-uuid) :tick-id source-tick
                  :judge-name "verified-work" :judge-config {} :score 0.8
                  :feedback "The execution preserved the verified evidence and its supporting source."
                  :dimensions []}))
        (Thread/sleep 200)
        (with-redefs [ontology/classify-task (fn [& _] {:was-fresh-mint? true :confidence 0.0})
                      ontology/classify-behaviors (fn [& _] {:behaviors []})]
          (with-faked-claim-reflection fake-claim-operations
            (fn []
              (request-on-demand! ctx :node-type :final)
              (request-on-demand! ctx :node-instance node-instance-target)
              (request-on-demand! ctx :tree-fingerprint tree-fp)
              (Thread/sleep 2000)
              (is (some? (ontology/get-description ctx :node-type :final))
                  "node-type target produces a node-type description")
              (is (some? (ontology/get-description ctx :node-instance node-instance-target))
                  "node-instance target produces a node-instance description")
              (is (some? (ontology/get-description ctx :tree-fingerprint tree-fp))
                  "tree-fingerprint target produces a tree description"))))))))


(defn- complete-node-event-with-status! [ctx node-type status]
  (cp/process-command
    (assoc ctx :command
           {:command/name :sheet/complete-node-execution
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :sheet-id (random-uuid)
            :tick-id (random-uuid)
            :node-id (random-uuid)
            :node-type node-type
            :status status
            :writes {}
            :duration-ms 100})))

(defn- with-input-capturing-llm
  "Like with-faked-llm but ALSO captures the inputs passed to llm/predict
   into the supplied atom. The fake returns the well-formed description-body
   regardless."
  [captured-inputs response f]
  (with-redefs [llm/predict
                (fn [_provider _module inputs _options]
                  (swap! captured-inputs conj inputs)
                  {:outputs (select-keys response
                                          [:capabilities :strengths :weaknesses
                                           :representative-uses :avoid-when :summary])
                   :usage {:total-tokens 100}
                   :model "fake-model"})]
    (f)))


(deftest delta-is-computed-from-recent-vs-historical
  (testing "compute-delta returns recent-success-rate, historical-success-rate, and the delta when aggregate-metrics is non-nil"
    (let [aggregate {:success-count 80 :failure-count 20 :total-duration 0 :executions []}
          recent-events [{:status :success} {:status :success} {:status :failure}
                         {:status :failure} {:status :failure}]
          delta (#'logic/compute-delta
                  aggregate recent-events)]
      (is (some? delta) "compute-delta returns a map")
      (is (= 0.4 (:recent-success-rate delta))
          "recent-success-rate = 2 successes / 5 events")
      (is (= 0.8 (:historical-success-rate delta))
          "historical-success-rate = 80 / (80 + 20)")
      (is (< (Math/abs (- -0.4 (:delta delta))) 1e-9)
          "delta = recent - historical = 0.4 - 0.8 = -0.4 (recent is worse)"))))

(deftest delta-nil-when-no-aggregate
  (testing "compute-delta returns nil when aggregate-metrics is nil (first consolidation has no historical to compare against)"
    (is (nil? (#'logic/compute-delta
                nil
                [{:status :success}])))))

(deftest delta-passed-to-llm-when-aggregate-exists
  (testing "After source events, the consolidator passes recent-vs-historical-delta to the LLM"
    (with-test-ctx [ctx]
      (dotimes [_ 7] (complete-node-event-with-status! ctx :llm :success))
      (dotimes [_ 3] (complete-node-event-with-status! ctx :llm :failure))
      (Thread/sleep 300)
      (let [captured (atom [])]
        (with-input-capturing-llm captured fake-description-body
          (fn []
            (cp/process-command
              (assoc ctx :command
                     {:command/name :living-description/request-consolidation
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :target-type :node-type
                      :target-id :llm
                      :on-demand? true}))
            (Thread/sleep 1500)
            (let [inputs (first @captured)
                  delta (get inputs :recent-vs-historical-delta)
                  delta-text (if (string? delta) delta (pr-str delta))]
              (is (some? delta) ":recent-vs-historical-delta should be present in the LLM input")
              (is (or (str/includes? delta-text "delta")
                      (str/includes? delta-text "rate"))
                  (str "delta payload mentions delta/rate fields: "
                       (subs delta-text 0 (min 200 (count delta-text))))))))))))


(deftest reflection-prompt-forbids-status-shaped-entries
  (testing "Reflection prompt explicitly forbids status-shaped output with concrete examples"
    (doseq [kind [nil :workflow]
            :let [instr (@#'logic/claim-reflection-instruction-for kind)
                  lower (str/lower-case instr)]]
      (is (str/includes? lower "investigate")
          "Prompt mentions 'investigate' as a forbidden status-word example")
      (is (str/includes? lower "observed")
          "Prompt mentions 'observed' as a forbidden status-word example")
      (is (or (str/includes? lower "never produce")
              (str/includes? lower "must not")
              (str/includes? lower "do not"))
          "Prompt uses imperative language forbidding status-shapes")
      (is (or (str/includes? lower "actionable")
              (str/includes? lower "principle-shape"))
          "Prompt explains that every entry must carry actionable principle-shaped content"))))


(deftest budget-cap-blocks-consolidation-after-limit
  (testing "After setting node-type budget to 2, three sequential consolidations record claims for only 2 targets; the 3rd is blocked"
    (with-test-ctx [ctx]
      (cp/process-command
        (assoc ctx :command
               {:command/name :living-description/set-consolidation-budget
                :command/id (random-uuid)
                :command/timestamp (time/now)
                :target-type :node-type
                :budget 2}))
      (Thread/sleep 200)
      (dotimes [i 3] (complete-judged-node-event! ctx (keyword (str "budget-test-" i))))
      (with-faked-claim-reflection fake-claim-operations
        (fn []
          (dotimes [i 3]
            (request-on-demand! ctx :node-type (keyword (str "budget-test-" i)))
            (Thread/sleep 1500))
          (let [t0 (ontology/get-description ctx :node-type :budget-test-0)
                t1 (ontology/get-description ctx :node-type :budget-test-1)
                t2 (ontology/get-description ctx :node-type :budget-test-2)
                emitted-count (count (filter some? [t0 t1 t2]))]
            (is (= 2 emitted-count)
                (str "Only 2 consolidations should record claims "
                     "(targets " (if t0 "0✓" "0✗") " " (if t1 "1✓" "1✗") " " (if t2 "2✓" "2✗") ")."
                     " The 3rd is blocked by the budget cap."))))))))

(deftest reflection-prompt-includes-anti-recency-framing
  (testing "The claim reflection instruction explicitly frames aggregate as stable baseline and recent as leading indicator"
    (doseq [kind [nil :node-type :workflow]
            :let [instr (str/lower-case (@#'logic/claim-reflection-instruction-for kind))]]
      (is (or (str/includes? instr "stable baseline")
              (str/includes? instr "leading indicator"))
          "Prompt must include explicit anti-recency framing — phrase 'stable baseline' or 'leading indicator'")
      (is (str/includes? instr "aggregate")
          "Prompt mentions :aggregate-metrics input")
      (is (or (str/includes? instr "recent-vs-historical")
              (str/includes? instr "delta"))
          "Prompt mentions the :recent-vs-historical-delta input"))))

(deftest aggregate-metrics-passed-to-llm-when-source-events-exist
  (testing "After source events for the target, the consolidator passes non-nil :aggregate-metrics to the LLM. The workflow's serialize-for-llm step JSON-encodes the map before it reaches llm — we verify the encoded payload contains the expected success/failure counts."
    (with-test-ctx [ctx]
      (dotimes [_ 4] (complete-node-event-with-status! ctx :llm :success))
      (dotimes [_ 2] (complete-node-event-with-status! ctx :llm :failure))
      (Thread/sleep 300)
      (let [captured (atom [])]
        (with-input-capturing-llm captured fake-description-body
          (fn []
            (cp/process-command
              (assoc ctx :command
                     {:command/name :living-description/request-consolidation
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :target-type :node-type
                      :target-id :llm
                      :on-demand? true}))
            (Thread/sleep 1500)
            (is (= 1 (count @captured))
                "Exactly one LLM call expected (on-demand consolidation)")
            (let [inputs (first @captured)
                  agg (get inputs :aggregate-metrics)
                  agg-text (if (string? agg) agg (pr-str agg))]
              (is (string? agg-text)
                  ":aggregate-metrics should be present in the LLM input (string after serialize-for-llm)")
              (is (or (str/includes? agg-text "\"success-count\":4")
                      (str/includes? agg-text ":success-count 4"))
                  (str ":aggregate-metrics payload should contain success-count 4 — got: "
                       (subs agg-text 0 (min 200 (count agg-text)))))
              (is (or (str/includes? agg-text "\"failure-count\":2")
                      (str/includes? agg-text ":failure-count 2"))
                  (str ":aggregate-metrics payload should contain failure-count 2 — got: "
                       (subs agg-text 0 (min 200 (count agg-text))))))))))))


(defn- assign-task-class-evidence! [ctx assigned-tree-id]
  (cp/process-command
    (assoc ctx :command
           {:command/name :classification/assign-task-class
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :source-sheet-id (random-uuid)
            :source-tick-id (random-uuid)
            :source-node-id (random-uuid)
            :assigned-tree-id assigned-tree-id
            :confidence 0.95
            :top-candidates []
            :reasoning "test"
            :was-fresh-mint? false})))

(defn- grounded-task-class-evidence!
  "CC-4/CC-5 + RR-19: one classified, verdict-qualified occurrence that a
   judge ACTUALLY JUDGED.

   `assign-task-class-evidence!` above records an occurrence nobody evaluated.
   That is fine for the input-gathering tests, but a claim derived from such an
   occurrence is excluded by the evidence guard — correctly: an undeclared,
   unjudged occurrence must not ground a durable claim. Any tree-class test
   that expects a CLAIM to land has to observe the world the way production
   does."
  [ctx assigned-tree-id]
  (let [sheet-id (random-uuid)
        tick-id (random-uuid)
        node-id (random-uuid)]
    (cp/process-command
      (assoc ctx :command
             {:command/name :classification/assign-task-class
              :command/id (random-uuid)
              :command/timestamp (time/now)
              :source-sheet-id sheet-id
              :source-tick-id tick-id
              :source-node-id node-id
              :assigned-tree-id assigned-tree-id
              :confidence 0.95
              :top-candidates []
              :reasoning "test"
              :was-fresh-mint? false}))
    (cp/process-command
      (assoc ctx :command
             {:command/name :evaluation/record-judge-score
              :command/id (random-uuid)
              :command/timestamp (time/now)
              :sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id
              :judge-name "coding-outcome" :judge-config {} :score 0.8
              :feedback (str "The turn applied the edit to src/util.clj and the "
                             "verification command exited 0, so the assessment is "
                             "grounded in the observed diff and command output.")
              :dimensions []}))
    (es/append
     (:event-store ctx)
     {:tenant-id (:tenant-id ctx)
      :events [(es/->event
                {:type :ontology/tree-class-occurrence-recorded
                 :tags #{[:tick tick-id]
                         [:description-target assigned-tree-id]}
                 :body {:source-sheet-id sheet-id
                        :source-tick-id tick-id
                        :source-node-id node-id
                        :source-completion-event-id (random-uuid)
                        :assigned-tree-id assigned-tree-id
                        :verdict :success
                        :recorded-at (str (time/now))}})]})
    [sheet-id tick-id]))

(deftest consolidator-handles-tree-class-consolidation-request
  (testing "After on-demand :tree-class consolidation-requested, the operations land as claims and get-description returns the ASSEMBLED body"
    (with-test-ctx [ctx]
      (with-faked-claim-reflection
        [{:operation :add :kind :weakness :content "claims success on an empty diff"}]
        (fn []
          (let [tree-class-id (random-uuid)]
            (grounded-task-class-evidence! ctx tree-class-id)
            (cp/process-command
              (assoc ctx :command
                     {:command/name :living-description/request-consolidation
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :target-type :tree-class
                      :target-id tree-class-id
                      :on-demand? true}))
            (is (settle-until!
                 #(let [claims (ontology/get-claims ctx :tree-class tree-class-id)
                        description (ontology/get-description
                                     ctx :tree-class tree-class-id)]
                    (and (= 1 (count claims)) description)))
                "the asynchronous consolidation reached its durable claim and assembled body")
            (let [cs (ontology/get-claims ctx :tree-class tree-class-id)
                  body (ontology/get-description ctx :tree-class tree-class-id)]
              (is (= 1 (count cs))
                  "the consolidation's operation became a claim")
              (is (some? body)
                  "and the target has an assembled body")
              (is (= ["claims success on an empty diff"]
                     (map :trait (:weaknesses body)))
                  "assembled from the claim, in the claim's own words")
              (is (empty? (into [] (es/read (:event-store ctx)
                                            {:types #{:living-description/tree-description-updated}
                                             :tenant-id (:tenant-id ctx)})))
                  "and NO whole-body description event was written — one writer
                   per :current slot is the point of the claim path")
              (is (pos? (:consolidated-from-event-count body))
                  ":consolidated-from-event-count reflects the evidence window, > 0"))))))))


(def updated-fake-body
  "A second fake body the LLM returns on the consolidator's second cycle —
   distinct content from fake-description-body so we can assert the
   prepend body actually changed."
  {:capabilities ["post-consolidation capability"]
   :strengths [{:trait "post-consolidation strength"
                :good-when "after observed evidence has been processed"
                :recommended-pattern "[:llm {:output-schemas {...}}]"
                :confidence 1.0
                :evidence-count 5
                :first-observed-at "2026-06-02T00:00:00Z"
                :last-reinforced-at "2026-06-02T00:00:00Z"}]
   :weaknesses [{:trait "post-consolidation weakness — observed under load"
                 :avoid-when "high concurrency with no rate-limit handling"
                 :recommended-alternative "bound :max-concurrency to 3"
                 :confidence 1.0
                 :evidence-count 5
                 :first-observed-at "2026-06-02T00:00:00Z"
                 :last-reinforced-at "2026-06-02T00:00:00Z"}]
   :representative-uses ["the task this consolidation observed"]
   :avoid-when ["work is deterministic"]
   :summary "Post-consolidation summary — refined from observation."
   :version 99
   :consolidated-from-event-count 99})

(deftest two-run-living-description-loop-updates-tree-class-body
  (testing "C-Loop-1 ceiling check: after the consolidator processes N verdict-qualified occurrences for a tree-class, get-description :tree-class returns the consolidator-written body, distinct from the original seed body"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            seed-body {:capabilities ["seed-bootstrap capability"]
                       :strengths [{:trait "seed-bootstrap strength"
                                    :good-when "bootstrap context"
                                    :recommended-pattern "[:llm {:output-schemas {...}}]"
                                    :confidence 1.0
                                    :evidence-count 1
                                    :first-observed-at "2026-05-26T00:00:00Z"
                                    :last-reinforced-at "2026-05-26T00:00:00Z"}]
                       :weaknesses [{:trait "seed-bootstrap weakness"
                                     :avoid-when "bootstrap edge"
                                     :recommended-alternative "bootstrap alternative"
                                     :confidence 1.0
                                     :evidence-count 1
                                     :first-observed-at "2026-05-26T00:00:00Z"
                                     :last-reinforced-at "2026-05-26T00:00:00Z"}]
                       :representative-uses ["bootstrap representative use"]
                       :avoid-when ["bootstrap avoid"]
                       :summary "Seed bootstrap summary — present before any R-Inject run."
                       :version 1
                       :consolidated-from-event-count 0}]
        (legacy-history/append-whole-bodies! ctx [[:tree-class tree-class-id seed-body]])
        (ontology/cut-over! ctx)
        (Thread/sleep 100)
        (let [run-1-body (ontology/get-description ctx :tree-class tree-class-id)]
          (is (= "Seed bootstrap summary — present before any R-Inject run."
                 (:summary run-1-body))
              "Run-1 prepend body is the bootstrap seed")
          (is (= 0 (:consolidated-from-event-count run-1-body))
              "Run-1 bootstrap body has no consolidator-observed evidence yet")
          (cp/process-command
            (assoc ctx :command
                   {:command/name :living-description/set-consolidation-threshold
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :target-type :tree-class
                    :threshold 3}))
          (cp/process-command
            (assoc ctx :command
                   {:command/name :evaluation/set-learning-judges-enabled
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :enabled? true}))
          (Thread/sleep 100)
          (with-faked-claim-reflection
            [{:operation :add :kind :weakness
              :content "post-consolidation weakness — observed under load"}]
            (fn []
              (dotimes [_ 3]
                (grounded-task-class-evidence! ctx tree-class-id))
              (Thread/sleep 2500)))
          (let [run-2-body (ontology/get-description ctx :tree-class tree-class-id)
                weakness-traits (set (map :trait (:weaknesses run-2-body)))]
            (is (not= run-1-body run-2-body)
                "Run-2 body differs from Run-1 body — the Living Description loop produced an update")
            (is (contains? weakness-traits "post-consolidation weakness — observed under load")
                "Run-2 body carries the insight this consolidation learned")
            (is (contains? weakness-traits "seed-bootstrap weakness")
                "AND the seed's accumulated knowledge survived the switch to the
                 claim path — a first delta that wiped the prior body would be
                 exactly the context collapse ADR 0021 exists to prevent")
            (is (pos? (:consolidated-from-event-count run-2-body))
                "Run-2 body's :consolidated-from-event-count reflects observed events (> 0)")
            (is (> (:version run-2-body) 1)
                "and the version keeps counting up from the seed rather than restarting")))))))


(defn- turn-tick-for-sheet
  "Deterministic per-sheet turn tick so the paired assign-task-class /
   complete-tree helpers correlate on the SAME occurrence without changing
   call-site signatures. HP-2: production classifications and bookends share
   the turn tick via :source-tick-id — an uncorrelated (random-uuid) per
   helper call would never join."
  [sheet-id]
  (java.util.UUID/nameUUIDFromBytes (.getBytes (str "turn-tick:" sheet-id))))

(defn- assign-task-class-to-sheet! [ctx sheet-id tree-class-id]
  (cp/process-command
    (assoc ctx :command
           {:command/name :classification/assign-task-class
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :source-sheet-id sheet-id
            :source-tick-id (turn-tick-for-sheet sheet-id)
            :source-node-id (random-uuid)
            :assigned-tree-id tree-class-id
            :confidence 0.95
            :top-candidates []
            :reasoning "test"
            :was-fresh-mint? false})))

(defn- ground-sheet-turn!
  "CC-4/CC-5: attach a substantive judge score to the `[sheet-id turn-tick]`
   occurrence, so a claim derived from this observation can be grounded."
  [ctx sheet-id]
  (cp/process-command
    (assoc ctx :command
           {:command/name :evaluation/record-judge-score
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :sheet-id sheet-id :node-id (random-uuid)
            :tick-id (turn-tick-for-sheet sheet-id)
            :judge-name "coding-outcome" :judge-config {} :score 0.8
            :feedback (str "The turn applied the edit to src/util.clj and the "
                           "verification command exited 0, so the assessment is "
                           "grounded in the observed diff and command output.")
            :dimensions []})))

(defn- complete-tree-for-sheet! [ctx sheet-id fp status]
  (cp/process-command
    (assoc ctx :command
           {:command/name :sheet/record-rlm-tree-execution-completion
            :command/id (random-uuid)
            :command/timestamp (time/now)
            :sheet-id (random-uuid)
            :tick-id (random-uuid)
            :source-sheet-id sheet-id
            :source-tick-id (turn-tick-for-sheet sheet-id)
            :trajectory []
            :total-usage {:total-tokens 1000}
            :tree-fingerprint fp
            :status status
            :duration-ms 5000})))

(deftest consolidator-input-joins-task-classified-with-execution-events
  (testing "C-Loop-1 RED#8: for :tree-class targets, the LLM input's recent-events carry both classification + execution-outcome per observation"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            sheet-1 (random-uuid)
            sheet-2 (random-uuid)
            sheet-3 (random-uuid)
            captured (atom [])]
        (assign-task-class-to-sheet! ctx sheet-1 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-1 "fp-A" :success)
        (assign-task-class-to-sheet! ctx sheet-2 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-2 "fp-A" :success)
        (assign-task-class-to-sheet! ctx sheet-3 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-3 "fp-B" :failure)
        (Thread/sleep 200)
        (with-input-capturing-llm captured fake-description-body
          (fn []
            (cp/process-command
              (assoc ctx :command
                     {:command/name :living-description/request-consolidation
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :target-type :tree-class
                      :target-id tree-class-id
                      :on-demand? true}))
            (Thread/sleep 1500)))
        (let [inputs (first @captured)
              recent (get inputs :recent-events)
              recent-text (if (string? recent) recent (pr-str recent))]
          (is (some? recent)
              "LLM input carries :recent-events for the consolidation")
          (is (str/includes? recent-text "fp-A")
              ":recent-events should carry execution data (tree-fingerprint fp-A) joined from rlm-tree-execution-completed")
          (is (str/includes? recent-text "fp-B")
              ":recent-events should carry the second tree-fingerprint fp-B")
          (is (or (str/includes? recent-text ":success")
                  (str/includes? recent-text "\"success\""))
              ":recent-events should carry execution :status :success")
          (is (or (str/includes? recent-text ":failure")
                  (str/includes? recent-text "\"failure\""))
              ":recent-events should carry execution :status :failure"))))))


(deftest consolidator-aggregate-metrics-carry-cross-observation-baseline-for-tree-class
  (testing "C-Loop-1 RED#9: aggregate-metrics for :tree-class summarizes total assignments, success/failure across observations, and distinct tree-shapes"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            sheet-1 (random-uuid)
            sheet-2 (random-uuid)
            sheet-3 (random-uuid)
            sheet-4 (random-uuid)
            captured (atom [])]
        (assign-task-class-to-sheet! ctx sheet-1 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-1 "fp-bounded-concurrency" :success)
        (assign-task-class-to-sheet! ctx sheet-2 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-2 "fp-bounded-concurrency" :success)
        (assign-task-class-to-sheet! ctx sheet-3 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-3 "fp-unbounded-concurrency" :failure)
        (assign-task-class-to-sheet! ctx sheet-4 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-4 "fp-unbounded-concurrency" :failure)
        (Thread/sleep 200)
        (with-input-capturing-llm captured fake-description-body
          (fn []
            (cp/process-command
              (assoc ctx :command
                     {:command/name :living-description/request-consolidation
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :target-type :tree-class
                      :target-id tree-class-id
                      :on-demand? true}))
            (Thread/sleep 1500)))
        (let [inputs (first @captured)
              agg (get inputs :aggregate-metrics)
              agg-text (if (string? agg) agg (pr-str agg))]
          (is (some? agg)
              ":aggregate-metrics should be present in the LLM input for :tree-class consolidation")
          (is (or (str/includes? agg-text "\"total-assignments\":4")
                  (str/includes? agg-text ":total-assignments 4"))
              (str ":total-assignments should equal the count of task-classified events for this tree-class (4). Got: "
                   (subs agg-text 0 (min 400 (count agg-text)))))
          (is (or (str/includes? agg-text "\"success-count\":2")
                  (str/includes? agg-text ":success-count 2"))
              (str ":success-count should equal the count of :success executions (2). Got: "
                   (subs agg-text 0 (min 400 (count agg-text)))))
          (is (or (str/includes? agg-text "\"failure-count\":2")
                  (str/includes? agg-text ":failure-count 2"))
              (str ":failure-count should equal the count of :failure executions (2). Got: "
                   (subs agg-text 0 (min 400 (count agg-text)))))
          (is (or (str/includes? agg-text "\"distinct-tree-shapes\":2")
                  (str/includes? agg-text ":distinct-tree-shapes 2"))
              (str ":distinct-tree-shapes should equal the count of unique fingerprints (2). Got: "
                   (subs agg-text 0 (min 400 (count agg-text))))))))))


(defn- with-input-capturing-claim-reflection
  "Like with-input-capturing-llm, for the CLAIM path: captures the inputs
   llm/predict was handed and returns a fixed operation list."
  [captured-inputs ops f]
  (with-redefs [llm/predict
                (fn [_provider _module inputs _options]
                  (swap! captured-inputs conj inputs)
                  {:outputs {:operations ops}
                   :usage {:total-tokens 100}
                   :model "fake-model"})]
    (f)))

(deftest multi-cycle-consolidation-builds-on-prior-body
  (testing "C-Loop-1 RED#10: consecutive consolidations accumulate, and each cycle's LLM input carries the claims the prior cycle produced"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            captured (atom [])]
        (let [s1 (random-uuid) s2 (random-uuid)]
          (assign-task-class-to-sheet! ctx s1 tree-class-id)
          (complete-tree-for-sheet! ctx s1 "fp-A" :success)
          (ground-sheet-turn! ctx s1)
          (assign-task-class-to-sheet! ctx s2 tree-class-id)
          (complete-tree-for-sheet! ctx s2 "fp-A" :success)
          (ground-sheet-turn! ctx s2)
          (Thread/sleep 100)
          (with-input-capturing-claim-reflection
            captured
            [{:operation :add :kind :strength :content "cycle-1-strength"}]
            (fn []
              (cp/process-command
                (assoc ctx :command
                       {:command/name :living-description/request-consolidation
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :target-type :tree-class
                        :target-id tree-class-id
                        :on-demand? true}))
              (Thread/sleep 1500))))
        (let [body-after-1 (ontology/get-description ctx :tree-class tree-class-id)]
          (is (= 1 (:version body-after-1))
              "Cycle 1 sets version to 1 (no prior consolidation)")
          (is (= ["cycle-1-strength"] (map :trait (:strengths body-after-1)))
              "Body-after-1 is assembled from cycle-1's claim"))

        (let [s3 (random-uuid) s4 (random-uuid)]
          (assign-task-class-to-sheet! ctx s3 tree-class-id)
          (complete-tree-for-sheet! ctx s3 "fp-B" :failure)
          (ground-sheet-turn! ctx s3)
          (assign-task-class-to-sheet! ctx s4 tree-class-id)
          (complete-tree-for-sheet! ctx s4 "fp-B" :failure)
          (ground-sheet-turn! ctx s4)
          (Thread/sleep 100)
          (with-input-capturing-claim-reflection
            captured
            [{:operation :add :kind :weakness :content "cycle-2-weakness"}]
            (fn []
              (cp/process-command
                (assoc ctx :command
                       {:command/name :living-description/request-consolidation
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :target-type :tree-class
                        :target-id tree-class-id
                        :on-demand? true}))
              (Thread/sleep 1500))))
        (let [body-after-2 (ontology/get-description ctx :tree-class tree-class-id)]
          (is (= 2 (:version body-after-2))
              "Cycle 2 increments version to 2 — built on cycle-1's state")
          (is (= ["cycle-1-strength"] (map :trait (:strengths body-after-2)))
              "cycle 1's knowledge is STILL THERE after cycle 2 — a second
               consolidation cannot erase the first, which is the property the
               retired whole-body validator was trying and failing to defend")
          (is (= ["cycle-2-weakness"] (map :trait (:weaknesses body-after-2)))
              "and cycle 2's own insight accumulated alongside it"))

        (is (= 2 (count @captured))
            "Two LLM calls happened (one per consolidation cycle)")
        (let [cycle-2-inputs (second @captured)
              claim-set (get cycle-2-inputs :claim-set)
              claim-set-text (if (string? claim-set) claim-set (pr-str claim-set))]
          (is (some? claim-set)
              "Cycle 2's LLM input has :claim-set (the loop is closed)")
          (is (str/includes? claim-set-text "cycle-1-strength")
              "Cycle 2's pool CONTAINS the claim cycle 1 produced — successive
               consolidations operate on prior outputs rather than replacing them"))))))


(defn- emit-judge-score!
  "Synthetic helper: directly append a :judge/score-emitted event for the
   given sheet/tick. We bypass the per-event evaluator runtime here —
   the consolidator just needs the events present in the store."
  [ctx sheet-id tick-id node-id judge-name score feedback]
  (es/append (:event-store ctx)
             {:tenant-id (:tenant-id ctx)
              :events [(es/->event
                         {:type :judge/score-emitted
                          :tags #{[:sheet sheet-id] [:tick tick-id] [:node node-id]}
                          :body {:sheet-id sheet-id
                                 :tick-id tick-id
                                 :node-id node-id
                                 :judge-name judge-name
                                 :judge-config {:type :grounding}
                                 :score score
                                 :feedback feedback
                                 :dimensions []
                                 :emitted-at (str (java.time.Instant/now))}})]}))

(deftest consolidator-input-includes-joined-judge-scores
  (testing "Gap-3: consolidator's LLM input :recent-events carries judge-scores joined by sheet/tick"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            sheet-1 (random-uuid)
            node-1 (random-uuid)
            captured (atom [])]
        (assign-task-class-to-sheet! ctx sheet-1 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-1 "fp-A" :success)
        (Thread/sleep 100)
        (let [task-classifieds (into [] (es/read (:event-store ctx)
                                                  {:types #{:classification/task-classified}
                                                   :tenant-id (:tenant-id ctx)}))
              tick-1 (-> task-classifieds first :source-tick-id)]
          (emit-judge-score! ctx sheet-1 tick-1 node-1 "grounding" 0.85 "Well-grounded")
          (emit-judge-score! ctx sheet-1 tick-1 node-1 "reasoning" 0.70 "Clear reasoning")
          (Thread/sleep 200)
          (with-input-capturing-llm captured fake-description-body
            (fn []
              (cp/process-command
                (assoc ctx :command
                       {:command/name :living-description/request-consolidation
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :target-type :tree-class
                        :target-id tree-class-id
                        :on-demand? true}))
              (Thread/sleep 1500)))
          (let [inputs (first @captured)
                recent (get inputs :recent-events)
                recent-text (if (string? recent) recent (pr-str recent))]
            (is (some? recent)
                "LLM input carries :recent-events")
            (is (or (str/includes? recent-text "grounding")
                    (str/includes? recent-text "\"grounding\""))
                (str "Recent events should include the grounding judge's score. Got: "
                     (subs recent-text 0 (min 400 (count recent-text)))))
            (is (or (str/includes? recent-text "Well-grounded")
                    (str/includes? recent-text "\"Well-grounded\""))
                "Judge feedback strings flow through verbatim")))))))


(deftest consolidator-aggregate-metrics-carry-judge-averages-for-tree-class
  (testing "Gap-3 RED#2: aggregate-metrics for :tree-class includes :judge-averages keyed by judge-name with the cross-observation mean score"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            sheet-1 (random-uuid)
            sheet-2 (random-uuid)
            sheet-3 (random-uuid)
            node-1 (random-uuid)
            node-2 (random-uuid)
            node-3 (random-uuid)
            captured (atom [])]
        (assign-task-class-to-sheet! ctx sheet-1 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-1 "fp-A" :success)
        (assign-task-class-to-sheet! ctx sheet-2 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-2 "fp-A" :success)
        (assign-task-class-to-sheet! ctx sheet-3 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-3 "fp-B" :failure)
        (Thread/sleep 100)
        (let [task-classifieds (into [] (es/read (:event-store ctx)
                                                  {:types #{:classification/task-classified}
                                                   :tenant-id (:tenant-id ctx)}))
              tick-for-sheet (into {}
                                   (map (fn [tc]
                                          [(:source-sheet-id tc) (:source-tick-id tc)])
                                        task-classifieds))]
          (emit-judge-score! ctx sheet-1 (tick-for-sheet sheet-1) node-1 "grounding" 0.9 "ok")
          (emit-judge-score! ctx sheet-1 (tick-for-sheet sheet-1) node-1 "reasoning" 0.8 "ok")
          (emit-judge-score! ctx sheet-2 (tick-for-sheet sheet-2) node-2 "grounding" 0.7 "ok")
          (emit-judge-score! ctx sheet-2 (tick-for-sheet sheet-2) node-2 "reasoning" 0.6 "ok")
          (emit-judge-score! ctx sheet-3 (tick-for-sheet sheet-3) node-3 "grounding" 0.5 "ok")
          (Thread/sleep 200)
          (with-input-capturing-llm captured fake-description-body
            (fn []
              (cp/process-command
                (assoc ctx :command
                       {:command/name :living-description/request-consolidation
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :target-type :tree-class
                        :target-id tree-class-id
                        :on-demand? true}))
              (Thread/sleep 1500)))
          (let [inputs (first @captured)
                agg (get inputs :aggregate-metrics)
                agg-text (if (string? agg) agg (pr-str agg))]
            (is (some? agg)
                ":aggregate-metrics should be present in the LLM input")
            (is (or (str/includes? agg-text "judge-averages")
                    (str/includes? agg-text "\"judge-averages\""))
                (str ":aggregate-metrics should include :judge-averages. Got: "
                     (subs agg-text 0 (min 400 (count agg-text)))))
            (is (or (str/includes? agg-text "0.7")
                    (str/includes? agg-text "\"grounding\":0.7"))
                (str ":judge-averages should report grounding's mean ≈ 0.7. Got: "
                     (subs agg-text 0 (min 400 (count agg-text)))))
            (is (or (str/includes? agg-text "reasoning")
                    (str/includes? agg-text "\"reasoning\""))
                ":judge-averages should also report a per-judge entry for 'reasoning'")))))))


(deftest consolidator-reflection-instruction-explains-judge-scores
  (testing "Gap-3 RED#3: the claim reflection instruction text describes :judge-scores per-event and :judge-averages in aggregate, with explicit guidance to weight judge feedback alongside execution evidence"
    (doseq [kind [nil :workflow]
            :let [instruction (@#'logic/claim-reflection-instruction-for kind)]]
      (is (string? instruction)
          "the claim reflection instruction is the string driving the LLM")
      (is (str/includes? instruction "judge-scores")
          "Instruction must mention :judge-scores so the LLM treats per-event judge entries as input")
      (is (str/includes? instruction "judge-averages")
          "Instruction must mention :judge-averages so the LLM compares per-window judge signal to its historical baseline"))))


(deftest consolidator-degrades-gracefully-when-no-judges-fired
  (testing "Gap-3 RED#4: when no :judge/score-emitted events exist for the tree-class, the LLM input omits judge fields rather than fabricating empty ones, and the consolidator still emits a description update"
    (with-test-ctx [ctx]
      (let [tree-class-id (random-uuid)
            sheet-1 (random-uuid)
            sheet-2 (random-uuid)
            captured (atom [])
            updates-before (count (into [] (es/read (:event-store ctx)
                                                     {:types #{:living-description/tree-description-updated}
                                                      :tenant-id (:tenant-id ctx)})))]
        (assign-task-class-to-sheet! ctx sheet-1 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-1 "fp-A" :success)
        (assign-task-class-to-sheet! ctx sheet-2 tree-class-id)
        (complete-tree-for-sheet! ctx sheet-2 "fp-A" :success)
        (Thread/sleep 200)
        (with-input-capturing-claim-reflection
          captured
          [{:operation :add :kind :strength :content "an insight with no judge behind it"}]
          (fn []
            (cp/process-command
              (assoc ctx :command
                     {:command/name :living-description/request-consolidation
                      :command/id (random-uuid)
                      :command/timestamp (time/now)
                      :target-type :tree-class
                      :target-id tree-class-id
                      :on-demand? true}))
            (Thread/sleep 1500)))
        (let [inputs (first @captured)
              recent (get inputs :recent-events)
              agg (get inputs :aggregate-metrics)
              recent-text (if (string? recent) recent (pr-str recent))
              agg-text (if (string? agg) agg (pr-str agg))]
          (is (some? recent)
              "LLM input still carries :recent-events with the classification observations")
          (is (not (str/includes? recent-text "judge-scores"))
              (str ":recent-events must NOT contain a :judge-scores key when no judges fired. "
                   "Otherwise the LLM might infer 'judges ran but produced nothing'. Got: "
                   (subs recent-text 0 (min 400 (count recent-text)))))
          (is (some? agg)
              ":aggregate-metrics is still computed")
          (is (not (str/includes? agg-text "judge-averages"))
              (str ":aggregate-metrics must NOT contain :judge-averages when no judges fired. Got: "
                   (subs agg-text 0 (min 400 (count agg-text))))))
        (Thread/sleep 500)
        (is (empty? (into [] (es/read (:event-store ctx)
                                      {:types #{:living-description/tree-description-updated}
                                       :tenant-id (:tenant-id ctx)})))
            "no whole-body event: the claim path never writes one")
        (is (= updates-before
               (count (into [] (es/read (:event-store ctx)
                                        {:types #{:living-description/tree-description-updated}
                                         :tenant-id (:tenant-id ctx)}))))
            "and the count did not move")
        (is (empty? (ontology/get-claims ctx :tree-class tree-class-id))
            "nothing was claimed on evidence no judge ever saw")
        (let [excluded (ontology/get-excluded-evidence ctx :tree-class tree-class-id)]
          (is (seq excluded)
              "but the refusal is RECORDED rather than silent — the loop
               degrades to a measurable no-op, not to a shrug")
          (is (= #{:no-judge-evidence} (set (map :reason excluded)))
              "and it names the ADR-0023 reason: not judged is not judged badly"))))))

(deftest one-class-consolidation-shares-occurrences-with-its-baseline
  (with-test-ctx [ctx]
    (let [target (random-uuid)
          ids (vec (repeatedly 3 random-uuid))
          ticks (set (map turn-tick-for-sheet ids))
          captured (atom [])
          read! es/read
          joins (atom [])
          observe (fn [store args]
                    (let [qs (if (vector? args) args [args])]
                      (when (and (empty? @captured)
                                 (some #(and (= (:tenant-id ctx) (:tenant-id %))
                                             (some (fn [[k v]]
                                                     (case k
                                                       :description-target (= v target)
                                                       :source-tick (ticks v)
                                                       :tick (ticks v)
                                                       false))
                                                   (:tags %))) qs))
                        (swap! joins conj qs)))
                    (read! store args))
          batches (fn [type]
                    (filterv (fn [batch] (some #(contains? (:types %) type) batch)) @joins))]
      (doseq [id ids]
        (is (seq (:command-result/events (assign-task-class-to-sheet! ctx id target))))
        (is (seq (:command-result/events (complete-tree-for-sheet! ctx id "first" :success))))
        (is (seq (:command-result/events (ground-sheet-turn! ctx id)))))
      (is (seq (:command-result/events (complete-tree-for-sheet! ctx (first ids) "another" :failure))))
      (with-redefs [es/read observe]
        (with-input-capturing-llm captured fake-description-body
          (fn []
            (is (seq (:command-result/events
                      (cp/process-command (assoc ctx :command
                                            {:command/name :living-description/request-consolidation
                                             :command/id (random-uuid) :command/timestamp (time/now)
                                             :target-type :tree-class :target-id target :on-demand? true})))))
            (is (settle-until! #(seq @captured))))))
      (let [payload (first @captured)
            baseline (str (:aggregate-metrics payload))]
        (is (str/includes? baseline "total-assignments"))
        (is (re-find #"success-count[^0-9]*3" baseline))
        (is (re-find #"failure-count[^0-9]*1" baseline))
        (is (re-find #"distinct-tree-shapes[^0-9]*2" baseline))
        (is (str/includes? baseline "coding-outcome"))
        (is (str/includes? (str (:recent-events payload)) "another")))
      (is (= 1 (count (batches :classification/task-classified))))
      (is (= [3] (mapv count (batches :sheet/rlm-tree-execution-completed))))
      (is (= [3] (mapv count (batches :rlm/researcher-iteration-recorded))))
      (is (= [3] (mapv count (batches :judge/score-emitted)))))))
