(ns ai.obney.orc.ontology.ev9d-automatic-close-after-question-close-fence-regression-test
  "DET-E2E-221 public Grain tracer for the automatic-Close fence.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9c-close-requires-exhausted-latest-catalog-regression-test
             :as exhausted]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Exactly one obligation is propagated by this tracer:
;; - rule-failure.CloseUnanswerableQuestion.9
;;
;; Review success, automatic-Close success, replay, concurrency mechanics and
;; every other Close guard retain their independently accepted ownership.

(def automatic-close-event
  :ontology/competency-question-unanswerable-recorded)

(def review-close-event
  :ontology/competency-question-unanswerable-review-decision-recorded)

(defn- one-matching [pred values]
  (let [matches (filterv pred values)]
    (when (= 1 (count matches))
      (first matches))))

(defn- rebuilt-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events) run-id)))

(defn- projected-question [questions question-id]
  (one-matching #(= question-id (:question-id %)) questions))

(defn- settle-review-close! [ctx run-id question-id]
  (h/settle-until!
   (fn []
     (let [detail (ontology/get-evolution-competency-question
                   ctx run-id question-id)
           listed (projected-question
                   (ontology/get-evolution-competency-questions ctx run-id)
                   question-id)
           nested (projected-question
                   (:questions (ontology/get-evolver-run ctx run-id))
                   question-id)]
       (every? #(and (false? (:answerable-by-landed-graph %))
                     (= 1 (count (:review-decisions %))))
               [detail listed nested])))
   :timeout-ms 5000))

(defn- settle-focal-traces! [ctx trace-ids]
  (h/settle-until!
   (fn []
     (let [events (h/read-all-events ctx)]
       (every?
        (fn [trace-id]
          (and (some #(and (= :sheet/execution-traced (:event/type %))
                           (contains? (:event/tags %) [:trace trace-id]))
                     events)
               (= :completed (:status (orc/get-tick ctx trace-id)))))
        trace-ids)))
   :timeout-ms 5000))

(defn- stable-state [ctx run-id question-id]
  (let [events (vec (h/read-all-events ctx))
        domain-events (filterv #(= "ontology"
                                    (namespace (:event/type %)))
                               events)
        event-by-id (into {} (map (juxt :event/id identity)) events)
        domain-transactions
        (filterv
         (fn [tx]
           (and (= :grain/tx (:event/type tx))
                (or (empty? (:event-ids tx))
                    (some #(= "ontology"
                              (namespace (:event/type (event-by-id %))))
                          (:event-ids tx)))))
         events)
        question (ontology/get-evolution-competency-question
                  ctx run-id question-id)
        trace-ids (into [] (keep :execution-trace) (:interventions question))]
    ;; ORC's trace assembler may still append sheet telemetry after a completed
    ;; public execution. Preserve the complete raw ontology history plus every
    ;; transaction owning ontology facts (and every empty transaction); only
    ;; transaction envelopes whose complete cause set is non-domain ORC
    ;; telemetry are excluded. Tick projections below independently cover the
    ;; relevant ORC executions.
    {:events domain-events
     :transactions domain-transactions
     :run (ontology/get-evolver-run ctx run-id)
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :question question
     :rebuilt-question (rebuilt-question events run-id question-id)
     :evaluations (:evaluations question)
     :catalogs (:producer-catalogs question)
     :producers (:producers question)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :intake (ontology/get-producer-input-intake-failures ctx run-id)
     :ticks (into {}
                  (map (fn [trace-id]
                         [trace-id (orc/get-tick ctx trace-id)]))
                  trace-ids)}))

(defn- review-close! [ctx seed ontology-id run-id question-id]
  (let [reviewer-id (ownership/stable-uuid [seed :reviewer])]
    (ontology/declare-competency-question-unanswerable!
     (assoc ctx
            :reviewer-id reviewer-id
            :ontology-review-authorized?
            (fn [request]
              (= {:tenant-id (:tenant-id ctx)
                  :reviewer-id reviewer-id
                  :ontology-id ontology-id
                  :run-id run-id
                  :question-id question-id
                  :action :ontology/declare-competency-question-unanswerable}
                 request))
            :ontology/question-review-now
            (constantly "2051-02-03T04:05:06Z"))
     {:command/id (ownership/stable-uuid [seed :review-decision])
      :run-id run-id
      :question-id question-id
      :reason "Review closes the Question after automatic Close selected it."})))

