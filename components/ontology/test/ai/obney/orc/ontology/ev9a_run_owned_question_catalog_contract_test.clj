(ns ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test
  "EV-9A propagated public integration contract.

   Generated tests are contract: do not weaken them to make implementation pass.

   Behavioral source: specs/ontology.allium.
   Stable obligations: the exact 43 IDs owned by EV-9A.

   Cycle-zero rule: the four direct public Vars below deliberately do not have a
   reflection or missing-boundary fallback. Until the real boundaries land this
   namespace has one bounded compile-time RED. That RED proves only that the
   public surface is absent and covers zero behavioral obligations."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.orc.ontology.core.central-evolver :as central-evolver]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(def question-text "Which durable Person identities are represented in the landed graph?")
(def evidence-gap "No landed Person identity is attributable to the selected Sources.")
(def alternate-evidence-gap
  "The graph has Persons, but their labels do not answer the requested wording.")

(def sources
  [{:type :csv :path "fixtures/ev9a-people.csv"}
   {:type :csv :path "fixtures/ev9a-employment.csv"}])

(def budget
  {:limits [{:dimension :model-calls :amount 20 :enforcement :enforced}]})

(def positive-intervention-budget
  (update budget :limits conj
          {:dimension :cq-interventions :amount 3 :enforcement :enforced}))

(def retrieval-profile
  {:name "default"
   :signals [{:signal :graph-bfs :requirement :mandatory}]})

(def mandatory-stages
  #{:survey :requirements :vocabulary :model :extraction :reconcile
    :axiom-tbox :validation :cq-evaluation :fragmentation-check :export})

(def selected-containers-by-source
  {"fixtures/ev9a-people.csv"
   [{:name "people" :path "people.csv" :shape :table}
    {:name "aliases" :path "aliases.csv" :shape :table}]
   "fixtures/ev9a-employment.csv"
   [{:name "employment" :path "employment.csv" :shape :table}]})

(def accepted-model-spec
  {:entity-types [{:type "Person" :kind "entity"
                   :uri-keying-fields ["person-id"]}]
   :edges [] :embed-fields [] :linking-keys []})

(defn derive-question-output [_]
  {:competency-questions [question-text]
   :rationale ["The goal requires one run-owned identity-coverage gate."]})

(defn derive-no-question-output [_]
  {:competency-questions [] :rationale []})

(defn evaluate-question-output [{:keys [inputs]}]
  {:cq-verdict [{:cq-index 0
                 :cq-text (:question-text inputs)
                 :verdict :fail
                 :gaps [evidence-gap]}]})

(defn evaluate-alternate-question-output [{:keys [inputs]}]
  {:cq-verdict [{:cq-index 0
                 :cq-text (:question-text inputs)
                 :verdict :fail
                 :gaps [alternate-evidence-gap]}]})

(defn evaluate-foreign-graph-output [_]
  {:cq-verdict [{:cq-index 0 :cq-text question-text :verdict :fail
                 :gaps [evidence-gap]}]
   :ontology-id (random-uuid)})

(defn evaluation-never-finishes [_]
  (throw (ex-info "EV-9A deliberate terminal failure" {})))

(def hold-execution-fence (atom nil))

(defn hold-after-question-derivation [_]
  (let [{:keys [entered release]} @hold-execution-fence]
    (when-not (and entered release)
      (throw (ex-info "EV-9A hold leaf requires an armed test fence" {})))
    (deliver entered :entered)
    @release
    {}))

(defn producer-fixture-output [_]
  {:producer-fixture-marker true})

(defn- publish! [ctx sheet-id description]
  (h/run-and-apply!
   ctx (h/make-publish-version-command sheet-id :description description)))

(defn- build-code-child!
  [ctx name function-name blackboard reads writes]
  (let [sheet-id
        (orc/build-workflow!
         ctx
         (orc/workflow name
           (orc/blackboard blackboard)
           (orc/code name :fn function-name :reads reads :writes writes)))]
    (publish! ctx sheet-id name)
    sheet-id))

(defn- publish-producer-behaviors! [ctx]
  (into {}
        (map
         (fn [producer-kind]
           (let [sheet-id
                 (build-code-child!
                  ctx
                  (str "ontology-evolution/ev9a-" (name producer-kind)
                       "@v1/" (random-uuid))
                  "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/producer-fixture-output"
                  {:producer-fixture-marker :boolean}
                  [] [:producer-fixture-marker])]
             [producer-kind {:behavior-id (str sheet-id)
                             :behavior-version "1"}]))
         [:remodel-and-extract :extract-under-revision
          :reconcile-attributed-inputs :apply-axioms])))

