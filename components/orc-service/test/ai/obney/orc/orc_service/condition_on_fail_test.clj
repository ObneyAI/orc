(ns ai.obney.orc.orc-service.condition-on-fail-test
  "DeterministicCondition: the declared failure result is honoured wherever the
   author writes it, an invalid declaration is refused at build, and a failed
   check explains itself through the trace-detail surface."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn- fq [function-name]
  (str "ai.obney.orc.orc-service.condition-on-fail-test/" function-name))

(defn work [{:keys [inputs]}]
  (let [round (inc (or (:round inputs) 0))]
    {:round round :history (conj (vec (:history inputs)) round)}))

(defn side [{:keys [inputs]}]
  {:side-count (inc (or (:side-count inputs) 0))})

(defn account [{:keys [inputs]}]
  {:done? (>= (:round inputs) 12)})

(defn set-secret [_]
  {:secret "a-distinctive-secret-value-1234"})

(def ^:private loop-board
  {:round [:int {:description "completed rounds"}]
   :history [:vector {:description "round numbers in order"} :int]
   :side-count [:int {:description "times the parallel side branch ran"}]
   :done? [:boolean {:description "no further round is admitted"}]})

(defn- round-child [name]
  (orc/workflow name
    (orc/blackboard (dissoc loop-board :done?))
    (orc/parallel "one-round" {:success-policy :all :failure-policy :any}
      (orc/code "work" :fn (fq "work") :reads [:round :history] :writes [:round :history])
      (orc/code "side" :fn (fq "side") :reads [:side-count] :writes [:side-count]))))

(defn- done-condition [placement]
  (case placement
    :option (orc/condition "done" :check {:key :done? :op :equals :value true}
                           :on-fail :running)
    :inside-check (orc/condition "done" :check {:key :done? :op :equals :value true
                                                :on-fail :running})))

(defn- loop-parent [name child-id placement]
  (orc/workflow name
    (orc/blackboard loop-board)
    (orc/sequence "loop"
      (orc/delegate "round" :target-sheet-id child-id :timeout-ms 20000
                    :reads [:round :history :side-count]
                    :writes [:round :history :side-count])
      (orc/code "account" :fn (fq "account") :reads [:round] :writes [:done?])
      (done-condition placement))))

(defn- run-loop [ctx placement max-ticks]
  (let [child-id (orc/build-workflow! ctx (round-child (str "cof-child-" (name placement))))
        parent-id (orc/build-workflow! ctx (loop-parent (str "cof-parent-" (name placement))
                                                        child-id placement))]
    (orc/execute ctx parent-id {:round 0 :history [] :side-count 0 :done? false}
                 :timeout-ms 120000 :max-ticks max-ticks)))

