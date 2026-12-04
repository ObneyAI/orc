(ns ai.obney.orc.ontology.e4-code-node-graph-search-test
  "Experiment E4: a code node gives an LLM node graph context from a custom graph.

   A workshop graph has two custom predicates, `shop:partOf` (refined by `shop:fastenedTo`) and
   the symmetric `shop:compatibleWith`. The sheet is a code node and an LLM node. The code node
   searches the graph through the ontology library's public interface, walks the custom
   predicates from the best hits, fuses the lists and writes its own blackboard key. The LLM
   node reads that key. A fake provider records the prompt the model receives.

   The point: a concept reachable only through a custom predicate reaches the model. Graph
   search once ignored custom predicates.

   The sheet runs through ORC's public `build-workflow!` and `execute`. Only the provider
   seam (`router/completion`) is faked, so the prompt asserted on is the one the real LLM leaf
   builds."
  (:require [ai.obney.ontology.embed-djl :as embed-djl]
            [ai.obney.ontology.embedder :as embedder]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.complex-e2e-support :as live]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [litellm.router :as router])
  (:import [java.nio.file Files Paths]
           [java.nio.file.attribute FileAttribute]))

;; ---------------------------------------------------------------------------
;; The workshop graph
;; ---------------------------------------------------------------------------

(def ^:private graph-id "e4-workshop")

(def ^:private question "Which fittings suit bandsaw?")

(def ^:private concepts
  "uri, label, description. The riser block shares no word with the question."
  [["urn:shop:bandsaw" "Bandsaw"
    "A power saw with a looping toothed blade for cutting curves in timber."]
   ["urn:shop:worktable" "Worktable"
    "The flat surface that carries the timber while it is cut."]
   ["urn:shop:trunnion" "Trunnion"
    "A pivoting cradle that tilts the flat surface."]
   ["urn:shop:riser-block" "Riser Block"
    "A spacer that raises the upper guide assembly to deepen the cut capacity."]
   ["urn:shop:sourdough" "Sourdough"
    "A fermented loaf baked in the kitchen, far from the workshop."]])

(def ^:private relationships
  "The trunnion is fastened to the worktable, which is part of the bandsaw. The riser block is
   compatible with the bandsaw, stated from the riser block's side."
  [["urn:shop:trunnion" "shop:fastenedTo" "urn:shop:worktable"]
   ["urn:shop:worktable" "shop:partOf" "urn:shop:bandsaw"]
   ["urn:shop:riser-block" "shop:compatibleWith" "urn:shop:bandsaw"]])

(defn- ok!
  "The result of a graph write, or an exception naming the anomaly."
  [result]
  (when (:cognitect.anomalies/category result)
    (throw (ex-info "workshop fixture write failed" result)))
  result)

(defn- build-workshop!
  "Create the workshop graph in the context's event store."
  [ctx]
  (ok! (ontology/create-ontology! ctx {:name "Workshop" :ontology-id graph-id}))
  (ok! (ontology/register-predicate! ctx graph-id {:predicate "shop:partOf" :policy {}}))
  (ok! (ontology/register-predicate! ctx graph-id {:predicate "shop:fastenedTo"
                                                    :policy {:refines ["shop:partOf"]}}))
  (ok! (ontology/register-predicate! ctx graph-id {:predicate "shop:compatibleWith"
                                                    :policy {:symmetric? true}}))
  (doseq [[uri label description] concepts]
    (ok! (ontology/create-concept! ctx graph-id {:uri uri :label label :description description
                                                  :scope :custom})))
  (doseq [[source predicate target] relationships]
    (ok! (ontology/create-relationship! ctx {:source-ontology-id graph-id :source-uri source
                                             :target-ontology-id graph-id :target-uri target
                                             :predicate predicate}))))

;; ---------------------------------------------------------------------------
;; Injected capabilities
;; ---------------------------------------------------------------------------