(defn- publish-fixture!
  [ctx]
  (let [derive-id
        (build-code-child!
         ctx (str "ontology-evolution/ev9a-derive@v1/" (random-uuid))
         "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/derive-question-output"
         {:competency-questions [:vector :string]
          :rationale [:vector :string]}
         [] [:competency-questions :rationale])
        empty-derive-id
        (build-code-child!
         ctx (str "ontology-evolution/ev9a-empty-derive@v1/" (random-uuid))
         "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/derive-no-question-output"
         {:competency-questions [:vector :string]
          :rationale [:vector :string]}
         [] [:competency-questions :rationale])
        evaluation-id
        (build-code-child!
         ctx (str "ontology-evolution/ev9a-evaluate@v1/" (random-uuid))
         "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/evaluate-question-output"
         {:question-text :string
          :cq-verdict [:vector [:map {:closed false}
                               [:cq-index :int]
                               [:cq-text :string]
                               [:verdict [:enum :pass :fail :unknown]]]]}
         [:question-text] [:cq-verdict])
        foreign-graph-id
        (build-code-child!
         ctx (str "ontology-evolution/ev9a-foreign-graph@v1/" (random-uuid))
         "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/evaluate-foreign-graph-output"
         {:question-text :string
          :ontology-id :uuid
          :cq-verdict [:vector [:map {:closed false}
                               [:cq-index :int]
                               [:cq-text :string]
                               [:verdict [:enum :pass :fail :unknown]]]]}
         [:question-text] [:ontology-id :cq-verdict])
        failed-evaluation-id
        (build-code-child!
         ctx (str "ontology-evolution/ev9a-failed-evaluate@v1/" (random-uuid))
         "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/evaluation-never-finishes"
         {:question-text :string
          :cq-verdict [:vector [:map {:closed false}
                               [:cq-index :int]
                               [:cq-text :string]
                               [:verdict [:enum :pass :fail :unknown]]]]}
         [:question-text] [:cq-verdict])
        root-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid :ontology-id :uuid :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map [:limits [:vector [:map
                                              [:dimension :keyword]
                                              [:amount :int]
                                              [:enforcement :keyword]]]]]
             :retrieval-profile [:map
                                 [:name :string]
                                 [:signals [:vector [:map
                                                     [:signal :keyword]
                                                     [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :competency-questions [:vector :string]
             :rationale [:vector :string]})
           (orc/delegate "derive run-owned competency questions"
             :target-sheet-id derive-id
             :reads [] :writes [:competency-questions :rationale]
             :timeout-ms 5000)))]
    (publish! ctx root-id "EV-9A canonical run-owned question fixture")
    {:root-id root-id
     :derive-id derive-id
     :empty-derive-id empty-derive-id
     :evaluation-id evaluation-id
     :foreign-graph-id foreign-graph-id
     :failed-evaluation-id failed-evaluation-id}))

(defn- publish-cancellable-root! [ctx derive-id]
  (let [root-id
        (orc/build-workflow!
         ctx
         (orc/workflow ontology/canonical-evolution-workflow-name
           (orc/blackboard
            {:evolution-run-id :uuid :ontology-id :uuid :goal :string
             :sources [:vector [:map [:type :keyword] [:path :string]]]
             :budget [:map [:limits [:vector [:map
                                              [:dimension :keyword]
                                              [:amount :int]
                                              [:enforcement :keyword]]]]]
             :retrieval-profile [:map
                                 [:name :string]
                                 [:signals [:vector [:map
                                                     [:signal :keyword]
                                                     [:requirement :keyword]]]]]
             :mandatory-stages [:set :keyword]
             :competency-questions [:vector :string]
             :rationale [:vector :string]})
           (orc/sequence "derive then wait for public cancellation"
             (orc/delegate "derive run-owned competency questions"
               :target-sheet-id derive-id
               :reads [] :writes [:competency-questions :rationale]
               :timeout-ms 5000)
             (orc/code "hold the canonical execution"
               :fn "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/hold-after-question-derivation"
               :reads [] :writes []))))]
    (publish! ctx root-id "EV-9A cancellable lifecycle fixture")
    root-id))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-9A fixture " (random-uuid)) :scope :custom})))

(defn- run-request
  ([ontology-id run-id]
   (run-request ontology-id run-id budget))
  ([ontology-id run-id run-budget]
   {:command/id run-id :ontology-id ontology-id
    :goal "Build a Person identity graph and answer its coverage question"
    :sources sources :budget run-budget :retrieval-profile retrieval-profile
    :mandatory-stages mandatory-stages}))

(defn- child-trace-for-sheet [ctx parent-trace-id sheet-id]
  (:tick-id
   (first
    (filter #(and (= :sheet/tree-tick-started (:event/type %))
                  (= parent-trace-id (:parent-tick-id %))
                  (= sheet-id (:sheet-id %)))
            (h/read-all-events ctx)))))

(defn- execute-evaluation-child!
  [ctx sheet-id root-trace-id text]
  (orc/execute ctx sheet-id {:question-text text}
               :parent-tick-id root-trace-id))

(defn- select-containers-and-revisions!
  ([ctx run-id ontology-id]
   (select-containers-and-revisions! ctx run-id ontology-id {}))
  ([ctx run-id ontology-id governing-revisions]
   (let [passes (vec (ontology/get-source-passes ctx run-id))]
     (mapv
      (fn [pass]
        (let [source-path (get-in pass [:source :path])
              containers (get selected-containers-by-source source-path)
              selection
              (ontology/record-container-selection!
               ctx {:command/id (random-uuid)
                    :pass-id (:pass-id pass)
                    :selected-containers containers})
              governing-revision-id (get governing-revisions source-path)
              revision
              (when-not governing-revision-id
                (central-evolver/record-model-spec-revision!
                 ctx ontology-id (:source pass) accepted-model-spec))
              revision-id (or governing-revision-id (:revision-id revision))]
          (is (seq containers) (str "fixture Source path is recognized: " source-path))
          (is (nil? (::anom/category selection)) (pr-str selection))
          (is (or governing-revision-id (:recorded? revision)) (pr-str revision))
          (is (uuid? revision-id))
          (assoc pass
                 :selection-recorded true
                 :selected-containers (mapv :name containers)
                 :governing-revision-id revision-id)))
      passes))))

(defn- bootstrap-run!
  ([ctx fixture]
   (bootstrap-run! ctx fixture (create-ontology! ctx) (random-uuid)))
  ([ctx fixture ontology-id run-id]
   (bootstrap-run! ctx fixture ontology-id run-id budget))
  ([ctx fixture ontology-id run-id run-budget]
   (let [run-result (ontology/run-evolution!
                     ctx (run-request ontology-id run-id run-budget))
         root-trace-id (:trace-id run-result)
         derive-trace-id
         (child-trace-for-sheet ctx root-trace-id (:derive-id fixture))
         derive-result
         (ontology/reconcile-derived-competency-questions!
          ctx {:command/id (random-uuid)
               :run-id run-id
               :execution-trace-id derive-trace-id})
         questions (ontology/get-evolution-competency-questions ctx run-id)]
     {:ontology-id ontology-id :run-id run-id :run-result run-result
      :root-trace-id root-trace-id :derive-trace-id derive-trace-id
      :derive-result derive-result :questions questions
      :question (first questions)})))

