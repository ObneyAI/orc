(ns ai.obney.orc.ontology.behaviours-learn-test
  "Spec ontology BehavioursLearnFromTheRunsThatUseThem: a run counts toward each
   behaviour its classification assigned, as it counts toward its tree class, and a
   behaviour consolidates on its claims when enough such runs accrue; its claims'
   evidence is those runs.

   Every test drives the production path: a classification, a researcher campaign's
   terminal completion, the processors that record the verdict occurrence and count it,
   and the consolidator through a scripted provider."
  (:require [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.judge-runtime]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands :as ontology-commands]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]))

(def ^:private reply
  {:answer "ok"
   :operations [{:operation :add :kind :capability :content "Reconciles supplier invoices."}
                {:operation :add :kind :strength :content "Handles large batches."}]
   :capabilities ["x"] :strengths [] :weaknesses [] :representative-uses ["x"]
   :avoid-when [] :summary "scripted"})

(defn- provider! []
  (let [provider (keyword (str "bl-" (random-uuid)))]
    (orc/register-provider! provider {:provider :scripted :reply-fn (fn [_] reply)})
    provider))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [provider# (provider!)]
     (h/with-async-test-context [~sym {:context {:llm-provider provider#}}]
       ~@body)))

(defn- events-of [ctx types]
  (into [] (es/read (:event-store ctx) {:types types :tenant-id (:tenant-id ctx)})))

(defn- command! [ctx command]
  (h/run-and-apply! ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)} command)))

