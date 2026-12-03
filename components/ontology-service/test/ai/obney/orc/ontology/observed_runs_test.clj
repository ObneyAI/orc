(ns ai.obney.orc.ontology.observed-runs-test
  "Runs no judge scored ground descriptive claims only, as unproven candidates (spec
   EvidenceBasis `observed_runs`, and the consolidation whose window holds no judged run). A
   target no judge has scored still describes what it does; whether it does it well needs a
   judge. Derived from ClaimConsolidation and ValidateWellSupportedClaim."
  (:require [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.ontology.ld3-tree-summaries-test :as ld3]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]))

(defn- create-context [overrides]
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/observed-runs-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test"}))
        base-ctx (merge {:event-store event-store :cache cache :tenant-id (random-uuid)
                         :event-pubsub ps
                         :command-registry (cp/global-command-registry)
                         :query-registry (qp/global-query-registry)
                         ::cache-dir cache-dir}
                        overrides)
        processors (reduce-kv (fn [acc n {:keys [handler-fn topics]}]
                                (assoc acc n (tp/start {:event-pubsub ps :topics topics
                                                        :handler-fn handler-fn :context base-ctx})))
                              {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
  (when-let [ps (:event-pubsub ctx)] (pubsub/stop ps))
  (when-let [c (:cache ctx)] (kv/stop c))
  (when-let [e (:event-store ctx)] (es/stop e))
  (when-let [dir (::cache-dir ctx)]
    (let [f (java.io.File. dir)]
      (when (.exists f) (doseq [c (.listFiles f)] (.delete c)) (.delete f)))))

(def ^:private descriptive-operations
  [{:operation :add :kind :capability :content "Reconciles supplier invoices against the ledger."}
   {:operation :add :kind :representative-use :content "Use it to post a batch of supplier invoices."}])

(defmacro ^:private with-scripted [[ctx provider operations] & body]
  `(let [~provider (keyword (str "observed-runs-" (random-uuid)))
         _# (llm/register-provider! ~provider {:provider :scripted
                                               :reply-fn (fn [_#] {:operations ~operations})})
         ~ctx (create-context {:llm-provider ~provider})]
     (try ~@body (finally (stop-context ~ctx)))))

(defn- command! [ctx name params]
  (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                  :command/timestamp (time/now)} params))))

(defn- events-of [ctx type]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types #{type}})))

(defn- judge!
  [ctx sheet tick]
  (command! ctx :evaluation/record-judge-score
            {:sheet-id sheet :node-id (random-uuid) :tick-id tick
             :judge-name "verified-work" :judge-config {} :score 0.8
             :feedback "The execution preserved the verified evidence and its supporting source."
             :dimensions []}))

(defn- observe-node-type!
  "One run of a node of `node-type`, judged when `judged?`. Returns its occurrence."
  [ctx node-type judged?]
  (let [sheet (random-uuid) tick (random-uuid)]
    (command! ctx :sheet/complete-node-execution
              {:sheet-id sheet :tick-id tick :node-id (random-uuid)
               :node-type node-type :status :success :writes {} :duration-ms 100})
    (when judged? (judge! ctx sheet tick))
    [sheet tick]))

(defn- observe-fingerprint!
  [ctx fingerprint judged?]
  (let [sheet (random-uuid) tick (random-uuid)]
    (command! ctx :sheet/record-rlm-tree-execution-completion
              {:sheet-id (random-uuid) :tick-id (random-uuid) :source-sheet-id sheet :source-tick-id tick
               :trajectory [] :total-usage {:total-tokens 0} :tree-fingerprint fingerprint :status :success
               :duration-ms 1 :generated-tree [:sequence [:llm {:reads [:d] :writes [:s]}] [:final {:keys [:s]}]]
               :generated-tree-source "src"})
    (when judged? (judge! ctx sheet tick))
    [sheet tick]))

(def ^:private targets
  {:node-type {:id :observed-node :observe observe-node-type!}
   :tree-fingerprint {:id "observed-fingerprint" :observe observe-fingerprint!}})

(defn- kinds-the-reply-can-carry [provider]
  (let [request (first (llm/scripted-provider-requests provider))
        schema (get-in request [:response-format :json_schema :schema])
        kind (get-in schema [:properties "operations" :items :properties "kind"])]
    (->> (tree-seq coll? seq kind)
         (filter map?)
         (mapcat :enum)
         (remove #{"absent" "present"})
         (map keyword)
         set)))

(defn- reflection-text [provider]
  (pr-str (llm/scripted-provider-requests provider)))

(deftest a-consolidation-over-unjudged-runs-records-descriptive-claims-as-candidates
  (doseq [[granularity {:keys [id observe]}] targets]
    (testing (str granularity)
      (with-scripted [ctx provider descriptive-operations]
        (observe ctx id false)
        (processors/consolidate! ctx granularity id)
        (let [claims (ontology/get-claims ctx granularity id)]
          (is (= #{:capability :representative-use} (set (map :kind claims)))
              "the descriptive claims are recorded")
          (is (every? #(= :observed-runs (:evidence-basis %)) claims))
          (is (every? #(= :candidate (:status %)) claims) "a candidate: nothing judged it")
          (is (empty? (events-of ctx :living-description/promotion-evidence-excluded)))
          (is (re-find #"Reconciles supplier invoices"
                       (:summary (ontology/get-description ctx granularity id)))
              "the description says what the target does"))))))

(deftest a-strength-proposed-over-unjudged-runs-is-excluded-and-the-descriptive-claim-stands
  (doseq [[granularity {:keys [id observe]}] targets]
    (testing (str granularity)
      (with-scripted [ctx provider [(first descriptive-operations)
                                    {:operation :add :kind :strength :content "Handles large batches."}]]
        (observe ctx id false)
        (processors/consolidate! ctx granularity id)
        (is (= [:capability] (mapv :kind (ontology/get-claims ctx granularity id))))
        (is (= [:no-judge-evidence]
               (mapv :reason (events-of ctx :living-description/promotion-evidence-excluded)))
            "the strength is excluded, with the reason it always had")))))

(deftest a-window-with-no-judged-run-asks-only-for-descriptive-claims
  (doseq [[granularity {:keys [id observe]}] targets]
    (testing (str granularity)
      (with-scripted [ctx provider descriptive-operations]
        (observe ctx id false)
        (processors/consolidate! ctx granularity id)
        (is (re-find #"NO RUN IN THIS WINDOW WAS SCORED BY A JUDGE" (reflection-text provider))
            "the request asks for descriptive claims only")
        (is (re-find #"propose only DESCRIPTIVE claims" (reflection-text provider))))))
  (testing "a window with a judged run asks as it always did"
    (with-scripted [ctx provider descriptive-operations]
      (observe-node-type! ctx :observed-node true)
      (processors/consolidate! ctx :node-type :observed-node)
      (is (= #{:capability :strength :weakness :guard :representative-use}
             (kinds-the-reply-can-carry provider))
          "the reply contract is the same in both windows")
      (is (not (re-find #"NO RUN IN THIS WINDOW WAS SCORED BY A JUDGE" (reflection-text provider))))
      (is (= #{:judged-occurrences}
             (set (map :evidence-basis (ontology/get-claims ctx :node-type :observed-node))))
          "the claims rest on the judged runs"))))

(deftest a-later-judged-run-validates-a-descriptive-claim-and-observed-runs-alone-never-do
  (doseq [[granularity {:keys [id observe]}] targets]
    (testing (str granularity)
      (with-scripted [ctx provider []]
        (let [deltas (fn [operation basis episodes & [target]]
                       {:granularity granularity :target-identifier id :evidence-event-count 1
                        :claim-set-version (ontology/get-claim-set-version ctx granularity id)
                        :deltas [(cond-> {:operation operation :kind :capability :content "Reconciles invoices."
                                          :episodes episodes :from-legacy-corpus false :evidence-basis basis}
                                   target (assoc :target-claim target))]})
              unjudged (fn [] (observe ctx id false))
              record! (fn [params] (command! ctx :living-description/record-claim-deltas params))]
          (record! (deltas :add :observed-runs [(unjudged)]))
          (let [claim-id (:claim-id (first (ontology/get-claims ctx granularity id)))]
            (dotimes [_ 5] (record! (deltas :support :observed-runs [(unjudged)] claim-id)))
            (let [claim (first (ontology/get-claims ctx granularity id))]
              (is (>= (:support claim) 5) "observed runs count toward support")
              (is (= :candidate (:status claim)) "and cannot validate by themselves"))
            (record! (deltas :support :judged-occurrences [(observe ctx id true)] claim-id))
            (is (= :validated (:status (first (ontology/get-claims ctx granularity id))))
                "a judged run validates it like any other claim")))))))

(deftest an-observed-strength-is-excluded-whatever-its-runs
  (with-scripted [ctx provider []]
    (let [occurrence (observe-node-type! ctx :observed-node false)]
      (command! ctx :living-description/record-claim-deltas
                {:granularity :node-type :target-identifier :observed-node :evidence-event-count 1
                 :claim-set-version 0
                 :deltas [{:operation :add :kind :strength :content "Fast." :episodes [occurrence]
                           :from-legacy-corpus false :evidence-basis :observed-runs}
                          {:operation :add :kind :capability :content "Posts invoices." :episodes []
                           :from-legacy-corpus false :evidence-basis :observed-runs}
                          {:operation :add :kind :capability :content "Posts ledgers."
                           :episodes [[(random-uuid) (random-uuid)]]
                           :from-legacy-corpus false :evidence-basis :observed-runs}]})
      (is (empty? (ontology/get-claims ctx :node-type :observed-node))
          "a strength, a claim naming no run and a claim naming a run that is not the target's are all refused")
      (is (= 3 (count (events-of ctx :living-description/promotion-evidence-excluded)))))))

(deftest an-unjudged-workflow-consolidated-on-request-describes-what-it-does
  (let [provider (keyword (str "observed-wf-" (random-uuid)))]
    (orc/register-provider! provider {:provider :scripted
                                      :reply-fn (fn [_] {:answer "ok" :draft "d"
                                                         :operations descriptive-operations})})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet (orc/build-workflow! ctx (#'ld3/tree-workflow {}))]
        (is (= :success (:status (#'ld3/execute! ctx sheet "an unjudged request"))))
        (processors/consolidate! ctx :workflow sheet)
        (let [claims (ontology/get-claims ctx :workflow sheet)]
          (is (= #{:capability :representative-use} (set (map :kind claims))))
          (is (every? #(and (= :observed-runs (:evidence-basis %)) (= :candidate (:status %))) claims))
          (is (re-find #"Reconciles supplier invoices" (:summary (ontology/get-description ctx :workflow sheet)))
              "its tree summary describes what it does"))))))