(defn- evaluate-question!
  [ctx fixture {:keys [run-id root-trace-id question]}]
  (let [child-result
        (execute-evaluation-child!
         ctx (:evaluation-id fixture) root-trace-id (:question question))
        trace-id (:trace-id child-result)
        command-id (random-uuid)
        result
        (ontology/reconcile-competency-question-evaluation!
         ctx {:command/id command-id :run-id run-id
              :question-id (:question-id question)
              :execution-trace-id trace-id})]
    {:command-id command-id :trace-id trace-id :result result
     :detail (ontology/get-evolution-competency-question
              ctx run-id (:question-id question))}))

(def producer-kind-order
  {:remodel-and-extract 0 :extract-under-revision 1
   :reconcile-attributed-inputs 2 :apply-axioms 3})

(defn- coordinate [item]
  [(:producer-kind item)
   (get-in item [:scope :kind])
   (get-in item [:scope :pass])
   (vec (get-in item [:scope :container-names]))])

(defn- source-coordinate [passes item]
  (let [pass-id (get-in item [:scope :pass])
        source-path (some #(when (= pass-id (:pass-id %))
                             (get-in % [:source :path]))
                          passes)]
    [(:producer-kind item)
     (get-in item [:scope :kind])
     source-path
     (vec (get-in item [:scope :container-names]))]))

(defn- expected-source-coordinates [passes]
  (vec
   (concat
    (map (fn [pass]
           [:remodel-and-extract :source-pass (:pass-id pass)
            (vec (:selected-containers pass))])
         passes)
    (mapcat
     (fn [pass]
       (map (fn [container-name]
              [:extract-under-revision :container-set (:pass-id pass)
               [container-name]])
            (:selected-containers pass)))
     passes))))

(defn- source-pass-input-references [pass]
  (into [(str "source-pass/" (:pass-id pass))]
        (map #(str "container/" (:pass-id pass) "/" %)
             (:selected-containers pass))))

(defn- extraction-input-references [pass container-name]
  [(str "source-pass/" (:pass-id pass))
   (str "container/" (:pass-id pass) "/" container-name)
   (str "model-spec-revision/" (:governing-revision-id pass))])

(defn- valid-capability-result [passes behaviors]
  {:candidates
   (vec
    (concat
     (map
      (fn [pass]
        (merge
         {:producer-kind :remodel-and-extract
          :scope {:kind :source-pass
                  :pass (:pass-id pass)
                  :container-names (vec (:selected-containers pass))}
          :input-references (source-pass-input-references pass)}
         (get behaviors :remodel-and-extract)))
      passes)
     (mapcat
      (fn [pass]
        (map
         (fn [container-name]
           (merge
            {:producer-kind :extract-under-revision
             :scope {:kind :container-set
                     :pass (:pass-id pass)
                     :container-names [container-name]}
             :input-references
             (extraction-input-references pass container-name)}
            (get behaviors :extract-under-revision)))
         (:selected-containers pass)))
      passes)))
   :exclusions
   [{:producer-kind :reconcile-attributed-inputs
     :scope {:kind :graph-wide :pass nil :container-names []}
     :reason :no-attributed-inputs}
    {:producer-kind :apply-axioms
     :scope {:kind :graph-wide :pass nil :container-names []}
     :reason :no-durable-axiom-inputs}]})

(defn- descriptor-only-capability-result? [result]
  (and (= #{:candidates :exclusions} (set (keys result)))
       (not-any? #(contains? result %)
                 [:catalog-id :evaluation-id :policy-id :policy-version
                  :input-digest :result-digest])
       (every? #(not-any? (fn [key] (contains? % key))
                          [:producer-id :input-digest])
               (:candidates result))
       (every? #(not-any? (fn [key] (contains? % key))
                          [:exclusion-id :input-digest])
               (:exclusions result))))

(defn- first-extraction-index [catalog-result]
  (first
   (keep-indexed
    (fn [index candidate]
      (when (= :extract-under-revision (:producer-kind candidate)) index))
    (:candidates catalog-result))))

(defn- projection-event-count [ctx run-id]
  (count
   (filter #(and (= run-id (:run-id %))
                 (contains? #{:ontology/competency-question-evaluated
                              :ontology/competency-question-producer-catalog-recorded
                              :ontology/competency-question-producer-recorded
                              :ontology/competency-question-producer-excluded}
                            (:event/type %)))
           (h/read-all-events ctx))))

(defn- assert-anomaly-without-partial-snapshot!
  [ctx run-id result]
  (is (some? (::anom/category result)) (pr-str result))
  (is (zero? (projection-event-count ctx run-id)))
  (is (every? #(empty? (% (ontology/get-evolver-run ctx run-id)))
              [:question-evaluations :question-producers
               :question-producer-catalogs :question-producer-exclusions])))

