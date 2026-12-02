(ns ai.obney.orc.ontology.ld3-tree-summaries-logic-test
  "LD-3 (spec contract ClaimConsolidation) — the PURE half of the tree summary:
   which events count toward a tracked workflow, how a run's score is defined,
   how one run becomes a line of facts per node, and how a chosen run is
   narrowed to the data flow that feeds the judged nodes.

   Spec invariants, VERBATIM:
     TreeSummariesAreSwitchedOnPerWorkflow — \"A workflow has a tree summary
     only while tree tracking is switched on for it and the learning setting
     is on; judging some of its nodes alone gives only those nodes summaries.
     A tree summary reads the workflow's node summaries, a line of facts for
     every node of each run in its window, its chosen runs in full, and the
     feedback of a judge attached to its root when there is one. It is
     consolidated again when one of its node summaries changes, not on every
     run. A tracked workflow it delegates to contributes its own tree summary,
     not its runs.\"
     BoundedReflectionEvidence — \"... each is first narrowed to full values
     for the nodes that produce what a judged node reads and for every node
     that failed, the rest of the run kept as facts ...\"

   OBLIGATION PROVENANCE: contract-level invariants derive zero obligations
   from `allium plan`, so these tests are seeded from the spec text above."
  (:require [ai.obney.orc.ontology.core.logic :as logic]
            [clojure.test :refer [deftest testing is]]))

