(ns ai.obney.orc.ontology.reranker-test
  "Tests for C-2b-2: LLM reranker over ColBERT recall.

   The reranker is a single-:llm-node ORC workflow that takes
   (query, intent, candidates) and returns reordered top-N with
   per-candidate :reasoning + :fitness-score. Activated by
   `:rerank-with-intent` on `ontology/search-descriptions`."
  (:require [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.todo-processors :as processors]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.ontology.test-helpers :as th]
            [ai.obney.orc.ontology.core.commands :as commands]
            [clojure.test :refer [deftest testing is]]
            [malli.core :as m]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas :as ontology-schemas]
            [ai.obney.orc.llm.interface]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.schemas]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]))

;; =============================================================================
;; Test context helpers
;; =============================================================================

(defn- create-context []
  (let [ps (pubsub/start {:type :core-async :topic-fn :event/type})
        event-store (es/start {:conn {:type :in-memory} :event-pubsub ps :logger nil})
        cache-dir (str "/tmp/c2b2-test-" (random-uuid))
        cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
        tenant-id (random-uuid)
        base-ctx {:event-store event-store
                  :cache cache
                  :tenant-id tenant-id
                  :event-pubsub ps
                  :llm-provider :openrouter
                  :command-registry (cp/global-command-registry)
                  :query-registry (qp/global-query-registry)
                  ::cache-dir cache-dir}
        processors (reduce-kv
                     (fn [acc proc-name {:keys [handler-fn topics]}]
                       (assoc acc proc-name
                              (tp/start {:event-pubsub ps :topics topics
                                         :handler-fn handler-fn :context base-ctx})))
                     {} @tp/processor-registry*)]
    (assoc base-ctx :processors processors)))

