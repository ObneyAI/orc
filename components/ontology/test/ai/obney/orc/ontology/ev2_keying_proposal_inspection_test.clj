(ns ai.obney.orc.ontology.ev2-keying-proposal-inspection-test
  "Adversarial public-boundary checks added during independent EV-2 inspection."
  (:require [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.ontology.ev2-keying-proposal-contract-test]
            [ai.obney.orc.ontology.interface :as ontology]
            [cognitect.anomalies :as anom]))

(defn- contract-helper [helper]
  (ns-resolve 'ai.obney.orc.ontology.ev2-keying-proposal-contract-test
              (symbol (name helper))))

(defn- suppress-once! [^Throwable primary ^Throwable cleanup-failure]
  (when (and (not (identical? primary cleanup-failure))
             (not-any? #(identical? cleanup-failure %)
                       (.getSuppressed primary)))
    (.addSuppressed primary cleanup-failure))
  primary)

(defmacro ^:private with-fixture [[fixture-sym] & body]
  `(let [ctx# ((contract-helper 'create-context))
         primary# (volatile! nil)]
     (try
       (try
         (let [~fixture-sym ((contract-helper 'fixture) ctx#)]
           ~@body)
         (catch Throwable t#
           (vreset! primary# t#)
           (throw t#)))
       (finally
         (try
           ((contract-helper 'stop-context!) ctx#)
           (catch Throwable cleanup-failure#
             (if-let [primary-failure# @primary#]
               (suppress-once! primary-failure# cleanup-failure#)
               (throw cleanup-failure#))))))))

(def valid-proposal
  {:entity-type "Account"
   :proposed-keying {:entity-type "Account"
                     :keying-fields #{"tenant id" "account id"}}
   :justification "Account identity is tenant-scoped in this source."})

(deftest body-failure-remains-primary-when-fixture-cleanup-also-fails
  (let [body-failure (ex-info "body failed" {:phase :body})
        cleanup-failure (ex-info "cleanup failed" {:phase :cleanup})
        thrown
        (try
          (with-redefs [contract-helper
                        (fn [helper]
                          (case (keyword (name helper))
                            :create-context (constantly {:test/context true})
                            :fixture (fn [ctx] {:ctx ctx})
                            :stop-context! (fn [_] (throw cleanup-failure))))]
            (with-fixture [_]
              (throw body-failure)))
          nil
          (catch Throwable t
            t))]
    (is (identical? body-failure thrown)
        "cleanup must not replace the failure raised by the fixture body")
    (is (= [cleanup-failure] (vec (.getSuppressed ^Throwable thrown)))
        "the distinct cleanup failure is suppressed exactly once")))

(deftest cleanup-only-failure-remains-primary
  (let [cleanup-failure (ex-info "cleanup failed" {:phase :cleanup})
        thrown
        (try
          (with-redefs [contract-helper
                        (fn [helper]
                          (case (keyword (name helper))
                            :create-context (constantly {:test/context true})
                            :fixture (fn [ctx] {:ctx ctx})
                            :stop-context! (fn [_] (throw cleanup-failure))))]
            (with-fixture [_]
              :body-succeeded))
          nil
          (catch Throwable t
            t))]
    (is (identical? cleanup-failure thrown)
        "a cleanup failure is primary when fixture setup and body succeeded")
    (is (empty? (.getSuppressed ^Throwable thrown))
        "a cleanup-only failure has no fabricated suppressed failures")))

(deftest context-construction-failure-is-not-masked-or-cleaned-as-acquired
  (let [constructor-failure (ex-info "context construction failed"
                                     {:phase :constructor})
        cleanup-calls (atom 0)
        thrown
        (try
          (with-redefs [contract-helper
                        (fn [helper]
                          (case (keyword (name helper))
                            :create-context (fn [] (throw constructor-failure))
                            :fixture (fn [_] (throw (AssertionError.
                                                    "fixture must not run")))
                            :stop-context! (fn [_] (swap! cleanup-calls inc))))]
            (with-fixture [_]
              (throw (AssertionError. "body must not run"))))
          nil
          (catch Throwable t
            t))]
    (is (identical? constructor-failure thrown)
        "context construction rethrows its identical primary failure")
    (is (zero? @cleanup-calls)
        "cleanup is not called when no context was acquired")))

(deftest fixture-setup-failure-remains-primary-when-cleanup-also-fails
  (let [fixture-failure (ex-info "fixture setup failed" {:phase :fixture})
        cleanup-failure (ex-info "cleanup failed" {:phase :cleanup})
        thrown
        (try
          (with-redefs [contract-helper
                        (fn [helper]
                          (case (keyword (name helper))
                            :create-context (constantly {:test/context true})
                            :fixture (fn [_] (throw fixture-failure))
                            :stop-context! (fn [_] (throw cleanup-failure))))]
            (with-fixture [_]
              (throw (AssertionError. "body must not run"))))
          nil
          (catch Throwable t
            t))]
    (is (identical? fixture-failure thrown)
        "cleanup must not replace a fixture-setup failure")
    (is (= [cleanup-failure] (vec (.getSuppressed ^Throwable thrown)))
        "fixture setup retains the distinct cleanup failure exactly once")))

(deftest proposal-command-is-tenant-and-pass-owned
  (testing "authorization and tenant projection ownership fail closed"
    (with-fixture [fx]
      (let [{:keys [ctx run-id passes]} fx
          pass-id (:pass-id (first passes))
          unauthorized (ontology/record-keying-proposal!
                        (dissoc ctx :tenant-id)
                        {:pass-id pass-id :proposal valid-proposal})
          other-tenant (ontology/record-keying-proposal!
                        (assoc ctx :tenant-id (random-uuid))
                        {:pass-id pass-id :proposal valid-proposal})
          unknown (ontology/record-keying-proposal!
                   ctx {:pass-id (random-uuid) :proposal valid-proposal})]
      (is (= ::anom/forbidden (::anom/category unauthorized)))
      (is (= ::anom/not-found (::anom/category other-tenant)))
      (is (= ::anom/not-found (::anom/category unknown)))
      (is (= [] (:keying-proposals
                 (first (ontology/get-source-passes ctx run-id)))))))))

(deftest malformed-proposals-never-land
  (testing "blank, mismatched, sequential, empty, and unknown fields cannot become proposals"
    (with-fixture [fx]
      (let [{:keys [ctx run-id passes]} fx
          pass-id (:pass-id (first passes))
          proposals [(assoc valid-proposal :entity-type " ")
                     (assoc valid-proposal :justification "")
                     (assoc-in valid-proposal [:proposed-keying :entity-type] "Other")
                     (assoc-in valid-proposal [:proposed-keying :keying-fields]
                               ["tenant id" "account id"])
                     (assoc-in valid-proposal [:proposed-keying :keying-fields] #{})
                     (assoc valid-proposal :accept? true)]]
      (doseq [proposal proposals]
        (is (some? (::anom/category
                    (ontology/record-keying-proposal!
                     ctx {:pass-id pass-id :proposal proposal})))
            (str "must reject malformed proposal: " proposal)))
      (is (= [] (:keying-proposals
                 (first (ontology/get-source-passes ctx run-id)))))))))
