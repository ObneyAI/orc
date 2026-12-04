(ns ai.obney.orc.orc-service.repl-researcher-context-test
  "D5 — `:context` is retired as an author-written node key.

   A node definition that still carries `:context`, or that tries to set the
   internal runtime key `:orc.runtime/classification`, builds a node that has
   neither. Persisted `:sheet/node-context-set` events stay readable and are
   ignored."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [ai.obney.orc.orc-service.core.commands :as service-commands]
            [ai.obney.orc.orc-service.core.logic :as service-logic]))

(defn- researcher-workflow []
  (service-logic/workflow "rlm-context-retired"
    (service-logic/dsl-blackboard {:document :string :summary :string})
    (service-logic/repl-researcher "researcher"
      :model "google/gemini-2.5-flash"
      :instruction "Summarize the document."
      :reads [:document]
      :writes [:summary]
      :rlm true)))

(defn- researcher-of [ctx sheet-id]
  (some (fn [n] (when (= :repl-researcher (:type n)) n))
        (rm/get-nodes-for-sheet ctx sheet-id)))

(deftest authored-context-is-not-persisted-by-the-build-path
  (testing "A researcher definition carrying the legacy :context keys builds a node without :context"
    (h/with-test-context [ctx]
      (let [wf (update (researcher-workflow) :root-node assoc
                       :context {:problem-type "problem:Extraction"
                                 :tree-id (random-uuid)
                                 :self-learning? true
                                 :include-patterns true
                                 :include-failures true})
            sheet-id (service-commands/build-workflow! ctx wf)
            researcher (researcher-of ctx sheet-id)]
        (is (some? researcher))
        (is (not (contains? researcher :context)))
        (is (empty? (into [] (es/read (:event-store ctx)
                                      {:tenant-id (:tenant-id ctx)
                                       :types #{:sheet/node-context-set}}))))))))

(deftest the-dsl-no-longer-accepts-context
  (testing "repl-researcher and llm drop :context at authoring time"
    (is (not (contains? (service-logic/repl-researcher "r" :model "m"
                                                       :instruction "i" :context {:tree-id 1})
                        :context)))
    (is (not (contains? (service-logic/llm "l" :model "m" :instruction "i"
                                           :context {:tree-id 1})
                        :context)))))

(deftest authored-runtime-classification-key-is-stripped-at-build-time
  (testing "An authored :orc.runtime/classification never reaches the built node"
    (h/with-test-context [ctx]
      (let [wf (update (researcher-workflow) :root-node assoc
                       :orc.runtime/classification
                       {:tree-id (random-uuid)
                        :r05-classifier {:structural {:assigned-tree-id (random-uuid)}}})
            sheet-id (service-commands/build-workflow! ctx wf)
            researcher (researcher-of ctx sheet-id)]
        (is (some? researcher))
        (is (not (contains? researcher :orc.runtime/classification)))
        (is (not (contains? researcher :context)))))))

(deftest legacy-node-context-set-events-replay-without-effect
  (testing "A persisted :sheet/node-context-set event stays readable and is ignored"
    (h/with-test-context [ctx]
      (let [sheet-id (service-commands/build-workflow! ctx (researcher-workflow))
            node-id (:id (researcher-of ctx sheet-id))]
        (es/append (:event-store ctx)
                   {:tenant-id (:tenant-id ctx)
                    :events [(es/->event
                              {:type :sheet/node-context-set
                               :tags #{[:sheet sheet-id] [:node node-id]}
                               :body {:sheet-id sheet-id
                                      :node-id node-id
                                      :context {:tree-id (random-uuid)
                                                :self-learning? true}}})]})
        (let [researcher (researcher-of ctx sheet-id)]
          (is (= node-id (:id researcher)))
          (is (not (contains? researcher :context)))
          (is (not (contains? researcher :orc.runtime/classification))))))))