(defn- tokens [text]
  (re-seq #"[a-z]+" (str/lower-case text)))

(defn- bag-of-words
  "A deterministic 64-dimension vector: each word adds one to the dimension its hash selects."
  [text]
  (let [dimensions 64]
    (reduce (fn [acc word] (update acc (mod (hash word) dimensions) inc))
            (vec (repeat dimensions 0.0))
            (tokens text))))

(defn- fake-embedder
  "A deterministic Embedder. While `failing?` holds true, it throws, as a model outage would."
  [failing?]
  (reify embedder/Embedder
    (model-id [_] "fake-bag-of-words-v1")
    (embed-texts [_ texts]
      (when @failing? (throw (ex-info "the embedding model is down" {})))
      (mapv bag-of-words texts))))

(defn- temp-index-directory []
  (let [parent (Paths/get "target" (make-array String 0))]
    (Files/createDirectories parent (make-array FileAttribute 0))
    (str (Files/createTempDirectory parent "e4-index-" (make-array FileAttribute 0)))))

(defn- delete-recursively [path]
  (let [file (io/file path)]
    (when (.isDirectory file)
      (doseq [child (.listFiles file)] (delete-recursively child)))
    (.delete file)))

(defn- host-context
  "The keys an ORC host puts in the execution context so a code node can use indexed signals."
  [index-directory embedder]
  {:ontology/store-id "e4-store"
   :ontology/index-store (index-store/directory-index-store index-directory)
   :ontology/indexes {:meaning {:kind :vector
                                :fields [:label :description]
                                :embedder embedder}}})

(defmacro ^:private with-workshop
  "Run body with an ORC test context that carries the host's ontology keys and holds the
   workshop graph. `failing?` is bound to the embedder's outage switch. With
   `:without-indexes? true` the host defines no index. `:embedder` replaces the fake one."
  [[ctx-sym failing-sym & [{:keys [without-indexes? embedder]}]] & body]
  `(let [directory# (temp-index-directory)
         ~failing-sym (atom false)
         host# (cond-> (host-context directory# (or ~embedder (fake-embedder ~failing-sym)))
                 ~without-indexes? (dissoc :ontology/indexes))]
     (try
       (h/with-async-test-context [~ctx-sym {:context host#}]
         (build-workshop! ~ctx-sym)
         ~@body)
       (finally (delete-recursively directory#)))))

;; ---------------------------------------------------------------------------
;; The sheet code nodes
;; ---------------------------------------------------------------------------

(defn probe-host-keys
  "A code node that reports which host keys its context carries."
  [{:keys [inputs] :as context}]
  {:seen (pr-str {:store-id (:ontology/store-id context)
                  :index-store? (some? (:ontology/index-store context))
                  :index-ids (vec (keys (:ontology/indexes context)))
                  :event-store? (some? (:event-store context))
                  :tenant? (some? (:tenant-id context))
                  :question (get inputs :question)})})

(defn- fq [function-name]
  (str "ai.obney.orc.ontology.e4-code-node-graph-search-test/" function-name))

(def ^:private custom-predicates ["shop:partOf" "shop:compatibleWith"])

(defn- unwrap!
  "A library read's value, or an exception that carries its anomaly. A node that returns after
   a failed search would give the model an empty context; one that throws fails the node."
  [result]
  (if (:cognitect.anomalies/category result)
    (throw (ex-info (:cognitect.anomalies/message result) result))
    result))

(defn- search-hits
  "Search by lexical match and by embedding. Returns {:hits [...] :signals {...}}; :signals is
   present only when the search ran in :partial mode."
  [context question on-signal-failure]
  (let [result (unwrap! (ontology/search context graph-id
                                         {:query-text question
                                          :signals #{:lexical :embedding}
                                          :limit 1
                                          :on-signal-failure on-signal-failure}))]
    (if (map? result)
      {:hits (:results result) :signals (:signals result)}
      {:hits result})))

(defn- render-context [context fused relationships signals]
  (let [by-key (unwrap! (ontology/get-concept-map context {:ontology-id graph-id}))]
    (str/join
     "\n"
     (concat
      (for [{:keys [ontology-id uri]} fused
            :let [{:keys [label description]} (get by-key [ontology-id uri])]]
        (str "concept " uri ": " label ". " description))
      (for [{:keys [source-uri predicate target-uri]} relationships]
        (str "relationship " source-uri " " predicate " " target-uri))
      (for [[signal {:keys [status message]}] (sort-by key signals)]
        (str "signal " (name signal) " " (name status) (when message (str ": " message))))))))

(defn- graph-context
  "Search, walk the custom predicates from the best hits, fuse the lists and render the result."
  [context on-signal-failure]
  (let [question (get-in context [:inputs :question])
        {:keys [hits signals]} (search-hits context question on-signal-failure)
        {:keys [concepts relationships]}
        (when (seq hits)
          (unwrap! (ontology/subgraph context graph-id {:seeds (mapv :uri hits)
                                                        :properties custom-predicates
                                                        :max-depth 2
                                                        :max-concepts 10})))
        reached (remove #(zero? (:depth %)) concepts)
        fused (ontology/fuse {:search hits :graph reached})]
    (render-context context (take 6 fused) relationships signals)))

(defn graph-context-node
  "The code node: it writes its own key. A failed signal fails the node."
  [context]
  {:graph-context (graph-context context :fail)})

;; ---------------------------------------------------------------------------
;; A code node context carries the host keys
;; ---------------------------------------------------------------------------

(deftest code-node-context-carries-the-hosts-ontology-keys
  (with-workshop [ctx failing?]
    (let [sheet-id (sheet/build-workflow! ctx
                     (sheet/workflow "e4-host-keys"
                       (sheet/blackboard {:question :string :seen :string})
                       (sheet/sequence "main"
                         (sheet/code "probe" :fn (fq "probe-host-keys")
                                     :reads [:question] :writes [:seen]))))
          result (sheet/execute ctx sheet-id {:question question})
          seen (read-string (get-in result [:outputs :seen]))]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (is (= "e4-store" (:store-id seen)))
      (is (true? (:index-store? seen)))
      (is (= [:meaning] (:index-ids seen)))
      (is (true? (:event-store? seen)))
      (is (true? (:tenant? seen)))
      (is (= question (:question seen))
          "the node's reads arrive under :inputs"))))

;; ---------------------------------------------------------------------------
;; The graph context sheet
;; ---------------------------------------------------------------------------

(defn- graph-sheet
  "The sheet: a code node that writes :graph-context, and an LLM node that reads it."
  [sheet-name code-function & {:keys [model]}]
  (sheet/workflow sheet-name
    (sheet/blackboard {:question :string :graph-context :string :answer :string})
    (sheet/sequence "main"
      (sheet/code "graph-context" :fn (fq code-function)
                  :reads [:question] :writes [:graph-context])
      (apply sheet/llm "answer"
             :instruction "Answer the question from the graph context."
             :reads [:question :graph-context] :writes [:answer]
             :options {:use-function-calling? true :max-retries 0 :retry-delay-ms 1}
             (when model [:model model])))))

(def ^:private fixed-answer "Fit the riser block.")

(defn- run-sheet
  "Build and execute the sheet with a fake provider that records every request and answers with
   the fixed answer. Returns {:result :requests :prompt}, where :prompt is all message text the
   provider received."
  [ctx definition]
  (let [requests (atom [])]
    (with-redefs [router/supports-function-calling? (constantly true)
                  router/completion
                  (fn [_provider request]
                    (swap! requests conj request)
                    {:id "e4-response" :model "e4/fake-model"
                     :usage {:prompt_tokens 1 :completion_tokens 1 :total_tokens 2}
                     :choices [{:finish-reason "tool_calls"
                                :message {:tool-calls [{:function {:name "submit_response"
                                                                   :arguments (str "{\"answer\":\"" fixed-answer "\"}")}}]}}]})]
      (let [sheet-id (sheet/build-workflow! ctx definition)
            result (sheet/execute (assoc ctx :llm-provider :deterministic-provider)
                                  sheet-id {:question question})]
        {:result result
         :requests @requests
         :prompt (str/join "\n" (map pr-str @requests))}))))

(deftest custom-predicate-only-concept-reaches-the-model
  (with-workshop [ctx failing?]
    (testing "the fixture: no search signal finds the riser block"
      (let [hits (ontology/search ctx graph-id {:query-text question
                                                :signals #{:lexical :embedding}
                                                :limit 10})
            riser (first (filter #(= "urn:shop:riser-block" (:uri %)) hits))]
        (is (vector? hits) (pr-str hits))
        (is (= "urn:shop:bandsaw" (:uri (first hits))) "the best match is the bandsaw")
        (is (some? riser) "the embedding signal ranks every entry, so the riser block is listed")
        (is (not (contains? (:signal-scores riser) :lexical)) "no lexical match")
        (is (zero? (:embedding (:signal-scores riser))) "an embedding score of zero")))
    (testing "the fixture: the riser block is reachable by a custom predicate alone"
      (let [routes (ontology/paths ctx graph-id {:from "urn:shop:bandsaw" :to "urn:shop:riser-block"
                                                 :properties ["shop:compatibleWith"]})]
        (is (= [1] (mapv :length routes)))))
    (let [{:keys [result requests prompt]} (run-sheet ctx (graph-sheet "e4-main" "graph-context-node"))
          written (get-in result [:outputs :graph-context])]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (testing "the code node's write is on the blackboard"
        (is (string? written))
        (is (str/includes? written "Riser Block")))
      (testing "the model received the best lexical match and the custom-predicate-only concept"
        (is (= 1 (count requests)))
        (is (str/includes? prompt "Bandsaw"))
        (is (str/includes? prompt "Riser Block"))
        (is (str/includes? prompt "shop:compatibleWith")))
      (testing "the concept two custom hops away, through a refinement, arrives too"
        (is (str/includes? prompt "Trunnion")))
      (testing "an unrelated concept stays out"
        (is (not (str/includes? prompt "Sourdough"))))
      (testing "the answer is the LLM node's write"
        (is (= fixed-answer (get-in result [:outputs :answer])))))))

;; ---------------------------------------------------------------------------
;; An unservable signal fails the node
;; ---------------------------------------------------------------------------

(deftest unservable-embedding-signal-fails-the-node-and-names-the-signal
  (with-workshop [ctx failing? {:without-indexes? true}]
    (let [{:keys [result requests]} (run-sheet ctx (graph-sheet "e4-no-index" "graph-context-node"))]
      (is (= :failure (:status result)))
      (is (str/includes? (str (:error result)) "embedding")
          (str "the failure names the signal: " (pr-str (:error result))))
      (is (nil? (get-in result [:outputs :graph-context]))
          "no empty context is written")
      (is (empty? requests) "the LLM node never runs"))))

;; ---------------------------------------------------------------------------
;; Partial search records the failed signal
;; ---------------------------------------------------------------------------

(defn graph-context-node-partial
  "The code node in :partial mode: a failed signal does not fail the node, and the context
   records its status."
  [context]
  {:graph-context (graph-context context :partial)})

(deftest partial-search-succeeds-and-records-the-failed-signal
  (with-workshop [ctx failing?]
    (ok! (ontology/catch-up-index! ctx graph-id :meaning))
    (reset! failing? true)
    (let [{:keys [result prompt]} (run-sheet ctx (graph-sheet "e4-partial" "graph-context-node-partial"))
          written (get-in result [:outputs :graph-context])]
      (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
      (testing "the context records the failed signal's status and cause"
        (is (str/includes? written "signal embedding failed"))
        (is (str/includes? written "the embedding model is down"))
        (is (str/includes? written "signal lexical ok")))
      (testing "the lexical match and the custom-predicate-only concept still arrive"
        (is (str/includes? prompt "Bandsaw"))
        (is (str/includes? prompt "Riser Block")))
      (is (= fixed-answer (get-in result [:outputs :answer]))))))

;; ---------------------------------------------------------------------------
;; Live variant
;; ---------------------------------------------------------------------------

(deftest live-custom-predicate-only-concept-reaches-a-real-model
  (live/with-real-openrouter
    (live/register-openrouter!)
    (with-open [real-embedder (embed-djl/embedder)]
      (with-workshop [ctx failing? {:embedder real-embedder}]
        (let [sheet-id (sheet/build-workflow! ctx
                         (graph-sheet "e4-live" "graph-context-node" :model live/openrouter-model))
              result (sheet/execute (assoc ctx :llm-provider :openrouter)
                                    sheet-id {:question question} :timeout-ms 120000)
              written (get-in result [:outputs :graph-context])]
          (is (= :success (:status result)) (pr-str (select-keys result [:status :error])))
          (is (str/includes? written "Bandsaw"))
          (is (str/includes? written "Riser Block")
              "the concept reachable only through a custom predicate is in the context")
          (is (re-find #"(?i)riser" (str (get-in result [:outputs :answer])))
              "the real model answers from that context")
          (live/assert-live-provenance! ctx (:trace-id result)))))))
