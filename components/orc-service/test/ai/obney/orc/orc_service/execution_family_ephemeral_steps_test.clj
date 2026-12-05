(ns ai.obney.orc.orc-service.execution-family-ephemeral-steps-test
  "ExecutionFamilyIsQueryable, on request: the family also lists each routing
   step an ephemeral evaluation summarized, marked :ephemeral? true."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn fail-leaf [_] (throw (ex-info "leaf broke" {})))
(defn ok-a [_] {:mid "a"})
(defn ok-b [_] {:answer "b"})
(defn ok-c [_] {:answer "c"})

(def ^:private bb {:request [:string {:description "Input"}]
                   :flag [:string {:description "Flag"}]
                   :mid [:string {:description "Intermediate"}]
                   :answer [:string {:description "Final answer"}]})

(defn- fq [sym] (str "ai.obney.orc.orc-service.execution-family-ephemeral-steps-test/" sym))

(defn- names [entries] (mapv :node-name entries))

(defn- node-id-of [ctx sheet-id node-name]
  (some #(when (= node-name (:name %)) (:id %)) (sheet/get-nodes-for-sheet ctx sheet-id)))

(defn- routed-sheet!
  "fallback(sequence(condition gate, code a), code b); gate fails on flag=no."
  [ctx]
  (sheet/build-workflow! ctx
    (sheet/workflow "efe-routed"
      (sheet/blackboard bb)
      (sheet/fallback "route"
        (sheet/sequence "first"
          (sheet/condition "gate" :check {:key :flag :op :equals :value "yes"})
          (sheet/code "a" :fn (fq "ok-a") :reads [:request] :writes [:mid]))
        (sheet/code "b" :fn (fq "ok-b") :reads [:request] :writes [:answer])))))

(deftest steps-are-listed-by-default
  (h/with-async-test-context [ctx]
    (let [sheet-id (routed-sheet! ctx)
          result (sheet/execute ctx sheet-id {:request "hi" :flag "no"} :timeout-ms 60000)
          family (sheet/get-execution-family ctx (:trace-id result))
          by-name (into {} (map (juxt :node-name identity)) family)]
      (is (= :success (:status result)) (pr-str result))
      (is (= #{"b" "gate" "first" "route"} (set (names family))) (pr-str (names family)))
      (testing "the condition step"
        (is (= :condition (:node-type (by-name "gate"))))
        (is (= :failure (:status (by-name "gate"))))
        (is (= :flag (get-in (by-name "gate") [:check-failure :key])))
        (is (true? (:ephemeral? (by-name "gate")))))
      (testing "the fallback step"
        (is (= :fallback (:node-type (by-name "route"))))
        (is (= :success (:status (by-name "route"))))
        (is (true? (:ephemeral? (by-name "route")))))
      (testing "identity fields"
        (is (= (:trace-id result) (:tick-id (by-name "gate"))))
        (is (= sheet-id (:sheet-id (by-name "gate"))))
        (is (uuid? (:node-id (by-name "gate"))))
        (is (uuid? (:trace-instance-id (by-name "gate")))))
      (testing "the durable leaf is not marked"
        (is (nil? (:ephemeral? (by-name "b"))))))))

(deftest step-entries-claim-no-values-or-timing
  (h/with-async-test-context [ctx]
    (let [sheet-id (routed-sheet! ctx)
          result (sheet/execute ctx sheet-id {:request "hi" :flag "no"} :timeout-ms 60000)
          steps (filter :ephemeral? (sheet/get-execution-family ctx (:trace-id result)))]
      (is (= 3 (count steps)))
      (is (every? #(empty? (select-keys % [:inputs :outputs :completed-at :usage :own-usage
                                           :started-at :duration-ms :model :tool-receipts
                                           :executor :instruction]))
                  steps)
          (pr-str steps))
      (is (every? #(and (some? (:event-id %)) (integer? (:step-index %)) (some? (:recorded-at %))) steps)
          "steps carry their summary event id, timestamp and index"))))

(deftest a-failing-leaf-is-followed-by-a-failure-step-for-each-enclosing-composite
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow! ctx
                     (sheet/workflow "efe-fail"
                       (sheet/blackboard bb)
                       (sheet/fallback "outer"
                         (sheet/sequence "inner"
                           (sheet/code "boom" :fn (fq "fail-leaf") :reads [:request] :writes [:mid])))))
          result (sheet/execute ctx sheet-id {:request "hi"} :timeout-ms 60000)
          family (sheet/get-execution-family ctx (:trace-id result))
          by-name (into {} (map (juxt :node-name identity)) family)]
      (is (= :failure (:status result)))
      (is (= ["boom" "inner" "outer"] (names family)) (pr-str (names family)))
      (is (= :failure (:status (by-name "boom"))))
      (is (nil? (:ephemeral? (by-name "boom"))))
      (is (= [:failure :failure] (mapv (comp :status by-name) ["inner" "outer"])))
      (is (every? :ephemeral? [(by-name "inner") (by-name "outer")])))))

