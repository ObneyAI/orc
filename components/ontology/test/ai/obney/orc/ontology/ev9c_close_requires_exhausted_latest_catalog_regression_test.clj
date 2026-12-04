(ns ai.obney.orc.ontology.ev9c-close-requires-exhausted-latest-catalog-regression-test
  "DET-E2E-203 public tracer for Close guard .7: every Producer in the exact
   latest frozen catalog is completed."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test
             :as ownership]
            [ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test]
            [ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test
             :as close-success]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test
             :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.nio.charset StandardCharsets)
           (java.security MessageDigest)))

;; Obligation propagated by this one vertical tracer:
;; - rule-failure.CloseUnanswerableQuestion.7

(def close-event :ontology/competency-question-unanswerable-recorded)
(def producer-event :ontology/competency-question-producer-recorded)
(def catalog-event :ontology/competency-question-producer-catalog-recorded)

(defn- exactly-one [values]
  (when (= 1 (count values)) (first values)))

(defn- one-matching [pred values]
  (exactly-one (filterv pred values)))

(defn- replay-question [events run-id question-id]
  (one-matching #(= question-id (:question-id %))
                (get (reduce read-models/question-evidence* {} events)
                     run-id)))

(defn- semantic-recipe-coordinate [producer]
  (select-keys producer
               [:producer-kind :behavior-id :behavior-version :scope
                :input-references :semantic-recipe-version
                :semantic-recipe-digest]))

