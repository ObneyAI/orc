(ns ai.obney.orc.orc-service.engine-read-efficiency-test
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]))

(defn increment-value [{:keys [inputs]}]
  {:counter (str (inc (parse-long (:counter inputs))))})

(defn- run-steps [n]
  (let [reads (atom [])
        read! es/read]
    (with-redefs [es/read (fn [store q]
                            (when (and (some #(= :tick (first %)) (:tags q))
                                       (not (:after q)) (not (:limit q))
                                       (or (not (:types q))
                                           (= #{:sheet/execution-value-written :sheet/execution-value-referenced}
                                              (:types q))))
                              (swap! reads conj (if (:types q) :values :whole)))
                            (read! store q))]
      (h/with-async-test-context [ctx]
        (let [id (sheet/build-workflow! ctx
                   (sheet/workflow "counter"
                     (sheet/blackboard {:counter :string})
                     (apply sheet/sequence "steps"
                            (for [i (range n)]
                              (sheet/code (str "step-" i)
                                :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                                :reads [:counter] :writes [:counter])))))
              result (sheet/execute ctx id {:counter "0"} :timeout-ms 10000)]
          (is (= :success (:status result)))
          (is (= (str n) (get-in result [:outputs :counter])))
          (is (h/settle-until!
               #(= (inc n) (count (get-in (h/run-query ctx (h/make-get-trace-query (:trace-id result)))
                                          [:query/result :trace :node-traces]))))))))
    (frequencies @reads)))

(deftest sequence-completion-bounds-whole-tick-reads
  (let [reads (run-steps 16)]
    (is (<= (get reads :whole 0) 8))
    (is (<= (get reads :values 0) 10))))

(deftest repeated-draft-execution-advances-past-unchanged-node-history
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Repeat draft"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "original"
                    :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          run! (fn []
                 (let [r (sheet/execute ctx sid {:counter "3"} :force-draft true :timeout-ms 10000)]
                   (is (= [:success "4"] [(:status r) (get-in r [:outputs :counter])]))
                   (:trace-id r)))
          recorded #(sheet/get-tick-execution-context ctx %)
          initial (run!)
          node-id (:root-node-id (recorded initial))
          node-name #(get-in (recorded %) [:nodes-by-id node-id :name])
          boundary (es/head (:event-store ctx) (:tenant-id ctx))
          _ (run!)
          reads (atom [])
          read! es/read]
      (is (= "original" (node-name initial)))
      (is (= :sheet/sheet-renamed
             (-> (h/run-command ctx (h/make-rename-sheet-command sid "Renamed draft"))
                 :command-result/events first :event/type)))
      (rmp/l1-clear!)
      (with-redefs [es/read (fn [store q]
                              (when (and (= #{[:sheet sid]} (:tags q))
                                         (contains? (:types q) :sheet/node-created)
                                         (not (contains? (:types q) :sheet/key-declared)))
                                (swap! reads conj (select-keys q [:tenant-id :after])))
                              (read! store q))]
        (run!))
      (is (seq @reads))
      (doseq [{:keys [tenant-id after]} @reads]
        (is (= (:tenant-id ctx) tenant-id))
        (is (and after (not (neg? (compare after boundary))))
            (str "Already checked through " boundary ", requested after " after)))
      (let [edited (h/run-command ctx (h/make-set-node-name-command sid node-id "renamed"))]
        (is (= [:sheet/node-name-set] (mapv :event/type (:command-result/events edited)))))
      (is (= "renamed" (node-name (run!))))
      (is (= "original" (node-name initial))))))

(deftest a-published-execution-reads-only-the-unchecked-version-tail
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Repeat published"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "first"
                    :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          node-id (:id (first (sheet/get-nodes-for-sheet ctx sid)))
          publish! #(-> (h/run-command ctx (h/make-publish-version-command sid))
                        :command-result/events first :version-number)
          execute-version (fn [version]
                            (let [result (sheet/execute ctx sid {:counter "8"} :use-version version)
                                  tick (sheet/get-tick-execution-context ctx (:trace-id result))]
                              [(:status result) (get-in result [:outputs :counter])
                               (:version-number tick)
                               (get-in tick [:nodes-by-id (:root-node-id tick) :name])]))
          reads (atom [])
          read! es/read]
      (is (= 1 (publish!)))
      (is (= [:success "9" 1 "first"] (execute-version 1)))
      (let [through (es/head (:event-store ctx) (:tenant-id ctx))]
        (is (= [:success "9" 1 "first"] (execute-version 1)))
        (rmp/l1-clear!)
        (with-redefs [es/read (fn [store q]
                                (when (and (= #{[:sheet sid]} (:tags q))
                                           (contains? (:types q) :sheet/version-published)
                                           (not (contains? (:types q) :sheet/sheet-created)))
                                  (swap! reads conj (select-keys q [:tenant-id :types :after])))
                                (read! store q))]
          (is (= [:success "9" 1 "first"] (execute-version 1))))
        (is (seq @reads))
        (doseq [{:keys [after tenant-id types]} @reads]
          (is (= (:tenant-id ctx) tenant-id))
          (is (= #{:sheet/version-published} types))
          (is (and after (not (neg? (compare after through)))))))
      (is (= :sheet/node-name-set
             (-> (h/run-command ctx (h/make-set-node-name-command sid node-id "second"))
                 :command-result/events first :event/type)))
      (is (= 2 (publish!)))
      (is (= [:success "9" 2 "second"] (execute-version 2)))
      (is (= [:success "9" 1 "first"] (execute-version 1))))))

