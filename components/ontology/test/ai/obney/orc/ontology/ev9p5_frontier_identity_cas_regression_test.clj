(ns ai.obney.orc.ontology.ev9p5-frontier-identity-cas-regression-test
  "EV-9P5 RED for stable ProducerInputFrontier identity absence at append CAS.

   Generated tests are contract: do not weaken them to make implementation
   pass. A colliding deterministic frontier identity must prevent every new P5
   result fact even when it carries no matching evaluation fact."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp
             :refer [defcommand]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.schema-util.interface :as schema-util
             :refer [defschemas]]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set :as set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m])
  (:import (java.util UUID)
           (java.util.concurrent CountDownLatch TimeUnit)))

(defschemas frontier-identity-test-commands
  {:ev9p5-test/seed-frontier-identity
   [:map [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-frontier-identity
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only Grain ingress for one schema-valid frontier identity collision."
  [{{:keys [events]} :command}]
  {:command-result/events events})

(def ^:private protected-ns
  'ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test)

(def ^:private coordinate-types
  #{:ontology/evolution-source-pass-created
    :ontology/container-selection-recorded
    :ontology/container-extraction-attempt-recorded
    :ontology/evolution-stage-completed
    :ontology/evolution-stage-failed
    :ontology/optional-stage-degraded
    :ontology/source-refused
    :ontology/source-pass-systemic-malformation-failed
    :ontology/execution-failure-recorded
    :ontology/concept-draft-recorded
    :ontology/draft-quarantined
    :ontology/accepted-draft-contribution-recorded
    :ontology/attributed-relationship-draft-recorded
    :ontology/attributed-model-output-recorded
    :ontology/candidate-axiom-input-recorded
    :ontology/producer-input-intake-failure-recorded
    :ontology/producer-input-intake-recovery-recorded
    :ontology/evolution-run-terminal})

(def ^:private result-types
  #{:ontology/competency-question-evaluated
    :ontology/producer-input-frontier-recorded
    :ontology/competency-question-producer-catalog-recorded
    :ontology/competency-question-producer-recorded
    :ontology/competency-question-producer-excluded})

(defn- protected-fn [name]
  (or (some-> (ns-resolve protected-ns name) var-get)
      (throw (ex-info "Missing protected EV-9P5 fixture helper" {:name name}))))

(defn- call-protected [name & args]
  (apply (protected-fn name) args))

(defn- stable-uuid [value]
  (UUID/nameUUIDFromBytes (.getBytes (str value) "UTF-8")))

(defn- all-events [ctx]
  (vec (h/read-all-events ctx)))

(defn- run-owned? [run-id event]
  (and (= run-id (or (:run-id event) (:run event)))
       (contains? (:event/tags event) [:evolution-run run-id])))

(defn- coordinate-b [events run-id]
  (->> events
       (filter #(run-owned? run-id %))
       (filter #(contains? coordinate-types (:event/type %)))
       (map :event/id)
       sort
       vec))

(defn- evaluation-t [events trace-id]
  (->> events
       (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                     (= trace-id (:tick-id %))))
       (sort-by :event/id)
       (mapv #(select-keys % [:event/id :status :root-status]))))

(defn- result-events [events run-id]
  (filterv #(and (run-owned? run-id %)
                 (contains? result-types (:event/type %)))
           events))

(defn- result-identities [events run-id]
  (into #{}
        (map (juxt :event/type :event/id))
        (result-events events run-id)))

(defn- evaluation-events [events evaluation-id]
  (filterv #(and (= :ontology/competency-question-evaluated (:event/type %))
                 (= evaluation-id (:evaluation-id %)))
           events))

(defn- schema-errors [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (mapv #(select-keys % [:path :in :value :type])
          (:errors (m/explain schema event)))))

(defn- schema-valid? [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (m/validate schema event)))

(defn- seed-command-authorized? [ctx]
  (let [authorized?
        (:authorized?
         (get (cp/global-command-registry)
              :ev9p5-test/seed-frontier-identity))]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- seed-frontier! [ctx event]
  (when-not (schema-valid? event)
    (throw (ex-info "Seeded frontier is not schema-valid"
                    {:errors (schema-errors event)})))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-frontier-identity
        :command/id (random-uuid)
        :command/timestamp (time/now)
        :events [event]}))

(deftest colliding-frontier-identity-loses-the-atomic-evaluation-cas
  (testing "frontier identity absence is revalidated independently of evaluation identity"
    (is (= 18 (count coordinate-types)))
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "frontier-identity-cas")
            started (call-protected
                     'start-run! ctx fixtures "frontier-identity-cas")
            prepared (call-protected 'prepare-complete-input! ctx started)
            evaluated (call-protected
                       'execute-evaluation! ctx prepared :frontier-identity)
            armed (call-protected 'arm-policy! evaluated :pause? true)
            run-id (:run-id armed)
            question-id (get-in armed [:question :question-id])
            trace-id (:evaluation-trace armed)
            evaluation-id
            (stable-uuid
             (str "competency-question-evaluation/" run-id "/"
                  question-id "/" trace-id))
            frontier-id
            (stable-uuid
             (str "producer-input-frontier/" run-id "/"
                  question-id "/" trace-id))
            foreign-evaluation-id
            (stable-uuid [run-id question-id trace-id :foreign-evaluation])
            before-events (all-events ctx)
            coordinate-before (coordinate-b before-events run-id)
            evaluation-t-before (evaluation-t before-events trace-id)
            call (future (call-protected 'evaluation-call ctx armed))]
        (try
          (is (not= evaluation-id foreign-evaluation-id))
          (is (= 1 (count evaluation-t-before)))
          (is (= :success (:root-status (first evaluation-t-before))))
          (is (seq coordinate-before))
          (is (empty? (evaluation-events before-events evaluation-id)))
          (is (empty? (result-events before-events run-id)))
          (is (= :running (:lifecycle
                           (ontology/get-evolver-run ctx run-id))))
          (is (.await ^CountDownLatch
                      (get-in armed [:policy :policy-entered])
                      5 TimeUnit/SECONDS)
              "evaluation reaches policy before the frontier collision")
          (let [seeded-frontier
                (es/->event
                 {:type :ontology/producer-input-frontier-recorded
                  :tags #{[:evolution-run run-id]
                          [:competency-question question-id]
                          [:competency-question-evaluation foreign-evaluation-id]
                          [:tick trace-id]
                          [:ontology (:ontology-id armed)]
                          [:producer-input-frontier frontier-id]}
                  :body {:frontier-id frontier-id
                         :run-id run-id
                         :ontology-id (:ontology-id armed)
                         :question-id question-id
                         :evaluation-trace-id trace-id
                         :eligible-groups []
                         :ineligible-occurrences []
                         :frontier-digest-version "producer-input-frontier-v1"
                         :frontier-digest "sha256:seeded-frontier-identity-collision"
                         :frozen-at (str (time/now))}})
                seeded (seed-frontier! ctx seeded-frontier)
                seeded-events (all-events ctx)
                seeded-frontiers
                (filterv #(and (= :ontology/producer-input-frontier-recorded
                                   (:event/type %))
                               (= frontier-id (:frontier-id %)))
                         seeded-events)
                result-identities-before-release
                (result-identities seeded-events run-id)]
            (is (seed-command-authorized? ctx))
            (is (schema-valid? seeded-frontier)
                (pr-str (schema-errors seeded-frontier)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= 1 (count seeded-frontiers))
                "the colliding deterministic frontier exists before release")
            (is (= foreign-evaluation-id
                   (second
                    (first
                     (filter #(= :competency-question-evaluation (first %))
                             (:event/tags (first seeded-frontiers)))))))
            (is (empty? (evaluation-events seeded-events foreign-evaluation-id))
                "the seeded frontier has no matching evaluation fact")
            (is (empty? (evaluation-events seeded-events evaluation-id))
                "the real deterministic evaluation identity remains absent")
            (is (= coordinate-before (coordinate-b seeded-events run-id))
                "exact18 B is unchanged")
            (is (= evaluation-t-before (evaluation-t seeded-events trace-id))
                "evaluation T is unchanged")
            (is (= :running (:lifecycle
                             (ontology/get-evolver-run ctx run-id))))
            (is (= #{[:ontology/producer-input-frontier-recorded
                      (:event/id (first seeded-frontiers))]}
                   result-identities-before-release)
                "the seed is the only result-family fact before release")
            (.countDown ^CountDownLatch
                        (get-in armed [:policy :policy-release]))
            (let [result (deref call 10000 ::call-timeout)
                  after-events (all-events ctx)
                  new-result-identities
                  (set/difference (result-identities after-events run-id)
                                  result-identities-before-release)]
              (is (not= ::call-timeout result))
              (is (= ::anom/conflict (::anom/category result))
                  (pr-str (select-keys result [::anom/category ::anom/message])))
              (is (= 1 @(get-in armed [:policy :calls]))
                  "the CAS loser does not retry policy")
              (is (empty? new-result-identities)
                  (pr-str new-result-identities))))
          (finally
            (.countDown ^CountDownLatch
                        (get-in armed [:policy :policy-release]))
            (call-protected 'release-run! armed)))))))
