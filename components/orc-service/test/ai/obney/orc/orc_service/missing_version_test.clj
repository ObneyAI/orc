(ns ai.obney.orc.orc-service.missing-version-test
  "RejectRunForMissingVersion (specs/orc-service.allium): a requested version
   that does not exist is refused, naming the version; the draft never runs in
   its place."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.commands :as commands]))

(def runs (atom 0))
(defn draft-fn [_] (swap! runs inc) {:a "ran"})

(defn- build-and-publish! [ctx workflow-name]
  (let [sheet-id (sheet/build-workflow!
                  ctx (sheet/workflow workflow-name
                        (sheet/blackboard {:q :string :a :string})
                        (sheet/code "c" :fn "ai.obney.orc.orc-service.missing-version-test/draft-fn"
                                    :reads [:q] :writes [:a])))]
    (h/run-and-apply! ctx (h/make-publish-version-command sheet-id))
    sheet-id))

(defn- started-ticks [ctx]
  (count (into [] (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx) :types #{:sheet/tree-tick-started}}))))

(deftest a-missing-requested-version-is-refused-naming-the-version
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build-and-publish! ctx "missing-version")
          result (sheet/execute ctx sheet-id {:q "x"} :use-version 99 :timeout-ms 8000)]
      (is (= :failure (:status result)) (pr-str (select-keys result [:status :error :outputs])))
      (is (str/includes? (str (:error result)) "99") (pr-str (:error result)))
      (is (= :missing-version (:reason result)) (pr-str (select-keys result [:status :reason :error])))
      (is (nil? (:outputs result)))
      (is (zero? @runs) "the draft did not run")
      (is (zero? (started-ticks ctx)) "nothing was started"))))

(deftest the-execution-snapshot-names-the-missing-version-in-a-not-found-anomaly
  (h/with-async-test-context [ctx]
    (let [sheet-id (build-and-publish! ctx "missing-version-snapshot")
          snapshot (commands/build-execution-snapshot ctx sheet-id :use-version 99)]
      (is (= :cognitect.anomalies/not-found (:cognitect.anomalies/category snapshot)))
      (is (str/includes? (str (:cognitect.anomalies/message snapshot)) "99"))
      (is (= :missing-version (:reason snapshot))))))

(deftest an-existing-version-and-no-version-behave-as-before
  (reset! runs 0)
  (h/with-async-test-context [ctx]
    (let [sheet-id (build-and-publish! ctx "existing-version")
          pinned (sheet/execute ctx sheet-id {:q "x"} :use-version 1 :timeout-ms 8000)
          unpinned (sheet/execute ctx sheet-id {:q "x"} :timeout-ms 8000)]
      (is (= :success (:status pinned)) (pr-str (select-keys pinned [:status :error])))
      (is (= 1 (:executed-version pinned)))
      (is (= :success (:status unpinned)))
      (is (= 2 @runs)))))