(deftest derive-is-run-owned-replay-safe-and-publicly-readable
  (testing "equal question text in concurrent runs never shares Question identity"
    (h/with-async-test-context [ctx]
      (let [fixture (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            a (bootstrap-run! ctx fixture ontology-id (random-uuid))
            b (bootstrap-run! ctx fixture ontology-id (random-uuid))
            qa (:question a) qb (:question b)
            before (count (filter #(= :ontology/competency-question-derived
                                      (:event/type %))
                                  (h/read-all-events ctx)))
            replay
            (ontology/reconcile-derived-competency-questions!
             ctx {:command/id (random-uuid) :run-id (:run-id a)
                  :execution-trace-id (:derive-trace-id a)})
            after (count (filter #(= :ontology/competency-question-derived
                                     (:event/type %))
                                 (h/read-all-events ctx)))]
        (is (nil? (::anom/category (:derive-result a))) (pr-str a))
        (is (nil? (::anom/category (:derive-result b))) (pr-str b))
        (is (= question-text (:question qa) (:question qb)))
        (is (not= (:question-id qa) (:question-id qb)))
        (is (= (:run-id a) (:run qa)))
        (is (= (:run-id b) (:run qb)))
        (is (= {:verdict nil :answerable-by-landed-graph nil :evaluated-at nil}
               (select-keys qa [:verdict :answerable-by-landed-graph :evaluated-at])))
        (is (= (:derive-result a) replay))
        (is (= before after)))))

  (testing "an empty terminal derive trace cannot create a partial Question"
    (h/with-async-test-context [ctx]
      (let [fixture (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            started (ontology/run-evolution! ctx (run-request ontology-id run-id))
            empty-result (orc/execute ctx (:empty-derive-id fixture) {}
                                      :parent-tick-id (:trace-id started))
            result
            (ontology/reconcile-derived-competency-questions!
             ctx {:command/id (random-uuid) :run-id run-id
                  :execution-trace-id (:trace-id empty-result)})]
        (is (some? (::anom/category result)) (pr-str result))
        (is (empty? (ontology/get-evolution-competency-questions ctx run-id)))))))

(deftest evaluation-freezes-the-canonical-structural-superset
  (testing "evaluation, catalog, candidates, and exclusions land atomically and read back as one graph"
    (h/with-async-test-context [ctx]
      (let [fixture (publish-fixture! ctx)
            boot (bootstrap-run! ctx fixture)
            passes (select-containers-and-revisions!
                    ctx (:run-id boot) (:ontology-id boot))
            {:keys [result detail trace-id]} (evaluate-question! ctx fixture boot)
            evaluation (first (:evaluations detail))
            catalog (:producer-catalog evaluation)
            producers (vec (:producers catalog))
            exclusions (vec (:exclusions catalog))
            expected-source (expected-source-coordinates passes)
            source-coordinates
            (mapv coordinate
                  (filter #(contains? #{:remodel-and-extract
                                        :extract-under-revision}
                                      (:producer-kind %))
                          producers))]
        (is (nil? (::anom/category result)) (pr-str result))
        (is (nil? (get-in boot [:question :verdict])))
        (is (nil? (get-in boot [:question :evaluated-at])))
        (is (= (:run-id boot) (:run detail)))
        (is (= (:question-id (:question boot)) (:question-id detail)))
        (is (= :fail (:verdict detail) (:verdict evaluation)))
        (is (= evidence-gap (:evidence-gap evaluation)))
        (is (= trace-id (:execution-trace evaluation)))
        (is (some? (:evaluated-at detail)))
        (is (= expected-source source-coordinates))
        (is (= (mapv producer-kind-order (map :producer-kind producers))
               (sort (mapv producer-kind-order (map :producer-kind producers))))
            "candidate ordering follows the closed v1 recipe order")
        (is (= #{:remodel-and-extract :extract-under-revision}
               (set (map :producer-kind producers))))
        (is (= #{:reconcile-attributed-inputs :apply-axioms}
               (set (map :producer-kind exclusions))))
        (is (= #{:no-attributed-inputs :no-durable-axiom-inputs}
               (set (map :reason exclusions))))
        (is (= {:policy-id (:question-producer-policy-id
                            (ontology/get-evolver-run ctx (:run-id boot)))
                :policy-version (:question-producer-policy-version
                                 (ontology/get-evolver-run ctx (:run-id boot)))}
               (select-keys catalog [:policy-id :policy-version])))
        (is (some? (:created-at catalog)))
        (is (every? #(and (uuid? (:producer-id %))
                          (= (:run-id boot) (:run %))
                          (= (:question-id detail) (:question %))
                          (= (:evaluation-id evaluation) (:evaluation %))
                          (= (:catalog-id catalog) (:catalog %))
                          (= evidence-gap (:evidence-gap %))
                          (string? (:behavior-id %))
                          (string? (:behavior-version %))
                          (seq (:input-references %))
                          (string? (:input-digest %))
                          (= :available (:status %))
                          (not (contains? % :refusal-reason)))
                    producers))
        (is (every? #(and (uuid? (:exclusion-id %))
                          (= (:run-id boot) (:run %))
                          (= (:question-id detail) (:question %))
                          (= (:evaluation-id evaluation) (:evaluation %))
                          (= (:catalog-id catalog) (:catalog %))
                          (string? (:input-digest %)))
                    exclusions))
        (is (every? string? [(:input-digest catalog) (:result-digest catalog)]))
        (is (= (set (:producers detail)) (set producers)))
        (is (= (set (:producer-exclusions detail)) (set exclusions)))
        (is (= (set (:question-producer-catalogs
                     (ontology/get-evolver-run ctx (:run-id boot))))
               #{catalog}))
        (is (= (set (:question-producer-exclusions
                     (ontology/get-evolver-run ctx (:run-id boot))))
               (set exclusions)))))))