(defn- learning-on!
  "Switch the tenant's learning on, with its history already cut over."
  [ctx]
  (is (not (:cognitect.anomalies/category (ontology-commands/cut-over-and-convert! ctx))))
  (command! ctx {:command/name :evaluation/set-learning-judges-enabled :enabled? true})
  (is (h/settle-until! #(true? (evaluation/get-learning-judges-enabled? ctx)))))

(def ^:private behaviour-body
  {:capabilities ["a capability"] :strengths [] :weaknesses []
   :representative-uses ["a use"] :avoid-when ["the task is unrelated"]
   :summary "Reconciles invoices against the ledger." :version 1 :consolidated-from-event-count 0})

(defn- mint-behaviour!
  "A behaviour as the sandbox's mint affordance records it. Returns its id."
  [ctx name]
  (command! ctx {:command/name :classification/mint-behavioral-subtree
                 :name name :body behaviour-body :provenance :agent-minted
                 :minted-by-sheet-id (random-uuid) :minted-by-tick-id (random-uuid)})
  (:target-id (last (events-of ctx #{:classification/behavioral-subtree-minted}))))

(defn- assigned
  "A behaviour entry as classify-behaviors returns it."
  [behavior-id & {:keys [fresh-mint?] :or {fresh-mint? false}}]
  {:behavior-id behavior-id :confidence 0.9 :was-fresh-mint? fresh-mint? :reasoning "fits"
   :rerank-source :reranker})

(defn- run-campaign!
  "One classified researcher campaign that ends in a verdict: the classification (with
   `behaviors` when given), then the terminal completion. Returns [sheet tick node]."
  [ctx tree-class behaviors]
  (let [sheet (random-uuid) tick (random-uuid) node (random-uuid)]
    (command! ctx (cond-> {:command/name :classification/assign-task-class
                           :source-sheet-id sheet :source-tick-id tick :source-node-id node
                           :assigned-tree-id tree-class :confidence 0.9 :top-candidates []
                           :reasoning "fixture" :was-fresh-mint? false}
                    (some? behaviors) (assoc :behavioral-subtrees behaviors)))
    (command! ctx {:command/name :sheet/complete-node-execution
                   :sheet-id sheet :tick-id tick :node-id node :node-type :repl-researcher
                   :status :success :writes {} :duration-ms 10})
    [sheet tick node]))

(defn- relevant-toward [ctx target-type target-id]
  (filterv #(and (= target-type (:target-type %)) (= target-id (:target-id %)))
           (events-of ctx #{:living-description/relevant-learning-event-recorded})))

(defn- occurrences [ctx]
  (events-of ctx #{:harvest/tree-class-occurrence-recorded}))

(deftest a-run-counts-toward-the-behaviour-its-classification-assigned-once
  (with-ctx [ctx]
    (learning-on! ctx)
    (let [behaviour (mint-behaviour! ctx "bank-reconciliation")
          tree-class (random-uuid)]
      (run-campaign! ctx tree-class [(assigned behaviour)])
      (is (h/settle-until! #(= 1 (count (relevant-toward ctx :tree-fingerprint behaviour)))
                           :timeout-ms 30000)
          "the verdict occurrence is a relevant learning event for the behaviour")
      (testing "the same occurrence delivered twice counts once"
        (let [occurrence (first (occurrences ctx))]
          (is (= 1 (count (occurrences ctx))))
          (processors/on-tree-class-occurrence-recorded (assoc ctx :event occurrence))
          (processors/on-tree-class-occurrence-recorded (assoc ctx :event occurrence))
          (Thread/sleep 1500)
          (is (= 1 (count (relevant-toward ctx :tree-fingerprint behaviour)))
              "the relevant learning event is fenced on the occurrence's event id")
          (is (= (:event/id occurrence)
                 (:source-event-id (first (relevant-toward ctx :tree-fingerprint behaviour))))))))))

(defn- judge!
  "A judge's scored result for the run, as the judge runtime records it."
  [ctx sheet tick]
  (command! ctx {:command/name :evaluation/record-judge-score
                 :sheet-id sheet :node-id (random-uuid) :tick-id tick
                 :judge-name "verified-work" :judge-config {} :score 0.8
                 :feedback "The execution preserved the verified evidence and its supporting source."
                 :dimensions []}))

(defn- judged-campaign!
  "A classified researcher campaign whose run a judge scored, ending in a verdict.
   Returns its `[sheet tick]` episode."
  [ctx tree-class behaviors]
  (let [sheet (random-uuid) tick (random-uuid) node (random-uuid)]
    (command! ctx (cond-> {:command/name :classification/assign-task-class
                           :source-sheet-id sheet :source-tick-id tick :source-node-id node
                           :assigned-tree-id tree-class :confidence 0.9 :top-candidates []
                           :reasoning "fixture" :was-fresh-mint? false}
                    (some? behaviors) (assoc :behavioral-subtrees behaviors)))
    (judge! ctx sheet tick)
    (command! ctx {:command/name :sheet/complete-node-execution
                   :sheet-id sheet :tick-id tick :node-id node :node-type :repl-researcher
                   :status :success :writes {} :duration-ms 10})
    [sheet tick]))

(defn- requests-for [ctx target-type target-id]
  (filterv #(and (= target-type (:target-type %)) (= target-id (:target-id %)))
           (events-of ctx #{:living-description/consolidation-requested})))

(deftest a-behaviour-consolidates-on-its-claims-when-enough-runs-accrue
  (with-ctx [ctx]
    (learning-on! ctx)
    (let [behaviour (mint-behaviour! ctx "bank-reconciliation")
          tree-class (random-uuid)
          threshold (ontology/get-consolidation-threshold ctx :tree-fingerprint)
          episodes (atom [])
          run! (fn [] (swap! episodes conj (judged-campaign! ctx tree-class [(assigned behaviour)])))]
      (is (= 10 threshold) "a behaviour crosses at the threshold its kind uses, the generic one")
      (dotimes [_ (dec threshold)] (run!))
      (is (h/settle-until! #(= (dec threshold) (count (relevant-toward ctx :tree-fingerprint behaviour)))
                           :timeout-ms 60000))
      (Thread/sleep 1500)
      (is (empty? (requests-for ctx :tree-fingerprint behaviour)) "below the threshold nothing is requested")
      (is (= #{:agent-minted} (set (map :evidence-basis (ontology/get-claims ctx :tree-fingerprint behaviour))))
          "below the threshold the behaviour holds only the claims it was minted with")
      (run!)
      (is (h/settle-until! #(seq (requests-for ctx :tree-fingerprint behaviour)) :timeout-ms 60000)
          "the run that crosses the threshold requests the consolidation")
      (let [reflected #(remove (comp #{:legacy-corpus :agent-minted :authored} :evidence-basis)
                               (ontology/get-claims ctx :tree-fingerprint behaviour))]
        (is (h/settle-until! #(seq (reflected)) :timeout-ms 60000)
            "and the consolidation records claims for the behaviour, beyond its born body")
        (let [claims (vec (reflected))]
          (is (contains? (set (map :kind claims)) :strength) "a strength is grounded, so judged runs ground it")
          (is (= #{:judged-occurrences} (set (map :evidence-basis claims))))
          (is (every? #(seq (:supporting-episodes %)) claims))
          (is (every? (set @episodes) (mapcat :supporting-episodes claims))
              "every episode a claim cites is one of the runs that counted toward the behaviour"))))))

(defn- behaviour-counts [ctx]
  (->> (events-of ctx #{:living-description/relevant-learning-event-recorded})
       (filter #(= :tree-fingerprint (:target-type %)))
       (map :target-id)
       frequencies))

(defn- settled-occurrences? [ctx n]
  (h/settle-until! #(= n (count (occurrences ctx))) :timeout-ms 60000))

(deftest a-run-counts-toward-each-behaviour-it-was-assigned-and-toward-none-it-was-not
  (with-ctx [ctx]
    (learning-on! ctx)
    (let [b1 (mint-behaviour! ctx "bank-reconciliation")
          b2 (mint-behaviour! ctx "ledger-posting")
          tree-class (random-uuid)]
      (testing "a run assigned two behaviours counts toward both"
        (run-campaign! ctx tree-class [(assigned b1) (assigned b2)])
        (is (settled-occurrences? ctx 1))
        (is (h/settle-until! #(= {b1 1 b2 1} (behaviour-counts ctx)) :timeout-ms 30000)))
      (testing "a run whose classification assigned no behaviour counts toward none"
        (run-campaign! ctx tree-class nil)
        (is (settled-occurrences? ctx 2))
        (Thread/sleep 1500)
        (is (= {b1 1 b2 1} (behaviour-counts ctx))))
      (testing "a behaviour named twice, a fresh-mint marker and an id that is no behaviour count for nothing more"
        (run-campaign! ctx tree-class [(assigned b1) (assigned b1)
                                       (assigned (random-uuid) :fresh-mint? true)
                                       (assigned (random-uuid))])
        (is (settled-occurrences? ctx 3))
        (is (h/settle-until! #(= {b1 2 b2 1} (behaviour-counts ctx)) :timeout-ms 30000))
        (Thread/sleep 1500)
        (is (= {b1 2 b2 1} (behaviour-counts ctx))))
      (testing "a deferral records no classification, so its campaign counts toward no behaviour"
        (let [sheet (random-uuid) tick (random-uuid) node (random-uuid)]
          (command! ctx {:command/name :classification/record-task-classification-deferral
                         :source-sheet-id sheet :source-tick-id tick :source-node-id node
                         :fallback-source :colbert-fallback :ranked-candidates []
                         :reasoning "deferred"})
          (command! ctx {:command/name :sheet/complete-node-execution
                         :sheet-id sheet :tick-id tick :node-id node :node-type :repl-researcher
                         :status :success :writes {} :duration-ms 10})
          (Thread/sleep 1500)
          (is (= 3 (count (occurrences ctx))) "a deferred campaign is no verdict occurrence")
          (is (= {b1 2 b2 1} (behaviour-counts ctx))))))))

(deftest a-tree-class-counts-and-consolidates-as-it-did
  (with-ctx [ctx]
    (learning-on! ctx)
    (let [behaviour (mint-behaviour! ctx "bank-reconciliation")
          tree-class (random-uuid)
          episodes (atom [])
          threshold (ontology/get-consolidation-threshold ctx :tree-class)]
      (testing "a run that carries behaviours still counts toward its tree class, once"
        (run-campaign! ctx tree-class [(assigned behaviour)])
        (is (h/settle-until! #(= 1 (count (relevant-toward ctx :tree-class tree-class))) :timeout-ms 30000))
        (Thread/sleep 1500)
        (is (= 1 (count (relevant-toward ctx :tree-class tree-class)))))
      (testing "the tree class crosses its own threshold and consolidates on judged runs"
        (dotimes [_ (dec threshold)]
          (swap! episodes conj (judged-campaign! ctx tree-class nil)))
        (is (h/settle-until! #(seq (requests-for ctx :tree-class tree-class)) :timeout-ms 60000))
        (let [reflected #(remove (comp #{:legacy-corpus} :evidence-basis)
                                 (ontology/get-claims ctx :tree-class tree-class))]
          (is (h/settle-until! #(seq (reflected)) :timeout-ms 60000))
          (is (= #{:judged-occurrences} (set (map :evidence-basis (reflected)))))
          (is (= threshold (count (relevant-toward ctx :tree-class tree-class)))))))))

(defn- events-read-by-window
  "How many events a behaviour's evidence window reads from the store with its own queries.
   The ontology library's catch-up of its graph (reads of `:grain/tx` and batches of vector
   queries after its cursor) is the library's incremental read and no part of the window.
   Only reads on the calling thread count: the processors running on the test bus read too."
  [ctx behaviour]
  (let [read-count (atom 0)
        real-read es/read
        caller (Thread/currentThread)]
    (with-redefs [es/read (fn [store query]
                            (let [events (into [] (real-read store query))]
                              (when (and (identical? caller (Thread/currentThread))
                                       (map? query) (not (contains? (:types query) :grain/tx))) (swap! read-count + (count events)))
                              events))]
      (processors/gather-learning-evidence ctx :tree-fingerprint behaviour))
    @read-count))

(deftest a-behaviours-window-does-not-read-unrelated-classifications
  (with-ctx [ctx]
    (let [behaviour (mint-behaviour! ctx "bank-reconciliation")
          unrelated! (fn [n] (dotimes [_ n] (run-campaign! ctx (random-uuid) nil)))]
      (run-campaign! ctx (random-uuid) [(assigned behaviour)])
      (unrelated! 3)
      (let [few (events-read-by-window ctx behaviour)]
        (unrelated! 30)
        (is (= few (events-read-by-window ctx behaviour))
            "the window's read volume is the behaviour's own runs, whatever else was classified")))))

(deftest a-behaviour-does-not-treat-classifications-as-failed-trees
  (with-ctx [ctx]
    (learning-on! ctx)
    (let [behaviour (mint-behaviour! ctx "reconcile")
          [sheet tick] (judged-campaign! ctx (random-uuid) [(assigned behaviour)])
          reflections #(for [event (events-of ctx #{:sheet/tree-tick-completed})
                             step (orc/get-execution-family ctx (:tick-id event))
                             :let [inputs (:inputs step)]
                             :when (= behaviour (:target-id inputs))]
                         inputs)]
      (command! ctx {:command/name :sheet/record-rlm-tree-execution-completion
                     :sheet-id sheet :tick-id (random-uuid) :trajectory [] :total-usage {:total-tokens 0}
                     :tree-fingerprint "executed-shape" :status :success :duration-ms 27
                     :source-sheet-id sheet :source-tick-id tick})
      (command! ctx {:command/name :living-description/request-consolidation
                     :target-type :tree-fingerprint :target-id behaviour :on-demand? true})
      (is (h/settle-until! #(seq (reflections)) :timeout-ms 30000))
      (let [inputs (first (reflections))]
        (is (= [:success] (mapv #(get-in % [:execution :status]) (:recent-events inputs))))
        (is (nil? (:aggregate-metrics inputs)))
        (is (nil? (:recent-vs-historical-delta inputs)))))))
