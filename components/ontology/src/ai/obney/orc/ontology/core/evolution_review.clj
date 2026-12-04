(ns ai.obney.orc.ontology.core.evolution-review
  "Event-backed projections for EV-8 draft reconciliation and human review."
  (:require [ai.obney.grain.event-store-v3.interface :as event-store]))

(def ^:private review-event-types
  #{:ontology/concept-draft-recorded
    :ontology/draft-quarantined
    :ontology/accepted-draft-contribution-recorded
    :ontology/review-case-opened
    :ontology/review-case-dismissed
    :ontology/review-case-resolved
    :ontology/review-case-reopened
    :ontology/review-hold-requested
    :ontology/review-hold-confirmed
    :ontology/review-hold-lost-race
    :ontology/review-correction-started
    :ontology/review-correction-accepted
    :ontology/review-correction-unsuccessful})

(defn run-events [ctx run-id]
  (into []
        (event-store/read (:event-store ctx)
                          {:tenant-id (:tenant-id ctx)
                           :types review-event-types
                           :tags #{[:evolution-run run-id]}})))

(defn- records-of-type [ctx run-id event-type]
  (->> (run-events ctx run-id)
       (filter #(= event-type (:event/type %)))
       (mapv #(dissoc % :event/id :event/type :event/timestamp :event/tags))))

(defn review-case-events [ctx review-case-id]
  (into []
        (event-store/read (:event-store ctx)
                          {:tenant-id (:tenant-id ctx)
                           :types review-event-types
                           :tags #{[:review-case review-case-id]}})))

(defn- public-record [event]
  (dissoc event :event/id :event/type :event/timestamp :event/tags))

(defn get-concept-drafts [ctx run-id]
  (records-of-type ctx run-id :ontology/concept-draft-recorded))

(defn get-draft-quarantines [ctx run-id]
  (records-of-type ctx run-id :ontology/draft-quarantined))

(defn get-accepted-draft-contributions [ctx run-id]
  (records-of-type ctx run-id :ontology/accepted-draft-contribution-recorded))

(defn get-review-cases [ctx run-id]
  (->> (run-events ctx run-id)
       (reduce (fn [state event]
                 (let [id (:review-case-id event)]
                   (case (:event/type event)
                     :ontology/review-case-opened
                     (assoc state id (public-record event))
                     :ontology/review-case-dismissed
                     (update state id merge
                             (select-keys event
                                          [:status :resolution :decided-by
                                           :resolved-at]))
                     :ontology/review-case-resolved
                     (update state id merge
                             (select-keys event
                                          [:status :resolution :decided-by
                                           :resolved-at]))
                     :ontology/review-case-reopened
                     (update state id merge
                             (select-keys event
                                          [:status :resolution :decided-by
                                           :resolved-at]))
                     :ontology/review-correction-started
                     (update state id merge
                             {:status :correction-in-progress})
                     state)))
               (array-map))
       vals
       vec))

(defn get-review-case [ctx review-case-id]
  (when-let [opened (first (filter #(= :ontology/review-case-opened
                                       (:event/type %))
                                  (review-case-events ctx review-case-id)))]
    (some #(when (= review-case-id (:review-case-id %)) %)
          (get-review-cases ctx (:run opened)))))

(defn get-review-holds [ctx run-id]
  (->> (run-events ctx run-id)
       (reduce (fn [state event]
                 (let [id (:hold-id event)]
                   (case (:event/type event)
                     :ontology/review-hold-requested
                     (assoc state id (public-record event))
                     :ontology/review-hold-confirmed
                     (update state id merge (select-keys event [:status :resolved-at]))
                     :ontology/review-hold-lost-race
                     (update state id merge (select-keys event [:status :resolved-at]))
                     state)))
               (array-map))
       vals
       vec))

(defn get-review-corrections [ctx run-id]
  (->> (run-events ctx run-id)
       (reduce (fn [state event]
                 (let [id (:correction-id event)]
                   (case (:event/type event)
                     :ontology/review-correction-started
                     (assoc state id (public-record event))
                     :ontology/review-correction-accepted
                     (update state id merge
                             (select-keys event [:status :completed-at]))
                     :ontology/review-correction-unsuccessful
                     (update state id merge
                             (select-keys event [:status :completed-at]))
                     state)))
               (array-map))
       vals
       vec))