(def ^:private workflow-id #uuid "00000000-0000-0000-0000-0000000000a1")
(def ^:private child-id #uuid "00000000-0000-0000-0000-0000000000a2")
(def ^:private tick-id #uuid "00000000-0000-0000-0000-0000000000b1")
(def ^:private root-id #uuid "00000000-0000-0000-0000-0000000000c0")
(def ^:private prep-id #uuid "00000000-0000-0000-0000-0000000000c1")
(def ^:private draft-id #uuid "00000000-0000-0000-0000-0000000000c2")
(def ^:private side-id #uuid "00000000-0000-0000-0000-0000000000c3")
(def ^:private finish-id #uuid "00000000-0000-0000-0000-0000000000c4")
(def ^:private delegate-id #uuid "00000000-0000-0000-0000-0000000000c5")
(def ^:private child-node-id #uuid "00000000-0000-0000-0000-0000000000d1")

(deftest a-node-summary-update-counts-toward-its-workflow
  (is (= [[:workflow workflow-id]]
         (logic/relevant-learning-targets
           {:event/type :living-description/node-instance-description-updated
            :target-type :node-instance
            :target-id [workflow-id finish-id]}))
      "a node summary changing is relevant to the workflow it belongs to")
  (is (= []
         (logic/relevant-learning-targets
           {:event/type :living-description/node-type-description-updated
            :target-type :node-type
            :target-id :repl-researcher}))
      "a node-type description is not a node summary of any workflow"))

(deftest a-run-is-scored-by-the-root-judge-when-there-is-one-else-by-the-mean
  (let [scores [{:node-id finish-id :score 0.9}
                {:node-id root-id :score 0.1}
                {:node-id prep-id :score 0.7}]]
    (testing "the root judge's score defines the run's score"
      (is (= 0.1 (logic/learning-run-score {:root-node-id root-id :judge-scores scores}))))
    (testing "several root judges are averaged"
      (is (= 0.5 (logic/learning-run-score
                   {:root-node-id root-id
                    :judge-scores [{:node-id root-id :score 0.25} {:node-id root-id :score 0.75}
                                   {:node-id finish-id :score 0.9}]}))))
    (testing "with no root judge the run's score is the mean of its learning-judge scores"
      (is (= 0.75 (logic/learning-run-score
                    {:root-node-id root-id
                     :judge-scores [{:node-id finish-id :score 1.0} {:node-id prep-id :score 0.5}]}))))
    (testing "a run of any other target keeps the mean of all its scores"
      (is (= 0.5 (logic/learning-run-score {:judge-scores [{:score 0.25} {:score 0.75}]}))))
    (testing "the root judge's score decides which run is the lowest scored"
      (let [low (fn [root-score] {:root-node-id root-id
                                  :judge-scores [{:node-id root-id :score root-score}
                                                 {:node-id finish-id :score 0.9}]})
            facts [(low 0.5) (low 0.1) (low 0.9)]]
        (is (= [{:index 1 :class :lowest-scored} {:index 2 :class :highest-scored}]
               (logic/choose-learning-runs facts {:lowest-scored 1 :highest-scored 1})))))))

(defn- completion [node-id node-type status extra]
  (merge {:event/type :sheet/node-execution-completed
          :event/id (random-uuid)
          :event/timestamp (java.time.Instant/now)
          :sheet-id workflow-id :tick-id tick-id
          :node-id node-id :node-type node-type :status status :duration-ms 3}
         extra))

(def ^:private run-completions
  [(completion prep-id :leaf :success {:read-keys [:request] :write-keys [:mid]
                                       :input-profile {:request {:type :string :length 4}}
                                       :write-profile {:mid {:type :string :length 8}}})
   (completion draft-id :leaf :success {:read-keys [:mid] :write-keys [:draft]
                                        :model-fallback {:from "a" :to "b"}
                                        :raw-response "RAW-RESPONSE-VALUE"})
   (completion side-id :leaf :failure {:read-keys [:padding] :write-keys [:side]
                                       :error "side exploded"})
   (completion finish-id :leaf :success {:read-keys [:draft] :write-keys [:answer]})
   (completion root-id :sequence :success {:write-keys [:answer]})])

(def ^:private names {prep-id "prep" draft-id "draft" side-id "side" finish-id "finish" root-id "root"})

(deftest a-run-becomes-one-line-of-facts-per-node-in-execution-order
  (let [fact (logic/workflow-run-fact
               {:sheet-id workflow-id :tick-id tick-id :root-node-id root-id
                :completions run-completions :node-names names
                :scores [{:judge-name "rj" :node-id root-id :score 0.4 :feedback "ROOT-FB"
                          :judge-config {:big "config"} :emitted-at "t"}]})]
    (is (= workflow-id (:sheet-id fact)))
    (is (= tick-id (:tick-id fact)))
    (is (= root-id (:root-node-id fact)))
    (is (= :success (:status fact)) "the run's status is the root node's")
    (is (= ["prep" "draft" "side" "finish" "root"] (mapv :node-name (:nodes fact)))
        "every node of the run, in the order it completed")
    (let [by-name (into {} (map (juxt :node-name identity)) (:nodes fact))]
      (is (= :failure (:status (by-name "side"))))
      (is (= "side exploded" (:error (by-name "side"))) "failure messages are facts")
      (is (= {:from "a" :to "b"} (:model-fallback (by-name "draft"))) "the fallback branch that ran")
      (is (= 3 (:duration-ms (by-name "prep"))))
      (is (= {:request {:type :string :length 4}} (:input-profile (by-name "prep")))
          "shapes of values, never the values")
      (is (= [:mid] (:write-keys (by-name "prep"))))
      (is (= 18 (:raw-response-chars (by-name "draft"))) "a raw response is carried as its size")
      (is (not (contains? (by-name "draft") :raw-response)))
      (is (not-any? #(contains? % :event/id) (:nodes fact)) "no event-store metadata"))
    (is (= [{:judge-name "rj" :node-id root-id :score 0.4 :feedback "ROOT-FB"}]
           (:judge-scores fact))
        "the root judge's feedback rides the run, whole")))

(deftest a-child-sheet-node-of-an-untracked-delegate-is-a-node-of-the-run
  (let [child (completion child-node-id :leaf :success {:sheet-id child-id :tick-id (random-uuid)
                                                         :read-keys [:request] :write-keys [:cres]})
        fact (logic/workflow-run-fact
               {:sheet-id workflow-id :tick-id tick-id :root-node-id root-id
                :completions [(completion prep-id :leaf :success {})
                              child
                              (completion delegate-id :delegate :success {:completion-id (:tick-id child)})
                              (completion root-id :sequence :success {})]
                :node-names (assoc names child-node-id "c1" delegate-id "d")
                :scores []})
        by-name (into {} (map (juxt :node-name identity)) (:nodes fact))]
    (is (= ["prep" "c1" "d" "root"] (mapv :node-name (:nodes fact))))
    (is (= child-id (:sheet-id (by-name "c1"))) "a node of another sheet says which sheet it belongs to")
    (is (not (contains? (by-name "prep") :sheet-id)) "a node of the workflow itself does not")))

(deftest a-tracked-delegate-is-marked-and-its-nodes-are-not-in-the-run
  (let [fact (logic/workflow-run-fact
               {:sheet-id workflow-id :tick-id tick-id :root-node-id root-id
                :completions [(completion delegate-id :delegate :success {:completion-id (random-uuid)})
                              (completion root-id :sequence :success {})]
                :node-names (assoc names delegate-id "d")
                :tracked-delegates {delegate-id child-id}
                :scores []})
        delegate (first (:nodes fact))]
    (is (= child-id (:delegated-to-tracked delegate))
        "the delegate's line names the tracked workflow whose tree summary stands for its runs")))

(deftest a-run-with-no-root-completion-takes-its-status-from-its-nodes
  (is (= :failure (:status (logic/workflow-run-fact
                             {:sheet-id workflow-id :tick-id tick-id :root-node-id root-id
                              :completions [(completion prep-id :leaf :failure {:error "x"})]
                              :node-names names :scores []}))))
  (is (= :success (:status (logic/workflow-run-fact
                             {:sheet-id workflow-id :tick-id tick-id :root-node-id root-id
                              :completions [(completion prep-id :leaf :success {})]
                              :node-names names :scores []})))))

(defn- full [node-id node-type status read-keys write-keys]
  {:node-id node-id :node-type node-type :status status
   :read-keys read-keys :write-keys write-keys
   :inputs {:in "IN-VALUE"} :outputs {:out "OUT-VALUE"}})

(def ^:private chosen-run
  {:class :lowest-scored
   :judged-node-ids [finish-id]
   :nodes [(full prep-id :leaf :success [:request] [:mid])
           (full draft-id :leaf :success [:mid] [:draft])
           (full side-id :leaf :success [:padding] [:side])
           (full finish-id :leaf :success [:draft] [:answer])
           (assoc (full root-id :sequence :success [] [:answer]) :inputs nil :outputs nil)]})

(defn- kept [run] (into #{} (comp (filter :outputs) (map :node-id)) (:nodes run)))

(defn- has-values? [node] (boolean (or (seq (:inputs node)) (seq (:outputs node)) (:error node))))

(deftest narrowing-keeps-judged-nodes-their-producers-and-failures-full
  (let [narrowed (logic/narrow-workflow-run chosen-run)]
    (is (true? (:narrowed? narrowed)))
    (is (= #{finish-id draft-id} (kept narrowed))
        "the judged node and the node that produces what it reads keep their values")
    (is (= [draft-id finish-id] (mapv :node-id (:nodes narrowed)))
        "only the kept nodes remain, in execution order: the window already carries the run's facts")
    (is (every? has-values? (:nodes narrowed)) "no node entry without values")))

(deftest narrowing-keeps-every-failed-node-full
  (let [run (update chosen-run :nodes
                    (fn [nodes] (mapv #(if (= side-id (:node-id %)) (assoc % :status :failure :error "boom") %) nodes)))]
    (is (= [draft-id side-id finish-id] (mapv :node-id (:nodes (logic/narrow-workflow-run run)))))))

(deftest a-failed-node-with-only-its-failure-message-is-kept
  (let [run (assoc chosen-run :nodes
                   [{:node-id prep-id :node-type :leaf :status :failure :error "boom"
                     :read-keys [:request] :write-keys [:mid]}
                    (full finish-id :leaf :success [:draft] [:answer])])
        narrowed (logic/narrow-workflow-run run)]
    (is (= [prep-id finish-id] (mapv :node-id (:nodes narrowed))))))

(deftest a-judged-root-keeps-the-producers-of-the-workflows-outputs
  (let [run (assoc chosen-run :judged-node-ids [root-id])
        narrowed (logic/narrow-workflow-run run)]
    (is (= [finish-id] (mapv :node-id (:nodes narrowed)))
        "a judge on the root grades the whole: what produces the root's outputs keeps its values; the root itself has none")))

(deftest the-window-walk-reads-newest-first-and-stops-at-the-first-run-that-does-not-fit
  (let [constants {:chars-per-token 1.0 :overhead-chars 100}
        facts (mapv (fn [n] {:n n :pad (apply str (repeat 40 "x"))}) (range 50))
        reference (logic/select-evidence-window facts constants 400)
        realized (atom 0)
        newest-first (map (fn [f] (swap! realized inc) f) (reverse facts))
        walked (logic/walk-evidence-window newest-first constants 400)]
    (is (pos? (count (:selected reference))))
    (is (< (count (:selected reference)) 50))
    (is (= (:selected reference) (:selected walked)) "the same newest suffix, oldest first")
    (is (= (last (:excluded reference)) (:overflow walked)) "the first run that did not fit")
    (is (= (inc (count (:selected walked))) @realized)
        "no run older than the one that overflowed is touched")
    (is (= (:predicted-prompt-chars reference) (:predicted-prompt-chars walked)))
    (is (= (:predicted-prompt-tokens reference) (:predicted-prompt-tokens walked))))
  (testing "a window that fits whole has no overflow"
    (let [constants {:chars-per-token 1.0 :overhead-chars 0}
          walked (logic/walk-evidence-window (reverse [{:n 1} {:n 2}]) constants 10000)]
      (is (= [{:n 1} {:n 2}] (:selected walked)))
      (is (nil? (:overflow walked))))))

(deftest the-workflow-target-has-its-own-default-threshold-of-one
  (is (= 1 (get logic/default-consolidation-thresholds :workflow))
      "each node summary change refreshes the tree summary")
  (is (nil? (get logic/default-consolidation-thresholds :node-instance))
      "every other target type keeps the general default"))
