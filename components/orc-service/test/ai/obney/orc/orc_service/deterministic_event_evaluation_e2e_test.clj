(ns ai.obney.orc.orc-service.deterministic-event-evaluation-e2e-test
  "Deterministic end-to-end coverage for event replay and unified judges."
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ai.obney.grain.schema-util.interface :as schema-util]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))

(def ^:private excellent-tree
  [:sequence
   [:map-each {:from :items :as :item :into :results}
    [:llm {:reads [:item] :writes [:result]}]]
   [:final {:keys [:results]}]])

(def ^:private host-io-schema
  [:map
   [:generated-tree-raw {:optional true} [:= excellent-tree]]
   [:answer {:optional true} :string]])

(def ^:private host-trace-schema
  [:vector [:map [:node-id {:optional true} :uuid]]])

(def ^:private dimension-schema
  [:map
   [:name :string]
   [:weight {:optional true} :double]
   [:score :double]
   [:feedback :string]])

(defn produce-tree [_]
  {:generated-tree-raw excellent-tree})

(defn copy-value [{:keys [inputs]}]
  {:output (:input inputs)})

(defn score-low [_]
  {:score 0.2 :feedback "low deterministic score"
   :dimensions [{:name "low" :weight 1.0 :score 0.2 :feedback "fixture"}]})

(defn score-high [_]
  {:score 0.8 :feedback "high deterministic score"
   :dimensions [{:name "high" :weight 1.0 :score 0.8 :feedback "fixture"}]})

(defn score-from-host [{:keys [inputs]}]
  (let [host-outputs (:host-outputs inputs)]
    {:score (if (contains? host-outputs :generated-tree-raw) 0.9 0.1)
     :feedback (str "typed-host-keys=" (sort (keys host-outputs)))
     :dimensions [{:name "typed-host-io" :score 0.9 :feedback "received"}]}))

(defn score-throws [_]
  (throw (ex-info "deliberate deterministic judge failure" {})))

(defn- fq [function-name]
  (str "ai.obney.orc.orc-service.deterministic-event-evaluation-e2e-test/"
       function-name))

(defn- all-events [ctx]
  (h/read-all-events ctx))

(defn- events-of-type [ctx event-type]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx) :types #{event-type}})))

(defn- wait-events [ctx event-type tick-id expected]
  (let [matching #(filterv (fn [event] (= tick-id (:tick-id event)))
                           (events-of-type ctx event-type))]
    (is (h/settle-until! #(>= (count (matching)) expected)
                         :timeout-ms 15000)
        (str "did not observe " expected " " event-type " events"))
    (matching)))

