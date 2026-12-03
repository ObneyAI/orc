(ns ai.obney.orc.ontology.o8-ordering-guarantees-test
  "O8: two learning orderings that were races are guarantees.

   Race 1 (second half): `await-tree-enrichment` waits, within a bound, for the
   enrichment decision about a completed Phase-2 tree; the order is controlled
   by the injected sleep, which is where the decision lands.

   Race 2 (first half): for one verdict occurrence, the worked
   pattern's corroboration lands before harvest copies the class's
   description. The test hands the occurrence to every registered processor
   that listens for it, harvest first, which is the order that used to lose."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [com.brunobonacci.mulog.core :as mulog-core]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.interface]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.core.logic :as logic]
            [clojure.test :refer [deftest testing is use-fixtures]]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]))

(defn- stub-predict-fixture [f]
  (with-redefs [llm/predict
                (fn [_provider _module _inputs _options]
                  {:outputs {:operations []}
                   :usage {:total-tokens 1}
                   :model "stub"})]
    (f)))

(use-fixtures :each stub-predict-fixture)

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/o8-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"
                                               :map-size (* 8 1024 1024 1024)}))]
    {:event-store event-store
     :cache cache
     :tenant-id (random-uuid)
     :event-pubsub ps
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-context [ctx]
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [store (:event-store ctx)] (es/stop store))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f)
        (doseq [c (.listFiles f)] (.delete c))
        (.delete f)))))