(deftest bounded-revisit-loop-carries-state-across-ticks
  (doseq [placement [:option :inside-check]]
    (testing (str "on-fail :running as " placement " loops until the account step is satisfied")
      (h/with-async-test-context [ctx]
        (let [result (run-loop ctx placement 20)]
          (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
          (is (= 12 (get-in result [:outputs :round])))
          (is (= (vec (range 1 13)) (get-in result [:outputs :history])))
          (is (= 12 (get-in result [:outputs :side-count])))
          (is (true? (get-in result [:outputs :done?]))))))
    (testing (str "on-fail :running as " placement " stops at the tick budget")
      (h/with-async-test-context [ctx]
        (let [result (run-loop ctx placement 5)]
          (is (= :failure (:status result)))
          (is (= "Maximum tick budget exhausted (5)" (:error result))))))))

(defn- stored-condition [ctx sheet-id]
  (first (filter #(= :condition (:type %)) (orc/get-nodes-for-sheet ctx sheet-id))))

(deftest both-placements-store-the-same-node
  (h/with-async-test-context [ctx]
    (let [build (fn [name placement]
                  (stored-condition
                   ctx
                   (orc/build-workflow!
                    ctx (orc/workflow name
                          (orc/blackboard {:done? :boolean})
                          (done-condition placement)))))
          by-option (build "cof-same-option" :option)
          inside (build "cof-same-inside" :inside-check)]
      (is (= (select-keys by-option [:check :on-fail])
             (select-keys inside [:check :on-fail])))
      (is (= :running (get-in by-option [:check :on-fail]))))))

(deftest exported-dsl-declares-on-fail-as-the-option
  (h/with-async-test-context [ctx]
    (let [sheet-id (orc/build-workflow!
                    ctx (orc/workflow "cof-export"
                          (orc/blackboard {:done? :boolean})
                          (done-condition :inside-check)))
          dsl-code (orc/export-to-dsl (orc/export-sheet ctx sheet-id))
          regenerated (binding [*ns* (find-ns 'ai.obney.orc.orc-service.interface)]
                        (eval (read-string dsl-code)))]
      (is (str/includes? dsl-code ":on-fail :running"))
      (is (= {:key :done? :op :equals :value true}
             (get-in regenerated [:root-node :check])))
      (is (= :running (get-in regenerated [:root-node :on-fail]))))))

(defn- refusal [ctx condition-form]
  (try
    (orc/build-workflow! ctx (orc/workflow "cof-refusal"
                               (orc/blackboard {:done? :boolean})
                               (condition-form)))
    nil
    (catch clojure.lang.ExceptionInfo e (ex-message e))))

(deftest invalid-failure-declarations-are-refused-at-build
  (h/with-async-test-context [ctx]
    (let [check {:key :done? :op :equals :value true}
          named? (fn [message]
                   (and message
                        (str/includes? message "done")
                        (str/includes? message ":failure")
                        (str/includes? message ":running")))]
      (testing ":success is not an allowed failure result"
        (is (named? (refusal ctx #(orc/condition "done" :check check :on-fail :success))))
        (is (named? (refusal ctx #(orc/condition "done" :check (assoc check :on-fail :success))))))
      (testing "an unknown value is refused"
        (is (named? (refusal ctx #(orc/condition "done" :check check :on-fail :retry))))
        (is (named? (refusal ctx #(orc/condition "done" :check (assoc check :on-fail "running"))))))
      (testing "two different declarations conflict"
        (is (named? (refusal ctx #(orc/condition "done" :check (assoc check :on-fail :running)
                                                 :on-fail :failure)))))
      (testing "two equal declarations are accepted"
        (is (nil? (refusal ctx #(orc/condition "done" :check (assoc check :on-fail :running)
                                               :on-fail :running))))))))

(def ^:private failing-check
  {:key :secret :op :equals :value "something-else"})

(defn- failing-workflow [name children]
  (orc/workflow name
    (orc/blackboard {:secret :string
                     :unused :string})
    (apply orc/sequence "main"
           (orc/code "set-secret" :fn (fq "set-secret") :reads [] :writes [:secret])
           (orc/condition "matches" :check failing-check)
           children)))

(defn- condition-detail [ctx result]
  (let [trace-id (:trace-id result)
        _ (h/settle-until!
           #(some? (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
                           [:query/result :trace])))
        _ (h/settle-until!
           #(some (fn [node-trace] (= :condition (:node-type node-trace)))
                  (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
                          [:query/result :trace :node-traces])))
        trace (get-in (h/run-query ctx (h/make-get-trace-query trace-id))
                      [:query/result :trace])
        node-trace (first (filter #(= :condition (:node-type %)) (:node-traces trace)))]
    (is (some? node-trace) "the failed condition appears in the trace")
    (:query/result
     (h/run-query ctx {:query/name :sheet/node-trace-detail
                       :trace-id trace-id
                       :trace-instance-id (:trace-instance-id node-trace)}))))

(defn- assert-explained [result detail]
  (is (= :failure (:status result)))
  (is (str/includes? (str (:error result)) "secret")
      (str "the run error names the key: " (pr-str (:error result))))
  (let [failure (:check-failure detail)]
    (is (= :secret (:key failure)))
    (is (= :equals (:op failure)))
    (is (= "something-else" (:expected failure)))
    (is (= {:secret {:type :string :length 31 :word-count 1 :line-count 1}}
           (:found-profile failure)))
    (is (not (str/includes? (pr-str [(:error result) detail]) "a-distinctive-secret-value-1234"))
        "the found value itself is never recorded"))
  (is (str/includes? (str (:error detail)) "secret")))

(deftest failed-check-explains-itself-on-the-ephemeral-path
  (h/with-async-test-context [ctx]
    (let [sheet-id (orc/build-workflow! ctx (failing-workflow "cof-explain-ephemeral" []))
          result (orc/execute ctx sheet-id {:secret "" :unused ""} :timeout-ms 20000)]
      (assert-explained result (condition-detail ctx result)))))

(deftest failed-check-explains-itself-on-the-durable-path
  (h/with-async-test-context [ctx]
    (let [child-id (orc/build-workflow! ctx (round-child "cof-explain-child"))
          sheet-id (orc/build-workflow!
                    ctx
                    (orc/workflow "cof-explain-durable"
                      (orc/blackboard (assoc loop-board :secret :string))
                      (orc/sequence "main"
                        (orc/delegate "round" :target-sheet-id child-id :timeout-ms 20000
                                      :reads [:round :history :side-count]
                                      :writes [:round :history :side-count])
                        (orc/code "set-secret" :fn (fq "set-secret") :reads [] :writes [:secret])
                        (orc/condition "matches" :check failing-check))))
          result (orc/execute ctx sheet-id {:round 0 :history [] :side-count 0 :done? false
                                            :secret ""}
                              :timeout-ms 60000)]
      (assert-explained result (condition-detail ctx result)))))

(deftest running-check-records-no-failure-explanation
  (h/with-async-test-context [ctx]
    (let [child-id (orc/build-workflow! ctx (round-child "cof-running-child"))
          parent-id (orc/build-workflow! ctx (loop-parent "cof-running-parent" child-id :option))
          result (orc/execute ctx parent-id {:round 0 :history [] :side-count 0 :done? false}
                              :timeout-ms 120000 :max-ticks 20)
          detail (condition-detail ctx result)]
      (is (= :success (:status result)))
      (is (nil? (:check-failure detail)))
      (is (nil? (:error detail))))))