(defn- sha256 [value]
  (let [digest (.digest (MessageDigest/getInstance "SHA-256")
                        (.getBytes (pr-str value) StandardCharsets/UTF_8))]
    (apply str (map #(format "%02x" (bit-and % 0xff)) digest))))

(defn- catalog-result-candidate [producer]
  (let [coordinate
        {:producer-kind (:producer-kind producer)
         :scope (:scope producer)
         :input-references (vec (:input-references producer))}
        behavior
        {:behavior-id (:behavior-id producer)
         :behavior-version (:behavior-version producer)}]
    (assoc (if (contains? #{:reconcile-attributed-inputs :apply-axioms}
                          (:producer-kind producer))
             (merge behavior coordinate)
             (merge coordinate behavior))
           :input-digest (:input-digest producer)
           :semantic-recipe-version (:semantic-recipe-version producer)
           :semantic-recipe-digest (:semantic-recipe-digest producer))))

(defn- catalog-result-exclusion [exclusion]
  {:producer-kind (:producer-kind exclusion)
   :scope (:scope exclusion)
   :reason (:reason exclusion)
   :input-digest (:input-digest exclusion)})

(defn- reconstructed-result-digest [evaluation]
  (sha256 {:candidates (mapv catalog-result-candidate
                             (:producers evaluation))
           :exclusions (mapv catalog-result-exclusion
                             (:producer-exclusions evaluation))}))

(defn- public-snapshot [ctx run-id question-id trace-ids]
  {:events (vec (h/read-all-events ctx))
   :run (ontology/get-evolver-run ctx run-id)
   :questions (ontology/get-evolution-competency-questions ctx run-id)
   :question
   (ontology/get-evolution-competency-question ctx run-id question-id)
   :reservations (ontology/get-budget-reservations ctx run-id)
   :intake (ontology/get-producer-input-intake-failures ctx run-id)
   :ticks (into {}
                (map (fn [trace-id]
                       [trace-id (orc/get-tick ctx trace-id)]))
                trace-ids)})

(defn run-journey!
  "Drive either three or all four admitted recipes through public focal,
   Evaluation, and completion lifecycles, then invoke public Close."
  ([ctx seed active-recipe-count]
   (run-journey! ctx seed active-recipe-count nil))
  ([ctx seed active-recipe-count before-close!]
  (let [fixture (ownership/publish-fixtures! ctx seed)
        ontology-id
        (:ontology-id
         (ontology/create-ontology!
          ctx {:command/id (ownership/stable-uuid [seed :ontology])
               :name (str "EV-9C Close catalog exhaustion " seed)
               :scope :custom}))
        run-budget
        (update p5/budget :limits conj
                {:dimension :cq-interventions
                 :amount active-recipe-count
                 :enforcement :enforced})
        scenario (ownership/start-run! ctx fixture ontology-id seed run-budget)]
    (try
      (ownership/settle-and-evaluate! ctx fixture ontology-id seed scenario)
      (let [run-id (:run-id scenario)
            run-trace-id (get-in scenario [:run :execution-trace-id])
            question-id (get-in scenario [:question :question-id])
            baseline-question
            (ontology/get-evolution-competency-question ctx run-id question-id)
            question-text (:question baseline-question)
            baseline-evaluation (peek (:evaluations baseline-question))
            baseline-producers
            (vec (get-in baseline-evaluation [:producer-catalog :producers]))
            active-producers (subvec baseline-producers 0 active-recipe-count)
            focal-sheet
            (orc/build-workflow!
             ctx
             (orc/workflow (str "ev9c/close-exhaustion/focal/" seed)
               (orc/blackboard
                {:evolution-run-id :uuid
                 :question-id :uuid
                 :producer-id :uuid
                 :budget-reservation-id :uuid
                 :intervention-id :uuid
                 :intervention-started :boolean
                 :focal-result :keyword})
               (orc/sequence "start then finish catalog-exhaustion focal work"
                 (orc/code "reserve and start intervention"
                   :fn "ai.obney.orc.ontology.ev9b-intervention-start-success-regression-test/reserve-and-start-intervention"
                   :reads [:evolution-run-id :question-id :producer-id]
                   :writes [:budget-reservation-id :intervention-id
                            :intervention-started])
                 (orc/code "finish focal work without graph growth"
                   :fn "ai.obney.orc.ontology.ev9c-automatic-close-success-regression-test/finish-automatic-close-focal-work"
                   :reads [:intervention-started]
                   :writes [:focal-result]))))
            _ (ownership/publish!
               ctx focal-sheet "EV-9C Close catalog-exhaustion fixture")
            focal-traces
            (mapv #(ownership/stable-uuid [seed :focal %])
                  (range active-recipe-count))
            focal-results
            (mapv
             (fn [producer trace-id]
               (orc/execute ctx focal-sheet
                            {:evolution-run-id run-id
                             :question-id question-id
                             :producer-id (:producer-id producer)}
                            :tick-id trace-id
                            :parent-tick-id run-trace-id))
             active-producers focal-traces)
            question-after-starts
            (ontology/get-evolution-competency-question ctx run-id question-id)
            interventions
            (mapv
             (fn [trace-id]
               (one-matching #(= trace-id (:execution-trace %))
                             (:interventions question-after-starts)))
             focal-traces)
            evaluation-results
            (mapv
             (fn [ordinal trace-id]
               (#'close-success/evaluate-and-reconcile!
                ctx (:evaluation fixture) ontology-id run-id question-id
                question-text trace-id seed ordinal))
             (range active-recipe-count) focal-traces)
            completion-results
            (mapv
             (fn [ordinal intervention trace-id]
               (ontology/complete-competency-question-intervention!
                (assoc ctx :ontology/intervention-completion-now
                       (constantly
                        (java.time.Instant/parse
                         (format "2047-01-%02dT02:03:04Z" (+ 10 ordinal)))))
                {:command/id (ownership/stable-uuid [seed :complete ordinal])
                 :run-id run-id
                 :question-id question-id
                 :intervention-id (:intervention-id intervention)
                 :execution-trace-id trace-id}))
             (range active-recipe-count) interventions focal-traces)
            before (public-snapshot ctx run-id question-id focal-traces)
            question (:question before)
            latest-evaluation (peek (:evaluations question))
            latest-producers
            (vec (get-in latest-evaluation [:producer-catalog :producers]))
            target-intervention
            (one-matching #(= (:intervention-id (peek interventions))
                              (:intervention-id %))
                          (:interventions question))
            completion-events
            (filterv #(and
                       (= :ontology/competency-question-intervention-completed
                          (:event/type %))
                       (= run-id (:run-id %)))
                     (:events before))
            target-completion
            (one-matching #(= (:intervention-id target-intervention)
                              (:intervention-id %))
                          completion-events)
            close-command
            {:command/id (ownership/stable-uuid [seed :close])
             :run-id run-id
             :question-id question-id
             :intervention-id (:intervention-id target-intervention)}
            close-ctx
            (cond-> ctx
              before-close!
              (assoc :ontology/before-unanswerable-close-append!
                     #(before-close!
                       {:ctx ctx :fixture fixture :ontology-id ontology-id
                        :scenario scenario :run-id run-id
                        :run-trace-id run-trace-id :question-id question-id
                        :question-text question-text})))
            result
            (ontology/close-unanswerable-competency-question!
             close-ctx close-command)
            after (public-snapshot ctx run-id question-id focal-traces)
            close-events
            (filterv #(and (= close-event (:event/type %))
                           (= run-id (:run-id %)))
                     (:events after))]
        {:ontology-id ontology-id
         :run-id run-id
         :question-id question-id
         :baseline-evaluation baseline-evaluation
         :baseline-producers baseline-producers
         :active-producers active-producers
         :focal-traces focal-traces
         :focal-results focal-results
         :interventions interventions
         :evaluation-results evaluation-results
         :completion-results completion-results
         :completion-events completion-events
         :target-intervention target-intervention
         :target-completion target-completion
         :latest-evaluation latest-evaluation
         :latest-producers latest-producers
         :close-command close-command
         :result result
         :before before
         :after after
         :close-events close-events})
      (finally
        (ownership/release-run! scenario))))))