(defmacro with-test-ctx [[sym] & body]
  `(let [~sym (create-context)]
     (try ~@body (finally (stop-context ~sym)))))

(def ^:private emitted-tree
  [:sequence [:llm {:reads [:doc] :writes [:summary]}] [:final {:keys [:summary]}]])

(def ^:private emitted-source "o8-emitted-tree-source")

(defn- dispatch! [ctx command]
  (cp/process-command (assoc ctx :command (merge {:command/id (random-uuid)
                                                  :command/timestamp (time/now)}
                                                 command))))

(defn- set-learning-on! [ctx]
  (cp/process-command
    (assoc ctx :command {:command/name :evaluation/set-learning-judges-enabled
                         :command/id (random-uuid)
                         :command/timestamp (time/now)
                         :enabled? true})))

(defn- classify! [ctx class-id sheet-id tick-id node-id behavioral-subtrees]
  (dispatch! ctx (cond-> {:command/name :classification/assign-task-class
                     :source-sheet-id sheet-id
                     :source-tick-id tick-id
                     :source-node-id node-id
                     :assigned-tree-id class-id
                     :confidence 0.95
                     :top-candidates []
                     :reasoning "o8"
                     :was-fresh-mint? false}
              behavioral-subtrees (assoc :behavioral-subtrees behavioral-subtrees))))

(defn- judge-score! [ctx sheet-id tick-id score]
  (dispatch! ctx {:command/name :evaluation/record-judge-score
             :sheet-id sheet-id
             :node-id (random-uuid)
             :tick-id tick-id
             :judge-name "quality"
             :judge-config {}
             :score score
             :feedback ""
             :dimensions []}))

(defn- bookend! [ctx sheet-id tick-id fingerprint tree]
  (dispatch! ctx (cond-> {:command/name :sheet/record-rlm-tree-execution-completion
                     :sheet-id (random-uuid)
                     :tick-id (random-uuid)
                     :source-sheet-id sheet-id
                     :source-tick-id tick-id
                     :trajectory []
                     :total-usage {:total-tokens 0}
                     :tree-fingerprint fingerprint
                     :status :success
                     :duration-ms 100}
              tree (assoc :generated-tree tree :generated-tree-source emitted-source))))

(defn- append-occurrence! [ctx sheet-id tick-id node-id class-id]
  (es/append
   (:event-store ctx)
   {:tenant-id (:tenant-id ctx)
    :events [(es/->event
              {:type :harvest/tree-class-occurrence-recorded
               :tags #{[:tick tick-id] [:description-target class-id]}
               :body {:source-sheet-id sheet-id
                      :source-tick-id tick-id
                      :source-node-id node-id
                      :source-completion-event-id (random-uuid)
                      :assigned-tree-id class-id
                      :verdict :success
                      :recorded-at (str (time/now))}})]}))

(defn- read-one [ctx type-key tags]
  (first (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                               :types #{type-key}
                                               :tags tags}))))

(defn- seed-parent! [ctx parent-id]
  (ontology/record-seed! ctx :tree-fingerprint
                         {:target-id parent-id
                          :body {:capabilities ["abstract parent"]
                                 :strengths [] :weaknesses []
                                 :representative-uses [] :avoid-when []
                                 :summary "abstract behavioral parent"
                                 :version 1 :consolidated-from-event-count 1
                                 :scope :behavioral-subtree}}))

(defn- capture-floor! [ctx class-id]
  (dispatch! ctx {:command/name :living-description/record-claim-deltas
             :granularity :tree-class
             :target-identifier class-id
             :deltas [{:operation :add :kind :representative-use
                       :content "o8 floor" :episodes []
                       :from-legacy-corpus false
                       :evidence-basis :classification-signature}]
             :evidence-event-count 0
             :claim-set-version (ontology/get-claim-set-version ctx :tree-class class-id)}))

(defn- strength-confidence [description]
  (:confidence (first (:strengths description))))

(defn- harvested-event [ctx class-id]
  (->> (into [] (es/read (:event-store ctx)
                         {:types #{:classification/behavioral-subtree-minted}
                          :tenant-id (:tenant-id ctx)}))
       (filter #(and (= :harvested (:provenance %))
                     (= class-id (:harvested-from-tree-class %))))
       first))

(defn- handlers-for
  "Every registered ontology processor's handler for the occurrence event, the
   harvest processor first."
  [occurrence-event]
  (let [type-key (:event/type occurrence-event)
        listening (->> @tp/processor-registry*
                       (filter (fn [[_ {:keys [topics]}]] (contains? (set topics) type-key)))
                       (sort-by (fn [[proc-name _]]
                                  (if (= :ontology/on-tree-class-check-harvest proc-name) 0 1))))]
    (mapv (comp :handler-fn second) listening)))

(defn- ready-to-harvest!
  "A class that passes the harvest gate, whose final occurrence has a success
   bookend carrying an emitted tree, enriched into a strength claim. Returns the ids and
   the final occurrence event, not yet handled by any occurrence processor."
  [ctx]
  (let [class-id (random-uuid)
        parent-id (random-uuid)]
    (seed-parent! ctx parent-id)
    (capture-floor! ctx class-id)
    (dotimes [i 11]
      (let [sheet (random-uuid) tick (random-uuid) node (random-uuid)]
        (classify! ctx class-id sheet tick node
                   (when (zero? i) [{:behavior-id parent-id :confidence 0.9 :reasoning "x"}]))
        (judge-score! ctx sheet tick 0.85)
        (bookend! ctx sheet tick "shape-A" nil)
        (append-occurrence! ctx sheet tick node class-id)))
    (let [sheet (random-uuid) tick (random-uuid) node (random-uuid)]
      (classify! ctx class-id sheet tick node nil)
      (judge-score! ctx sheet tick 0.85)
      (bookend! ctx sheet tick "shape-A" emitted-tree)
      (processors/enrich-tree-class-with-emitted-dsl!
       (assoc ctx :event (read-one ctx :sheet/rlm-tree-execution-completed
                                   #{[:source-tick tick]})))
      (append-occurrence! ctx sheet tick node class-id)
      {:class-id class-id
       :occurrence (read-one ctx :harvest/tree-class-occurrence-recorded #{[:tick tick]})})))

(deftest harvest-copies-the-corroborated-description-whatever-the-processor-order
  (testing "the occurrence reaches harvest before any corroboration processor: the
            harvested behaviour still copies the corroborated strength"
    (with-test-ctx [ctx]
      (set-learning-on! ctx)
      (let [{:keys [class-id occurrence]} (ready-to-harvest! ctx)
            before (strength-confidence (ontology/get-description ctx :tree-class class-id))]
        (is (some? before) "the emitted tree's strength exists before corroboration")
        (doseq [handler (handlers-for occurrence)]
          (handler (assoc ctx :event occurrence)))
        (let [after (strength-confidence (ontology/get-description ctx :tree-class class-id))
              minted (harvested-event ctx class-id)
              copied (when minted
                       (strength-confidence
                        (ontology/get-description ctx :tree-fingerprint (:target-id minted))))]
          (is (< before after) "corroboration raised the class's strength confidence")
          (is (some? minted) "the class was harvested")
          (is (= after copied)
              "harvest copied the description as corroborated, not as it stood before"))))))


(defn- phase2-bookend!
  "A classified occurrence whose Phase-2 tree has completed. Returns the class id,
   the Phase-2 tick the researcher waits on, and the bookend event."
  [ctx]
  (let [class-id (random-uuid) sheet (random-uuid) tick (random-uuid) node (random-uuid)
        phase2-tick (random-uuid)]
    (capture-floor! ctx class-id)
    (classify! ctx class-id sheet tick node nil)
    (dispatch! ctx {:command/name :sheet/record-rlm-tree-execution-completion
                    :sheet-id (random-uuid)
                    :tick-id phase2-tick
                    :source-sheet-id sheet
                    :source-tick-id tick
                    :trajectory []
                    :total-usage {:total-tokens 0}
                    :tree-fingerprint "shape-A"
                    :status :success
                    :duration-ms 100
                    :generated-tree emitted-tree
                    :generated-tree-source emitted-source})
    {:class-id class-id
     :phase2-tick phase2-tick
     :bookend (read-one ctx :sheet/rlm-tree-execution-completed #{[:tick phase2-tick]})}))

(deftest the-wait-ends-when-the-decision-lands-and-the-description-has-the-strength
  (testing "the decision lands only after the first poll found nothing"
    (with-test-ctx [ctx]
      (set-learning-on! ctx)
      (let [{:keys [class-id phase2-tick bookend]} (phase2-bookend! ctx)
            sleeps (atom 0)
            sleep-fn (fn [_]
                       (when (= 1 (swap! sleeps inc))
                         (processors/enrich-tree-class-with-emitted-dsl! (assoc ctx :event bookend))))]
        (is (empty? (:strengths (ontology/get-description ctx :tree-class class-id)))
            "before the decision the description lacks the strength")
        (is (= :considered
               (ontology/await-tree-enrichment ctx phase2-tick {:sleep-fn sleep-fn}))
            "the wait ended on the decision")
        (is (= 1 @sleeps) "it waited exactly until the decision landed")
        (is (= 1 (count (:strengths (ontology/get-description ctx :tree-class class-id))))
            "after the wait the description carries the strength")))))

(deftest the-wait-ends-at-once-when-there-is-nothing-to-record
  (testing "a tree with no emitted source and a tick with no bookend never wait"
    (with-test-ctx [ctx]
      (let [never-sleep (fn [_] (throw (ex-info "must not wait" {})))
            no-tree-tick (random-uuid)]
        (dispatch! ctx {:command/name :sheet/record-rlm-tree-execution-completion
                        :sheet-id (random-uuid)
                        :tick-id no-tree-tick
                        :trajectory []
                        :total-usage {:total-tokens 0}
                        :status :failure})
        (is (= :nothing-to-record
               (ontology/await-tree-enrichment ctx no-tree-tick {:sleep-fn never-sleep})))
        (is (= :nothing-to-record
               (ontology/await-tree-enrichment ctx (random-uuid) {:sleep-fn never-sleep})))))))

(deftest a-bound-that-elapses-ends-the-wait-and-logs-the-miss
  (testing "the decision never lands; a fake clock passes the bound"
    (with-test-ctx [ctx]
      (set-learning-on! ctx)
      (let [{:keys [phase2-tick]} (phase2-bookend! ctx)
            now (atom 0)
            logs (atom [])]
        (with-redefs [mulog-core/log* (fn [_logger event-name pairs]
                                        (swap! logs conj {:event event-name
                                                          :pairs (apply hash-map pairs)}))]
          (is (= :timed-out
                 (ontology/await-tree-enrichment
                  ctx phase2-tick
                  {:timeout-ms 100
                   :now-ms-fn #(deref now)
                   :sleep-fn (fn [ms] (swap! now + ms))}))))
        (is (some #(and (= :ai.obney.orc.ontology.core.todo-processors/enrichment-wait-missed
                           (:event %))
                        (= phase2-tick (get-in % [:pairs :tick-id])))
                  @logs)
            "the miss is logged against the tick")))))
