(ns ai.obney.orc.ontology.o10-minted-behaviour-reachable-test
  "A behaviour an agent mints through the sandbox's `mint-behavior!` is found by a
   description search at the `:behavioral-subtree` granularity, in the async context the
   live adaptive-loop tests run in (pubsub and every todo processor). The context carries the
   description index only when it is asked for: a description search of a context that
   defines no index finds nothing, by design (`without-a-description-index-a-search-finds-
   nothing`), so a live test that searches must run in a context that defines it.

   The index loads the ColBERT companion's native tokenizer. A JVM loads a native library
   into one classloader only, and poly runs every project in one JVM, so this namespace sits
   with the ontology-service tests, which run once, in the aggregate project."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.core.logic :as service-logic]
            [ai.obney.orc.orc-service.core.todo-processors :as service-processors]
            [ai.obney.orc.orc-service.ontology-indexes-support]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is testing]]))

(def ^:private summary
  "Reconciles a bank statement against the ledger and flags unmatched payments.")

(defn- mint-body []
  {:capabilities ["a capability"] :strengths [] :weaknesses []
   :representative-uses ["a use"] :avoid-when ["the task is unrelated"]
   :summary summary :version 1 :consolidated-from-event-count 0})

(defn- sandbox-mint!
  "Run the sandbox's own `mint-behavior!` primitive, as a researcher's code does."
  [ctx]
  (let [rlm-ctx (service-processors/build-rlm-context
                 {:mint-offered? true
                  :provider :openrouter
                  :blackboard {}
                  :declared-writes [:result]
                  :event-store (:event-store ctx)
                  :tenant-id (:tenant-id ctx)
                  :cache (:cache ctx)
                  :command-registry (:command-registry ctx)
                  :sheet-id (random-uuid)
                  :tick-id (random-uuid)})
        exec (service-logic/execute-rlm-code
              rlm-ctx (str "(mint-behavior! \"bank-reconciliation\" " (pr-str (mint-body)) ")"))]
    (when (:error exec) (throw (ex-info "sandbox mint failed" {:exec exec})))
    (java.util.UUID/fromString (:raw-result exec))))

(defn- search [ctx]
  (ontology/search-descriptions ctx {:query "reconcile bank statement against ledger"
                                     :k 5 :granularity :behavioral-subtree}))

(deftest a-sandbox-minted-behaviour-is-found-by-description-search
  (h/with-async-test-context [ctx {:ontology-indexes? true}]
    (let [minted (sandbox-mint! ctx)]
      (is (h/settle-until! #(seq (search ctx)) :timeout-ms 30000))
      (let [rows (search ctx)]
        (is (= 1 (count rows)))
        (is (= (str minted) (str (-> rows first :document-metadata :target-id))))
        (is (= :behavioral-subtree (-> rows first :document-metadata :granularity)))))))

(deftest the-live-test-gate-defines-the-description-indexes
  (is (true? (h/ontology-indexes-default? "true")))
  (is (true? (h/ontology-indexes-default? " TRUE ")))
  (is (false? (h/ontology-indexes-default? "false")))
  (is (false? (h/ontology-indexes-default? nil))))