(deftest evaluation-replay-returns-the-frozen-snapshot-without-reinvocation
  (h/with-async-test-context [ctx]
    (let [fixture (publish-fixture! ctx)
          boot (bootstrap-run! ctx fixture)
          _ (select-containers-and-revisions!
             ctx (:run-id boot) (:ontology-id boot))
          initial-detail
          (ontology/get-evolution-competency-question
           ctx (:run-id boot) (get-in boot [:question :question-id]))
          before-create-events (projection-event-count ctx (:run-id boot))
          first-result (evaluate-question! ctx fixture boot)
          before-events (projection-event-count ctx (:run-id boot))
          before-detail (:detail first-result)
          invocations (atom 0)
          replay-ctx
          (assoc ctx :ontology/competency-question-producer-catalog-fn
                 (fn [_]
                   (swap! invocations inc)
                   (throw (ex-info "a frozen evaluation replay must not invoke catalog policy" {}))))
          replay
          (ontology/reconcile-competency-question-evaluation!
           replay-ctx
           {:command/id (random-uuid) :run-id (:run-id boot)
            :question-id (get-in boot [:question :question-id])
            :execution-trace-id (:trace-id first-result)})
          after-detail
          (ontology/get-evolution-competency-question
           ctx (:run-id boot) (get-in boot [:question :question-id]))]
      (is (empty? (:evaluations initial-detail))
          "initial creation takes Evaluate because Replay requires an existing evaluation")
      (is (zero? before-create-events))
      (is (nil? (::anom/category (:result first-result))) (pr-str first-result))
      (is (= 1 (count (:evaluations before-detail))))
      (is (pos? before-events))
      (is (= (:result first-result) replay))
      (is (zero? @invocations) "replay reads the snapshot before invoking the policy")
      (is (= before-events (projection-event-count ctx (:run-id boot))))
      (is (= before-detail after-detail)))))

