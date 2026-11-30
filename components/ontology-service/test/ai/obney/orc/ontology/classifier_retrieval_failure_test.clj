(ns ai.obney.orc.ontology.classifier-retrieval-failure-test
  "When description search fails because its retrieval signal fails, classification defers: the
   outcome is uncertain, nothing is assigned or minted, and the result names the failed signal
   and its cause. Any other failure still throws. Derived from DeferralIsVisible."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.ontology.late-interaction :as li]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing use-fixtures]]))

(use-fixtures :each
  (fn [t]
    (with-redefs [logic/default-domain-family-parent-fn (fn [_ctx _id] nil)
                  logic/default-domain-families-fn (fn [_ctx] [])]
      (t))))

(defn- query-fails
  "A late-interaction model that indexes documents and fails to encode any query."
  []
  (reify li/LateInteractionModel
    (model-id [_] "query-fails")
    (encode-documents [_ texts] (mapv (fn [_] [{:rows [(float-array [1.0 0.0])] :skip (boolean-array [false])}]) texts))
    (encode-query [_ _] (throw (ex-info "the query encoder is down" {})))))

(defn- temp-root []
  (.toFile (java.nio.file.Files/createTempDirectory "classifier-retrieval-failure-" (make-array java.nio.file.attribute.FileAttribute 0))))

(defn- failing-ctx []
  (parity/fresh-ctx {:ontology/store-id (parity/id 7)
                     :ontology/index-store (index-store/directory-index-store (temp-root))
                     :ontology/indexes {ontology/description-index-id (ontology/description-index-definition (query-fails))}}))

(defmacro ^:private with-ctx [[sym ctx-form] & body]
  `(let [~sym ~ctx-form] (try ~@body (finally (parity/stop-ctx ~sym)))))

(defn- record-tree-class! [ctx summary]
  (let [result (cp/process-command
                (assoc ctx :command {:command/name :living-description/record-tree-class-description
                                     :command/id (random-uuid) :command/timestamp (time/now)
                                     :target-id (random-uuid)
                                     :body {:capabilities ["a capability"] :strengths [] :weaknesses []
                                            :representative-uses ["a use"] :avoid-when ["the task is unrelated"]
                                            :summary summary :version 1 :consolidated-from-event-count 0}}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "description rejected" {:result result})))))

(deftest a-failed-retrieval-signal-defers-the-structural-classification
  (with-ctx [ctx (failing-ctx)]
    (record-tree-class! ctx "reconciles supplier payments against a bank statement")
    (let [result (ontology/classify-task ctx {:task-signature "reconcile the supplier payments" :threshold 0.7 :walk-down? false})]
      (is (= :uncertain (:outcome result)))
      (is (nil? (:assigned-tree-id result)) "nothing is assigned")
      (is (false? (:was-fresh-mint? result)) "nothing is minted")
      (is (= :late-interaction (get-in result [:retrieval-failure :signal])) "the result names the failed signal")
      (is (re-find #"query encoder is down" (str (get-in result [:retrieval-failure :message]))) "and its cause"))))

(deftest a-failed-retrieval-signal-defers-the-behavioral-classification
  (with-ctx [ctx (failing-ctx)]
    (record-tree-class! ctx "reconciles supplier payments against a bank statement")
    (let [result (ontology/classify-behaviors ctx {:task-signature "reconcile the supplier payments" :threshold 0.6 :top-n 5})]
      (is (= :uncertain (:outcome result)))
      (is (= [] (vec (:behaviors result))))
      (is (= :late-interaction (get-in result [:retrieval-failure :signal]))))))

(deftest any-other-failure-still-throws
  (with-ctx [ctx (failing-ctx)]
    (with-redefs [logic/search-descriptions (fn [& _] (throw (IllegalStateException. "a defect in the classifier")))]
      (is (thrown-with-msg? IllegalStateException #"a defect"
                            (ontology/classify-task ctx {:task-signature "reconcile the supplier payments" :threshold 0.7 :walk-down? false}))
          "only a failed retrieval signal defers"))))
