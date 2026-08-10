(ns ai.obney.orc.ontology.reg2-empty-extraction-wiring-test
  "REG-2, hand-authored cycles — the cases the propagated contract does not cover,
   and the one that matters most: the refusal must be REACHABLE FROM THE PRODUCTION
   PATH, and it must stop the run WITHOUT erasing what an earlier source already
   landed.

   The measured pseo incident was a false-green CHAIN: extraction produced zero
   concepts, then reconcile, axiom and embed each reported `:success` on the empty
   set. Making `delegate-model-extract!` refuse is only half the fix if the caller
   then laundered the refusal anyway — so the multi-source cycle here drives the
   REAL production caller (`run-central-evolver!` → the real
   `delegate-model-extract!`) with only the Model faked, and reads the graph back
   from the projection rather than trusting a return value.

   The pure cycles pin the two boundaries the propagated set leaves open: drafts
   arriving as `nil` rather than `[]` (the same empty extraction), and a delegate
   that FAILED (extraction never completed — its own diagnosis is the better one
   and must not be overwritten by this rule)."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.core.graph-context-snapshot :as gcs]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(def ^:private spec-with-types
  {:entity-types [{:type "Thing" :kind "entity" :uri-keying-fields ["thing id"]}]})

(def ^:private the-vocabulary
  {:canonical-entity-types (:entity-types spec-with-types)})

(defn- create-test-ontology!
  [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "REG-2 fixture " (random-uuid))
         :scope :custom})))

;; ---------------------------------------------------------------------------
;; Pure cycles the propagated set leaves open.
;; ---------------------------------------------------------------------------

(defn- fake-delegate [status spec drafts]
  (fn [_ctx _opts]
    (cond-> {:status status
             :tick-id (random-uuid)
             :outputs {:model-spec spec
                       :candidate-axioms {:axioms []}
                       :concept-drafts drafts
                       :relationship-drafts []
                       :extraction-report {}}}
      (not= :success status) (assoc :error "the extract sheet timed out"))))

(defn- run-mx [status spec drafts]
  (ce/delegate-model-extract!
   nil {:source {:type :excel :path "/tmp/x.xlsx"} :goal "g" :profile {}
        :vocabulary the-vocabulary
        :pipeline-sheet-id :unused
        :delegate-fn (fake-delegate status spec drafts)}))

(deftest drafts-arriving-as-nil-are-the-same-empty-extraction-test
  (testing "the Model node writing NOTHING at all for :concept-drafts (nil, not an
            empty vector — the blackboard read-back's other empty shape) is the SAME
            empty extraction and must fail identically. If the two shapes diverged,
            the exact failure mode this slice exists to catch could slip through on
            the nil path"
    (let [out (run-mx :success spec-with-types nil)]
      (is (= :failed-at-empty-extraction (:status out)))
      (is (= :extraction-yielded-no-drafts (:reason (:error out))))
      (is (= [] (:concept-drafts out))
          "and the envelope still normalizes the drafts to an empty vector"))))

(deftest a-failed-delegate-keeps-its-own-diagnosis-test
  (testing "extraction that never COMPLETED is not an empty extraction. A delegate
            that failed already carries the more specific cause (here: a timeout);
            overwriting it with :failed-at-empty-extraction would destroy the real
            diagnosis and make every extract-stage failure look like the same bug"
    (let [out (run-mx :timeout spec-with-types [])]
      (is (not= :failed-at-empty-extraction (:status out)))
      (is (= :timeout (:status out)) "the delegate's own status survives")
      (is (= "the extract sheet timed out" (:error out))
          "and so does its own error"))))

;; ---------------------------------------------------------------------------
;; The production-path cycle: A extracts, B is empty.
;; ---------------------------------------------------------------------------

(def ^:private source-a {:type :csv :path "A"})
(def ^:private source-b {:type :csv :path "B"})

(defn- drafts-for
  "Source A yields a draft; source B yields none — the measured pseo shape."
  [source]
  (if (= source-a source)
    [{:uri "thing/1"
      :label "T1"
      :description "Synthetic thing."
      :entity-type "Thing"}]
    []))

(deftest an-empty-source-stops-the-run-without-erasing-an-earlier-sources-work-test
  (testing "REACHABILITY + BLAST RADIUS. Source A extracts and lands; source B
            declares types and extracts NOTHING. B must fail the run loudly with a
            readable reason — and A's landed concepts must still be in the graph,
            because a later source's broken transform is no reason to discard work
            that already committed"
    (h/with-async-test-context [ctx]
      (let [oid (create-test-ontology! ctx)
            reconciled (atom [])
            result
            (ce/run-central-evolver!
             ctx {:ontology-id oid
                  :sources [source-a source-b]
                  :goal "g"
                  :survey-fn (fn [_ _] {:status :success
                                        :profile {:entity-candidates ["Thing"]}})
                  :derive-cqs-fn (fn [_ _] {:status :success
                                            :competency-questions ["Q1"]})
                  :synthesize-vocab-fn (fn [_ _] {:status :success
                                                  :vocabulary the-vocabulary})
                  :select-fn (fn [_ _] {:selected-containers nil :selection-report {}})
                  ;; the REAL gate — only the Model is faked.
                  :model-extract-fn
                  (fn [c opts]
                    (ce/delegate-model-extract!
                     c (assoc opts :delegate-fn
                              (fake-delegate :success spec-with-types
                                             (drafts-for (:source opts))))))
                  :reconcile-fn
                  (fn [c {:keys [concept-drafts]}]
                    (swap! reconciled conj concept-drafts)
                    (ontology/compile-discovery-source!
                     c oid {:status :emitted-drafts
                            :emitted-concepts (mapv #(select-keys % [:uri :label :description])
                                                    concept-drafts)
                            :emitted-relationships []})
                    {:status :success})
                  :axiom-fn (fn [_ _] {:status :success})
                  :embed-fn (fn [_ _] {:status :success})
                  :build-fn (fn [_ _] {:status :complete})
                  :gate-fn (fn [_ _] {:graph-health {:pass-rate 1.0 :unknown-rate 0.0}
                                      :evaluated [{:cq-text "Q1" :verdict :pass}]
                                      :cq-verdict [{:cq-text "Q1" :verdict :pass}]})})]
        ;; --- the run FAILS, and names the source + the stage ---
        (is (= :failed-at-model-extract (:status result))
            "the run does not complete green with a source that extracted nothing")
        (is (= source-b (:failed-source result))
            "and it names B — the source that yielded nothing — not A")
        (is (= :extraction-yielded-no-drafts (:reason (:error result)))
            "the readable reason travels all the way out to the run envelope")

        ;; --- B never laundered the empty set through the downstream stages ---
        (is (= 1 (count @reconciled))
            "reconcile ran for A only — B's empty set never reached it")
        (let [reports (:source-reports result)
              b-report (first (filter #(= "B" (-> % :source :path)) reports))]
          (is (= 2 (count reports))
              "both sources are still readable in the per-source reports")
          (is (= 0 (-> b-report :extracted :concepts)))
          (is (= :not-run (-> b-report :reconcile :status))
              "B's reconcile reports :not-run — never the :success it used to claim")
          (is (= :not-run (-> b-report :axiom :status)))
          (is (= :not-run (-> b-report :embed :status))))

        ;; --- and A's landed work SURVIVES (read from the projection) ---
        (is (contains? (gcs/landed-entity-types ctx oid) "thing")
            "A's concepts are still in the graph — B's failure erased nothing")))))
