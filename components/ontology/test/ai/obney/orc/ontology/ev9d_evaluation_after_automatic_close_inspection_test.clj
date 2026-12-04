(ns ai.obney.orc.ontology.ev9d-evaluation-after-automatic-close-inspection-test
  "No-credit inspection probe for DET-E2E-220's automatic-Close CAS arm."
  (:require [ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test
             :as provenance]
            [ai.obney.orc.ontology.ev9a-catalog-behavior-snapshot-regression-test
             :as snapshot]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(defn- one-matching [pred values]
  (let [matches (filterv pred values)]
    (when (= 1 (count matches)) (first matches))))

(defn- evaluate! [ctx sheet ontology-id run-id question-id question-text
                  focal-trace-id seed ordinal]
  (let [trace-id (ownership/stable-uuid [seed :resulting-evaluation ordinal :trace])]
    (orc/execute ctx sheet
                 {:ontology-id ontology-id :question-text question-text}
                 :tick-id trace-id :parent-tick-id focal-trace-id)
    (ontology/reconcile-competency-question-evaluation!
     ctx
     {:command/id (ownership/stable-uuid [seed :resulting-evaluation ordinal :command])
      :run-id run-id :question-id question-id :execution-trace-id trace-id})))

(defn- close-by-review! [ctx seed scenario ontology-id]
  (let [run-id (:run-id scenario)
        question-id (get-in scenario [:question :question-id])
        reviewer-id (ownership/stable-uuid [seed :reviewer])]
    (ontology/declare-competency-question-unanswerable!
     (assoc ctx
            :reviewer-id reviewer-id
            :ontology-review-authorized?
            (fn [request]
              (= {:tenant-id (:tenant-id ctx) :reviewer-id reviewer-id
                  :ontology-id ontology-id :run-id run-id
                  :question-id question-id
                  :action :ontology/declare-competency-question-unanswerable}
                 request))
            :ontology/question-review-now
            (constantly "2045-07-08T09:10:11Z"))
     {:command/id (ownership/stable-uuid [seed :review-decision])
      :run-id run-id :question-id question-id
      :reason "Close only the unrelated run during target evaluation."})))

(deftest an-unrelated-run-close-does-not-invalidate-selected-evaluation
  (h/with-async-test-context [ctx]
    (let [target-seed "ev9d-evaluate-unrelated-close-target"
          target-fixture (ownership/publish-fixtures! ctx target-seed)
          target-ontology-id
          (:ontology-id
           (ontology/create-ontology!
            ctx {:command/id (ownership/stable-uuid [target-seed :ontology])
                 :name "EV-9D unrelated Close target" :scope :custom}))
          target (ownership/start-run! ctx target-fixture target-ontology-id
                                       target-seed)
          other-seed "ev9d-evaluate-unrelated-close-other"
          other-fixture (ownership/publish-fixtures! ctx other-seed)
          other-ontology-id
          (:ontology-id
           (ontology/create-ontology!
            ctx {:command/id (ownership/stable-uuid [other-seed :ontology])
                 :name "EV-9D unrelated Close other" :scope :custom}))
          other (ownership/start-run! ctx other-fixture other-ontology-id
                                      other-seed)]
      (try
        (let [prepared (snapshot/prepare-settled-evaluation!
                        ctx target-fixture target-ontology-id target-seed target)
              trace-id (:evaluation-trace prepared)
              entered (CountDownLatch. 1)
              release (CountDownLatch. 1)
              result
              (future
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx
                        :ontology/competency-question-producer-catalog-fn
                        provenance/canonical-catalog
                        :ontology/before-competency-question-evaluation-append!
                        (fn [] (.countDown entered)
                          (.await release 30 TimeUnit/SECONDS)))
                 {:command/id (ownership/stable-uuid [target-seed :command])
                  :run-id (:run-id target)
                  :question-id (get-in target [:question :question-id])
                  :execution-trace-id trace-id}))]
          (try
            (is (.await entered 10 TimeUnit/SECONDS))
            (let [close-result (close-by-review! ctx other-seed other
                                                 other-ontology-id)]
              (is (nil? (::anom/category close-result)) (pr-str close-result))
              (is (= false (:answerable-by-landed-graph close-result))))
            (.countDown release)
            (let [target-result (deref result 10000 ::timeout)
                  target-question
                  (ontology/get-evolution-competency-question
                   ctx (:run-id target) (get-in target [:question :question-id]))]
              (is (nil? (::anom/category target-result)) (pr-str target-result))
              (is (uuid? (:evaluation-id target-result)))
              (is (= 1 (count (:evaluations target-question))))
              (is (not= false (:answerable-by-landed-graph target-question))))
            (finally (.countDown release))))
        (finally
          (ownership/release-run! target)
          (ownership/release-run! other))))))

