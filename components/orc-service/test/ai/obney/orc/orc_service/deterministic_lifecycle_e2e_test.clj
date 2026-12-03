(ns ai.obney.orc.orc-service.deterministic-lifecycle-e2e-test
  "Deterministic end-to-end coverage for workflow lifecycle and versioning."
  (:require [clojure.test :refer [deftest is testing]]
            [malli.core :as m]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))

(defn lifecycle-v1 [{:keys [inputs]}]
  {:output (str (:input inputs) "-v1")})

(defn lifecycle-v2 [{:keys [inputs]}]
  {:output (str (:input inputs) "-v2")})

(defn lifecycle-copy [{:keys [inputs]}]
  {:output (:input inputs)})

(defn lifecycle-maybe-fail [{:keys [inputs]}]
  (if (= "fail" (:input inputs))
    (throw (ex-info "deliberate batch item failure" {:input (:input inputs)}))
    {:output (str (:input inputs) "-ok")}))

(def version-race-gate (atom nil))
(def version-race-starts (atom []))

(def restart-resume-state (atom nil))

(defn lifecycle-stop-after-effect [{:keys [inputs]}]
  (let [{:keys [leaf-processor effect-count]} @restart-resume-state]
    (swap! effect-count inc)
    (tp/stop leaf-processor)
    {:middle (str (:input inputs) "-effect")}))

(defn lifecycle-finish-after-resume [{:keys [inputs]}]
  (when-let [count-atom (:finish-count @restart-resume-state)]
    (swap! count-atom inc))
  {:output (str (:middle inputs) "-finished")})

(defn lifecycle-control-effect [{:keys [inputs]}]
  {:middle (str (:input inputs) "-effect")})

(defn- blocked-version-result [version inputs]
  (swap! version-race-starts conj version)
  (when-let [gate @version-race-gate]
    @gate)
  {:output (str (:input inputs) "-" version)})

(defn lifecycle-blocked-v1 [{:keys [inputs]}]
  (blocked-version-result "v1" inputs))

(defn lifecycle-blocked-v2 [{:keys [inputs]}]
  (blocked-version-result "v2" inputs))

(defn- fq [function-name]
  (str "ai.obney.orc.orc-service.deterministic-lifecycle-e2e-test/"
       function-name))

(defn- workflow [name function-name & {:keys [extra-key?]}]
  (sheet/workflow name
    (sheet/blackboard (cond-> {:input :string :output :string}
                        extra-key? (assoc :extra :string)))
    (sheet/sequence "main"
      (sheet/code "transform" :fn (fq function-name)
        :reads [:input] :writes [:output]))))

(defn- all-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- trace-for [ctx result]
  (let [trace-id (:trace-id result)]
    (is (uuid? trace-id) "execution must expose its durable trace identity")
    (is (h/settle-until!
         #(some? (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
                         [:query/result :trace])))
        "execution trace did not settle")
    (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
            [:query/result :trace])))