(defn- stop-context [ctx]
  (doseq [[_ p] (:processors ctx)] (tp/stop p))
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


(deftest reranked-result-schema-validates
  (testing "A well-formed {:document-id :reasoning :fitness-score} entry passes the schema"
    (let [entry {:document-id "node-type::llm"
                 :reasoning "Matches the caller's intent: needs structured-output LLM calls with retries inside map-each."
                 :fitness-score 0.92}]
      (is (m/validate ontology-schemas/reranked-result entry)
          (str "Entry should validate. Explanation: "
               (pr-str (m/explain ontology-schemas/reranked-result entry))))))

  (testing "A vector of well-formed entries passes the reranked-results schema"
    (let [v [{:document-id "a" :reasoning "primary fit"  :fitness-score 0.9}
             {:document-id "b" :reasoning "secondary"    :fitness-score 0.5}
             {:document-id "c" :reasoning "weak match"   :fitness-score 0.1}]]
      (is (m/validate ontology-schemas/reranked-results v))))

  (testing ":fitness-score outside [0.0, 1.0] is rejected"
    (let [bad-low  {:document-id "a" :reasoning "x" :fitness-score -0.1}
          bad-high {:document-id "a" :reasoning "x" :fitness-score 1.5}]
      (is (not (m/validate ontology-schemas/reranked-result bad-low))
          "Below 0.0 must be rejected")
      (is (not (m/validate ontology-schemas/reranked-result bad-high))
          "Above 1.0 must be rejected")))

  (testing "Missing :reasoning is rejected (downstream consumers depend on it)"
    (let [bad {:document-id "a" :fitness-score 0.5}]
      (is (not (m/validate ontology-schemas/reranked-result bad))))))


(defn- with-faked-rerank-llm
  "Run body with llm/predict stubbed to return a deterministic
   reranked-results vector. The workflow's :writes include :ranked
   (a vector of typed entries) — the fake produces that shape; the
   production rerank! fn joins + canonicalizes it back to Clojure."
  [reranked-results f]
  (let [payload-of (fn [inputs]
                     (mapv (fn [r]
                             {:position (:position (first (filter #(= (:document-id r) (:document-id %))
                                                                  (:candidates inputs))))
                              :reasoning (:reasoning r)
                              :fitness_score (:fitness-score r)
                              :domain_reasoning "" :domain_coverage :unknown})
                           reranked-results))]
    (with-redefs [ai.obney.orc.llm.interface/predict
                  (fn [_provider _module _inputs _options]
                    {:outputs {:domain_description "A fake domain description."
                               :domain_label "fake-domain"
                               :ranked (payload-of _inputs)}
                     :usage {:total-tokens 100}
                     :model "fake-model"})]
      (f))))

(deftest rerank-returns-reordered-candidates-from-llm
  (testing "Given 3 candidates in input order, the reranker passes through the LLM's preferred ordering"
    (with-test-ctx [ctx]
      (let [candidates [{:content "Document A about chunked extraction"
                         :score 0.8
                         :document-id "a"
                         :document-metadata {:granularity :tree-fingerprint :target-id "a"}}
                        {:content "Document B about parallel processing"
                         :score 0.7
                         :document-id "b"
                         :document-metadata {:granularity :tree-fingerprint :target-id "b"}}
                        {:content "Document C about sequence pipelines"
                         :score 0.6
                         :document-id "c"
                         :document-metadata {:granularity :tree-fingerprint :target-id "c"}}]
            fake-reranked [{:document-id "c" :reasoning "best fit for sequential" :fitness-score 0.95}
                           {:document-id "b" :reasoning "secondary fit"           :fitness-score 0.6}
                           {:document-id "a" :reasoning "weakest fit"             :fitness-score 0.3}]]
        (with-faked-rerank-llm fake-reranked
          (fn []
            (let [result (logic/reranker-rerank! ctx
                           {:query "find me a sequential pipeline pattern"
                            :intent "I want to chain LLM calls where each consumes the previous output"
                            :candidates candidates})]
              (is (vector? result))
              (is (= ["c" "b" "a"]
                     (mapv :document-id result))
                  "Result is ordered per the fake LLM's response (reverse of input)"))))))))


(deftest rerank-result-carries-reasoning-and-fitness-score
  (testing "Every entry in the reranked result has a non-empty :reasoning and a numeric :fitness-score in [0.0, 1.0]"
    (with-test-ctx [ctx]
      (let [candidates [{:content "A" :score 0.8 :document-id "a"
                         :document-metadata {:granularity :node-type :target-id "a"}}
                        {:content "B" :score 0.7 :document-id "b"
                         :document-metadata {:granularity :node-type :target-id "b"}}]
            fake [{:document-id "a"
                   :reasoning "The :llm node fits the caller's intent because it supports per-chunk structured output with :output-schemas."
                   :fitness-score 0.88}
                  {:document-id "b"
                   :reasoning "The :code node is a weaker fit — the intent requires LLM judgment, not a deterministic transform."
                   :fitness-score 0.25}]]
        (with-faked-rerank-llm fake
          (fn []
            (let [result (logic/reranker-rerank! ctx
                           {:query "best node for per-chunk extraction"
                            :intent "I want per-chunk LLM extraction with bounded concurrency"
                            :candidates candidates})]
              (is (every? (fn [r]
                            (and (string? (:reasoning r))
                                 (pos? (count (:reasoning r)))))
                          result)
                  "Every entry has a non-empty :reasoning string")
              (is (every? (fn [r]
                            (let [s (:fitness-score r)]
                              (and (number? s) (<= 0.0 s 1.0))))
                          result)
                  "Every entry has a numeric :fitness-score in [0.0, 1.0]")
              (is (m/validate ontology-schemas/reranked-results result)
                  "Full result vector validates against the schema"))))))))


(deftest search-without-rerank-intent-skips-reranker
  (testing "When :rerank-with-intent is NOT provided, search-descriptions returns pure ColBERT and never invokes the reranker workflow"
    (with-test-ctx [ctx]
      (let [rerank-called? (atom false)
            colbert-results [{:content "doc A" :score 0.9 :rank 1
                              :document-id "a"
                              :document_metadata {:granularity "node-type"
                                                  :target-id "validate"
                                                  :confidence 0.8
                                                  :last-update "2026-05-27"}}]]
        (with-redefs [queries/recall-descriptions (fn [_ctx _opts] (mapv logic/normalize-search-result colbert-results))
                      logic/reranker-rerank! (fn [_ctx _opts]
                                          (reset! rerank-called? true)
                                          [])]
          (let [results (ontology/search-descriptions ctx
                          {:query "validation loop"
                           :k 5})]
            (is (false? @rerank-called?)
                "reranker/rerank! must NOT be invoked when :rerank-with-intent is absent")
            (is (= 1 (count results))
                "Pure ColBERT results returned through")
            (is (= "a" (-> results first :document-id))
                "Document id passes through")))))))


(deftest search-with-rerank-intent-invokes-reranker
  (testing "When :rerank-with-intent is provided, search-descriptions calls reranker/rerank! with (query, intent, candidates) and the reranker's ordering is reflected in the final result"
    (with-test-ctx [ctx]
      (let [captured-args (atom nil)
            colbert-results [{:content "node-type llm content"
                              :score 0.9 :rank 1
                              :document-id "a"
                              :document_metadata {:granularity "node-type" :target-id "llm"
                                                  :confidence 0.8 :last-update "2026"}}
                             {:content "node-type code content"
                              :score 0.7 :rank 2
                              :document-id "b"
                              :document_metadata {:granularity "node-type" :target-id "code"
                                                  :confidence 0.6 :last-update "2026"}}
                             {:content "node-type map-each content"
                              :score 0.5 :rank 3
                              :document-id "c"
                              :document_metadata {:granularity "node-type" :target-id "map-each"
                                                  :confidence 0.4 :last-update "2026"}}]
            fake-rerank [{:document-id "c" :reasoning "best fit"   :fitness-score 0.95}
                         {:document-id "a" :reasoning "good fit"   :fitness-score 0.6}
                         {:document-id "b" :reasoning "weak fit"   :fitness-score 0.3}]]
        (with-redefs [queries/recall-descriptions (fn [_ctx _opts] (mapv logic/normalize-search-result colbert-results))
                      logic/reranker-rerank! (fn [_ctx opts]
                                          (reset! captured-args opts)
                                          fake-rerank)]
          (let [results (ontology/search-descriptions ctx
                          {:query "best node for iteration"
                           :rerank-with-intent "I want bounded-concurrency per-chunk processing"
                           :k 3})]
            (is (some? @captured-args)
                "reranker/rerank! was invoked")
            (is (= "best node for iteration" (:query @captured-args))
                ":query forwarded")
            (is (= "I want bounded-concurrency per-chunk processing"
                   (:intent @captured-args))
                ":intent forwarded")
            (is (sequential? (:candidates @captured-args))
                ":candidates forwarded as a sequential collection")
            (is (= ["c" "a" "b"] (mapv :document-id results))
                "Final result is in the reranker's order, not the ColBERT order")
            (is (every? #(string? (:reasoning %)) results)
                "Final results carry :reasoning from the reranker")
            (is (every? #(number? (:fitness-score %)) results)
                "Final results carry :fitness-score from the reranker")))))))


(deftest search-with-rerank-overfetches-2x
  (testing "When the caller asks for :k 10 with :rerank-with-intent, search-descriptions asks ColBERT for 20 candidates (2x over-fetch) so the reranker has signal"
    (with-test-ctx [ctx]
      (let [captured-colbert-k (atom nil)]
        (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (do (reset! captured-colbert-k (:k opts)) (mapv (fn [i]
                                                {:content (str "doc " i)
                                                 :score (- 1.0 (* 0.01 i))
                                                 :rank (inc i)
                                                 :document-id (str "d" i)
                                                 :document_metadata {:granularity "node-type"
                                                                     :target-id (str "t" i)
                                                                     :confidence 0.5
                                                                     :last-update "2026"}})
                                              (range 20)))))
                      logic/reranker-rerank! (fn [_ctx opts]
                                          (mapv (fn [c]
                                                  {:document-id (:document-id c)
                                                   :reasoning "ok"
                                                   :fitness-score 0.5})
                                                (:candidates opts)))]
          (ontology/search-descriptions ctx
            {:query "anything"
             :rerank-with-intent "any intent"
             :k 10})
          (is (= 20 @captured-colbert-k)
              "ColBERT was asked for 20 (2x over-fetch) when :k 10 with rerank"))))))


