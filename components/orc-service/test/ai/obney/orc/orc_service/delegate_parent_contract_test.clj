(ns ai.obney.orc.orc-service.delegate-parent-contract-test
  "DelegateOutputsSatisfyParentContract (specs/orc-service.allium): a value a
   delegated child hands back is written to the parent only when it satisfies
   the PARENT's declared schema for that key. Otherwise the delegate fails with
   the same rejected-write evidence as any other node and nothing is stored."
  (:require [clojure.test :refer [deftest is testing]]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn child-summary-text [_] {:summary "all fine"})
(defn child-summary-map [_] {:summary {:topic "billing" :safety-issue false}})
(defn after-delegate [_] {:after "ran"})

(def ^:private downstream-ran? (atom false))
(defn downstream [_] (reset! downstream-ran? true) {:after "ran"})

(defn- fq [n] (str "ai.obney.orc.orc-service.delegate-parent-contract-test/" n))

(def ^:private parent-summary [:map [:topic :string] [:safety-issue :boolean]])

(defn- build! [ctx suffix child-fn child-schema parent-schema]
  (let [child (sheet/build-workflow!
               ctx (sheet/workflow (str "dpc-child-" suffix)
                     (sheet/blackboard {:summary child-schema})
                     (sheet/code "produce" :fn (fq child-fn) :writes [:summary])))]
    (sheet/build-workflow!
     ctx (sheet/workflow (str "dpc-parent-" suffix)
           (sheet/blackboard {:summary parent-schema :after :string})
           (sheet/sequence "main"
             (sheet/delegate "hand-back" :target-sheet-id child :writes [:summary])
             (sheet/code "downstream" :fn (fq "downstream") :writes [:after]))))))

(defn- events [ctx tick-id types]
  (filter #(and (types (:event/type %)) (= tick-id (:tick-id %)))
          (h/read-all-events ctx)))

(deftest mismatched-child-value-fails-the-delegate-and-is-never-stored
  (h/with-async-test-context [ctx]
    (reset! downstream-ran? false)
    (let [parent (build! ctx "bad" "child-summary-text" :string parent-summary)
          result (sheet/execute ctx parent {} :timeout-ms 5000)
          tick (:trace-id result)
          rejected (events ctx tick #{:sheet/execution-value-rejected})
          written (events ctx tick #{:sheet/execution-value-written
                                     :sheet/execution-value-referenced})
          delegate-completions (filter #(= :delegate (:node-type %))
                                       (events ctx tick #{:sheet/node-execution-completed}))
          c (first delegate-completions)]
      (testing "delegate fails, downstream never runs"
        (is (= :failure (:status result)))
        (is (false? @downstream-ran?))
        (is (= :failure (:status c))))
      (testing "reason names the key and the schema failure"
        (is (str/includes? (or (:error result) "") ":summary"))
        (is (str/includes? (or (:error c) "") ":summary")))
      (testing "rejected-write evidence like any other node"
        (is (= [:summary] (:rejected-write-keys c)))
        (is (= 1 (count rejected)))
        (is (= :summary (:key (first rejected)))))
      (testing "bad value is never stored in the parent"
        (is (nil? (get-in result [:outputs :summary])))
        (is (empty? (filter #(= :summary (:key %)) written)))
        (is (not (contains? (:write-sources c) :summary)))))))

(deftest matching-child-value-is-unchanged
  (h/with-async-test-context [ctx]
    (reset! downstream-ran? false)
    (let [parent (build! ctx "good" "child-summary-map" parent-summary parent-summary)
          result (sheet/execute ctx parent {} :timeout-ms 5000)
          tick (:trace-id result)
          c (first (filter #(= :delegate (:node-type %))
                           (events ctx tick #{:sheet/node-execution-completed})))]
      (is (= :success (:status result)))
      (is (true? @downstream-ran?))
      (is (= {:topic "billing" :safety-issue false} (get-in result [:outputs :summary])))
      (is (empty? (events ctx tick #{:sheet/execution-value-rejected})))
      (is (nil? (:rejected-write-keys c))))))

(deftest valid-referenced-value-is-still-forwarded-by-reference
  (h/with-async-test-context [ctx]
    (let [parent (build! ctx "ref" "child-summary-map" parent-summary parent-summary)
          result (sheet/execute ctx parent {} :timeout-ms 5000)
          tick (:trace-id result)
          c (first (filter #(= :delegate (:node-type %))
                           (events ctx tick #{:sheet/node-execution-completed})))
          refs (events ctx tick #{:sheet/execution-value-referenced})]
      (is (= :success (:status result)))
      (is (some? (get-in c [:write-sources :summary])) "forwarded by source, not copied")
      (is (nil? (:writes c)))
      (is (= 1 (count (filter #(= :summary (:key %)) refs)))))))
