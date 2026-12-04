(ns ai.obney.orc.ontology.ev5b-fragmentation-terminal-frontier-regression-test
  "DET-E2E-240 concurrency safeguard for DET239's classifier precedence.

   Generated tests are contract: do not weaken them to make implementation pass.
   This adds no Allium obligation credit beyond DET239."
  (:require [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface.protocol :as esp]
            [ai.obney.grain.time.interface :as time]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
            [ai.obney.orc.ontology.ev5b-missing-mandatory-stage-regression-test
             :as det235]
            [ai.obney.orc.ontology.ev8-malformed-draft-review-contract-test
             :as ev8]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.set]
            [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom])
  (:import (java.util.concurrent CountDownLatch TimeUnit)))

(defrecord AppendGateStore [inner config target-type entered release]
  esp/EventStore
  (start [this] this)
  (stop [_] (esp/stop inner))
  (append [_ args]
    (when (some #(= target-type (:event/type %)) (:events args))
      (.countDown ^CountDownLatch entered)
      (when-not (.await ^CountDownLatch release 10 TimeUnit/SECONDS)
        (throw (ex-info "Timed out waiting to release deterministic append gate"
                        {:target-type target-type}))))
    (esp/append inner args))
  (tenants [_] (esp/tenants inner))
  (read [_ args] (esp/read inner args)))

(defn- append-gated-context [ctx target-type]
  (let [entered (CountDownLatch. 1)
        release (CountDownLatch. 1)
        inner (:event-store ctx)
        store (->AppendGateStore inner (:config inner) target-type entered release)]
    {:ctx (assoc ctx :event-store store)
     :entered entered
     :release release}))

(defn- record-confirmed-fragmentation! [ctx run-id finding-id]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command {:command/name :ontology/record-fragmentation-finding
                    :command/id finding-id
                    :command/timestamp (time/now)
                    :run-id run-id
                    :identity-scheme {:entity-type "organization"
                                      :key-fields ["registration-id"]}
                    :confidence :confirmed
                    :evidence {:kind :cross-scheme-identity-collision
                               :canonical-key "organization/42"}})))

(defn- finalize! [ctx run]
  (cp/process-command
   (assoc ctx :ontology/public-api? true
          :command {:command/name :ontology/finalize-evolution-terminal
                    :command/id (random-uuid)
                    :command/timestamp (time/now)
                    :run-id (:run-id run)
                    :execution-trace-id (:execution-trace-id run)
                    :cause :natural-completion})))

(defn- event-count [ctx run-id event-type]
  (count (filter #(and (= event-type (:event/type %))
                       (= run-id (:run-id %)))
                 (h/read-all-events ctx))))

