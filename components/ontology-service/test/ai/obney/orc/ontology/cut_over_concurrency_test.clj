(ns ai.obney.orc.ontology.cut-over-concurrency-test
  "Two callers that bring a tenant up to date together (a consolidation and a classification,
   which run on different processor tasks of the tenant poller's pool) both see it brought up
   to date: the one whose conversion of a target meets the other's finds the target already
   converted and is done, as a cutover that meets another one in progress is."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.interface.schemas]
            [ai.obney.orc.orc-service.core.commands]
            [ai.obney.orc.orc-service.core.read-models]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.ontology.core.commands :as commands]
            [ai.obney.orc.ontology.core.read-models :as read-models]
            [ai.obney.grain.time.interface :as time])
  (:import (java.util.concurrent CyclicBarrier TimeUnit)))

(def ^:private legacy-body
  {:capabilities ["a capability"] :strengths [] :weaknesses []
   :representative-uses ["a use"] :avoid-when ["the task is unrelated"]
   :summary "Reconciles invoices against the ledger." :version 1 :consolidated-from-event-count 0})

(defn- mint! [ctx name]
  (h/run-and-apply! ctx {:command/name :classification/mint-behavioral-subtree
                         :command/id (random-uuid) :command/timestamp (time/now)
                         :name name :body legacy-body :provenance :agent-minted
                         :minted-by-sheet-id (random-uuid) :minted-by-tick-id (random-uuid)}))

(defn- both-read-the-claim-set-before-either-writes
  "Run `f` with every read of a claim-set version held until two callers have made it, so
   that both conversions are over the same version, as two concurrent ones can be."
  [f]
  (let [barrier (CyclicBarrier. 2)
        read-version read-models/get-claim-set-version]
    (with-redefs [read-models/get-claim-set-version
                  (fn [ctx granularity id]
                    (let [version (read-version ctx granularity id)]
                      (try (.await barrier 5 TimeUnit/SECONDS) (catch Exception _ nil))
                      version))]
      (f))))

(deftest two-callers-bringing-a-tenant-up-to-date-together-both-succeed
  (h/with-async-test-context [ctx {}]
    (mint! ctx "bank-reconciliation")
    (let [results (both-read-the-claim-set-before-either-writes
                    (fn [] (->> (repeatedly 2 #(future (commands/cut-over-and-convert! ctx)))
                                doall (mapv deref))))]
      (is (every? #(nil? (:cognitect.anomalies/category %)) results)
          (str "neither caller is told the tenant is not brought up to date: " (pr-str results))))))

(deftest the-conversion-the-two-callers-race-over-lands-once
  (h/with-async-test-context [ctx {}]
    (let [behaviour (do (mint! ctx "bank-reconciliation")
                        (-> (into [] (ai.obney.grain.event-store-v3.interface/read
                                       (:event-store ctx)
                                       {:tenant-id (:tenant-id ctx)
                                        :types #{:classification/behavioral-subtree-minted}}))
                            last :target-id))]
      (both-read-the-claim-set-before-either-writes
        (fn [] (->> (repeatedly 2 #(future (commands/cut-over-and-convert! ctx)))
                    doall (mapv deref))))
      (is (= 3 (count (ontology/get-claims ctx :tree-fingerprint behaviour)))
          "the body's three insights are claims once, not twice"))))
