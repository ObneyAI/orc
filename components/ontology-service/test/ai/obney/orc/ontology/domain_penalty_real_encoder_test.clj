(ns ai.obney.orc.ontology.domain-penalty-real-encoder-test
  "The domain penalty, run on the real ColBERT encoder through the library companion, separates
   a force-fit candidate from clean ones; the shipped query rows fit the measured production
   query; the penalty rerank keeps the top k; and every normalization that falls back to the
   configured ceiling logs the value it took. These guard what the retired colbert-service
   tests pinned on the same encoder. Derived from DescriptionsAreSearchedInTheLearningOntology
   (the same reranking and penalties after recall)."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.late-interaction :as li]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [com.brunobonacci.mulog.core :as mulog-core]))

(def ^:private encoder (delay (colbert/encoder {})))

(use-fixtures :once (fn [f] (try (f) (finally (when (realized? encoder) (.close ^java.lang.AutoCloseable @encoder))))))

(defn- penalty-model
  "The domain-penalty model at the shipped settings, or at `rows` query rows."
  ([] (colbert/model @encoder logic/domain-penalty-model-settings))
  ([rows] (colbert/model @encoder (assoc logic/domain-penalty-model-settings :maximum-query-tokens rows))))

;; --- Probe sets from the colbert-service separability evidence ---

(def ^:private refactor-task
  "INSTRUCTION:\nRefactor the order service to extract a pure pricing helper from the request handler, preserving existing behavior and keeping all current tests green.\n\nREADS: :user-message :active-plan :workspace-root\nWRITES: :assistant-response\nMCP-TOOLS: shell/exec fs/read fs/list\nBROWSER-TOOLS: (none)")

(def ^:private websearch-task
  "INSTRUCTION:\nSearch the web for the latest documentation on the payment API and summarize what you find.\n\nREADS: :user-message\nWRITES: :assistant-response\nMCP-TOOLS: web/search\nBROWSER-TOOLS: (none)")

(def ^:private rename-avoid
  ["the task changes behavior or adds functionality — that is code-building, not a behavior-preserving rename/move"
   "the change is a data reshape rather than an identity refactor of code symbols — that is the Transformation behavior"
   "the task is to extract a helper, pull out a function, or otherwise refactor/restructure code — that is code-building/refactor, NOT a pure identity rename or move of an existing symbol"
   "the symbol is referenced beyond the file that defines it"
   "the task is strictly a rename/move with behavior preserved"])
(def ^:private rename-good
  ["Rename-move-symbol is a behavior-preserving, EXHAUSTIVE cross-file identity refactor — rename a function everywhere, move a symbol to another namespace — changing NOTHING else."
   "the symbol is referenced from multiple files including tests"
   "a build or test command exists to confirm exhaustiveness and behavior preservation"])

(def ^:private websearch-avoid
  ["the web search requires special elevated permissions or authenticated access the agent does not hold"
   "the task is purely computational with no external lookup need"])
(def ^:private websearch-good
  ["Web-search gathers fresh external information by issuing search queries and reading results to ground downstream work."
   "the task needs current external information not already in context"])

(def ^:private codebuild-avoid
  ["the task is a one-line configuration tweak with no new code structure"
   "the task is strictly a behavior-preserving rename or move of an existing symbol"])
(def ^:private codebuild-good
  ["Code-building builds or restructures code from a spec — extract a pure helper from a handler, refactor structure, add new functions."
   "extract a pure helper from a request handler while keeping tests green"])

(def ^:private irrelevant-avoid
  ["the recipe requires ingredients that are out of season at the local market"
   "the storm forecast makes outdoor cooking unsafe this weekend"])
(def ^:private irrelevant-good
  ["Sourdough-baking proofs and bakes artisan loaves with a wild yeast starter."
   "the oven can hold two hundred twenty degrees for forty minutes"])

(def ^:private probe-sets
  [{:label "clearly-good" :fires? false
    :task websearch-task :avoid websearch-avoid :good websearch-good}
   {:label "clearly-avoid (force-fit)" :fires? true
    :task refactor-task :avoid rename-avoid :good rename-good}
   {:label "mixed (correct parent)" :fires? false
    :task refactor-task :avoid codebuild-avoid :good codebuild-good}
   {:label "irrelevant-guards" :fires? false
    :task refactor-task :avoid irrelevant-avoid :good irrelevant-good}])

(def ^:private reference-rows
  "The query rows the separability evidence was captured at: the checkpoint's own query length."
  32)

(defn- probe-margins
  "One penalty rerank over avoid and good guards, then the cos-avoid minus cos-good margin under
   three normalizations: linear at 1.25 times the ceiling, linear at the ceiling, and relative to
   the call's highest raw score. The ceiling is the encoding's own query rows."
  [model {:keys [label fires? task avoid good]}]
  (let [docs (vec (distinct (concat avoid good)))
        results (logic/penalty-model-rerank {:domain-penalty-model model} {:query task :documents docs})
        by-content (into {} (map (juxt :content :score)) results)
        a-raw (apply max (keep by-content avoid))
        g-raw (apply max (keep by-content good))
        call-max (apply max (vals by-content))
        ceiling (logic/results-maxsim-ceiling results)
        loose (* 1.25 ceiling)]
    {:label label
     :fires? fires?
     :ceiling ceiling
     :margins {:linear-loose (- (/ a-raw loose) (/ g-raw loose))
               :linear-ceiling (- (min 1.0 (/ a-raw ceiling)) (min 1.0 (/ g-raw ceiling)))
               :batch-relative (- (/ a-raw call-max) (/ g-raw call-max))}}))

;; --- Separability on the real encoder ---

(deftest the-penalty-separates-a-force-fit-from-clean-guards-on-the-real-encoder
  (let [rows (mapv (partial probe-margins (penalty-model reference-rows)) probe-sets)]
    (is (every? #(= (double reference-rows) (:ceiling %)) rows) "the ceiling is the encoding's query rows")
    (testing "relative normalization widens the margin beyond both fixed-ceiling variants on every set"
      (doseq [{:keys [label margins]} rows]
        (is (> (Math/abs (double (:batch-relative margins))) (Math/abs (double (:linear-ceiling margins)))) label)
        (is (> (Math/abs (double (:batch-relative margins))) (Math/abs (double (:linear-loose margins)))) label)))
    (testing "no clear case inverts: the margin has one sign under all three normalizations"
      (doseq [{:keys [label margins]} rows]
        (is (apply = (map #(Math/signum (double %)) (vals margins))) label)))
    (testing "the force-fit margin tops every must-not-fire margin"
      (let [fire (first (filter :fires? rows))]
        (is (> (get-in fire [:margins :batch-relative]) 0.01) "the force-fit margin is positive and above noise")
        (doseq [{:keys [label margins]} (remove :fires? rows)]
          (is (< (:batch-relative margins) 0.005) label))))))

(deftest the-separability-order-survives-the-shipped-query-rows
  (let [rows (mapv (partial probe-margins (penalty-model)) probe-sets)
        fire (first (filter :fires? rows))]
    (is (= 464.0 (:ceiling fire)))
    (is (pos? (get-in fire [:margins :batch-relative])) "the force-fit margin stays positive")
    (doseq [{:keys [label margins]} (remove :fires? rows)]
      (is (< (:batch-relative margins) (get-in fire [:margins :batch-relative])) label))))

;; --- The shipped query rows fit the measured production query ---

(def ^:private production-query-token-floor
  "The p50 of the measured production classifier query distribution, in word-piece tokens."
  439)

(deftest the-shipped-query-rows-fit-the-measured-production-query
  (doseq [[label settings] [["description index" logic/description-model-settings]
                            ["domain penalty" logic/domain-penalty-model-settings]]]
    (let [model (colbert/model @encoder settings)
          report (colbert/query-truncation model (str/join " " (repeat production-query-token-floor "consolidation")))]
      (is (>= (- (:query-token-count report) 3) production-query-token-floor)
          (str label ": the probe is at least the measured p50, or it proves nothing"))
      (is (>= (colbert/maximum-query-tokens model) (+ production-query-token-floor 3))
          (str label ": the shipped rows cover the p50 query and the three structural rows"))
      (is (false? (:truncated? report)) (str label ": a p50-length query is not truncated")))))

;; --- Truncation is visible on the rerank result ---

(deftest the-rerank-result-reports-whether-the-query-was-truncated
  (let [ctx {:domain-penalty-model (penalty-model reference-rows)}
        over (:query-truncation (meta (logic/penalty-model-rerank
                                       ctx {:query (str/join " " (repeat 100 "consolidation")) :documents ["a guard"]})))
        under (:query-truncation (meta (logic/penalty-model-rerank ctx {:query "refactor" :documents ["a guard"]})))]
    (is (true? (:truncated? over)) "an overlong query is marked truncated")
    (is (pos? (:discarded-token-count over)) "with the count of tokens it lost")
    (is (= reference-rows (:maximum-query-tokens over)))
    (is (false? (:truncated? under)) "a query under the limit is not marked truncated")
    (is (zero? (:discarded-token-count under)))))

;; --- The penalty rerank keeps the top k ---

(defn- ranked-model
  "A late-interaction model under which a document's score is its length."
  []
  (reify li/LateInteractionModel
    (model-id [_] "by-length")
    (encode-query [_ _] {:rows [(float-array [1.0])]})
    (encode-documents [_ texts]
      (mapv (fn [t] [{:rows [(float-array [(float (count t))])] :skip (boolean-array 1)}]) texts))))

(def ^:private documents ["a" "abcd" "ab" "abcde" "abc"])

(deftest k-keeps-the-top-k-of-the-full-ranking
  (let [ctx {:domain-penalty-model (ranked-model)}
        all (logic/penalty-model-rerank ctx {:query "q" :documents documents})
        top (logic/penalty-model-rerank ctx {:query "q" :documents documents :k 2})]
    (is (= 2 (count top)))
    (is (= [1 2] (map :rank top)))
    (is (= (map :content (take 2 all)) (map :content top)))
    (is (= ["abcde" "abcd"] (map :content top)))))

(deftest k-larger-than-the-documents-returns-them-all
  (is (= (count documents)
         (count (logic/penalty-model-rerank {:domain-penalty-model (ranked-model)}
                                            {:query "q" :documents documents :k 50})))))

;; --- A fallback to the configured ceiling is logged ---

(defn- capture-mulog
  "Run thunk, collecting every mulog record as {:event :pairs}. Returns [records result]."
  [thunk]
  (let [logs (atom [])]
    (with-redefs [mulog-core/log* (fn [_logger event-name pairs]
                                    (swap! logs conj {:event event-name :pairs (apply hash-map pairs)}))]
      (let [result (thunk)]
        [@logs result]))))

(def ^:private normalize-fallback :ai.obney.orc.ontology.core.domain-penalty/normalize-score-process-default-fallback)
(def ^:private ceiling-fallback :ai.obney.orc.ontology.core.domain-penalty/maxsim-ceiling-from-process-default)

(deftest normalizing-without-a-ceiling-logs-the-score-and-the-ceiling-it-took
  (let [[logs result] (capture-mulog #(logic/normalize-colbert-score 16.0))
        records (filter #(= normalize-fallback (:event %)) logs)]
    (is (= (/ 16.0 464.0) result))
    (is (= 1 (count records)) "one record per call")
    (is (= {:score 16.0 :process-default-ceiling 464.0} (select-keys (:pairs (first records)) [:score :process-default-ceiling]))))
  (testing "an explicit nil ceiling is the same condition"
    (is (= 1 (count (filter #(= normalize-fallback (:event %))
                            (first (capture-mulog #(logic/normalize-colbert-score 16.0 :max-score nil))))))))
  (testing "an explicit ceiling logs nothing"
    (let [[logs result] (capture-mulog #(logic/normalize-colbert-score 16.0 :max-score 40.0))]
      (is (= 0.4 result))
      (is (empty? (filter #(= normalize-fallback (:event %)) logs))))))

(deftest a-ceiling-read-from-results-without-a-report-logs-the-value-it-took
  (let [[logs result] (capture-mulog #(logic/results-maxsim-ceiling [{:content "x" :score 3.0}]))
        records (filter #(= ceiling-fallback (:event %)) logs)]
    (is (= 464.0 result))
    (is (= 1 (count records)))
    (is (= {:reason :no-truncation-report-on-results :result-count 1 :process-default-ceiling 464.0}
           (select-keys (:pairs (first records)) [:reason :result-count :process-default-ceiling]))))
  (testing "results that carry a report resolve their own ceiling and log nothing"
    (let [[logs result] (capture-mulog #(logic/results-maxsim-ceiling
                                         (with-meta [{:content "x" :score 3.0}]
                                           {:query-truncation {:maximum-query-tokens 96}})))]
      (is (= 96.0 result))
      (is (empty? (filter #(= ceiling-fallback (:event %)) logs))))))
