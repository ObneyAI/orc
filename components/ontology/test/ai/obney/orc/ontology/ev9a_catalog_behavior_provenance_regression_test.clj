(ns ai.obney.orc.ontology.ev9a-catalog-behavior-provenance-regression-test
  "EV-9A propagation for rule-failure.EvaluateCompetencyQuestion.8."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9a-public-frontier-run-ownership-regression-test :as ownership]
            [ai.obney.orc.ontology.ev9p4-producer-input-ledger-contract-test :as p4]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test :as p5]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn result-events [ctx run-id]
  (into []
        (es/read (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :types result-types
                  :tags #{[:evolution-run run-id]}})))

(defn frontier-references [frontier kinds]
  (->> (:eligible-groups frontier)
       (filter #(contains? kinds (:kind %)))
       (mapcat :occurrence-references)
       vec))

(defn canonical-catalog
  [{:keys [behavior source-passes producer-input-frontier]}]
  (let [remodel
        (mapv (fn [pass]
                (merge behavior
                       {:producer-kind :remodel-and-extract
                        :scope {:kind :source-pass :pass (:pass-id pass)
                                :container-names
                                (vec (:selected-containers pass))}
                        :input-references
                        (into [(str "source-pass/" (:pass-id pass))]
                              (map #(str "container/" (:pass-id pass) "/" %)
                                   (:selected-containers pass)))}))
              source-passes)
        extraction
        (into []
              (mapcat
               (fn [pass]
                 (map
                  (fn [container]
                    (merge behavior
                           {:producer-kind :extract-under-revision
                            :scope {:kind :container-set :pass (:pass-id pass)
                                    :container-names [container]}
                            :input-references
                            [(str "source-pass/" (:pass-id pass))
                             (str "container/" (:pass-id pass) "/" container)
                             (str "model-spec-revision/"
                                  (:model-spec-revision-id pass))]}))
                  (:selected-containers pass)))
               source-passes))
        reconcile-refs
        (frontier-references
         producer-input-frontier #{:accepted-concept :attributed-relationship})
        axiom-refs
        (frontier-references producer-input-frontier #{:candidate-axiom})
        candidates
        (cond-> (vec (concat remodel extraction))
          (seq reconcile-refs)
          (conj (merge behavior
                       {:producer-kind :reconcile-attributed-inputs
                        :scope {:kind :graph-wide :pass nil :container-names []}
                        :input-references reconcile-refs}))
          (seq axiom-refs)
          (conj (merge behavior
                       {:producer-kind :apply-axioms
                        :scope {:kind :graph-wide :pass nil :container-names []}
                        :input-references axiom-refs})))
        exclusions
        (cond-> []
          (empty? reconcile-refs)
          (conj {:producer-kind :reconcile-attributed-inputs
                 :scope {:kind :graph-wide :pass nil :container-names []}
                 :reason :no-attributed-inputs})
          (empty? axiom-refs)
          (conj {:producer-kind :apply-axioms
                 :scope {:kind :graph-wide :pass nil :container-names []}
                 :reason :no-durable-axiom-inputs}))]
    {:candidates candidates :exclusions exclusions}))

(defn public-snapshot [ctx run-id question-id]
  {:events (result-events ctx run-id)
   :question
   (select-keys
    (ontology/get-evolution-competency-question ctx run-id question-id)
    [:verdict :evaluated-at :evaluations :producers
     :producer-catalogs :producer-exclusions])
   :run
   (select-keys
    (ontology/get-evolver-run ctx run-id)
    [:question-evaluations :question-producers
     :question-producer-catalogs :question-producer-exclusions])})

(deftest catalog-cannot-substitute-an-unrelated-published-behavior
  (testing "published existence does not make capability-authored behavior provenance valid"
    (h/with-async-test-context [ctx]
      (let [seed "catalog-behavior-provenance"
            fixture (ownership/publish-fixtures! ctx seed)
            decoy-sheet
            (ownership/code-sheet!
             ctx (str "ev9a/catalog-decoy/" seed)
             "ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test/producer-behavior"
             {:producer-fixture-marker :boolean}
             [] [:producer-fixture-marker])
            ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:command/id (ownership/stable-uuid [seed :ontology])
                   :name "EV-9A catalog behavior provenance" :scope :custom}))
            scenario (ownership/start-run! ctx fixture ontology-id seed)]
        (try
          (let [run-id (:run-id scenario)
                question-id (get-in scenario [:question :question-id])
                pass (first (ontology/get-source-passes ctx run-id))
                selection
                (ontology/record-container-selection!
                 ctx {:command/id (ownership/stable-uuid [seed :selection])
                      :pass-id (:pass-id pass)
                      :selected-containers [p5/selected-container]})
                author-trace (ownership/stable-uuid [seed :author])
                acceptance-trace (ownership/stable-uuid [seed :acceptance])
                authored
                (orc/execute ctx (:author fixture)
                             {:source-pass-id (:pass-id pass) :fixture-key :first}
                             :tick-id author-trace
                             :parent-tick-id (:execution-trace-id (:run scenario)))
                accepted
                (orc/execute ctx (:acceptance fixture)
                             {:source-pass-id (:pass-id pass)
                              :authored-execution-trace-id author-trace
                              :ontology-id ontology-id :source (:source pass)
                              :model-spec p4/accepted-model-spec}
                             :tick-id acceptance-trace
                             :parent-tick-id (:execution-trace-id (:run scenario)))
                model-result
                (ontology/reconcile-accepted-model-output!
                 ctx {:command/id (ownership/stable-uuid [seed :model-reconcile])
                      :pass-id (:pass-id pass)
                      :authored-execution-trace-id author-trace
                      :acceptance-execution-trace-id acceptance-trace})
                model-output
                (first (ontology/get-attributed-model-outputs ctx run-id))
                extract-trace (ownership/stable-uuid [seed :extract])
                extracted
                (orc/execute ctx (:extraction fixture)
                             {:source-pass-id (:pass-id pass)
                              :container-key "alpha" :fixture-key :first-alpha-1
                              :model-spec-revision-id
                              (:model-spec-revision model-output)
                              :model-spec p4/accepted-model-spec}
                             :tick-id extract-trace
                             :parent-tick-id (:execution-trace-id (:run scenario)))
                attempt-result
                (ontology/reconcile-container-extraction-attempt!
                 ctx {:command/id (ownership/stable-uuid [seed :attempt])
                      :pass-id (:pass-id pass) :container-key "alpha"
                      :execution-trace-id extract-trace})
                attempt
                (first
                 (filter #(= extract-trace (:execution-trace-id %))
                         (:extraction-attempts
                          (first (ontology/get-source-passes ctx run-id)))))
                drafts-result
                (ontology/reconcile-attributed-concept-drafts!
                 ctx {:command/id (ownership/stable-uuid [seed :drafts])
                      :attempt-id (:attempt-id attempt)})
                stage-result
                (cp/process-command
                 (assoc ctx :ontology/public-api? true
                        :command
                        {:command/name :ontology/record-evolution-stage
                         :command/id (ownership/stable-uuid [seed :stage])
                         :command/timestamp (time/now)
                         :run-id run-id :stage :extraction}))
                evaluation-trace (ownership/stable-uuid [seed :evaluation])
                evaluated
                (orc/execute ctx (:evaluation fixture)
                             {:ontology-id ontology-id
                              :question-text (get-in scenario [:question :question])}
                             :tick-id evaluation-trace
                             :parent-tick-id (:execution-trace-id (:run scenario)))
                calls (atom 0)
                policy-input (atom nil)
                canonical-output (atom nil)
                spoof-output (atom nil)
                before (public-snapshot ctx run-id question-id)
                policy
                (fn [input]
                  (swap! calls inc)
                  (reset! policy-input input)
                  (let [canonical (canonical-catalog input)
                        spoof
                        (assoc-in canonical [:candidates 0 :behavior-id]
                                  (str decoy-sheet))]
                    (reset! canonical-output canonical)
                    (reset! spoof-output spoof)
                    spoof))
                result
                (ontology/reconcile-competency-question-evaluation!
                 (assoc ctx :ontology/competency-question-producer-catalog-fn policy)
                 {:command/id (ownership/stable-uuid [seed :evaluation-command])
                  :run-id run-id :question-id question-id
                  :execution-trace-id evaluation-trace})
                after (public-snapshot ctx run-id question-id)]
            (is (nil? (::anom/category selection)) (pr-str selection))
            (is (= :success (:status authored)) (pr-str authored))
            (is (= :success (:status accepted)) (pr-str accepted))
            (is (nil? (::anom/category model-result)) (pr-str model-result))
            (is (uuid? (:model-spec-revision model-output)))
            (is (= :success (:status extracted)) (pr-str extracted))
            (is (nil? (::anom/category attempt-result)) (pr-str attempt-result))
            (is (uuid? (:attempt-id attempt)))
            (is (nil? (::anom/category drafts-result)) (pr-str drafts-result))
            (is (or (nil? (::anom/category stage-result))
                    (some #(and (= :ontology/evolution-stage-completed
                                   (:event/type %))
                                (= run-id (:run-id %))
                                (= :extraction (:stage %)))
                          (h/read-all-events ctx)))
                (pr-str stage-result))
            (is (= :success (:status evaluated)) (pr-str evaluated))
            (is (= 1 @calls))
            (is (seq (get-in @policy-input
                             [:producer-input-frontier :eligible-groups])))
            (is (= (str (:root fixture))
                   (get-in @canonical-output [:candidates 0 :behavior-id])))
            (is (not= (get-in @canonical-output [:candidates 0 :behavior-id])
                      (get-in @spoof-output [:candidates 0 :behavior-id])))
            (is (= (dissoc (get-in @canonical-output [:candidates 0])
                            :behavior-id)
                   (dissoc (get-in @spoof-output [:candidates 0])
                            :behavior-id))
                "only the first candidate's behavior identity is spoofed")
            (is (= [true true]
                   [(some? (::anom/category result)) (= before after)])
                "a different published sheet must be rejected before the frozen snapshot lands"))
          (finally
            (ownership/release-run! scenario)))))))
