(ns ai.obney.orc.ontology.ev9d-intervention-start-after-question-close-fence-regression-test
  "DET-E2E-219 public Grain tracer for the closed-Question Start fence."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-integrity-regression-test
             :as integrity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.time Instant)
           (java.util.concurrent CountDownLatch TimeUnit)))

;; Propagated obligation:
;; - rule-failure.StartCompetencyQuestionIntervention.3
;;
;; Review success, Start success, automatic Close success, every other Start
;; guard, and the later Evaluate/Close fences receive no credit here.

(defn- events-of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- one-matching [pred values]
  (let [matches (filterv pred values)]
    (when (= 1 (count matches)) (first matches))))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- prepare-start! [ctx scenario focal seed]
  (is (.await ^CountDownLatch (:entered focal) 5 TimeUnit/SECONDS)
      "the exact focal child must be durably running")
  (let [reservation-id (ownership/stable-uuid [seed :reservation])
        reservation
        (ontology/reserve-evolution-budget!
         ctx {:command/id reservation-id
              :run-id (:run-id scenario)
              :dimension :cq-interventions
              :amount 1
              :execution-trace-id (:tick-id focal)})
        question
        (ontology/get-evolution-competency-question
         ctx (:run-id scenario) (get-in scenario [:question :question-id]))
        producer (first (get-in question
                                [:evaluations 0 :producer-catalog :producers]))
        command {:command/id (ownership/stable-uuid [seed :start])
                 :run-id (:run-id scenario)
                 :question-id (:question-id question)
                 :producer-id (:producer-id producer)
                 :reservation-id reservation-id
                 :execution-trace-id (:tick-id focal)}]
    (is (nil? (::anom/category reservation)) (pr-str reservation))
    (is (= :running (:lifecycle
                     (ontology/get-evolver-run ctx (:run-id scenario)))))
    (is (= :running (:status (orc/get-tick ctx (:tick-id focal)))))
    (is (= (get-in scenario [:run :execution-trace-id])
           (:parent-tick-id (orc/get-tick ctx (:tick-id focal)))))
    (is (= :available (:status producer)))
    (is (not= false (:answerable-by-landed-graph question)))
    (is (empty? (:interventions question)))
    (is (= {:run-id (:run-id scenario)
            :dimension :cq-interventions
            :amount 1
            :execution-trace-id (:tick-id focal)}
           (select-keys reservation
                        [:run-id :dimension :amount :execution-trace-id])))
    {:command command
     :question question
     :producer producer
     :reservation reservation
     :focal-tick (orc/get-tick ctx (:tick-id focal))}))

