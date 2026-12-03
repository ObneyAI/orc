(ns ai.obney.orc.ontology.description-search-parity
  "The world and the search matrix of the description-search parity proof: a deterministic
   tenant whose descriptions are a history of whole bodies replayed by the cutover and claims
   written through ORC's real commands, and the description
   searches whose results the old ColBERT description index produced, frozen in
   fixtures/description_search_parity/expected.edn, and the library's late-interaction index
   must reproduce. The LLM reranker is a deterministic stub; the domain penalty runs for real."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]))

(defn id
  "The world's fixed identifiers."
  [n]
  (java.util.UUID. 0x31a0000000000000 (long n)))

(def expected-source-file
  "Where the capture writes the frozen results (the test reads them from the classpath)."
  "components/ontology-service/test/ai/obney/orc/ontology/fixtures/description_search_parity/expected.edn")

(defn read-expected []
  (edn/read-string (slurp (io/resource "ai/obney/orc/ontology/fixtures/description_search_parity/expected.edn") :encoding "UTF-8")))

(defn fresh-ctx
  "A fresh in-memory tenant; `extra` is merged in (an index store and definitions)."
  [extra]
  (let [cache-dir (str "/tmp/description-search-parity-" (random-uuid))]
    (rmp/l1-clear!)
    (merge {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
            :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
            :tenant-id (id 1)
            :command-registry (cp/global-command-registry)
            :query-registry (qp/global-query-registry)
            ::cache-dir cache-dir}
           extra)))

(defn stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (let [dir (java.io.File. ^String (::cache-dir ctx))]
    (doseq [f (reverse (file-seq dir))] (.delete ^java.io.File f))))

(defn- command! [ctx counter name params]
  (let [result (cp/process-command
                (assoc ctx :command (merge {:command/name name
                                            :command/id (id (+ 50000 (swap! counter inc)))
                                            :command/timestamp (time/now)}
                                           params)))]
    (when (:cognitect.anomalies/category result)
      (throw (ex-info (str "parity world command rejected: " name) {:result result})))
    result))

(defn- observe! [ctx counter tree-class-id]
  (let [n (swap! counter inc)
        sheet (id (+ 60000 n)) tick (id (+ 70000 n))]
    (command! ctx counter :ontology/assign-task-class
              {:source-sheet-id sheet :source-tick-id tick :source-node-id (id (+ 80000 n))
               :assigned-tree-id tree-class-id :confidence 0.95
               :top-candidates [] :reasoning "parity observation" :was-fresh-mint? false})
    (command! ctx counter :evaluation/record-judge-score
              {:sheet-id sheet :node-id (id (+ 90000 n)) :tick-id tick
               :judge-name "coding-outcome" :judge-config {} :score 0.8
               :feedback (str "The turn applied the edit to src/util.clj and the verification command "
                              "exited 0, so the assessment is grounded in the observed diff and output.")
               :dimensions []})
    [sheet tick]))

(defn- delta [op kind content episodes & {:as extra}]
  (merge {:operation op :kind kind :content content :episodes (vec episodes)
          :from-legacy-corpus false :evidence-basis :judged-occurrences}
         extra))

(defn- record-deltas! [ctx counter target deltas]
  (command! ctx counter :ontology/record-claim-deltas
            {:granularity :tree-class :target-identifier target :deltas (vec deltas)
             :evidence-event-count 0
             :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)}))

