(ns ai.obney.orc.orc-service.ev4q-published-recursive-execution-inspection-test
  "Independent EV-4Q proof that an immutable recursive researcher actually
   emits and executes a generated tree without consulting its mutated draft."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(def ^:private emitted-tree
  "(emit-tree!
     [:sequence
       [:code {:fn (fn [_] {:phase2-proof \"phase-2-v1\"})
               :reads []
               :writes [:phase2-proof]}]
       [:final {:keys [:phase2-proof]}]])")

(defn- workflow-definition [instruction rlm max-iterations]
  (orc/workflow "ev4q/published-recursive-execution"
    (orc/blackboard {:question :string
                     :answer :string
                     :phase2-proof :string})
    (orc/repl-researcher "researcher"
      :instruction instruction
      :reads [:question]
      :writes [:answer :phase2-proof]
      :model "test/published-recursive"
      :max-iterations max-iterations
      :rlm rlm
      :options {:temperature 0 :validate? false})))

(defn- events-for-tick [ctx tick-id]
  (into [] (es/read (:event-store ctx)
                    {:tenant-id (:tenant-id ctx)
                     :tags #{[:tick tick-id]}})))

(deftest published-v1-recursive-researcher-emits-and-executes-a-tree
  (testing "exact v1 uses its recursive configuration after the live draft becomes terminal"
    (h/with-async-test-context [ctx]
      (let [v1-instruction "V1 must emit a tree, inspect its result, and finalize."
            v2-instruction "MUTATED DRAFT: terminal mode must never be consulted."
            sheet-id (orc/build-workflow!
                      ctx (workflow-definition v1-instruction
                                               {:recursive? true
                                                :auto-classify? false}
                                               3))
            published (h/run-and-apply!
                       ctx
                       (h/make-publish-version-command
                        sheet-id :description "recursive configuration v1"))
            _ (orc/build-workflow!
               ctx (workflow-definition v2-instruction
                                        {:recursive? false
                                         :auto-classify? false}
                                        1))
            phase1-count (atom 0)
            seen-instructions (atom [])
            phase1-module? (fn [module]
                             (boolean (some #(= :code (:name %))
                                            (:outputs module))))]
        (is (not (h/is-anomaly? published)))
        (is (= v2-instruction (:instruction (orc/get-root-node ctx sheet-id)))
            "control: the mutable draft no longer has v1 behavior")
        (with-redefs [llm/predict
                      (fn [_provider module _inputs options]
                        (is (= false (:validate? options)))
                        (is (= 0 (:temperature options)))
                        (is (phase1-module? module)
                            "the generated Phase 2 tree is deterministic and makes no provider call")
                        (swap! seen-instructions conj (:instructions module))
                        (case (swap! phase1-count inc)
                          1 {:outputs {:code emitted-tree}
                             :usage {:prompt-tokens 1 :completion-tokens 1 :total-tokens 2}}
                          2 {:outputs {:code "(final! {:answer \"recursive-v1-done\" :phase2-proof (get-var :phase2-proof)})"}
                             :usage {:prompt-tokens 1 :completion-tokens 1 :total-tokens 2}}
                          (throw (ex-info "unexpected extra Phase 1 iteration" {}))))]
          (let [result (orc/execute ctx sheet-id {:question "prove exact v1"}
                                    :use-version 1 :timeout-ms 30000)
                tick-id (:trace-id result)
                root-events (events-for-tick ctx tick-id)
                root-start (first (filter #(= :sheet/tree-tick-started
                                              (:event/type %))
                                          root-events))
                generated (first (filter #(= :rlm/tree-generated
                                             (:event/type %))
                                         root-events))
                child-starts (->> (es/read (:event-store ctx)
                                           {:tenant-id (:tenant-id ctx)
                                            :types #{:sheet/tree-tick-started}})
                                  (into [])
                                  (filterv #(= tick-id (:parent-tick-id %))))
                child-tick-id (:tick-id (first child-starts))
                child-events (when child-tick-id (events-for-tick ctx child-tick-id))
                phase2-write (first (filter #(and (= :sheet/execution-value-written
                                                     (:event/type %))
                                                  (= :phase2-proof (:key %)))
                                            child-events))
                tick-context (orc/get-tick-execution-context ctx tick-id)
                root-node (get-in tick-context
                                  [:nodes-by-id (:root-node-id tick-context)])]
            (is (= :success (:status result)) (str result))
            (is (= 1 (:executed-version result)))
            (is (= "recursive-v1-done" (get-in result [:outputs :answer])))
            (is (= "phase-2-v1" (get-in result [:outputs :phase2-proof])))
            (is (= 2 @phase1-count)
                "recursive v1 returns for a second Phase 1 iteration after Phase 2")
            (is (every? #(and (.contains ^String % v1-instruction)
                              (not (.contains ^String % v2-instruction)))
                        @seen-instructions)
                "both Phase 1 prompts came from immutable v1, never the mutated draft")
            (is (= 1 (:version-number root-start)))
            (is (= 1 (:version-number tick-context)))
            (is (= {:recursive? true :auto-classify? false} (:rlm root-node)))
            (is (= 3 (:max-iterations root-node)))
            (is (vector? (:raw-dsl generated)))
            (is (= :sequence (first (:raw-dsl generated))))
            (is (= 1 (count child-starts))
                "the generated tree created exactly one Phase 2 child tick")
            (is (= "phase-2-v1" (:value phase2-write))
                "the Phase 2 leaf's durable write proves that the generated tree executed")))))))
