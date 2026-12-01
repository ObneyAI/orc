(ns ai.obney.orc.ontology.o4-attribution-fixes-test
  "ORC reads the learning ontology through the library's reads where the library already has
   them: a parent's children in a fixed number of reads, the top of a behavior's ancestry in one
   walk, a search hit's family-ness from the hit itself, and a target not yet described from an
   explicit marker. The retired Python-bridge shims leave a search row's shape and values as
   they were."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries :as queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.todo-processors]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.learning-ontology :as learning]
            [ai.obney.orc.ontology.core.logic :as logic]
            [ai.obney.ontology.interface :as lib]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.time.interface :as time]
            [clojure.data.json :as json]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/o4-attribution-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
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

(defn- mint! [ctx parent child label]
  (command! ctx :classification/mint-domain-child
            {:parent-tree-id parent :child-tree-id child :domain-label label}))

(defn- concept [ctx granularity id]
  (lib/get-concept-by-uri ctx lid (logic/learning-target-uri granularity id)))

(defmacro ^:private counting-reads
  "Run `body`, with the library's reads counted, and return `[body-result {:name count}]`."
  [& body]
  `(let [counts# (atom {})
         counted# (fn [k# f#] (fn [& args#] (swap! counts# update k# (fnil inc 0)) (apply f# args#)))]
     (with-redefs [lib/get-concept-by-uri (counted# :point-reads lib/get-concept-by-uri)
                   lib/get-concepts (counted# :concept-reads lib/get-concepts)
                   lib/get-relationships (counted# :relationship-reads lib/get-relationships)
                   lib/ancestors (counted# :ancestor-walks lib/ancestors)]
       (let [result# (do ~@body)]
         [result# @counts#]))))

;; =============================================================================
;; Walk-down children
;; =============================================================================

(defn- children-fixture!
  "A tree class with `n-families` domain families and two observed trees under it."
  [ctx n-families]
  (let [parent (random-uuid)
        families (vec (repeatedly n-families random-uuid))
        fingerprints [(str "sha-" (random-uuid)) (str "sha-" (random-uuid))]]
    (command! ctx :living-description/record-tree-class-description {:target-id parent :body (body "a parent")})
    (doseq [[i f] (map-indexed vector families)] (mint! ctx parent f (str "domain " i)))
    (doseq [fp fingerprints]
      (command! ctx :living-description/record-tree-description
                {:target-id fp :body (body "an observed tree" :parent-tree-id parent)}))
    {:parent parent :families families :fingerprints fingerprints}))

(deftest walk-down-children-are-a-fixed-number-of-library-reads-however-many-there-are
  (with-ctx [ctx]
    (let [few (children-fixture! ctx 1)
          many (children-fixture! ctx 5)
          children (fn [{:keys [parent families fingerprints]}]
                     (counting-reads
                      (let [found (logic/get-narrower-concepts ctx (str "tree-class:" parent))]
                        (is (= (into #{} (map #(str "tree-class:" %)) (concat families fingerprints)) found))
                        found)))
          [_ few-reads] (children few)
          [_ many-reads] (children many)]
      (is (= {:relationship-reads 1 :concept-reads 1} few-reads)
          "one relationship read for the instances and one concept read for the families, no point reads")
      (is (= few-reads many-reads) "the reads do not grow with the number of children"))))

(deftest the-families-of-a-parent-are-read-scoped-to-the-learning-ontology
  (with-ctx [ctx]
    (let [{:keys [parent]} (children-fixture! ctx 3)
          scopes (atom [])
          read lib/get-concepts]
      (with-redefs [lib/get-concepts (fn [c opts] (swap! scopes conj opts) (read c opts))]
        (logic/get-narrower-concepts ctx (str "tree-class:" parent)))
      (is (= 1 (count @scopes)))
      (is (= lid (:ontology-id (first @scopes))) "never a read of the whole tenant"))))

;; =============================================================================
;; The climb to the top behavior
;; =============================================================================

(defn- behavior-chain!
  "Behaviors `n` deep, each the parent of the next, returning their ids root first, and a tree
   class classified on the deepest."
  [ctx n]
  (let [ids (vec (repeatedly n random-uuid))
        class-id (random-uuid)]
    (doseq [[i id] (map-indexed vector ids)]
      (command! ctx :living-description/record-tree-description
                {:target-id id
                 :body (cond-> (body (str "behavior " i) :scope :behavioral-subtree :composes-into [])
                         (pos? i) (assoc :parent-behavior (ids (dec i))))}))
    (command! ctx :classification/assign-task-class
              {:source-sheet-id (random-uuid) :source-tick-id (random-uuid) :source-node-id (random-uuid)
               :assigned-tree-id class-id :confidence 0.95 :top-candidates [] :reasoning "seed"
               :was-fresh-mint? false
               :behavioral-subtrees [{:behavior-id (peek ids) :confidence 0.9 :reasoning "leaf fit"}]})
    {:ids ids :class-id class-id}))

(deftest the-climb-to-the-top-behavior-is-one-ancestor-walk
  (with-ctx [ctx]
    (doseq [depth [2 5]]
      (let [{:keys [ids class-id]} (behavior-chain! ctx depth)
            [top reads] (counting-reads (queries/nearest-abstract-behavior ctx class-id))]
        (is (= (str (first ids)) (str top)) (str "the root of a chain of " depth))
        (is (= {:ancestor-walks 1} reads)
            (str "one walk of the library's ancestors and no point reads, at depth " depth))))))

(deftest a-behavior-classified-on-a-root-anchors-on-the-root
  (with-ctx [ctx]
    (let [{:keys [ids class-id]} (behavior-chain! ctx 1)]
      (is (= (str (first ids)) (str (queries/nearest-abstract-behavior ctx class-id)))))))

(deftest a-classified-behavior-the-ontology-does-not-hold-anchors-on-itself
  (with-ctx [ctx]
    (let [absent (random-uuid) class-id (random-uuid)]
      (command! ctx :classification/assign-task-class
                {:source-sheet-id (random-uuid) :source-tick-id (random-uuid) :source-node-id (random-uuid)
                 :assigned-tree-id class-id :confidence 0.95 :top-candidates [] :reasoning "seed"
                 :was-fresh-mint? false
                 :behavioral-subtrees [{:behavior-id absent :confidence 0.9 :reasoning "fit"}]})
      (is (= (str absent) (str (queries/nearest-abstract-behavior ctx class-id)))
          "a tenant with no learning ontology yet")
      (command! ctx :living-description/record-tree-class-description {:target-id (random-uuid) :body (body "x")})
      (is (= (str absent) (str (queries/nearest-abstract-behavior ctx class-id)))
          "a learning ontology that does not hold the behavior"))))

;; =============================================================================
;; The legacy whole-tenant children read
;; =============================================================================

(deftest only-tree-classes-are-asked-for-their-narrower-concepts
  (testing "the one caller asks about a tree class, whatever kind of identifier it holds"
    (let [asked (atom [])]
      (with-redefs [logic/get-narrower-concepts (fn [_ uri] (swap! asked conj uri) #{})]
        (doseq [id [(random-uuid) "seed:tree:Pipeline" (str (random-uuid))]]
          (#'logic/get-tree-class-children {} id)))
      (is (= 3 (count @asked)))
      (is (every? #(str/starts-with? % "tree-class:") @asked))))
  (testing "no other code asks for narrower concepts"
    (let [callers (->> (file-seq (io/file "components"))
                       (filter #(and (.isFile ^java.io.File %)
                                     (re-find #"/src/.*\.clj$" (.getPath ^java.io.File %))
                                     (str/includes? (slurp %) "get-narrower-concepts")))
                       (map #(.getName ^java.io.File %))
                       sort)]
      (is (= ["interface.clj" "logic.clj"] callers)
          "the capability registration and the one classifier caller are all there is")))
  (testing "a concept that is not a tree class is refused, never read from the whole tenant"
    (with-ctx [ctx]
      (let [[thrown reads] (counting-reads
                            (try (logic/get-narrower-concepts ctx "urn:some-managed-concept") nil
                                 (catch clojure.lang.ExceptionInfo e (ex-message e))))]
        (is (some? thrown))
        (is (empty? reads))))))

;; =============================================================================
;; The per-hit family re-read in description search
;; =============================================================================

(defn- hit [id & {:keys [class label attributes] :or {class (:tree-class learning/learning-target-classes)}}]
  {:uri (logic/learning-target-uri :tree-class id)
   :entity-type class
   :label (or label (str id))
   :attributes (merge {:living-description (body (str "described " id))} attributes)
   :best-passage {:text (str "passage " id)}
   :signal-scores {:late-interaction 0.5}})

(defn- search-ctx []
  (assoc (fresh-ctx) :ontology/indexes {logic/description-index-id :index}))

(deftest description-search-judges-a-hit-from-the-hit-with-no-further-read
  (let [ctx (search-ctx)
        ordinary [(random-uuid) (random-uuid) (random-uuid)]
        family (random-uuid)
        placeholder-family (random-uuid)
        hits (-> (mapv hit ordinary)
                 (conj (hit family :class learning/learning-domain-family-class :label "marathon training plan"))
                 (conj (hit placeholder-family :class learning/learning-domain-family-class
                            :attributes {:described? false})))]
    (try
      (with-redefs [lib/search (fn [& _] hits)]
        (let [[found reads] (counting-reads
                             (queries/search-descriptions
                              ctx {:query "q" :k 10 :granularity #{:tree-fingerprint :tree-class}
                                   :exclude? logic/family-candidate?}))
              ids (into #{} (map #(-> % :document-metadata :target-id)) found)]
          (is (= (into #{(str placeholder-family)} (map str) ordinary) ids)
              "a domain family is excluded; a family-class target not yet described is not one")
          (is (nil? (:point-reads reads)) "no hit is read again")))
      (finally (stop-ctx ctx)))))

(deftest a-hit-whose-record-lacks-its-class-or-label-is-excluded
  (let [ctx (search-ctx)
        no-class (random-uuid) no-label (random-uuid) fine (random-uuid)
        hits [(assoc (hit no-class) :entity-type nil)
              (assoc (hit no-label) :label nil)
              (hit fine)]]
    (try
      (with-redefs [lib/search (fn [& _] hits)]
        (is (= [(str fine)]
               (mapv #(-> % :document-metadata :target-id)
                     (queries/search-descriptions
                      ctx {:query "q" :k 10 :granularity :tree-class :exclude? logic/family-candidate?})))))
      (finally (stop-ctx ctx)))))

(deftest an-injected-family-lookup-still-judges-a-searched-row
  (let [family-by-seam (random-uuid) other (random-uuid)
        ctx (assoc (search-ctx) :domain-family-parent-fn
                   (fn [_ id] (when (= id family-by-seam) {:parent-id nil :domain-label "x"})))]
    (try
      (with-redefs [lib/search (fn [& _] [(hit family-by-seam) (hit other)])]
        (is (= [(str other)]
               (mapv #(-> % :document-metadata :target-id)
                     (queries/search-descriptions
                      ctx {:query "q" :k 10 :granularity :tree-class :exclude? logic/family-candidate?})))))
      (finally (stop-ctx ctx)))))

;; =============================================================================
;; Targets not yet described
;; =============================================================================

(deftest a-placeholder-target-is-marked-and-the-mark-is-cleared-when-it-is-described
  (with-ctx [ctx]
    (let [parent-behavior (str (random-uuid))
          shell (random-uuid)]
      (command! ctx :classification/mint-behavioral-subtree
                {:name "reads a spreadsheet" :parent-behavior parent-behavior
                 :body (body "a minted behavior" :composes-into [shell])
                 :provenance :agent-minted})
      (is (= {:described? false} (:attributes (concept ctx :tree-fingerprint parent-behavior)))
          "a target a link names before any description carries the marker")
      (is (= {:described? false} (:attributes (concept ctx :tree-class shell))))
      (command! ctx :living-description/record-tree-description
                {:target-id parent-behavior
                 :body (body "now described" :scope :behavioral-subtree :composes-into [])})
      (is (not (contains? (:attributes (concept ctx :tree-fingerprint parent-behavior))
                          :described?))
          "the marker is gone once the target has its description"))))

(deftest a-placeholder-becomes-a-family-and-its-readers-follow
  (with-ctx [ctx]
    (let [x (random-uuid) y (random-uuid) child (random-uuid)
          family-ids #(into #{} (map :target-id) (ontology/existing-domain-families ctx))]
      (mint! ctx x child "child domain")
      (is (= {:described? false} (:attributes (concept ctx :tree-class x))))
      (is (nil? (logic/default-domain-family-parent-fn ctx x)) "a placeholder is not a family")
      (is (= #{child} (family-ids)))
      (mint! ctx y x "parent domain")
      (is (= {:parent-id y :domain-label "parent domain"} (logic/default-domain-family-parent-fn ctx x)))
      (is (not (contains? (:attributes (concept ctx :tree-class x)) :described?))
          "a family's label is its description: the marker is cleared")
      (is (= #{child x} (family-ids))))))

(deftest a-concept-is-undescribed-by-its-marker-not-by-its-label
  (let [id (random-uuid)
        uri (logic/learning-target-uri :tree-class id)
        family-concept-id #'logic/family-concept-id]
    (is (= id (family-concept-id {:uri uri :label "marathon" :attributes {}})))
    (is (nil? (family-concept-id {:uri uri :label "marathon" :attributes {:described? false}})))
    (is (nil? (family-concept-id {:uri uri :label "  " :attributes {}})))))

;; =============================================================================
;; The retired Python-bridge shims
;; =============================================================================

(def ^:private row-targets
  [[:node-type :orc/code]
   [:node-instance [(random-uuid) (random-uuid)]]
   [:tree-class (random-uuid)]
   [:tree-fingerprint "sha-fingerprint"]
   [:tree-fingerprint "seed:tree:ChunkedExtraction"]])

(defn- old-row
  "The row the retired pipeline made of `hit`: the metadata through the JSON round trip, then
   the normalization of the Python bridge's result."
  [ctx rank hit]
  (let [[granularity target-id] (logic/learning-target-ref (:uri hit))
        {:keys [document-ids document-metadatas]}
        (logic/build-document-collection
         [{:granularity granularity :target-id target-id
           :body (get-in hit [:attributes :living-description])
           :recorded-at nil}])]
    (logic/normalize-search-result
     {:content (get-in hit [:best-passage :text])
      :score (get-in hit [:signal-scores :late-interaction])
      :rank rank
      :document-id (first document-ids)
      :document-metadata (-> (first document-metadatas)
                             json/write-str
                             (json/read-str :key-fn keyword))})))

(deftest a-search-row-has-the-keys-and-values-it-always-had
  (let [ctx (search-ctx)
        hits (mapv (fn [[granularity id]]
                     {:uri (logic/learning-target-uri granularity id)
                      :entity-type "learning:Target" :label (str id)
                      :attributes {:living-description (body (str "d " id) :strengths [{:confidence 0.5} {:confidence 1}])}
                      :best-passage {:text (str "p " id)} :signal-scores {:late-interaction 1.25}})
                   row-targets)]
    (try
      (with-redefs [lib/search (fn [& _] hits)]
        (let [rows (queries/recall-descriptions ctx {:query "q" :k 10})]
          (is (= (mapv #(old-row ctx (inc %1) %2) (range) hits) rows)
              "each row equals the one the retired pipeline made")
          (is (every? #(= #{:content :score :rank :document-id :document-metadata} (set (keys %))) rows))
          (is (every? #(= #{:granularity :target-id :confidence :last-update} (set (keys (:document-metadata %)))) rows))
          (is (= [:node-type :node-instance :tree-class :tree-fingerprint :tree-fingerprint]
                 (mapv #(-> % :document-metadata :granularity) rows)) "granularity is a keyword")
          (let [[code instance klass fingerprint] rows]
            (is (= "code" (-> code :document-metadata :target-id)) "a keyword is its name, as the JSON round trip wrote it")
            (is (= (mapv str (second (first (filter #(= :node-instance (first %)) row-targets))))
                   (-> instance :document-metadata :target-id)))
            (is (= (str (second (nth row-targets 2))) (-> klass :document-metadata :target-id)))
            (is (= "sha-fingerprint" (-> fingerprint :document-metadata :target-id)))
            (is (= 0.75 (-> code :document-metadata :confidence)))
            (is (= "" (-> code :document-metadata :last-update))))))
      (finally (stop-ctx ctx)))))

(deftest the-bridge-shims-are-gone
  (is (nil? (resolve 'ai.obney.orc.ontology.core.logic/granularity-name)))
  (let [source (slurp "components/ontology-service/src/ai/obney/orc/ontology/core/queries.clj")]
    (is (not (str/includes? source "normalize-search-result")))
    (is (not (str/includes? source "json/write-str")))))
