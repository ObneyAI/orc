(ns ai.obney.orc.ontology.w1b-container-shape-persist-test
  "W1b — persist the container shape verdict.

   W1a made container-shape classification exact (whole-container stats).
   W1b persists each shape verdict as an :ontology/container-shape-classified
   event so a future forensic reads the verdict directly from the log instead
   of re-inferring it. Pure observability — it changes NO selection decision.

   Tested end-to-end through the PUBLIC command + query seams against a real
   in-memory Grain event store (commands dispatched through cp/process-command
   so the Malli gate actually fires; the query reads raw events by tag). The
   wiring cycles drive the real `delegate-select-containers!` seam with injected
   fake list-fn / stream-fn (no live source, no live LLM) and assert:
   (3) one event per classified container, selection unchanged;
   (4) emission is best-effort — a throwing dispatch (or a missing ontology-id)
       never fails selection.

   Cycles:
   1. Command → event → query round-trip; all verdict fields intact.
   2. A wide container (> the 200-column cap) caps :header / :stats and
      surfaces :columns-truncated — never a silent drop.
   3. delegate-select-containers! on a multi-container fake source emits one
      event per container; :selected-containers is unchanged vs the no-emit path.
   4. Best-effort — a throwing-store ctx (and a nil-ontology-id ctx) still
      return the correct :selected-containers."
  (:require [clojure.test :refer [deftest testing is]]
            ;; Schema + handler registration — required so the command-processor
            ;; Malli gate and the event-store append validator see the new schemas.
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.central-evolver :as ce]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [cognitect.anomalies :as anom]))

;; =============================================================================
;; Test context — in-memory Grain store, the same pattern the S14 command+query
;; tests use so the Malli command gate fires through cp/process-command.
;; =============================================================================

(defn- create-context []
  (rmp/l1-clear!)
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/w1b-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))]
    {:event-store event-store
     :cache cache
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     :event-pubsub ps
     ::cache-dir cache-dir}))

(defn- stop-context [ctx]
  (rmp/l1-clear!)
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [es (:event-store ctx)] (es/stop es))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)]
     (try ~@body (finally (stop-context ~sym)))))

(defn- record-shape! [ctx command-body]
  (cp/process-command
   (assoc ctx :command
          (merge {:command/name :ontology/record-container-shape
                  :command/id (random-uuid)
                  :command/timestamp (time/now)}
                 command-body))))

(defn- list-shapes [ctx ontology-id]
  (:query/result
   (queries/ontology-list-container-shapes
    (assoc ctx :query {:ontology-id ontology-id}))))

;; =============================================================================
;; Cycle 1 — Command → event → query round-trip, all fields intact
;; =============================================================================

(def ^:private sample-stats
  [{:col "subject_id" :distinct-ratio 1.0 :numeric-frac 0.0}
   {:col "period" :distinct-ratio 0.25 :numeric-frac 0.0}
   {:col "value" :distinct-ratio 0.9 :numeric-frac 1.0}])