(defn- enable-evaluation! [ctx enabled?]
  (let [result (cp/process-command
                (assoc ctx :command
                       {:command/name :ontology/set-living-description-enabled
                        :command/id (random-uuid)
                        :command/timestamp (time/now)
                        :enabled? enabled?}))]
    (is (not (h/is-anomaly? result)))
    (is (h/settle-until! #(= enabled? (evaluation/get-learning-judges-enabled? ctx))))))

(defn- node-id-named [ctx sheet-id node-name]
  (some #(when (= node-name (:name %)) (:id %))
        (sheet/get-nodes-for-sheet ctx sheet-id)))

(defn- structural-host! [ctx name judge-defs judge-names]
  (sheet/build-workflow!
   ctx
   (sheet/workflow name
     (sheet/blackboard {:generated-tree-raw [:= excellent-tree]})
     (sheet/judges judge-defs)
     (sheet/code "host" :fn (fq "produce-tree")
       :writes [:generated-tree-raw]
       :judges judge-names))))

(defn- eval-workflow! [ctx name function-name]
  (sheet/build-workflow!
   ctx
   (sheet/workflow name
     (sheet/blackboard {:host-inputs host-io-schema
                        :host-outputs host-io-schema
                        :host-instruction :string
                        :host-trace host-trace-schema
                        :score :double
                        :feedback :string
                        :dimensions [:vector dimension-schema]})
     (sheet/code "evaluate" :fn (fq function-name)
       :reads [:host-inputs :host-outputs :host-instruction :host-trace]
       :writes [:score :feedback :dimensions]))))

(deftest det-e2e-073-command-event-projection
  (testing "real build and execution mutations are schema-valid events and reconstruct public state"
    (h/with-async-test-context [ctx]
      (let [definition (sheet/workflow "det-e2e-073-command-event-projection"
                         (sheet/blackboard {:input :string :output :string})
                         (sheet/sequence "main"
                           (sheet/code "copy" :fn (fq "copy-value")
                             :reads [:input] :writes [:output])))
            sheet-id (sheet/build-workflow! ctx definition)
            result (sheet/execute ctx sheet-id {:input "event-sourced"})]
        (is (= :success (:status result)))
        (is (h/settle-until! #(h/trace-stored? ctx (:trace-id result))))
        (let [events (all-events ctx)
              mutation-events (filter #(or (= sheet-id (:sheet-id %))
                                           (= (:trace-id result) (:trace-id %))) events)
              unregistered (filter #(nil? (get @schema-util/registry* (:event/type %)))
                                   mutation-events)
              invalid (filter (fn [event]
                                (when-let [schema (get @schema-util/registry* (:event/type event))]
                                  (not (m/validate schema event))))
                              mutation-events)]
          (is (seq mutation-events))
          (is (empty? unregistered)
              (str "mutation events without registered schemas: "
                   (mapv :event/type unregistered)))
          (is (empty? invalid)
              (str "schema-invalid mutation events: " (mapv :event/type invalid)))
          (is (= sheet-id (:id (sheet/get-sheet ctx sheet-id))))
          (is (= 2 (count (sheet/get-nodes-for-sheet ctx sheet-id))))
          (is (= #{:input :output}
                 (set (keys (sheet/get-blackboard-by-key ctx sheet-id)))))
          (is (= :success
                 (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                         [:query/result :trace :status]))))))))

(deftest det-e2e-074-projection-replay
  (testing "clean reductions over the event stream reproduce all relevant public query state"
    (h/with-async-test-context [ctx]
      (let [definition (sheet/workflow "det-e2e-074-replay"
                         (sheet/blackboard {:input :string :output :string})
                         (sheet/sequence "main"
                           (sheet/code "copy" :fn (fq "copy-value")
                             :reads [:input] :writes [:output])))
            sheet-id (sheet/build-workflow! ctx definition)
            _ (h/run-and-apply! ctx (h/make-set-key-value-command sheet-id :input "projected"))
            result (sheet/execute ctx sheet-id {})]
        (is (h/settle-until! #(h/trace-stored? ctx (:trace-id result))))
        (is (h/settle-until!
             #(let [trace (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                                 [:query/result :trace])
                    nodes (:node-traces trace)
                    main (first (filter (fn [node] (= "main" (:node-name node))) nodes))
                    copy (first (filter (fn [node] (= "copy" (:node-name node))) nodes))]
                (and (= 2 (count nodes))
                     (= :success (:status main) (:status copy))
                     (true? (:ephemeral? main))
                     (some? (:trace-instance-id main))
                     (= (:trace-instance-id main) (:parent-trace-instance-id copy)))))
            "the routing summary and leaf parent link must be projected before replay")
        (let [events (all-events ctx)
              replayed-sheet (get (reduce service-logic/sheets* {} events) sheet-id)
              replayed-nodes (->> (vals (reduce service-logic/nodes* {} events))
                                  (filterv #(= sheet-id (:sheet-id %))))
              replayed-bb (->> (vals (reduce service-logic/blackboard* {} events))
                               (filter #(= sheet-id (:sheet-id %)))
                               (map (juxt :key identity))
                               (into {}))
              replayed-trace (get (reduce service-logic/traces* {} events) (:trace-id result))
              live-nodes (sheet/get-nodes-for-sheet ctx sheet-id)]
          (is (= (sheet/get-sheet ctx sheet-id) replayed-sheet))
          (is (= (into {} (map (juxt :id identity)) live-nodes)
                 (into {} (map (juxt :id identity)) replayed-nodes)))
          (is (= (sheet/get-blackboard-by-key ctx sheet-id) replayed-bb))
          (is (= (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                         [:query/result :trace])
                 replayed-trace))
          (is (= "projected" (get-in result [:outputs :output]))))))))


(deftest det-e2e-074-replay-waits-for-final-routing-evidence
  (testing "replay observes the refreshed trace when terminal publication precedes routing evidence"
    (let [release (promise)
          entered (promise)
          observations (atom {})
          original-command cp/process-command
          original-query h/run-query]
      (try
        (with-redefs [cp/process-command
                      (fn [{:keys [command event-store tenant-id] :as context}]
                        (if-not (= :sheet/emit-tick-completed (:command/name command))
                          (original-command context)
                          (let [{:keys [sheet-id tick-id iteration ephemeral-steps]} command
                                result (original-command (update context :command dissoc :ephemeral-steps))]
                            (deliver entered true)
                            (when (= ::timeout (deref release 30000 ::timeout))
                              (throw (ex-info "Replay test terminal gate timed out" {})))
                            (let [summary (service-logic/routing-summary-event
                                           sheet-id tick-id iteration ephemeral-steps)
                                  saved (es/append event-store {:tenant-id tenant-id :events [summary]})]
                              (swap! observations assoc :late-id (:event/id (first saved))))
                            result)))
                      h/run-query
                      (fn [context query]
                        (when (and (= :sheet/get-trace (:query/name query))
                                   (not (realized? release)))
                          (when (= ::timeout (deref entered 10000 ::timeout))
                            (throw (ex-info "Replay test terminal gate was not entered" {})))
                          (swap! observations assoc :initial
                                 (get-in (original-query context query) [:query/result :trace]))
                          (deliver release true)
                          (when-not
                           (h/settle-until!
                            #(= 2 (count (get-in (original-query context query)
                                                [:query/result :trace :node-traces]))))
                            (throw (ex-info "Replay test routing evidence did not settle" {}))))
                        (let [result (original-query context query)]
                          (when (= :sheet/get-trace (:query/name query))
                            (let [trace (get-in result [:query/result :trace])
                                  revisions (filter #(= :sheet/execution-trace-refreshed (:event/type %))
                                                    (h/read-tick-events context (:trace-id trace)))]
                              (swap! observations assoc :final trace
                                     :revisions (mapv :source-through revisions))))
                          result))]
          ((:test (meta #'det-e2e-074-projection-replay))))
        (finally (deliver release true)))
      (let [{:keys [initial final late-id revisions]} @observations]
        (is (uuid? late-id))
        (is (= [late-id] revisions))
        (is (not (contains? final :source-through)))
        (is (= 1 (count (:node-traces initial))))
        (is (= 2 (count (:node-traces final))))
        (is (< (:source-event-count initial) (:source-event-count final)))
        (is (= (:trace-id initial) (:trace-id final)))))))

(deftest det-e2e-075-attached-judge-assesses-with-evaluation-disabled
  (testing "an attached deterministic judge scores its node while Living Description evaluation is disabled"
    (h/with-async-test-context [ctx]
      (is (false? (evaluation/get-learning-judges-enabled? ctx)))
      (let [sheet-id (structural-host! ctx "det-e2e-075-disabled"
                                       {:structure {:type :heuristic-structural}}
                                       ["structure"])
            result (sheet/execute ctx sheet-id {})
            scores (wait-events ctx :judge/score-emitted (:trace-id result) 1)]
        (is (= :success (:status result)))
        (is (= 1 (count scores))
            "the attachment alone enables the judge")
        (is (= "structure" (:judge-name (first scores))))))))

(deftest det-e2e-076-deterministic-structural-judge
  (testing "known tree shape emits the exact heuristic score, dimensions, and projected result"
    (h/with-async-test-context [ctx]
      (enable-evaluation! ctx true)
      (let [sheet-id (structural-host! ctx "det-e2e-076-structure"
                                       {:structure {:type :heuristic-structural}}
                                       ["structure"])
            node-id (node-id-named ctx sheet-id "host")
            result (sheet/execute ctx sheet-id {})
            scores (wait-events ctx :judge/score-emitted (:trace-id result) 1)
            score (first scores)]
        (is (= 1 (count scores)))
        (is (= "structure" (:judge-name score)))
        (is (= 0.5 (:score score)))
        (is (= ["Structure" "Decomposition"] (mapv :name (:dimensions score))))
        (is (= [1.0 1.0] (mapv :score (:dimensions score))))
        (is (= [(select-keys score [:sheet-id :tick-id :node-id :judge-name
                                    :judge-config :score :feedback :dimensions :emitted-at])]
               (evaluation/get-judge-scores ctx sheet-id node-id (:trace-id result))))))))

(deftest det-e2e-077-multiple-deterministic-judges
  (testing "one throwing custom judge cannot suppress a successful structural judge"
    (h/with-async-test-context [ctx]
      (enable-evaluation! ctx true)
      (let [throwing-sheet (eval-workflow! ctx "det-e2e-077-throwing-eval" "score-throws")
            sheet-id (structural-host! ctx "det-e2e-077-isolation"
                                       {:structure {:type :heuristic-structural}
                                        :throwing {:type :custom :sheet-id throwing-sheet}}
                                       ["structure" "throwing"])
            result (sheet/execute ctx sheet-id {})
            scores (wait-events ctx :judge/score-emitted (:trace-id result) 1)]
        (Thread/sleep 250)
        (is (= :success (:status result)))
        (is (= 1 (count scores)))
        (is (= ["structure"] (mapv :judge-name scores)))
        (is (= 0.5 (:score (first scores))))))))

(deftest det-e2e-078-judge-score-idempotency
  (testing "duplicate delivery of a completion yields one score per identity tuple"
    (h/with-async-test-context [ctx]
      (enable-evaluation! ctx true)
      (let [sheet-id (structural-host! ctx "det-e2e-078-idempotency"
                                       {:structure {:type :heuristic-structural}}
                                       ["structure"])
            result (sheet/execute ctx sheet-id {})
            _ (wait-events ctx :judge/score-emitted (:trace-id result) 1)
            completion (some #(when (and (= :sheet/node-execution-completed (:event/type %))
                                         (= :leaf (:node-type %))) %)
                             (h/read-tick-events ctx (:trace-id result)))]
        (is (some? completion))
        (es/append (:event-store ctx)
                   {:tenant-id (:tenant-id ctx) :events [completion]})
        (Thread/sleep 500)
        (let [scores (filterv #(= (:trace-id result) (:tick-id %))
                              (events-of-type ctx :judge/score-emitted))]
          (is (= 1 (count scores)))
          (is (= 1 (count (set (map (juxt :sheet-id :node-id :tick-id :judge-name)
                                      scores))))))))))

(deftest det-e2e-079-custom-code-judge-and-recursion-guard
  (testing "typed host IO reaches a real code judge, and the judge's own run is durably marked as assessment work"
    (h/with-async-test-context [ctx]
      (enable-evaluation! ctx true)
      (let [eval-sheet (eval-workflow! ctx "det-e2e-079-eval" "score-from-host")
            host-sheet (structural-host! ctx "det-e2e-079-host"
                                         {:typed {:type :custom :sheet-id eval-sheet}}
                                         ["typed"])
            result (sheet/execute ctx host-sheet {})
            scores (wait-events ctx :judge/score-emitted (:trace-id result) 1)
            judge-ticks (into #{}
                              (comp (filter #(and (= :sheet/node-execution-completed (:event/type %))
                                                  (= eval-sheet (:sheet-id %))))
                                    (map :tick-id))
                              (all-events ctx))]
        (is (= 1 (count scores)))
        (is (= 0.9 (:score (first scores))))
        (is (re-find #"generated-tree-raw" (:feedback (first scores))))
        (is (= 1 (count judge-ticks)) "the evaluation sheet ran once, as the judge")
        (is (every? #(= {:assessment-id (:assessment-id (first scores))}
                        (sheet/assessment-origin ctx %))
                    judge-ticks)
            "the judge's run carries its assessment as the durable origin")
        (is (nil? (sheet/assessment-origin ctx (:trace-id result)))
            "the host's own run carries none")))))

(defn- composite-run! [ctx name judges]
  (let [low (eval-workflow! ctx (str name "-low") "score-low")
        high (eval-workflow! ctx (str name "-high") "score-high")
        configs (into {}
                      (map (fn [[judge-name weight eval-id]]
                             [(keyword judge-name)
                              (cond-> {:type :custom :sheet-id eval-id}
                                weight (assoc :weight weight))])
                           [["low" (:low judges) low]
                            ["high" (:high judges) high]]))
        sheet-id (structural-host! ctx name configs ["low" "high"])
        result (sheet/execute ctx sheet-id {})]
    {:sheet-id sheet-id :result result
     :scores (wait-events ctx :judge/score-emitted (:trace-id result) 2)
     :composites (wait-events ctx :judge/composite-score-computed (:trace-id result) 1)}))

(deftest det-e2e-080-composite-score
  (testing "explicit and default weights aggregate deterministically and duplicate completion is idempotent"
    (h/with-async-test-context [ctx]
      (enable-evaluation! ctx true)
      (let [weighted (composite-run! ctx "det-e2e-080-weighted" {:low 1 :high 3})
            defaulted (composite-run! ctx "det-e2e-080-default" {})
            weighted-event (first (:composites weighted))
            default-event (first (:composites defaulted))
            completion (some #(when (and (= :sheet/node-execution-completed (:event/type %))
                                         (= :leaf (:node-type %))) %)
                             (h/read-tick-events ctx (get-in weighted [:result :trace-id])))]
        (is (= [0.2 0.8] (sort (map :score (:scores weighted)))))
        (is (= 0.65 (:composite-score weighted-event)))
        (is (= [0.25 0.75]
               (sort (map :weight (:contributing-judges weighted-event)))))
        (is (= 0.5 (:composite-score default-event)))
        (is (= [0.5 0.5]
               (sort (map :weight (:contributing-judges default-event)))))
        (es/append (:event-store ctx)
                   {:tenant-id (:tenant-id ctx) :events [completion]})
        (Thread/sleep 500)
        (is (= 1 (count (filter #(= (get-in weighted [:result :trace-id]) (:tick-id %))
                                (events-of-type ctx :judge/composite-score-computed)))))
        (let [node-id (node-id-named ctx (:sheet-id weighted) "host")]
          (is (= 2 (count (evaluation/get-judge-scores
                           ctx (:sheet-id weighted) node-id
                           (get-in weighted [:result :trace-id]))))))))))
