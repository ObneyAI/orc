;; E18 probe: read costs on a learning-ontology-shaped graph (targets with claims), no read cache.
(require '[ai.obney.ontology.interface :as o]
         '[ai.obney.grain.event-store-v3.interface :as es]
         'ai.obney.grain.event-store-sqlite-v3.interface)
(defn ok! [r] (when (:cognitect.anomalies/category r) (throw (ex-info "failed" r))) r)
(defn now-ms [] (/ (System/nanoTime) 1e6))
(defn timed [f] (let [t (now-ms) r (f)] [(- (now-ms) t) r]))
(defn median [xs] (nth (sort xs) (quot (count xs) 2)))
(defn measure [f] (f) (median (repeatedly 5 #(first (timed f)))))
(defn open [backend]
  (let [file (when (= backend :sqlite) (.toFile (java.nio.file.Files/createTempFile "e18-" ".sqlite" (make-array java.nio.file.attribute.FileAttribute 0))))]
    {:file file
     :ctx {:event-store (es/start {:conn (if file {:type :sqlite :database-file (.getAbsolutePath file)} {:type :in-memory}) :event-pubsub nil :logger nil})
           :tenant-id (random-uuid)}}))
(def claims-per-target 4)
(defn build! [ctx targets]
  (let [oid (:ontology-id (ok! (o/create-ontology! ctx {:name "Learning" :scope :learning :base-uri "urn:l:"})))]
    (ok! (o/declare-class! ctx oid {:class "Target"}))
    (ok! (o/declare-class! ctx oid {:class "Claim"}))
    (ok! (o/register-predicate! ctx oid {:predicate "urn:l:hasClaim" :policy {}}))
    (doseq [batch (partition-all 200 (range targets))]
      (ok! (o/import-contribution!
            ctx oid
            {:contribution-id (random-uuid) :expected-revision (o/get-revision ctx oid)
             :source {:source-id (random-uuid) :content-hash (str (first batch))}
             :concepts (vec (mapcat (fn [t] (cons {:uri (str "urn:l:t" t) :label (str "Target " t) :description "a target" :entity-type "Target"}
                                                  (for [c (range claims-per-target)]
                                                    {:uri (str "urn:l:t" t "c" c) :label (str "Claim " c " of " t) :description "a claim" :entity-type "Claim"
                                                     :attributes {:support 1 :episodes [(str "e" c)]}})))
                                    batch))
             :relationships (vec (for [t batch c (range claims-per-target)]
                                   {:source-uri (str "urn:l:t" t) :predicate "urn:l:hasClaim" :target-uri (str "urn:l:t" t "c" c)}))})))
    oid))
(defn run [backend targets]
  (let [{:keys [ctx file]} (open backend)]
    (try
      (let [[build-ms oid] (timed #(build! ctx targets))
            t (str "urn:l:t" (quot targets 2))
            concepts (* targets (inc claims-per-target))
            row {:backend backend :concepts concepts :build-s (/ build-ms 1000.0)
                 :get-concept-by-uri (measure #(o/get-concept-by-uri ctx oid t))
                 :claims-of-target (measure #(o/get-relationships ctx oid {:concept t :property "urn:l:hasClaim" :direction :outgoing}))
                 :neighbours (measure #(o/neighbours ctx oid {:concept t :properties ["urn:l:hasClaim"]}))
                 :concepts-of-class (measure #(o/get-concepts ctx {:ontology-id oid :class "Claim"}))
                 :create-concept (measure #(o/create-concept! ctx oid {:uri (str "urn:l:new" (random-uuid)) :label "New" :description "new" :entity-type "Claim"}))}]
        (assert (= claims-per-target (count (o/get-relationships ctx oid {:concept t :property "urn:l:hasClaim" :direction :outgoing}))))
        (println (pr-str row)) (flush) row)
      (finally (es/stop (:event-store ctx))
               (when file (doseq [s ["" "-wal" "-shm"]] (.delete (java.io.File. (str (.getAbsolutePath file) s)))))))))
(doseq [backend [:in-memory :sqlite] targets [800 4000 8000]] (run backend targets))
(shutdown-agents) (System/exit 0)
