(ns ai.obney.orc.orc-service.result-read-test
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(defn increment-value [{:keys [inputs]}]
  {:counter (str (inc (parse-long (:counter inputs))))})

(defn workflow []
  (sheet/workflow "result-read"
    (sheet/blackboard {:counter :string :seed :string})
    (apply sheet/sequence "main"
           (for [i (range 4)]
             (sheet/code (str "increment-" i)
               :fn "ai.obney.orc.orc-service.result-read-test/increment-value"
               :reads [:counter] :writes [:counter])))))

(deftest result-recovery-reads-one-write-stream
  (h/with-async-test-context [ctx]
    (let [sid (sheet/build-workflow! ctx (workflow))
          result (sheet/execute ctx sid {:counter "0" :seed "unchanged"} :return-references? true)
          tid (:trace-id result)
          reader (Thread/currentThread)
          read! es/read
          queries (atom [])
          recovered (with-redefs [es/read (fn [store q]
                                            (when (and (= reader (Thread/currentThread))
                                                       (= #{[:tick tid]} (:tags q))
                                                       (= #{:sheet/execution-value-written
                                                            :sheet/execution-value-referenced}
                                                          (:types q)))
                                              (swap! queries conj q))
                                            (read! store q))]
                      (sheet/get-execution-result ctx tid))
          latest (last (filter #(and (= :sheet/execution-value-written (:event/type %))
                                     (= :counter (:key %)))
                               (h/read-tick-events ctx tid)))]
      (is (= :success (:status recovered) (:status result)))
      (is (= {:counter "4" :seed "unchanged"} (:outputs recovered) (:outputs result)))
      (is (= (:output-sources result) (:output-sources recovered)))
      (is (uuid? (:event/id latest)))
      (is (= (:event/id latest) (get-in recovered [:output-sources :counter :event-id])))
      (is (= 1 (count @queries))))))
