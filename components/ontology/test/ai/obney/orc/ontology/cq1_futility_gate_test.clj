(ns ai.obney.orc.ontology.cq1-futility-gate-test
  "CQ-1 — the PRE-RECONCILE futility gate. The CQ-objective loop's focal
   :extract/:model close runs model→extract→RECONCILE→embed. The reconcile is the
   dominant cost (probes every draft against the graph). When a focal re-extract is
   a near-total RE-MINT — its drafts add (almost) no NEW distinct canonical concept
   URI vs the current graph — the reconcile is FUTILE: it re-processes ~all drafts
   at full cost to land nothing new toward the failing CQ (an :extract CQ = 'a
   MISSING ENTITY the source has but the graph lacks'; if the re-extract yields no
   such new entity, the CQ is unanswerable-by-extraction).

   The gate computes, AFTER extract and BEFORE reconcile, the new-distinct-URI
   fraction (new / drafts). Below a small cost-guard epsilon it SKIPS the reconcile
   AND the embed, returns `:futile? true`, and the loop marks the CQ unanswerable
   WITHOUT re-gating (nothing landed) — terminating `:all-remaining-unanswerable`
   instead of burning the budget on repeated futile re-extracts.

   The epsilon (default 0.01) is a documented cost-guard, grounded against the real
   pseo store (18,439 landed; iteration-2's +10 new = 0.000542 fraction → futile;
   ~185+ new distinct entities on an 18k re-extract stays productive), NOT fitted to
   pseo's exact +10."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(defn- land-one! [ctx oid uri label]
  (ontology/compile-discovery-source!
   ctx oid {:status :emitted-drafts
            :emitted-concepts [{:uri uri :label label
                                :description (str label " fixture concept")}]
            :emitted-relationships []}))

(defn- create-test-ontology! [ctx]
  (:ontology-id
   (ontology/create-ontology!
    ctx {:name (str "CQ-1 fixture " (random-uuid))
         :scope :custom})))

;; =============================================================================
;; Cycle 1 — a near-total RE-MINT focal :extract close (0 new distinct URIs) SKIPS
;; the reconcile (a spy proves ZERO invocations) and returns :futile? true.
;; =============================================================================

(deftest cycle1-all-remint-extract-close-skips-reconcile-and-is-futile-test
  (testing "focal-close! (:extract) whose drafts are ALL already in the graph (0 new
            distinct URIs) does NOT call the reconcile-fn (nor embed-fn) and returns
            :futile? true with :reconcile-status :skipped-futile"
    (h/with-async-test-context [ctx]
      (let [oid (random-uuid)
            reconcile-calls (atom 0)
            embed-calls (atom 0)
            ;; the graph already holds a and b; the re-extract re-mints exactly them.
            graph-uris #{"concept:a" "concept:b"}
            r (#'ce/focal-close!
               ctx {:route :extract :ontology-id oid :source {:type :csv :path "x"}
                    :goal "g" :profile {} :vocabulary nil
                    :pipeline-sheet-id (random-uuid) :source-uri-sets nil
                    :graph-concept-uris graph-uris
                    :seams {:model-extract-fn
                            (fn [_ _] {:status :success
                                       :concept-drafts [{:uri "concept:a"} {:uri "concept:b"}]
                                       :relationship-drafts [] :embed-fields []})
                            :reconcile-fn (fn [_ _] (swap! reconcile-calls inc)
                                            {:status :success})
                            :embed-fn (fn [_ _] (swap! embed-calls inc) {:status :success})}})]
        (is (true? (:futile? r)) "a near-total re-mint is FUTILE")
        (is (zero? @reconcile-calls) "the reconcile is SKIPPED — the ~18min cost is not paid")
        (is (zero? @embed-calls) "the embed is skipped too")
        (is (= :skipped-futile (:reconcile-status r)))
        (is (= :ok (:status r)) "a futile skip is an honest :ok close (nothing failed)")
        (is (= 0 (:new-concept-uris r)) "surfaces the new-distinct count")))))

;; =============================================================================
;; Cycle 2 — a PRODUCTIVE focal :extract close (drafts add substantial NEW distinct
;; URIs) still calls the reconcile + embed (behavior-preserving; no false-skip).
;; =============================================================================

