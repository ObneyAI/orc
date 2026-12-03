(ns ai.obney.orc.orc-service.separation-goldens.capture
  "Slice 21b: capture namespace for the R-Inject behaviour goldens.

   WHERE THE GOLDENS LIVE
     components/orc-service/test/ai/obney/orc/orc_service/fixtures/separation_goldens/
     (on the :test classpath as
      ai/obney/orc/orc_service/fixtures/separation_goldens/). One EDN file per
     golden, named `<ns>.<name>.edn` from the golden keyword.

   GOLDEN SHAPE
     {:golden <kw>
      :seam   <the public fn it replays through>
      :why    <the behaviour the golden freezes>
      :inputs <everything needed to replay: the node, the payload, the ctx
               overrides (holdout arms) and the description bodies the render
               reads, as a table>
      :output {:arm .. :instruction <exact string> :injected-candidates ..}}

   HOW TO RE-CAPTURE (from the worktree root; spec definitions live below in
   `specs`):
     (require 'ai.obney.orc.orc-service.separation-goldens.capture :reload)
     (ai.obney.orc.orc-service.separation-goldens.capture/capture-all!)

   The only stubbed seam is `ontology/get-description` (the Living
   Description read the render performs through the ontology capability),
   exactly as r_inject_classifier_context_test and rs4_waterfall_render_test
   stub it. No LLM, no model, no store."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pp]
            [clojure.set :as set]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as tp]
            [ai.obney.orc.ontology.interface :as ontology]))

(def golden-source-dir
  "components/orc-service/test/ai/obney/orc/orc_service/fixtures/separation_goldens")

(def golden-resource-dir
  "ai/obney/orc/orc_service/fixtures/separation_goldens")

;; ---------------------------------------------------------------------------
;; File naming and IO
;; ---------------------------------------------------------------------------

(defn golden-file-name [kw]
  (str (namespace kw) "." (name kw) ".edn"))

(defn- file->golden-key [^String file-name]
  (let [base (subs file-name 0 (- (count file-name) 4))
        i (str/index-of base ".")]
    (keyword (subs base 0 i) (subs base (inc i)))))

