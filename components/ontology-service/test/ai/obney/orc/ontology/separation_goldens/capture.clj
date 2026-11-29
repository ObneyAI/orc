(ns ai.obney.orc.ontology.separation-goldens.capture
  "Slice 21b: capture namespace for the ontology-side behaviour goldens.

   WHERE THE GOLDENS LIVE
     components/ontology-service/test/ai/obney/orc/ontology/fixtures/separation_goldens/
     (on the :test classpath as
      ai/obney/orc/ontology/fixtures/separation_goldens/). One EDN file per
     golden, named `<ns>.<name>.edn` from the golden keyword.

   GOLDEN SHAPE
     {:golden <kw>
      :seam   <the public fn it replays through>
      :why    <the behaviour the golden freezes>
      :inputs <everything needed to replay: the seed ops applied to a fresh
               in-memory Grain store, the stub tables (ColBERT documents,
               reranker answers, merge-judge verdict, fake-embedding
               vocabulary), the fixed UUID a fresh mint returns, and the call
               opts>
      :output <the exact result, plus the calls the stubbed seams observed>}

   HOW TO RE-CAPTURE (from the worktree root):
     (require 'ai.obney.orc.ontology.separation-goldens.capture :reload)
     (ai.obney.orc.ontology.separation-goldens.capture/capture-all!)

   WHAT IS STUBBED (and nothing else):
     colbert/search                  the ColBERT recall, a fixed document table
     logic/reranker-rerank!          the LLM reranker, a fixed answer table
     logic/merge-family!             the domain-family merge judge (LLM)
     logic/embedding-embed-text      a deterministic bag-of-words vector
     clojure.core/random-uuid        a fixed UUID, scoped to the call under test
   Everything else -- the Grain store, read models, commands, the concept
   graph, the real hybrid search -- is today's code over seeded state.

   `with-redefs` is used exactly as the existing classifier, walk-down,
   reranker and rs7 tests use it. No real LLM call, no model download."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.pprint :as pp]
            [clojure.string :as str]
            [ai.obney.orc.colbert.interface :as colbert]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.orc-service.interface]
            [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.test-helpers :as th]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.ontology.embedder :as embedder]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.ontology.interface :as lib]))

(def golden-source-dir
  "components/ontology-service/test/ai/obney/orc/ontology/fixtures/separation_goldens")

(def golden-resource-dir
  "ai/obney/orc/ontology/fixtures/separation_goldens")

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
;; Shared stub machinery
;; ---------------------------------------------------------------------------

