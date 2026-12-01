(ns ai.obney.orc.ontology.learning-cutover-before-decisions-test
  "A consolidation reasons over what the learning ontology holds, so it cuts a tenant over
   before it reads: it reflects over the claim set the tenant's history built, never the empty
   claim set of a half-migrated ontology. A consolidation whose write loses a race to a
   concurrent claim decision is refused, as StaleDecisionsAreRefused requires, and runs once
   more over the fresh claim set; refused again, it is recorded refused. Derived from
   LearningOntology.HistoryIsReplayedBeforeTheFirstDecision and StaleDecisionsAreRefused."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(defn- fresh-ctx
  "A tenant with the registered processors running, so the reflection's workflow executes."
  []
  (let [cache-dir (str "/tmp/learning-cutover-decisions-" (random-uuid))
        ps (pubsub/start {:type :core-async :topic-fn :event/type})
        base {:event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
              :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
              :tenant-id (random-uuid)
              :event-pubsub ps
              :command-registry (cp/global-command-registry)
              :query-registry (qp/global-query-registry)
              ::cache-dir cache-dir}]
    (rmp/l1-clear!)
    (assoc base :processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                         (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                                 :handler-fn handler-fn :context base})))
                                       {} @tp/processor-registry*))))

(defn- stop-ctx [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (pubsub/stop (:event-pubsub ctx))
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. ^String (::cache-dir ctx))))] (.delete ^java.io.File f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(defn- record-legacy-claim!
  "A claim an earlier ORC recorded for a tree class, under its earlier event name, before the
   learning ontology existed."
  [ctx target content]
  (store-protocol/append
   (:event-store ctx)
   {:tenant-id (:tenant-id ctx)
    :events [(es/->event {:type :ontology/claim-deltas-recorded
                          :tags #{[:claim-target (logic/claim-target-uuid :tree-class target)]}
                          :body {:granularity :tree-class :target-identifier target
                                 :deltas [{:operation :add :kind :capability :content content
                                           :episodes [] :from-legacy-corpus true}]
                                 :evidence-event-count 0 :claim-set-version 0
                                 :recorded-at "2026-01-01T00:00:00Z"}})]}))

(defn- claim! [ctx target content]
  (let [r (command ctx :living-description/record-claim-deltas
                   {:granularity :tree-class :target-identifier target :evidence-event-count 0
                    :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)
                    :deltas [{:operation :add :kind :capability :content content :context-guard nil
                              :recommendation nil :episodes [] :from-legacy-corpus false
                              :evidence-basis :classification-signature}]})]
    (is (not (:cognitect.anomalies/category r)) (pr-str r))
    r))

(defn- observe!
  "One judged occurrence of the tree class, so the consolidation has evidence to cite."
  [ctx target]
  (let [sheet-id (random-uuid) tick-id (random-uuid)]
    (command ctx :classification/assign-task-class
             {:source-sheet-id sheet-id :source-tick-id tick-id :source-node-id (random-uuid)
              :assigned-tree-id target :confidence 0.95 :top-candidates [] :reasoning "an observation"
              :was-fresh-mint? false})
    (command ctx :evaluation/record-judge-score
             {:sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id :judge-name "coding-outcome"
              :judge-config {} :score 0.8 :dimensions []
              :feedback (str "The turn applied the edit to src/util.clj and the verification command "
                             "exited 0, so the assessment is grounded in the observed diff and output.")})))

(def ^:private proposed "Avoid it for payroll runs.")

(defn- reflection
  "A stub of the reflection model that records what it is shown and proposes one guard."
  [shown]
  (fn [& args]
    (swap! shown conj (pr-str args))
    {:outputs {:operations [{:operation :add :kind :guard :content proposed}]}
     :usage {:total-tokens 1} :model "stub"}))

(defn- racing
  "cp/process-command, with a concurrent claim decision on `target` committed just before each of
   the consolidation's first `races` writes, so each of those writes is stale."
  [real target races]
  (let [left (atom races)]
    (fn [ctx]
      (when (and (pos? @left)
                 (= proposed (get-in ctx [:command :deltas 0 :content])))
        (swap! left dec)
        (real (assoc ctx :command {:command/name :living-description/record-claim-deltas
                                   :command/id (random-uuid) :command/timestamp (time/now)
                                   :granularity :tree-class :target-identifier target :evidence-event-count 0
                                   :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)
                                   :deltas [{:operation :add :kind :capability
                                             :content (str "A concurrent claim " @left ".")
                                             :context-guard nil :recommendation nil :episodes []
                                             :from-legacy-corpus false
                                             :evidence-basis :classification-signature}]})))
      (real ctx))))

