(ns ai.obney.orc.ontology.o10-minted-behaviours-retrievable-test
  "O10: a behaviour an agent mints through the sandbox's `mint-behavior!` is found by a
   description search at the `:behavioral-subtree` granularity, with the row a behavioural
   description has always had: granularity `:behavioral-subtree` in its document metadata."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is testing]]))

(def ^:private encoder (delay (colbert/encoder {})))

(defn- indexed-ctx []
  (parity/fresh-ctx
   {:ontology/store-id (parity/id 2)
    :ontology/index-store (index-store/directory-index-store
                           (.toFile (java.nio.file.Files/createTempDirectory
                                     "o10-" (make-array java.nio.file.attribute.FileAttribute 0))))
    :ontology/indexes {ontology/description-index-id
                       (ontology/description-index-definition
                        (colbert/model @encoder ontology/description-model-settings))}
    :domain-penalty-model (colbert/model @encoder ontology/domain-penalty-model-settings)}))

(defmacro ^:private with-ctx [[sym form] & body]
  `(let [~sym ~form] (try ~@body (finally (parity/stop-ctx ~sym)))))

(def ^:private summary "Reconciles a bank statement against the ledger and flags unmatched payments.")

(defn- body []
  {:capabilities ["a capability"] :strengths [] :weaknesses []
   :representative-uses ["a use"] :avoid-when ["the task is unrelated"]
   :summary summary :version 1 :consolidated-from-event-count 0})

(defn- mint!
  "What the sandbox's `mint-behavior!` sends: the command and the body it builds."
  [ctx name extra]
  (let [r (cp/process-command
           (assoc ctx :command (merge {:command/name :classification/mint-behavioral-subtree
                                       :command/id (random-uuid)
                                       :command/timestamp (time/now)
                                       :name name
                                       :body (body)
                                       :provenance :agent-minted
                                       :minted-by-sheet-id (random-uuid)
                                       :minted-by-tick-id (random-uuid)}
                                      extra)))]
    (when (:cognitect.anomalies/category r) (throw (ex-info "mint rejected" {:result r})))
    r))

(defn- found [ctx]
  (ontology/search-descriptions ctx {:query "reconcile bank statement against ledger"
                                     :k 5 :granularity :behavioral-subtree}))

(deftest an-agent-minted-behaviour-is-found-at-the-behavioral-subtree-granularity
  (with-ctx [ctx (indexed-ctx)]
    (mint! ctx "bank-reconciliation" {})
    (let [rows (found ctx)]
      (is (= 1 (count rows)))
      (is (= :behavioral-subtree (-> rows first :document-metadata :granularity))))))

(deftest a-harvested-behaviour-is-found-at-the-behavioral-subtree-granularity
  (with-ctx [ctx (indexed-ctx)]
    (let [class-id (random-uuid)]
      (cp/process-command
       (assoc ctx :command {:command/name :living-description/record-claim-deltas
                            :command/id (random-uuid) :command/timestamp (time/now)
                            :granularity :tree-class :target-identifier class-id
                            :evidence-event-count 0 :claim-set-version 0
                            :deltas [{:operation :add :kind :capability :content summary :episodes []
                                      :from-legacy-corpus true :evidence-basis :legacy-corpus}]}))
      (mint! ctx "harvest-bank-reconciliation"
             {:provenance :harvested :harvested-from-tree-class class-id}))
    (let [rows (found ctx)]
      (is (= 1 (count rows)))
      (is (= :behavioral-subtree (-> rows first :document-metadata :granularity))))))

(deftest a-child-behaviour-minted-under-a-parent-is-found-too
  (with-ctx [ctx (indexed-ctx)]
    (mint! ctx "bank-reconciliation" {})
    (mint! ctx "ledger-reconciliation-variant"
           {:parent-behavior (java.util.UUID/nameUUIDFromBytes (.getBytes "mint:bank-reconciliation:" "UTF-8"))
            :body (assoc (body) :summary "Matches card settlements to ledger entries by amount and date.")})
    (is (= #{:behavioral-subtree}
           (set (map #(-> % :document-metadata :granularity) (found ctx)))))
    (is (= 2 (count (found ctx))))))
