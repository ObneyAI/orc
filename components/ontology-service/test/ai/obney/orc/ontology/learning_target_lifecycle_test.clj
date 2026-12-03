(ns ai.obney.orc.ontology.learning-target-lifecycle-test
  "ORC merges and deletes its own description targets, each in one commit with the library's
   lifecycle operation. A merged target's claims become the survivor's, after the survivor's
   own, and the survivor's description is re-assembled from them; a deleted target takes every
   claim it holds. Claim-set versions advance, so a decision based on either claim set is
   refused, histories stay append-only, and the description index follows. Derived from
   LearningOntology.MergedTargetCarriesItsClaims and DeletedTargetTakesItsClaims and the rules
   MergeDescriptionTargets and DeleteDescriptionTarget."
  (:require [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.test-support.legacy-history :as legacy-history]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.ontology.interface :as lib]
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
            [clojure.test :refer [deftest is testing]]))

(def ^:private category :cognitect.anomalies/category)

(def ^:private vocabulary
  ["invoices" "ledger" "reconcile" "payments" "duplicate" "marathon" "training"])

(defn- word-rows
  "One one-hot row per vocabulary word the text holds, or a single zero row."
  [text]
  (let [words (set (re-seq #"[a-z]+" (str/lower-case (str text))))
        rows (keep (fn [w] (when (words w) (float-array (map #(if (= w %) 1.0 0.0) vocabulary)))) vocabulary)]
    (if (seq rows) (vec rows) [(float-array (count vocabulary))])))

(defn- word-model
  "A late-interaction model over the fixed vocabulary: MaxSim counts the query's vocabulary
   words a passage holds. Each text is one passage."
  []
  (reify li/LateInteractionModel
    (model-id [_] "fixture-word-rows")
    (encode-documents [_ texts]
      (mapv (fn [t] (let [rows (word-rows t)] [{:rows rows :skip (boolean-array (count rows))}])) texts))
    (encode-query [_ text] {:rows (word-rows text)})))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-target-lifecycle-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :ontology/store-id (random-uuid)
     :ontology/index-store (index-store/directory-index-store
                            (.toFile (java.nio.file.Files/createTempDirectory
                                      "learning-target-lifecycle-" (make-array java.nio.file.attribute.FileAttribute 0))))
     :ontology/indexes {ontology/description-index-id (ontology/description-index-definition (word-model))}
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

(defn- command-of [ctx name params]
  (assoc ctx :command (merge {:command/name name :command/id (random-uuid) :command/timestamp (time/now)} params)))

(defn- command [ctx name params]
  (cp/process-command (command-of ctx name params)))

(defn- ok! [result]
  (is (not (category result)) (pr-str result))
  result)

(defn- claim-deltas [ctx target deltas]
  (command ctx :living-description/record-claim-deltas
           {:granularity :tree-class :target-identifier target :deltas deltas :evidence-event-count 0
            :claim-set-version (ontology/get-claim-set-version ctx :tree-class target)}))

(defn- claim!
  "Add one capability claim to a tree class, as a classification's signature does."
  [ctx target content]
  (ok! (claim-deltas ctx target [{:operation :add :kind :capability :content content
                                  :context-guard nil :recommendation nil :episodes []
                                  :from-legacy-corpus false :evidence-basis :classification-signature}])))

(defn- ground-episode!
  "A judged turn, so a delta citing it is grounded."
  [ctx [sheet-id tick-id]]
  (ok! (command ctx :evaluation/record-judge-score
                {:sheet-id sheet-id :node-id (random-uuid) :tick-id tick-id :judge-name "coding-outcome"
                 :judge-config {} :score 0.8 :dimensions []
                 :feedback (str "The turn applied the edit to src/util.clj and the verification command "
                                "exited 0, so the assessment is grounded in the observed diff and output.")})))

(defn- retire!
  "Contradict a claim, on judged turns, until it retires."
  [ctx target claim-id]
  (loop [guard 0]
    (when (and (< guard 10) (some #(= claim-id (:claim-id %)) (ontology/get-claims ctx :tree-class target)))
      (let [episode [(random-uuid) (random-uuid)]]
        (ground-episode! ctx episode)
        (ok! (claim-deltas ctx target [{:operation :contradict :target-claim claim-id :kind :capability
                                        :content "contradicted" :episodes [episode] :from-legacy-corpus false}]))
        (recur (inc guard))))))

(defn- whole-node-type-body [summary]
  {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
   :avoid-when ["unrelated"] :summary summary :version 1 :consolidated-from-event-count 0})

(defn- merge! [ctx granularity source survivor]
  (command ctx :living-description/merge-targets
           {:granularity granularity :source-identifier source :survivor-identifier survivor}))

(defn- delete! [ctx granularity target]
  (command ctx :living-description/delete-target {:granularity granularity :target-identifier target}))

(defn- concept [ctx uri]
  (lib/get-concept-by-uri ctx learning/learning-ontology-id uri))

(defn- target-concept [ctx granularity id]
  (concept ctx (logic/learning-target-uri granularity id)))

(defn- claim-concept [ctx claim]
  (concept ctx (logic/learning-claim-uri (:claim-id claim))))

(def ^:private claim-predicates
  (conj (set (vals learning/claim-properties)) learning/description-claim-property))

(defn- claim-holders
  "The URIs of the targets that link to a claim by a description-claim relationship."
  [ctx claim]
  (into [] (comp (filter #(contains? claim-predicates (:predicate %))) (map :source-uri))
        (lib/get-relationships ctx learning/learning-ontology-id
                               {:concept (logic/learning-claim-uri (:claim-id claim)) :direction :incoming})))

(defn- domain-events [ctx]
  (into [] (remove (comp #{:grain/tx} :event/type)) (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx)})))

(defn- recalled
  "The identifiers of the targets a description search recalls, best first, as UUIDs."
  [ctx query]
  (mapv #(parse-uuid (str (get-in % [:document-metadata :target-id])))
        (queries/recall-descriptions ctx {:query query :k 5})))

(deftest a-merged-targets-claims-become-the-survivors-and-its-description-is-re-assembled
  (with-ctx [ctx]
    (let [source (random-uuid) survivor (random-uuid)]
      (claim! ctx survivor "Post supplier invoices to the ledger.")
      (claim! ctx source "Reconcile payments against a bank statement.")
      (claim! ctx source "Flag duplicate payments.")
      (let [survivor-before (ontology/get-description ctx :tree-class survivor)
            survivor-claims (ontology/get-claims ctx :tree-class survivor)
            source-claims (ontology/get-claims ctx :tree-class source)
            source-history (ontology/get-description-history ctx :tree-class source)
            versions-before (mapv #(ontology/get-claim-set-version ctx :tree-class %) [source survivor])]
        (ok! (merge! ctx :tree-class source survivor))
        (testing "the merged target is gone, with no description and no claims"
          (is (nil? (target-concept ctx :tree-class source)))
          (is (nil? (ontology/get-description ctx :tree-class source)))
          (is (= [] (ontology/get-claims ctx :tree-class source))))
        (testing "its claims are the survivor's, after the survivor's own, each linked from the survivor alone"
          (let [claims (ontology/get-claims ctx :tree-class survivor)]
            (is (= (vec (concat survivor-claims source-claims)) claims))
            (doseq [claim claims]
              (is (= [(logic/learning-target-uri :tree-class survivor)] (claim-holders ctx claim))))))
        (testing "the survivor's description is re-assembled from its claims, keeping its place in the graph"
          (is (= (logic/assemble-body (ontology/get-claims ctx :tree-class survivor) survivor-before
                                      (:consolidated-from-event-count survivor-before))
                 (ontology/get-description ctx :tree-class survivor))))
        (testing "both claim-set versions advance; the survivor's history gains the new version; the merged target's is kept"
          (is (= (mapv inc versions-before)
                 (mapv #(ontology/get-claim-set-version ctx :tree-class %) [source survivor])))
          (is (= (ontology/get-description ctx :tree-class survivor)
                 (:body (peek (ontology/get-description-history ctx :tree-class survivor)))))
          (is (= source-history (ontology/get-description-history ctx :tree-class source))))))))

(deftest a-merge-keeps-every-retired-claim-and-orcs-fold-agrees-with-the-library
  (with-ctx [ctx]
    (let [source (random-uuid) survivor (random-uuid)
          retire-second! (fn [target] (retire! ctx target (:claim-id (second (ontology/get-claims ctx :tree-class target)))))]
      (claim! ctx survivor "Post supplier invoices to the ledger.")
      (claim! ctx survivor "Flag duplicate invoices.")
      (retire-second! survivor)
      (claim! ctx source "Reconcile payments against a bank statement.")
      (claim! ctx source "Flag duplicate payments.")
      (retire-second! source)
      (let [retired-before (mapv #(mapv (comp :claim-id :claim) (ontology/get-retired-claims ctx :tree-class %))
                                 [survivor source])]
        (is (= [1 1] (mapv count retired-before)) "each target holds one retired claim")
        (ok! (merge! ctx :tree-class source survivor))
        (testing "the survivor holds both retired claims, its own first"
          (is (= (into [] cat retired-before)
                 (mapv (comp :claim-id :claim) (ontology/get-retired-claims ctx :tree-class survivor)))))
        (testing "ORC's fold, which later decisions and a replay build on, holds what the library holds"
          (is (= (ontology/get-claims ctx :tree-class survivor) (read-models/get-claims ctx :tree-class survivor)))
          (is (= (ontology/get-retired-claims ctx :tree-class survivor)
                 (read-models/get-retired-claims ctx :tree-class survivor)))
          (is (= (ontology/get-description ctx :tree-class survivor)
                 (read-models/get-description ctx :tree-class survivor))))))))

(deftest a-claim-decision-after-a-merge-builds-on-the-merged-claims
  (with-ctx [ctx]
    (let [source (random-uuid) survivor (random-uuid)]
      (claim! ctx survivor "Post supplier invoices to the ledger.")
      (claim! ctx source "Reconcile payments against a bank statement.")
      (ok! (merge! ctx :tree-class source survivor))
      (let [merged (ontology/get-claims ctx :tree-class survivor)
            merged-body (ontology/get-description ctx :tree-class survivor)]
        (claim! ctx survivor "Flag duplicate payments.")
        (let [claims (ontology/get-claims ctx :tree-class survivor)]
          (is (= (mapv :claim-id merged) (mapv :claim-id (butlast claims))))
          (is (= "Flag duplicate payments." (:content (last claims))))
          (is (= (logic/assemble-body claims merged-body 0)
                 (ontology/get-description ctx :tree-class survivor))))))))

(deftest a-decision-based-on-a-claim-set-before-a-merge-is-refused
  (with-ctx [ctx]
    (let [source (random-uuid) survivor (random-uuid)
          delta {:operation :add :kind :capability :content "A late claim." :context-guard nil :recommendation nil
                 :episodes [] :from-legacy-corpus false :evidence-basis :classification-signature}]
      (claim! ctx survivor "Post supplier invoices to the ledger.")
      (claim! ctx source "Reconcile payments against a bank statement.")
      (let [stale (into {} (map (fn [t] [t (ontology/get-claim-set-version ctx :tree-class t)])) [source survivor])]
        (ok! (merge! ctx :tree-class source survivor))
        (doseq [[target version] stale]
          (let [result (command ctx :living-description/record-claim-deltas
                                {:granularity :tree-class :target-identifier target :deltas [delta]
                                 :evidence-event-count 0 :claim-set-version version})]
            (is (= :stale-claim-set (get-in result [:ontology/refused :reason])) (pr-str result))))
        (testing "the merged-away identifier can be described again, as a new target"
          (claim! ctx source "Plan a marathon training block.")
          (is (= ["Plan a marathon training block."] (mapv :content (ontology/get-claims ctx :tree-class source))))
          (is (some? (target-concept ctx :tree-class source))))))))

(deftest a-claim-decision-between-a-merges-read-and-its-append-makes-it-conflict
  (doseq [concurrent-on [:source :survivor]]
    (testing (str "a concurrent claim on the " (name concurrent-on))
      (with-ctx [ctx]
        (let [ids {:source (random-uuid) :survivor (random-uuid)}]
          (claim! ctx (:survivor ids) "Post supplier invoices to the ledger.")
          (claim! ctx (:source ids) "Reconcile payments against a bank statement.")
          (let [result ((:handler-fn (get (cp/global-command-registry) :living-description/merge-targets))
                        (command-of ctx :living-description/merge-targets
                                    {:granularity :tree-class :source-identifier (:source ids)
                                     :survivor-identifier (:survivor ids)}))]
            (is (not (category result)) (pr-str result))
            (claim! ctx (get ids concurrent-on) "A concurrent claim.")
            (is (= :cognitect.anomalies/conflict
                   (category (es/append (:event-store ctx)
                                        {:tenant-id (:tenant-id ctx)
                                         :events (vec (:command-result/events result))
                                         :cas (:command-result/cas result)}))))))))))

(deftest the-description-index-follows-a-merge
  (with-ctx [ctx]
    (let [source (random-uuid) survivor (random-uuid)]
      (claim! ctx survivor "Post supplier invoices to the ledger.")
      (claim! ctx source "Reconcile payments against a bank statement.")
      (is (= source (first (recalled ctx "reconcile payments"))))
      (ok! (merge! ctx :tree-class source survivor))
      (is (= survivor (first (recalled ctx "reconcile payments"))))
      (is (not-any? #{source} (recalled ctx "reconcile payments"))))))

(deftest merged-wholesale-targets-keep-the-survivors-body
  (with-ctx [ctx]
    (legacy-history/append-whole-bodies! ctx [[:node-type :fixture-source (whole-node-type-body "Posts supplier invoices.")]
                                              [:node-type :fixture-survivor (whole-node-type-body "Reconciles payments.")]])
    (ok! (ontology/cut-over! ctx))
    (let [survivor-body (ontology/get-description ctx :node-type :fixture-survivor)]
      (ok! (merge! ctx :node-type :fixture-source :fixture-survivor))
      (is (= survivor-body (ontology/get-description ctx :node-type :fixture-survivor)))
      (is (= [] (ontology/get-claims ctx :node-type :fixture-survivor)))
      (is (nil? (target-concept ctx :node-type :fixture-source)))
      (is (nil? (ontology/get-description ctx :node-type :fixture-source))))))

(deftest a-deleted-target-takes-every-claim-it-holds
  (with-ctx [ctx]
    (let [target (random-uuid)]
      (claim! ctx target "Reconcile payments against a bank statement.")
      (claim! ctx target "Flag duplicate payments.")
      (retire! ctx target (:claim-id (second (ontology/get-claims ctx :tree-class target))))
      (let [live (ontology/get-claims ctx :tree-class target)
            retired (mapv :claim (ontology/get-retired-claims ctx :tree-class target))
            version (ontology/get-claim-set-version ctx :tree-class target)
            history (ontology/get-description-history ctx :tree-class target)]
        (is (= [1 1] [(count live) (count retired)]) "the target holds a live and a retired claim")
        (ok! (delete! ctx :tree-class target))
        (testing "the target and every claim it held are gone"
          (is (nil? (target-concept ctx :tree-class target)))
          (doseq [claim (concat live retired)] (is (nil? (claim-concept ctx claim)) (:claim-id claim)))
          (is (nil? (ontology/get-description ctx :tree-class target)))
          (is (= [] (ontology/get-claims ctx :tree-class target)))
          (is (= [] (ontology/get-retired-claims ctx :tree-class target))))
        (testing "its claim-set version advances, its history is kept and the index no longer finds it"
          (is (= (inc version) (ontology/get-claim-set-version ctx :tree-class target)))
          (is (= history (ontology/get-description-history ctx :tree-class target)))
          (is (not-any? #{target} (recalled ctx "reconcile payments"))))
        (testing "the identifier can be described again, as a new target"
          (claim! ctx target "Plan a marathon training block.")
          (is (= ["Plan a marathon training block."] (mapv :content (ontology/get-claims ctx :tree-class target)))))))))

(deftest a-library-delete-of-a-target-that-holds-claims-is-rejected
  (with-ctx [ctx]
    (let [target (random-uuid)]
      (claim! ctx target "Reconcile payments against a bank statement.")
      (let [result (lib/delete-concept! ctx learning/learning-ontology-id
                                        (:concept-id (target-concept ctx :tree-class target)) {})]
        (is (= :cognitect.anomalies/incorrect (category result)) (pr-str result))
        (is (some? (target-concept ctx :tree-class target)))
        (is (= 1 (count (ontology/get-claims ctx :tree-class target))))))))

(deftest an-impossible-merge-or-delete-records-nothing
  (with-ctx [ctx]
    (let [present (random-uuid) absent (random-uuid)]
      (claim! ctx present "Reconcile payments against a bank statement.")
      (let [before (count (domain-events ctx))]
        (is (= :cognitect.anomalies/incorrect (category (merge! ctx :tree-class present present)))
            "a target cannot merge into itself")
        (is (= :cognitect.anomalies/not-found (category (merge! ctx :tree-class absent present))))
        (is (= :cognitect.anomalies/not-found (category (merge! ctx :tree-class present absent))))
        (is (= :cognitect.anomalies/not-found (category (delete! ctx :tree-class absent))))
        (is (= before (count (domain-events ctx))))
        (is (= 1 (count (ontology/get-claims ctx :tree-class present))))))))

(deftest a-target-named-otherwise-than-its-history-names-it-is-refused
  (testing "a tree class recorded under its UUID, named by the UUID's text, is refused, and nothing is recorded"
    (with-ctx [ctx]
      (let [source (random-uuid) survivor (random-uuid)]
        (claim! ctx survivor "Post supplier invoices to the ledger.")
        (claim! ctx source "Reconcile payments against a bank statement.")
        (let [before (count (domain-events ctx))
              claims (mapv #(ontology/get-claims ctx :tree-class %) [source survivor])
              bodies (mapv #(ontology/get-description ctx :tree-class %) [source survivor])]
          (is (= :cognitect.anomalies/incorrect (category (merge! ctx :tree-class (str source) survivor))))
          (is (= :cognitect.anomalies/incorrect (category (merge! ctx :tree-class source (str survivor)))))
          (is (= :cognitect.anomalies/incorrect (category (delete! ctx :tree-class (str source)))))
          (is (= before (count (domain-events ctx))))
          (is (= claims (mapv #(ontology/get-claims ctx :tree-class %) [source survivor])))
          (is (= bodies (mapv #(ontology/get-description ctx :tree-class %) [source survivor]))))))))

(deftest an-impossible-merge-or-delete-on-a-new-tenant-records-nothing
  (with-ctx [ctx]
    (is (= :cognitect.anomalies/not-found (category (merge! ctx :tree-class (random-uuid) (random-uuid)))))
    (is (= :cognitect.anomalies/not-found (category (delete! ctx :tree-class (random-uuid)))))
    (is (= [] (domain-events ctx)) "not even the learning ontology is created")))