(defn- reflection-with-a-concurrent-decision
  "A reflection stub during which a concurrent claim decision lands on `target`, `races` times,
   before it proposes one guard: the consolidation's claim set is stale by the time it writes."
  [shown ctx target races]
  (let [left (atom races)]
    (fn [& args]
      (swap! shown conj (pr-str args))
      (when (pos? @left)
        (swap! left dec)
        (cp/process-command
         (assoc ctx :command {:command/name :living-description/record-claim-deltas
                              :command/id (random-uuid) :command/timestamp (time/now)
                              :granularity :tree-class :target-identifier target :evidence-event-count 0
                              :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)
                              :deltas [{:operation :add :kind :capability
                                        :content "A claim decided during the reflection."
                                        :context-guard nil :recommendation nil :episodes []
                                        :from-legacy-corpus false
                                        :evidence-basis :classification-signature}]})))
      {:outputs {:operations [{:operation :add :kind :guard :content proposed}]}
       :usage {:total-tokens 1} :model "stub"})))

(deftest a-claim-decision-during-the-reflection-makes-the-consolidation-reflect-once-more
  (with-ctx [ctx]
    (let [target (random-uuid) shown (atom [])]
      (claim! ctx target "Post supplier invoices to the ledger.")
      (observe! ctx target)
      (with-redefs [llm/predict (reflection-with-a-concurrent-decision shown ctx target 1)]
        (processors/consolidate! ctx :tree-class target))
      (is (some #{"A claim decided during the reflection."}
                (map :content (ontology/get-claims ctx :tree-class target)))
          "the concurrent decision landed")
      (is (= 1 (count (read-models/get-claim-delta-refusals ctx :tree-class target)))
          "deltas reasoned over the claim set before the concurrent decision are refused")
      (is (= 2 (count @shown)) "the consolidation reflected once more")
      (is (str/includes? (second @shown) "A claim decided during the reflection.")
          "over the claim set the concurrent decision left"))))

(deftest a-consolidation-reflects-over-the-claim-set-the-history-built
  (with-ctx [ctx]
    (let [target (random-uuid) shown (atom [])]
      (record-legacy-claim! ctx target "Reconciles payments against a bank statement.")
      (observe! ctx target)
      (with-redefs [llm/predict (reflection shown)]
        (processors/consolidate! ctx :tree-class target))
      (is (= 1 (count @shown)) "the reflection ran once")
      (is (str/includes? (first @shown) "Reconciles payments against a bank statement.")
          "the reflection was shown the claim the tenant's history recorded")
      (is (= ["Reconciles payments against a bank statement." proposed]
             (mapv :content (ontology/get-claims ctx :tree-class target)))))))

(deftest a-consolidation-that-loses-a-race-runs-once-more-over-the-fresh-claim-set
  (with-ctx [ctx]
    (let [target (random-uuid) shown (atom [])]
      (claim! ctx target "Post supplier invoices to the ledger.")
      (observe! ctx target)
      (with-redefs [llm/predict (reflection shown)
                    cp/process-command (racing cp/process-command target 1)]
        (processors/consolidate! ctx :tree-class target))
      (is (= 2 (count @shown)) "the refused consolidation reflected once more")
      (is (str/includes? (second @shown) "A concurrent claim 0.")
          "the second reflection was shown the claim that won the race")
      (is (= 1 (count (read-models/get-claim-delta-refusals ctx :tree-class target)))
          "the stale write was refused and recorded")
      (is (some #{proposed} (map :content (ontology/get-claims ctx :tree-class target)))
          "the second consolidation's claim was recorded"))))

(deftest a-consolidation-that-loses-twice-is-recorded-refused
  (with-ctx [ctx]
    (let [target (random-uuid) shown (atom [])]
      (claim! ctx target "Post supplier invoices to the ledger.")
      (observe! ctx target)
      (with-redefs [llm/predict (reflection shown)
                    cp/process-command (racing cp/process-command target 2)]
        (processors/consolidate! ctx :tree-class target))
      (is (= 2 (count @shown)) "a consolidation reflects at most twice")
      (is (= 2 (count (read-models/get-claim-delta-refusals ctx :tree-class target))))
      (is (not-any? #{proposed} (map :content (ontology/get-claims ctx :tree-class target)))
          "a consolidation refused twice records no claim"))))

(deftest a-consolidation-that-cannot-cut-the-tenant-over-is-skipped-truthfully
  (with-ctx [ctx]
    (let [target (random-uuid) shown (atom [])]
      (record-legacy-claim! ctx target "Reconciles payments against a bank statement.")
      (observe! ctx target)
      (with-redefs [llm/predict (reflection shown)
                    commands/cut-over! (constantly {:cognitect.anomalies/category :cognitect.anomalies/unavailable
                                                    :cognitect.anomalies/message "the store went away"})]
        (processors/consolidate! ctx :tree-class target))
      (is (= [] @shown) "no reflection runs over a tenant that is not cut over")
      (is (= [:history-not-cut-over]
             (mapv :reason (into [] (es/read (:event-store ctx)
                                             {:tenant-id (:tenant-id ctx)
                                              :types #{:living-description/consolidation-skipped}}))))
          "the consolidation is answered by a skip that names why")
      (is (empty? (into [] (es/read (:event-store ctx)
                                    {:tenant-id (:tenant-id ctx)
                                     :types #{:living-description/consolidation-failed}})))
          "a cutover that could not run is not a failed reflection"))))