(deftest search-with-rerank-and-a-filter-gives-the-reranker-a-full-allowed-set
  (with-test-ctx [ctx]
    (let [seen (atom nil)
          asked-k (atom nil)
          docs (vec (concat
                     (for [i (range 6)]
                       {:content (str "behavior " i) :score (- 1.0 (* 0.01 i)) :rank (inc i)
                        :document-id (str "b" i)
                        :document_metadata {:granularity "behavioral-subtree" :target-id (str "b" i)
                                            :confidence 0.5 :last-update "2026"}})
                     (for [i (range 14)]
                       {:content (str "tree " i) :score (- 0.9 (* 0.01 i)) :rank (+ 7 i)
                        :document-id (str "t" i)
                        :document_metadata {:granularity (if (even? i) "tree-class" "tree-fingerprint")
                                            :target-id (str "t" i) :confidence 0.5 :last-update "2026"}})))]
      (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (do (reset! asked-k (:k opts)) (th/narrow docs opts))))
                    logic/reranker-rerank! (fn [_ctx opts]
                                       (reset! seen (mapv :document-id (:candidates opts)))
                                       (mapv (fn [c] {:document-id (:document-id c) :reasoning "ok" :fitness-score 0.5})
                                             (:candidates opts)))]
        (ontology/search-descriptions ctx {:query "q" :rerank-with-intent "i" :k 5
                                           :granularity #{:tree-class :tree-fingerprint}})
        (is (= 20 @asked-k) "a rerank across both tree axes asks for the reranker's set of ten classes, twice over: a class is indexed on both axes, and the two rows fold into one candidate")
        (is (= ["t0" "t1" "t2" "t3" "t4" "t5" "t6" "t7" "t8" "t9"] @seen)
            "the reranker sees its full set of ten ALLOWED candidates, in ColBERT order")))))