(defn- id
  "A stable, human-readable UUID so the goldens never depend on randomness."
  [n]
  (java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" n)))

(defn- fake-embedder
  "A deterministic bag-of-words embedder over a FIXED vocabulary: dimension i
   is 1.0 when the lower-cased text contains vocabulary word i. The vocabulary
   is part of each golden's inputs, so the 'fake vectors' are fully recorded."
  [vocabulary]
  (let [embed (fn [text]
                (when (and (string? text) (not (str/blank? text)))
                  (let [low (str/lower-case text)]
                    (mapv (fn [w] (if (str/includes? low w) 1.0 0.0)) vocabulary))))]
    (fn
      ([text] (embed text))
      ([text _opts] (embed text)))))


(defn- fake-index-embedder
  "The same fixed-vocabulary vectors as `fake-embedder`, as the library's Embedder, for the
   derived index of the families' birth descriptions."
  [vocabulary]
  (let [embed (fake-embedder vocabulary)]
    (reify embedder/Embedder
      (model-id [_] "golden-fixed-vocabulary")
      (embed-texts [_ texts] (mapv embed texts)))))

(defn- inject-index-created!
  "Append the :colbert/index-created event that puts search-descriptions on
   its non-cold path without a real ColBERT index."
  [ctx]
  (es/append (:event-store ctx)
    {:tenant-id (:tenant-id ctx)
     :events [(es/->event
                {:type :colbert/index-created
                 :tags #{}
                 :body {:index-id (id 9001)
                        :index-name "ontology-descriptions"
                        :index-path "/tmp/separation-goldens-index"
                        :documents ["doc-1"]
                        :document-ids ["id-1"]
                        :document-count 1
                        :passage-count 1
                        :model-name "colbert-ir/colbertv2.0"
                        :config {:split-documents? true
                                 :max-document-length 256
                                 :use-faiss? false}
                        :created-at "2026-05-27T00:00:00Z"}})]}))

(defn- dispatch! [ctx command]
  (let [result (cp/process-command (assoc ctx :command (merge {:command/id (random-uuid)
                                                               :command/timestamp (time/now)}
                                                              command)))]
    (when-let [category (:cognitect.anomalies/category result)]
      (throw (ex-info "seed command rejected" {:command command :result result :category category})))
    result))

(defn- apply-seed!
  "Apply one seed op to the store. Seed ops are the golden's 'seeded store
   state as seed calls':

     :mint-domain-child         the real CV mint command: creates the parent and
                                child tree-class concepts, the skos:broader edge
                                and the birth embedding
     :ensure-narrower           a shape-class hierarchy edge, written as production
                                writes it: the child's observed-tree description with
                                :parent-tree-id, projected to the plain managed
                                concepts and skos:broader edge (label = id)
     :record-tree-class-description  a consolidated tree-class description
     :record-behavioral-seed    a behavioural seed with composes-into edges to
                                shell tree-classes, driven as
                                r05b_classify_behaviors_test drives it
     :assign-task-class         a task classification for a class, optionally
                                carrying the behavioural subtrees it composes
                                into (the live signal harvest anchors on)
     :seed-abstract-behavior    a resolvable abstract behavioural parent for
                                harvest (el4's seed-parent-behavior!)
     :class-occurrence          one PRODUCTION-SHAPED observation of a
                                tree-class (el4's occurrence!): classification
                                and judge score on the host sheet and tick, an
                                ephemeral-sheet bookend carrying the host
                                linkage and tree fingerprint, and the verdict
                                occurrence; ids derive from :n so replays are
                                exact"
  [ctx {:keys [op] :as seed}]
  (case op
    :mint-domain-child
    (dispatch! ctx {:command/name :ontology/mint-domain-child
                    :parent-tree-id (:parent-tree-id seed)
                    :child-tree-id (:child-tree-id seed)
                    :domain-label (:domain-label seed)
                    :birth-description (:birth-description seed)
                    :source-sheet-id (id 9101)
                    :source-tick-id (id 9102)
                    :source-node-id (id 9103)})

    :ensure-narrower
    (do (dispatch! ctx {:command/name :ontology/record-tree-description
                        :target-id (:child seed)
                        :body {:capabilities [] :strengths [] :weaknesses []
                               :representative-uses [] :avoid-when []
                               :summary (str "observed tree " (:child seed))
                               :version 1 :consolidated-from-event-count 1
                               :parent-tree-id (:parent seed)}})
        (let [handler #'logic/on-tree-description-updated-project-concept]
          (doseq [e (into [] (es/read (:event-store ctx)
                                      {:tenant-id (:tenant-id ctx)
                                       :types #{:ontology/tree-description-updated
                                                :living-description/tree-description-updated}}))
                  :when (= (:child seed) (:target-id e))]
            (handler (assoc ctx :event e)))))

    :record-tree-class-description
    (dispatch! ctx {:command/name :ontology/record-tree-class-description
                    :target-id (:target-id seed)
                    :body (:body seed)})

    :record-behavioral-seed
    (do (dispatch! ctx {:command/name :ontology/record-tree-description
                        :target-id (:behavior-id seed)
                        :body (cond-> {:capabilities ["x"] :strengths [] :weaknesses []
                                       :representative-uses ["x"] :avoid-when ["x"]
                                       :summary (or (:summary seed) "x")
                                       :version 1 :consolidated-from-event-count 1
                                       :scope :behavioral-subtree
                                       :composes-into (vec (:composes-into seed))}
                                (:parent-behavior seed) (assoc :parent-behavior (:parent-behavior seed)))})
        (let [handler #'logic/on-behavioral-subtree-description-updated-project-concept]
          (doseq [e (into [] (es/read (:event-store ctx)
                                      {:tenant-id (:tenant-id ctx)
                                       :types #{:ontology/tree-description-updated
                                                :living-description/tree-description-updated}}))]
            (handler (assoc ctx :event e)))))

    :assign-task-class
    (dispatch! ctx {:command/name :ontology/assign-task-class
                    :source-sheet-id (id (+ 9200 (* 10 (:n seed))))
                    :source-tick-id (id (+ 9201 (* 10 (:n seed))))
                    :source-node-id (id (+ 9202 (* 10 (:n seed))))
                    :assigned-tree-id (:assigned-tree-id seed)
                    :confidence 0.95
                    :top-candidates []
                    :reasoning "seed classification"
                    :was-fresh-mint? false
                    :behavioral-subtrees (vec (:behavioral-subtrees seed))})

    :seed-abstract-behavior
    (dispatch! ctx {:command/name :ontology/record-tree-description
                    :target-id (:behavior-id seed)
                    :body {:capabilities ["abstract parent"] :strengths [] :weaknesses []
                           :representative-uses [] :avoid-when []
                           :summary "abstract behavioral parent"
                           :version 1 :consolidated-from-event-count 1
                           :scope :behavioral-subtree}})

    :class-occurrence
    (let [n (:n seed)
          sheet (id (+ 8000 n)) tick (id (+ 8100 n)) node (id (+ 8200 n))
          class-id (:class-id seed)]
      (dispatch! ctx (cond-> {:command/name :ontology/assign-task-class
                              :source-sheet-id sheet :source-tick-id tick :source-node-id node
                              :assigned-tree-id class-id :confidence 0.95
                              :top-candidates [] :reasoning "test" :was-fresh-mint? false}
                       (:behavioral-subtrees seed) (assoc :behavioral-subtrees (vec (:behavioral-subtrees seed)))))
      (dispatch! ctx {:command/name :evaluation/record-judge-score
                      :sheet-id sheet :node-id (id (+ 8400 n)) :tick-id tick
                      :judge-name "quality" :judge-config {} :score (:score seed)
                      :feedback "" :dimensions []})
      (dispatch! ctx {:command/name :sheet/record-rlm-tree-execution-completion
                      :sheet-id (id (+ 8300 n)) :tick-id (id (+ 8500 n))
                      :source-sheet-id sheet :source-tick-id tick
                      :trajectory [] :total-usage {:total-tokens 0}
                      :tree-fingerprint (:fingerprint seed)
                      :status :success :duration-ms 100})
      (es/append (:event-store ctx)
                 {:tenant-id (:tenant-id ctx)
                  :events [(es/->event
                             {:type :ontology/tree-class-occurrence-recorded
                              :tags #{[:tick tick] [:description-target class-id]}
                              :body {:source-sheet-id sheet :source-tick-id tick
                                     :source-node-id node
                                     :source-completion-event-id (id (+ 8600 n))
                                     :assigned-tree-id class-id :verdict :success
                                     :recorded-at (str (time/now))}})]}))))

(defn- colbert-docs->raw
  "ColBERT's raw result shape (snake_case, string granularity)."
  [docs]
  (mapv (fn [{:keys [document-id content score rank granularity target-id]}]
          {:content content :score score :rank rank
           :document-id document-id
           :document_metadata {:granularity (name granularity)
                               :target-id (str target-id)
                               :confidence 1.0
                               :last-update "2026"}})
        docs))

(defn- reranker-rows
  "The reranker stub: rows from the answer table whose document-id is among
   the candidates it was handed, in the table's (the model's) order."
  [table candidates]
  (let [wanted (set (map :document-id candidates))]
    (into [] (filter #(contains? wanted (:document-id %))) table)))

(defn- run-world
  "Build a fresh in-memory world for one golden, apply its seed ops, run
   `call-fn` (a fn of the ctx) under the stubbed seams, and return
   {:result <call-fn's value> :calls <what each stubbed seam observed>}.

   The fixed fresh-mint UUID is scoped to the call under test only, so the
   seed commands keep their own random ids. The domain-penalty pass scores
   with the embedding backend (fake vectors), never the real ColBERT bridge."
  [{:keys [vocabulary colbert-documents reranker-answers merge-judge fresh-uuid seed ctx]} call-fn]
  (let [base (th/create-test-context)]
    (try
    (let [world (-> base
                    (assoc :command-registry (cp/global-command-registry)
                           :domain-penalty-config {:scorer :embedding}
                           :ontology/store-id (random-uuid)
                           :ontology/index-store (index-store/directory-index-store
                                                  (.toFile (java.nio.file.Files/createTempDirectory
                                                            "golden-family-index-" (make-array java.nio.file.attribute.FileAttribute 0))))
                           :ontology/indexes {logic/family-index-id
                                              (logic/family-index-definition (fake-index-embedder vocabulary))})
                    (merge ctx))
          calls (atom {:colbert [] :reranker [] :merge-judge []})
          raw (colbert-docs->raw colbert-documents)]
      (with-redefs [colbert/search
                    (fn [_ctx opts]
                      (swap! calls update :colbert conj {:query (:query opts) :k (:k opts)})
                      (vec (take (:k opts) raw)))

                    logic/reranker-rerank!
                    (fn [_ctx opts]
                      (swap! calls update :reranker conj
                             {:query (:query opts)
                              :intent (:intent opts)
                              :candidate-ids (mapv :document-id (:candidates opts))
                              :existing-domain-labels (:existing-domain-labels opts)
                              :model (:model opts)})
                      (reranker-rows reranker-answers (:candidates opts)))

                    logic/merge-family!
                    (fn [_ctx opts]
                      (swap! calls update :merge-judge conj
                             {:signature (:signature opts)
                              :reasoning (:reasoning opts)
                              :candidates (mapv #(select-keys % [:id :label :description])
                                                (:candidates opts))})
                      (or merge-judge {:kind :unknown}))

                    logic/embedding-embed-text (fake-embedder vocabulary)]
        (inject-index-created! world)
        (doseq [s seed] (apply-seed! world s))
        (let [result (if fresh-uuid
                       (with-redefs [clojure.core/random-uuid (constantly fresh-uuid)]
                         (call-fn world))
                       (call-fn world))]
          {:result result :calls @calls})))
      (finally (th/stop-context base)))))

;; ---------------------------------------------------------------------------
;; Replay one method per seam
;; ---------------------------------------------------------------------------

(defmulti replay
  "Replay a golden's `inputs` through the public seam named `seam` and return
   the output the golden recorded."
  (fn [seam _inputs] seam))

(defmethod replay 'ai.obney.orc.ontology.interface/classify-task
  [_ inputs]
  (run-world inputs (fn [ctx] (ontology/classify-task ctx (:opts inputs)))))

(defmethod replay 'ai.obney.orc.ontology.interface/classify-behaviors
  [_ inputs]
  (run-world inputs
             (fn [ctx]
               {:with-structural-context (ontology/classify-behaviors ctx (:opts inputs))
                :without-structural-context (ontology/classify-behaviors
                                              ctx (dissoc (:opts inputs) :structural-context))})))

(defmethod replay 'ai.obney.orc.ontology.core.logic/nearest-families
  [_ inputs]
  (let [seen (atom [])
        orig lib/fuse]
    (with-redefs [lib/fuse
                  (fn [& args]
                    (let [r (apply orig args)]
                      (swap! seen conj (mapv #(select-keys % [:uri :score :ranks]) r))
                      r))]
      (run-world inputs
                 (fn [ctx]
                   {:families (logic/nearest-families ctx (:query inputs))
                    :families-with-proposed (logic/nearest-families
                                              ctx (assoc (:query inputs) :proposed (:proposed inputs)))
                    :fused @seen})))))

(defn- search-opts
  "The EDN-safe name for the exclusion predicate classify-task hands
   search-descriptions."
  [opts]
  (cond-> opts
    (= :family-candidate? (:exclude? opts)) (assoc :exclude? logic/family-candidate?)))

(defmethod replay 'ai.obney.orc.ontology.interface/search-descriptions
  [_ inputs]
  (run-world inputs
             (fn [ctx]
               (into {}
                     (map (fn [{:keys [name opts]}]
                            [name (ontology/search-descriptions ctx (search-opts opts))]))
                     (:searches inputs)))))

(defmethod replay 'ai.obney.orc.ontology.core.logic/harvest-body
  [_ inputs]
  (run-world inputs
             (fn [ctx]
               (let [{:keys [description occurrences domain-family-id ordinary-class-id worked-pattern-cases]} inputs]
                 {:two-arity-body (logic/harvest-body description occurrences)
                  :domain-family-body (logic/harvest-body ctx description occurrences domain-family-id)
                  :ordinary-class-body (logic/harvest-body ctx description occurrences ordinary-class-id)
                  :no-description-body (logic/harvest-body ctx nil occurrences ordinary-class-id)
                  :worked-pattern-choices
                  (into {}
                        (map (fn [{:keys [name description]}]
                               [name (logic/best-recommended-pattern description)]))
                        worked-pattern-cases)}))))

(defmethod replay 'ai.obney.orc.ontology.core.queries/nearest-abstract-behavior
  [_ inputs]
  (run-world inputs
             (fn [ctx]
               (into {}
                     (map (fn [class-id] [class-id (queries/nearest-abstract-behavior ctx class-id)]))
                     (:class-ids inputs)))))

(defmethod replay 'ai.obney.orc.ontology.core.todo-processors/maybe-harvest!
  [_ inputs]
  (run-world inputs
             (fn [ctx]
               (let [class-id (:class-id inputs)
                     minted (fn []
                              (->> (into [] (es/read (:event-store ctx)
                                                     {:types #{:ontology/behavioral-subtree-minted
                                                               :classification/behavioral-subtree-minted}
                                                      :tenant-id (:tenant-id ctx)}))
                                   (mapv #(select-keys % [:name :provenance :parent-behavior
                                                          :harvested-from-tree-class :target-id]))))
                     below-gate (do (processors/maybe-harvest! ctx (:below-gate-class-id inputs))
                                    (minted))
                     _ (processors/maybe-harvest! ctx class-id)
                     after-first (minted)
                     _ (processors/maybe-harvest! ctx class-id)
                     after-second (minted)
                     target-id (:target-id (first after-first))
                     stored (ontology/get-description ctx :tree-fingerprint target-id)]
                 {:minted-below-gate below-gate
                  :minted-after-first-call after-first
                  :minted-after-second-call after-second
                  :stored-description (select-keys stored [:capabilities :strengths :weaknesses
                                                           :representative-uses :avoid-when :summary
                                                           :scope :parent-behavior :recommended-pattern
                                                           :consolidated-from-event-count])}))))

;; ---------------------------------------------------------------------------
;; Golden specs
;; ---------------------------------------------------------------------------

(def ^:private vocabulary
  "The fixed fake-embedding vocabulary every golden shares: 24 words that
   separate the fixture domains (recipes, running, chess, documents, meals)."
  ["recipe" "scale" "batch" "bake" "cookie" "bread" "marathon" "running" "mileage" "week"
   "race" "chess" "opening" "study" "document" "extract" "date" "summary" "meal" "keto"
   "plan" "carb" "shopping" "training"])

(defn- colbert-doc
  [n granularity content score rank]
  {:document-id (str ":" (name granularity) ":" (id n))
   :granularity granularity
   :target-id (id n)
   :content content
   :score score
   :rank rank})

(defn- answer
  "One reranker answer row (the stubbed LLM's output for one candidate)."
  [doc-id fitness reasoning & {:as verdict}]
  (merge {:document-id doc-id :fitness-score fitness :reasoning reasoning} verdict))

(def specs
  {:classify/matched-assignment
   {:seam 'ai.obney.orc.ontology.interface/classify-task
    :why "A confident match: top-1 (0.95) clears both the match threshold (0.7) and the specificity threshold (0.9), so the task is assigned to it directly with no walk-down and no domain axis (a :tree-fingerprint candidate)."
    :inputs {:opts {:task-signature "extract key dates and entities from a long RFP document"
                    :threshold 0.7}
             :vocabulary vocabulary
             :colbert-documents [(colbert-doc 100 :tree-fingerprint "ChunkedExtraction: per-chunk :llm extraction then aggregate." 0.9 1)
                                 (colbert-doc 101 :tree-fingerprint "SequentialPipeline: chain :llm calls." 0.7 2)]
             :reranker-answers [(answer (str ":tree-fingerprint:" (id 100)) 0.95
                                        "Chunked extraction matches the long-document key-date task.")
                                (answer (str ":tree-fingerprint:" (id 101)) 0.55
                                        "A pipeline is a weaker fit for a single long document.")]
             :fresh-uuid (id 9999)}}

   :classify/deferral
   {:seam 'ai.obney.orc.ontology.interface/classify-task
    :why "The reranker could not rank (its answer table is empty, so the join falls back to raw ColBERT ordering stamped :colbert-fallback): the classifier DEFERS -- nothing is assigned, the outcome is :uncertain -- rather than reading a nil fitness as 0.0 and minting."
    :inputs {:opts {:task-signature "summarise the quarterly board minutes"
                    :threshold 0.7}
             :vocabulary vocabulary
             :colbert-documents [(colbert-doc 100 :tree-fingerprint "ChunkedExtraction: per-chunk :llm extraction then aggregate." 0.8 1)
                                 (colbert-doc 101 :tree-fingerprint "SequentialPipeline: chain :llm calls." 0.6 2)]
             :reranker-answers []
             :fresh-uuid (id 9999)}}

   :classify/walk-down
   {:seam 'ai.obney.orc.ontology.interface/classify-task
    :why "Top-1 (0.85) clears the match threshold (0.7) but not the specificity threshold (0.9), so the walk-down descends the tree-class hierarchy: the best child (0.92) is taken, and the walk stops at a leaf."
    :inputs {:opts {:task-signature "extract per-section summaries from a report"
                    :threshold 0.7}
             :vocabulary vocabulary
             :seed [{:op :ensure-narrower :parent (id 100) :child (id 110)}
                    {:op :ensure-narrower :parent (id 100) :child (id 111)}
                    {:op :record-tree-class-description
                     :target-id (id 110)
                     :body {:capabilities ["summarise each section"] :strengths [] :weaknesses []
                            :representative-uses ["per-section report summaries"] :avoid-when []
                            :summary "PerSectionSummary: one :llm summary per section, then concatenate."
                            :version 1 :consolidated-from-event-count 1}}
                    {:op :record-tree-class-description
                     :target-id (id 111)
                     :body {:capabilities ["one global summary"] :strengths [] :weaknesses []
                            :representative-uses ["single-pass whole-document summary"] :avoid-when []
                            :summary "WholeDocSummary: a single :llm call over the entire document."
                            :version 1 :consolidated-from-event-count 1}}]
             :colbert-documents [(colbert-doc 100 :tree-fingerprint "SummaryTrees: a broad family of summarisation shapes." 0.85 1)]
             :reranker-answers [(answer (str ":tree-fingerprint:" (id 100)) 0.85
                                        "Summarisation family fits, but the task is more specific.")
                                (answer (str (id 110)) 0.92
                                        "Per-section summarisation is the tighter fit.")
                                (answer (str (id 111)) 0.4
                                        "A single global summary ignores the per-section requirement.")]
             :fresh-uuid (id 9999)}}

   :classify/domain-family-landing
   {:seam 'ai.obney.orc.ontology.interface/classify-task
    :why "The top-1 shape class is judged :partial on the domain axis. A family with the same canonical label already exists; the family is excluded from the ranking (it appears in ColBERT but never reaches the reranker), proposed to the merge judge, and the judge's :same verdict lands the task on the existing family."
    :inputs {:opts {:task-signature "double my sourdough bread recipe for a bakery order"
                    :threshold 0.7}
             :vocabulary vocabulary
             :seed [{:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 301)
                     :domain-label "recipe-scaling"
                     :birth-description "Domain family \"recipe-scaling\". Purpose: scale a tested baking recipe to a new batch size and flag ingredients that do not scale linearly. Birth task: scale my cookie recipe from 24 to 96 cookies."}
                    {:op :mint-domain-child :parent-tree-id (id 91) :child-tree-id (id 302)
                     :domain-label "marathon-training-plan"
                     :birth-description "Domain family \"marathon-training-plan\". Purpose: build a weekly running schedule toward a race date from the runner's current mileage. Birth task: a 16-week marathon plan."}]
             :colbert-documents [(colbert-doc 100 :tree-class "ScalingShape: scale quantities of a fixed formula." 0.9 1)
                                 (colbert-doc 301 :tree-class "Domain family recipe-scaling." 0.88 2)
                                 (colbert-doc 101 :tree-class "SequentialPipeline: chain :llm calls." 0.5 3)]
             :reranker-answers [(answer (str ":tree-class:" (id 100)) 0.95
                                        "Scaling a formula to a new batch size matches the shape."
                                        :domain-coverage :partial
                                        :domain-label "Recipe Scaling"
                                        :domain-reasoning "Shares the subject matter (baking recipes) and the output kind (a scaled recipe).")
                                (answer (str ":tree-class:" (id 101)) 0.3 "A pipeline does not scale a formula."
                                        :domain-coverage :uncovered
                                        :domain-label "Pipeline"
                                        :domain-reasoning "Unrelated.")]
             :merge-judge {:kind :same :family (id 301)
                           :reasoning "Same subject matter (baking recipes) and same output kind (a scaled recipe)."}
             :fresh-uuid (id 9999)}}

   :classify/domain-family-mint
   {:seam 'ai.obney.orc.ontology.interface/classify-task
    :why "A task on a NEW domain: no family shares its label, the nearest families are shown to the merge judge, and a :new verdict mints a family under the matched shape at its derived (stable) identity."
    :inputs {:opts {:task-signature "plan a chess opening study schedule for a club player"
                    :threshold 0.7}
             :vocabulary vocabulary
             :seed [{:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 301)
                     :domain-label "recipe-scaling"
                     :birth-description "Domain family \"recipe-scaling\". Purpose: scale a tested baking recipe to a new batch size and flag ingredients that do not scale linearly. Birth task: scale my cookie recipe from 24 to 96 cookies."}
                    {:op :mint-domain-child :parent-tree-id (id 91) :child-tree-id (id 302)
                     :domain-label "marathon-training-plan"
                     :birth-description "Domain family \"marathon-training-plan\". Purpose: build a weekly running schedule toward a race date from the runner's current mileage. Birth task: a 16-week marathon plan."}]
             :colbert-documents [(colbert-doc 100 :tree-class "SchedulePlan: sequence study or training blocks over weeks." 0.9 1)]
             :reranker-answers [(answer (str ":tree-class:" (id 100)) 0.95
                                        "A weekly study schedule matches the plan shape."
                                        :domain-coverage :uncovered
                                        :domain-label "Chess Opening Study Plan"
                                        :domain-reasoning "No existing family covers chess study.")]
             :merge-judge {:kind :new :reasoning "Chess study is a different subject matter from running or baking."}
             :fresh-uuid (id 9999)}}

   :classify/covered-seed-protection
   {:seam 'ai.obney.orc.ontology.interface/classify-task
    :why "Covered-seed protection: the top-1 class is :partial on the domain axis, but the second candidate is a :covered, family-free leaf at or above the threshold -- it is preferred, nothing is minted, and the merge judge is never asked."
    :inputs {:opts {:task-signature "build a 12-week half marathon plan"
                    :threshold 0.7}
             :vocabulary vocabulary
             :seed [{:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 301)
                     :domain-label "recipe-scaling"
                     :birth-description "Domain family \"recipe-scaling\". Purpose: scale a tested baking recipe to a new batch size."}]
             :colbert-documents [(colbert-doc 100 :tree-class "SchedulePlan: sequence blocks over weeks." 0.9 1)
                                 (colbert-doc 101 :tree-class "RunningPlan: a weekly running schedule toward a race." 0.85 2)]
             :reranker-answers [(answer (str ":tree-class:" (id 100)) 0.95
                                        "A weekly schedule fits the plan shape."
                                        :domain-coverage :partial
                                        :domain-label "Half Marathon Plan"
                                        :domain-reasoning "Partly covers the running domain.")
                                (answer (str ":tree-class:" (id 101)) 0.9
                                        "The running-plan class covers this task fully."
                                        :domain-coverage :covered
                                        :domain-label "Running Plan"
                                        :domain-reasoning "Fully covered by the existing running-plan seed.")]
             :merge-judge {:kind :new :reasoning "must never be asked"}
             :fresh-uuid (id 9999)}}

   :classify/behaviors-composes-into
   {:seam 'ai.obney.orc.ontology.interface/classify-behaviors
    :why "classify-behaviors with a :structural-context shell: the behaviour that COMPOSES INTO the shell (200) is moved ahead of the one that does not (201), although the reranker scored 201 higher. Composes-into is a retrieval HINT, not a gate: the non-composer is still returned. The same world is also replayed WITHOUT the structural context to show the reranker's own order."
    :inputs {:opts {:task-signature "extract structured fields from a long supplier contract"
                    :threshold 0.7
                    :structural-context (id 100)
                    :top-n 3}
             :vocabulary vocabulary
             :seed [{:op :record-behavioral-seed :behavior-id (id 200) :composes-into [(id 100)]
                     :summary "Extraction turns raw text into typed structured items."}
                    {:op :record-behavioral-seed :behavior-id (id 201) :composes-into []
                     :summary "Analysis reasons over already-extracted items."}]
             :colbert-documents [(colbert-doc 201 :behavioral-subtree "Analysis reasons over already-extracted items." 0.9 1)
                                 (colbert-doc 200 :behavioral-subtree "Extraction turns raw text into typed structured items." 0.8 2)]
             :reranker-answers [(answer (str ":behavioral-subtree:" (id 201)) 0.9
                                        "Analysis is a plausible second step.")
                                (answer (str ":behavioral-subtree:" (id 200)) 0.85
                                        "Extraction is the clearest fit for structured fields.")]
             :fresh-uuid (id 9999)}}

   :nearest/domain-families-ranking
   {:seam 'ai.obney.orc.ontology.core.logic/nearest-families
    :why "nearest-families over REAL born families (minted by the real command with fake-embedding birth vectors): graph signal seeded from the ranking's tree-class candidate + embedding signal over the query text, rank-fused, filtered to agent-authored families (the ordinary shape class 90 is never shown), bounded to :merge-candidate-count (2 here). The second answer shows the proposed family always being included even when the bound would have dropped it."
    :inputs {:query {:signature "double my sourdough bread recipe for a bakery order"
                     :reasoning "scaling a baking recipe to a larger batch"
                     :ranking [{:document-metadata {:granularity :tree-class :target-id (id 90)}}]}
             :proposed (id 303)
             :ctx {:merge-candidate-count 2}
             :vocabulary vocabulary
             :seed [{:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 301)
                     :domain-label "recipe-scaling"
                     :birth-description "Domain family \"recipe-scaling\". Purpose: scale a tested baking recipe to a new batch size and flag ingredients that do not scale linearly. Birth task: scale my cookie recipe from 24 to 96 cookies."}
                    {:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 302)
                     :domain-label "marathon-training-plan"
                     :birth-description "Domain family \"marathon-training-plan\". Purpose: build a weekly running schedule toward a race date from the runner's current mileage. Birth task: a 16-week marathon plan."}
                    {:op :mint-domain-child :parent-tree-id (id 91) :child-tree-id (id 303)
                     :domain-label "chess-opening-study"
                     :birth-description "Domain family \"chess-opening-study\". Purpose: schedule opening study for a club player. Birth task: a chess opening study plan."}]
             :colbert-documents []
             :reranker-answers []}}

   :search/descriptions-granularity-exclude
   {:seam 'ai.obney.orc.ontology.interface/search-descriptions
    :why "search-descriptions: the granularity filter, the family exclusion (CV-E), the tree-class representative fold, and the over-fetch k."
    :inputs {:vocabulary vocabulary
             :seed [{:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 301)
                     :domain-label "recipe-scaling"
                     :birth-description "Domain family \"recipe-scaling\". Purpose: scale a tested baking recipe."}
                    {:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 302)
                     :domain-label "marathon-training-plan"
                     :birth-description "Domain family \"marathon-training-plan\". Purpose: build a running schedule."}]
             :colbert-documents [(colbert-doc 100 :tree-class "ScalingShape: scale quantities of a fixed formula." 0.95 1)
                                 (colbert-doc 100 :tree-fingerprint "ScalingShape: scale quantities of a fixed formula." 0.93 2)
                                 (colbert-doc 301 :tree-class "Domain family recipe-scaling." 0.9 3)
                                 (colbert-doc 302 :tree-fingerprint "Domain family marathon-training-plan (fingerprint row first)." 0.85 4)
                                 (colbert-doc 302 :tree-class "Domain family marathon-training-plan." 0.84 5)
                                 (colbert-doc 200 :behavioral-subtree "Extraction turns raw text into typed items." 0.7 6)
                                 (colbert-doc 500 :node-type "The :llm node executes one model call." 0.6 7)]
             :reranker-answers [(answer (str ":tree-class:" (id 100)) 0.9 "Scaling shape fits the recipe task.")
                                (answer (str ":tree-fingerprint:" (id 302)) 0.4 "Marathon fingerprint row is unrelated.")
                                (answer (str ":tree-class:" (id 302)) 0.35 "Marathon plan is unrelated.")]
             :searches [{:name :tree-axes-excluding-families
                         :opts {:query "scale a bread recipe" :granularity #{:tree-fingerprint :tree-class}
                                :k 4 :exclude? :family-candidate?}}
                        {:name :tree-axes-excluding-families-reranked
                         :opts {:query "scale a bread recipe" :granularity #{:tree-fingerprint :tree-class}
                                :k 4 :exclude? :family-candidate?
                                :rerank-with-intent "find the tree-class that best fits a recipe scaling task"}}
                        {:name :tree-class-only-no-exclusion
                         :opts {:query "scale a bread recipe" :granularity :tree-class :k 5}}
                        {:name :behavioral-subtree-only
                         :opts {:query "extract fields" :granularity :behavioral-subtree :k 2}}
                        {:name :all-granularities-default
                         :opts {:query "llm node" :k 3}}]}}

   :harvest/body-and-worked-pattern
   {:seam 'ai.obney.orc.ontology.core.logic/harvest-body
    :why "harvest-body: the consolidated tree-class description is transplanted (no second synthesis), the WORKED pattern is chosen by best-recommended-pattern (verdict-corroborated first, then support, then most recently reinforced; a failed-only class has none), :version 1 and :consolidated-from-event-count = occurrences are stamped, and the 4-arity stamps :domain-label only for a domain family."
    :inputs {:vocabulary vocabulary
             :seed [{:op :mint-domain-child :parent-tree-id (id 90) :child-tree-id (id 301)
                     :domain-label "recipe-scaling"
                     :birth-description "Domain family \"recipe-scaling\". Purpose: scale a tested baking recipe."}]
             :occurrences 12
             :domain-family-id (id 301)
             :ordinary-class-id (id 100)
             :description {:capabilities ["classify a document then extract fields per class"]
                           :strengths [{:trait "route by class before extraction"
                                        :good-when "documents fall into a few stable classes"
                                        :recommended-pattern "[:llm {:reads [:doc] :writes [:class]}] [:map-each ...]"
                                        :confidence 0.9 :evidence-count 12
                                        :verdict-corroborations 0
                                        :last-reinforced-at "2026-06-20T00:00:00Z"}
                                       {:trait "emits the shape-B worked tree for tasks of this class"
                                        :good-when "one real campaign verdict corroborated it"
                                        :recommended-pattern "[:llm {:reads [:doc] :writes [:items]}] SHAPE-B"
                                        :confidence 0.4 :evidence-count 2
                                        :verdict-corroborations 1
                                        :last-reinforced-at "2026-06-01T00:00:00Z"}
                                       {:trait "a strength with no worked DSL"
                                        :good-when "never offered as the worked pattern"
                                        :confidence 0.99 :evidence-count 30}]
                           :weaknesses [{:trait "emitted the shape-C tree for tasks of this class and it failed"
                                         :avoid-when "single-class corpora"
                                         :recommended-alternative "[:llm ...] SHAPE-C-FAILED"
                                         :confidence 0.8 :evidence-count 3}]
                           :representative-uses ["mixed-format intake pipelines"]
                           :avoid-when ["single-class corpora -- routing is wasted overhead"]
                           :summary "Classify-then-extract routing behavior for mixed document intake."
                           :version 3
                           :consolidated-from-event-count 12}
             :worked-pattern-cases
             [{:name :corroborated-beats-higher-support
               :description {:strengths [{:trait "bare artefact, heavily repeated" :recommended-pattern "BARE" :confidence 0.95 :verdict-corroborations 0}
                                         {:trait "verdict-corroborated once" :recommended-pattern "CORROBORATED" :confidence 0.3 :verdict-corroborations 1}]}}
              {:name :support-then-most-recently-reinforced
               :description {:strengths [{:trait "older, same support" :recommended-pattern "OLDER" :confidence 0.8 :last-reinforced-at "2026-05-01T00:00:00Z"}
                                         {:trait "newer, same support" :recommended-pattern "NEWER" :confidence 0.8 :last-reinforced-at "2026-06-01T00:00:00Z"}
                                         {:trait "lower support, newest" :recommended-pattern "LOWER" :confidence 0.5 :last-reinforced-at "2026-07-01T00:00:00Z"}]}}
              {:name :failed-only-class-has-no-worked-pattern
               :description {:strengths []
                             :weaknesses [{:trait "failed shape" :recommended-alternative "FAILED-SHAPE" :confidence 0.9}]}}]}}

   :harvest/ancestor-walk
   {:seam 'ai.obney.orc.ontology.core.queries/nearest-abstract-behavior
    :why "The ancestor walk: from the class's classified behaviour, skos:broader UP to the top abstract behaviour (230 -> 220 -> 210). A class never behaviourally classified has no anchor (nil: harvest is skipped, never an orphan); a class classified on a root behaviour anchors on it."
    :inputs {:vocabulary vocabulary
             :seed [{:op :record-behavioral-seed :behavior-id (id 210) :composes-into []
                     :summary "Abstract root behaviour."}
                    {:op :record-behavioral-seed :behavior-id (id 220) :parent-behavior (id 210) :composes-into []
                     :summary "Middle behaviour."}
                    {:op :record-behavioral-seed :behavior-id (id 230) :parent-behavior (id 220) :composes-into []
                     :summary "Leaf behaviour."}
                    {:op :assign-task-class :n 1 :assigned-tree-id (id 100)
                     :behavioral-subtrees [{:behavior-id (id 230) :confidence 0.9 :reasoning "leaf fit"}]}
                    {:op :assign-task-class :n 2 :assigned-tree-id (id 102)
                     :behavioral-subtrees [{:behavior-id (id 210) :confidence 0.9 :reasoning "root fit"}]}]
             :class-ids [(id 100) (id 101) (id 102)]}}

   :harvest/harvested-mint
   {:seam 'ai.obney.orc.ontology.core.todo-processors/maybe-harvest!
    :why "The harvested mint, end to end through maybe-harvest! with the DEFAULT conservative gate: 12 recurring, coherent (one shape), well-scored occurrences of class 100 pass; a class with 2 occurrences is below the gate. The mint is named for the class, parented under the nearest abstract behaviour, fires ONCE (a second call mints nothing), and the stored behaviour carries the transplanted description plus the worked pattern."
    :inputs {:vocabulary vocabulary
             :class-id (id 100)
             :below-gate-class-id (id 101)
             :seed (into [{:op :seed-abstract-behavior :behavior-id (id 210)}
                          {:op :record-tree-class-description
                           :target-id (id 100)
                           :body {:capabilities ["classify a document then extract fields per class"]
                                  :strengths [{:trait "route by class before extraction"
                                               :good-when "documents fall into a few stable classes"
                                               :recommended-pattern "[:llm {:reads [:doc] :writes [:class]}] [:map-each ...]"
                                               :confidence 0.9 :evidence-count 12
                                               :first-observed-at "2026-06-01T00:00:00Z"
                                               :last-reinforced-at "2026-06-20T00:00:00Z"}]
                                  :weaknesses []
                                  :representative-uses ["mixed-format intake pipelines"]
                                  :avoid-when ["single-class corpora -- routing is wasted overhead"]
                                  :summary "Classify-then-extract routing behavior for mixed document intake."
                                  :version 3
                                  :consolidated-from-event-count 12}}
                          {:op :record-tree-class-description
                           :target-id (id 101)
                           :body {:capabilities ["x"] :strengths [] :weaknesses []
                                  :representative-uses ["x"] :avoid-when []
                                  :summary "A class below the gate."
                                  :version 1 :consolidated-from-event-count 1}}]
                         (concat
                           (for [n (range 12)]
                             (cond-> {:op :class-occurrence :n n :class-id (id 100)
                                      :fingerprint "shape-A" :score 0.85}
                               (zero? n) (assoc :behavioral-subtrees
                                                [{:behavior-id (id 210) :confidence 0.9 :reasoning "x"}])))
                           (for [n (range 12 14)]
                             {:op :class-occurrence :n n :class-id (id 101)
                              :fingerprint "shape-B" :score 0.85})))}}})

(defn capture!
  "Capture one golden from today's code and write it to disk."
  [kw]
  (let [{:keys [seam why inputs]} (get specs kw)
        inputs (edn-round-trip inputs)
        output (replay seam inputs)]
    (write-golden! kw {:golden kw :seam seam :why why :inputs inputs :output output})
    kw))

(defn capture-all! []
  (mapv capture! (sort (keys specs))))