(deftest cycle2-productive-extract-close-still-reconciles-test
  (testing "focal-close! (:extract) whose drafts add substantial NEW distinct URIs
            (fraction >> epsilon) is NOT futile: the reconcile-fn AND embed-fn run,
            and the return threads the reconcile status (no :futile? flag)"
    (h/with-async-test-context [ctx]
      (let [oid (random-uuid)
            reconcile-calls (atom 0)
            embed-calls (atom 0)
            ;; graph holds only a; the re-extract adds 4 genuinely-new entities.
            graph-uris #{"concept:a"}
            r (#'ce/focal-close!
               ctx {:route :extract :ontology-id oid :source {:type :csv :path "x"}
                    :goal "g" :profile {} :vocabulary nil
                    :pipeline-sheet-id (random-uuid) :source-uri-sets nil
                    :graph-concept-uris graph-uris
                    :seams {:model-extract-fn
                            (fn [_ _] {:status :success
                                       :concept-drafts [{:uri "concept:a"} {:uri "concept:w"}
                                                        {:uri "concept:x"} {:uri "concept:y"}
                                                        {:uri "concept:z"}]
                                       :relationship-drafts [] :embed-fields []})
                            :reconcile-fn (fn [_ _] (swap! reconcile-calls inc)
                                            {:status :success
                                             :reconcile-report {:landed {:concepts-emitted 4}}})
                            :embed-fn (fn [_ _] (swap! embed-calls inc) {:status :success})}})]
        (is (not (:futile? r)) "a substantial-new-entity re-extract is NOT futile")
        (is (= 1 @reconcile-calls) "the productive reconcile RUNS (unchanged)")
        (is (= 1 @embed-calls) "the productive embed RUNS (unchanged)")
        (is (= :success (:reconcile-status r)) "the reconcile status is threaded as before")
        (is (not= :skipped-futile (:reconcile-status r)))))))

;; =============================================================================
;; Cycle 3 — cq-objective-loop! CONSUMES :futile?: a CQ that routes :extract and
;; closes FUTILE is marked unanswerable and the loop terminates
;; :all-remaining-unanswerable WITHOUT re-gating and WITHOUT another futile
;; re-extract (NOT :budget-exhausted).
;; =============================================================================

(deftest cycle3-loop-consumes-futile-and-terminates-unanswerable-test
  (testing "a failing CQ that routes :extract whose focal close is FUTILE (a
            near-total re-mint) is marked unanswerable on the FIRST attempt; the
            reconcile is NEVER called and the loop does NOT re-gate — it terminates
            :all-remaining-unanswerable in one iteration, not a budget spin"
    (h/with-async-test-context [ctx]
      (let [oid (create-test-ontology! ctx)
            close-calls (atom 0)
            gate-calls (atom 0)
            reconcile-calls (atom 0)]
        ;; the graph already holds the exact URI the re-extract re-mints.
        (land-one! ctx oid "concept:dup" "Dup")
        (let [gate-fn (fn [_ _] (swap! gate-calls inc)
                        {:graph-health {:pass-rate 0.0 :unknown-rate 1.0}
                         :evaluated [{:cq-text "Q" :verdict :fail}]
                         :cq-verdict [{:cq-text "Q" :verdict :fail}]})
              route-fn (fn [_ _] {:route :extract :reasoning "try re-extract"})
              ;; the re-extract's drafts are ALL already in the graph (0 new) — and it
              ;; lands NOTHING (production extract does not land; reconcile would).
              model-extract-fn (fn [_ _] (swap! close-calls inc)
                                 {:status :success
                                  :concept-drafts [{:uri "concept:dup"}]
                                  :relationship-drafts [] :embed-fields []})
              reconcile-fn (fn [_ _] (swap! reconcile-calls inc) {:status :success})
              result (ce/cq-objective-loop!
                      ctx {:ontology-id oid :source {:type :csv :path "x"} :goal "g" :profile {}
                           :evolver-config {:max-iterations 5}
                           :pipeline-sheet-id (random-uuid) :route-sheet-id (random-uuid)
                           :gate-fn gate-fn :route-fn route-fn
                           :model-extract-fn model-extract-fn
                           :reconcile-fn reconcile-fn :embed-fn (fn [_ _] {:status :success})})]
          (is (= :failed-cq (:status result)) "NOT false-green")
          (is (= :all-remaining-unanswerable (get-in result [:cq-loop :termination-reason]))
              "a futile extract close → unanswerable, NOT a budget spin")
          (is (= ["Q"] (get-in result [:cq-loop :unanswerable-cqs])))
          (is (= 1 @close-calls) "ONE futile close, then stop — not max-iterations (5)")
          (is (zero? @reconcile-calls) "the ~18min reconcile is NEVER paid on a futile close")
          (is (= 1 @gate-calls) "no RE-GATE after a futile close (nothing landed)")
          (is (true? (get-in result [:cq-loop :history 0 :futile?]))
              "the history entry records the futile close"))))))
