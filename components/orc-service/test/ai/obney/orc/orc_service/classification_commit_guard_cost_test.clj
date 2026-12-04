(ns ai.obney.orc.orc-service.classification-commit-guard-cost-test
  "The guard of a researcher classification commit reads what happened since the commit
   began, not the tenant's history. Every guard the commit merges (the commit's own, its
   effects', the learning ontology's) is bounded to the events after one position, so the
   rows the store reads for the commit's append do not grow with the decisions already
   recorded."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.event-store-v3.interface.protocol :as store-protocol]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]))

(def ^:private category :cognitect.anomalies/category)

(defn- counting-store
  "A store that counts the rows read for the guard of every append that records a
   classification outcome, by running the guard's own query against the wrapped store."
  [store guard-rows]
  (reify store-protocol/EventStore
    (start [this] this)
    (stop [this] this)
    (tenants [_] (es/tenants store))
    (append [_ {:keys [cas tenant-id events] :as args}]
      (when (and cas (some #(= :classification/task-classified (:event/type %)) events))
        (reset! guard-rows
                (count (into [] (es/read store (-> (select-keys cas [:types :tags :after :as-of :reverse? :limit])
                                                   (assoc :tenant-id tenant-id)))))))
      (es/append store args))
    (read [_ query] (es/read store query))))

(defn- commit!
  "One classification commit: a convergence claim and an assignment, to `class-id`."
  [ctx class-id]
  (let [sheet-id (random-uuid) tick-id (random-uuid) node-id (random-uuid)
        envelope (fn [command] (merge {:command/id (random-uuid) :command/timestamp (time/now)} command))]
    (cp/process-command
     (assoc ctx :command
            (envelope {:command/name :sheet/claim-researcher-frontier
                       :sheet-id sheet-id :tick-id tick-id :node-id node-id
                       :ownership-epoch 1 :claimed-at "1970-01-01T00:00:01Z"})))
    (cp/process-command
     (assoc ctx :command
            (envelope
             {:command/name :sheet/commit-researcher-classification
              :sheet-id sheet-id :tick-id tick-id :node-id node-id :ownership-epoch 1
              :effects
              [(envelope {:command/name :living-description/record-claim-deltas
                          :granularity :tree-class :target-identifier class-id
                          :deltas [{:operation :add :kind :representative-use
                                    :content (str "signature " tick-id)
                                    :context-guard nil :recommendation nil :episodes []
                                    :from-legacy-corpus false
                                    :evidence-basis :classification-signature}]
                          :evidence-event-count 0
                          :claim-set-version (ontology/get-claim-set-version ctx :tree-class class-id)})
               (envelope {:command/name :classification/assign-task-class
                          :source-sheet-id sheet-id :source-tick-id tick-id :source-node-id node-id
                          :assigned-tree-id class-id :confidence 0.9 :top-candidates []
                          :reasoning "a commit" :was-fresh-mint? true
                          :researcher-ownership-epoch 1})]})))))

(deftest a-classification-commit-reads-the-same-guard-rows-at-any-depth-of-history
  (h/with-async-test-context [ctx]
    (let [guard-rows (atom nil)
          ctx (assoc ctx :event-store (counting-store (:event-store ctx) guard-rows))
          class-id (random-uuid)
          costs (atom {})]
      (dotimes [i 61]
        (reset! guard-rows nil)
        (let [result (commit! ctx class-id)]
          (is (not (category result)) (pr-str result))
          (when (#{5 20 60} i) (swap! costs assoc i @guard-rows))))
      (let [elsewhere (do (reset! guard-rows nil) (commit! ctx (random-uuid)) @guard-rows)]
        (println "commit guard rows by prior commits on the class:" @costs
                 "; a fresh class after 60 elsewhere:" elsewhere)
        (is (every? some? (vals @costs)) "the commit's guard was counted")
        (is (apply = (vals @costs)) (str "same guard rows at 5, 20 and 60 prior commits: " @costs))
        (is (= (get @costs 5) elsewhere) "a fresh class reads the same rows")))))
