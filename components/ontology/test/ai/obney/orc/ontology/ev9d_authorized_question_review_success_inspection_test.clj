(ns ai.obney.orc.ontology.ev9d-authorized-question-review-success-inspection-test
  "Inspection-owned safeguards for DET-E2E-208's successful Review slice."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(def review-event
  :ontology/competency-question-unanswerable-review-decision-recorded)

(defn- review-events [ctx]
  (filterv #(= review-event (:event/type %)) (h/read-all-events ctx)))

(defn- review-ctx [ctx seed]
  (assoc ctx
         :reviewer-id (ownership/stable-uuid [seed :reviewer])
         :ontology-review-authorized? (constantly true)
         :ontology/question-review-now
         (constantly "2041-09-11T11:12:13Z")))

(defn- review-command [scenario seed]
  {:command/id (ownership/stable-uuid [seed :decision])
   :run-id (:run-id scenario)
   :question-id (get-in scenario [:question :question-id])
   :reason "No admitted Producer can answer this Question."})

(defn- concurrent-review-results [ctx-a command-a ctx-b command-b]
  (let [entered (CountDownLatch. 2)
        release (CountDownLatch. 1)
        hook #(do (.countDown entered)
                  (.await release 30 TimeUnit/SECONDS))
        result-a (future
                   (ontology/declare-competency-question-unanswerable!
                    (assoc ctx-a :ontology/before-question-review-append! hook)
                    command-a))
        result-b (future
                   (ontology/declare-competency-question-unanswerable!
                    (assoc ctx-b :ontology/before-question-review-append! hook)
                    command-b))]
    (is (.await entered 10 TimeUnit/SECONDS)
        "both commands must select the same pre-append snapshot")
    (.countDown release)
    [(deref result-a 30000 ::timeout) (deref result-b 30000 ::timeout)]))

(defn- result-categories [results]
  (frequencies (map ::anom/category results)))

(deftest schemas-and-trusted-context-own-review-authority
  (testing "closed input, trusted reviewer/action, and run/question ownership"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-schema-auth"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-a
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology-a])
                   :name "EV-9D schema auth A" :scope :custom}))
            ontology-b
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology-b])
                   :name "EV-9D schema auth B" :scope :custom}))
            scenario-a (ownership/start-run! ctx fixture ontology-a
                                             (str seed "-a"))
            scenario-b (ownership/start-run! ctx fixture ontology-b
                                             (str seed "-b"))]
        (try
          (let [command (review-command scenario-a seed)
                reviewer-id (ownership/stable-uuid [seed :trusted-reviewer])
                requests (atom [])
                authorized-ctx
                (assoc ctx
                       :reviewer-id reviewer-id
                       :ontology-review-authorized?
                       #(do (swap! requests conj %) true)
                       :ontology/question-review-now
                       (constantly "2041-09-12T11:12:13Z"))
                extras
                {:reviewer (random-uuid)
                 :reviewer-id (random-uuid)
                 :decision :answerable
                 :action :ontology/close-unanswerable-competency-question
                 :decided-at "1900-01-01T00:00:00Z"
                 :time "1900-01-01T00:00:00Z"}
                rejected-extras
                (mapv (fn [[key value]]
                        (ontology/declare-competency-question-unanswerable!
                         authorized-ctx (assoc command key value)))
                      extras)
                missing-reviewer
                (ontology/declare-competency-question-unanswerable!
                 (dissoc authorized-ctx :reviewer-id) command)
                missing-capability
                (ontology/declare-competency-question-unanswerable!
                 (dissoc authorized-ctx :ontology-review-authorized?) command)
                nontrue-capability
                (ontology/declare-competency-question-unanswerable!
                 (assoc authorized-ctx :ontology-review-authorized?
                        (constantly :authorized))
                 command)
                whitespace-reason
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx (assoc command :reason " \n\t "))
                cross-run
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx
                 (assoc command
                        :command/id (ownership/stable-uuid [seed :cross-run])
                        :question-id (get-in scenario-b [:question :question-id])))
                success
                (ontology/declare-competency-question-unanswerable!
                 authorized-ctx command)
                event (first (review-events ctx))]
            (is (every? #(= ::anom/incorrect (::anom/category %))
                        rejected-extras)
                (pr-str rejected-extras))
            (is (= ::anom/forbidden (::anom/category missing-reviewer)))
            (is (= ::anom/forbidden (::anom/category missing-capability)))
            (is (= ::anom/forbidden (::anom/category nontrue-capability)))
            (is (= ::anom/incorrect (::anom/category whitespace-reason)))
            (is (= ::anom/not-found (::anom/category cross-run)))
            (is (nil? (::anom/category success)) (pr-str success))
            (is (= [{:tenant-id (:tenant-id ctx)
                     :reviewer-id reviewer-id
                     :ontology-id ontology-a
                     :run-id (:run-id scenario-a)
                     :question-id (get-in scenario-a [:question :question-id])
                     :action :ontology/declare-competency-question-unanswerable}]
                   @requests))
            (is (= (:command/id command) (:decision-id event)))
            (is (= reviewer-id (:reviewer event)))
            (is (= #{[:ontology ontology-a]
                     [:evolution-run (:run-id scenario-a)]
                     [:competency-question
                      (get-in scenario-a [:question :question-id])]
                     [:competency-question-review-decision (:command/id command)]
                     [:ontology-reviewer reviewer-id]
                     [:command (:command/id command)]}
                   (:event/tags event)))
            (is (= 1 (count (:events success))))
            (is (some? (first (:events success)))))
          (finally
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))

