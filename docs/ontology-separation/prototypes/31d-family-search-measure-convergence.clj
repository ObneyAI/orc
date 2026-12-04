(require '[clojure.edn :as edn] '[clojure.java.io :as io] '[clojure.string :as str]
         '[ai.obney.ontology.colbert :as colbert] '[ai.obney.ontology.embed-djl :as djl]
         '[ai.obney.ontology.embedder :as embedder] '[ai.obney.ontology.late-interaction :as li]
         '[ai.obney.ontology.interface :as lib]
         '[ai.obney.orc.ontology.core.logic :as logic]
         '[ai.obney.orc.orc-service.core.logic :as orc-logic])
(def arc "/Users/darylroberts/Desktop/Code/orc-convergence-arc/development/bench/")
(def sweep (str arc "ood-stress-results/2026-09-16_093519-rs6-convergence-sweep/pass-1"))
(def corpus (str arc "ood-corpus-convergence"))
(def shape-names {"fc82d884-b2c7-38a7-9783-ac2bba41237f" "ETL pipeline" "aef71f08-76bf-373c-862a-1250ef23f450" "Iterative refinement"
                  "acbcf0ca-6478-3a63-8b93-31b93bf0902c" "Producer/validator" "2ead65e6-6373-38de-81c4-ef7bf067afc9" "Sequential pipeline"
                  "0f80961b-9318-329c-91c3-8f77cda96c43" "Parallel independent" "153f1c69-e1d8-3592-8e62-391a7fab2dac" "Briefing generation"})
(defn instruction [slug]
  (->> (str/split-lines (slurp (io/file corpus (str slug ".txt")))) (remove #(str/starts-with? % ";;")) (str/join "\n") str/trim))
(defn read-edn [f] (edn/read-string {:default (fn [_ v] v)} (slurp f)))
(def records
  (->> (file-seq (io/file sweep)) (filter #(str/ends-with? (.getName ^java.io.File %) ".edn")) (map read-edn)
       (map (fn [r] (let [top (:top-1 r) ev (:classified-event r)
                          [_ group variant] (re-matches #"\d+-([a-z]+)-([a-z])" (:slug r))]
                      {:slug (:slug r) :group group :variant variant :signature (instruction (:slug r))
                       :label (or (:domain-label top) (:domain-label r))
                       :reasoning (or (get-in ev [:domain-verdict :domain-reasoning]) "")
                       :shape (get shape-names (str (:target-id top)) "a tree shape")})))
       (sort-by :slug) vec))
(println "RECORDS" (count records) "groups" (count (set (map :group records))) "with reasoning" (count (filter (comp seq :reasoning) records)))
(def by-gv (into {} (map (juxt (juxt :group :variant) identity)) records))
(def groups (sort (set (map :group records))))
(def assemble @#'logic/assemble-summary)
(defn family-texts [g x y]
  (let [bx (by-gv [g x]) by (by-gv [g y])
        birth (orc-logic/domain-family-birth-description (:label bx) (:shape bx) (:reasoning bx) (:signature bx))
        capability (str "Domain family born for a task whose subject matter, material and output kind are: " (:reasoning bx))
        learned (assemble {:capabilities [capability] :representative-uses [(:signature bx) (:signature by)]})]
    {:birth birth :full (str birth " " learned)}))
(def enc (colbert/encoder {}))
(def li-model (colbert/model enc {:maximum-query-tokens 464 :passage-tokens 256}))
(def minilm (djl/embedder))
(defn cos [a b] (lib/cosine-similarity a b))
(defn rank-of [scores correct] (inc (count (filter #(> (val %) (get scores correct)) scores))))
(def perms (for [x ["a" "b" "c"] y ["a" "b" "c"] z ["a" "b" "c"] :when (distinct? x y z)] [x y z]))
(def results
  (vec (for [[x y z] perms
             :let [fams (into {} (map (fn [g] [g (family-texts g x y)])) groups)
                   texts (fn [k] (mapv #(get-in fams [% k]) groups))
                   li-passages (fn [k] (zipmap groups (li/encode-documents li-model (texts k))))
                   mini (fn [k] (zipmap groups (embedder/embed-texts minilm (texts k))))
                   lp-birth (li-passages :birth) lp-full (li-passages :full)
                   mv-birth (mini :birth) mv-full (mini :full)]
             g groups
             :let [q (by-gv [g z]) query (str/trim (str (:signature q) " " (:reasoning q)))
                   qrows (li/encode-query li-model query) qvec (first (embedder/embed-texts minilm [query]))
                   arm (fn [f] (rank-of (into {} (map (fn [h] [h (f h)])) groups) g))]]
         {:perm [x y z] :group g
          :A-minilm-birth (arm #(cos qvec (mv-birth %)))
          :B-colbert-birth (arm #(li/score qrows (lp-birth %)))
          :C-colbert-full (arm #(li/score qrows (lp-full %)))
          :D-minilm-full (arm #(cos qvec (mv-full %)))})))
(defn summary [k] (let [ranks (map k results) n (count ranks)]
                    {:top1 (count (filter #{1} ranks)) :n n :mrr (/ (reduce + (map #(/ 1.0 %) ranks)) n) :mean-rank (/ (reduce + ranks) (double n))
                     :worst (apply max ranks)}))
(doseq [k [:A-minilm-birth :B-colbert-birth :C-colbert-full :D-minilm-full]] (println "ARM" k (summary k)))
(println "MISSES-C" (vec (keep #(when (> (:C-colbert-full %) 1) [(:perm %) (:group %) (:C-colbert-full %) (:A-minilm-birth %)]) results)))
(println "MISSES-A" (vec (keep #(when (> (:A-minilm-birth %) 1) [(:perm %) (:group %) (:A-minilm-birth %) (:C-colbert-full %)]) results)))
(spit (str (System/getenv "OUT")) (pr-str {:records (mapv #(dissoc % :signature) records) :results results}))
(.close ^java.lang.AutoCloseable enc) (.close ^java.lang.AutoCloseable minilm)
(shutdown-agents) (System/exit 0)
