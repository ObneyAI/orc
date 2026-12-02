(ns ai.obney.orc.orc-service.q2-learned-claim-content-test
  "Q2 — what a family's birth claims and a representative use SAY.

   A birth capability claim states what the family covers: the reranker's
   `domain_description`, not its coverage reasoning about a candidate. A
   representative use is the task as instructed, without the classifier's
   signature scaffolding lines."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest testing is]]
            [ai.obney.orc.orc-service.core.logic :as logic]
            [ai.obney.orc.orc-service.core.todo-processors :as tp]
            [ai.obney.orc.ontology.interface :as ontology]))

(def ^:private instruction
  "Produce a week-by-week training plan for the runner described in the task.")

(defn- recorded-deltas
  "The claim deltas the private writer `f` dispatches, captured at the
   classification-effect seam."
  [f]
  (let [seen (atom [])]
    (with-redefs [logic/run-or-defer-classification-effect!
                  (fn [_ _ command _] (swap! seen conj command))]
      (with-redefs-fn {#'ontology/get-claim-set-version
                       (constantly 0)} f))
    (vec (mapcat :deltas @seen))))

(defn- birth-deltas [description instr]
  (recorded-deltas
   #(#'tp/birth-description-claims!
     {} (random-uuid) description instr)))

(deftest the-capability-claim-is-the-description-itself
  (let [deltas (birth-deltas "Marathon training plans: a week-by-week schedule." instruction)
        capability (first (filter #(= :capability (:kind %)) deltas))]
    (is (= "Marathon training plans: a week-by-week schedule." (:content capability))
        "no template prefix, no reasoning")))

(deftest an-absent-description-records-no-capability-claim
  (doseq [absent [nil "" "   "]]
    (let [deltas (birth-deltas absent instruction)]
      (is (empty? (filter #(= :capability (:kind %)) deltas)) (pr-str absent))
      (is (= [:representative-use] (mapv :kind deltas))
          "the representative use is still recorded"))))

(deftest the-representative-use-is-the-instruction-only
  (let [deltas (birth-deltas "A description." instruction)
        use (first (filter #(= :representative-use (:kind %)) deltas))]
    (is (= instruction (:content use)))
    (is (nil? (re-find #"READS:|WRITES:|MCP-TOOLS:|BROWSER-TOOLS:|INSTRUCTION:" (:content use))))
    (is (= :classification-signature (:evidence-basis use)))))

(deftest a-structural-capture-is-the-instruction-only
  (let [deltas (recorded-deltas
                #(#'tp/capture-classification-signature! {} (random-uuid) instruction))]
    (is (= [instruction] (mapv :content deltas)))
    (is (= [:classification-signature] (mapv :evidence-basis deltas)))))

(deftest a-blank-instruction-records-no-representative-use
  (is (empty? (recorded-deltas
               #(#'tp/capture-classification-signature! {} (random-uuid) nil))))
  (is (empty? (filter #(= :representative-use (:kind %)) (birth-deltas "A description." "  ")))))

(deftest the-birth-description-purpose-is-the-description
  (let [text (logic/domain-family-birth-description
              "marathon-training-plan" "A shape summary."
              "Marathon training plans." instruction)]
    (is (str/includes? text "Purpose (subject matter, material, output kind): Marathon training plans."))
    (is (str/includes? text (str "Birth task: " instruction)))))

(deftest an-absent-description-leaves-the-purpose-out-of-the-birth-description
  (let [text (logic/domain-family-birth-description
              "marathon-training-plan" "A shape summary." nil instruction)]
    (is (not (str/includes? text "Purpose")))
    (is (not (str/includes? text "no domain reasoning")))
    (is (str/includes? text "marathon-training-plan"))
    (is (str/includes? text (str "Birth task: " instruction)))))
