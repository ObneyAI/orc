(ns ai.obney.orc.ontology.learning-family-full-description-test
  "The nearest-family search matches a would-be family against each family's full description,
   its birth description and what it has learned since (the tasks that landed on it), on a
   late-interaction index, so a situation like one the family has met finds it even when its
   birth description does not. Derived from DomainFamilyDescribesItselfFromBirth and the
   measured decision recorded in DECISIONS.md ('Found after slice 30c')."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.ontology.late-interaction :as li]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]]))

(def ^:private vocabulary
  ["invoices" "ledger" "reconcile" "payments" "bank" "statement" "recipe" "batch" "marathon" "race"])

(defn- word-rows
  "One row per vocabulary word the text holds (a one-hot row), or a single zero row."
  [text]
  (let [words (set (re-seq #"[a-z]+" (str/lower-case (str text))))
        rows (keep (fn [w] (when (words w) (float-array (map #(if (= w %) 1.0 0.0) vocabulary)))) vocabulary)]
    (if (seq rows) (vec rows) [(float-array (count vocabulary))])))

(defn- word-model
  "A late-interaction model over the fixed vocabulary: MaxSim counts the query's vocabulary words
   that a passage holds. Each text is one passage."
  []
  (reify li/LateInteractionModel
    (model-id [_] "fixture-word-rows")
    (encode-documents [_ texts]
      (mapv (fn [t] (let [rows (word-rows t)] [{:rows rows :skip (boolean-array (count rows))}])) texts))
    (encode-query [_ text] {:rows (word-rows text)})))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-family-full-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :ontology/store-id (random-uuid)
     :ontology/index-store (index-store/directory-index-store
                            (.toFile (java.nio.file.Files/createTempDirectory "learning-family-full-" (make-array java.nio.file.attribute.FileAttribute 0))))
     :ontology/indexes {ontology/family-index-id (ontology/family-index-definition (word-model))}
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx)) (es/stop (:event-store ctx)) (rmp/l1-clear!)
  (doseq [f (reverse (file-seq (java.io.File. ^String (::cache-dir ctx))))] (.delete ^java.io.File f)))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (let [result (cp/process-command (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                                               :command/timestamp (time/now)} params)))]
    (is (not (:cognitect.anomalies/category result)) (pr-str [name result]))
    result))

(defn- mint! [ctx parent child label birth]
  (command! ctx :classification/mint-domain-child
            {:parent-tree-id parent :child-tree-id child :domain-label label :birth-description birth}))

(defn- land!
  "What the convergence capture records when a task lands on a family: its signature as a
   representative use."
  [ctx family signature]
  (command! ctx :living-description/record-claim-deltas
            {:granularity :tree-class :target-identifier family
             :deltas [{:operation :add :kind :representative-use :content signature
                       :context-guard nil :recommendation nil :episodes []
                       :from-legacy-corpus false :evidence-basis :classification-signature}]
             :evidence-event-count 0
             :claim-set-version (ontology/get-claim-set-version ctx :tree-class family)}))

(defn- ids [families] (mapv :id families))

(deftest a-family-is-found-by-what-it-has-learned
  (with-ctx [ctx]
    (let [id #(java.util.UUID/fromString (format "00000000-0000-4000-8000-%012d" %))
          shape (id 90) ledger (id 401) baking (id 402)
          situation {:signature "reconcile the payments against the bank statement"
                     :reasoning "matching payments to a statement" :ranking []}]
      (mint! ctx shape ledger "invoice-ledger" "Translate supplier invoices into ledger entries.")
      (mint! ctx shape baking "recipe-batch" "Scale a recipe batch, and reconcile the oven times.")
      (is (= [baking ledger] (ids (logic/nearest-families ctx situation)))
          "by their birth descriptions alone, the baking family shares a word with the situation and the ledger family none")
      (land! ctx ledger "Reconcile the supplier payments against the bank statement for the month.")
      (is (= [ledger baking] (ids (logic/nearest-families ctx situation)))
          "once a task like it has landed on the ledger family, the situation finds that family first"))))

(deftest the-family-index-covers-the-full-description-of-every-family
  (let [definition (ontology/family-index-definition (word-model))]
    (is (= :late-interaction (:kind definition)))
    (is (= [:description [:attributes :living-description :summary]] (:fields definition)))
    (is (= ["learning:DomainFamily"] (:classes definition)))))