(defn- claim-id-of [ctx target content]
  (:claim-id (first (filter #(= content (:content %)) (ontology/get-claims ctx :tree-class target)))))

(defn- body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses []
          :representative-uses ["a use"] :avoid-when ["the task is unrelated"]
          :summary summary :version 1 :consolidated-from-event-count 0}
         extra))

(def ^:private recipe-summary
  (str/join " "
            (concat
             (for [i (range 1 25)]
               (str "Step " i ": read the recipe card, weigh the flour and the butter, and note the oven "
                    "temperature before mixing the dough in the large bowl."))
             ["Finally, the tree converts every batch quantity between metric and imperial units and scales the yield for a larger party."])))

(def ^:private pipeline-summary
  (str/join " "
            (for [i (range 1 18)]
               (str "Stage " i " of the extraction pipeline chunks the long contract, asks the model for the "
                    "parties, dates and obligations in each chunk, and merges the answers into one table."))))

(def tree-class-claims (id 10))
(def tree-class-recipe (id 11))
(def tree-class-short (id 12))
(def fingerprint "sha-parity-fingerprint-1")
(def behavior-seed "sha-parity-behavior-seed")
(def node-instance [(id 13) (id 14)])

(defn- tick-time [n]
  (format "2026-03-01T00:%02d:%02dZ" (quot n 60) (mod n 60)))

(defn- history-times
  "A clock that hands out the times of the given ticks in order."
  [ticks]
  (let [remaining (atom (vec ticks))]
    (fn [] (let [[t] (first (swap-vals! remaining subvec 1))] (tick-time t)))))

(defn build-world!
  "Build the world's descriptions with a fixed clock and fixed identifiers, so two runs build
   the same descriptions with the same recorded times: a history of whole bodies, recorded
   as an earlier ORC recorded them and replayed by the cutover before any learning decision,
   then the claims and the mint written through ORC's real commands. The whole bodies carry
   the clock ticks that follow the claims' ticks, the mint the tick between them, and the
   cutover takes none."
  [ctx]
  (let [counter (atom 0)
        clock (atom 0)]
    (with-redefs [logic/now-str (fn [] (tick-time (swap! clock inc)))]
      (with-redefs [logic/now-str (history-times [7 8 9 10 12 13 14 15])]
        (legacy-history/append-whole-bodies!
         ctx
         [[:tree-class tree-class-recipe
           (body recipe-summary
                 :strengths [{:trait "scales recipes by weight" :good-when "the recipe lists weights" :confidence 0.9 :evidence-count 4}
                             {:trait "keeps the oven temperature" :confidence 0.6 :evidence-count 2}]
                 :avoid-when ["the task has no recipe" "the quantities are already scaled"])]
          [:tree-class tree-class-short
           (body "Answers a short factual question with one lookup and no tools.")]
          [:tree-fingerprint fingerprint
           (body pipeline-summary :parent-tree-id tree-class-recipe
                 :strengths [{:trait "merges chunk answers" :confidence 0.7 :evidence-count 3}])]
          [:tree-fingerprint behavior-seed
           (body "Retries a failed tool call once with a shorter prompt, then reports the failure."
                 :scope :behavioral-subtree)]
          [:node-type :llm (body "An llm node calls the model once with the prompt it is given.")]
          [:node-type :llm (body "An llm node calls the model once with its prompt and parses the answer." :version 2)]
          [:node-type :orc/code (body "A code node runs Clojure in a sandbox and returns its value.")]
          [:node-instance node-instance (body "This llm node instance extracts the contract parties.")]]))
      (with-redefs [logic/now-str (constantly (tick-time 0))]
        (ontology/cut-over! ctx))
      (let [[e1 e2 e3 e4] (mapv (fn [_] (observe! ctx counter tree-class-claims)) (range 4))]
        (record-deltas! ctx counter tree-class-claims
                        [(delta :add :strength "verifies the edit with a real command before claiming success" [e1])
                         (delta :add :capability "edits clojure source files in place" [e2])
                         (delta :add :weakness "claims success on an empty diff" [e3])])
        (record-deltas! ctx counter tree-class-claims
                        [(delta :support :strength "verifies the edit with a real command before claiming success" [e4]
                                :target-claim (claim-id-of ctx tree-class-claims "verifies the edit with a real command before claiming success"))]))
      (reset! clock 10)
      (command! ctx counter :ontology/mint-behavioral-subtree
                {:name "parity-minted-behavior"
                 :parent-behavior "5b2d1c4e-0f1a-3b6c-9d7e-31a000000001"
                 :body (body "Splits a long document into chunks and extracts the dates from each chunk."
                             :scope :behavioral-subtree)
                 :provenance :agent-minted}))
    ctx))

(def queries
  {:verify "verify the edit with a real command before claiming success"
   :recipe "convert the batch quantities between metric and imperial units"
   :contract "extract the parties and dates from a long contract"
   :llm "an llm node that calls the model"
   :long (str/join " " (repeat 70 "chunk the long contract and merge the extracted dates"))})

(defn- stub-reranker
  "A deterministic stand-in for the LLM reranker: each candidate's fitness follows from its
   document id, in the candidates' order."
  [_ctx {:keys [candidates]}]
  (mapv (fn [{:keys [document-id]}]
          {:document-id document-id
           :fitness-score (/ (double (mod (Math/abs (long (.hashCode ^String document-id))) 1000)) 1000.0)
           :reasoning (str "stub reasoning for " document-id)})
        candidates))

(defn- option-sets []
  {:all {:k 10}
   :shapes {:k 4 :granularity #{:tree-fingerprint :tree-class}}
   :behaviors {:k 2 :granularity :behavioral-subtree}
   :node-types {:k 2 :granularity :node-type}
   :reranked {:k 3 :granularity #{:tree-fingerprint :tree-class} :rerank-with-intent "choose the tree class that fits the task"}
   :reranked-excluding {:k 3 :granularity #{:tree-fingerprint :tree-class}
                        :rerank-with-intent "choose the tree class that fits the task"
                        :exclude-classes ["learning:TreeFingerprint"]}})

(defn run-matrix
  "Every query under every option set through `ontology/search-descriptions`, keyed
   [query-key option-key]."
  [ctx]
  (with-redefs [logic/reranker-rerank! stub-reranker]
    (into (sorted-map)
          (for [[query-key q] queries
                [option-key opts] (option-sets)]
            [[query-key option-key] (ontology/search-descriptions ctx (assoc opts :query q))]))))

(defn same?
  "Equal, with numbers compared to one part in a million: the scores come from a native
   runtime, which may round differently on another processor."
  [a b]
  (cond
    (and (number? a) (number? b)) (<= (Math/abs (- (double a) (double b))) (* 1e-6 (max 1.0 (Math/abs (double a)))))
    (and (map? a) (map? b)) (and (= (set (keys a)) (set (keys b))) (every? #(same? (get a %) (get b %)) (keys a)))
    (and (sequential? a) (sequential? b)) (and (= (count a) (count b)) (every? true? (map same? a b)))
    :else (= a b)))
