(ns ai.obney.orc.ontology.domain-family-read-failure-test
  "The reranker sees the tenant's domain-family labels. When reading those
   families fails, the rerank still runs with no labels, as it always has, and
   the failure is logged, naming its error, as a failed rerank is. A failed
   read never passes for a tenant with no families without a trace."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.test-helpers :as th]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [com.brunobonacci.mulog.core :as mulog-core]
            [clojure.test :refer [deftest is testing]]))

(deftest a-failed-family-read-is-logged-and-the-rerank-runs-without-labels
  (th/with-test-context [base]
    (let [ctx (assoc base :command-registry (cp/global-command-registry))
          captured (atom nil)
          logs (atom [])
          candidate {:content "x" :score 0.8 :rank 1 :document-id "a"
                     :document-metadata {:granularity :tree-class :target-id (str (random-uuid))
                                         :confidence 0.9 :last-update "2026"}}]
      (with-redefs [logic/existing-domain-families (fn [_] (throw (ex-info "the family read is down" {})))
                    logic/reranker-rerank! (fn [_ opts]
                                             (reset! captured opts)
                                             [{:document-id "a" :reasoning "fits" :fitness-score 0.8}])
                    mulog-core/log* (fn [_logger event-name pairs]
                                      (swap! logs conj {:event event-name :pairs (apply hash-map pairs)}))]
        (let [results (#'queries/apply-rerank ctx [candidate] "intent" "the query" 5 nil)
              failure (first (filter #(= :ai.obney.orc.ontology.interface/domain-families-read-failed (:event %)) @logs))]
          (testing "the rerank runs as before"
            (is (= [] (:existing-domain-labels @captured)) "with no labels")
            (is (= ["a"] (mapv :document-id results)) "and its results return"))
          (testing "the failure is logged"
            (is (some? failure) "under :ai.obney.orc.ontology.interface/domain-families-read-failed")
            (is (= "the family read is down" (get-in failure [:pairs :error])) "naming the error")
            (is (= "the query" (get-in failure [:pairs :query])) "and the query")))))))
