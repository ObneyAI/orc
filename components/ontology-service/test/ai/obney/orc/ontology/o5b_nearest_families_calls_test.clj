(ns ai.obney.orc.ontology.o5b-nearest-families-calls-test
  "Nearest families is ONE library search: the library calls `nearest-families` makes, counted at the public interface."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.ontology.late-interaction :as li]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private vocabulary ["recipe" "bake" "batch" "scale" "marathon" "running" "race" "chess" "opening"])

(defn- rows-model
  "A late-interaction model whose rows for a text are `(rows-of text)`, a vector of float arrays.
   Each text is one passage."
  [model-name rows-of]
  (reify li/LateInteractionModel
    (model-id [_] model-name)
    (encode-documents [_ texts]
      (mapv (fn [t] (let [rows (rows-of t)] [{:rows rows :skip (boolean-array (count rows))}])) texts))
    (encode-query [_ text] {:rows (rows-of text)})))

(defn- word-model
  "A deterministic late-interaction model over a fixed vocabulary: one one-hot row per vocabulary
   word the text has, or a single zero row; MaxSim counts the query's words that a passage has."
  []
  (rows-model "fixture-words"
              (fn [t]
                (let [low (str/lower-case (str t))
                      rows (keep (fn [w] (when (str/includes? low w)
                                           (float-array (map #(if (= w %) 1.0 0.0) vocabulary))))
                                 vocabulary)]
                  (if (seq rows) (vec rows) [(float-array (count vocabulary))])))))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/o5b-calls-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :ontology/store-id (random-uuid)
     :ontology/index-store (index-store/directory-index-store
                            (.toFile (java.nio.file.Files/createTempDirectory "learning-nearest-index-" (make-array java.nio.file.attribute.FileAttribute 0))))
     :ontology/indexes {logic/family-index-id (logic/family-index-definition (word-model))}
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (let [dir (java.io.File. (::cache-dir ctx))]
    (doseq [f (reverse (file-seq dir))] (.delete f))))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (let [result (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                               :command/timestamp (time/now)} params)))]
    (is (not (:cognitect.anomalies/category result)) (pr-str [name result]))
    result))

(defn- body [summary & {:as extra}]
  (merge {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
          :avoid-when ["a guard"] :summary summary :version 1 :consolidated-from-event-count 0}
         extra))


(def ^:private lid learning/learning-ontology-id)

(defn- mint! [ctx parent child label & [birth]]
  (command! ctx :classification/mint-domain-child
            (cond-> {:parent-tree-id parent :child-tree-id child :domain-label label}
              birth (assoc :birth-description birth))))

(defn- tenant-events [ctx]
  (into [] (remove #(contains? lib/graph-event-types (:event/type %)))
        (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))



(defn- mint! [ctx parent child label birth]
  (command! ctx :classification/mint-domain-child
            {:parent-tree-id parent :child-tree-id child :domain-label label :birth-description birth}))

(defn- families-fixture! [ctx]
  (let [id #(java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" %))
        shape (id 90) other-shape (id 91)
        recipe (id 301) marathon (id 302) chess (id 303)]
    (mint! ctx shape recipe "recipe-scaling" "Scale a tested recipe to a new batch for a bake.")
    (mint! ctx shape marathon "marathon-training-plan" "Build a running schedule toward a marathon race.")
    (mint! ctx other-shape chess "chess-opening-study" "Schedule chess opening study.")
    {:shape shape :recipe recipe :marathon marathon :chess chess}))

(defn- query [shape]
  {:signature "scale my bread recipe for a bigger batch" :reasoning "a baking recipe at a larger batch"
   :ranking [{:document-metadata {:granularity :tree-class :target-id shape}}]})


(defn- ids [families] (mapv :id families))

(defmacro ^:private counting-calls
  "Run `body` with the library's expand, search, fuse and get-concept-by-uri counted; `calls` is
   an atom of {fn-name n}."
  [[calls] & body]
  `(let [~calls (atom {})
         counted# (fn [k# f#] (fn [& args#] (swap! ~calls update k# (fnil inc 0)) (apply f# args#)))]
     (with-redefs [lib/expand (counted# :expand lib/expand)
                   lib/search (counted# :search lib/search)
                   lib/fuse (counted# :fuse lib/fuse)
                   lib/get-concept-by-uri (counted# :get-concept-by-uri lib/get-concept-by-uri)]
       ~@body)))

(deftest nearest-families-is-one-library-search
  (with-ctx [ctx]
    (let [{:keys [shape recipe marathon chess]} (families-fixture! ctx)
          q (query shape)]
      (testing "a ranking with seeds and a family index: one search, no expand, no fuse, no point read"
        (counting-calls [calls]
          (is (= [recipe marathon chess] (ids (logic/nearest-families ctx q))))
          (is (= {:search 1} @calls))))
      (testing "a proposed family among the results costs no point read"
        (counting-calls [calls]
          (is (= [recipe marathon chess] (ids (logic/nearest-families ctx (assoc q :proposed chess)))))
          (is (= {:search 1} @calls))))
      (testing "a proposed family cut by the bound costs its one point read"
        (counting-calls [calls]
          (is (= [chess recipe] (ids (logic/nearest-families (assoc ctx :merge-candidate-count 2)
                                                             (assoc q :proposed chess)))))
          (is (= {:search 1 :get-concept-by-uri 1} @calls))))
      (testing "a proposed family beyond the results costs its one point read"
        (let [far (random-uuid)]
          (mint! ctx (random-uuid) far "far-family" "unrelated")
          (counting-calls [calls]
            (is (= far (first (ids (logic/nearest-families (assoc ctx :merge-candidate-count 2)
                                                              (assoc q :proposed far :ranking []))))))
            (is (<= (:search @calls) 1))
            (is (<= (:get-concept-by-uri @calls 0) 1))
            (is (nil? (:expand @calls)))
            (is (nil? (:fuse @calls)))))))))

