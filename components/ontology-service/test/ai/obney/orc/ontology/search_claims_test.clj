(ns ai.obney.orc.ontology.search-claims-test
  "A claim's text is searchable through the ontology library's claim index, and a search narrows at
   the source by kind, by target or family, and by status before ranking. Runs on the library's
   late-interaction index over the ColBERT companion, with claims recorded through the real claim
   path (`:living-description/record-claim-deltas`). Derived from ClaimsAreSearchable."
  (:require [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.ontology.colbert :as colbert]
            [ai.obney.ontology.index-store :as index-store]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [clojure.test :refer [deftest is testing]]))

(def ^:private encoder (delay (colbert/encoder {})))

(defn- indexed-ctx []
  (parity/fresh-ctx
   {:ontology/store-id (parity/id 2)
    :ontology/index-store (index-store/directory-index-store
                           (.toFile (java.nio.file.Files/createTempDirectory
                                     "search-claims-" (make-array java.nio.file.attribute.FileAttribute 0))))
    :ontology/indexes {ontology/claim-index-id
                       (ontology/claim-index-definition
                        (colbert/model @encoder ontology/description-model-settings))}}))

(defmacro ^:private with-ctx [[sym form] & body]
  `(let [~sym ~form] (try ~@body (finally (parity/stop-ctx ~sym)))))

(defn- decide!
  "One claim decision on a target, at the version the projection holds."
  [ctx target deltas & [granularity]]
  (let [result (cp/process-command
                (assoc ctx :command
                       {:command/name :living-description/record-claim-deltas
                        :command/id (random-uuid) :command/timestamp (time/now)
                        :granularity (or granularity :tree-class) :target-identifier target :evidence-event-count 0
                        :claim-set-version (ontology/get-claim-set-version ctx (or granularity :tree-class) target)
                        :deltas deltas}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "claim decision rejected" {:result result})))
    result))

(defn- add-claim!
  "Add one claim of `kind` with `content` to `target`: a candidate, or validated at creation when
   `:authored`."
  [ctx target kind content & {:keys [authored]}]
  (decide! ctx target [{:operation :add :kind kind :content content :context-guard nil
                        :recommendation nil :episodes [] :from-legacy-corpus false
                        :evidence-basis (if authored :authored :classification-signature)}])
  (:claim-id (first (filter #(= content (:content %)) (ontology/get-claims ctx :tree-class target)))))

(defn- contents [rows] (mapv :content rows))

(deftest a-claim-recorded-before-a-search-is-found-by-it
  (with-ctx [ctx (indexed-ctx)]
    (let [target (parity/id 20)
          claim-id (add-claim! ctx target :strength "Translates a spreadsheet of supplier invoices into ledger entries.")]
      (add-claim! ctx (parity/id 21) :strength "Bakes a sourdough loaf and checks the crumb.")
      (let [[hit :as rows] (ontology/search-claims ctx {:query "translate supplier invoices into ledger entries" :k 1})]
        (is (= 1 (count rows)))
        (is (= claim-id (:claim-id hit)) "the next search finds it, with no rebuild in between")
        (is (= "Translates a spreadsheet of supplier invoices into ledger entries." (:content hit)))
        (is (= :strength (:kind hit)))
        (is (= :tree-class (:granularity hit)))
        (is (= target (:target-id hit)))
        (is (= :candidate (:status hit)))
        (is (= 1 (:rank hit)))
        (is (string? (:matching-passage hit)))
        (is (number? (:support hit)))))))

(defn- claim-id-of [ctx target content]
  (:claim-id (first (filter #(= content (:content %)) (ontology/get-claims ctx :tree-class target)))))

(defn- kinds [rows] (mapv :kind rows))
(defn- ranks [rows] (mapv :rank rows))

(def ^:private invoice-query "supplier invoices translated into ledger entries")

(deftest kind-narrowing-fills-the-top-k-with-that-kind-even-when-other-kinds-rank-higher
  (with-ctx [ctx (indexed-ctx)]
    (let [target (parity/id 20)]
      (doseq [c ["Translates supplier invoices into ledger entries."
                 "Reads supplier invoices and posts ledger entries quickly."
                 "Maps every supplier invoice line to a ledger entry."]]
        (add-claim! ctx target :strength c))
      (doseq [c ["Misreads handwritten notes on a supplier invoice."
                 "Slow on very long ledger exports."]]
        (add-claim! ctx target :weakness c))
      (is (= [:strength :strength] (kinds (ontology/search-claims ctx {:query invoice-query :k 2})))
          "unnarrowed, the strengths rank higher by text")
      (let [rows (ontology/search-claims ctx {:query invoice-query :k 2 :kind :weakness})]
        (is (= [:weakness :weakness] (kinds rows)) "the top k fills with weaknesses")
        (is (= [1 2] (ranks rows)))))))

(deftest a-set-of-kinds-narrows-to-any-of-them
  (with-ctx [ctx (indexed-ctx)]
    (let [target (parity/id 20)]
      (add-claim! ctx target :strength "Translates supplier invoices into ledger entries.")
      (add-claim! ctx target :weakness "Misreads supplier invoices with handwriting.")
      (add-claim! ctx target :capability "Reads supplier invoices and posts ledger entries.")
      (add-claim! ctx target :capability "Maps supplier invoice lines to ledger entries.")
      (let [rows (ontology/search-claims ctx {:query invoice-query :k 5 :kind #{:strength :weakness}})]
        (is (= #{:strength :weakness} (set (kinds rows))) "both kinds, and no capability")
        (is (= 2 (count rows)))
        (is (= [1 2] (ranks rows))))
      (let [rows (ontology/search-claims ctx {:query invoice-query :k 3 :kind #{:capability :weakness}})]
        (is (= #{:capability :weakness} (set (kinds rows))) "no strength, though it ranks first by text")
        (is (= 3 (count rows)) "the top k fills from the named kinds"))
      (testing "an unknown kind in a set throws, naming it"
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #":bogus"
                              (ontology/search-claims ctx {:query invoice-query :kind #{:strength :bogus}})))
        (is (thrown-with-msg? clojure.lang.ExceptionInfo #":bogus"
                              (ontology/search-claims ctx {:query invoice-query :kind :bogus})))))))

(deftest target-narrowing-returns-only-the-named-targets-claims
  (with-ctx [ctx (indexed-ctx)]
    (let [a (parity/id 20) b (parity/id 21) c (parity/id 22)]
      (add-claim! ctx a :strength "Translates supplier invoices into ledger entries.")
      (add-claim! ctx b :strength "Translates supplier invoices into ledger entries accurately.")
      (add-claim! ctx c :strength "Translates supplier invoices into general ledger entries.")
      (add-claim! ctx c :weakness "Needs a second pass on supplier invoices.")
      (testing "one target"
        (let [rows (ontology/search-claims ctx {:query invoice-query :k 5 :targets [[:tree-class b]]})]
          (is (= [b] (mapv :target-id rows)))
          (is (= [1] (ranks rows)))))
      (testing "two targets, with a kind"
        (let [rows (ontology/search-claims ctx {:query invoice-query :k 5 :targets [[:tree-class a] [:tree-class c]]
                                                :kind :strength})]
          (is (= #{a c} (set (map :target-id rows))))
          (is (= [:strength :strength] (kinds rows)))
          (is (= [1 2] (ranks rows))))))))

(deftest family-narrowing-names-the-family-and-the-trees-that-are-its-instances
  (with-ctx [ctx (indexed-ctx)]
    (let [family (parity/id 30) other (parity/id 31) tree "sha-family-tree"]
      (add-claim! ctx family :strength "Translates supplier invoices into ledger entries.")
      (add-claim! ctx other :strength "Translates supplier invoices into ledger entries too.")
      (cp/process-command
       (assoc ctx :command {:command/name :ontology/record-tree-description
                            :command/id (random-uuid) :command/timestamp (time/now)
                            :target-id tree
                            :body {:capabilities [] :strengths [] :weaknesses [] :representative-uses []
                                   :avoid-when [] :summary "An observed tree." :version 1
                                   :consolidated-from-event-count 0 :parent-tree-id family}}))
      (decide! ctx tree [{:operation :add :kind :guard :content "Checks supplier invoices before posting ledger entries."
                          :context-guard nil :recommendation nil :episodes [] :from-legacy-corpus false
                          :evidence-basis :classification-signature}]
               :tree-fingerprint)
      (let [rows (ontology/search-claims ctx {:query invoice-query :k 5 :family family})]
        (is (= #{[:tree-class family] [:tree-fingerprint tree]} (set (map (juxt :granularity :target-id) rows)))
            "the family's own claims and its instances', not another class's")
        (is (= [1 2] (ranks rows)))))))

(deftest status-narrowing-and-retired-claims-are-excluded-by-default
  (with-ctx [ctx (indexed-ctx)]
    (let [target (parity/id 20)]
      (add-claim! ctx target :guard "Never post supplier invoices without a ledger entry." :authored true)
      (add-claim! ctx target :guard "Posts supplier invoices into ledger entries.")
      (add-claim! ctx target :guard "Supplier invoices are posted as ledger entries.")
      (testing "status"
        (is (= [:validated] (mapv :status (ontology/search-claims ctx {:query invoice-query :k 5 :status :validated}))))
        (is (= [:candidate :candidate]
               (mapv :status (ontology/search-claims ctx {:query invoice-query :k 5 :status :candidate})))))
      (testing "a retired claim is excluded by default and included when asked"
        (let [cid (claim-id-of ctx target "Posts supplier invoices into ledger entries.")]
          (dotimes [_ 2]
            (decide! ctx target [{:operation :contradict :kind :guard :target-claim cid
                                  :content "Posts supplier invoices into ledger entries."
                                  :episodes [] :from-legacy-corpus true :evidence-basis :classification-signature}]))
          (is (= 2 (count (ontology/search-claims ctx {:query invoice-query :k 5}))))
          (is (not-any? #(= cid (:claim-id %)) (ontology/search-claims ctx {:query invoice-query :k 5})))
          (let [rows (ontology/search-claims ctx {:query invoice-query :k 5 :include-retired? true})]
            (is (= 3 (count rows)))
            (is (= [cid] (mapv :claim-id (filter :retired? rows))))))))))

(deftest a-changed-claim-is-reflected-on-the-next-search
  (with-ctx [ctx (indexed-ctx)]
    (let [target (parity/id 20)
          cid (add-claim! ctx target :strength "Translates supplier invoices into ledger entries.")]
      (add-claim! ctx target :strength "Bakes a sourdough loaf and checks the crumb.")
      (is (= cid (:claim-id (first (ontology/search-claims ctx {:query invoice-query :k 1})))))
      (decide! ctx target [{:operation :edit :kind :strength :target-claim cid
                            :content "Bakes sourdough loaves for the supplier."
                            :episodes [] :from-legacy-corpus true :evidence-basis :classification-signature}])
      (let [[hit] (ontology/search-claims ctx {:query "sourdough loaves for the supplier" :k 1})]
        (is (= cid (:claim-id hit)))
        (is (= "Bakes sourdough loaves for the supplier." (:content hit)) "the edit is what is found"))
      (is (not-any? #(= "Translates supplier invoices into ledger entries." (:content %))
                    (ontology/search-claims ctx {:query invoice-query :k 5}))
          "the old text is no longer found")
      (dotimes [_ 3]
        (decide! ctx target [{:operation :contradict :kind :strength :target-claim cid :content "x"
                              :episodes [] :from-legacy-corpus true :evidence-basis :classification-signature}]))
      (is (not-any? #(= cid (:claim-id %)) (ontology/search-claims ctx {:query "sourdough loaves" :k 5}))
          "a retired claim leaves the next search"))))

(defn- mint-child! [ctx parent child label]
  (let [result (cp/process-command
                (assoc ctx :command {:command/name :classification/mint-domain-child
                                     :command/id (random-uuid) :command/timestamp (time/now)
                                     :parent-tree-id parent :child-tree-id child :domain-label label
                                     :source-sheet-id (random-uuid) :source-tick-id (random-uuid)
                                     :source-node-id (random-uuid)}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "mint rejected" {:result result})))))

(defn- observe-tree!
  "An observed tree that is an instance of `class`, with a claim."
  [ctx tree class content]
  (cp/process-command
   (assoc ctx :command {:command/name :ontology/record-tree-description
                        :command/id (random-uuid) :command/timestamp (time/now)
                        :target-id tree
                        :body {:capabilities [] :strengths [] :weaknesses [] :representative-uses []
                               :avoid-when [] :summary "An observed tree." :version 1
                               :consolidated-from-event-count 0 :parent-tree-id class}}))
  (decide! ctx tree [{:operation :add :kind :guard :content content :context-guard nil :recommendation nil
                      :episodes [] :from-legacy-corpus false :evidence-basis :classification-signature}]
           :tree-fingerprint))

(defn- counting-store
  "An event store that counts the reads made of it."
  [store calls]
  (reify store-protocol/EventStore
    (start [this] this)
    (stop [this] this)
    (tenants [_] (es/tenants store))
    (append [_ args] (es/append store args))
    (read [_ query] (swap! calls inc) (es/read store query))))

(deftest a-claim-search-checks-the-store-the-same-number-of-times-at-any-claim-count
  (let [calls (atom 0)
        inner (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
        family (parity/id 40)
        tree "sha-bounded-tree"]
    (with-ctx [ctx (assoc (indexed-ctx) :event-store (counting-store inner calls))]
      (try
        (let [add-many! (fn [from to]
                          (doseq [i (range from to)]
                            (add-claim! ctx (parity/id (+ 100 (mod i 4)))
                                        (nth [:strength :weakness :guard :capability] (mod i 4))
                                        (str "Posts supplier invoice number " i " into the ledger."))))
              searches {:plain {:query invoice-query :k 3}
                        :kind {:query invoice-query :k 3 :kind :weakness}
                        :kinds {:query invoice-query :k 3 :kind #{:weakness :guard}}
                        :status {:query invoice-query :k 3 :status :candidate}
                        :target {:query invoice-query :k 3 :targets [[:tree-class (parity/id 101)]]}
                        :family {:query invoice-query :k 3 :family family}}
              cost (fn [options]
                     (ontology/search-claims ctx options)
                     (reset! calls 0)
                     (is (seq (ontology/search-claims ctx options)))
                     @calls)
              measure #(into {} (map (fn [[k o]] [k (cost o)])) searches)]
          (add-claim! ctx family :strength "Translates supplier invoices into ledger entries.")
          (cp/process-command
           (assoc ctx :command {:command/name :ontology/record-tree-description
                                :command/id (random-uuid) :command/timestamp (time/now)
                                :target-id tree
                                :body {:capabilities [] :strengths [] :weaknesses [] :representative-uses []
                                       :avoid-when [] :summary "An observed tree." :version 1
                                       :consolidated-from-event-count 0 :parent-tree-id family}}))
          (mint-child! ctx family (parity/id 41) "invoices")
          (add-claim! ctx (parity/id 41) :strength "Posts supplier invoices into the ledger.")
          (add-many! 0 8)
          (let [small (measure)]
            (mint-child! ctx (parity/id 41) (parity/id 42) "supplier invoices")
            (mint-child! ctx family (parity/id 43) "ledgers")
            (observe-tree! ctx "sha-bounded-sub" (parity/id 42) "Checks supplier invoices.")
            (add-many! 8 80)
            (let [large (measure)]
              (println "store checks per claim search, 9 claims vs 81 claims:" small large)
              (is (= small large) "the same number of store checks at nine claims and at eighty-one"))))
        (finally (es/stop inner))))))

(deftest the-index-processor-keeps-the-claim-index-caught-up
  (with-ctx [ctx (indexed-ctx)]
    (let [available (fn []
                      (let [result (lib/search ctx learning/learning-ontology-id
                                               {:query-text invoice-query :signals #{:late-interaction}
                                                :late-interaction-index ontology/claim-index-id
                                                :freshness :available :limit 5})]
                        (if (:cognitect.anomalies/category result) result (mapv :uri result))))
          handler (:handler-fn (get @tp/processor-registry* :ontology/on-learning-change-catch-up-indexes))
          cid (add-claim! ctx (parity/id 20) :strength "Translates supplier invoices into ledger entries.")]
      (is (= [] (available)) "before delivery the index stands where it was")
      (doseq [event (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types lib/graph-event-types}))]
        (when-let [effect (:result/effect (handler (assoc ctx :event event)))] (effect)))
      (is (= [(str "claim:" cid)] (available))
          "after delivery the claim is indexed, with no search having caught it up"))))

(deftest family-narrowing-reaches-sub-families-transitively-and-their-trees
  (with-ctx [ctx (indexed-ctx)]
    (let [parent (parity/id 50) child (parity/id 51) grandchild (parity/id 52) outside (parity/id 53)]
      (add-claim! ctx parent :strength "Translates supplier invoices into ledger entries.")
      (add-claim! ctx outside :strength "Translates supplier invoices into ledger entries elsewhere.")
      (mint-child! ctx parent child "invoices")
      (mint-child! ctx child grandchild "supplier invoices")
      (add-claim! ctx child :strength "Posts supplier invoices into the ledger.")
      (observe-tree! ctx "sha-sub-family-tree" grandchild "Checks supplier invoices before posting ledger entries.")
      (let [rows (ontology/search-claims ctx {:query invoice-query :k 10 :family parent})]
        (is (= #{[:tree-class parent] [:tree-class child] [:tree-fingerprint "sha-sub-family-tree"]}
               (set (map (juxt :granularity :target-id) rows)))
            "the family, its sub-families and the trees of any of them, not another class")
        (is (= [1 2 3] (ranks rows))))
      (is (= #{[:tree-class child] [:tree-fingerprint "sha-sub-family-tree"]}
             (set (map (juxt :granularity :target-id)
                       (ontology/search-claims ctx {:query invoice-query :k 10 :family child}))))
          "a sub-family's own family is narrower"))))
