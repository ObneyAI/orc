(ns ai.obney.orc.gepa.merge-runtime-test
  "Generated from specs/gepa.allium (CommonAncestorCrossover, MergeAcceptance,
   OneMutationRoundAtATime): GEPA's merge through the public optimize! with
   :runtime :tree. The target has two model steps whose answers are set by
   markers in their instructions, the proposal step is scripted to switch one
   marker on, and the metric is a deterministic table. Facts are asserted from
   GEPA's recorded events."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(defn- request-text [request]
  (let [content (get-in request [:messages 0 :content])]
    (if (string? content) content (str/join "\n" (keep :text content)))))

(defn- proposal-request? [text]
  (str/includes? text "write a new instruction"))

(defn- world-reply [request]
  (let [text (request-text request)]
    (if (proposal-request? text)
      {:reasoning "Switch the marker on."
       :new-instruction (cond
                          (str/includes? text "A-OFF") "Part A. A-ON"
                          (str/includes? text "B-OFF") "Part B. B-ON"
                          (str/includes? text "A-ON") "Part A. A-ON again"
                          :else "Part B. B-ON again")}
      (if (str/includes? text "Part A")
        {:part-a (if (str/includes? text "A-ON") "on" "off")}
        {:part-b (if (str/includes? text "B-ON") "on" "off")}))))

(defn- target-workflow []
  (sheet/workflow (str "gepa-merge-target-" (random-uuid))
    (sheet/blackboard {:question :string :part-a :string :part-b :string})
    (sheet/sequence "target"
      (sheet/llm "part-a" :instruction "Part A. A-OFF" :reads [:question] :writes [:part-a])
      (sheet/llm "part-b" :instruction "Part B. B-OFF" :reads [:question] :writes [:part-b]))))

(defn- row [index kind]
  {"question" (str index) "kind" kind})

(def ^:private trainset
  (vec (map-indexed (fn [i kind] (row i kind)) ["p" "q" "r" "p" "q" "r" "p" "q" "r"])))

(def ^:private valset
  (vec (map-indexed (fn [i kind] (row i kind)) ["p" "q" "r" "p" "q" "r"])))

(defn- metric-with [both-on]
  (fn [input output]
    (let [a (= "on" (:part-a output))
          b (= "on" (:part-b output))
          score (case (get input "kind")
                  "p" (cond (and a b) both-on a 1.0 :else 0.5)
                  "q" (cond (and a b) both-on b 1.0 :else 0.5)
                  "r" (if (or a b) 0.5 1.0))]
      {:score score :feedback (str "kind " (get input "kind"))})))

(defn- gepa-events [ctx optimization-id]
  (filterv #(and (= "gepa" (namespace (:event/type %))) (= optimization-id (:optimization-id %)))
           (h/read-all-events ctx)))

(defn- of-type [events event-type]
  (filterv #(= event-type (:event/type %)) events))

(defn- run-merge-world [{:keys [both-on seed use-merge]}]
  (let [provider (keyword (str "gepa-merge-" (random-uuid)))]
    (sheet/register-provider! provider {:provider :scripted :reply-fn world-reply})
    (h/with-async-test-context [ctx {:context {:llm-provider provider}}]
      (let [sheet-id (sheet/build-workflow! ctx (target-workflow))
            result (gepa/optimize! ctx {:sheet-id sheet-id
                                        :trainset trainset
                                        :valset valset
                                        :metric-fn (metric-with both-on)
                                        :config (cond-> {:max-metric-calls 120
                                                         :reflection-minibatch-size 3
                                                         :seed seed}
                                                  (some? use-merge) (assoc :use-merge use-merge)
                                                  use-merge (assoc :max-merge-invocations 5))
                                        :runtime :tree
                                        :inherit-from-previous false
                                        :block? true
                                        :timeout-ms 60000})
            events (gepa-events ctx (:optimization-id result))]
        {:result result
         :events events
         :best (gepa/get-best-candidate ctx (:optimization-id result))
         :state (reduce logic/tree-state nil events)}))))

(def ^:private accepting-seed 3)
(def ^:private rejecting-seed 3)

(defn- merge-rounds [events]
  (filterv #(= :merge (:kind %)) (of-type events :gepa/round-started)))

(deftest a-merge-round-evaluates-the-merged-candidate-and-accepts-it
  (let [{:keys [result events state best]} (run-merge-world {:both-on 1.0 :seed accepting-seed
                                                             :use-merge true})
        [round] (merge-rounds events)
        created (of-type events :gepa/candidate-created)
        merged (first (filter #(= 2 (count (:parent-ids %))) created))
        settled (first (filter #(= (:round-index round) (:round-index %))
                               (of-type events :gepa/round-settled)))]
    (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
    (is (some? round) "the run attempted a merge")
    (is (= 2 (count (:parent-ids round))))
    (is (some? (:ancestor-id round)))
    (is (= 5 (count (:subsample round))))
    (is (= #{"part-a" "part-b"} (into #{} (map :component) (:components round))))
    (is (some? merged))
    (is (= (:parent-ids round) (:parent-ids merged)))
    (is (= :merge (:kind settled)))
    (is (= :accepted (:outcome settled)))
    (is (= (:candidate-id merged) (:child-id settled)))
    (let [scored (filter #(and (= (:candidate-id merged) (:candidate-id %))
                               (#{:subsample :valset} (:scope %)))
                         (of-type events :gepa/candidate-scored))]
      (is (= [[:subsample 5] [:valset 6]] (mapv (juxt :scope :metric-calls) scored))
          "a subsample evaluation, then a full valset evaluation of the accepted merge"))
    (is (= 1 (:merges-tested state)))
    (is (= (:candidate-id merged) (:candidate-id best)) "the merged candidate is the best")))

(deftest a-merge-that-does-not-reach-its-parents-is-rejected-and-not-evaluated-on-the-valset
  (let [{:keys [result events state]} (run-merge-world {:both-on 0.5 :seed rejecting-seed
                                                        :use-merge true})
        [round] (merge-rounds events)
        settled (first (filter #(= (:round-index round) (:round-index %))
                               (of-type events :gepa/round-settled)))
        merged (first (filter #(= 2 (count (:parent-ids %))) (of-type events :gepa/candidate-created)))]
    (is (= :completed (:status result)) (pr-str (dissoc result :best-candidate)))
    (is (some? round))
    (is (= :rejected (:outcome settled)))
    (is (= :merge (:kind settled)))
    (is (= [[:subsample 5]]
           (mapv (juxt :scope :metric-calls)
                 (filter #(= (:candidate-id merged) (:candidate-id %))
                         (of-type events :gepa/candidate-scored)))))
    (is (zero? (:merges-tested state)) "a rejected merge is not counted as tested")
    (is (pos? (:merges-due state)) "a rejected merge leaves its merge due")))

(deftest without-use-merge-no-merge-is-attempted
  (doseq [use-merge [false nil]]
    (let [{:keys [result events state]} (run-merge-world {:both-on 1.0 :seed accepting-seed
                                                          :use-merge use-merge})]
      (is (= :completed (:status result)))
      (is (empty? (merge-rounds events)))
      (is (every? #(= 1 (count (:parent-ids %))) (of-type events :gepa/candidate-created))
          "every candidate has one parent")
      (is (every? #(not (:merge-attempted? %)) (of-type events :gepa/round-started)))
      (is (zero? (:merges-due state 0)))
      (is (pos? (count (of-type events :gepa/round-started))) "reflective rounds still ran"))))
