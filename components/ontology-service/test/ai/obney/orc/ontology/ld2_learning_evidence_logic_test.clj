(ns ai.obney.orc.ontology.ld2-learning-evidence-logic-test
  "LD-2 (spec contract ClaimConsolidation) — the PURE half of the learning
   evidence: which runs are chosen, what the budget is, how chosen runs are
   fitted into it, and what the reflection instructions say.

   Spec invariants, VERBATIM:
     ReflectionEvidenceUsesRecordedValues — \"A few chosen runs, the lowest
     scored, the highest scored and the failed, contribute every node's
     recorded inputs and outputs in order, read verbatim from the store. A
     reflection describes patterns and causes; it never copies recorded data
     into a description.\"
     BoundedReflectionEvidence — \"When the chosen runs do not fit, each is
     first narrowed to full values for the nodes that produce what a judged
     node reads and for every node that failed, the rest of the run kept as
     facts; then whole chosen runs are left out, lowest priority first. A
     value is never cut short, and every narrowing and exclusion is
     recorded.\"

   OBLIGATION PROVENANCE: contract-level invariants derive zero obligations
   from `allium plan`, so these tests are seeded from the spec text above."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]))

(defn- fact
  [n status score]
  (cond-> {:event/type :sheet/node-execution-completed
           :tick-id (java.util.UUID/nameUUIDFromBytes (.getBytes (str "ld2-tick-" n) "UTF-8"))
           :status status
           :timestamp (format "2026-08-01T10:%02d:00Z" n)}
    (some? score) (assoc :judge-scores [{:judge-name "j" :score score :feedback "f"}])))

(def ^:private window
  [(fact 0 :success 0.9)
   (fact 1 :failure 0.1)
   (fact 2 :success 0.2)
   (fact 3 :success 0.5)
   (fact 4 :timeout nil)
   (fact 5 :success 0.95)
   (fact 6 :success 0.3)
   (fact 7 :success nil)])

(deftest learning-score-is-the-mean-of-the-joined-judge-scores
  (is (= 0.5 (logic/learning-run-score {:judge-scores [{:score 0.25} {:score 0.75}]})))
  (is (nil? (logic/learning-run-score {:judge-scores []})))
  (is (nil? (logic/learning-run-score {:status :success}))))

(deftest default-selection-counts-are-two-two-two
  (is (= {:failed 2 :lowest-scored 2 :highest-scored 2}
         logic/default-learning-run-counts)))

(deftest chosen-runs-are-failed-then-lowest-then-highest
  (testing "priority order: failed (newest first), lowest scored (ascending), highest scored (descending)"
    (let [chosen (logic/choose-learning-runs window logic/default-learning-run-counts)]
      (is (= [{:index 4 :class :failed}
              {:index 1 :class :failed}
              {:index 2 :class :lowest-scored}
              {:index 6 :class :lowest-scored}
              {:index 5 :class :highest-scored}
              {:index 0 :class :highest-scored}]
             chosen))))
  (testing "a run chosen as failed is never chosen again as lowest scored"
    (let [chosen (logic/choose-learning-runs window {:failed 1 :lowest-scored 1 :highest-scored 0})]
      (is (= [{:index 4 :class :failed} {:index 1 :class :lowest-scored}] chosen))
      (is (= 1 (count (filter #(= 1 (:index %)) (logic/choose-learning-runs window {:failed 2 :lowest-scored 2 :highest-scored 0}))))
          "the failed-and-lowest-scored run appears once, under its highest-priority class")))
  (testing "unscored runs are never chosen as lowest or highest scored"
    (let [chosen (logic/choose-learning-runs window {:failed 0 :lowest-scored 8 :highest-scored 8})]
      (is (not-any? #{4 7} (map :index chosen)))))
  (testing "counts are configurable per class and a zero count chooses none"
    (is (= [] (logic/choose-learning-runs window {:failed 0 :lowest-scored 0 :highest-scored 0})))
    (is (= [{:index 5 :class :highest-scored}]
           (logic/choose-learning-runs window {:failed 0 :lowest-scored 0 :highest-scored 1}))))
  (testing "ties break newest first and the choice is a pure function of the window"
    (let [tied [(fact 0 :success 0.4) (fact 1 :success 0.4) (fact 2 :success 0.4)]
          c1 (logic/choose-learning-runs tied {:failed 0 :lowest-scored 2 :highest-scored 0})]
      (is (= [{:index 2 :class :lowest-scored} {:index 1 :class :lowest-scored}] c1))
      (is (= c1 (logic/choose-learning-runs tied {:failed 0 :lowest-scored 2 :highest-scored 0}))))))

(deftest every-other-run-follows-most-recent-first-and-an-optional-cap-cuts-the-order
  (let [unjudged (mapv #(fact % :success nil) (range 5))
        fill {:failed nil :lowest-scored 2 :highest-scored 2 :recent nil}]
    (testing "with no judge results every run is chosen, newest first, and no cap leaves the budget to decide"
      (is (= [4 3 2 1 0] (mapv :index (logic/choose-learning-runs unjudged fill))))
      (is (every? #{:recent} (map :class (logic/choose-learning-runs unjudged fill)))))
    (testing "failed runs come first, whatever their age"
      (let [w (assoc unjudged 1 (fact 1 :failure nil))]
        (is (= [1 4 3 2 0] (mapv :index (logic/choose-learning-runs w fill))))))
    (testing "an optional cap cuts the priority order"
      (is (= [4 3] (mapv :index (logic/choose-learning-runs unjudged (assoc fill :cap 2))))))
    (testing "judged targets keep failed, lowest scored, highest scored, then most recent"
      (is (= [{:index 4 :class :failed}
              {:index 1 :class :failed}
              {:index 2 :class :lowest-scored}
              {:index 6 :class :lowest-scored}
              {:index 5 :class :highest-scored}
              {:index 0 :class :highest-scored}
              {:index 7 :class :recent}
              {:index 3 :class :recent}]
             (logic/choose-learning-runs window (assoc fill :failed 2)))))
    (testing "a class absent from the counts takes none (the automatic default takes no recent runs)"
      (is (not-any? #{:recent} (map :class (logic/choose-learning-runs window logic/default-learning-run-counts)))))
    (testing "an on-demand request is recognised from the request event"
      (is (true? (logic/on-demand-request? {:event {:on-demand? true}})))
      (is (false? (logic/on-demand-request? {:event {:on-demand? false}})))
      (is (false? (logic/on-demand-request? {}))))))

(deftest a-context-length-rejection-is-reported-plainly
  (let [terminal {:status :failure :failure-kind :transport-failure
                  :error "This endpoint's maximum context length is 1048576 tokens. However, you requested about 1571414 tokens"}]
    (is (logic/context-limit-exceeded? terminal))
    (is (not (logic/context-limit-exceeded? {:status :failure :failure-kind :transport-failure :error "connection reset"})))
    (let [msg (logic/context-limit-failure-message
                {:error (:error terminal) :model "some-model"
                 :predicted-prompt-tokens 411000 :budget-tokens 327681})]
      (doseq [part ["exceeded the model's context limit" "some-model" "411000" "327681"
                    ":living-description/set-evidence-token-budget" "model with a larger context"
                    (:error terminal)]]
        (is (str/includes? msg part) part)))))

(defn- candidate
  [id class pad]
  {:id id
   :class class
   :record {:class class :run id :nodes [{:node-id id :inputs {:x pad}}]}})

(def ^:private constants {:chars-per-token 2.0 :overhead-chars 1000})

(deftest chosen-runs-that-fit-are-all-included-in-priority-order
  (let [cands [(candidate :a :failed "aaaa") (candidate :b :lowest-scored "bbbb")]
        r (logic/fit-learning-runs [] cands constants 100000)]
    (is (= (mapv :record cands) (:learning-runs r)))
    (is (= [] (:excluded r)))
    (is (= [] (:narrowed r)))
    (is (pos? (:predicted-prompt-tokens r)))))

(deftest a-run-that-does-not-fit-is-left-out-whole-lowest-priority-first
  (let [big (apply str (repeat 4000 "Q"))
        marker "ZZ-UNIQUE-VALUE-MARKER"
        cands [(candidate :a :failed "small-a")
               (candidate :b :lowest-scored "small-b")
               (candidate :c :highest-scored (str marker big marker))]
        r (logic/fit-learning-runs [] cands constants 1500)]
    (is (= [:a :b] (mapv #(get-in % [:nodes 0 :node-id]) (:learning-runs r)))
        "the highest-scored, lowest-priority run is the one left out")
    (is (= [:c] (mapv :id (:excluded r))))
    (is (= [:highest-scored] (mapv :class (:excluded r))))
    (is (pos? (:predicted-tokens (first (:excluded r))))
        "the exclusion states how large the left-out run was")
    (is (<= (:predicted-prompt-tokens r) 1500))
    (is (not (str/includes? (pr-str r) "ZZ-UNIQUE"))
        "the left-out value appears nowhere — not whole, not partially — in what is sent or recorded")
    (is (not (str/includes? (pr-str (:learning-runs r)) "QQQQ")))))

(deftest an-oversized-run-does-not-take-the-runs-below-it-with-it
  (let [cands [(candidate :a :failed "small-a")
               (candidate :b :lowest-scored (apply str (repeat 9000 "B")))
               (candidate :c :highest-scored "small-c")]
        r (logic/fit-learning-runs [] cands constants 1500)]
    (is (= [:a :c] (mapv #(get-in % [:nodes 0 :node-id]) (:learning-runs r))))
    (is (= [:b] (mapv :id (:excluded r))))))

(deftest a-single-run-larger-than-the-budget-is-excluded-and-nothing-is-sent
  (let [r (logic/fit-learning-runs [] [(candidate :only :failed (apply str (repeat 9000 "W")))]
                                   constants 1000)]
    (is (= [] (:learning-runs r)))
    (is (= [:only] (mapv :id (:excluded r))))))

(deftest priority-decides-who-is-left-out-not-size
  (let [cands [(candidate :first :failed (apply str (repeat 3000 "F")))
               (candidate :second :highest-scored "tiny")]
        r (logic/fit-learning-runs [] cands constants 2060)]
    (is (= [:second] (mapv :id (:excluded r)))
        "a small low-priority run is not admitted ahead of a large high-priority one — and the big one stays whole when it fits")
    (is (= 1 (count (:learning-runs r))))))

(deftest chosen-runs-are-narrowed-before-any-is-left-out
  (let [wide (apply str (repeat 3000 "S"))
        node (fn [id status inputs outputs]
               {:node-id id :status status :read-keys (vec (keys inputs))
                :write-keys (vec (keys outputs)) :inputs inputs :outputs outputs})
        run {:class :failed
             :judged-node-ids #{:final}
             :nodes [(node :produce :success {:q "q"} {:draft "DRAFT-VALUE"})
                     (node :unrelated :success {:q "q"} {:side wide})
                     (node :final :success {:draft "DRAFT-VALUE"} {:answer "ANSWER-VALUE"})]}
        narrowed (logic/narrow-learning-run run)
        by-id (into {} (map (juxt :node-id identity)) (:nodes narrowed))]
    (testing "the narrowing keeps full values for producers of what the judged node reads, for the judged node, and for failures"
      (is (= {:draft "DRAFT-VALUE"} (:outputs (by-id :produce))))
      (is (= {:answer "ANSWER-VALUE"} (:outputs (by-id :final)))))
    (testing "the rest of the run is kept as facts, with no values"
      (is (nil? (:inputs (by-id :unrelated))))
      (is (nil? (:outputs (by-id :unrelated))))
      (is (= [:side] (:write-keys (by-id :unrelated))))
      (is (= :success (:status (by-id :unrelated))))
      (is (not (str/includes? (pr-str narrowed) "SSSS"))))
    (testing "a failed node stays full even when nothing judged reads from it"
      (let [failed-run (assoc-in run [:nodes 1 :status] :failure)
            n (logic/narrow-learning-run failed-run)]
        (is (= {:side wide} (:outputs (second (:nodes n)))))))
    (testing "fit narrows every narrowable run before leaving any run out"
      (let [cands [{:id :multi :class :failed :record run :narrowed-record narrowed}]
            r (logic/fit-learning-runs [] cands constants 1500)]
        (is (= [] (:excluded r)))
        (is (= [{:id :multi :class :failed}] (:narrowed r)))
        (is (= [narrowed] (:learning-runs r)))))
    (testing "when even the narrowed run does not fit, it is left out whole"
      (let [r (logic/fit-learning-runs [] [{:id :multi :class :failed :record run :narrowed-record narrowed}]
                                       constants 400)]
        (is (= [:multi] (mapv :id (:excluded r))))
        (is (= [] (:learning-runs r)))))))

(deftest facts-carry-no-raw-response
  (testing "a recorded raw model response is a value: facts keep only its size, and the chosen run carries it whole"
    (let [fact (logic/project-observation {:status :failure :error "bad" :raw-response "the whole raw reply"})]
      (is (nil? (:raw-response fact)))
      (is (= 19 (:raw-response-chars fact)))
      (is (= "bad" (:error fact))))))

(deftest every-reflection-instruction-forbids-copying-recorded-data
  (doseq [kind [nil :node-type :node-instance :tree-fingerprint :behavior :workflow]]
    (let [text (@#'logic/claim-reflection-instruction-for kind)]
      (testing (str "claim reflection instruction, kind " kind)
        (is (re-find #"(?i)patterns and causes" text))
        (is (re-find #"(?i)never copy" text))
        (is (str/includes? text ":learning-runs")
            "the instruction names the new input")))))

(deftest the-reflection-workflows-read-the-learning-runs
  (doseq [wf [(logic/claim-reflection-workflow nil) (logic/claim-reflection-workflow nil nil :workflow)]]
    (is (some #{:learning-runs} (tree-seq coll? seq wf))
        "the workflow declares :learning-runs among its reads")))

(deftest prompt-assembly-pins-are-rebanked-for-the-new-instruction
  (testing "the banked CC-21 overhead is 9,000 chars under the ORIGINAL instructions; the growth since is added exactly, so the predictor stays conservative"
    (is (= 9000 @#'logic/evidence-prompt-overhead-chars))
    (is (= 3920 @#'logic/banked-claim-reflection-instruction-chars))
    (is (= (+ 9000 (- (apply max (map #(count (@#'logic/claim-reflection-instruction-for %))
                                      [nil :node-type :node-instance :tree-fingerprint :behavior]))
                      3920))
           (:overhead-chars (logic/evidence-density-constants :node-type)))
        "the growth is the longest claim instruction, a framed one: the framing is part of the prompt")
    (is (= (+ 9000
              (- (count (@#'logic/claim-reflection-instruction-for :workflow)) 3920)
              @#'logic/workflow-summary-schema-chars)
           (:overhead-chars (logic/evidence-density-constants :workflow)))
        "a tree summary's overhead is its own framed instruction and the shape of its two summary inputs")))
