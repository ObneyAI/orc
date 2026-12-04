(ns ai.obney.orc.ontology.ev9d-review-exact-replay-inspection-test
  "Inspection safeguard for DET-E2E-216's immutable-first replay routing.

   This test receives no separate Allium obligation credit."
  (:require [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.event-store-v3.interface :as event-store]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]))

(def review-event-type
  :ontology/competency-question-unanswerable-review-decision-recorded)

(deftest exact-replay-reads-only-immutable-review-facts-before-routing
  (testing "replay does not request mutable eligibility state or capabilities"
    (h/with-async-test-context [ctx]
      (let [seed "ev9d-review-exact-replay-inspection"
            fixture (ownership/publish-fixtures! ctx seed)
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9D immutable-first replay inspection"
                   :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                reviewer-id (ownership/stable-uuid [seed :reviewer])
                command {:command/id (ownership/stable-uuid [seed :decision])
                         :run-id run-id
                         :question-id question-id
                         :reason "  Preserve this rationale verbatim.  "}
                first-result
                (ontology/declare-competency-question-unanswerable!
                 (assoc ctx
                        :reviewer-id reviewer-id
                        :ontology-review-authorized? (constantly true)
                        :ontology/question-review-now
                        (constantly "2058-03-04T05:06:07Z"))
                 command)
                before (vec (h/read-all-events ctx))
                original-read event-store/read
                read-requests (atom [])
                replay-result
                (with-redefs
                 [event-store/read
                  (fn [store request]
                    (swap! read-requests conj request)
                    (original-read store request))]
                  (ontology/declare-competency-question-unanswerable!
                   (assoc ctx
                          :reviewer-id reviewer-id
                          :ontology-review-authorized?
                          #(throw (ex-info "authorization consulted" {:request %}))
                          :ontology/question-review-now
                          #(throw (ex-info "decision clock consulted" {}))
                          :ontology/before-question-review-append!
                          #(throw (ex-info "append hook consulted" {})))
                   command))
                missing-reviewer
                (ontology/declare-competency-question-unanswerable!
                 (dissoc ctx :reviewer-id :ontology-review-authorized?) command)
                different-reviewer
                (ontology/declare-competency-question-unanswerable!
                 (assoc ctx
                        :reviewer-id (ownership/stable-uuid [seed :other-reviewer])
                        :ontology-review-authorized?
                        #(throw (ex-info "mismatch authorization consulted"
                                         {:request %}))
                        :ontology/question-review-now
                        #(throw (ex-info "mismatch clock consulted" {}))
                        :ontology/before-question-review-append!
                        #(throw (ex-info "mismatch append hook consulted" {})))
                 command)
                duplicate-identity
                (with-redefs
                 [event-store/read
                  (fn [store request]
                    (let [facts (into [] (original-read store request))]
                      (if (= #{review-event-type} (:types request))
                        (into facts facts)
                        facts)))]
                  (ontology/declare-competency-question-unanswerable!
                   (assoc ctx
                          :reviewer-id reviewer-id
                          :ontology-review-authorized?
                          #(throw (ex-info "duplicate authorization consulted"
                                           {:request %}))
                          :ontology/question-review-now
                          #(throw (ex-info "duplicate clock consulted" {}))
                          :ontology/before-question-review-append!
                          #(throw (ex-info "duplicate append hook consulted" {})))
                   command))
                after (vec (h/read-all-events ctx))]
            (is (nil? (::anom/category first-result)) (pr-str first-result))
            (is (= (-> first-result (assoc :replayed? true :events []))
                   replay-result))
            (is (= [{:tenant-id (:tenant-id ctx)
                     :types #{review-event-type}}]
                   @read-requests)
                "exact replay must not request the mutable Review snapshot")
            (is (= ::anom/conflict (::anom/category missing-reviewer)))
            (is (= ::anom/conflict (::anom/category different-reviewer)))
            (is (= ::anom/conflict (::anom/category duplicate-identity)))
            (is (= before after)))
          (finally
            (ownership/release-run! scenario)))))))