(deftest automatic-close-requires-every-latest-catalog-producer-completed
  (testing "one available latest Producer blocks Close; full public lifecycle control closes"
    (h/with-async-test-context [ctx]
      (let [rejected (run-journey! ctx "ev9c-close-catalog-not-exhausted" 3)
            control (run-journey! ctx "ev9c-close-catalog-exhausted" 4)
            rejected-question (get-in rejected [:before :question])
            rejected-latest (:latest-producers rejected)
            available-latest
            (filterv #(= :available (:status %)) rejected-latest)
            rejected-producer-facts
            (filterv #(and (= producer-event (:event/type %))
                           (= (:run-id rejected) (:run-id %))
                           (= (:question-id rejected) (:question-id %)))
                     (get-in rejected [:before :events]))
            rejected-catalog-facts
            (filterv #(and (= catalog-event (:event/type %))
                           (= (:run-id rejected) (:run-id %))
                           (= (:question-id rejected) (:question-id %)))
                     (get-in rejected [:before :events]))
            rejected-latest-catalog
            (:producer-catalog (:latest-evaluation rejected))
            rejected-latest-catalog-id (:catalog-id rejected-latest-catalog)
            rejected-raw-latest-catalog
            (one-matching #(= rejected-latest-catalog-id (:catalog-id %))
                          rejected-catalog-facts)
            rejected-question-latest-catalog
            (one-matching #(= rejected-latest-catalog-id (:catalog-id %))
                          (:producer-catalogs rejected-question))
            rejected-raw-latest-producers
            (filterv #(= rejected-latest-catalog-id (:catalog-id %))
                     rejected-producer-facts)
            rejected-system-failures
            (filterv #(and (= :ontology/execution-failure-recorded
                              (:event/type %))
                           (= (:run-id rejected) (:run-id %)))
                     (get-in rejected [:before :events]))
            rejected-replayed
            (replay-question (get-in rejected [:before :events])
                             (:run-id rejected) (:question-id rejected))
            rejected-nested
            (one-matching #(= (:question-id rejected) (:question-id %))
                          (get-in rejected [:before :run :questions]))
            control-question (get-in control [:before :question])
            control-producer-facts
            (filterv #(and (= producer-event (:event/type %))
                           (= (:run-id control) (:run-id %))
                           (= (:question-id control) (:question-id %)))
                     (get-in control [:before :events]))
            control-catalog-facts
            (filterv #(and (= catalog-event (:event/type %))
                           (= (:run-id control) (:run-id %))
                           (= (:question-id control) (:question-id %)))
                     (get-in control [:before :events]))
            control-latest-catalog
            (:producer-catalog (:latest-evaluation control))
            control-raw-latest-producers
            (filterv #(= (:catalog-id control-latest-catalog) (:catalog-id %))
                     control-producer-facts)
            control-replayed
            (replay-question (get-in control [:after :events])
                             (:run-id control) (:question-id control))
            control-nested
            (one-matching #(= (:question-id control) (:question-id %))
                          (get-in control [:after :run :questions]))]
        ;; Both journeys use the exact nonempty four-recipe public contract.
        (doseq [journey [rejected control]]
          (is (= close-success/expected-v1-producer-rows
                 (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                       (:baseline-producers journey))))
          (is (= 4 (count (set (map :producer-id
                                    (:baseline-producers journey))))))
          (is (every? #(= :success (:status %)) (:focal-results journey))
              (pr-str (:focal-results journey)))
          (is (every? #(and (= :success (get-in % [:execution :status]))
                            (nil? (::anom/category (:reconciled %))))
                      (:evaluation-results journey))
              (pr-str (:evaluation-results journey)))
          (is (every? #(and (nil? (::anom/category %))
                            (= 1 (count (:events %))))
                      (:completion-results journey))
              (pr-str (:completion-results journey)))
          (is (= (count (:active-producers journey))
                 (count (:focal-traces journey))
                 (count (set (:focal-traces journey)))
                 (count (:interventions journey))
                 (count (:completion-events journey))))
          (is (= (inc (count (:active-producers journey)))
                 (count (get-in journey [:before :question :evaluations]))))
          (is (= 4 (count (:latest-producers journey))))
          (is (= close-success/expected-v1-producer-rows
                 (mapv (juxt :producer-kind #(get-in % [:scope :kind]))
                       (:latest-producers journey))))
          (is (= (get-in journey [:latest-evaluation :producer-catalog
                                  :result-digest])
                 (reconstructed-result-digest (:latest-evaluation journey))))
          (is (= (:evaluation-id (:latest-evaluation journey))
                 (:resulting-evaluation-id (:target-completion journey))))
          (is (= 0 (:new-distinct-concepts (:target-intervention journey))))
          (is (= (:baseline-verdict (:target-intervention journey))
                 (:resulting-verdict (:target-intervention journey))))
          (is (some? (:completed-at (:target-intervention journey))))
          (is (not-any? #(= :claimed (:status %))
                        (get-in journey [:before :question :producers])))
          (is (empty? (get-in journey [:before :intake]))))

        ;; The rejected journey independently falsifies only catalog exhaustion:
        ;; no claimed Producer, system failure, intake failure, stale Evaluation,
        ;; growth, improvement, or incomplete target can mask this guard.
        (is (= 4 (count rejected-catalog-facts)))
        (is (= 16 (count rejected-producer-facts)
                  (count (:producers rejected-question))
                  (count (set (map :producer-id
                                   (:producers rejected-question))))))
        (is (= 4 (count
                  (set (map semantic-recipe-coordinate
                            (:producers rejected-question))))))
        (is (= {:completed 12 :available 4}
               (frequencies (map :status (:producers rejected-question)))))
        (is (= {:completed 3 :available 1}
               (frequencies (map :status rejected-latest))))
        (is (= rejected-latest-catalog rejected-question-latest-catalog))
        (is (= rejected-latest (:producers rejected-latest-catalog)))
        (is (= 4 (count rejected-raw-latest-producers)))
        (is (= (set (map :producer-id rejected-latest))
               (set (map :producer-id rejected-raw-latest-producers))))
        (is (every?
             #(= {:run-id (:run-id rejected)
                  :question-id (:question-id rejected)
                  :evaluation-id
                  (:evaluation-id (:latest-evaluation rejected))
                  :catalog-id rejected-latest-catalog-id
                  :status :available}
                 (select-keys % [:run-id :question-id :evaluation-id
                                 :catalog-id :status]))
             rejected-raw-latest-producers)
            "the immutable latest facts are lawful available work; projection completes exactly three recipes")
        (is (= {:catalog-id rejected-latest-catalog-id
                :run-id (:run-id rejected)
                :question-id (:question-id rejected)
                :evaluation-id
                (:evaluation-id (:latest-evaluation rejected))
                :input-frontier-id (:input-frontier-id rejected-latest-catalog)
                :policy-id (:policy-id rejected-latest-catalog)
                :policy-version (:policy-version rejected-latest-catalog)
                :input-digest (:input-digest rejected-latest-catalog)
                :result-digest (:result-digest rejected-latest-catalog)
                :created-at (:created-at rejected-latest-catalog)}
               (select-keys rejected-raw-latest-catalog
                            [:catalog-id :run-id :question-id :evaluation-id
                             :input-frontier-id :policy-id :policy-version
                             :input-digest :result-digest :created-at])))
        (is (re-matches #"[0-9a-f]{64}"
                        (:result-digest rejected-latest-catalog)))
        (is (= 1 (count available-latest)))
        (is (= (semantic-recipe-coordinate (peek (:baseline-producers rejected)))
               (semantic-recipe-coordinate (first available-latest))))
        (is (every? #(= :available (:status %))
                    (filterv
                     (fn [producer]
                       (= (semantic-recipe-coordinate (first available-latest))
                          (semantic-recipe-coordinate producer)))
                     (:producers rejected-question))))
        (is (= (:evaluation-id (:latest-evaluation rejected))
               (:evaluation-id (peek (:evaluations rejected-question)))))
        (is (empty? rejected-system-failures))
        (is (= rejected-question rejected-nested rejected-replayed))

        (is (= ::anom/conflict (::anom/category (:result rejected)))
            (pr-str (:result rejected)))
        (is (= "Competency question is not eligible for automatic Close: latest-producer-catalog-not-frozen-and-exhausted"
               (::anom/message (:result rejected))))
        (is (= (:before rejected) (:after rejected))
            "rejected Close appends no fact or transaction and preserves every public/raw view")
        (is (empty? (:close-events rejected)))

        ;; The public lifecycle control differs by admitting and completing the
        ;; fourth recipe. The same Close boundary then accepts the exact catalog.
        (is (= 5 (count (get-in control [:before :question :evaluations]))))
        (is (= 5 (count control-catalog-facts)
                 (count (set (map :catalog-id control-catalog-facts)))))
        (is (= 20 (count control-producer-facts)
                  (count (:producers control-question))
                  (count (set (map :producer-id control-producer-facts)))
                  (count (set (map :producer-id
                                   (:producers control-question))))))
        (is (= 4 (count
                  (set (map semantic-recipe-coordinate
                            (:producers control-question))))))
        (is (= (set (map :producer-id (:latest-producers control)))
               (set (map :producer-id control-raw-latest-producers))))
        (is (= {:available 4}
               (frequencies (map :status control-raw-latest-producers)))
            "immutable latest facts retain authoring status while the lifecycle projection carries completion")
        (is (= {:completed 20}
               (frequencies (map :status (:producers control-question)))))
        (is (every? #(= :completed (:status %))
                    (:latest-producers control)))
        (is (nil? (::anom/category (:result control)))
            (pr-str (:result control)))
        (is (= 1 (count (:close-events control))))
        (is (= 1 (count (:events (:result control)))))
        (is (= [false false false false]
               [(:answerable-by-landed-graph (:result control))
                (:answerable-by-landed-graph (first (:close-events control)))
                (get-in control [:after :question :answerable-by-landed-graph])
                (:answerable-by-landed-graph control-replayed)]))
        (is (= (get-in control [:after :question])
               control-nested control-replayed))
        (is (= (dissoc control-question :answerable-by-landed-graph)
               (dissoc (get-in control [:after :question])
                       :answerable-by-landed-graph)))))))
