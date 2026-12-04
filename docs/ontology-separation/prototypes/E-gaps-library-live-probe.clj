;; E-gaps library live probe: E5, E12, E16, E20, E21 against a REAL durable store (Grain
;; event-store-sqlite-v3 on a temp file) and the REAL companions (embed-djl MiniLM, colbert).
;; Only public namespaces are used (interface, embedder, index-store, late-interaction, reranker,
;; grain/prepare for the prepared-batch commit used in the concurrency check).
;;
;; Run from the library worktree (models download on first use; nothing in any deps.edn is edited):
;;
;;   cd /Users/darylroberts/Desktop/Code/ontology-orc-support && \
;;   clojure -Sdeps '{:deps {ai.obney/embed-djl {:local/root "companions/embed-djl"}
;;                           ai.obney/colbert {:local/root "companions/colbert"}
;;                           obneyai/grain-event-store-sqlite-v3
;;                           {:git/url "https://github.com/ObneyAI/grain.git"
;;                            :git/sha "dbf5b5229aad09785e40f71e96adf65c90f971d5"
;;                            :deps/root "projects/grain-event-store-sqlite-v3"}}}' \
;;           -M /Users/darylroberts/Desktop/Code/orc-ontology-separation/docs/ontology-separation/prototypes/E-gaps-library-live-probe.clj
;;
;; Scratch files (sqlite files, index directories) go under PROBE_SCRATCH (default: the session
;; scratchpad), never /tmp. Output: `PROBE <experiment> <check> PASS|FAIL <evidence>` lines and a
;; final `PROBE SUMMARY <n-pass>/<n-total>`.
(require '[clojure.string :as str]
         '[clojure.set :as set]
         '[ai.obney.ontology.interface :as o]
         '[ai.obney.ontology.embedder :as embedder]
         '[ai.obney.ontology.index-store :as index-store]
         '[ai.obney.ontology.embed-djl :as djl]
         '[ai.obney.ontology.colbert :as colbert]
         '[ai.obney.ontology.grain :as grain]
         '[ai.obney.grain.event-store-v3.interface :as es]
         'ai.obney.grain.event-store-sqlite-v3.interface)

(def scratch
  (or (System/getenv "PROBE_SCRATCH")
      "/private/tmp/claude-501/-Users-darylroberts-Desktop-Code-orc/83e2b300-64ff-4ff3-9908-1d8838a21f3a/scratchpad/egaps-lib"))
(def run-dir (doto (java.io.File. scratch (str "run-" (random-uuid))) (.mkdirs)))

(def results (atom []))
(defn check! [experiment check pass? evidence]
  (swap! results conj [experiment check (boolean pass?)])
  (println (str "PROBE " experiment " " check " " (if pass? "PASS" "FAIL") " " (pr-str evidence)))
  (flush))

(defn cat-of [r] (:cognitect.anomalies/category r))
(defn msg-of [r] (str (:cognitect.anomalies/message r)))
(defn ok! [r] (when (cat-of r) (throw (ex-info "unexpected anomaly" r))) r)

(defn new-dir [prefix] (doto (java.io.File. run-dir (str prefix "-" (random-uuid))) (.mkdirs)))
(defn open-store []
  (let [f (java.io.File. run-dir (str "store-" (random-uuid) ".sqlite"))]
    (es/start {:conn {:type :sqlite :database-file (.getAbsolutePath f)} :event-pubsub nil :logger nil})))
(defn base-ctx [store] {:event-store store :tenant-id (random-uuid)})
(defn graph-events [ctx]
  (into [] (es/read (:event-store ctx) {:tenant-id (:tenant-id ctx) :types o/graph-event-types})))
(defn event-count [ctx] (count (graph-events ctx)))
(defn mk-graph [ctx name]
  (:ontology-id (ok! (o/create-ontology! ctx {:name name :scope :domain :base-uri (str "urn:" (str/lower-case name) ":")}))))
(defn add! [ctx g uri label desc & {:as extra}]
  (ok! (o/create-concept! ctx g (merge {:uri uri :label label :description desc} extra))))
(defn cid [ctx g uri] (:concept-id (o/get-concept-by-uri ctx g uri)))
(defn link [ctx g s p t] (o/create-relationship! ctx {:source-ontology-id g :source-uri s :target-ontology-id g :target-uri t :predicate p}))
(defn declare! [ctx g class & {:as ax}] (ok! (o/declare-class! ctx g (merge {:class class} ax))))
(defn prop! [ctx g p policy] (ok! (o/register-predicate! ctx g {:predicate p :policy policy})))

(defmacro section [exp & body]
  `(try ~@body
        (catch Throwable t#
          (check! ~exp "section-completed" false {:exception (str t#) :data (pr-str (ex-data t#))}))))

(defn rejected-and-unchanged
  "Runs f; PASS when it is an anomaly (or throws ex-info with a category) and no graph event was appended."
  [ctx exp check f named]
  (let [before (event-count ctx)
        r (try (f) (catch clojure.lang.ExceptionInfo e (merge {:thrown true :cognitect.anomalies/message (ex-message e)} (ex-data e))))
        after (event-count ctx)
        m (msg-of r)]
    (check! exp check (and (cat-of r) (= before after) (every? #(str/includes? (str/lower-case m) (str/lower-case %)) named))
            {:category (cat-of r) :events [before after] :names named :message m})))

;; ----------------------------------------------------------------------------------------------
;; Corpus shared by E5 and E12
(def corpus
  [["urn:t:saw" "Saw" "A hand tool with a toothed blade for cutting wood and timber"]
   ["urn:t:glue" "Glue" "An adhesive substance that bonds wooden surfaces together"]
   ["urn:t:nail" "Nail" "A thin metal pin hammered into wood to fasten boards"]
   ["urn:t:hammer" "Hammer" "A tool with a heavy head for driving nails into wood"]
   ["urn:t:apple" "Apple" "A sweet red fruit that grows on trees"]
   ["urn:t:pear" "Pear" "A soft juicy fruit with a narrow top"]
   ["urn:t:dog" "Dog" "A domestic animal that barks and is kept as a pet"]
   ["urn:t:cat" "Cat" "A small domestic animal that purrs and hunts mice"]
   ["urn:t:oven" "Oven" "A hot enclosed chamber used for baking bread"]
   ["urn:t:loaf" "Loaf" "Baked bread shaped in one piece"]
   ["urn:t:river" "River" "A large natural stream of fresh water flowing to the sea"]
   ["urn:t:lake" "Lake" "A large body of still water surrounded by land"]])
(def queries ["a sticky substance for joining wood" "a tool for cutting timber" "sweet fruit from a tree"
              "a barking pet" "something used for baking bread" "flowing water"])

(defn load-corpus! [ctx g]
  (doseq [[u l d] corpus] (add! ctx g u l d))
  ;; a little graph structure for the graph signal
  (doseq [[s t] [["urn:t:hammer" "urn:t:nail"] ["urn:t:saw" "urn:t:hammer"] ["urn:t:oven" "urn:t:loaf"]]]
    (ok! (link ctx g s "skos:related" t))))

(defn counting-embedder
  "Wraps a real embedder, counting every text it is asked to embed."
  [inner calls]
  (reify embedder/Embedder
    (model-id [_] (embedder/model-id inner))
    (embed-texts [_ texts] (swap! calls + (count texts)) (embedder/embed-texts inner texts))))

(defn with-vectors [ctx root store-id emb]
  (assoc ctx :ontology/store-id store-id
         :ontology/index-store (index-store/directory-index-store root)
         :ontology/indexes {:vectors {:kind :vector :fields [:label :description] :embedder emb}}))

(defn top-k [ctx g q k]
  (let [r (o/search ctx g {:query-text q :signals #{:embedding} :limit k})]
    (when (cat-of r) (throw (ex-info "search failed" r)))
    (mapv (juxt :uri #(some-> (get-in % [:signal-scores :embedding]) (double))) r)))
(defn near? [a b] (and (some? a) (some? b) (< (Math/abs (- (double a) (double b))) 1e-5)))
(defn same-topk? [a b]
  (and (= (map first a) (map first b)) (every? true? (map #(near? (second %1) (second %2)) a b))))

;; ----------------------------------------------------------------------------------------------
;; E5 Embedder
(defn e5! []
  (section "E5"
    (let [store (open-store) ctx0 (base-ctx store)
          root (new-dir "e5-index") store-id (random-uuid)
          m1-id "sentence-transformers/all-MiniLM-L6-v2"
          m2-id "sentence-transformers/all-MiniLM-L12-v2"
          calls1 (atom 0) calls2 (atom 0) calls3 (atom 0)]
      (with-open [d1 ^java.lang.AutoCloseable (djl/embedder {:model-id m1-id})
                  d2 ^java.lang.AutoCloseable (djl/embedder {:model-id m2-id})
                  d3 ^java.lang.AutoCloseable (djl/embedder {:model-id m2-id})]
        (try
          (let [g (mk-graph ctx0 "Shop")
                c1 (with-vectors ctx0 root store-id (counting-embedder d1 calls1))]
            (load-corpus! c1 g)
            ;; auto-embed: the first search catches the index up through the definition
            (let [before (event-count c1)
                  _ (ok! (o/catch-up-index! c1 g :vectors))
                  concept-texts-embedded @calls1
                  r1 (mapv #(top-k c1 g % 3) queries)
                  st1 (o/index-status c1 g :vectors)]
              (check! "E5" "writes-auto-embed-through-index-definition"
                      (and (= (count corpus) (:indexed st1)) (= (count corpus) concept-texts-embedded) (= m1-id (:model st1)))
                      {:indexed (:indexed st1) :model (:model st1) :texts-embedded-by-catch-up concept-texts-embedded :concepts (count corpus) :embedded-incl-queries-after-6-searches @calls1})
              (check! "E5" "m1-top1-sane"
                      (= ["urn:t:glue" "urn:t:saw" "urn:t:apple" "urn:t:dog" "urn:t:oven" "urn:t:river"] (mapv ffirst r1))
                      {:top1 (mapv ffirst r1)})
              (let [late (add! c1 g "urn:t:chisel" "Chisel" "A sharp tool for carving wood")
                    hit (mapv first (top-k c1 g "carving wood with a sharp tool" 3))]
                (check! "E5" "a-write-just-before-a-search-is-found" (some #{"urn:t:chisel"} hit) {:top3 hit}))
              ;; MODEL CHANGE: same store-id, same index directory, same definition id, embedder with a new model id
              (let [events-before (event-count c1) rev-before (o/get-revision c1 g)
                    gen1-status (o/index-status c1 g :vectors)
                    c2 (with-vectors ctx0 root store-id (counting-embedder d2 calls2))
                    st-pre (o/index-status c2 g :vectors)
                    applied (ok! (o/catch-up-index! c2 g :vectors))
                    events-after (event-count c2) rev-after (o/get-revision c2 g)
                    st2 (o/index-status c2 g :vectors)
                    n (inc (count corpus))]
                (check! "E5" "model-change-starts-a-new-index"
                        (and (= 0 (:indexed st-pre)) (nil? (:checkpoint st-pre)) (= m2-id (:model st-pre)))
                        {:m2-before-catch-up st-pre :m1-index (select-keys gen1-status [:indexed :model])})
                (check! "E5" "model-change-appends-no-concept-events"
                        (and (= events-before events-after) (= rev-before rev-after))
                        {:events [events-before events-after] :revision [rev-before rev-after]})
                (check! "E5" "model-change-re-embeds-every-text-once"
                        (and (= n @calls2) (= n (:indexed st2)) (= m2-id (:model st2)))
                        {:texts-embedded @calls2 :indexed (:indexed st2) :applied (:applied applied) :model (:model st2)})
                (check! "E5" "earlier-model-index-untouched"
                        (let [again (o/index-status c1 g :vectors)]
                          (and (= m1-id (:model again)) (= n (:indexed again))))
                        {:m1-status (o/index-status c1 g :vectors)})
                ;; fresh build with m2: new index dir + new store-id, same event store and graph
                (let [c3 (with-vectors ctx0 (new-dir "e5-fresh") (random-uuid) (counting-embedder d3 calls3))
                      rebuilt (mapv #(top-k c2 g % 5) queries)
                      fresh (mapv #(top-k c3 g % 5) queries)
                      m1-all (mapv #(top-k c1 g % 5) queries)]
                  (check! "E5" "rebuilt-topk-equals-fresh-build-topk"
                          (every? true? (map same-topk? rebuilt fresh))
                          {:queries (count queries) :rebuilt-top5 (mapv #(mapv first %) rebuilt) :fresh-top5 (mapv #(mapv first %) fresh)})
                  (check! "E5" "fresh-build-appended-no-events"
                          (= events-before (event-count c3)) {:events (event-count c3)})
                  (check! "E5" "models-differ-in-scores"
                          (not (every? true? (map same-topk? m1-all rebuilt)))
                          {:note "informative: m1 and m2 produce different score vectors" :m1-q1 (first m1-all) :m2-q1 (first rebuilt)})))))
          (finally (es/stop store)))))))

;; ----------------------------------------------------------------------------------------------
;; E12 Signals
(def all-signals [:graph :lexical :embedding :late-interaction])
(defn subsets [xs k]
  (cond (zero? k) [#{}] (empty? xs) []
        :else (into (mapv #(conj % (first xs)) (subsets (rest xs) (dec k))) (subsets (rest xs) k))))

(defn failing-embedder [cause]
  (reify embedder/Embedder
    (model-id [_] "probe-failing") (embed-texts [_ _] (throw cause))))

(defn e12! []
  (section "E12"
    (let [store (open-store) ctx0 (base-ctx store)
          store-id (random-uuid)
          enc (colbert/encoder {})]
      (with-open [d ^java.lang.AutoCloseable (djl/embedder) _e ^java.lang.AutoCloseable enc]
        (try
          (let [m (colbert/model enc {})
                full (assoc ctx0 :ontology/store-id store-id
                            :ontology/index-store (index-store/directory-index-store (new-dir "e12-index"))
                            :ontology/indexes {:vectors {:kind :vector :fields [:label :description] :embedder d}
                                               :passages {:kind :late-interaction :fields [:description] :model m}})
                g (mk-graph full "Shop")
                req {:query-text "a tool for cutting timber" :seed-uris ["urn:t:saw"] :limit 6}
                sig-keys (fn [rs] (into #{} (mapcat (comp keys :signal-scores)) rs))]
            (load-corpus! full g)
            (doseq [k [1 2 3 4] s (subsets all-signals k)]
              (let [r (o/search full g (assoc req :signals s))
                    label (str/join "+" (map name (sort s)))]
                (check! "E12" (str "signals-" (case k 1 "alone-" 2 "pair-" 3 "triple-" 4 "all-") label)
                        (and (nil? (cat-of r)) (seq r) (every? #(set/subset? (set (keys (:signal-scores %))) s) r)
                             (= s (sig-keys r)))
                        {:n (when (sequential? r) (count r)) :top3 (when (sequential? r) (mapv :uri (take 3 r)))
                         :signals-seen (when (sequential? r) (sig-keys r)) :anomaly (when (cat-of r) [(cat-of r) (msg-of r)])})))
            ;; every signal alone ranks the saw first or near the top for a saw query (sanity on content)
            (let [li (o/search full g (assoc req :signals #{:late-interaction}))
                  em (o/search full g (assoc req :signals #{:embedding}))]
              (check! "E12" "late-interaction-and-embedding-rank-saw-first"
                      (and (= "urn:t:saw" (:uri (first li))) (= "urn:t:saw" (:uri (first em))))
                      {:li-top3 (mapv :uri (take 3 li)) :embedding-top3 (mapv :uri (take 3 em))}))
            ;; the default (no :signals) serves every signal the request can serve
            (let [dflt (o/search full g req)]
              (check! "E12" "default-uses-every-servable-signal"
                      (and (nil? (cat-of dflt)) (= (set all-signals) (sig-keys dflt)))
                      {:signals-seen (sig-keys dflt)}))
            ;; a missing companion/index is an anomaly naming the signal
            (let [no-li (update full :ontology/indexes dissoc :passages)
                  no-vec (update full :ontology/indexes dissoc :vectors)
                  none (dissoc full :ontology/indexes)]
              (doseq [[ctx s label] [[no-li :late-interaction "late-interaction index missing"]
                                     [no-vec :embedding "vector index missing"]
                                     [none :embedding "no indexes at all"]
                                     [none :late-interaction "no indexes at all"]]]
                (let [r (o/search ctx g (assoc req :signals #{s}))]
                  (check! "E12" (str "missing-" (name s) " (" label ")")
                          (and (= :cognitect.anomalies/incorrect (cat-of r)) (str/includes? (msg-of r) (name s)))
                          {:category (cat-of r) :message (msg-of r)})))
              (let [r (o/search no-li g (assoc req :signals #{:lexical :late-interaction}))]
                (check! "E12" "missing-late-interaction-beside-servable-signal-still-rejected"
                        (and (= :cognitect.anomalies/incorrect (cat-of r)) (str/includes? (msg-of r) "late-interaction"))
                        {:category (cat-of r) :message (msg-of r)}))
              (let [r (o/search full g {:query-text "saw" :signals #{:graph}})
                    r2 (o/search full g {:seed-uris ["urn:t:saw"] :signals #{:lexical}})]
                (check! "E12" "missing-graph-seed-and-missing-query-text-named"
                        (and (str/includes? (msg-of r) "graph") (str/includes? (msg-of r2) "lexical"))
                        {:graph (msg-of r) :lexical (msg-of r2)})))
            ;; a failing signal
            (let [bad (assoc-in full [:ontology/indexes :vectors]
                                {:kind :vector :fields [:label] :embedder (failing-embedder (ex-info "the embedder is down" {}))})
                  bad (assoc bad :ontology/index-store (index-store/directory-index-store (new-dir "e12-bad")))
                  r (o/search bad g (assoc req :signals (set all-signals)))
                  p (o/search bad g (assoc req :signals (set all-signals) :on-signal-failure :partial))]
              (check! "E12" "failing-embedding-fails-the-search-naming-signal-and-cause"
                      (and (cat-of r) (str/includes? (msg-of r) "embedding") (str/includes? (msg-of r) "the embedder is down"))
                      {:category (cat-of r) :message (msg-of r)})
              (check! "E12" "partial-returns-results-with-per-signal-status"
                      (and (map? p) (nil? (cat-of p)) (seq (:results p))
                           (= :failed (get-in p [:signals :embedding :status]))
                           (every? #(= :ok (get-in p [:signals % :status])) [:graph :lexical :late-interaction])
                           (str/includes? (str (get-in p [:signals :embedding :message])) "the embedder is down"))
                      {:signal-status (update-vals (:signals p) #(select-keys % [:status :message]))
                       :top3 (mapv :uri (take 3 (:results p)))})
              ;; partial with a failing real model too: a late-interaction model that throws
              (let [li-bad (assoc-in full [:ontology/indexes :passages :model]
                                     (reify ai.obney.ontology.late-interaction/LateInteractionModel
                                       (model-id [_] "probe-failing-li")
                                       (encode-query [_ _] (throw (ex-info "li model is down" {})))
                                       (encode-documents [_ _] (throw (ex-info "li model is down" {})))))
                    li-bad (assoc li-bad :ontology/index-store (index-store/directory-index-store (new-dir "e12-bad-li")))
                    r (o/search li-bad g (assoc req :signals #{:lexical :late-interaction}))
                    p (o/search li-bad g (assoc req :signals #{:lexical :late-interaction} :on-signal-failure :partial))]
                (check! "E12" "failing-late-interaction-fails-and-partial-reports"
                        (and (cat-of r) (str/includes? (msg-of r) "late-interaction")
                             (= :failed (get-in p [:signals :late-interaction :status]))
                             (= :ok (get-in p [:signals :lexical :status])))
                        {:message (msg-of r) :status (update-vals (:signals p) :status)})))
            ;; reranking through the colbert reranker companion composes with signals
            (let [rr (colbert/reranker m {:id "colbert" :text :description})
                  r (o/search (assoc full :ontology/rerankers {:colbert rr}) g
                              (assoc req :signals #{:lexical :embedding} :rerank :colbert))]
              (check! "E12" "colbert-reranker-composes-with-signals"
                      (and (nil? (cat-of r)) (seq (filter :rerank-score r)))
                      {:top3 (when (sequential? r) (mapv (juxt :uri :rerank-score) (take 3 r))) :anomaly (when (cat-of r) (msg-of r))})))
          (finally (es/stop store)))))))

;; ----------------------------------------------------------------------------------------------
;; E16 Schema
(defn e16! []
  (section "E16"
    (let [store (open-store) ctx (base-ctx store)]
      (try
        (let [g (mk-graph ctx "Cat")]
          (declare! ctx g "Work") (declare! ctx g "Person" :disjoint-with ["Work"])
          (declare! ctx g "Book" :super-classes ["Work"]) (declare! ctx g "Card")
          (prop! ctx g "cat:hasChapter" {:domain "Book"})
          (declare! ctx g "Chapter" :exactly-once [{:property "cat:hasChapter" :direction :incoming}])
          (declare! ctx g "Accession" :write-once [[:attributes :accession-number]])
          (prop! ctx g "cat:editedBy" {:functional? true})
          (prop! ctx g "cat:seriesEditedBy" {:refines ["cat:editedBy"]})
          (prop! ctx g "cat:holdsCard" {:inverse-functional? true})
          (doseq [[u c] [["urn:novel" "Book"] ["urn:cy" "Person"] ["urn:di" "Person"] ["urn:c1" "Card"] ["urn:b1" "Book"]]]
            (add! ctx g u u (str "d " u) :entity-type c))
          ;; functional
          (ok! (link ctx g "urn:novel" "cat:editedBy" "urn:cy"))
          (rejected-and-unchanged ctx "E16" "functional-second-value-rejected"
                                  #(link ctx g "urn:novel" "cat:editedBy" "urn:di") ["cat:editedBy"])
          (rejected-and-unchanged ctx "E16" "functional-second-value-through-refinement-rejected"
                                  #(link ctx g "urn:novel" "cat:seriesEditedBy" "urn:di") ["cat:editedBy"])
          ;; inverse-functional
          (ok! (link ctx g "urn:cy" "cat:holdsCard" "urn:c1"))
          (rejected-and-unchanged ctx "E16" "inverse-functional-second-subject-rejected"
                                  #(link ctx g "urn:di" "cat:holdsCard" "urn:c1") ["cat:holdsCard"])
          ;; exactly-one
          (rejected-and-unchanged ctx "E16" "exactly-one-missing-relationship-rejected"
                                  #(add! ctx g "urn:lonely" "lonely" "d" :entity-type "Chapter") ["Chapter"])
          (let [with-ch (o/import-contribution!
                         ctx g {:contribution-id (random-uuid) :source {:source-id (random-uuid) :content-hash "x"}
                                :concepts [{:uri "urn:b2" :label "b2" :description "book" :entity-type "Book"}
                                           {:uri "urn:ch" :label "ch" :description "chapter" :entity-type "Chapter"}]
                                :relationships [{:subject "urn:b2" :predicate "cat:hasChapter" :object "urn:ch"}]})]
            (check! "E16" "exactly-one-satisfied-in-one-import-commits" (nil? (cat-of with-ch)) {:result-category (cat-of with-ch)}))
          (rejected-and-unchanged ctx "E16" "exactly-one-second-relationship-rejected"
                                  #(link ctx g "urn:b1" "cat:hasChapter" "urn:ch") ["cat:hasChapter"])
          ;; write-once
          (add! ctx g "urn:vase" "vase" "d" :entity-type "Accession" :attributes {:room "A"})
          (ok! (o/update-concept! ctx g (cid ctx g "urn:vase") {:changes {:attributes {:room "A" :accession-number "1990.1"}}}))
          (rejected-and-unchanged ctx "E16" "write-once-change-rejected"
                                  #(o/update-concept! ctx g (cid ctx g "urn:vase") {:changes {:attributes {:room "A" :accession-number "1990.2"}}})
                                  ["accession-number"])
          (check! "E16" "write-once-value-intact"
                  (= "1990.1" (get-in (o/get-concept-by-uri ctx g "urn:vase") [:attributes :accession-number]))
                  {:value (get-in (o/get-concept-by-uri ctx g "urn:vase") [:attributes :accession-number])})
          ;; refinement read: hasDescriptionClaim -> hasStrength
          (let [g2 (mk-graph ctx "Learn")]
            (declare! ctx g2 "Target") (declare! ctx g2 "Claim")
            (prop! ctx g2 "learn:hasDescriptionClaim" {})
            (prop! ctx g2 "learn:hasStrength" {:refines ["learn:hasDescriptionClaim"]})
            (add! ctx g2 "urn:target" "target" "a target" :entity-type "Target")
            (add! ctx g2 "urn:claim" "claim" "a claim" :entity-type "Claim")
            (ok! (link ctx g2 "urn:target" "learn:hasStrength" "urn:claim"))
            (let [parent (o/get-relationships ctx g2 {:property "learn:hasDescriptionClaim" :concept "urn:target" :direction :outgoing})
                  nb (o/neighbours ctx g2 {:concept "urn:target" :properties ["learn:hasDescriptionClaim"]})
                  child (o/get-relationships ctx g2 {:property "learn:hasStrength" :concept "urn:target" :direction :outgoing})
                  ex (o/expand ctx g2 {:seeds ["urn:target"] :properties ["learn:hasDescriptionClaim"]})]
              (check! "E16" "parent-property-read-returns-subproperty-values"
                      (= [["urn:target" "learn:hasStrength" "urn:claim"]] (mapv (juxt :source-uri :predicate :target-uri) parent))
                      {:parent-read (mapv (juxt :source-uri :predicate :target-uri) parent)})
              (check! "E16" "parent-property-traversal-reaches-subproperty-target"
                      (some #(= "urn:claim" (:uri %)) (if (sequential? nb) nb (:concepts nb)))
                      {:neighbours (pr-str (if (sequential? nb) (mapv :uri nb) nb))})
              (check! "E16" "child-property-read-agrees"
                      (= 1 (count child)) {:child-read (mapv (juxt :source-uri :predicate :target-uri) child)}))))
        (finally (es/stop store))))))

;; ----------------------------------------------------------------------------------------------
;; E20 Identity-stable
(defn e20! []
  (section "E20"
    (let [store (open-store) ctx (base-ctx store)]
      (try
        (let [g (mk-graph ctx "Arch")]
          (declare! ctx g "Landmark" :identity-stable? true)
          (declare! ctx g "Monument" :super-classes ["Landmark"])
          (declare! ctx g "Station" :uri-stable? true)
          (declare! ctx g "Note")
          (doseq [[u c] [["urn:tower" "Landmark"] ["urn:arch" "Monument"] ["urn:sketch" "Note"]
                         ["urn:kgx" "Station"] ["urn:old-kgx" "Station"] ["urn:closed" "Station"] ["urn:note1" "Note"]]]
            (add! ctx g u u (str "d " u) :entity-type c))
          (rejected-and-unchanged ctx "E20" "identity-stable-rename-rejected"
                                  #(o/rename-concept! ctx g (cid ctx g "urn:tower") {:new-uri "urn:spire"}) ["identity"])
          (rejected-and-unchanged ctx "E20" "identity-stable-merge-away-rejected"
                                  #(o/merge-concepts! ctx g (cid ctx g "urn:tower") {:target-concept-id (cid ctx g "urn:sketch")}) ["identity"])
          (rejected-and-unchanged ctx "E20" "identity-stable-delete-rejected"
                                  #(o/delete-concept! ctx g (cid ctx g "urn:tower") {}) ["identity"])
          (rejected-and-unchanged ctx "E20" "identity-stable-subclass-instance-delete-rejected"
                                  #(o/delete-concept! ctx g (cid ctx g "urn:arch") {}) ["identity"])
          (check! "E20" "identity-stable-survives"
                  (and (some? (o/get-concept-by-uri ctx g "urn:tower")) (some? (o/get-concept-by-uri ctx g "urn:arch")))
                  {:tower (some? (o/get-concept-by-uri ctx g "urn:tower"))})
          ;; URI-stable: never renamed, may merge or delete
          (rejected-and-unchanged ctx "E20" "uri-stable-rename-rejected"
                                  #(o/rename-concept! ctx g (cid ctx g "urn:kgx") {:new-uri "urn:kings-cross"}) ["uri"])
          (let [m (o/merge-concepts! ctx g (cid ctx g "urn:old-kgx") {:target-concept-id (cid ctx g "urn:kgx")})]
            (check! "E20" "uri-stable-merge-allowed" (and (nil? (cat-of m)) (nil? (o/get-concept-by-uri ctx g "urn:old-kgx")) (some? (o/get-concept-by-uri ctx g "urn:kgx")))
                    {:category (cat-of m) :message (msg-of m)}))
          (let [d (o/delete-concept! ctx g (cid ctx g "urn:closed") {})]
            (check! "E20" "uri-stable-delete-allowed" (and (nil? (cat-of d)) (nil? (o/get-concept-by-uri ctx g "urn:closed")))
                    {:category (cat-of d) :message (msg-of d)}))
          (let [r (o/rename-concept! ctx g (cid ctx g "urn:note1") {:new-uri "urn:note-one"})]
            (check! "E20" "plain-class-rename-allowed" (and (nil? (cat-of r)) (some? (o/get-concept-by-uri ctx g "urn:note-one")))
                    {:category (cat-of r)})))
        (finally (es/stop store))))))

;; ----------------------------------------------------------------------------------------------
;; E21 Cross-ontology
(defn commit! [ctx prepared]
  (es/append (:event-store ctx) {:tenant-id (:tenant-id ctx)
                                 :events (vec (:command-result/events prepared))
                                 :cas (:command-result/cas prepared)}))
(defn concept-op [g uri] [:create-concept {:ontology-id g :uri uri :label uri :description (str "d " uri) :scope :domain}])

(defn e21! []
  (section "E21"
    (let [store (open-store) ctx (base-ctx store)]
      (try
        (let [ga (mk-graph ctx "Learning") gb (mk-graph ctx "Domain")
              existing-a (add! ctx ga "urn:a:existing" "ex" "ex")
              existing-b (add! ctx gb "urn:b:existing" "ex" "ex")]
          (check! "E21" "two-ontologies-one-tenant-one-sqlite-store"
                  (and (not= ga gb) (= 2 (count (o/list-ontologies ctx))))
                  {:ontologies (mapv #(select-keys % [:name :ontology-id]) (o/list-ontologies ctx))})
          ;; read heads taken before either appends
          (dotimes [round 5]
            (let [pa (grain/prepare ctx [(concept-op ga (str "urn:a:" round))])
                  pb (grain/prepare ctx [(concept-op gb (str "urn:b:" round))])
                  latch (java.util.concurrent.CountDownLatch. 1)
                  fa (future (.await latch) (commit! ctx pa))
                  fb (future (.await latch) (commit! ctx pb))]
              (.countDown latch)
              (let [ra @fa rb @fb]
                (check! "E21" (str "concurrent-writes-to-two-ontologies-both-commit round " round)
                        (and (nil? (cat-of ra)) (nil? (cat-of rb))
                             (some? (o/get-concept-by-uri ctx ga (str "urn:a:" round)))
                             (some? (o/get-concept-by-uri ctx gb (str "urn:b:" round))))
                        {:a (or (cat-of ra) :committed) :b (or (cat-of rb) :committed)}))))
          ;; a schema-changing write in A against a concept write in B
          (let [pa (grain/prepare ctx [[:declare-class {:ontology-id ga :class "NewClass"}]])
                pb (grain/prepare ctx [(concept-op gb "urn:b:after-schema")])
                latch (java.util.concurrent.CountDownLatch. 1)
                fa (future (.await latch) (commit! ctx pa))
                fb (future (.await latch) (commit! ctx pb))]
            (.countDown latch)
            (let [ra @fa rb @fb]
              (check! "E21" "schema-write-in-one-ontology-does-not-block-write-in-other"
                      (and (nil? (cat-of ra)) (nil? (cat-of rb))) {:a (or (cat-of ra) :committed) :b (or (cat-of rb) :committed)})))
          ;; many public-API writes from two threads, one per ontology
          (let [n 40
                fa (future (mapv #(o/create-concept! ctx ga {:uri (str "urn:a:bulk" %) :label "x" :description "x"}) (range n)))
                fb (future (mapv #(o/create-concept! ctx gb {:uri (str "urn:b:bulk" %) :label "x" :description "x"}) (range n)))
                ra @fa rb @fb]
            (check! "E21" "public-api-writers-on-two-threads-all-commit"
                    (and (every? #(nil? (cat-of %)) ra) (every? #(nil? (cat-of %)) rb))
                    {:a-anomalies (count (filter cat-of ra)) :b-anomalies (count (filter cat-of rb)) :each n}))
          ;; control: the same harness DOES conflict on overlapping writes, so a pass above is not a blind spot
          (let [pa (grain/prepare ctx [[:update-concept {:ontology-id ga :concept-id (:concept-id existing-a) :changes {:label "One"}}]])
                pb (grain/prepare ctx [[:update-concept {:ontology-id ga :concept-id (:concept-id existing-a) :changes {:label "Two"}}]])
                latch (java.util.concurrent.CountDownLatch. 1)
                fa (future (.await latch) (commit! ctx pa))
                fb (future (.await latch) (commit! ctx pb))]
            (.countDown latch)
            (let [cats (sort-by str [(cat-of @fa) (cat-of @fb)])]
              (check! "E21" "control-overlapping-writes-in-one-ontology-conflict"
                      (= [nil :cognitect.anomalies/conflict] (vec cats)) {:outcomes (mapv #(or % :committed) cats)})))
          (check! "E21" "revisions-are-per-ontology"
                  (and (pos? (o/get-revision ctx ga)) (pos? (o/get-revision ctx gb)))
                  {:rev-a (o/get-revision ctx ga) :rev-b (o/get-revision ctx gb)}))
        (finally (es/stop store))))))

(doseq [[nm f] [["E16" e16!] ["E20" e20!] ["E21" e21!] ["E5" e5!] ["E12" e12!]]]
  (println (str "PROBE-SECTION " nm " start")) (flush)
  (f))
(let [n (count @results) p (count (filter #(nth % 2) @results))]
  (println (str "PROBE SUMMARY " p "/" n))
  (doseq [[e c ok] @results :when (not ok)] (println (str "PROBE-FAILED " e " " c)))
  (flush)
  (shutdown-agents)
  (System/exit (if (= p n) 0 1)))