(deftest review-closure-fences-direct-and-stale-automatic-close
  (testing "Review lands after lawful selection; neither later Close may append"
    (h/with-async-test-context [ctx]
      (let [stale-seed "ev9d-automatic-close-after-review"
            callback (atom nil)
            callback-calls (atom 0)
            stale
            (exhausted/run-journey!
             ctx stale-seed 4
             (fn [{:keys [ctx ontology-id run-id question-id]}]
               (swap! callback-calls inc)
               (let [before-review (stable-state ctx run-id question-id)
                     review-result
                     (review-close! ctx stale-seed ontology-id run-id question-id)
                     _ (settle-review-close! ctx run-id question-id)
                     _ (settle-focal-traces!
                        ctx (concat
                             (keep :execution-trace
                                   (get-in before-review
                                           [:question :interventions]))
                             (keep :execution-trace
                                   (get-in before-review
                                           [:question :evaluations]))))
                     after-review (stable-state ctx run-id question-id)
                     direct-seam-calls (atom 0)
                     direct-result
                     (ontology/close-unanswerable-competency-question!
                      (assoc ctx :ontology/before-unanswerable-close-append!
                             #(swap! direct-seam-calls inc))
                      {:command/id (ownership/stable-uuid
                                    [stale-seed :direct-close])
                       :run-id run-id
                       :question-id question-id
                       :intervention-id
                       (get-in before-review
                               [:question :interventions 3 :intervention-id])})
                     after-direct (stable-state ctx run-id question-id)]
                 (reset! callback
                         {:before-review before-review
                          :review-result review-result
                          :after-review after-review
                          :direct-result direct-result
                          :direct-seam-calls @direct-seam-calls
                          :after-direct after-direct}))))
            stale-after (stable-state ctx (:run-id stale) (:question-id stale))
            control (exhausted/run-journey!
                     ctx "ev9d-automatic-close-open-control" 4)
            {:keys [before-review review-result after-review direct-result
                    direct-seam-calls after-direct]}
            @callback
            stale-close-events
            (filterv #(and (= automatic-close-event (:event/type %))
                           (= (:run-id stale) (:run-id %))
                           (= (:question-id stale) (:question-id %)))
                     (:events stale-after))
            stale-review-events
            (filterv #(and (= review-close-event (:event/type %))
                           (= (:run-id stale) (:run-id %))
                           (= (:question-id stale) (:question-id %)))
                     (:events stale-after))
            review-event-ids (set (map :event/id (:events after-review)))
            review-transaction-ids
            (set (map :event/id (:transactions after-review)))
            stale-appended-events
            (filterv #(not (contains? review-event-ids (:event/id %)))
                     (:events stale-after))
            stale-appended-domain-transactions
            (filterv #(not (contains? review-transaction-ids (:event/id %)))
                     (:transactions stale-after))]
        ;; This is the exact otherwise-lawful four-Producer automatic-Close
        ;; boundary. The injected callback is reached only after selection.
        (is (some? before-review) "the actual pre-append seam must be reached")
        (is (= 1 @callback-calls)
            "the lawful outer Close must reach its pre-append seam exactly once")
        (is (= 4 (count (:active-producers stale))))
        (is (= [:remodel-and-extract :extract-under-revision
                :reconcile-attributed-inputs :apply-axioms]
               (mapv :producer-kind (:active-producers stale))))
        (is (= 4 (count (set (map :producer-id
                                  (:active-producers stale))))))
        (is (every? #(= :success (:status %)) (:focal-results stale)))
        (is (= [4 4 4]
               (mapv #(count (% stale))
                     [:focal-results :evaluation-results
                      :completion-results])))
        (is (every? #(nil? (::anom/category (:reconciled %)))
                    (:evaluation-results stale))
            (pr-str (:evaluation-results stale)))
        (is (every? #(nil? (::anom/category %))
                    (:completion-results stale))
            (pr-str (:completion-results stale)))
        (is (= {:completed 4}
               (frequencies (map :status (:latest-producers stale)))))
        (is (not-any? #(= :claimed (:status %))
                      (get-in before-review [:question :producers])))
        (is (empty? (:intake before-review)))
        (is (nil? (get-in before-review
                          [:question :answerable-by-landed-graph])))

        ;; Review is only the competing closure mechanism. The obligation here
        ;; begins once its immutable fact has landed.
        (is (nil? (::anom/category review-result)) (pr-str review-result))
        (is (= false (:answerable-by-landed-graph review-result)))
        (is (= 1 (count (filter #(= review-close-event (:event/type %))
                                (:events after-review)))))
        (is (= false
               (get-in after-review [:question :answerable-by-landed-graph])
               (get-in after-review
                       [:rebuilt-question :answerable-by-landed-graph])))

        ;; A direct post-Review Close rejects before its mutable append seam and
        ;; cannot add either a Close fact or its Grain transaction.
        (is (= ::anom/conflict (::anom/category direct-result))
            (pr-str direct-result))
        (is (zero? direct-seam-calls))
        (is (= after-review after-direct)
            "direct post-close rejection preserves raw and every projected view")

        ;; The outer Close selected the open snapshot before Review. Its stale
        ;; CAS must lose to that exact run/Question closure fact.
        (is (= ::anom/conflict (::anom/category (:result stale)))
            (pr-str (:result stale)))
        (is (and (empty? stale-appended-events)
                 (empty? stale-appended-domain-transactions))
            (pr-str {:events
                     (mapv #(select-keys % [:event/id :event/type])
                           stale-appended-events)
                     :transactions stale-appended-domain-transactions}))
        (doseq [view [:events :run :questions :question :rebuilt-question
                      :evaluations :catalogs :producers :reservations :intake
                      :ticks]]
          (is (= (get after-review view) (get stale-after view))
              (str "stale Close preserves the " (name view) " view")))
        (is (empty? stale-close-events))
        (is (= 1 (count stale-review-events)))
        (is (= false
               (get-in stale-after [:question :answerable-by-landed-graph])))

        ;; The equivalent open four-Producer public journey remains closable.
        (is (nil? (::anom/category (:result control)))
            (pr-str (:result control)))
        (is (= 1 (count (:close-events control))))
        (is (= false
               (get-in control [:after :question
                                :answerable-by-landed-graph])))
        (is (= (get-in control [:after :question])
               (rebuilt-question (get-in control [:after :events])
                                 (:run-id control)
                                 (:question-id control))))))))
