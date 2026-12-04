(ns ai.obney.orc.ontology.ev9d-review-requires-nonblank-reason-regression-test
  "DET-E2E-210 public Grain tracer for the Question Review reason contract.

   Generated test contract: do not weaken it to make implementation pass."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

;; Sole Allium obligation propagated by this tracer:
;; - rule-failure.RecordCompetencyQuestionUnanswerableReviewDecision.2

(def review-event-type
  :ontology/competency-question-unanswerable-review-decision-recorded)

(defn- exactly-one [values]
  (when (= 1 (count values))
    (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- review-observation [ctx run-id question-id]
  (let [events (h/read-all-events ctx)]
    {:events events
     :question
     (ontology/get-evolution-competency-question ctx run-id question-id)
     :run (ontology/get-evolver-run ctx run-id)
     :reservations (ontology/get-budget-reservations ctx run-id)
     :replayed-question (replay-question events run-id question-id)}))

(deftest question-review-requires-a-nonblank-reason-before-authorization
  (testing "blank reasons are schema-invalid; one visible character is stored verbatim"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-requires-nonblank-reason"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D Review reason"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                reviewer-id (ownership/stable-uuid [seed :reviewer])
                decided-at "2041-09-14T11:12:13Z"
                authorization-calls (atom [])
                expected-request
                {:tenant-id (:tenant-id ctx)
                 :reviewer-id reviewer-id
                 :ontology-id ontology-id
                 :run-id run-id
                 :question-id question-id
                 :action :ontology/declare-competency-question-unanswerable}
                authorized-ctx
                (assoc ctx
                       :reviewer-id reviewer-id
                       :ontology-review-authorized?
                       (fn [request]
                         (swap! authorization-calls conj request)
                         (= expected-request request))
                       :ontology/question-review-now (constantly decided-at))
                baseline (review-observation ctx run-id question-id)
                question-before (:question baseline)
                command-base
                {:run-id run-id
                 :question-id question-id}
                invalid-commands
                [[:missing
                  (assoc command-base :command/id
                         (ownership/stable-uuid [seed :missing]))]
                 [:nil
                  (assoc command-base
                         :command/id (ownership/stable-uuid [seed :nil])
                         :reason nil)]
                 [:non-string
                  (assoc command-base
                         :command/id (ownership/stable-uuid [seed :non-string])
                         :reason 7)]
                 [:empty
                  (assoc command-base
                         :command/id (ownership/stable-uuid [seed :empty])
                         :reason "")]
                 [:ascii-whitespace
                  (assoc command-base
                         :command/id
                         (ownership/stable-uuid [seed :ascii-whitespace])
                         :reason " \t\r\n")]
                 [:no-break-space
                  (assoc command-base
                         :command/id
                         (ownership/stable-uuid [seed :no-break-space])
                         :reason "\u00a0")]
                 [:em-space
                  (assoc command-base
                         :command/id (ownership/stable-uuid [seed :em-space])
                         :reason "\u2003")]
                 [:ideographic-space
                  (assoc command-base
                         :command/id
                         (ownership/stable-uuid [seed :ideographic-space])
                         :reason "\u3000")]
                 [:mixed-whitespace
                  (assoc command-base
                         :command/id
                         (ownership/stable-uuid [seed :mixed-whitespace])
                         :reason "\u2003 \t\u3000")]
                 [:unknown-derived-field
                  (assoc command-base
                         :command/id
                         (ownership/stable-uuid [seed :unknown-derived-field])
                         :reason "x"
                         :trimmed-reason "x")]]
                rejected
                (mapv
                 (fn [[label command]]
                   [label
                    (ontology/declare-competency-question-unanswerable!
                     authorized-ctx command)])
                 invalid-commands)
                after-rejections
                (review-observation ctx run-id question-id)
                authorization-calls-after-rejections @authorization-calls

                ;; Whitespace classification decides only blankness. The
                ;; original caller-authored reason remains immutable evidence.
                reason " x "
                decision-id (ownership/stable-uuid [seed :decision])
                success
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx
                 (assoc command-base
                        :command/id decision-id
                        :reason reason))
                events-after (h/read-all-events ctx)
                appended-events
                (subvec events-after (count (:events baseline)))
                review-event
                (one-matching #(= review-event-type (:event/type %))
                              appended-events)
                question-after
                (ontology/get-evolution-competency-question
                 ctx run-id question-id)
                run-after (ontology/get-evolver-run ctx run-id)
                nested-question
                (one-matching #(= question-id (:question-id %))
                              (:questions run-after))
                replayed-question
                (replay-question events-after run-id question-id)
                review-decision
                (one-matching #(= decision-id (:decision-id %))
                              (:review-decisions question-after))]
            ;; Every rejected call differs from the lawful control only at the
            ;; closed command schema. There is no Producer, failure, prior
            ;; answerability, or prior Review fact to mask reason validation.
            (is (= run-id (:run question-before)))
            (is (nil? (:answerable-by-landed-graph question-before)))
            (is (empty? (:producers question-before)))
            (is (empty? (:producer-catalogs question-before)))
            (is (empty? (:review-decisions question-before)))
            (is (every? #(= ::anom/incorrect
                            (::anom/category (second %)))
                        rejected)
                (pr-str rejected))
            (is (= baseline after-rejections)
                "schema rejection preserves raw, live, nested, replayed, and neighboring state")
            (is (empty? authorization-calls-after-rejections)
                "reason and closed-shape validation happen before authorization or append")

            ;; One nonblank character surrounded by ordinary spaces is valid,
            ;; authorized once, and preserved verbatim everywhere.
            (is (nil? (::anom/category success)) (pr-str success))
            (is (= [expected-request] @authorization-calls))
            (is (= reason (:reason success) (:reason review-event)
                   (:reason review-decision)))
            (is (= [review-event-type :grain/tx]
                   (mapv :event/type appended-events)))
            (is (= {:decision-id decision-id
                    :run run-id
                    :question question-id
                    :reviewer reviewer-id
                    :decision :unanswerable
                    :reason reason
                    :decided-at decided-at}
                   review-decision))
            (is (= [review-decision]
                   (:review-decisions question-after)
                   (:review-decisions nested-question)
                   (:review-decisions replayed-question)))
            (is (= [false false false false]
                   [(:answerable-by-landed-graph success)
                    (:answerable-by-landed-graph question-after)
                    (:answerable-by-landed-graph nested-question)
                    (:answerable-by-landed-graph replayed-question)]))
            (is (= (:events baseline)
                   (subvec events-after 0 (count (:events baseline)))))
            (is (= (dissoc question-before
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc question-after
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc nested-question
                           :review-decisions :answerable-by-landed-graph)
                   (dissoc replayed-question
                           :review-decisions :answerable-by-landed-graph)))
            (is (= (dissoc (:run baseline) :questions)
                   (dissoc run-after :questions)))
            (is (= (:reservations baseline)
                   (ontology/get-budget-reservations ctx run-id))))
          (finally
            (ownership/release-run! scenario)))))))
