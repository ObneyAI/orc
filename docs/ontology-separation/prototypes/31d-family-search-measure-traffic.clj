(require '[clojure.edn :as edn] '[clojure.java.io :as io] '[clojure.string :as str]
         '[ai.obney.ontology.colbert :as colbert] '[ai.obney.ontology.embed-djl :as djl]
         '[ai.obney.ontology.embedder :as embedder] '[ai.obney.ontology.late-interaction :as li]
         '[ai.obney.ontology.interface :as lib]
         '[ai.obney.orc.ontology.core.logic :as logic]
         '[ai.obney.orc.orc-service.core.logic :as orc-logic])
(def dir "/Users/darylroberts/Desktop/Code/orc-convergence-arc/development/bench/ood-corpus-traffic/")
(defn read-edn [f] (edn/read-string {:default (fn [_ v] v)} (slurp f)))
(def manifest (:entries (read-edn (str dir "manifest.edn"))))
(def briefs (into {} (map (juxt :group identity)) (read-edn (str dir "briefs.edn"))))
(defn instruction [slug] (->> (str/split-lines (slurp (io/file dir "tasks" (str slug ".txt")))) (remove #(str/starts-with? % ";;")) (str/join "\n") str/trim))
(def tasks (->> manifest (filter #(= :accepted (:review-status %)))
                (map (fn [e] {:slug (:slug e) :group (:group e) :variant (:variant e) :text (instruction (:slug e))}))
                (group-by :group) (into (sorted-map) (map (fn [[g ts]] [g (vec (sort-by :variant ts))])))))
(println "GROUPS" (count tasks) "TASKS" (reduce + (map count (vals tasks))))
(def assemble @#'logic/assemble-summary)
(defn reasoning-of [g] (let [b (briefs g)] (str (:subject-matter b) "; material: " (:material b) "; output: " (:output-kind b))))
(defn family-texts [g birth landings with-reasoning?]
  (let [reasoning (when with-reasoning? (reasoning-of g))
        birth-desc (orc-logic/domain-family-birth-description g "a tree shape" reasoning (:text birth))
        capability (str "Domain family born for a task whose subject matter, material and output kind are: " (or reasoning "(no domain reasoning recorded at birth)"))
        learned (assemble {:capabilities [capability] :representative-uses (mapv :text (cons birth landings))})]
    {:birth birth-desc :full (str birth-desc " " learned)}))
(def enc (colbert/encoder {}))
(def li-model (colbert/model enc {:maximum-query-tokens 464 :passage-tokens 256}))
(def minilm (djl/embedder))
(defn rank-of [scores correct] (inc (count (filter #(> (val %) (get scores correct)) scores))))
(def groups (vec (keys tasks)))
(defn run [with-reasoning?]
  (vec (mapcat identity (for [rot (range 6)
             :let [split (fn [g] (let [ts (tasks g) n (count ts) at #(nth ts (mod (+ rot %) n))]
                                   {:birth (at 0) :landings [(at 1) (at 2)] :queries (mapv at (range 3 n))}))
                   parts (into {} (map (juxt identity split)) groups)
                   fams (into {} (map (fn [g] [g (family-texts g (get-in parts [g :birth]) (get-in parts [g :landings]) with-reasoning?)])) groups)
                   texts (fn [k] (mapv #(get-in fams [% k]) groups))
                   lp (fn [k] (zipmap groups (li/encode-documents li-model (texts k))))
                   mv (fn [k] (zipmap groups (embedder/embed-texts minilm (texts k))))
                   lp-birth (lp :birth) lp-full (lp :full) mv-birth (mv :birth) mv-full (mv :full)
                   queries (for [g groups q (get-in parts [g :queries])] [g q])
                   scored (doall (pmap (fn [[g q]]
                                         (let [qrows (li/encode-query li-model (:text q)) qvec (first (embedder/embed-texts minilm [(:text q)]))
                                               arm (fn [f] (rank-of (into {} (map (fn [h] [h (f h)])) groups) g))]
                                           {:rot rot :group g :slug (:slug q)
                                            :A (arm #(lib/cosine-similarity qvec (mv-birth %)))
                                            :B (arm #(li/score qrows (lp-birth %)))
                                            :C (arm #(li/score qrows (lp-full %)))
                                            :D (arm #(lib/cosine-similarity qvec (mv-full %)))}))
                                       queries))
                   _ (println "ROTATION" (if with-reasoning? "with-reasoning" "no-reasoning") rot "done" (count scored))]]
         scored))))
(defn summary [results k]
  (let [ranks (map k results) n (count ranks)]
    {:n n :top1 (count (filter #(= 1 %) ranks)) :top3 (count (filter #(<= % 3) ranks)) :top5 (count (filter #(<= % 5) ranks))
     :mrr (/ (reduce + (map #(/ 1.0 %) ranks)) n) :worst (apply max ranks)}))
(def out (atom {}))
(doseq [wr [true false]]
  (let [results (run wr)]
    (swap! out assoc wr results)
    (doseq [[k label] [[:A "today: MiniLM, birth only"] [:B "ColBERT, birth only"] [:C "proposed: ColBERT, birth + learned"] [:D "MiniLM, birth + learned"]]]
      (println "ARM" (if wr "with-reasoning" "no-reasoning") k label (summary results k)))
    (println "C-worse-than-A" (count (filter #(> (:C %) (:A %)) results)) "C-better-than-A" (count (filter #(< (:C %) (:A %)) results))
             "C-worse-than-B" (count (filter #(> (:C %) (:B %)) results)) "C-better-than-B" (count (filter #(< (:C %) (:B %)) results)))))
(spit (System/getenv "OUT") (pr-str @out))
(.close ^java.lang.AutoCloseable enc) (.close ^java.lang.AutoCloseable minilm)
(shutdown-agents) (System/exit 0)