(defn- prepare-running-run! [ctx suffix]
  (#'ev8/publish-malformed-extraction-fixture!
   ctx 'author-one-wellformed-draft)
  (let [ontology-id (#'ev8/create-ontology! ctx)
        run-id (random-uuid)
        request (assoc (#'ev8/run-request ontology-id run-id)
                       :goal (str "DET240 " suffix)
                       :mandatory-stages #{:export :survey})
        execution (ontology/run-evolution! ctx request)
        attempt-ready?
        (h/settle-until!
         #(= 1 (count (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id)))))
         :timeout-ms 5000)
        attempt (first (:extraction-attempts
                        (first (ontology/get-source-passes ctx run-id))))
        reconciliation
        (ontology/reconcile-attributed-concept-drafts!
         ctx {:attempt-id (:attempt-id attempt)})
        export-result (#'det235/record-stage! ctx run-id :export)
        ready?
        (h/settle-until!
         #(let [run (ontology/get-evolver-run ctx run-id)
                pass (first (ontology/get-source-passes ctx run-id))]
            (and (= :running (:lifecycle run))
                 (= :reconciled (:outcome pass))
                 (= #{:survey}
                    (clojure.set/difference (:mandatory-stages run)
                                            (:completed-stages run)))))
         :timeout-ms 5000)]
    (is (= :success (:status execution)) (pr-str execution))
    (is attempt-ready?)
    (is (nil? (::anom/category reconciliation)) (pr-str reconciliation))
    (is (nil? (::anom/category export-result)) (pr-str export-result))
    (is ready? "the public journey must expose one missing stage before racing")
    (ontology/get-evolver-run ctx run-id)))

(deftest terminal-winning-the-frontier-rejects-a-stale-fragmentation-recorder
  (testing "a recorder that read running cannot append after Terminal wins"
    (let [raw-ctx (h/create-async-test-context)
          natural-processor-name :ontology/finalize-natural-evolution-completion
          natural-processor (get-in raw-ctx [:processors natural-processor-name])
          _ (when natural-processor (tp/stop natural-processor))
          base-ctx (update raw-ctx :processors dissoc natural-processor-name)]
      (try
        (let [run (prepare-running-run! base-ctx "terminal-wins")
              run-id (:run-id run)
              finding-id (random-uuid)
              {:keys [ctx entered release]}
              (append-gated-context base-ctx
                                    :ontology/fragmentation-finding-recorded)
              recording (future
                          (record-confirmed-fragmentation!
                           ctx run-id finding-id))]
          (is (.await ^CountDownLatch entered 5 TimeUnit/SECONDS)
              "the recorder reaches append only after reading the running Run")
          (let [terminal-result (finalize! base-ctx run)]
            (is (nil? (::anom/category terminal-result))
                (pr-str terminal-result)))
          (is (= :terminal (:lifecycle (ontology/get-evolver-run base-ctx run-id))))
          (.countDown ^CountDownLatch release)
          (let [record-result (deref recording 10000 ::record-timeout)
                after (ontology/get-evolver-run base-ctx run-id)]
            (is (not= ::record-timeout record-result))
            (is (= ::anom/conflict (::anom/category record-result))
                (pr-str record-result))
            (is (zero? (event-count base-ctx run-id
                                    :ontology/fragmentation-finding-recorded)))
            (is (empty? (:fragmentation-findings after)))
            (is (= {:lifecycle :terminal
                    :outcome :failed
                    :termination-reason :mandatory-stage-failed
                    :failed-stage :survey}
                   (select-keys after [:lifecycle :outcome :termination-reason
                                       :failed-stage])))))
        (finally
          (h/stop-async-context base-ctx))))))

(deftest fragmentation-winning-the-frontier-rejects-a-stale-terminal-decision
  (testing "a Terminal decision cannot append missing-stage failure over a later confirmed finding"
    (let [raw-ctx (h/create-async-test-context)
          natural-processor-name :ontology/finalize-natural-evolution-completion
          natural-processor (get-in raw-ctx [:processors natural-processor-name])
          _ (when natural-processor (tp/stop natural-processor))
          base-ctx (update raw-ctx :processors dissoc natural-processor-name)]
      (try
        (let [run (prepare-running-run! base-ctx "fragmentation-wins")
              run-id (:run-id run)
              finding-id (random-uuid)
              {:keys [ctx entered release]}
              (append-gated-context base-ctx :ontology/evolution-run-terminal)
              terminalizing (future (finalize! ctx run))]
          (is (.await ^CountDownLatch entered 5 TimeUnit/SECONDS)
              "terminalization reaches append with its stale missing-stage decision")
          (let [record-result
                (record-confirmed-fragmentation! base-ctx run-id finding-id)]
            (is (nil? (::anom/category record-result))
                (pr-str record-result)))
          (is (= 1 (event-count base-ctx run-id
                                :ontology/fragmentation-finding-recorded)))
          (.countDown ^CountDownLatch release)
          (let [stale-result (deref terminalizing 10000 ::terminal-timeout)]
            (is (not= ::terminal-timeout stale-result))
            (is (= ::anom/conflict (::anom/category stale-result))
                (pr-str stale-result)))
          (is (zero? (event-count base-ctx run-id
                                  :ontology/evolution-run-terminal))
              "the stale mandatory-stage-failed fact must not land")
          (let [fresh-result (finalize! base-ctx
                                        (ontology/get-evolver-run base-ctx run-id))
                after (ontology/get-evolver-run base-ctx run-id)]
            (is (nil? (::anom/category fresh-result)) (pr-str fresh-result))
            (is (= 1 (event-count base-ctx run-id
                                  :ontology/evolution-run-terminal)))
            (is (= {:lifecycle :terminal
                    :outcome :partial
                    :termination-reason :confirmed-fragmentation
                    :failed-stage nil}
                   (select-keys after [:lifecycle :outcome :termination-reason
                                       :failed-stage])))
            (is (= finding-id
                   (:finding-id (first (:fragmentation-findings after)))))))
        (finally
          (h/stop-async-context base-ctx))))))