(deftest record-container-shape-round-trips-all-fields
  (testing "Dispatching :ontology/record-container-shape emits ONE
            :ontology/container-shape-classified event; list-container-shapes
            returns the verdict with every field intact."
    (with-test-ctx [ctx]
      (let [ontology-id (random-uuid)
            body {:ontology-id ontology-id
                  :source-type :excel
                  :source-path "/data/workbook.xlsx"
                  :container-name "Occupations"
                  :shape :entity
                  :keep? true
                  :roles {:key "subject_id"}
                  :bounded-sample? false
                  :row-count 4200
                  :header ["subject_id" "period" "value"]
                  :stats sample-stats}
            result (record-shape! ctx body)]
        (is (not (some? (::anom/category result)))
            (str "Command must succeed for a well-formed verdict — got "
                 (::anom/category result) " : " (::anom/message result)
                 " : " (:error/explain result)))
        (let [events (:command-result/events result)]
          (is (= 1 (count events)) "Exactly one event per command")
          (let [e (first events)]
            (is (= :ontology/container-shape-classified (:event/type e)))
            (is (contains? (set (:event/tags e)) [:ontology ontology-id])
                "Event tagged [:ontology ontology-id]")
            (is (some? (:recorded-at e)) ":recorded-at stamped")
            (is (not (contains? e :columns-truncated))
                "No cap fired → :columns-truncated absent")))
        (let [verdicts (list-shapes ctx ontology-id)]
          (is (= 1 (count verdicts)) "Query returns the single verdict")
          (let [v (first verdicts)]
            (is (= ontology-id (:ontology-id v)))
            (is (= :excel (:source-type v)))
            (is (= "/data/workbook.xlsx" (:source-path v)))
            (is (= "Occupations" (:container-name v)))
            (is (= :entity (:shape v)))
            (is (= true (:keep? v)))
            (is (= {:key "subject_id"} (:roles v)))
            (is (= false (:bounded-sample? v)))
            (is (= 4200 (:row-count v)))
            (is (= ["subject_id" "period" "value"] (:header v)))
            (is (= sample-stats (:stats v)) "Per-column stats intact")))))))

(deftest keep-false-and-absent-roles-are-honest
  (testing "A dropped container (keep? false, roles nil) records keep? false
            and OMITS :roles — absent stays absent, false is not a drop."
    (with-test-ctx [ctx]
      (let [ontology-id (random-uuid)]
        (record-shape! ctx {:ontology-id ontology-id
                            :container-name "brdg"
                            :shape :bridge
                            :keep? false
                            :row-count 64
                            :header ["a-id" "b-id"]
                            :stats [{:col "a-id" :distinct-ratio 0.5 :numeric-frac 0.0}
                                    {:col "b-id" :distinct-ratio 0.5 :numeric-frac 0.0}]})
        (let [v (first (list-shapes ctx ontology-id))]
          (is (= false (:keep? v)) "keep? false is recorded, not dropped")
          (is (= :bridge (:shape v)))
          (is (not (contains? v :roles)) "nil roles omitted — absent stays absent"))))))

;; =============================================================================
;; Cycle 2 — Wide container caps :header / :stats + surfaces :columns-truncated
;; =============================================================================

