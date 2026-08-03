(ns ai.obney.orc.ontology.pf1-delegate-error-recovery-test
  "PF-1 — delegate failures surface the failing leaf's error.

   The live incident: a delegated tree's inner leaf failed (a String landed
   where a map was declared → ClassCastException in the downstream :code
   node), but `dsl/execute` reports a tree ROOT failure with `:error nil`
   (leaf errors are not aggregated), so `delegate-subbehavior!` returned
   `{:status :failure :error nil}` and the pipeline report said
   `:failed-at-survey :error nil` — costing a full forensic session.

   Now: when the delegate result is non-:success AND `:error` is nil,
   `delegate-subbehavior!` recovers the first failing leaf's error from the
   tick lineage's `:sheet/node-execution-completed` events (bounded,
   failure-path-only event-store read; never throws — nothing recoverable
   keeps nil)."
  (:require [clojure.test :refer [deftest testing is]]
            [clojure.string :as str]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.interface :as dsl]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(defn exploding-code
  "The hermetic stand-in for the incident's downstream :code leaf: it throws
   with the incident's diagnosis-bearing message."
  [{:keys [_inputs]}]
  (throw (ex-info (str "class java.lang.String cannot be cast to class "
                       "clojure.lang.Associative (test surrogate)")
                  {})))

(defn- register-exploding-target!
  [ctx]
  (dsl/build-workflow!
   ctx (dsl/workflow "pf1/exploding-target@v1"
         (dsl/blackboard {:in :string :out :string})
         (dsl/sequence "target-root"
           (dsl/code "target-code"
             :fn "ai.obney.orc.ontology.pf1-delegate-error-recovery-test/exploding-code"
             :reads [:in]
             :writes [:out])))))

(deftest failed-delegate-surfaces-the-failing-leafs-error-test
  (testing "a delegated tree whose leaf throws E returns
            {:status :failure :error <contains E>} across the delegate seam —
            never :error nil"
    (h/with-async-test-context [ctx]
      (let [target-id (register-exploding-target! ctx)
            r (ce/delegate-subbehavior!
               ctx {:central-name "pf1/central-exploding@v1"
                    :target-sheet-id target-id
                    :bb-schema {:in :string :out :string}
                    :reads [:in]
                    :writes [:out]
                    :inputs {"in" "hi"}
                    :timeout-ms 20000})]
        (is (not= :success (:status r)) "the delegate fails honestly")
        (is (string? (:error r))
            "the report carries a REAL error string — the nil-error report was
             the incident's forensic cost")
        (is (str/includes? (str (:error r)) "cannot be cast")
            "the error is the FAILING LEAF's error, recovered from the tick
             lineage's node-execution events")))))

(deftest nil-error-result-recovers-the-leafs-error-from-the-store-test
  (testing "the INCIDENT shape: the execute result reaches the seam with
            :error nil even though a leaf in the tick lineage failed with a
            real error (the RLM terminal path returns the tree's error only
            as :phase2-error — no top-level :error — so nothing upstream
            carries it). Simulated by running the REAL delegation (real
            events land in the store) and stripping :error off the watchdog
            result. delegate-subbehavior! must recover the leaf's error from
            the tick lineage's :sheet/node-execution-completed events."
    (h/with-async-test-context [ctx]
      (let [target-id (register-exploding-target! ctx)
            real-watchdog ce/execute-with-progress-watchdog]
        (with-redefs [ce/execute-with-progress-watchdog
                      (fn [caps]
                        ;; run the REAL delegation — the store gets the real
                        ;; failing-leaf events — then erase the top-level
                        ;; error exactly as the RLM terminal path does.
                        (assoc (real-watchdog caps) :error nil))]
          (let [r (ce/delegate-subbehavior!
                   ctx {:central-name "pf1/central-nil-error@v1"
                        :target-sheet-id target-id
                        :bb-schema {:in :string :out :string}
                        :reads [:in]
                        :writes [:out]
                        :inputs {"in" "hi"}
                        :timeout-ms 20000})]
            (is (not= :success (:status r)))
            (is (string? (:error r))
                "the nil error is RECOVERED — never reported as :error nil")
            (is (str/includes? (str (:error r)) "cannot be cast")
                "the recovered error is the first failing leaf's error")))))))

(deftest nothing-recoverable-keeps-nil-and-never-throws-test
  (testing "when the tick lineage holds NO failing node-execution events (the
            execution never ran — e.g. an early watchdog abort), the recovery
            finds nothing, keeps :error nil, and NEVER throws"
    (h/with-async-test-context [ctx]
      (let [target-id (register-exploding-target! ctx)]
        (with-redefs [ce/execute-with-progress-watchdog
                      ;; nothing executes → no events for this tick at all
                      (fn [_caps] {:status :failure :error nil})]
          (let [r (ce/delegate-subbehavior!
                   ctx {:central-name "pf1/central-no-events@v1"
                        :target-sheet-id target-id
                        :bb-schema {:in :string :out :string}
                        :reads [:in]
                        :writes [:out]
                        :inputs {"in" "hi"}
                        :timeout-ms 5000})]
            (is (= :failure (:status r)) "the status mapping is unchanged")
            (is (nil? (:error r))
                "nothing recoverable → nil is kept honestly (no fabricated error)")))))))
