(ns ai.obney.orc.ontology.ev1-minting-revision-wiring-test
  "EV-1 production tracer: central evolver records a Model-spec revision and
   threads its identity through the real Reconcile universal landing path."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.orc.ontology.core.reconcile-subbehavior :as reconcile]
            [cognitect.anomalies :as anom]))

(def ^:private source {:type :csv :path "ev1-source.csv"})

(def ^:private accepted-spec
  {:entity-types [{:type "Thing" :kind "entity"
                   :uri-keying-fields ["thing id"]}
                  {:type "ThingReading" :kind "observation"
                   :uri-keying-fields ["thing id" "period"]}]})

(def ^:private model-trace-id (random-uuid))

(defn- create-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "EV-1 wiring " (random-uuid)) :scope :custom})))

(defn- fake-model [_ctx _opts]
  {:status :success
   :tick-id (random-uuid)
   :outputs {:model-spec accepted-spec
             :candidate-axioms {:axioms []}
             :concept-drafts [{:uri "thing/1"
                               :label "Thing 1"
                               :description "An extracted thing."
                               :entity-type "Thing"
                               :provenance {:created-by "model-node"
                                            :trace-id model-trace-id}}]
             :relationship-drafts []
             :extraction-report {}}})

(deftest omitted-minting-revision-cannot-bypass-the-evolution-guard
  (h/with-async-test-context [ctx]
    (let [ontology-id (create-ontology! ctx)
          result (ontology/create-concept!
                  ctx ontology-id
                  {:uri "thing/omitted"
                   :label "Omitted"
                   :description "An extracted thing."
                   :scope :custom
                   :provenance {:kind :source-extracted
                                :source-reference "csv:ev1-source.csv"}})]
      (is (some? (::anom/category result)))
      (is (nil? (ontology/get-concept-by-uri ctx ontology-id "thing/omitted"))))))

(deftest unknown-minting-revision-is-rejected-before-landing
  (h/with-async-test-context [ctx]
    (let [ontology-id (create-ontology! ctx)
          result (ontology/create-concept!
                  ctx ontology-id
                  {:uri "thing/unknown"
                   :label "Unknown"
                   :description "An extracted thing."
                   :scope :custom
                   :provenance {:kind :source-extracted
                                :source-reference "csv:ev1-source.csv"}
                   :minting-revision-id (random-uuid)})]
      (is (some? (::anom/category result)))
      (is (nil? (ontology/get-concept-by-uri ctx ontology-id "thing/unknown"))))))

(deftest manual-concept-remains-valid-without-a-minting-revision
  (h/with-async-test-context [ctx]
    (let [ontology-id (create-ontology! ctx)
          result (ontology/create-concept!
                  ctx ontology-id
                  {:uri "thing/manual"
                   :label "Manual"
                   :description "A manually authored thing."
                   :scope :custom
                   :provenance {:kind :human-authored}})
          concept (ontology/get-concept-by-uri ctx ontology-id "thing/manual")]
      (is (nil? (::anom/category result)))
      (is (some? concept))
      (is (not (contains? concept :minting-revision-id))))))

(deftest manual-concept-cannot-claim-an-evolution-minting-revision
  (h/with-async-test-context [ctx]
    (let [ontology-id (create-ontology! ctx)
          recorded (ce/record-model-spec-revision! ctx ontology-id source accepted-spec)
          result (ontology/create-concept!
                  ctx ontology-id
                  {:uri "thing/manual-with-lineage"
                   :label "Manual with lineage"
                   :description "A manually authored thing."
                   :scope :custom
                   :provenance {:kind :human-authored
                                :source-reference (:source-id recorded)}
                   :minting-revision-id (:revision-id recorded)})]
      (is (some? (::anom/category result))
          "Minting revision is reserved for source-extracted Evolution concepts")
      (is (nil? (ontology/get-concept-by-uri
                 ctx ontology-id "thing/manual-with-lineage"))
          "the invalid manual lineage claim lands no Concept"))))

(deftest central-evolver-threads-minting-revision-through-reconcile
  (testing "the accepted revision and landed Concept agree through projections"
    (h/with-async-test-context [ctx]
      (let [ontology-id (create-ontology! ctx)
            result
            (ce/run-central-evolver!
             ctx {:ontology-id ontology-id
                  :sources [source]
                  :goal "Extract things"
                  :survey-fn (fn [_ _]
                               {:status :success
                                :profile {:entity-candidates ["Thing"]}})
                  :derive-cqs-fn (fn [_ _]
                                   {:status :success
                                    :competency-questions ["Which things exist?"]})
                  :synthesize-vocab-fn
                  (fn [_ _]
                    {:status :success
                     :vocabulary
                     {:canonical-entity-types
                      [{:type "Thing" :uri-keying-fields ["thing id"]}]}})
                  :select-fn (fn [_ _]
                               {:selected-containers nil :selection-report {}})
                  :model-extract-fn
                  (fn [c opts]
                    (ce/delegate-model-extract!
                     c (assoc opts :delegate-fn fake-model)))
                  :reconcile-fn reconcile/resolve-then-commit!
                  :axiom-fn (fn [_ _] {:status :success})
                  :embed-fn (fn [_ _] {:status :success})
                  :build-fn (fn [_ _] {:status :complete})
                  :gate-fn (fn [_ _]
                             {:graph-health {:pass-rate 1.0 :unknown-rate 0.0}
                              :evaluated [{:cq-text "Which things exist?"
                                           :verdict :pass}]
                              :cq-verdict [{:cq-text "Which things exist?"
                                            :verdict :pass}]})})
            source-id (ce/model-spec-source-id source)
            revision (ontology/get-current-model-spec ctx ontology-id source-id)
            concept (ontology/get-concept-by-uri ctx ontology-id "thing/1")
            resolved (ontology/get-model-spec-revision
                      ctx (:minting-revision-id concept))]
        (is (= :complete (:status result)))
        (is (some? revision) "the accepted Model-spec revision landed")
        (is (some? concept) "the real Reconcile path landed the Concept")
        (is (= :source-extracted (get-in concept [:provenance :kind])))
        (is (= source-id (get-in concept [:provenance :source-reference])))
        (is (= "model-node" (get-in concept [:provenance :created-by]))
            "Evolution lineage enriches rather than truncates prior provenance")
        (is (= model-trace-id (get-in concept [:provenance :trace-id]))
            "model trace provenance survives the universal landing path")
        (is (= (:event-id revision) (:minting-revision-id concept))
            "the Concept directly points to the revision read from projection")
        (is (= revision (:revision resolved))
            "the pointer resolves through the public revision read surface")
        (is (= ["thing id"]
               (-> resolved :revision :body :entity-types first
                   :uri-keying-fields))
            "the resolved revision retains its Identity keying scheme")
        (is (= ["thing id" "period"]
               (ontology/get-declared-grain
                ctx ontology-id source-id "ThingReading"))
            "the resolved governing revision retains its Declared grain")))))