(deftest search-with-rerank-shows-the-reranker-distinct-tree-classes
  (with-test-ctx [ctx]
    (let [seen (atom nil)
          row (fn [i gran] {:content (str "class " i) :score (- 1.0 (* 0.01 i)) :rank (inc i)
                            :document-id (str gran ":" i)
                            :document_metadata {:granularity gran :target-id (str "c" i)
                                                :confidence 0.5 :last-update "2026"}})
          docs (vec (mapcat (fn [i] (if (even? i)
                                      [(row i "tree-fingerprint") (row i "tree-class")]
                                      [(row i "tree-class") (row i "tree-fingerprint")]))
                            (range 12)))]
      (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (vec (take (:k opts) docs))))
                    logic/reranker-rerank! (fn [_ctx opts]
                                       (reset! seen (:candidates opts))
                                       (->> (:candidates opts)
                                            (mapv (fn [c] {:document-id (:document-id c) :reasoning "ok"
                                                           :fitness-score (if (= "c9" (get-in c [:document-metadata :target-id])) 0.95 0.4)}))
                                            (sort-by :fitness-score >) vec))]
        (let [out (ontology/search-descriptions ctx {:query "q" :rerank-with-intent "i" :k 5
                                                     :granularity #{:tree-class :tree-fingerprint}})]
          (is (= (mapv #(str "c" %) (range 10)) (mapv #(get-in % [:document-metadata :target-id]) @seen))
              "ten DISTINCT classes reach the reranker, in ColBERT order")
          (is (every? #(= :tree-class (get-in % [:document-metadata :granularity])) @seen)
              "the representative row is the instruction-aware tree-class row")
          (is (= [["c9" :tree-class 0.95] ["c9" :tree-fingerprint 0.95]]
                 (mapv (juxt #(get-in % [:document-metadata :target-id]) #(keyword (name (get-in % [:document-metadata :granularity]))) :fitness-score)
                       (take 2 out)))
              "the winner's judgement is applied to both of its axis rows")
          (is (= 5 (count out)) "the caller's k still bounds the output"))))))


(deftest search-with-rerank-excludes-candidates-by-class-before-the-take
  (testing ":exclude-classes removes candidates in the search, BEFORE
            tree-class-representatives and the take, so the reranker still gets
            its full allowed count from the survivors, with no over-fetch"
    (with-test-ctx [ctx]
      (let [seen (atom nil)
            asked (atom nil)
            docs (vec (for [i (range 20)]
                        {:content (str "tree " i) :score (- 1.0 (* 0.01 i)) :rank (inc i)
                         :document-id (str "t" i)
                         :document_metadata {:granularity "tree-class" :target-id (str "t" i)
                                             :confidence 0.5 :last-update "2026"}}))
            odd-target? (fn [d] (odd? (Long/parseLong (subs (:document-id d) 1))))
            family-class "learning:DomainFamily"]
        (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (do (reset! asked opts) (th/narrow docs opts (fn [d] (when (odd-target? d) family-class))))))
                      logic/reranker-rerank! (fn [_ctx opts]
                                         (reset! seen (mapv :document-id (:candidates opts)))
                                         (mapv (fn [c] {:document-id (:document-id c) :reasoning "ok" :fitness-score 0.5})
                                               (:candidates opts)))]
          (ontology/search-descriptions ctx {:query "q" :rerank-with-intent "i" :k 5
                                             :granularity :tree-class
                                             :exclude-classes [family-class]})
          (is (= 10 (:k @asked))
              "a rerank asks for the reranker's set of ten; the exclusion is made in the search, so nothing is over-fetched")
          (is (= [family-class] (:exclude-classes @asked))
              "the request names the excluded class")
          (is (every? #(even? (Long/parseLong (subs % 1))) @seen)
              "every excluded candidate is gone before the reranker ever sees it")
          (is (= 10 (count @seen))
              "the reranker still gets its usual full count (10), the exclusion being made before the take")))))

  (testing "with no :exclude-classes at all, nothing is excluded"
    (with-test-ctx [ctx]
      (let [asked (atom nil)
            docs (vec (for [i (range 20)]
                        {:content (str "tree " i) :score (- 1.0 (* 0.01 i)) :rank (inc i)
                         :document-id (str "t" i)
                         :document_metadata {:granularity "tree-class" :target-id (str "t" i)
                                             :confidence 0.5 :last-update "2026"}}))]
        (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (do (reset! asked opts) (th/narrow docs opts))))
                      logic/reranker-rerank! (fn [_ctx opts]
                                         (mapv (fn [c] {:document-id (:document-id c) :reasoning "ok" :fitness-score 0.5})
                                               (:candidates opts)))]
          (ontology/search-descriptions ctx {:query "q" :rerank-with-intent "i" :k 5
                                             :granularity :tree-class})
          (is (= 10 (:k @asked))
              "no :exclude-classes -> the reranker's set of ten, with no over-fetch"))))))