(deftest automatic-close-invalidates-a-selected-evaluation
  (h/with-async-test-context [ctx]
    (let [seed "ev9d-evaluate-after-automatic-close-inspection"
          fixture (ownership/publish-fixtures! ctx seed)
          ontology-id
          (:ontology-id
           (ontology/create-ontology!
            ctx {:command/id (ownership/stable-uuid [seed :ontology])
                 :name "EV-9D automatic Close evaluation inspection"
                 :scope :custom}))
          budget (update p5/budget :limits conj
                         {:dimension :cq-interventions :amount 4
                          :enforcement :enforced})
          scenario (ownership/start-run! ctx fixture ontology-id seed budget)]
      (try
        (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
        (let [run-id (:run-id scenario)
              run-trace-id (get-in scenario [:run :execution-trace-id])
              question-id (get-in scenario [:question :question-id])
              question-text (get-in scenario [:question :question])
              producers (get-in (ontology/get-evolution-competency-question
                                 ctx run-id question-id)
                                [:evaluations 0 :producer-catalog :producers])
              focal-sheet
              (orc/build-workflow!
               ctx
               (orc/workflow (str "ev9d/automatic-close/focal/" seed)
                 (orc/blackboard
                  {:evolution-run-id :uuid :question-id :uuid :producer-id :uuid
                   :budget-reservation-id :uuid :intervention-id :uuid
                   :intervention-started :boolean :focal-result :keyword})
                 (orc/sequence "start then finish"
                   (orc/code "reserve and start"
                     :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                     :reads [:evolution-run-id :question-id :producer-id]
                     :writes [:budget-reservation-id :intervention-id
                              :intervention-started])
                   (orc/code "finish"
                     :fn "ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test/finish-automatic-close-focal-work"
                     :reads [:intervention-started] :writes [:focal-result]))))
              _ (ownership/publish! ctx focal-sheet "EV-9D automatic Close inspection")
              focal-traces (mapv #(ownership/stable-uuid [seed :focal %])
                                 (range (count producers)))]
          (doseq [[producer trace-id] (map vector producers focal-traces)]
            (is (= :success
                   (:status
                    (orc/execute ctx focal-sheet
                                 {:evolution-run-id run-id
                                  :question-id question-id
                                  :producer-id (:producer-id producer)}
                                 :tick-id trace-id :parent-tick-id run-trace-id)))))
          (let [started (ontology/get-evolution-competency-question ctx run-id question-id)
                interventions (mapv #(one-matching
                                      (fn [row] (= % (:execution-trace row)))
                                      (:interventions started))
                                    focal-traces)
                evaluation-results
                (mapv (fn [ordinal trace-id]
                        (evaluate! ctx (:evaluation fixture) ontology-id
                                   run-id question-id question-text trace-id
                                   seed ordinal))
                      (range) focal-traces)]
            (is (every? #(nil? (::anom/category %)) evaluation-results)
                (pr-str evaluation-results))
            (doseq [[ordinal intervention trace-id]
                    (map vector (range) interventions focal-traces)]
              (is (nil?
                   (::anom/category
                    (ontology/complete-competency-question-intervention!
                     (assoc ctx :ontology/intervention-completion-now
                            (constantly
                             (java.time.Instant/parse
                              (format "2044-06-%02dT01:02:03Z" (+ 10 ordinal)))))
                     {:command/id (ownership/stable-uuid [seed :complete ordinal])
                      :run-id run-id :question-id question-id
                      :intervention-id (:intervention-id intervention)
                      :execution-trace-id trace-id})))))
            (let [stale-trace (ownership/stable-uuid [seed :stale-evaluation-trace])
                  _ (orc/execute ctx (:evaluation fixture)
                                 {:ontology-id ontology-id
                                  :question-text question-text}
                                 :tick-id stale-trace :parent-tick-id run-trace-id)
                  entered (CountDownLatch. 1)
                  release (CountDownLatch. 1)
                  stale
                  (future
                    (ontology/reconcile-competency-question-evaluation!
                     (assoc ctx
                            :ontology/before-competency-question-evaluation-append!
                            (fn [] (.countDown entered)
                              (.await release 30 TimeUnit/SECONDS)))
                     {:command/id (ownership/stable-uuid [seed :stale-command])
                      :run-id run-id :question-id question-id
                      :execution-trace-id stale-trace}))]
              (try
                (is (.await entered 10 TimeUnit/SECONDS))
                (let [before (h/read-all-events ctx)
                      close-result
                      (ontology/close-unanswerable-competency-question!
                       ctx {:command/id (ownership/stable-uuid [seed :close])
                            :run-id run-id :question-id question-id
                            :intervention-id (:intervention-id (peek interventions))})]
                  (is (nil? (::anom/category close-result)) (pr-str close-result))
                  (is (= false (:answerable-by-landed-graph close-result)))
                  (.countDown release)
                  (let [stale-result (deref stale 10000 ::timeout)
                        after (h/read-all-events ctx)
                        appended (filterv
                                  #(not (contains? (set (map :event/id before))
                                                   (:event/id %)))
                                  after)]
                    (is (= ::anom/conflict (::anom/category stale-result))
                        (pr-str stale-result))
                    (is (= 1 (count (filter
                                     #(= :ontology/competency-question-unanswerable-recorded
                                         (:event/type %))
                                     appended))))
                    (is (empty? (filter #(contains?
                                         #{:ontology/competency-question-evaluated
                                           :ontology/producer-input-frontier-recorded
                                           :ontology/competency-question-producer-catalog-recorded
                                           :ontology/competency-question-producer-recorded
                                           :ontology/competency-question-producer-excluded}
                                         (:event/type %))
                                       appended)))
                    (is (= false
                           (:answerable-by-landed-graph
                            (ontology/get-evolution-competency-question
                             ctx run-id question-id))))))
                (finally (.countDown release))))))
        (finally (ownership/release-run! scenario))))))
