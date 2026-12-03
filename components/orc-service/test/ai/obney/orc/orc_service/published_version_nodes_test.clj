(ns ai.obney.orc.orc-service.published-version-nodes-test
  "Running a published version does not change the draft's nodes: the node list
   of a sheet is its draft's nodes, each with a type and a name, and a version
   run neither adds entries to it nor moves a draft node's status."
  (:require [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(defn copy [{:keys [inputs]}] {:answer (:question inputs)})

(defn- workflow []
  (sheet/workflow (str "published-version-nodes-" (random-uuid))
    (sheet/blackboard {:question :string :answer :string})
    (sheet/sequence "root"
      (sheet/code "first" :fn "ai.obney.orc.orc-service.published-version-nodes-test/copy"
                  :reads [:question] :writes [:answer])
      (sheet/fallback "second"
        (sheet/code "inner" :fn "ai.obney.orc.orc-service.published-version-nodes-test/copy"
                    :reads [:question] :writes [:answer])))))

(defn- node-view [ctx sheet-id]
  (let [nodes (sheet/get-nodes-for-sheet ctx sheet-id)]
    {:count (count nodes)
     :ids (set (keep :id nodes))
     :statuses (into {} (map (juxt :name :status)) nodes)}))

(deftest running-a-published-version-leaves-the-drafts-nodes-as-they-were
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow! ctx (workflow))
          before (node-view ctx sheet-id)
          _ (h/run-and-apply! ctx (h/make-publish-version-command sheet-id))
          result (sheet/execute ctx sheet-id {:question "1"} :use-version 1)
          _ (h/settle-until! #(some? (:trace-id result)))
          _ (Thread/sleep 500)
          after (node-view ctx sheet-id)
          nodes (sheet/get-nodes-for-sheet ctx sheet-id)]
      (is (= :success (:status result)) (pr-str result))
      (is (= 4 (:count before)))
      (testing "the node list is exactly the draft's nodes"
        (is (= 4 (:count after)) (pr-str after))
        (is (= (:ids before) (:ids after)))
        (is (every? #(and (some? (:id %)) (some? (:type %)) (some? (:name %))) nodes)
            (pr-str nodes)))
      (testing "a version run does not move a draft node's status"
        (is (= (:statuses before) (:statuses after)))))))

(deftest a-draft-run-still-moves-the-drafts-statuses
  (h/with-async-test-context [ctx]
    (let [sheet-id (sheet/build-workflow! ctx (workflow))
          result (sheet/execute ctx sheet-id {:question "1"} :force-draft true)]
      (is (= :success (:status result)) (pr-str result))
      (is (h/settle-until!
            #(= :success (:status (first (filter (comp #{"first"} :name)
                                                 (sheet/get-nodes-for-sheet ctx sheet-id))))))
          "the draft's own node records the draft run's status"))))