(defn golden-keys-on-disk
  "The set of golden keywords whose EDN file exists on the classpath."
  []
  (if-let [dir (io/resource golden-resource-dir)]
    (->> (.listFiles (io/file dir))
         (map #(.getName ^java.io.File %))
         (filter #(str/ends-with? % ".edn"))
         (map file->golden-key)
         set)
    #{}))

(defn read-golden [kw]
  (-> (io/resource (str golden-resource-dir "/" (golden-file-name kw)))
      (slurp :encoding "UTF-8")
      edn/read-string))

(defn- write-golden! [kw golden]
  (let [f (io/file golden-source-dir (golden-file-name kw))]
    (io/make-parents f)
    (binding [pp/*print-right-margin* 100
              *print-length* nil
              *print-level* nil]
      (spit f (with-out-str (pp/pprint golden)) :encoding "UTF-8"))))

(defn- edn-round-trip
  "Inputs are written to disk and read back, so a golden's inputs are always
   exactly what a replay will see."
  [x]
  (edn/read-string (binding [*print-length* nil *print-level* nil] (pr-str x))))

;; ---------------------------------------------------------------------------
;; Replay
;; ---------------------------------------------------------------------------

(defn- quietly
  "Call `f`, discarding anything it prints (the render logs a [DEBUG R-Inject]
   line), and return its value."
  [f]
  (let [r (volatile! nil)]
    (with-out-str (vreset! r (f)))
    @r))

(defn replay
  "Replay one R-Inject golden's `inputs` through the current
   `apply-r05-classifier-context` and return the output map.

   The frozen fixtures record the classifier payload under `:context`, where
   it lived when they were captured. The replay adapter moves it to the
   internal runtime key `:orc.runtime/classification` the render now reads;
   the fixtures themselves are never edited.

   inputs:
     :node          {:id :type :name :instruction :context {:r05-classifier ..}}
     :ctx           ctx overrides handed to the render (the holdout arms)
     :descriptions  [{:granularity :target-id :body}] the Living Description
                    table the stubbed `ontology/get-description` serves

   opts:
     :learning-on?  the tenant's learning setting the render sees (default true).
                    The goldens were captured when the corpus block always offered a
                    mint, which is the learning-on render."
  ([inputs] (replay inputs {}))
  ([{:keys [node ctx descriptions]} {:keys [learning-on?] :or {learning-on? true}}]
   (let [table (into {} (map (fn [{:keys [granularity target-id body]}]
                               [[granularity target-id] body]))
                     descriptions)
         node (set/rename-keys node {:context :orc.runtime/classification})
         payload (get-in node [:orc.runtime/classification :r05-classifier])
         ctx (or ctx {})]
     (with-redefs [ontology/get-description (fn [_ctx granularity target-id]
                                               (get table [granularity target-id]))
                   logic/mint-offered? (constantly learning-on?)]
       (let [result (quietly #(tp/apply-r05-classifier-context node ctx))
             arm (logic/assign-arm ctx (logic/holdout-config ctx)
                                   (logic/claim-holdout-config ctx) (:id node))]
         {:arm arm
          :instruction (:instruction result)
          :injected-candidates (logic/injected-candidates ctx (= :claim-holdout arm) payload)})))))

;; ---------------------------------------------------------------------------
;; Golden specs
;; ---------------------------------------------------------------------------

(defn- id
  "A stable, human-readable UUID so the goldens never depend on randomness."
  [n]
  (java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" n)))

(defn- body
  "A Living Description body with the keys the render reads."
  [m]
  (merge {:capabilities [] :strengths [] :weaknesses []
          :representative-uses [] :avoid-when []
          :version 1 :consolidated-from-event-count 1}
         m))

(defn- structural-candidate
  [target-id content fitness reasoning & {:keys [rerank-source] :or {rerank-source :reranker}}]
  {:content content
   :document-id (str ":tree-fingerprint:" target-id)
   :document-metadata {:granularity :tree-fingerprint :target-id target-id}
   :fitness-score fitness
   :reasoning reasoning
   :rerank-source rerank-source})

(defn- behavioral-entry
  [behavior-id confidence reasoning & {:keys [rerank-source was-fresh-mint?]
                                        :or {rerank-source :reranker was-fresh-mint? false}}]
  {:behavior-id behavior-id :confidence confidence :was-fresh-mint? was-fresh-mint?
   :reasoning reasoning :rerank-source rerank-source})

(defn- node
  [n instruction payload]
  {:id (id n)
   :type :repl-researcher
   :name "golden-node"
   :instruction instruction
   :context {:tree-id (or (get-in payload [:structural :assigned-tree-id]) (id 999))
             :r05-classifier payload}})

(defn- tree-class-desc [target-id b] {:granularity :tree-class :target-id target-id :body b})
(defn- behavior-desc [target-id b] {:granularity :tree-fingerprint :target-id target-id :body b})

(def ^:private extraction-body
  (body {:summary "Extraction turns raw text into typed structured items. The proven shape uses :llm with explicit :output-schemas as a shape contract. Known weaknesses: drops fields on scanned PDFs; slow on documents above 300K chars. Avoid when: the input is already structured."
         :capabilities ["extract typed fields from long documents" "chunk then aggregate"]
         :strengths [{:trait "explicit :output-schemas keep extraction shape-stable"
                      :good-when "the target fields are known up front"
                      :recommended-pattern "[:llm {:reads [:doc] :writes [:items] :output-schemas {:items [:vector :map]}}]"
                      :pattern-reads [:doc] :pattern-writes [:items] :pattern-outputs [:items]
                      :confidence 0.91 :evidence-count 14}
                     {:trait "per-chunk fan-out via :map-each bounds latency"
                      :good-when "documents exceed one context window"
                      :confidence 0.74 :evidence-count 6}
                     {:trait "third strength is capped out of the render"
                      :good-when "never shown"
                      :confidence 0.2 :evidence-count 1}]
         :weaknesses [{:trait "silently drops fields absent from the schema"
                       :avoid-when "the schema is not exhaustive"
                       :recommended-alternative "add a catch-all :other field"
                       :confidence 0.8 :evidence-count 5}]
         :representative-uses ["YYJ RFP key-date extraction" "invoice line-item extraction"]
         :avoid-when ["the input is already structured"]
         :version 7 :consolidated-from-event-count 14}))

(def ^:private analysis-body
  (body {:summary "Analysis reasons over already-extracted items to produce structured findings."
         :capabilities ["compare items against criteria"]
         :strengths [{:trait "criteria-first prompting" :good-when "criteria are explicit" :confidence 0.82 :evidence-count 4}]
         :representative-uses ["contract clause risk scoring"]
         :version 3 :consolidated-from-event-count 4}))

(def ^:private synthesis-body
  (body {:summary "Synthesis integrates multiple structured inputs into a single cohesive artifact."
         :capabilities ["merge findings into an executive summary"]
         :representative-uses ["executive summary drafting"]
         :version 2 :consolidated-from-event-count 3}))

(def ^:private chunked-extraction-body
  (body {:summary "ChunkedExtraction pattern: per-chunk :llm extraction then aggregate via :map-each / sequential reduce."
         :capabilities ["bounded-latency extraction over large documents"]
         :strengths [{:trait "aggregate after the fan-out, never inside it"
                      :good-when "chunks are independent"
                      :recommended-pattern "[:map-each {:reads [:chunks] :writes [:per-chunk]} [:llm ...]]"
                      :confidence 0.88 :evidence-count 9}]
         :weaknesses [{:trait "chunk boundaries split tables"
                       :avoid-when "tables span page breaks"
                       :recommended-alternative "chunk on layout, not on character count"
                       :confidence 0.7 :evidence-count 3}]
         :representative-uses ["280K-char RFP extraction"]
         :version 5 :consolidated-from-event-count 9}))

(def ^:private plain-structural-content
  "ChunkedExtraction pattern: per-chunk :llm extraction then aggregate via :map-each / sequential reduce.")

(defn- classifier-payload-with-behaviors
  []
  {:structural {:assigned-tree-id (id 100)
                :confidence 0.92
                :was-fresh-mint? false
                :reasoning "Top-1 because the task explicitly chunks the large RFP and the candidate's pattern matches the per-chunk extraction shape."
                :top-candidates [(structural-candidate (id 100) plain-structural-content 0.92
                                                       "Top-1 because the task explicitly chunks the large RFP and the candidate's pattern matches the per-chunk extraction shape.")
                                 (structural-candidate (id 101) "SequentialPipeline chains :llm calls where each consumes the previous output." 0.81
                                                       "Plausible alternative: the task also has a downstream summary step.")
                                 (structural-candidate (id 102) "Below the display floor, never shown." 0.41
                                                       "Weak.")]
                :rerank-fallback? false}
   :behavioral {:behaviors [(behavioral-entry (id 200) 0.95 "Extraction is the clearest fit because the task asks for structured fields.")
                            (behavioral-entry (id 201) 0.85 "Analysis fits as the downstream step over the extracted items.")
                            (behavioral-entry (id 202) 0.78 "Synthesis is appropriate for the executive-summary output.")]
                :rerank-fallback? false}})

(def ^:private rfp-instruction
  "Document available: :yyj_rfp (large RFP, ~280K chars). Task: Produce structured extractions including :summary, :key-dates, :entities.")

(def ^:private standard-descriptions
  [(tree-class-desc (id 100) chunked-extraction-body)
   (tree-class-desc (id 101) (body {:summary "SequentialPipeline chains :llm calls where each consumes the previous output."
                                    :representative-uses ["multi-stage report generation"]}))
   (behavior-desc (id 200) extraction-body)
   (behavior-desc (id 201) analysis-body)
   (behavior-desc (id 202) synthesis-body)])

(def ^:private fresh-mint-payload
  {:structural {:assigned-tree-id (id 110)
                :confidence 0.0
                :was-fresh-mint? true
                :reasoning "Top candidate did not pass confidence threshold; minting fresh task class."
                :top-candidates []
                :rerank-fallback? false}
   :behavioral {:behaviors [(behavioral-entry (id 200) 0.9 "Analysis fits.")
                            (behavioral-entry (id 210) 0.0 "No candidate above threshold; minting fresh"
                                              :was-fresh-mint? true)]
                :rerank-fallback? false}})

(def ^:private fallback-payload
  {:structural {:assigned-tree-id (id 120)
                :confidence 0.88
                :was-fresh-mint? false
                :reasoning "Raw ColBERT ordering; the reranker could not rank."
                :top-candidates [(structural-candidate (id 100) plain-structural-content 0.88
                                                       "Raw ColBERT ordering; the reranker could not rank."
                                                       :rerank-source :colbert-fallback)
                                 (structural-candidate (id 101) "SequentialPipeline chains :llm calls where each consumes the previous output." 0.7
                                                       "Raw ColBERT ordering; the reranker timed out."
                                                       :rerank-source :timeout-fallback)]
                :rerank-fallback? true}
   :behavioral {:behaviors [(behavioral-entry (id 200) 0.8 "Raw ColBERT ordering."
                                              :rerank-source :colbert-fallback)]
                :rerank-fallback? true}})

(defn- domain-payload
  "A domain-assigned structural payload: parent (id 100) shape, child (id 300)."
  [via fresh-mint?]
  {:structural {:assigned-tree-id (id 300)
                :confidence 0.88
                :was-fresh-mint? fresh-mint?
                :reasoning "Top-1 because the task shares the meal-plan shape."
                :top-candidates [(structural-candidate (id 100) "MealPlan sequences daily macro targets with a shopping list." 0.88
                                                       "Top-1 because the task shares the meal-plan shape.")]
                :rerank-fallback? false
                :domain {:assigned-via via
                         :parent-tree-id (id 100)
                         :child-tree-id (id 300)
                         :domain-label "ketogenic-meal-plan"}}
   :behavioral {:behaviors [] :rerank-fallback? false}})

(def ^:private meal-plan-parent-body
  (body {:summary "MealPlan sequences daily macro targets with a shopping list. It ships weekly."
         :capabilities ["sequence daily macro targets"]
         :strengths [{:trait "derive the shopping list last" :good-when "targets are fixed" :confidence 0.9 :evidence-count 6}]
         :representative-uses ["7-day maintenance meal plan"]
         :version 5 :consolidated-from-event-count 8}))

(def specs
  "golden keyword -> {:inputs ..}. The seam is the same for every R-Inject
   golden: apply-r05-classifier-context."
  {:r-inject/top-structural-match-with-behavioral
   {:why "(a) A top structural match with behavioural candidates: two structural candidates above the display floor (a third below it is dropped), three behavioural suggestions, the per-seed trait cap of two, and the original instruction preserved after the divider."
    :inputs {:node (node 1 rfp-instruction (classifier-payload-with-behaviors))
             :ctx {}
             :descriptions standard-descriptions}}

   :r-inject/structural-fresh-mint
   {:why "(b) A fresh-mint payload: no high-confidence structural match, so the structural section is the abstract-pattern-level sentence, plus a behavioural fresh-mint marker beside a normal behavioural entry."
    :inputs {:node (node 2 "Task: do something out of distribution." fresh-mint-payload)
             :ctx {}
             :descriptions [(behavior-desc (id 200) analysis-body)]}}

   :r-inject/rerank-fallback-caution
   {:why "(c) A rerank-fallback caution: the reranker fell back to ColBERT (and timed out) on the structural axis, and fell back on the behavioural axis; each carries its caution annotation."
    :inputs {:node (node 3 rfp-instruction fallback-payload)
             :ctx {}
             :descriptions [(tree-class-desc (id 100) chunked-extraction-body)
                            (tree-class-desc (id 101) (body {:summary "SequentialPipeline chains :llm calls where each consumes the previous output."}))
                            (behavior-desc (id 200) extraction-body)]}}

   :r-inject/domain-child-newborn
   {:why "(d) A newborn domain child (consolidated-from-event-count 0): the parent renders as a plain match, then one child-assignment line, then the family's own birth substance."
    :inputs {:node (node 4 "Task: build a 7-day keto meal plan." (domain-payload :mint-domain-child true))
             :ctx {}
             :descriptions [(tree-class-desc (id 100) meal-plan-parent-body)
                            (tree-class-desc (id 300)
                                             (body {:summary "Domain family \"ketogenic-meal-plan\". Birth task: a 7-day keto meal plan."
                                                    :representative-uses ["a 7-day keto meal plan"]
                                                    :version 1 :consolidated-from-event-count 0}))]}}

   :r-inject/domain-child-consolidated
   {:why "(d) A consolidated domain child (event-count >= 1): the child is the primary entry and the parent drops to one shape-context line."
    :inputs {:node (node 5 "Task: build a 7-day keto meal plan." (domain-payload :land-on-domain-child false))
             :ctx {}
             :descriptions [(tree-class-desc (id 100) meal-plan-parent-body)
                            (tree-class-desc (id 300)
                                             (body {:summary "Ketogenic meal plan pins net-carb targets under 20g/day."
                                                    :strengths [{:trait "pins net-carb targets under 20g/day"
                                                                 :good-when "the diner has an active keto goal"
                                                                 :confidence 0.8 :evidence-count 4}]
                                                    :version 2 :consolidated-from-event-count 3}))]}}

   :r-inject/claim-holdout-arm
   {:why "(e) The claim-holdout arm: the same payload as the top-match golden with the claim-only holdout on. Weakness claims are suppressed from both the Weaknesses section and the `Known weaknesses:` summary sentence; everything else is unchanged."
    :inputs {:node (node 6 rfp-instruction (classifier-payload-with-behaviors))
             :ctx {:claim-holdout {:enabled? true :fraction 1.0 :baseline-policy-id "golden/no-claim-injection"}}
             :descriptions standard-descriptions}}

   :r-inject/holdout-arm
   {:why "(f) The all-or-nothing holdout arm: nothing is prepended and the instruction is returned untouched."
    :inputs {:node (node 7 rfp-instruction (classifier-payload-with-behaviors))
             :ctx {:injection-holdout {:enabled? true :fraction 1.0 :baseline-policy-id "golden/no-injection"}}
             :descriptions standard-descriptions}}

   :r-inject/node-type-guidance-present
   {:why "(g) A persisted node-type Living Description's knowledge (summary, capabilities, uses, strengths, weaknesses, guards) is rendered beneath the behavioural section, without its bookkeeping."
    :inputs {:node (node 8 rfp-instruction (classifier-payload-with-behaviors))
             :ctx {}
             :descriptions (conj standard-descriptions
                                 {:granularity :node-type
                                  :target-id :repl-researcher
                                  :body (body {:summary "Use evaluated evidence from the prior execution."
                                               :capabilities ["retain evidence"]
                                               :avoid-when ["answering from memory"]
                                               :version 7 :consolidated-from-event-count 4})})}}})

(def seam 'ai.obney.orc.orc-service.core.todo-processors/apply-r05-classifier-context)

(defn capture!
  "Capture one golden from today's code and write it to disk."
  [kw]
  (let [{:keys [why inputs]} (get specs kw)
        inputs (edn-round-trip inputs)
        output (replay inputs)]
    (write-golden! kw {:golden kw :seam seam :why why :inputs inputs :output output})
    kw))

(defn capture-all! []
  (mapv capture! (sort (keys specs))))