(deftest draft-execution-checks-only-new-blackboard-edits
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Draft seeds"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "increment"
                    :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          set-draft! (fn [value]
                       (is (= :sheet/key-value-set
                              (-> (h/run-command ctx (h/make-set-key-value-command sid :counter value))
                                  :command-result/events first :event/type))))
          run (fn [inputs]
                (let [r (sheet/execute ctx sid inputs :force-draft true)]
                  (is (= :success (:status r)))
                  (get-in r [:outputs :counter])))
          reads (atom [])
          read! es/read]
      (dotimes [i 12] (set-draft! (str i)))
      (is (= "12" (run {})))
      (let [through (es/head (:event-store ctx) (:tenant-id ctx))]
        (is (= "12" (run {})))
        (rmp/l1-clear!)
        (with-redefs [es/read (fn [store q]
                                (when (and (= #{[:sheet sid]} (:tags q))
                                           (contains? (:types q) :sheet/key-value-set))
                                  (swap! reads conj (select-keys q [:tenant-id :after])))
                                (read! store q))]
          (is (= "12" (run {}))))
        (is (seq @reads))
        (doseq [{:keys [tenant-id after]} @reads]
          (is (= (:tenant-id ctx) tenant-id))
          (is (and after (not (neg? (compare after through)))))))
      (set-draft! "19")
      (is (= "20" (run {})))
      (is (= "31" (run {:counter "30"})))
      (is (= "20" (run {})))
      (is (= "19" (get-in (sheet/get-blackboard-by-key ctx sid) [:counter :value]))))))

(deftest judge-eligibility-reads-only-the-settled-candidate-set
  (h/with-async-test-context [ctx {:count-cache? true}]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Eligibility"
                  (sheet/blackboard {:counter :string})
                  (apply sheet/sequence "steps"
                         (for [i (range 64)]
                           (sheet/code (str "step-" i)
                             :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                             :reads [:counter] :writes [:counter])))))
          node (first (filter #(= "step-0" (:name %)) (sheet/get-nodes-for-sheet ctx sid)))
          id (:id node)
          eligible #(sheet/judge-candidates ctx sid)
          attach! #(h/run-command ctx (h/make-set-node-judges-command sid id %))]
      (is (uuid? id))
      (is (nil? (eligible)))
      (h/l2-reset-stats! ctx)
      (is (every? nil? (repeatedly 32 eligible)))
      (is (< (:get-bytes (h/l2-stats ctx)) (* 32 4096))
          "An empty candidate set needs only progress and result data per check")
      (is (seq (:command-result/events
                (h/run-command ctx (h/make-declare-judge-command sid "quality" {:type :grounding})))))
      (is (seq (:command-result/events (attach! ["quality"]))))
      (is (= {id {:type (:type node) :judges ["quality"]}} (eligible)))
      (is (seq (:command-result/events (attach! []))))
      (is (= {} (eligible)))
      (is (= [] (:judges (sheet/get-node-definition ctx sid id)))))))