(deftest simultaneous-review-commands-converge-on-one-durable-decision
  (testing "identical and conflicting creations use the event-store CAS"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-races"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D Review races" :scope :custom}))
            identical-scenario
            (ownership/start-run! ctx fixture ontology-id (str seed "-identical"))
            conflicting-scenario
            (ownership/start-run! ctx fixture ontology-id (str seed "-conflicting"))]
        (try
          (let [identical-command (review-command identical-scenario :identical)
                identical-results
                (concurrent-review-results
                 (review-ctx ctx :identical) identical-command
                 (review-ctx ctx :identical) identical-command)
                identical-events
                (filterv #(= (:command/id identical-command) (:decision-id %))
                         (review-events ctx))]
            (is (= {nil 1 ::anom/conflict 1}
                   (result-categories identical-results))
                (pr-str identical-results))
            (is (= 1 (count identical-events)))
            (is (= false
                   (:answerable-by-landed-graph
                    (ontology/get-evolution-competency-question
                     ctx (:run-id identical-scenario)
                     (get-in identical-scenario [:question :question-id]))))))
          (let [decision-id (ownership/stable-uuid [seed :shared-decision])
                command-a (assoc (review-command conflicting-scenario :conflict)
                                 :command/id decision-id
                                 :reason "Reviewer A found the Question unanswerable.")
                command-b (assoc command-a
                                 :reason "Reviewer B reached a different rationale.")
                ctx-a (review-ctx ctx :reviewer-a)
                ctx-b (review-ctx ctx :reviewer-b)
                results (concurrent-review-results ctx-a command-a ctx-b command-b)
                success (first (filter #(nil? (::anom/category %)) results))
                decisions (filterv #(= decision-id (:decision-id %))
                                   (review-events ctx))
                decision (first decisions)]
            (is (= {nil 1 ::anom/conflict 1} (result-categories results))
                (pr-str results))
            (is (= 1 (count decisions)))
            (is (= [(:reviewer success) (:reason success)]
                   [(:reviewer decision) (:reason decision)]))
            (is (= false
                   (:answerable-by-landed-graph
                    (ontology/get-evolution-competency-question
                     ctx (:run-id conflicting-scenario)
                     (get-in conflicting-scenario [:question :question-id]))))))
          (finally
            (ownership/release-run! identical-scenario)
            (ownership/release-run! conflicting-scenario)))))))

(deftest same-decision-identity-cannot-land-for-two-questions
  (testing "the identity CAS spans Questions without serializing unrelated IDs"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-cross-question-identity"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D cross-Question Review identity" :scope :custom}))
            scenario-a (ownership/start-run! ctx fixture ontology-id (str seed "-a"))
            scenario-b (ownership/start-run! ctx fixture ontology-id (str seed "-b"))]
        (try
          (let [decision-id (ownership/stable-uuid [seed :shared-decision])
                command-a (assoc (review-command scenario-a :cross-a)
                                 :command/id decision-id
                                 :reason "Question A cannot be answered.")
                command-b (assoc (review-command scenario-b :cross-b)
                                 :command/id decision-id
                                 :reason "Question B cannot be answered.")
                results
                (concurrent-review-results
                 (review-ctx ctx :cross-a) command-a
                 (review-ctx ctx :cross-b) command-b)
                success (first (filter #(nil? (::anom/category %)) results))
                decisions (filterv #(= decision-id (:decision-id %))
                                   (review-events ctx))]
            (is (= {nil 1 ::anom/conflict 1} (result-categories results))
                (pr-str results))
            (is (= 1 (count decisions)))
            (is (= [(:run-id success) (:question-id success)
                    (:reviewer success) (:reason success)]
                   ((juxt :run-id :question-id :reviewer :reason)
                    (first decisions)))))
          (finally
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))

(deftest unrelated-question-review-does-not-conflict-with-target-review
  (testing "the target CAS coordinate excludes a ReviewDecision in another run"
    (h/with-async-test-context [ctx]
      (let [fixture (ownership/publish-fixtures! ctx "ev9d-review-unrelated-cas")
            ontology-a
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [:ev9d :ontology-a])
                   :name "EV-9D unrelated CAS A"
                   :scope :custom}))
            ontology-b
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [:ev9d :ontology-b])
                   :name "EV-9D unrelated CAS B"
                   :scope :custom}))
            scenario-a (ownership/start-run! ctx fixture ontology-a
                                             "ev9d-review-unrelated-cas-a")
            scenario-b (ownership/start-run! ctx fixture ontology-b
                                             "ev9d-review-unrelated-cas-b")]
        (try
          (let [command-a (review-command scenario-a :a)
                command-b (review-command scenario-b :b)
                result-b (atom nil)
                ctx-a
                (assoc (review-ctx ctx :a)
                       :ontology/before-question-review-append!
                       #(reset! result-b
                                (ontology/declare-competency-question-unanswerable!
                                 (review-ctx ctx :b) command-b)))
                result-a
                (ontology/declare-competency-question-unanswerable!
                 ctx-a command-a)
                decisions (review-events ctx)]
            (is (nil? (::anom/category @result-b)) (pr-str @result-b))
            (is (nil? (::anom/category result-a)) (pr-str result-a))
            (is (= #{(:command/id command-a) (:command/id command-b)}
                   (set (map :decision-id decisions))))
            (is (= 2 (count decisions))))
          (finally
            (ownership/release-run! scenario-a)
            (ownership/release-run! scenario-b)))))))