(defn- stable-start-state [ctx scenario focal]
  (let [run-id (:run-id scenario)
        question-id (get-in scenario [:question :question-id])
        events (h/read-all-events ctx)
        question (ontology/get-evolution-competency-question
                  ctx run-id question-id)]
    {:events events
     :run (ontology/get-evolver-run ctx run-id)
     :question question
     :questions (ontology/get-evolution-competency-questions ctx run-id)
     :rebuilt-question (replay-question events run-id question-id)
     :catalogs (:producer-catalogs question)
     :producers (:producers question)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :focal-ticks (mapv #(orc/get-tick ctx (:tick-id %)) focal)}))

(deftest closed-question-fences-direct-and-stale-intervention-starts
  (testing "Review closure invalidates both a fresh Start and a stale pre-close selection"
    (h/with-async-test-context [ctx]
      (let [closed-seed "ev9d-start-after-question-close"
            control-seed "ev9d-start-open-control"
            closed-scenario (#'integrity/setup-start-scenario! ctx closed-seed)
            closed-focal-1
            (#'integrity/start-held-focal-child!
             ctx closed-scenario (str closed-seed "-stale"))
            closed-focal-2
            (#'integrity/start-held-focal-child!
             ctx closed-scenario (str closed-seed "-direct"))
            control-scenario (#'integrity/setup-start-scenario! ctx control-seed)
            control-focal
            (#'integrity/start-held-focal-child! ctx control-scenario control-seed)]
        (try
          (let [stale (prepare-start! ctx closed-scenario closed-focal-1
                                      (str closed-seed "-stale"))
                direct (prepare-start! ctx closed-scenario closed-focal-2
                                       (str closed-seed "-direct"))
                control (prepare-start! ctx control-scenario control-focal
                                        control-seed)
                command-entered (CountDownLatch. 1)
                command-release (CountDownLatch. 1)
                stale-append-calls (atom 0)
                stale-clock-calls (atom 0)
                stale-call
                (future
                  (ontology/start-competency-question-intervention!
                   (assoc ctx
                          :ontology/before-intervention-start-append!
                          (fn []
                            (swap! stale-append-calls inc)
                            (.countDown command-entered)
                            (.await command-release 30 TimeUnit/SECONDS))
                          :ontology/intervention-start-now
                          #(do (swap! stale-clock-calls inc)
                               (Instant/parse "2042-09-21T01:02:03Z")))
                   (:command stale)))]
            (try
              (is (.await command-entered 5 TimeUnit/SECONDS)
                  "Start must pause after selecting the open state and before Grain CAS")
              (let [run-id (:run-id closed-scenario)
                    question-id (get-in closed-scenario
                                        [:question :question-id])
                    ontology-id (:ontology-id closed-scenario)
                    reviewer-id
                    (ownership/stable-uuid [closed-seed :reviewer])
                    authorization-requests (atom [])
                    review-result
                    (ontology/declare-competency-question-unanswerable!
                     (assoc ctx
                            :reviewer-id reviewer-id
                            :ontology-review-authorized?
                            (fn [request]
                              (swap! authorization-requests conj request)
                              (= {:tenant-id (:tenant-id ctx)
                                  :reviewer-id reviewer-id
                                  :ontology-id ontology-id
                                  :run-id run-id
                                  :question-id question-id
                                  :action
                                  :ontology/declare-competency-question-unanswerable}
                                 request))
                            :ontology/question-review-now
                            (constantly "2042-09-20T01:02:03Z"))
                     {:command/id
                      (ownership/stable-uuid [closed-seed :review-decision])
                      :run-id run-id
                      :question-id question-id
                      :reason "Authorized Review closes this Question."})]
                (is (nil? (::anom/category review-result))
                    (pr-str review-result))
                (is (= false (:answerable-by-landed-graph review-result)))
                (is (= 1 (count @authorization-requests)))
                (is (h/settle-until!
                     #(false?
                       (:answerable-by-landed-graph
                        (ontology/get-evolution-competency-question
                         ctx run-id question-id)))
                     :timeout-ms 5000))

                (let [closed-baseline
                      (stable-start-state
                       ctx closed-scenario [closed-focal-1 closed-focal-2])
                      direct-append-calls (atom 0)
                      direct-clock-calls (atom 0)
                      direct-result
                      (ontology/start-competency-question-intervention!
                       (assoc ctx
                              :ontology/before-intervention-start-append!
                              #(swap! direct-append-calls inc)
                              :ontology/intervention-start-now
                              #(do (swap! direct-clock-calls inc)
                                   (Instant/parse "2042-09-22T01:02:03Z")))
                       (:command direct))
                      after-direct
                      (stable-start-state
                       ctx closed-scenario [closed-focal-1 closed-focal-2])]
                  (is (= ::anom/conflict (::anom/category direct-result))
                      (pr-str direct-result))
                  (is (= "Intervention start facts are not currently eligible"
                         (::anom/message direct-result)))
                  (is (= 0 @direct-append-calls))
                  (is (= 0 @direct-clock-calls))
                  (is (= closed-baseline after-direct)
                      "the direct post-close rejection appends no event or transaction and changes no view")

                  (.countDown command-release)
                  (let [stale-result (deref stale-call 10000 ::stale-timeout)
                        after-stale
                        (stable-start-state
                         ctx closed-scenario [closed-focal-1 closed-focal-2])]
                    (is (= ::anom/conflict (::anom/category stale-result))
                        (str "a stale open snapshot must lose CAS after Review closure: "
                             (pr-str stale-result)))
                    (is (= 1 @stale-append-calls)
                        "the stale command reached exactly one injected pre-append seam")
                    (is (= 1 @stale-clock-calls)
                        "the candidate timestamp was allocated once before the CAS loss")
                    (is (= closed-baseline after-stale)
                        "CAS loss preserves raw/run/Question/catalog/Producer/reservation/tick/nested/rebuilt state")
                    (is (empty?
                         (events-of-type
                          (:events after-stale)
                          :ontology/competency-question-intervention-started)))
                    (is (empty? (:interventions (:question after-stale))))
                    (is (every? #(= :available (:status %))
                                (:producers after-stale)))
                    (is (= false
                           (:answerable-by-landed-graph
                            (:question after-stale))
                           (:answerable-by-landed-graph
                            (:rebuilt-question after-stale)))))))

              ;; The paired open control differs only by closure state and IDs;
              ;; every Start relationship is prepared through the same public
              ;; fixtures, reservation and running-child boundary.
              (let [control-before
                    (stable-start-state ctx control-scenario [control-focal])
                    control-result
                    (ontology/start-competency-question-intervention!
                     (assoc ctx :ontology/intervention-start-now
                            (constantly
                             (Instant/parse "2042-09-23T01:02:03Z")))
                     (:command control))]
                (is (nil? (::anom/category control-result))
                    (pr-str control-result))
                (is (= 1
                       (count
                        (filterv
                         #(and (= :ontology/competency-question-intervention-started
                                  (:event/type %))
                               (= (:run-id control-scenario) (:run-id %)))
                         (h/read-all-events ctx)))))
                (is (= 1
                       (count
                        (:interventions
                         (ontology/get-evolution-competency-question
                          ctx (:run-id control-scenario)
                          (get-in control-scenario
                                  [:question :question-id]))))))
                (is (= :available
                       (get-in control-before
                               [:question :evaluations 0 :producer-catalog
                                :producers 0 :status])))
                (is (not= false
                          (get-in control-before
                                  [:question :answerable-by-landed-graph]))))
              (finally
                (.countDown command-release))))
          (finally
            (#'integrity/release-held-focal-child! closed-focal-1)
            (#'integrity/release-held-focal-child! closed-focal-2)
            (#'integrity/release-held-focal-child! control-focal)
            (ownership/release-run! closed-scenario)
            (ownership/release-run! control-scenario)))))))
