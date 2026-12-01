(ns ai.obney.orc.orc-service.node-entries-layers-test
  "Each layer that keeps entries that are not nodes out of a sheet's node list
   is guarded on its own: the reducer never creates one, and the readers drop
   one a cached projection already holds."
  (:require [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.read-models :as rm]
            [clojure.test :refer [deftest is]]))

(deftest the-reducer-only-updates-nodes-the-sheet-declares
  (let [declared (random-uuid)
        foreign (random-uuid)
        state {declared {:id declared :type :leaf :name "a" :status :idle}}
        folded (logic/nodes state
                            [{:event/type :sheet/node-execution-started :node-id foreign}
                             {:event/type :sheet/node-execution-completed :node-id foreign
                              :status :success}
                             {:event/type :sheet/node-execution-started :node-id declared}
                             {:event/type :sheet/node-execution-completed :node-id declared
                              :status :failure :error "x"}])]
    (is (= #{declared} (set (keys folded))))
    (is (= :failure (get-in folded [declared :status])))
    (is (= "x" (get-in folded [declared :last-error])))))

(deftest the-readers-drop-entries-a-cached-projection-already-holds
  (let [declared (random-uuid)
        phantom (random-uuid)
        cached {declared {:id declared :type :leaf :name "a" :status :idle}
                phantom {:status :success :last-error nil}}
        sheet-id (random-uuid)]
    (with-redefs [rmp/project (fn [& _] cached)]
      (is (= [declared] (mapv :id (rm/get-nodes-for-sheet {} sheet-id))))
      (is (= #{declared} (set (keys (rm/get-nodes-by-id {} sheet-id)))))
      (is (some? (rm/get-node {} sheet-id declared)))
      (is (nil? (rm/get-node {} sheet-id phantom))))))
