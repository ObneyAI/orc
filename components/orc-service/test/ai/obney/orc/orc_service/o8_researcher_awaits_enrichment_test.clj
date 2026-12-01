(ns ai.obney.orc.orc-service.o8-researcher-awaits-enrichment-test
  "O8, race 1: a researcher's next iteration sees what its own tree just taught.

   The enrichment processor records a completed Phase-2 tree as a strength of
   its tree class, while the researcher goes on in its own process and
   renders the class's description into its next prompt. The test controls
   the order: the enrichment decision is held back until well after the
   researcher would have read, through the real `sheet/execute` boundary
   with a scripted provider."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.llm.interface :as llm]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.todo-processors :as ontology-processors]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [com.brunobonacci.mulog.core :as mulog-core]))

(def ^:private emitted-tree
  '[:sequence
    [:code {:reads []
            :writes [:draft]
            :output-schemas {:draft :string}
            :fn (fn [_] {:draft "first pass"})}]
    [:code {:reads [:draft]
            :writes [:summary]
            :output-schemas {:summary :string}
            :fn (fn [{:keys [inputs]}] {:summary (str "SUMMARY: " (:draft inputs))})}]
    [:final {:keys [:summary]}]])

(def ^:private emitted-source (pr-str emitted-tree))

(def ^:private enrichment-delay-ms 700)

(defn- classifier-payload [class-id]
  {:structural {:assigned-tree-id class-id :confidence 0.95 :was-fresh-mint? false
                :reasoning "matches the draft-then-summarize shape"
                :top-candidates [{:content "draft-then-summarize"
                                  :document-id (str ":tree-class:" class-id)
                                  :document-metadata {:target-id class-id}
                                  :fitness-score 0.95
                                  :reasoning "matches the draft-then-summarize shape"
                                  :rerank-source :reranker}]
                :rerank-fallback? false}
   :behavioral {:behaviors [] :rerank-fallback? false}})

(defn- classify! [ctx source-sheet-id source-tick-id source-node-id class-id]
  (cp/process-command
   (assoc ctx :command
          {:command/name :classification/assign-task-class
           :command/id (random-uuid) :command/timestamp (time/now)
           :source-sheet-id source-sheet-id :source-tick-id source-tick-id
           :source-node-id source-node-id :assigned-tree-id class-id
           :confidence 0.95 :top-candidates []
           :reasoning "o8" :was-fresh-mint? false
           :classification-context {:tree-id class-id
                                    :r05-classifier (classifier-payload class-id)}})))

(defn- capture-floor! [ctx class-id]
  (cp/process-command
   (assoc ctx :command
          {:command/name :living-description/record-claim-deltas
           :command/id (random-uuid) :command/timestamp (time/now)
           :granularity :tree-class :target-identifier class-id
           :deltas [{:operation :add :kind :representative-use
                     :content "summarize a document in two passes"
                     :episodes [] :from-legacy-corpus false
                     :evidence-basis :classification-signature}]
           :evidence-event-count 0
           :claim-set-version (ontology/get-claim-set-version ctx :tree-class class-id)})))

(defn- delayed-enrichment
  "The enrichment writer with its decision held back by `enrichment-delay-ms`."
  [original]
  (fn [context]
    (Thread/sleep enrichment-delay-ms)
    (original context)))

(defn- run-researcher!
  "Run a two-iteration researcher whose first iteration emits `emitted-tree`,
   with the enrichment decision held back. Returns the prompts of the two
   provider calls and the mulog entries written meanwhile."
  [ctx rlm-timeouts]
  (let [class-id (random-uuid)
        logs (atom [])
        prompts (atom [])
        calls (atom 0)]
    (capture-floor! ctx class-id)
    (let [definition
          (sheet/workflow "o8-researcher-awaits-enrichment"
            (sheet/blackboard {:report :string})
            (sheet/repl-researcher "researcher"
              :instruction "produce a report"
              :reads []
              :writes [:report]
              :max-iterations 4
              :rlm {:checkpointed? true
                    :recursive? true
                    :auto-classify? true
                    :timeouts (merge {:provider-ms 1000
                                      :iteration-ms 5000
                                      :campaign-ms 30000}
                                     rlm-timeouts)}))
          sheet-id (sheet/build-workflow! ctx definition)
          researcher-id (:id (first (filter #(= "researcher" (:name %))
                                            (sheet/get-nodes-for-sheet ctx sheet-id))))
          tick-id (random-uuid)
          original ontology-processors/enrich-tree-class-with-emitted-dsl!]
      (classify! ctx sheet-id tick-id researcher-id class-id)
      (with-redefs [ontology-processors/enrich-tree-class-with-emitted-dsl!
                    (delayed-enrichment original)
                    mulog-core/log* (fn [_logger event-name pairs]
                                      (swap! logs conj {:event event-name
                                                        :pairs (apply hash-map pairs)}))
                    llm/predict
                    (fn [_provider _module inputs & _]
                      (swap! prompts conj (str (:task inputs)))
                      (case (swap! calls inc)
                        1 {:outputs {:code (str "(emit-tree! (quote " emitted-source "))")}
                           :reasoning "emit the draft-then-summarize tree"
                           :usage {:prompt_tokens 4 :completion_tokens 3 :total_tokens 7}}
                        2 {:outputs {:code "(final! {:report (get-var :summary)})"}
                           :reasoning "report the summary"
                           :usage {:prompt_tokens 3 :completion_tokens 2 :total_tokens 5}}
                        (throw (ex-info "o8 fixture exceeded two turns" {}))))]
        (let [result (sheet/execute ctx sheet-id {} :tick-id tick-id :timeout-ms 30000)]
          {:result result
           :class-id class-id
           :prompts @prompts
           :logs @logs})))))

(deftest the-next-iteration-sees-what-its-own-tree-taught
  (testing "the enrichment decision lands long after the researcher would have read;
            the researcher waits for it, so the next prompt carries the new strength"
    (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
      (let [{:keys [result prompts]} (run-researcher! ctx {})]
        (is (= :success (:status result)) (pr-str result))
        (is (= 2 (count prompts)))
        (is (not (str/includes? (first prompts) emitted-source))
            "the first prompt cannot carry a tree that was not yet emitted")
        (is (str/includes? (second prompts) emitted-source)
            "the second prompt carries the strength its own tree just taught")))))

(deftest a-bound-that-elapses-lets-the-researcher-continue-and-logs-the-miss
  (testing "the enrichment decision takes longer than the bound: the researcher continues
            without it and the miss is logged"
    (h/with-async-test-context [ctx {:context {:llm-provider :test}}]
      (let [{:keys [result prompts logs]} (run-researcher! ctx {:enrichment-ms 50})]
        (is (= :success (:status result)) (pr-str result))
        (is (= 2 (count prompts)))
        (is (not (str/includes? (second prompts) emitted-source))
            "past the bound the researcher continued without the strength")
        (is (some #(= :ai.obney.orc.ontology.core.todo-processors/enrichment-wait-missed
                      (:event %))
                  logs)
            "the miss is logged")
        (Thread/sleep (+ enrichment-delay-ms 300))))))