(defn- normalize-export [exported]
  (letfn [(normalize-node [node]
            (when node
              (-> node
                  (dissoc :id)
                  (update :children #(when % (mapv normalize-node %))))))]
    (-> exported
        (dissoc :exported-at :version)
        (update :sheet dissoc :id)
        (update :nodes normalize-node))))

(defn- diff-workflow-v1 [name]
  (sheet/workflow name
    (sheet/blackboard {:input :string
                       :output :string
                       :obsolete :string
                       :mutable :string})
    (sheet/sequence "main"
      (sheet/code "transform" :fn (fq "lifecycle-v1")
        :reads [:input] :writes [:output])
      (sheet/code "remove-me" :fn (fq "lifecycle-copy")
        :reads [:input] :writes [:obsolete]))))

(defn- diff-workflow-v2 [name]
  (sheet/workflow name
    (sheet/blackboard {:input :string
                       :output :string
                       :added :string
                       :mutable [:map [:value :string]]})
    (sheet/sequence "main"
      (sheet/code "transform" :fn (fq "lifecycle-v2")
        :reads [:input] :writes [:output]
        :retry {:max-attempts 2 :backoff-ms [1]})
      (sheet/code "add-me" :fn (fq "lifecycle-copy")
        :reads [:input] :writes [:added]))))

(deftest det-e2e-036-deterministic-workflow-identity
  (testing "an unchanged rebuild preserves identity, graph, and event count"
    (h/with-async-test-context [ctx]
      (let [definition (workflow "det-e2e-036-build-idempotency" "lifecycle-v1")
            first-id (sheet/build-workflow! ctx definition)
            first-events (count (all-events ctx))
            first-nodes (sheet/get-nodes-for-sheet ctx first-id)
            second-id (sheet/build-workflow! ctx definition)
            second-events (count (all-events ctx))
            second-nodes (sheet/get-nodes-for-sheet ctx second-id)
            result (sheet/execute ctx second-id {:input "x"})]
        (is (= first-id second-id))
        (is (uuid? first-id))
        (is (= first-events second-events) "unchanged rebuild emits no events")
        (is (= first-nodes second-nodes))
        (is (= 2 (count second-nodes)) "one sequence and one code leaf")
        (is (= "x-v1" (get-in result [:outputs :output])))))))

(deftest det-e2e-037-changed-same-name-definition
  (testing "a changed same-name definition preserves sheet identity but replaces behavior coherently"
    (h/with-async-test-context [ctx]
      (let [v1 (workflow "det-e2e-037-changed-definition" "lifecycle-v1")
            v2 (workflow "det-e2e-037-changed-definition" "lifecycle-v2" :extra-key? true)
            sheet-id (sheet/build-workflow! ctx v1)
            before (sheet/execute ctx sheet-id {:input "x"})
            event-count-before (count (all-events ctx))
            rebuilt-id (sheet/build-workflow! ctx v2)
            after (sheet/execute ctx rebuilt-id {:input "x"})
            bb (sheet/get-blackboard-by-key ctx rebuilt-id)]
        (is (= sheet-id rebuilt-id))
        (is (= "x-v1" (get-in before [:outputs :output])))
        (is (= "x-v2" (get-in after [:outputs :output])))
        (is (> (count (all-events ctx)) event-count-before))
        (is (= #{:input :output :extra} (set (keys bb))))
        (is (= 2 (count (sheet/get-nodes-for-sheet ctx rebuilt-id))))))))

(deftest det-e2e-038-atomic-build-failure
  (testing "a failed initial build must not leave a partially usable workflow"
    (h/with-async-test-context [ctx]
      (let [name "det-e2e-038-atomic-build-failure"
            invalid (sheet/workflow name
                      (sheet/blackboard {:input :string})
                      (sheet/sequence "main"
                        (sheet/code "invalid-write" :fn (fq "lifecycle-v1")
                          :reads [:input] :writes [:undeclared])))
            thrown (try
                     (sheet/build-workflow! ctx invalid)
                     nil
                     (catch Throwable t t))
            deterministic-id (service-logic/sheet-id-for-name name)
            stored-sheet (sheet/get-sheet ctx deterministic-id)
            nodes (sheet/get-nodes-for-sheet ctx deterministic-id)
            bb (sheet/get-blackboard-by-key ctx deterministic-id)
            execution (sheet/execute ctx deterministic-id {:input "x"})]
        (is (some? thrown) "invalid IO must fail loudly")
        (is (nil? stored-sheet) "failed build leaves no visible sheet")
        (is (empty? nodes) "failed build leaves no nodes")
        (is (empty? bb) "failed build leaves no blackboard projection")
        (is (= :failure (:status execution))
            "a partial build must not be executable as a successful workflow")))))

(deftest det-e2e-126-unconstrained-blackboard-schemas-are-rejected-atomically
  (testing "top-level and nested :any schemas fail with actionable feedback before authoring state changes"
    (h/with-async-test-context [ctx]
      (let [name "det-e2e-126-forbid-any-blackboard-schema"
            thrown (try
                     (sheet/build-workflow!
                      ctx
                      (sheet/workflow
                       name
                       (sheet/blackboard
                        {:top-level :any
                         :nested-map [:map [:value :any]]
                         :nested-vector [:vector [:map [:value [:maybe :any]]]]
                         :specific [:map [:value :string]]})))
                     nil
                     (catch Throwable t t))
            deterministic-id (service-logic/sheet-id-for-name name)]
        (is (some? thrown) "every occurrence of :any must make the definition invalid")
        (is (= #{:top-level :nested-map :nested-vector}
               (set (:blackboard-keys (ex-data thrown))))
            "feedback identifies every blackboard key containing :any")
        (is (re-find #"(?i):any.*forbidden" (.getMessage thrown)))
        (is (re-find #"(?i)most specific schema.*intent" (.getMessage thrown))
            "feedback nudges the consumer toward the narrowest intentional schema")
        (is (nil? (sheet/get-sheet ctx deterministic-id))
            "rejection occurs before workflow authoring state is created")
        (is (empty? (sheet/get-nodes-for-sheet ctx deterministic-id)))
        (is (empty? (sheet/get-blackboard-by-key ctx deterministic-id)))
        (let [created (h/run-command ctx (h/make-create-sheet-command :name "direct-any-rejection"))
              sheet-id (-> created :command-result/events first :sheet-id)
              rejected (h/run-command
                        ctx
                        (h/make-declare-key-command
                         sheet-id :direct [:map [:nested :any]]))]
          (is (h/is-anomaly? rejected) "direct command declarations cannot bypass the DSL")
          (is (re-find #"(?i)direct.*:any.*forbidden.*most specific schema.*intent"
                       (:cognitect.anomalies/message rejected)))
          (is (empty? (sheet/get-blackboard-by-key ctx sheet-id))
              "a rejected direct declaration emits no projected blackboard key"))))))

(deftest det-e2e-127-structurally-unconstrained-blackboard-schemas-are-rejected
  (testing "weak map and collection schemas fail recursively with precise feedback"
    (let [thrown (try
                   (sheet/blackboard
                    {:some-value :some
                     :bare-map :map
                     :empty-map [:map]
                     :bare-set :set
                     :bare-map-of :map-of
                     :empty-tuple [:tuple]
                     :vector-item [:vector :some]
                     :wrapped-any [:not [:? :any]]
                     :named-branch [:orn [:weak :some] [:strong :string]]
                     :nested-map [:map [:payload :map]]
                     :map-values [:map-of :keyword :some]})
                   nil
                   (catch Throwable t t))
          violations (:schema-violations (ex-data thrown))]
      (is (some? thrown))
      (is (= #{:some-value :bare-map :empty-map :bare-set :bare-map-of
               :empty-tuple :vector-item
               :wrapped-any :named-branch :nested-map :map-values}
             (set (:blackboard-keys (ex-data thrown)))))
      (is (= #{[:some-value []] [:bare-map []] [:empty-map []]
               [:bare-set [:items]]
               [:bare-map-of [:keys]] [:bare-map-of [:values]]
               [:empty-tuple [:items]]
               [:vector-item [:items]] [:nested-map [:payload]]
               [:wrapped-any []] [:named-branch [:weak]]
               [:map-values [:values]]}
             (set (map (juxt :key :path) violations))))
      (is (re-find #"(?i)unconstrained.*most specific schema.*intent"
                   (.getMessage thrown))))
    (is (= {:blackboard-schema
            {:record [:map [:name :string]]
             :records [:vector [:map [:name :string]]]
             :lookup [:map-of :keyword [:map [:name :string]]]}}
           (sheet/blackboard
            {:record [:map [:name :string]]
             :records [:vector [:map [:name :string]]]
             :lookup [:map-of :keyword [:map [:name :string]]]}))))
  (testing "only recognized incomplete declarations reach the handler for feedback"
    (let [body {:sheet-id (random-uuid) :key :items}
          incomplete [:map [:rows [:vector]]]]
      (doseq [command [:sheet/declare-key :sheet/update-key-schema]]
        (is (m/validate command (assoc body :schema incomplete)))
        (doseq [invalid [nil {:rows :string} [:unknown/shape]
                         [:schema {:registry 42} [:vector]]]]
          (is (not (m/validate command (assoc body :schema invalid))))))
      (doseq [event [:sheet/key-declared :sheet/key-schema-updated]]
        (is (m/validate event (assoc body :schema [:map [:rows [:vector :int]]])))
        (is (not (m/validate event (assoc body :schema incomplete)))))))
  (testing "direct declaration commands enforce the same recursive policy"
    (h/with-async-test-context [ctx]
      (let [created (h/run-command ctx (h/make-create-sheet-command :name "direct-weak-schema-rejection"))
            sheet-id (-> created :command-result/events first :sheet-id)
            _ (h/run-and-apply! ctx (h/make-declare-key-command sheet-id :existing :string))
            rejected (h/run-command
                      ctx
                      (h/make-declare-key-command
                       sheet-id :direct [:vector [:map [:payload :some]]]))
            rejected-update
            (h/run-command
             ctx
             (assoc (h/make-declare-key-command sheet-id :existing [:vector])
                    :command/name :sheet/update-key-schema))]
        (is (h/is-anomaly? rejected))
        (is (re-find #"(?i)direct.*unconstrained.*payload.*most specific schema.*intent"
                     (:cognitect.anomalies/message rejected)))
        (is (h/is-anomaly? rejected-update))
        (is (re-find #"(?i)existing.*items.*most specific schema.*intent"
                     (:cognitect.anomalies/message rejected-update)))
        (is (= :string (get-in (sheet/get-blackboard-by-key ctx sheet-id)
                               [:existing :schema])))))))

(deftest det-e2e-128-described-any-and-some-schemas-are-rejected-at-every-depth
  (testing "the vector form of :any and :some with properties is as unconstrained as the bare keyword"
    (let [thrown (try
                   (sheet/blackboard
                    {:described-any [:any {:description "d"}]
                     :map-values [:map-of :keyword [:any {:description "d"}]]
                     :described-some [:some {}]
                     :maybe-any [:maybe [:any {:description "d"}]]
                     :or-branch [:or :string [:any {:description "d"}]]
                     :registered [:schema {:registry {::v [:any {:description "d"}]}} [:ref ::v]]
                     :specific [:map-of :keyword :string]})
                   nil
                   (catch Throwable t t))
          violations (:schema-violations (ex-data thrown))]
      (is (some? thrown))
      (is (= #{:described-any :map-values :described-some :maybe-any :or-branch :registered}
             (set (:blackboard-keys (ex-data thrown)))))
      (is (= #{[:described-any []] [:map-values [:values]] [:described-some []]
               [:maybe-any []] [:or-branch [1]] [:registered [:registry ::v]]}
             (set (map (juxt :key :path) violations))))
      (is (every? #{:unconstrained-type} (map :reason violations)))))
  (testing "a recursive value schema built from concrete types is accepted"
    (let [value-schema [:schema {:registry {::value [:or :nil :string :int :double :boolean :keyword :uuid
                                                      [:vector [:ref ::value]]
                                                      [:map-of [:or :keyword :string] [:ref ::value]]]}}
                        [:map-of [:or :keyword :string] [:ref ::value]]]]
      (is (= {:blackboard-schema {:evidence value-schema}}
             (sheet/blackboard {:evidence value-schema}))))))

(deftest det-e2e-039-concurrent-identical-builds
  (testing "concurrent identical registrations converge on one coherent graph"
    (h/with-async-test-context [ctx]
      (let [definition (workflow "det-e2e-039-concurrent-build" "lifecycle-v1")
            gate (promise)
            builds (mapv (fn [_]
                           (future @gate (sheet/build-workflow! ctx definition)))
                         (range 8))]
        (deliver gate true)
        (let [ids (mapv #(deref % 10000 ::timeout) builds)
              sheet-id (first ids)
              nodes (sheet/get-nodes-for-sheet ctx sheet-id)
              bb (sheet/get-blackboard-by-key ctx sheet-id)
              result (sheet/execute ctx sheet-id {:input "x"})]
          (is (not-any? #{::timeout} ids))
          (is (= 1 (count (set ids))))
          (is (= 2 (count nodes)))
          (is (= 2 (count (set (map :id nodes)))))
          (is (= #{:input :output} (set (keys bb))))
          (is (= :success (:status result)))
          (is (= "x-v1" (get-in result [:outputs :output]))))))))

(deftest det-e2e-040-publish-and-execute-version-one
  (testing "a pinned published execution identifies version one in its result and durable trace"
    (h/with-async-test-context [ctx]
      (let [sheet-id (sheet/build-workflow!
                      ctx (workflow "det-e2e-040-publish-v1" "lifecycle-v1"))
            publish (h/run-and-apply!
                     ctx (h/make-publish-version-command sheet-id :description "v1"))
            result (sheet/execute ctx sheet-id {:input "x"} :use-version 1)
            trace (trace-for ctx result)]
        (is (not (h/is-anomaly? publish)))
        (is (= :sheet/version-published (h/get-event-type publish)))
        (is (= :success (:status result)))
        (is (= "x-v1" (get-in result [:outputs :output])))
        (is (= 1 (:executed-version result)))
        (is (= 1 (:version-number trace)))))))

(deftest det-e2e-041-published-version-isolated-from-draft
  (testing "changing the draft does not mutate the executable v1 snapshot"
    (h/with-async-test-context [ctx]
      (let [name "det-e2e-041-version-isolation"
            sheet-id (sheet/build-workflow! ctx (workflow name "lifecycle-v1"))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v1"))
            _ (sheet/build-workflow! ctx (workflow name "lifecycle-v2" :extra-key? true))
            draft (sheet/execute ctx sheet-id {:input "x"} :force-draft true)
            pinned (sheet/execute ctx sheet-id {:input "x"} :use-version 1)
            pinned-trace (trace-for ctx pinned)]
        (is (= "x-v2" (get-in draft [:outputs :output])))
        (is (nil? (:executed-version draft)))
        (is (= "x-v1" (get-in pinned [:outputs :output])))
        (is (= 1 (:executed-version pinned)))
        (is (= 1 (:version-number pinned-trace)))
        (is (true? (:draft-dirty? (sheet/get-sheet ctx sheet-id))))))))

(deftest det-e2e-042-publish-version-two
  (testing "published snapshots are monotonic and remain independently executable"
    (h/with-async-test-context [ctx]
      (let [name "det-e2e-042-publish-v2"
            sheet-id (sheet/build-workflow! ctx (workflow name "lifecycle-v1"))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v1"))
            _ (sheet/build-workflow! ctx (workflow name "lifecycle-v2" :extra-key? true))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v2"))
            versions (sheet/get-versions-for-sheet ctx sheet-id)
            v1 (sheet/execute ctx sheet-id {:input "x"} :use-version 1)
            v2 (sheet/execute ctx sheet-id {:input "x"} :use-version 2)]
        (is (= [1 2] (mapv :version-number versions)))
        (is (= 2 (:published-version (sheet/get-sheet ctx sheet-id))))
        (is (= [1 2] [(:executed-version v1) (:executed-version v2)]))
        (is (= ["x-v1" "x-v2"]
               [(get-in v1 [:outputs :output]) (get-in v2 [:outputs :output])]))
        (is (= [1 2] (mapv :version-number [(trace-for ctx v1) (trace-for ctx v2)])))))))

(deftest det-e2e-043-version-diff
  (testing "version diff reports node and blackboard additions, removals, and modifications"
    (h/with-async-test-context [ctx]
      (let [name "det-e2e-043-version-diff"
            sheet-id (sheet/build-workflow! ctx (diff-workflow-v1 name))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v1"))
            _ (sheet/build-workflow! ctx (diff-workflow-v2 name))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v2"))
            diff (:query/result
                  (h/run-query ctx (h/make-diff-versions-query sheet-id 1 2)))
            node-diff (:node-diff diff)
            bb-diff (:blackboard-diff diff)]
        (is (= [1 2] [(:from-version diff) (:to-version diff)]))
        (is (some #(= "add-me" (:name %)) (:added-nodes node-diff)))
        (is (some #(= "remove-me" (:name %)) (:removed-nodes node-diff)))
        (is (some #(and (= "transform" (:name %))
                        (some (fn [change]
                                (contains? #{:fn :retry} (:field change)))
                              (:changes %)))
                  (:modified-nodes node-diff)))
        (is (= #{:added} (set (:added bb-diff))))
        (is (= #{:obsolete} (set (:removed bb-diff))))
        (is (= [{:key :mutable :old-schema :string
                 :new-schema [:map [:value :string]]}]
               (:modified bb-diff)))))))

(deftest det-e2e-044-export-import-round-trip
  (testing "an exported workflow imports into clean infrastructure without semantic loss"
    (h/with-async-test-context [source-ctx]
      (let [source-id (sheet/build-workflow!
                       source-ctx (workflow "det-e2e-044-export-import" "lifecycle-v1"
                                            :extra-key? true))
            source-export (sheet/export-sheet source-ctx source-id)
            source-result (sheet/execute source-ctx source-id {:input "x"})]
        (h/with-async-test-context [target-ctx]
          (let [target-id (sheet/import-sheet target-ctx source-export)
                target-export (sheet/export-sheet target-ctx target-id)
                target-result (sheet/execute target-ctx target-id {:input "x"})]
            (is (uuid? target-id))
            (is (= (normalize-export source-export)
                   (normalize-export target-export)))
            (is (= (:outputs source-result) (:outputs target-result)))
            (is (= :success (:status target-result)))
            (is (= 2 (count (sheet/get-nodes-for-sheet target-ctx target-id))))))))))

(deftest det-e2e-045-dsl-round-trip
  (testing "DSL export regenerates the same semantics and deterministic placement"
    (h/with-async-test-context [ctx]
      (let [definition (workflow "det-e2e-045-dsl-roundtrip" "lifecycle-v1"
                                 :extra-key? true)
            first-id (sheet/build-workflow! ctx definition)
            first-export (sheet/export-sheet ctx first-id)
            dsl-code (sheet/export-to-dsl first-export)
            regenerated (binding [*ns* (find-ns 'ai.obney.orc.orc-service.interface)]
                          (eval (read-string dsl-code)))
            second-id (sheet/build-workflow! ctx regenerated)
            second-export (sheet/export-sheet ctx second-id)
            result (sheet/execute ctx second-id {:input "x"})]
        (is (= first-id second-id))
        (is (= (normalize-export first-export) (normalize-export second-export)))
        (is (= dsl-code (sheet/export-to-dsl second-export))
            "canonical DSL and node placement are deterministic")
        (is (= :success (:status result)))
        (is (= "x-v1" (get-in result [:outputs :output])))))))

(deftest det-e2e-046-batch-execution
  (testing "batch results remain input-aligned and one failed item cannot poison siblings"
    (h/with-async-test-context [ctx]
      (let [sheet-id (sheet/build-workflow!
                      ctx (workflow "det-e2e-046-batch" "lifecycle-maybe-fail"))
            command-result (h/run-command
                            ctx (h/make-batch-execute-command
                                 sheet-id [{:input "a"} {:input "fail"} {:input "c"}]))
            data (:command-result/data command-result)
            results (:results data)
            traces (mapv #(trace-for ctx %) results)]
        (is (= 3 (:total-executions data)))
        (is (= 2 (:successful-count data)))
        (is (= 1 (:failed-count data)))
        (is (= [:success :failure :success] (mapv :status results)))
        (is (= ["a-ok" nil "c-ok"] (mapv #(get-in % [:outputs :output]) results)))
        (is (= 3 (count (set (map :trace-id results)))))
        (is (= (mapv :trace-id results) (mapv :trace-id traces)))
        (is (= :sheet/batch-executed (h/get-event-type command-result)))))))

(deftest det-e2e-047-batch-pinned-version
  (testing "every item in a v1 batch remains pinned after v2 is published"
    (h/with-async-test-context [ctx]
      (let [name "det-e2e-047-batch-pinned"
            sheet-id (sheet/build-workflow! ctx (workflow name "lifecycle-v1"))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v1"))
            _ (sheet/build-workflow! ctx (workflow name "lifecycle-v2"))
            _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v2"))
            command-result (h/run-command
                            ctx (h/make-batch-execute-command
                                 sheet-id [{:input "a"} {:input "b"} {:input "c"}]
                                 :version-number 1))
            results (get-in command-result [:command-result/data :results])
            traces (mapv #(trace-for ctx %) results)
            event (first (:command-result/events command-result))]
        (is (= ["a-v1" "b-v1" "c-v1"]
               (mapv #(get-in % [:outputs :output]) results)))
        (is (= [1 1 1] (mapv :executed-version results)))
        (is (= [1 1 1] (mapv :version-number traces)))
        (is (= 3 (count (set (map :trace-id results)))))
        (is (= 1 (:version-number event)))
        (is (= 3 (:successful-count event)))
        (is (= 0 (:failed-count event)))))))


(defn- an-hour-later
  "The recovering worker's view an hour after the stopped owner's lease was
   last renewed: that lease has expired (ExecutionRecovery OwnedWorkIsNotAbandoned)."
  [ctx]
  (assoc ctx :orc/clock-fn #(.plusSeconds (java.time.Instant/now) 3600)))

(deftest det-e2e-108-restart-and-resume-in-flight-execution
  (testing "durable leaf frontier resumes without repeating a completed external effect"
    (h/with-async-test-context [ctx]
      (let [effect-count (atom 0)
            finish-count (atom 0)
            leaf-processor (get-in ctx [:processors :sheet/execute-leaf-node])
            definition (sheet/workflow "det-e2e-108-restart-resume"
                         (sheet/blackboard {:input :string
                                            :middle :string
                                            :output :string})
                         (sheet/sequence "main"
                           (sheet/code "external-effect" :fn (fq "lifecycle-stop-after-effect")
                             :reads [:input] :writes [:middle])
                           (sheet/code "unfinished-frontier" :fn (fq "lifecycle-finish-after-resume")
                             :reads [:middle] :writes [:output])))
            control-definition (sheet/workflow "det-e2e-108-uninterrupted-control"
                                 (sheet/blackboard {:input :string
                                                    :middle :string
                                                    :output :string})
                                 (sheet/sequence "main"
                                   (sheet/code "external-effect" :fn (fq "lifecycle-control-effect")
                                     :reads [:input] :writes [:middle])
                                   (sheet/code "unfinished-frontier" :fn (fq "lifecycle-finish-after-resume")
                                     :reads [:middle] :writes [:output])))
            sheet-id (sheet/build-workflow! ctx definition)
            control-id (sheet/build-workflow! ctx control-definition)]
        (reset! restart-resume-state {:leaf-processor leaf-processor
                                      :effect-count effect-count
                                      :finish-count finish-count})
        (let [execution-f (future (sheet/execute ctx sheet-id {:input "x"}
                                                 :timeout-ms 15000))
              nodes-by-name (into {} (map (juxt :name identity)
                                          (sheet/get-nodes-for-sheet ctx sheet-id)))
              first-id (get-in nodes-by-name ["external-effect" :id])
              second-id (get-in nodes-by-name ["unfinished-frontier" :id])]
          (is (h/settle-until!
               #(let [events (all-events ctx)]
                  (and (some (fn [event]
                               (and (= :sheet/node-execution-completed (:event/type event))
                                    (= first-id (:node-id event))))
                             events)
                       (some (fn [event]
                               (and (= :sheet/node-execution-started (:event/type event))
                                    (= second-id (:node-id event))))
                             events)))
               :timeout-ms 5000)
              "crash boundary must contain one completed and one unfinished leaf")
          (let [before (all-events ctx)
                first-completions (filter #(and (= :sheet/node-execution-completed (:event/type %))
                                                (= first-id (:node-id %)))
                                          before)
                second-completions (filter #(and (= :sheet/node-execution-completed (:event/type %))
                                                 (= second-id (:node-id %)))
                                           before)
                original-first-id (:event/id (first first-completions))
                {:keys [handler-fn topics]} (get @tp/processor-registry*
                                                 :sheet/execute-leaf-node)
                restarted (tp/start {:event-pubsub (:event-pubsub ctx)
                                     :topics topics
                                     :handler-fn handler-fn
                                     :context (dissoc ctx :processors)})]
            (try
              (is (= 1 @effect-count))
              (is (= 1 (count first-completions)))
              (is (empty? second-completions))
              (is (= 1 (count (filter :resumed? (sheet/resume-in-progress! (an-hour-later ctx))))))
              (is (empty? (sheet/resume-in-progress! (an-hour-later ctx)))
                  "a repeated recovery scan cannot enqueue the frontier twice")
              (let [result (deref execution-f 10000 ::timeout)
                    after (all-events ctx)
                    control (sheet/execute ctx control-id {:input "x"} :timeout-ms 10000)
                    terminal-events (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                                                  (= (:trace-id result) (:tick-id %)))
                                            after)]
                (is (not= ::timeout result))
                (is (= :success (:status result)))
                (is (= (:outputs control) (:outputs result)))
                (is (= {:input "x"
                        :middle "x-effect"
                        :output "x-effect-finished"}
                       (:outputs result)))
                (is (= 1 @effect-count) "completed external effect is never repeated")
                (is (= 2 @finish-count)
                    "recovered and uninterrupted-control leaves each execute once")
                (is (= original-first-id
                       (:event/id (first (filter #(and (= :sheet/node-execution-completed
                                                           (:event/type %))
                                                        (= first-id (:node-id %)))
                                                  after))))
                    "the durable completed execution retains its identity")
                (is (= 1 (count (filter #(and (= :sheet/node-execution-completed
                                                   (:event/type %))
                                                (= second-id (:node-id %)))
                                          after))))
                (is (= 1 (count terminal-events))))
              (finally
                (tp/stop restarted)
                (reset! restart-resume-state nil)))))))))

(deftest det-e2e-109-publish-while-executions-are-in-flight
  (testing "in-flight executions retain one coherent definition snapshot across publication"
    (h/with-async-test-context [ctx]
      (let [name "det-e2e-109-in-flight-publication"
            gate (promise)]
        (reset! version-race-gate gate)
        (reset! version-race-starts [])
        (let [sheet-id (sheet/build-workflow! ctx (workflow name "lifecycle-blocked-v1"))
              _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v1"))
              _ (sheet/build-workflow! ctx (workflow name "lifecycle-blocked-v2"))
              pinned-v1-f (future (sheet/execute ctx sheet-id {:input "pinned-v1"}
                                                  :use-version 1 :timeout-ms 15000))
              draft-f (future (sheet/execute ctx sheet-id {:input "draft-before-publish"}
                                              :force-draft true :timeout-ms 15000))]
          (try
            (is (h/settle-until! #(= 2 (count @version-race-starts)))
                "both pre-publication executions must reach their blocked leaves")
            (h/run-and-apply! ctx (h/make-publish-version-command sheet-id :description "v2"))
            (h/run-and-apply! ctx (h/make-set-execution-mode-command sheet-id :published))
            (let [pinned-v2-f (future (sheet/execute ctx sheet-id {:input "pinned-v2"}
                                                     :use-version 2 :timeout-ms 15000))
                  latest-f (future (sheet/execute ctx sheet-id {:input "latest"}
                                                  :timeout-ms 15000))]
              (is (h/settle-until! #(= 4 (count @version-race-starts)))
                  "both post-publication executions must reach their blocked leaves")
              (deliver gate true)
              (let [pinned-v1 (deref pinned-v1-f 15000 ::timeout)
                    draft (deref draft-f 15000 ::timeout)
                    pinned-v2 (deref pinned-v2-f 15000 ::timeout)
                    latest (deref latest-f 15000 ::timeout)
                    results [pinned-v1 draft pinned-v2 latest]
                    traces (mapv #(trace-for ctx %) results)
                    events (all-events ctx)
                    starts-by-tick (into {}
                                         (comp
                                          (filter #(= :sheet/tree-tick-started
                                                      (:event/type %)))
                                          (map (juxt :tick-id identity)))
                                         events)
                    snapshot-fns (mapv (fn [result]
                                         (->> (get-in starts-by-tick
                                                      [(:trace-id result)
                                                       :execution-snapshot
                                                       :nodes-by-id])
                                              vals
                                              (keep :fn)
                                              set))
                                       results)
                    replayed-traces (reduce service-logic/traces* {} events)]
                (is (not-any? #{::timeout} results))
                (is (= [:success :success :success :success] (mapv :status results)))
                (is (= ["pinned-v1-v1" "draft-before-publish-v2"
                        "pinned-v2-v2" "latest-v2"]
                       (mapv #(get-in % [:outputs :output]) results)))
                (is (= [1 nil 2 2] (mapv :executed-version results)))
                (is (= [1 nil 2 2] (mapv :version-number traces)))
                (is (= [#{(fq "lifecycle-blocked-v1")}
                        #{(fq "lifecycle-blocked-v2")}
                        #{(fq "lifecycle-blocked-v2")}
                        #{(fq "lifecycle-blocked-v2")}]
                       snapshot-fns)
                    "each durable execution snapshot contains one version's configuration only")
                (is (= ["v1" "v2" "v2" "v2"]
                       (sort @version-race-starts)))
                (is (= 4 (count (set (map :trace-id results)))))
                (is (= [1 nil 2 2]
                       (mapv #(get-in replayed-traces [(:trace-id %) :version-number])
                             results))
                    "event replay preserves all four version assignments")
                (doseq [[result expected-version] (map vector results [1 nil 2 2])]
                  (is (= [expected-version expected-version expected-version]
                         (repeatedly 3
                                     #(get-in (h/run-query
                                               ctx
                                               (h/make-get-trace-query (:trace-id result)))
                                              [:query/result :trace :version-number])))
                      "repeated queries cannot reclassify an older execution"))))
            (finally
              (deliver gate true)
              (reset! version-race-gate nil))))))))
