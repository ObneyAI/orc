(ns ai.obney.orc.ontology.ev9p5-settlement-ownership-regression-test
  "EV-9P5 ownership-spoof regressions propagated from the settled-frontier
   invariant. Generated tests are contract: do not weaken them to make the
   implementation pass."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp
             :refer [defcommand]]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.schema-util.interface :as schema-util
             :refer [defschemas]]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [malli.core :as m])
  (:import (java.util UUID)))

(defschemas ownership-spoof-test-commands
  {:ev9p5-test/seed-ownership-spoof
   [:map
    [:events [:vector :any]]]})

(defcommand :ev9p5-test seed-ownership-spoof
  {:authorized? (fn [{:keys [tenant-id]}] (uuid? tenant-id))}
  "Test-only event ingress for corrupt-but-schema-valid durable history.
   It deliberately uses Grain's authorized command and append path rather
   than calling the event store directly."
  [{{:keys [events]} :command}]
  {:command-result/events events})

(def ^:private protected-ns
  'ai.obney.orc.ontology.ev9p5-frozen-producer-input-frontier-contract-test)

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

(defn- run-events [ctx run-id]
  (filterv #(= run-id (:run-id %)) (all-events ctx)))

(defn- events-of [ctx run-id type]
  (filterv #(= type (:event/type %)) (run-events ctx run-id)))

(defn- result-events [ctx run-id]
  (filterv #(contains? result-types (:event/type %)) (run-events ctx run-id)))

(defn- successful-trace? [ctx trace-id]
  (= 1
     (count
      (filter #(and (= :sheet/tree-tick-completed (:event/type %))
                    (= trace-id (:tick-id %))
                    (= :success (:root-status %)))
              (all-events ctx)))))

(defn- event-copy [original body tags]
  (es/->event
   {:type (:event/type original)
    :tags tags
    :body body}))

(defn- event-body [event]
  (dissoc event :event/id :event/type :event/timestamp :event/tags))

(defn- schema-valid? [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (m/validate schema event)))

(defn- schema-errors [event]
  (when-let [schema (get @schema-util/registry* (:event/type event))]
    (mapv #(select-keys % [:path :in :value :type])
          (:errors (m/explain schema event)))))

(defn- seed! [ctx seed event]
  (when-not (schema-valid? event)
    (throw (ex-info "Ownership-spoof fixture event is not schema-valid"
                    {:event/type (:event/type event)
                     :errors (schema-errors event)})))
  (h/run-and-apply!
   ctx {:command/name :ev9p5-test/seed-ownership-spoof
        :command/id (stable-uuid [seed :command])
        :command/timestamp (time/now)
        :events [event]}))

(defn- seed-command-authorized? [ctx]
  (let [entry (get (cp/global-command-registry)
                   :ev9p5-test/seed-ownership-spoof)
        authorized? (:authorized? entry)]
    (and (ifn? authorized?)
         (false? (authorized? (dissoc ctx :tenant-id)))
         (true? (authorized? ctx)))))

(defn- expect-pre-policy-conflict! [ctx prepared suffix]
  (let [scenario (call-protected
                  'arm-policy!
                  (call-protected 'execute-evaluation! ctx prepared suffix))
        before (result-events ctx (:run-id scenario))
        result (call-protected 'evaluation-call ctx scenario)]
    (is (empty? before) "the spoof itself creates no P5 result fact")
    (is (= ::anom/conflict (::anom/category result))
        (pr-str (select-keys result [::anom/category ::anom/message])))
    (is (zero? @(get-in scenario [:policy :calls]))
        "ownership conflict is detected before catalog policy")
    (is (empty? (result-events ctx (:run-id scenario)))
        "ownership conflict appends no partial P5 result facts")
    result))

(deftest relationship-cannot-claim-a-different-successful-trace
  (testing "a Relationship attempt/trace ownership spoof conflicts before policy"
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "ownership-relationship")
            target (call-protected
                    'prepare-complete-input! ctx
                    (call-protected
                     'start-run! ctx fixtures "ownership-relationship"))]
        (try
          (let [original (first (events-of
                                 ctx (:run-id target)
                                 :ontology/attributed-relationship-draft-recorded))
                owned-trace (:execution-trace-id original)
                spoof-trace (:model-author-trace target)
                attempt-relationships
                (filterv #(= (:attempt-id original) (:attempt-id %))
                         (events-of
                          ctx (:run-id target)
                          :ontology/attributed-relationship-draft-recorded))
                spoof-trace-relationships
                (filterv #(= spoof-trace (:execution-trace-id %))
                         (events-of
                          ctx (:run-id target)
                          :ontology/attributed-relationship-draft-recorded))
                attempt-ordinals
                (set (map :authored-ordinal attempt-relationships))
                spoof-trace-ordinals
                (set (map :authored-ordinal spoof-trace-relationships))
                occupied-ordinals (into attempt-ordinals
                                        spoof-trace-ordinals)
                spoof-ordinal (inc (apply max occupied-ordinals))
                attempt-event
                (first (filter #(= (:attempt-id original) (:attempt-id %))
                               (events-of
                                ctx (:run-id target)
                :ontology/container-extraction-attempt-recorded)))
                spoof-id (stable-uuid [(:run-id target) :spoof-relationship])
                spoof
                (event-copy
                 original
                 (-> (event-body original)
                     (assoc :relationship-draft-id spoof-id
                            :execution-trace-id spoof-trace
                            :authored-ordinal spoof-ordinal))
                 (-> (:event/tags original)
                     (disj [:attributed-relationship-draft
                            (:relationship-draft-id original)]
                           [:tick owned-trace])
                     (conj [:attributed-relationship-draft spoof-id]
                           [:tick spoof-trace])))
                seeded (seed! ctx :relationship spoof)
                persisted (first (filter #(= spoof-id (:relationship-draft-id %))
                                         (all-events ctx)))]
            (is (seed-command-authorized? ctx))
            (is (some? original) "one genuine attempt-owned Relationship exists")
            (is (some? attempt-event) "the referenced attempt exists durably")
            (is (= owned-trace (:execution-trace-id attempt-event)))
            (is (not= owned-trace spoof-trace))
            (is (successful-trace? ctx owned-trace))
            (is (successful-trace? ctx spoof-trace))
            (is (not (contains? attempt-ordinals spoof-ordinal))
                "the spoof ordinal is unused within the referenced attempt")
            (is (not (contains? spoof-trace-ordinals spoof-ordinal))
                "the spoof ordinal is unused within the competing trace")
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (= (:attempt-id original) (:attempt-id persisted)))
            (is (= spoof-trace (:execution-trace-id persisted)))
            (is (schema-valid? spoof) (pr-str (schema-errors spoof)))
            (expect-pre-policy-conflict! ctx target :ownership-relationship))
          (finally (call-protected 'release-run! target)))))))

(deftest recovery-cannot-claim-a-failure-owned-by-another-run-and-pass
  (testing "an intake recovery/failure ownership spoof conflicts before policy"
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "ownership-recovery")
            donor-started (call-protected
                           'start-run! ctx fixtures "ownership-recovery-donor")
            target-started (call-protected
                            'start-run! ctx fixtures "ownership-recovery-target")]
        (try
          (let [donor-pass (first (ontology/get-source-passes
                                   ctx (:run-id donor-started)))
                selected
                (ontology/record-container-selection!
                 ctx {:command/id (stable-uuid [:ownership-recovery :selection])
                      :pass-id (:pass-id donor-pass)
                      :selected-containers
                      [{:name "alpha" :path "alpha.csv" :shape :table}]})
                donor
                (call-protected
                 'reconcile-model-evidence! ctx
                 (assoc donor-started :pass donor-pass)
                 (:malformed-author fixtures) :ownership-failure true)
                failure (first (events-of
                                ctx (:run-id donor)
                                :ontology/producer-input-intake-failure-recorded))
                prior-recoveries
                (filterv #(= (:intake-failure-id failure) (:failure-id %))
                         (events-of
                          ctx (:run-id donor)
                          :ontology/producer-input-intake-recovery-recorded))
                target (call-protected 'prepare-complete-input! ctx target-started)
                target-pass (:pass target)
                recovery-id (stable-uuid [(:run-id target) :spoof-recovery])
                recovery-trace (:model-acceptance-trace target)
                spoof
                (es/->event
                 {:type :ontology/producer-input-intake-recovery-recorded
                  :tags #{[:ontology (:ontology-id target)]
                          [:evolution-run (:run-id target)]
                          [:source-pass (:pass-id target-pass)]
                          [:tick recovery-trace]
                          [:producer-input-intake-failure
                           (:intake-failure-id failure)]
                          [:producer-input-intake-recovery recovery-id]}
                  :body {:recovery-id recovery-id
                         :failure-id (:intake-failure-id failure)
                         :ontology-id (:ontology-id target)
                         :run-id (:run-id target)
                         :pass-id (:pass-id target-pass)
                         :recovery-execution-trace-id recovery-trace
                         :recovered-at (str (time/now))}})
                seeded (seed! ctx :recovery spoof)
                persisted (first (filter #(= recovery-id (:recovery-id %))
                                         (all-events ctx)))]
            (is (seed-command-authorized? ctx))
            (is (nil? (::anom/category selected)) (pr-str selected))
            (is (some? failure) "the donor public intake records one real failure")
            (is (empty? prior-recoveries)
                "the donor failure has no prior recovery")
            (is (not= (:run-id failure) (:run-id persisted)))
            (is (not= (:pass-id failure) (:pass-id persisted)))
            (is (= (:intake-failure-id failure) (:failure-id persisted)))
            (is (successful-trace? ctx recovery-trace))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (schema-valid? spoof) (pr-str (schema-errors spoof)))
            (expect-pre-policy-conflict! ctx target :ownership-recovery))
          (finally
            (call-protected 'release-run! donor-started)
            (call-protected 'release-run! target-started)))))))

(deftest candidate-cannot-reference-an-accepted-model-output-from-another-pass
  (testing "a Candidate/model-output pass ownership spoof conflicts before policy"
    (h/with-async-test-context [ctx]
      (let [fixtures (call-protected 'publish-fixtures! ctx "ownership-candidate")
            donor-started (call-protected
                           'start-run! ctx fixtures "ownership-candidate-donor")
            target-started (call-protected
                            'start-run! ctx fixtures "ownership-candidate-target")]
        (try
          (let [donor (call-protected 'prepare-model! ctx donor-started)
                target (call-protected 'prepare-complete-input! ctx target-started)
                original (first (events-of
                                 ctx (:run-id target)
                                 :ontology/candidate-axiom-input-recorded))
                original-output-id (:model-output-id original)
                donor-output-id (get-in donor [:model-output :model-output-id])
                donor-output-event
                (first (filter #(= donor-output-id (:model-output-id %))
                               (events-of
                                ctx (:run-id donor)
                                :ontology/attributed-model-output-recorded)))
                donor-candidates
                (filterv #(= donor-output-id (:model-output-id %))
                         (events-of
                          ctx (:run-id donor)
                          :ontology/candidate-axiom-input-recorded))
                target-candidates
                (filterv #(= original-output-id (:model-output-id %))
                         (events-of
                          ctx (:run-id target)
                          :ontology/candidate-axiom-input-recorded))
                donor-ordinals (set (map :authored-ordinal donor-candidates))
                target-ordinals (set (map :authored-ordinal target-candidates))
                occupied-ordinals (into donor-ordinals target-ordinals)
                spoof-ordinal (inc (apply max occupied-ordinals))
                candidate-id (stable-uuid [(:run-id target) :spoof-candidate])
                spoof
                (event-copy
                 original
                 (-> (event-body original)
                     (assoc :candidate-axiom-input-id candidate-id
                            :model-output-id donor-output-id
                            :authored-ordinal spoof-ordinal))
                 (-> (:event/tags original)
                     (disj [:candidate-axiom-input
                            (:candidate-axiom-input-id original)]
                           [:attributed-model-output (:model-output-id original)])
                     (conj [:candidate-axiom-input candidate-id]
                           [:attributed-model-output donor-output-id])))
                seeded (seed! ctx :candidate spoof)
                persisted (first (filter #(= candidate-id
                                            (:candidate-axiom-input-id %))
                                         (all-events ctx)))]
            (is (seed-command-authorized? ctx))
            (is (some? original) "the target has one genuine Candidate")
            (is (some? donor-output-event)
                "the cross-pass reference targets a real accepted Model output")
            (is (= (get-in donor [:pass :pass-id])
                   (:pass-id donor-output-event)))
            (is (not= (get-in donor [:pass :pass-id])
                      (get-in target [:pass :pass-id])))
            (is (not (contains? donor-ordinals spoof-ordinal))
                "the spoof ordinal is unused within the donor Model output")
            (is (not (contains? target-ordinals spoof-ordinal))
                "the spoof ordinal is unused within the original Model output")
            (is (= donor-output-id (:model-output-id persisted)))
            (is (= (get-in target [:pass :pass-id]) (:pass-id persisted)))
            (is (nil? (::anom/category seeded)) (pr-str seeded))
            (is (schema-valid? spoof) (pr-str (schema-errors spoof)))
            (expect-pre-policy-conflict! ctx target :ownership-candidate))
          (finally
            (call-protected 'release-run! donor-started)
            (call-protected 'release-run! target-started)))))))
