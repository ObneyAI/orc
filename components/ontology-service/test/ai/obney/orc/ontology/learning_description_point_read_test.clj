(ns ai.obney.orc.ontology.learning-description-point-read-test
  "`get-description` reads only its target: one library point read of the target concept,
   with no relationship read and no claim-concept read. It returns what the target's
   description (`:current`) stands for, as `learning-description` gives it."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.query-processor.interface :as qp]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.ontology.interface]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [clojure.test :refer [deftest is testing]]))

(defn- fresh-ctx []
  (let [cache-dir (str "/tmp/learning-description-point-read-" (random-uuid))]
    (rmp/l1-clear!)
    {:event-store (es/start {:conn {:type :in-memory} :event-pubsub nil :logger nil})
     :cache (kv/start (lmdb/->KV-Store-LMDB {:storage-dir cache-dir :db-name "test" :map-size (* 8 1024 1024 1024)}))
     :tenant-id (random-uuid)
     :command-registry (cp/global-command-registry)
     :query-registry (qp/global-query-registry)
     ::cache-dir cache-dir}))

(defn- stop-ctx [ctx]
  (kv/stop (:cache ctx))
  (es/stop (:event-store ctx))
  (rmp/l1-clear!)
  (let [dir (java.io.File. ^String (::cache-dir ctx))]
    (doseq [f (reverse (file-seq dir))] (.delete f))))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (fresh-ctx)] (try ~@body (finally (stop-ctx ~sym)))))

(defn- command! [ctx name params]
  (let [result (cp/process-command
                (assoc ctx :command (merge {:command/name name :command/id (random-uuid)
                                            :command/timestamp (time/now)}
                                           params)))]
    (assert (not (:cognitect.anomalies/category result)) (pr-str [name result]))
    result))

(defn- seed! [ctx granularity seed]
  (let [result (ontology/record-seed! ctx granularity seed)]
    (is (not (:cognitect.anomalies/category result)) (pr-str result))
    result))

(defn- body [summary]
  {:capabilities ["a capability"] :strengths [] :weaknesses [] :representative-uses ["a use"]
   :avoid-when ["a guard"] :summary summary :version 1 :consolidated-from-event-count 0})

(defn- drive!
  "One target of each kind: claim-backed, wholesale, minimal (a behavior another mint names as
   its parent, which has no description) and a missing one."
  [ctx]
  (let [claimed (random-uuid) wholesale (random-uuid) parent-behavior (str (random-uuid))]
    (command! ctx :living-description/record-claim-deltas
              {:granularity :tree-class :target-identifier claimed :evidence-event-count 0
               :claim-set-version 0
               :deltas [{:operation :add :kind :capability :content "plans a marathon block"
                         :episodes [] :from-legacy-corpus false
                         :evidence-basis :classification-signature}
                        {:operation :add :kind :strength :content "keeps the plan simple"
                         :episodes [] :from-legacy-corpus false
                         :evidence-basis :classification-signature}]})
    (seed! ctx :tree-class
              {:target-id wholesale :body (body "a wholesale body")})
    (command! ctx :classification/mint-behavioral-subtree
              {:name "reads a spreadsheet" :parent-behavior parent-behavior
               :body (body "a minted behavior") :provenance :agent-minted})
    {:claim-backed [:tree-class claimed]
     :wholesale [:tree-class wholesale]
     :minimal [:tree-fingerprint parent-behavior]
     :missing [:tree-class (random-uuid)]}))

(deftest get-description-reads-only-the-target-concept
  (with-ctx [ctx]
    (let [{[granularity target-id] :claim-backed} (drive! ctx)
          calls (atom {:get-concept-by-uri 0 :get-relationships 0 :get-concepts 0})
          real-point ai.obney.ontology.interface/get-concept-by-uri
          real-rels ai.obney.ontology.interface/get-relationships
          real-concepts ai.obney.ontology.interface/get-concepts
          result (with-redefs [ai.obney.ontology.interface/get-concept-by-uri
                               (fn [& args] (swap! calls update :get-concept-by-uri inc) (apply real-point args))
                               ai.obney.ontology.interface/get-relationships
                               (fn [& args] (swap! calls update :get-relationships inc) (apply real-rels args))
                               ai.obney.ontology.interface/get-concepts
                               (fn [& args] (swap! calls update :get-concepts inc) (apply real-concepts args))]
                   (ontology/get-description ctx granularity target-id))]
      (is (some? result) "the claim-backed target has a description")
      (is (= {:get-concept-by-uri 1 :get-relationships 0 :get-concepts 0} @calls)))))

(deftest get-description-returns-the-current-of-the-learning-description
  (with-ctx [ctx]
    (let [targets (drive! ctx)]
      (doseq [[kind [granularity target-id]] targets]
        (testing (name kind)
          (is (= (:current (read-models/learning-description ctx granularity target-id))
                 (ontology/get-description ctx granularity target-id)))))
      (testing "the cases that matter are reached"
        (is (some? (apply ontology/get-description ctx (:claim-backed targets))))
        (is (some? (apply ontology/get-description ctx (:wholesale targets))))
        (is (nil? (apply ontology/get-description ctx (:minimal targets))))
        (is (some? (apply read-models/read-representation ctx (:minimal targets)))
            "the minimal target exists")
        (is (nil? (apply ontology/get-description ctx (:missing targets))))))))