(deftest search-with-rerank-exclusion-is-one-request-not-a-per-candidate-check
  (testing "the exclusion is part of the one recall request, even though a tree class
            appears on both tree axes: nothing is asked of any candidate"
    (with-test-ctx [ctx]
      (let [requests (atom [])
            row (fn [i gran] {:content (str "class " i) :score (- 1.0 (* 0.01 i)) :rank (inc i)
                              :document-id (str gran ":" i)
                              :document_metadata {:granularity gran :target-id (str "c" i)
                                                  :confidence 0.5 :last-update "2026"}})
            docs (vec (mapcat (fn [i] [(row i "tree-class") (row i "tree-fingerprint")]) (range 5)))]
        (with-redefs [queries/recall-descriptions (fn [_ctx opts] (swap! requests conj opts) (mapv logic/normalize-search-result (th/narrow docs opts)))
                      logic/reranker-rerank! (fn [_ctx opts]
                                         (mapv (fn [c] {:document-id (:document-id c) :reasoning "ok" :fitness-score 0.5})
                                               (:candidates opts)))]
          (ontology/search-descriptions ctx {:query "q" :rerank-with-intent "i" :k 5
                                             :granularity #{:tree-class :tree-fingerprint}
                                             :exclude-classes ["learning:DomainFamily"]})
          (is (= 1 (count @requests))
              "one recall request, whatever the number of candidates and axis rows")
          (is (= #{"learning:BehavioralSubtree" "learning:DomainFamily"} (set (:exclude-classes (first @requests))))
              "the request excludes the named class, and the behaviours a fingerprint search never returns"))))))


(deftest search-with-rerank-hard-caps-at-50
  (testing "When the caller asks for :k 100 with rerank, ColBERT is asked for at most 50 (the hard cap), not 200"
    (with-test-ctx [ctx]
      (let [captured-colbert-k (atom nil)]
        (with-redefs [queries/recall-descriptions (fn [_ctx opts] (mapv logic/normalize-search-result (do (reset! captured-colbert-k (:k opts)) (mapv (fn [i]
                                                {:content (str "doc " i)
                                                 :score (- 1.0 (* 0.01 i))
                                                 :rank (inc i)
                                                 :document-id (str "d" i)
                                                 :document_metadata {:granularity "node-type"
                                                                     :target-id (str "t" i)
                                                                     :confidence 0.5
                                                                     :last-update "2026"}})
                                              (range 50)))))
                      logic/reranker-rerank! (fn [_ctx opts]
                                          (mapv (fn [c]
                                                  {:document-id (:document-id c)
                                                   :reasoning "ok"
                                                   :fitness-score 0.5})
                                                (:candidates opts)))]
          (ontology/search-descriptions ctx
            {:query "anything"
             :rerank-with-intent "any intent"
             :k 100})
          (is (= 50 @captured-colbert-k)
              "ColBERT was asked for at most 50 even though caller asked for :k 100"))))))


(deftest reranker-instruction-forbids-status-shaped-reasoning
  (testing "The reranker instruction contains explicit principle-shape discipline so the LLM is told to produce concrete, actionable reasoning"
    (let [instr (str @#'logic/reranker-instruction)]
      (is (re-find #"(?i)principle-shaped|concrete|actionable" instr)
          "Instruction explicitly tells the model to be principle-shaped / concrete / actionable")
      (is (re-find #"(?i)status-shaped|forbidden|do not produce" instr)
          "Instruction explicitly forbids status-shaped reasoning")
      (is (re-find #"(?i)looks ok|seems fine|unclear|further evaluation" instr)
          "Instruction enumerates forbidden status-shape examples"))))


(deftest reranker-default-model-is-the-evidence-tested-model
  (testing "The default is the model MEASURED to produce valid rankings on this path (ADR 0020 amendment, grill GR-2 Q2)"
    (is (= "google/gemini-3-flash-preview" logic/default-model))))

(deftest reranker-workflow-pins-model-on-rerank-node
  (testing "reranker-workflow builds the 'rerank' node with :model set to whatever is passed — pure data, no ambient/router fallback"
    (is (= logic/default-model
           (:model (:root-node (logic/reranker-workflow logic/default-model)))))
    (is (= "some-other-model"
           (:model (:root-node (logic/reranker-workflow "some-other-model")))))))

(defn- with-captured-rerank-request
  "Like with-faked-rerank-llm, but also captures the llm request
   :options passed to ai.obney.orc.llm.interface/predict (4th arg) into `captured-atom`
   so callers can assert on the RESOLVED :model that actually rides the
   request — not just the workflow-def's static shape."
  [reranked-results captured-atom f]
  (let [payload-of (fn [inputs]
                     (mapv (fn [r]
                             {:position (:position (first (filter #(= (:document-id r) (:document-id %))
                                                                  (:candidates inputs))))
                              :reasoning (:reasoning r)
                              :fitness_score (:fitness-score r)
                              :domain_reasoning "" :domain_coverage :unknown})
                           reranked-results))]
    (with-redefs [ai.obney.orc.llm.interface/predict
                  (fn [_provider _module _inputs options]
                    (reset! captured-atom options)
                    {:outputs {:domain_description "A fake domain description."
                               :domain_label "fake-domain"
                               :ranked (payload-of _inputs)}
                     :usage {:total-tokens 100}
                     :model (:model options)})]
      (f))))

(deftest rerank-resolves-default-model-when-none-given
  (testing "rerank! called with NO :model resolves the RR-2 default onto the llm request options (not the app's ambient litellm-router default)"
    (with-test-ctx [ctx]
      (let [candidates [{:content "A" :score 0.8 :document-id "a"
                         :document-metadata {:granularity :node-type :target-id "a"}}]
            fake [{:document-id "a" :reasoning "fits" :fitness-score 0.9}]
            captured (atom nil)]
        (with-captured-rerank-request fake captured
          (fn []
            (logic/reranker-rerank! ctx
              {:query "q" :intent "i" :candidates candidates})
            (is (= logic/default-model (:model @captured))
                "Resolved request carries the RR-2 default model")))))))

(deftest rerank-uses-explicit-model-override
  (testing "rerank! called WITH an explicit :model uses that value instead of the default"
    (with-test-ctx [ctx]
      (let [candidates [{:content "A" :score 0.8 :document-id "a"
                         :document-metadata {:granularity :node-type :target-id "a"}}]
            fake [{:document-id "a" :reasoning "fits" :fitness-score 0.9}]
            captured (atom nil)
            override "anthropic/claude-sonnet-4"]
        (with-captured-rerank-request fake captured
          (fn []
            (logic/reranker-rerank! ctx
              {:query "q" :intent "i" :candidates candidates :model override})
            (is (= override (:model @captured))
                "Resolved request carries the caller's explicit override, not the default")))))))


(deftest search-fail-soft-on-rerank-error
  (testing "If the reranker workflow throws, search-descriptions returns the pure-ColBERT top-K stamped as fallback (post-R01 contract)"
    (with-test-ctx [ctx]
      (let [colbert-results [{:content "A" :score 0.9 :rank 1 :document-id "a"
                              :document_metadata {:granularity "node-type" :target-id "a"
                                                  :confidence 0.8 :last-update "2026"}}
                             {:content "B" :score 0.7 :rank 2 :document-id "b"
                              :document_metadata {:granularity "node-type" :target-id "b"
                                                  :confidence 0.5 :last-update "2026"}}]]
        (with-redefs [queries/recall-descriptions (fn [_ctx _opts] (mapv logic/normalize-search-result colbert-results))
                      logic/reranker-rerank! (fn [_ctx _opts]
                                          (throw (ex-info "Simulated LLM failure" {})))]
          (let [results (ontology/search-descriptions ctx
                          {:query "anything"
                           :rerank-with-intent "any intent"
                           :k 2})]
            (is (= 2 (count results))
                "Pure-ColBERT top-K is returned despite rerank failure")
            (is (= ["a" "b"] (mapv :document-id results))
                "Results are in pure-ColBERT order, not reranked")
            (is (every? #(nil? (:reasoning %)) results)
                ":reasoning is explicitly nil on fallback (R01)")
            (is (every? #(nil? (:fitness-score %)) results)
                ":fitness-score is explicitly nil on fallback (R01)")
            (is (every? #(= :colbert-fallback (:rerank-source %)) results)
                ":rerank-source is :colbert-fallback (R01)")))))))

(deftest search-fail-soft-on-rerank-empty-result
  (testing "If the reranker returns nil/empty, search-descriptions still returns the pure-ColBERT top-K (graceful degradation)"
    (with-test-ctx [ctx]
      (let [colbert-results [{:content "A" :score 0.9 :rank 1 :document-id "a"
                              :document_metadata {:granularity "node-type" :target-id "a"
                                                  :confidence 0.8 :last-update "2026"}}]]
        (with-redefs [queries/recall-descriptions (fn [_ctx _opts] (mapv logic/normalize-search-result colbert-results))
                      logic/reranker-rerank! (fn [_ctx _opts] nil)]
          (let [results (ontology/search-descriptions ctx
                          {:query "x"
                           :rerank-with-intent "x"
                           :k 1})]
            (is (= 1 (count results)) "ColBERT top-K returned")
            (is (= "a" (-> results first :document-id)))))))))