(deftest evidence-gap-and-budget-cannot-author-catalog-membership
  (h/with-async-test-context [ctx]
    (let [fixture (publish-fixture! ctx)
          ontology-id (create-ontology! ctx)
          a (bootstrap-run! ctx fixture ontology-id (random-uuid) budget)
          b (bootstrap-run! ctx fixture ontology-id (random-uuid)
                            positive-intervention-budget)
          passes-a (select-containers-and-revisions!
                    ctx (:run-id a) ontology-id)
          governing-revisions
          (into {} (map (juxt #(get-in % [:source :path])
                              :governing-revision-id)
                        passes-a))
          passes-b (select-containers-and-revisions!
                    ctx (:run-id b) ontology-id governing-revisions)
          eval-a (evaluate-question! ctx fixture a)
          alternate-evaluation-id
          (build-code-child!
           ctx (str "ontology-evolution/ev9a-alternate-gap@v1/" (random-uuid))
           "ai.obney.orc.ontology.ev9a-run-owned-question-catalog-contract-test/evaluate-alternate-question-output"
           {:question-text :string
            :cq-verdict [:vector [:map {:closed false}
                                 [:cq-index :int] [:cq-text :string]
                                 [:verdict [:enum :pass :fail :unknown]]]]}
           [:question-text] [:cq-verdict])
          child-b (execute-evaluation-child!
                   ctx alternate-evaluation-id (:root-trace-id b)
                   (:question (:question b)))
          eval-b-result
          (ontology/reconcile-competency-question-evaluation!
           ctx {:command/id (random-uuid) :run-id (:run-id b)
                :question-id (get-in b [:question :question-id])
                :execution-trace-id (:trace-id child-b)})
          detail-b (ontology/get-evolution-competency-question
                    ctx (:run-id b) (get-in b [:question :question-id]))
          catalog-a (get-in eval-a [:detail :evaluations 0 :producer-catalog])
          catalog-b (get-in detail-b [:evaluations 0 :producer-catalog])
          run-a (ontology/get-evolver-run ctx (:run-id a))
          run-b (ontology/get-evolver-run ctx (:run-id b))
          structural-facts
          (fn [passes]
            (mapv (juxt #(get-in % [:source :path])
                        :selected-containers
                        :governing-revision-id)
                  passes))]
      (is (nil? (::anom/category eval-b-result)) (pr-str eval-b-result))
      (is (= evidence-gap (get-in eval-a [:detail :evaluations 0 :evidence-gap])))
      (is (= alternate-evidence-gap (get-in detail-b [:evaluations 0 :evidence-gap])))
      (is (= budget (get-in a [:run-result :outputs :budget]) (:budget run-a)))
      (is (= positive-intervention-budget
             (get-in b [:run-result :outputs :budget])
             (:budget run-b)))
      (is (nil? (::anom/category (:run-result a))) (pr-str (:run-result a)))
      (is (nil? (::anom/category (:run-result b))) (pr-str (:run-result b)))
      (is (= :success (get-in a [:run-result :status])) (pr-str (:run-result a)))
      (is (= :success (get-in b [:run-result :status])) (pr-str (:run-result b)))
      (is (not-any? #(= :cq-interventions (:dimension %))
                    (get-in run-a [:budget :limits]))
          "run A configures no CQ-intervention availability")
      (is (not-any? #(= :cq-interventions (:dimension %))
                    (ontology/get-budget-reservations ctx (:run-id a)))
          "run A has no CQ-intervention reservation")
      (is (= [{:dimension :cq-interventions
               :amount 3
               :enforcement :enforced}]
             (filterv #(= :cq-interventions (:dimension %))
                      (get-in run-b [:budget :limits]))))
      (is (= (structural-facts passes-a) (structural-facts passes-b))
          "sources, selections, and governing revisions are held constant")
      (is (= (select-keys run-a [:question-producer-policy-id
                                :question-producer-policy-version])
             (select-keys run-b [:question-producer-policy-id
                                :question-producer-policy-version])))
      (is (= (expected-source-coordinates passes-a)
             (mapv coordinate (:producers catalog-a))))
      (is (= (expected-source-coordinates passes-b)
             (mapv coordinate (:producers catalog-b))))
      (is (= (mapv #(source-coordinate passes-a %) (:producers catalog-a))
             (mapv #(source-coordinate passes-b %) (:producers catalog-b)))
          "candidate coordinates are identical by their corresponding Source facts")
      (is (= (mapv (juxt :producer-kind :scope :reason) (:exclusions catalog-a))
             (mapv (juxt :producer-kind :scope :reason) (:exclusions catalog-b))))
      (is (not= (:catalog-id catalog-a) (:catalog-id catalog-b))))))

(deftest invalid-evaluation-evidence-never-lands-a-partial-snapshot
  (testing "foreign run/question, graph, non-child trace, and failed trace are rejected"
    (h/with-async-test-context [ctx]
      (let [fixture (publish-fixture! ctx)
            ontology-id (create-ontology! ctx)
            a (bootstrap-run! ctx fixture ontology-id (random-uuid))
            b (bootstrap-run! ctx fixture ontology-id (random-uuid))
            _ (select-containers-and-revisions! ctx (:run-id a) ontology-id)
            valid-child (execute-evaluation-child!
                         ctx (:evaluation-id fixture) (:root-trace-id a)
                         (:question (:question a)))
            foreign-graph-child
            (execute-evaluation-child!
             ctx (:foreign-graph-id fixture) (:root-trace-id a)
             (:question (:question a)))
            unrelated-child
            (execute-evaluation-child!
             ctx (:evaluation-id fixture) (:root-trace-id b)
             (:question (:question a)))
            failed-child
            (execute-evaluation-child!
             ctx (:failed-evaluation-id fixture) (:root-trace-id a)
             (:question (:question a)))
            attempts
            [{:run-id (:run-id a)
              :question-id (get-in b [:question :question-id])
              :execution-trace-id (:trace-id valid-child)}
             {:run-id (:run-id a)
              :question-id (get-in a [:question :question-id])
              :execution-trace-id (:trace-id foreign-graph-child)}
             {:run-id (:run-id a)
              :question-id (get-in a [:question :question-id])
              :execution-trace-id (:trace-id unrelated-child)}
             {:run-id (:run-id a)
              :question-id (get-in a [:question :question-id])
              :execution-trace-id (:trace-id failed-child)}]]
        (doseq [attempt attempts]
          (let [before (projection-event-count ctx (:run-id a))
                result
                (ontology/reconcile-competency-question-evaluation!
                 ctx (assoc attempt :command/id (random-uuid)))]
            (is (some? (::anom/category result)) (pr-str result))
            (is (= before (projection-event-count ctx (:run-id a))))))))))

(deftest non-running-run-rejects-successful-evaluation-evidence-atomically
  (testing "public cancellation wins over otherwise successful evaluation evidence"
    (h/with-async-test-context [ctx]
      (let [fixture (publish-fixture! ctx)
            _ (publish-cancellable-root! ctx (:derive-id fixture))
            ontology-id (create-ontology! ctx)
            run-id (random-uuid)
            entered (promise)
            release (promise)
            _ (reset! hold-execution-fence
                      {:entered entered :release release})
            running-call
            (future (ontology/run-evolution!
                     ctx (run-request ontology-id run-id)))
            stable-snapshot (atom nil)]
        (try
          (is (= :entered (deref entered 5000 ::hold-timeout))
              "the real published hold leaf is running")
          (let [linked-running?
                (h/settle-until!
                 #(let [run (ontology/get-evolver-run ctx run-id)
                        trace-id (:execution-trace-id run)
                        root (when trace-id (orc/get-tick ctx trace-id))]
                    (and (= :running (:lifecycle run))
                         (= :running (:status root))))
                 :timeout-ms 5000)
                linked-run (ontology/get-evolver-run ctx run-id)
                root-trace-id (:execution-trace-id linked-run)
                derive-trace-id
                (child-trace-for-sheet ctx root-trace-id (:derive-id fixture))
                derive-tick (orc/get-tick ctx derive-trace-id)
                derive-result
                (ontology/reconcile-derived-competency-questions!
                 ctx {:command/id (random-uuid)
                      :run-id run-id
                      :execution-trace-id derive-trace-id})
                question
                (first (ontology/get-evolution-competency-questions ctx run-id))
                _ (select-containers-and-revisions! ctx run-id ontology-id)
                root-before-cancel (orc/get-tick ctx root-trace-id)
                child
                (execute-evaluation-child!
                 ctx (:evaluation-id fixture) root-trace-id
                 (:question question))
                child-tick (orc/get-tick ctx (:trace-id child))
                cancellation
                (ontology/cancel-evolution-run!
                 ctx {:command/id (random-uuid) :run-id run-id})
                terminal?
                (h/settle-until!
                 #(let [run (ontology/get-evolver-run ctx run-id)
                        root (orc/get-tick ctx root-trace-id)]
                    (and (= :terminal (:lifecycle run))
                         (= :cancelled (:status root))))
                 :timeout-ms 5000)
                terminal-run (ontology/get-evolver-run ctx run-id)
                root-after-cancel (orc/get-tick ctx root-trace-id)
                before (projection-event-count ctx run-id)
                result
                (ontology/reconcile-competency-question-evaluation!
                 ctx {:command/id (random-uuid)
                      :run-id run-id
                      :question-id (:question-id question)
                      :execution-trace-id (:trace-id child)})
                detail
                (ontology/get-evolution-competency-question
                 ctx run-id (:question-id question))]
            (is linked-running? (pr-str linked-run))
            (is (uuid? root-trace-id))
            (is (= :running (:lifecycle linked-run)))
            (is (= :running (:status root-before-cancel)))
            (is (= :completed (:status derive-tick)) (pr-str derive-tick))
            (is (nil? (::anom/category derive-result)) (pr-str derive-result))
            (is (= run-id (:run question)))
            (is (= :success (:status child)) (pr-str child))
            (is (= :completed (:status child-tick)) (pr-str child-tick))
            (is terminal? (pr-str cancellation))
            (is (= :terminal (:lifecycle terminal-run)))
            (is (= :cancelled (:outcome terminal-run)))
            (is (= :cancelled-by-caller (:termination-reason terminal-run)))
            (is (= :cancelled (:status root-after-cancel)))
            (is (= :cancelled (:outcome cancellation)) (pr-str cancellation))
            (is (= ::anom/conflict (::anom/category result)) (pr-str result))
            (is (zero? before))
            (is (= before (projection-event-count ctx run-id)))
            (is (empty? (:evaluations detail)))
            (reset! stable-snapshot {:event-count before :detail detail}))
          (finally
            (deliver release :released)
            (let [finished (deref running-call 5000 ::run-timeout)]
              (is (not= ::run-timeout finished) (pr-str finished)))
            (when-let [{:keys [event-count detail]} @stable-snapshot]
              (is (= event-count (projection-event-count ctx run-id))
                  "releasing the test fence cannot land a late evaluation snapshot")
              (is (= detail
                     (ontology/get-evolution-competency-question
                      ctx run-id (:question-id detail)))))
            (reset! hold-execution-fence nil)))))))