(deftest entries-appear-in-routing-order
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow! ctx
                     (sheet/workflow "efe-order"
                       (sheet/blackboard bb)
                       (sheet/sequence "root"
                         (sheet/code "a" :fn (fq "ok-a") :reads [:request] :writes [:mid])
                         (sheet/sequence "mid"
                           (sheet/condition "gate" :check {:key :request :op :equals :value "hi"}))
                         (sheet/code "b" :fn (fq "ok-b") :reads [:mid] :writes [:answer]))))
          result (sheet/execute ctx sheet-id {:request "hi"} :timeout-ms 60000)
          family (sheet/get-execution-family ctx (:trace-id result))]
      (is (= :success (:status result)) (pr-str result))
      (is (= ["a" "gate" "mid" "b" "root"] (names family)) (pr-str (names family))))))

(deftest node-id-scoping-includes-steps-beneath-the-node-and-excludes-it
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow! ctx
                     (sheet/workflow "efe-scope"
                       (sheet/blackboard bb)
                       (sheet/sequence "root"
                         (sheet/code "a" :fn (fq "ok-a") :reads [:request] :writes [:mid])
                         (sheet/sequence "sub"
                           (sheet/condition "gate" :check {:key :request :op :equals :value "hi"})
                           (sheet/code "b" :fn (fq "ok-b") :reads [:mid] :writes [:answer])))))
          result (sheet/execute ctx sheet-id {:request "hi"} :timeout-ms 60000)
          scoped (fn [n] (names (sheet/get-execution-family
                                 ctx (:trace-id result)
                                 {:node-id (node-id-of ctx sheet-id n)})))]
      (is (= :success (:status result)) (pr-str result))
      (is (= ["gate" "b"] (scoped "sub")) "steps beneath sub, not sub itself")
      (is (= ["a" "gate" "b" "sub"] (scoped "root")) "root itself is excluded"))))

(deftest a-judged-composite-is-listed-once-as-a-durable-entry
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow! ctx
                     (sheet/workflow "efe-judged"
                       (sheet/blackboard bb)
                       (sheet/judges {:quality {:type :completeness :criteria "Produces an answer"}})
                       (sheet/sequence "root" :judges ["quality"]
                         (sheet/code "b" :fn (fq "ok-b") :reads [:request] :writes [:answer]))))
          result (sheet/execute ctx sheet-id {:request "hi"} :timeout-ms 60000)
          family (sheet/get-execution-family ctx (:trace-id result))
          roots (filter #(= "root" (:node-name %)) family)]
      (is (= :success (:status result)) (pr-str result))
      (is (= 1 (count roots)) (pr-str (names family)))
      (is (nil? (:ephemeral? (first roots))) "the judged composite is a durable entry")
      (is (not-any? :ephemeral? family) "a durable-path run lists no step entries")
      (is (some? (:completed-at (first roots)))))))

(deftest child-tick-steps-carry-their-tick-and-parent-tick
  (h/with-async-test-context [ctx]
    (let [child (sheet/build-workflow! ctx
                  (sheet/workflow "efe-child"
                    (sheet/blackboard bb)
                    (sheet/sequence "child-root"
                      (sheet/code "c" :fn (fq "ok-c") :reads [:mid] :writes [:answer]))))
          parent (sheet/build-workflow! ctx
                   (sheet/workflow "efe-parent"
                     (sheet/blackboard bb)
                     (sheet/sequence "root"
                       (sheet/code "a" :fn (fq "ok-a") :reads [:request] :writes [:mid])
                       (sheet/delegate "del" :target-sheet-id child :reads [:mid] :writes [:answer]))))
          result (sheet/execute ctx parent {:request "hi"} :timeout-ms 60000)
          family (sheet/get-execution-family ctx (:trace-id result))
          step (some #(when (= "child-root" (:node-name %)) %) family)]
      (is (= :success (:status result)) (pr-str result))
      (is (some? step) (pr-str (names family)))
      (is (true? (:ephemeral? step)))
      (is (= (:trace-id result) (:parent-tick-id step)))
      (is (not= (:trace-id result) (:tick-id step)))
      (is (= child (:sheet-id step))))))