(deftest wide-container-caps-header-and-stats-and-surfaces-truncation
  (testing "A container with 300 columns (> the 200-column cap) caps :header
            and :stats to 200 and records :columns-truncated 100 — an honest
            surface, never a silent drop."
    (with-test-ctx [ctx]
      (let [ontology-id (random-uuid)
            n 300
            wide-header (mapv #(str "c" %) (range n))
            wide-stats (mapv (fn [i] {:col (str "c" i)
                                      :distinct-ratio (double (/ (inc i) n))
                                      :numeric-frac 1.0})
                             (range n))
            result (record-shape! ctx {:ontology-id ontology-id
                                       :container-name "very-wide"
                                       :shape :wide-stats
                                       :keep? true
                                       :row-count 85000
                                       :header wide-header
                                       :stats wide-stats})]
        (is (not (some? (::anom/category result)))
            (str "Wide verdict must still land — got " (::anom/message result)
                 " : " (:error/explain result)))
        (let [v (first (list-shapes ctx ontology-id))]
          (is (= 200 (count (:header v))) ":header capped to 200 columns")
          (is (= 200 (count (:stats v))) ":stats capped to 200 columns")
          (is (= 100 (:columns-truncated v))
              ":columns-truncated records the 100 dropped columns")
          (is (= (take 200 wide-header) (:header v))
              "Cap keeps the FIRST 200 columns (prefix), not an arbitrary slice"))))))

;; =============================================================================
;; Fake multi-container source (mirrors container_select_test fixtures)
;; =============================================================================

(defn- rows [header n gens]
  (mapv (fn [i] (into {} (map (fn [h] [h ((gens h) i)]) header))) (range n)))

(def ^:private ent-rows
  (rows ["ent-key" "ent-title" "ent-desc"] 64
        {"ent-key"   #(str "E-" %)
         "ent-title" #(str "title-" (mod % 10))
         "ent-desc"  #(str "desc-" (mod % 7))}))

(def ^:private long-rows
  (rows ["long-key" "long-elem" "long-scale" "long-value" "long-err"] 64
        {"long-key"   (fn [_] "K-1")
         "long-elem"  #(str "elem-" (mod % 15))
         "long-scale" #(if (even? %) "IM" "LV")
         "long-value" #(str (+ 1.0 (* 0.13 %)))
         "long-err"   #(str (* 0.01 %))}))

(def ^:private bridge-rows
  (rows ["a-id" "a-name" "b-id" "b-name"] 64
        {"a-id"   #(str "A-" (mod % 3))
         "a-name" #(str "a-" (mod % 3))
         "b-id"   #(str "B-" (mod % 24))
         "b-name" #(str "b-" (mod % 24))}))

(def ^:private fake-containers [{:name "ent"} {:name "long"} {:name "brdg"}])
(def ^:private fake-samples {"ent" ent-rows "long" long-rows "brdg" bridge-rows})

(defn- fake-list-fn [_source] fake-containers)

(defn- paged-windows [all-rows {:keys [offset max-windows window]}]
  (let [all-rows (vec all-rows)
        total (count all-rows)
        offset (or offset 0)
        window (or window 100)
        max-windows (or max-windows 1000000)]
    (loop [o offset, wins [], nwin 0]
      (if (or (>= nwin max-windows) (>= o total))
        wins
        (let [end (min total (+ o window))]
          (recur end
                 (conj wins {:rows (subvec all-rows o end)
                             :next-offset end :exhausted? (>= end total)})
                 (inc nwin)))))))

(defn- fake-stream-fn [_source container opts]
  (paged-windows (get fake-samples (:name container)) opts))

(def ^:private fake-source {:type :excel :path "/does/not/matter.xlsx"})

;; Stub the OUTER LLM rank delegate so the wiring cycles stay OFFLINE +
;; deterministic (no network, no api key). A :failed result makes the rank
;; degrade to survivor list order — exactly the honest-degrade path. Shape
;; CLASSIFICATION (the thing W1b persists) is pure and runs regardless.
(defmacro with-stubbed-rank [& body]
  `(with-redefs [ce/delegate-subbehavior!
                 (fn [& _#] {:status :failed :error :stubbed-no-llm})]
     ~@body))

;; =============================================================================
;; Cycle 3 — delegate-select-containers! emits one event per container;
;; :selected-containers unchanged vs the no-emit path.
;; =============================================================================

(deftest delegate-select-containers-emits-one-event-per-container
  (testing "delegate-select-containers! on a 3-container fake source (real
            in-memory ctx + ontology-id) emits one
            :ontology/container-shape-classified event per container; the
            returned :selected-containers is unchanged vs the no-emit path."
    (with-test-ctx [ctx]
      (let [ontology-id (random-uuid)
            base-params {:source fake-source :goal "map occupations"
                         :list-fn fake-list-fn :stream-fn fake-stream-fn
                         :max-containers 10 :competency-questions []}
            ;; No-emit baseline: identical call with NO ontology-id → emission
            ;; guard skips; selection logic is untouched.
            no-emit (with-stubbed-rank (ce/delegate-select-containers! ctx base-params))
            ;; Emit path: same fakes, ontology-id supplied.
            with-emit (with-stubbed-rank
                        (ce/delegate-select-containers!
                         ctx (assoc base-params :ontology-id ontology-id)))
            verdicts (list-shapes ctx ontology-id)]
        (is (= 3 (count verdicts))
            "One shape event per classified container (ent / long / brdg)")
        (is (= #{"ent" "long" "brdg"} (set (map :container-name verdicts)))
            "Every container's verdict persisted by name")
        (is (= :excel (:source-type (first verdicts)))
            "Source-type threaded onto the event")
        (is (contains? (set (map :shape verdicts)) :bridge)
            "The bridge container's :bridge verdict is persisted (dropped-but-recorded)")
        (is (= (:selected-containers no-emit) (:selected-containers with-emit))
            "Selection return value is IDENTICAL with and without emission")
        (is (some? (:selection-report with-emit))
            "Selection still produces its report")))))

;; =============================================================================
;; Cycle 4 — Best-effort: a throwing dispatch (and a nil-ontology-id) never
;; fails selection.
;; =============================================================================

(defn- selected-names [sel]
  (into #{} (map :name) (or (:selected-containers sel) [])))

(deftest emission-is-best-effort-throwing-store-never-fails-selection
  (testing "With an ontology-id but a ctx whose event-store throws on append,
            delegate-select-containers! STILL returns the correct
            :selected-containers — selection never fails on a persistence error."
    (with-test-ctx [ctx]
      (let [ontology-id (random-uuid)
            base-params {:source fake-source :goal "map occupations"
                         :list-fn fake-list-fn :stream-fn fake-stream-fn
                         :max-containers 10 :competency-questions []}
            ;; Correct selection baseline (real store, no emission via nil id).
            good (with-stubbed-rank (ce/delegate-select-containers! ctx base-params))
            ;; Sabotage: keep :event-store present (so the emission guard passes)
            ;; but make every append throw. cp/process-command reaches append and
            ;; blows up; the per-container try/catch must swallow it.
            throwing-store (reify Object)
            broken-ctx (assoc ctx :event-store throwing-store)
            broken (with-stubbed-rank
                     (ce/delegate-select-containers!
                      broken-ctx (assoc base-params :ontology-id ontology-id)))]
        (is (some? (:selected-containers good))
            "Baseline selection produced a non-nil selection")
        (is (= (selected-names good) (selected-names broken))
            "Throwing-store selection matches the baseline — persistence error
             degraded to a no-op, selection unaffected")
        (is (not (nil? (:selected-containers broken)))
            "Selection did NOT collapse to nil (the outer honest-degrade path)")))))

(deftest emission-skipped-when-no-ontology-id
  (testing "Without an ontology-id the emission guard skips entirely — a real
            store carries ZERO shape events, and selection is correct."
    (with-test-ctx [ctx]
      (let [some-id (random-uuid)
            sel (with-stubbed-rank
                  (ce/delegate-select-containers!
                   ctx {:source fake-source :goal "map occupations"
                        :list-fn fake-list-fn :stream-fn fake-stream-fn
                        :max-containers 10 :competency-questions []}))]
        (is (some? (:selected-containers sel)) "Selection still works")
        (is (= [] (list-shapes ctx some-id))
            "No ontology-id → no events emitted (skipped, not errored)")))))

;; =============================================================================
;; Scope boundary — single-container source classifies nothing, emits nothing.
;; =============================================================================

(deftest single-container-source-emits-no-shape-event
  (testing "The ≤1-container early return (take-cap path) classifies nothing,
            so NO shape event is emitted even with an ontology-id present."
    (with-test-ctx [ctx]
      (let [ontology-id (random-uuid)
            sel (ce/delegate-select-containers!
                 ctx {:ontology-id ontology-id
                      :source {:type :csv :path "/single.csv"}
                      :goal "x"
                      :list-fn (constantly [{:name "only"}])
                      :stream-fn fake-stream-fn
                      :max-containers 10 :competency-questions []})]
        (is (nil? (:selected-containers sel))
            "Single-container source → nil selection (take-cap path)")
        (is (= [] (list-shapes ctx ontology-id))
            "No classification ran → no shape events persisted")))))