(deftest valid-descriptor-catalog-derives-provenance-identities-and-digests
  (testing "a descriptor-only capability result succeeds and the server owns every frozen fact"
    (h/with-async-test-context [ctx]
      (let [fixture (publish-fixture! ctx)
            behaviors (publish-producer-behaviors! ctx)
            boot (bootstrap-run! ctx fixture)
            passes (select-containers-and-revisions!
                    ctx (:run-id boot) (:ontology-id boot))
            run (ontology/get-evolver-run ctx (:run-id boot))
            valid (valid-capability-result passes behaviors)
            calls (atom 0)
            ctx' (assoc ctx :ontology/competency-question-producer-catalog-fn
                        (fn [input]
                          (swap! calls inc)
                          (is (map? input)
                              "the capability receives projected facts, not Grain state")
                          valid))
            evaluated (evaluate-question! ctx' fixture boot)
            catalog (get-in evaluated [:detail :evaluations 0 :producer-catalog])
            first-scope (get-in valid [:candidates 0 :scope])
            before-replay-events (projection-event-count ctx (:run-id boot))
            replay-calls (atom 0)
            replay-ctx
            (assoc ctx :ontology/competency-question-producer-catalog-fn
                   (fn [_]
                     (swap! replay-calls inc)
                     (throw (ex-info
                             "stable replay must not ask the capability to re-author facts"
                             {}))))
            replay
            (ontology/reconcile-competency-question-evaluation!
             replay-ctx
             {:command/id (random-uuid)
              :run-id (:run-id boot)
              :question-id (get-in boot [:question :question-id])
              :execution-trace-id (:trace-id evaluated)})
            replay-detail
            (ontology/get-evolution-competency-question
             ctx (:run-id boot) (get-in boot [:question :question-id]))
            replay-catalog
            (get-in replay-detail [:evaluations 0 :producer-catalog])]
        (is (descriptor-only-capability-result? valid))
        (is (= first-scope
               {:kind (:kind first-scope)
                :pass (:pass first-scope)
                :container-names (vec (:container-names first-scope))})
            "QuestionProducerScope is structurally equal by value")
        (is (not= first-scope (assoc first-scope :container-names [])))
        (is (= 1 @calls))
        (is (nil? (::anom/category (:result evaluated))) (pr-str evaluated))
        (is (= (expected-source-coordinates passes)
               (mapv coordinate (:producers catalog))))
        (is (= [[:reconcile-attributed-inputs :no-attributed-inputs]
                [:apply-axioms :no-durable-axiom-inputs]]
               (mapv (juxt :producer-kind :reason) (:exclusions catalog))))
        (is (= (:question-producer-policy-id run) (:policy-id catalog)))
        (is (= (:question-producer-policy-version run) (:policy-version catalog)))
        (is (uuid? (:catalog-id catalog)))
        (is (every? uuid? (map :producer-id (:producers catalog))))
        (is (every? uuid? (map :exclusion-id (:exclusions catalog))))
        (is (every? string?
                    (concat [(:input-digest catalog) (:result-digest catalog)]
                            (map :input-digest (:producers catalog))
                            (map :input-digest (:exclusions catalog)))))
        (is (= (:result evaluated) replay))
        (is (zero? @replay-calls))
        (is (= before-replay-events
               (projection-event-count ctx (:run-id boot))))
        (is (= catalog replay-catalog)
            "policy provenance, identities, and digests are stable public readback facts")))))

