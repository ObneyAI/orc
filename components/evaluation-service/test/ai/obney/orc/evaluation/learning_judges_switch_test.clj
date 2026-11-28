(ns ai.obney.orc.evaluation.learning-judges-switch-test
  "The learning-judges switch is owned by the evaluation service: whether
   evaluation runs its default learning judges. Off until switched on.

   Behaviour is driven through the public boundary only: the commands, the
   stored events and `evaluation/get-learning-judges-enabled?`. The legacy
   command and event names (`:ontology/set-living-description-enabled`,
   `:ontology/living-description-enabled-set`) remain accepted so existing
   history and external senders behave identically."
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.read-models]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.grain.schema-util.interface :refer [defschemas]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest testing is]]))

(defn- send! [ctx command-name enabled?]
  (h/run-and-apply! ctx {:command/name command-name
                         :command/id (random-uuid)
                         :command/timestamp (time/now)
                         :enabled? enabled?}))

(defn- events-of [ctx type]
  (into [] (es/read (:event-store ctx) {:types #{type} :tenant-id (:tenant-id ctx)})))

(deftest learning-judges-are-off-until-switched-on
  (testing "no switch event -> off; enable -> on; disable -> off"
    (h/with-async-test-context [ctx]
      (is (false? (evaluation/get-learning-judges-enabled? ctx)) "default is off")
      (send! ctx :evaluation/set-learning-judges-enabled true)
      (is (true? (evaluation/get-learning-judges-enabled? ctx)))
      (is (= 1 (count (events-of ctx :evaluation/learning-judges-enabled-set))))
      (send! ctx :evaluation/set-learning-judges-enabled false)
      (is (false? (evaluation/get-learning-judges-enabled? ctx))))))

;; --- Legacy history seeding ---

(defschemas legacy-history-events
  {:ontology/living-description-enabled-set
   [:map [:enabled? :boolean] [:set-at :string]]})

(defn- append-legacy! [ctx enabled?]
  (let [r (es/append (:event-store ctx)
                     {:tenant-id (:tenant-id ctx)
                      :events [(es/->event
                                {:type :ontology/living-description-enabled-set
                                 :tags #{[:description-target (random-uuid)]}
                                 :body {:enabled? enabled? :set-at (str (time/now))}})]})]
    (is (not (:cognitect.anomalies/category r)) "the legacy history seeded")
    r))

(deftest legacy-events-replay-to-the-same-switch-state
  (testing "a log holding only legacy :ontology/living-description-enabled-set events"
    (h/with-async-test-context [ctx]
      (append-legacy! ctx true)
      (is (true? (evaluation/get-learning-judges-enabled? ctx)) "legacy enable replays as on")
      (append-legacy! ctx false)
      (is (false? (evaluation/get-learning-judges-enabled? ctx)) "legacy disable replays as off"))))

(deftest the-legacy-command-name-is-an-alias-for-the-new-command
  (testing ":ontology/set-living-description-enabled emits the NEW event with the same effect"
    (h/with-async-test-context [ctx]
      (send! ctx :ontology/set-living-description-enabled true)
      (is (true? (evaluation/get-learning-judges-enabled? ctx)))
      (is (= 1 (count (events-of ctx :evaluation/learning-judges-enabled-set)))
          "the alias emits the new event")
      (is (empty? (events-of ctx :ontology/living-description-enabled-set))
          "the alias never emits the legacy event")
      (send! ctx :ontology/set-living-description-enabled false)
      (is (false? (evaluation/get-learning-judges-enabled? ctx))))))