(deftest resolve-writes-uses-one-write-stream
  (h/with-async-test-context [ctx]
    (let [id (sheet/build-workflow! ctx
               (sheet/workflow "single-write"
                 (sheet/blackboard {:counter :string})
                 (sheet/code "inc" :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                   :reads [:counter] :writes [:counter])))
          result (sheet/execute ctx id {:counter "2"})
          tick (:trace-id result)
          completion (first (filter #(= :sheet/node-execution-completed (:event/type %))
                                    (h/read-tick-events ctx tick)))
          reader (Thread/currentThread)
          read! es/read
          reads (atom [])]
      (is (= :success (:status result)))
      (is (some? completion))
      (with-redefs [es/read (fn [store q]
                              (when (= reader (Thread/currentThread))
                                (swap! reads conj q))
                              (read! store q))]
        (is (= {:counter "3"}
               (sheet/value-log-resolve-writes ctx (:tenant-id ctx) tick completion))))
      (is (= [#{:sheet/execution-value-written :sheet/execution-value-referenced}]
             (mapv :types @reads))))))

(deftest routing-does-not-load-the-workflow-for-every-completion
  (let [requests (atom 0)
        project rmp/project]
    (with-redefs [rmp/project
                  (fn [ctx model & args]
                    (when (= :sheet/tick-blackboards model)
                      (swap! requests inc))
                    (apply project ctx model args))]
      (run-steps 16))
    (is (<= 1 @requests (+ (* 2 16) 10)))))

(deftest completed-executions-release-their-working-state
  (h/with-async-test-context [ctx]
    (let [id (sheet/build-workflow! ctx
               (sheet/workflow "release-completed-runs"
                 (sheet/blackboard {:counter :string})
                 (sheet/sequence "steps"
                   (sheet/code "inc" :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                     :reads [:counter] :writes [:counter]))))
          trace #(get-in (h/run-query ctx (h/make-get-trace-query %)) [:query/result :trace])
          run! (fn [n]
                 (let [result (sheet/execute ctx id {:counter (str n)} :timeout-ms 10000)
                       tick (:trace-id result)]
                   (is (= :success (:status result)))
                   (is (= (str (inc n)) (get-in result [:outputs :counter])))
                   (is (h/settle-until! #(= 2 (count (:node-traces (trace tick))))))
                   tick))
          first-tick (run! 0)
          original (trace first-tick)
          first-size (:entries (rmp/l1-stats))
          ticks (mapv run! (range 1 8))]
      (is (= 8 (count (set (conj ticks first-tick)))))
      (is (h/settle-until! #(<= (:entries (rmp/l1-stats)) first-size) :timeout-ms 3000)
          (str "One run used " first-size " entries, eight used " (:entries (rmp/l1-stats))))
      (is (= original (trace first-tick)))
      (is (= "1" (get-in (first (sheet/get-execution-family ctx first-tick)) [:outputs :counter]))))))

(deftest changing-one-value-does-not-rewrite-the-workflow-at-every-step
  (h/with-async-test-context [ctx {:count-cache? true}]
    (let [n 32
          sid (sheet/build-workflow! ctx
                (sheet/workflow "static definition"
                  (sheet/blackboard {:counter :string})
                  (apply sheet/sequence "steps"
                         (for [i (range n)]
                           (sheet/code (str "step-" i)
                             :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                             :reads [:counter] :writes [:counter])))))
          _ (h/l2-reset-stats! ctx)
          run (sheet/execute ctx sid {:counter "0"} :timeout-ms 30000)
          tick (:trace-id run)]
      (is (= :success (:status run)))
      (is (= "32" (get-in run [:outputs :counter])))
      (is (h/settle-until! #(h/trace-stored? ctx tick)))
      (is (< 0 (h/l2-write-bytes ctx) (* 144 1024))
          (h/format-l2-stats (h/l2-stats ctx)))
      (rmp/l1-clear!)
      (let [events (h/read-tick-events ctx tick)
            snapshot (:execution-snapshot (first events))
            execution (rm/get-tick-execution-context ctx tick)]
        (is (= 33 (count (:nodes-by-id execution))))
        (is (= (:nodes-by-id snapshot) (:nodes-by-id execution)))
        (is (= (:root-node-id snapshot) (:root-node-id execution)))
        (is (= {:counter "32"}
               (rm/resolve-values
                ctx (:tenant-id ctx) tick (:blackboard execution) [:counter])))
        (is (= 33 (count (get-in (h/run-query ctx (h/make-get-trace-query tick))
                                 [:query/result :trace :node-traces]))))))))

(defn- run-with-progress-reads [ctx sid inputs]
  (let [reads (atom [])
        read! es/read
        tick (random-uuid)
        run (with-redefs [es/read (fn [store q]
                                    (when (and (= #{[:tick tick]} (:tags q))
                                               (some (set (:types q))
                                                     [:sheet/sequence-progress-updated
                                                      :sheet/node-execution-completed]))
                                      (swap! reads conj q))
                                    (read! store q))]
              (let [run (sheet/execute ctx sid inputs :tick-id tick :timeout-ms 30000
                                       :durability-mode :legacy)]
                (is (h/settle-until! #(h/trace-stored? ctx tick)))
                run))]
    (is (= :success (:status run)))
    (is (seq @reads))
    (is (<= (count (remove #(or (:after %) (:limit %)) @reads)) 6))
    [run (h/read-tick-events ctx tick)]))

(deftest durable-sequence-consumes-progress-incrementally
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "explicit-durability"
                  (sheet/blackboard {:counter :string})
                  (apply sheet/sequence "steps"
                         (for [i (range 24)]
                           (sheet/code (str "step-" i)
                             :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                             :reads [:counter] :writes [:counter])))))
          [run events] (run-with-progress-reads ctx sid {:counter "0"})
          progress (filter #(= :sheet/sequence-progress-updated (:event/type %)) events)
          completed (filter #(= :sheet/node-execution-completed (:event/type %)) events)
          family (sheet/get-execution-family ctx (:trace-id run))]
      (is (= "24" (get-in run [:outputs :counter])))
      (is (= (range 1 24) (map :child-index progress)))
      (is (= 25 (count completed) (count (set (map :node-id completed))) (count family)))
      (is (= (mapv str (range 1 25))
             (mapv #(get-in % [:outputs :counter]) (butlast family))))
      (is (= "24" (get-in (last family) [:outputs :counter]))))))

(defn branch-result [_] {:value "done"})

(deftest durable-parallel-consumes-progress-incrementally
  (h/with-async-test-context [ctx]
    (let [branches (mapv #(str "branch-" %) (range 16))
          sid (sheet/build-workflow! ctx
                (sheet/workflow "parallel progress"
                  (sheet/blackboard {:value :string})
                  (apply sheet/parallel "branches" {:success-policy :all :failure-policy :any}
                         (for [branch branches]
                           (sheet/code branch
                             :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/branch-result"
                             :reads [] :writes [:value])))))
          [run events] (run-with-progress-reads ctx sid {})
          completed (filter #(= :sheet/node-execution-completed (:event/type %)) events)
          family (sheet/get-execution-family ctx (:trace-id run))
          children (remove #(= "branches" (:node-name %)) family)]
      (is (= 17 (count completed) (count (set (map :node-id completed))) (count family)))
      (is (every? #(= :success (:status %)) completed))
      (is (= (set branches) (set (map :node-name children))))
      (is (= (repeat 16 "done") (map #(get-in % [:outputs :value]) children)))
      (is (= "done" (get-in run [:outputs :value]))))))

(deftest workflow-view-reuses-only-the-exact-start-behind-current-values
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "Live definition"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "step"
                    :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          tick (random-uuid)
          started (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick)
                                             :inputs {:counter "7"}))
          view #(get-in (h/run-query ctx {:query/name :sheet/sheet-view-screen :sheet-id sid})
                         [:query/result :tick :id])
          execution #(sheet/get-tick-execution-context ctx tick)
          snapshot (some :execution-snapshot (:command-result/events started))
          reads (atom []) read! es/read]
      (is (some :execution-snapshot (:command-result/events started)))
      (is (= tick (view)))
      (is (= (:root-node-id snapshot) (:root-node-id (execution))))
      (with-redefs [es/read (fn [store query]
                              (when (= #{[:tick tick]} (:tags query))
                                (swap! reads conj (:types query)))
                              (read! store query))]
        (is (= (:nodes-by-id snapshot) (:nodes-by-id (execution)))))
      (is (= tick (view)))
      (is (= [#{:sheet/tree-tick-started :sheet/execution-value-written
                :sheet/execution-value-referenced}] @reads))
      (is (= {:cancelled [tick]} (sheet/cancel! ctx tick)))
      (is (nil? (view)))
      (is (= :cancelled (:status (sheet/get-tick ctx tick)))))))

(deftest processor-view-follows-the-current-blackboard
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "delivery freshness"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "step"
                    :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          tick (random-uuid)
          start (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick)
                                          :inputs {:counter "1"}))
          event (first (h/read-tick-events ctx tick))
          delivery (assoc ctx :event event)
          view #(sheet/get-tick-execution-context delivery tick)
          before (view)
          source #(get-in % [:blackboard :counter :source :event-id])
          read! es/read
          reads (atom [])]
      (is (seq (:command-result/events start)))
      (is (uuid? (source before)))
      (with-redefs [es/read (fn [store query]
                              (swap! reads conj query)
                              (read! store query))]
        (is (= before (view))))
      (is (empty? @reads) "No event scan to reuse an unchanged delivery")
      (let [done (h/run-command ctx {:command/name :sheet/complete-node-execution
                                     :command/id (random-uuid)
                                     :command/timestamp (:event/timestamp event)
                                     :sheet-id sid :tick-id tick :node-id (:root-node-id before)
                                     :node-type :code :status :success :writes {:counter "2"}})
            after (view)
            latest (last (filter #(= :sheet/execution-value-written (:event/type %))
                                 (h/read-tick-events ctx tick)))]
        (is (seq (:command-result/events done)))
        (is (= "2" (:value latest)))
        (is (= (:event/id latest) (source after)))
        (is (not= (source before) (source after)))
        (is (nil? (sheet/get-tick-execution-context (assoc delivery :tenant-id (random-uuid)) tick)))
        (h/with-test-context [fresh]
          (is (= after (sheet/get-tick-execution-context (assoc delivery :cache (:cache fresh)) tick))))))))

(deftest existing-execution-partitions-can-be-read-across-an-upgrade
  (h/with-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx
                (sheet/workflow "persistent execution"
                  (sheet/blackboard {:counter :string})
                  (sheet/code "step"
                    :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                    :reads [:counter] :writes [:counter])))
          tick (random-uuid)
          _ (h/run-command ctx (assoc (h/make-tick-tree-command sid :tick-id tick)
                                      :inputs {:counter "9"}))
          scope {:tags #{[:tick tick]}}
          previous #(get (rmp/p ctx {:name :sheet/tick-execution-contexts :version 1
                                     :f logic/tick-execution-contexts*
                                     :query (assoc scope :types logic/tick-execution-context-events)
                                     :scope scope :partition-fn :sheet-id :entity-id-fn :tick-id})
                         tick)
          expected (previous)
          before (es/head (:event-store ctx) (:tenant-id ctx))]
      (is (seq (:nodes-by-id expected)))
      (is (uuid? (get-in expected [:blackboard :counter :source :event-id])))
      (rmp/l1-clear!)
      (is (= expected (sheet/get-tick-execution-context ctx tick)))
      (is (= expected (get (rmp/project ctx :sheet/tick-execution-contexts scope) tick)))
      (rmp/l1-clear!)
      (is (= expected (previous)))
      (is (= before (es/head (:event-store ctx) (:tenant-id ctx)))))))

(deftest parent-reads-only-its-own-workflow-under-a-shared-budget
  (h/with-async-test-context [ctx {:processor-namespaces #{} :count-cache? true}]
    (let [id (sheet/build-workflow! ctx
               (sheet/workflow "shared definition budget"
                 (sheet/blackboard {:counter :string})
                 (apply sheet/sequence "children"
                        (for [i (range 8)]
                          (sheet/code (str "step" i)
                            :fn "ai.obney.orc.orc-service.engine-read-efficiency-test/increment-value"
                            :reads [:counter] :writes [:counter])))))
          parent (random-uuid)
          start! (fn [tick n]
                   (let [command (assoc (h/make-tick-tree-command id :tick-id tick)
                                        :inputs {:counter (str n)})
                         result (h/run-command ctx
                                  (if (= parent tick)
                                    (assoc command :options {:llm-call-budget 200})
                                    (assoc command :parent-tick-id parent
                                           :options {:checkpointed-campaign? true})))]
                     (is (seq (:command-result/events result)))
                     tick))
          _ (start! parent 0)
          original (rm/recorded-execution ctx parent)
          measured (fn []
                     (h/l2-reset-stats! ctx)
                     (is (= original (rm/recorded-execution ctx parent)))
                     (h/l2-stats ctx))
          baseline (:get-bytes (measured))
          children (mapv #(start! (random-uuid) %) (range 1 33))
          source (fn [tick]
                   (get-in (sheet/get-tick-execution-context ctx tick)
                           [:blackboard :counter :source :tick-id]))]
      (is (seq (get-in original [:definition :nodes-by-id])))
      (is (= 33 (count (filter #(= :sheet/tree-tick-started (:event/type %))
                                (h/read-tick-events ctx parent)))))
      (is (= parent (source parent)))
      (is (= (last children) (source (last children))))
      (is (= parent (get-in (rm/tick-delivery ctx parent true) [:first-start :tick-id])))
      (is (= parent (:parent-tick-id (rm/recorded-execution ctx (last children)))))
      (is (pos? baseline))
      (is (<= (:get-bytes (measured)) (* 2 baseline)))
      (is (= [parent] (:cancelled (sheet/cancel! ctx parent))))
      (let [after (measured)]
        (is (<= (:get-bytes after) (* 3 baseline)))
        (is (< (:put-bytes after) baseline))))))