(deftest malformed-catalog-results-are-atomically-rejected
  (testing "each public-falsifiable case mutates one clause of a complete descriptor-only result"
    (doseq [[case-name changed-clause corrupt]
            [[:invalid-candidate-recipe :candidates
              #(assoc-in % [:candidates 0 :producer-kind] :terminate)]
             [:invalid-candidate-scope :candidates
              #(assoc-in % [:candidates 0 :scope :pass] (random-uuid))]
             [:non-durable-candidate-input :candidates
              #(assoc-in % [:candidates 0 :input-references] ["transient/input"])]
             [:invalid-exclusion :exclusions
              #(assoc-in % [:exclusions 0 :reason] :budget-unavailable)]
             [:incomplete-structural-superset :candidates
              #(update % :candidates (comp vec rest))]
             [:wrong-coordinate-expansion :candidates
              (fn [catalog]
                (let [index (first-extraction-index catalog)
                      all-names (get-in catalog [:candidates 0 :scope :container-names])
                      source-references (get-in catalog [:candidates 0 :input-references])
                      revision-reference
                      (last (get-in catalog [:candidates index :input-references]))]
                  (-> catalog
                      (assoc-in [:candidates index :scope :container-names]
                                all-names)
                      (assoc-in [:candidates index :input-references]
                                (conj (vec source-references)
                                      revision-reference)))))]
             [:duplicate-coordinate :candidates
              #(update % :candidates conj (first (:candidates %)))]
             [:noncanonical-order :candidates
              #(update % :candidates (comp vec reverse))]]]
      (h/with-async-test-context [ctx]
        (let [fixture (publish-fixture! ctx)
              behaviors (publish-producer-behaviors! ctx)
              boot (bootstrap-run! ctx fixture)
              passes (select-containers-and-revisions!
                      ctx (:run-id boot) (:ontology-id boot))
              valid (valid-capability-result passes behaviors)
              invalid (corrupt valid)
              calls (atom 0)
              ctx' (assoc ctx :ontology/competency-question-producer-catalog-fn
                          (fn [input]
                            (swap! calls inc)
                            (is (map? input)
                                "the injected policy receives projected facts, not Grain state")
                            invalid))
              result (:result (evaluate-question! ctx' fixture boot))]
          (testing (name case-name)
            (is (descriptor-only-capability-result? valid))
            (is (not= valid invalid))
            (is (= (dissoc valid changed-clause)
                   (dissoc invalid changed-clause))
                "the case mutates only its named top-level clause")
            (is (= 1 @calls))
            (assert-anomaly-without-partial-snapshot!
             ctx (:run-id boot) result)))))))

(def ev9a-obligation->test
  {"enum-comparable.QuestionProducerKind"
   #'evaluation-freezes-the-canonical-structural-superset
   "enum-comparable.QuestionProducerScopeKind"
   #'evaluation-freezes-the-canonical-structural-superset
   "enum-comparable.QuestionProducerExclusionReason"
   #'evaluation-freezes-the-canonical-structural-superset
   "value-equality.QuestionProducerScope"
   #'valid-descriptor-catalog-derives-provenance-identities-and-digests
   "entity-fields.QuestionProducerScope"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.EvolverRun.question_producer_catalogs"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.EvolverRun.question_producer_exclusions"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-fields.CompetencyQuestion"
   #'derive-is-run-owned-replay-safe-and-publicly-readable
   "entity-optional.CompetencyQuestion.verdict"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-optional.CompetencyQuestion.evaluated_at"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestion.evaluations"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestion.producers"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestion.producer_catalogs"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestion.producer_exclusions"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-fields.CompetencyQuestionEvaluation"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestionEvaluation.producers"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestionEvaluation.producer_exclusions"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestionEvaluation.producer_catalog"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-fields.CompetencyQuestionProducerCatalog"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestionProducerCatalog.producers"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-relationship.CompetencyQuestionProducerCatalog.exclusions"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-fields.CompetencyQuestionProducerExclusion"
   #'evaluation-freezes-the-canonical-structural-superset
   "entity-fields.CompetencyQuestionProducer"
   #'evaluation-freezes-the-canonical-structural-superset
   "rule-success.DeriveCompetencyQuestions"
   #'derive-is-run-owned-replay-safe-and-publicly-readable
   "rule-failure.DeriveCompetencyQuestions.1"
   #'derive-is-run-owned-replay-safe-and-publicly-readable
   "rule-success.EvaluateCompetencyQuestion"
   #'valid-descriptor-catalog-derives-provenance-identities-and-digests
   "rule-failure.EvaluateCompetencyQuestion.1"
   #'non-running-run-rejects-successful-evaluation-evidence-atomically
   "rule-failure.EvaluateCompetencyQuestion.2"
   #'invalid-evaluation-evidence-never-lands-a-partial-snapshot
   "rule-failure.EvaluateCompetencyQuestion.4"
   #'invalid-evaluation-evidence-never-lands-a-partial-snapshot
   "rule-failure.EvaluateCompetencyQuestion.5"
   #'invalid-evaluation-evidence-never-lands-a-partial-snapshot
   "rule-failure.EvaluateCompetencyQuestion.6"
   #'invalid-evaluation-evidence-never-lands-a-partial-snapshot
   "rule-failure.EvaluateCompetencyQuestion.7"
   #'malformed-catalog-results-are-atomically-rejected
   "rule-failure.EvaluateCompetencyQuestion.8"
   #'malformed-catalog-results-are-atomically-rejected
   "rule-failure.EvaluateCompetencyQuestion.9"
   #'malformed-catalog-results-are-atomically-rejected
   "rule-failure.EvaluateCompetencyQuestion.10"
   #'malformed-catalog-results-are-atomically-rejected
   "rule-failure.EvaluateCompetencyQuestion.11"
   #'malformed-catalog-results-are-atomically-rejected
   "rule-failure.EvaluateCompetencyQuestion.12"
   #'malformed-catalog-results-are-atomically-rejected
   "rule-failure.EvaluateCompetencyQuestion.13"
   #'evaluation-replay-returns-the-frozen-snapshot-without-reinvocation
   "rule-success.ReplayCompetencyQuestionEvaluation"
   #'evaluation-replay-returns-the-frozen-snapshot-without-reinvocation
   "rule-failure.ReplayCompetencyQuestionEvaluation.1"
   #'evaluation-replay-returns-the-frozen-snapshot-without-reinvocation
   "invariant.CompetencyQuestionProducerScopeIsExact"
   #'evaluation-freezes-the-canonical-structural-superset
   "invariant.CompetencyQuestionProducerPolicyIsPinnedPerRun"
   #'valid-descriptor-catalog-derives-provenance-identities-and-digests
   "invariant.CompetencyQuestionProducerExclusionsAreAdmissionEvidenceOnly"
   #'evidence-gap-and-budget-cannot-author-catalog-membership})

(deftest obligation-map-is-the-exact-ev9a-slice
  (is (= 43 (count ev9a-obligation->test)))
  (is (every? var? (vals ev9a-obligation->test))))
