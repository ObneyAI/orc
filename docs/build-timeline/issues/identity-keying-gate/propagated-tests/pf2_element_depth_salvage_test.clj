(ns ai.obney.orc.orc-service.pf2-element-depth-salvage-test
  "PF-2 — a declared collection write must be salvaged AT EVERY DECLARED DEPTH.

   PF-1 salvages a collection-schema write that arrives as a raw String. Its
   condition is `(and (collection-spec? spec) (string? v))` — it fires only when
   the WHOLE value is text. It has NO NOTION OF DEPTH.

   MEASURED INCIDENT: a survey profile declared

       [:sample [:vector [:map-of :string :any]]]

   and the model returned a VECTOR OF STRINGS. The top-level value is a genuine
   vector, so `(string? v)` is false, PF-1 never fires, the write fails blackboard
   validation, model-extract never runs, and the source lands ZERO concepts. The
   whole build produced an empty graph. Non-deterministic by nature — the same
   call returns maps on some attempts and strings on others, which is why it read
   as a transient for a day.

   SALVAGE IS NOT TOLERANCE. An element that cannot be parsed into its declared
   shape stays UNSALVAGEABLE and takes PF-1's existing loud-failure path, so the
   node re-asks rather than landing a lie. Dropping bad elements silently would
   be the same false-green disease one level down.

   Structure mirrors `executor_complex_write_salvage_test` exactly — same
   `execute-leaf` seam, same redefed `dscloj/predict`, same assertions on the
   resulting blackboard value.

   RED BY DESIGN: element-depth salvage does not exist yet."
  (:require [ai.obney.orc.orc-service.core.executor :as executor]
            [clojure.test :refer [deftest is testing]]
            [dscloj.core :as dscloj]))

(def test-blackboard
  {:question {:key :question :schema :string :value "Profile the source." :version 1}
   ;; the exact shape from the incident: a vector whose ELEMENT is a map
   :sample {:key :sample :schema [:vector [:map-of :string :any]] :value nil :version 0}})

(def base-node
  {:id #uuid "00000000-0000-0000-0000-00000000f002"
   :type :leaf
   :executor :ai
   :model "fake/model"
   :instruction "Return representative row maps."
   :reads [:question]
   :writes [:sample]})

(defn- predict-returning [outputs]
  (fn [_provider _module _inputs _options]
    {:outputs outputs
     :usage {:prompt-tokens 10 :completion-tokens 10 :total-tokens 20}
     :model "fake/model"
     :raw-response (pr-str outputs)}))

;; obligation: rule-success.SalvageDeclaredCollectionWrites
(deftest vector-of-edn-string-elements-is-salvaged-elementwise
  (testing "the incident shape: a genuine vector whose ELEMENTS are EDN text.
            PF-1's top-level check passes, so only depth-aware salvage can save it"
    (with-redefs [dscloj/predict
                  (predict-returning
                   {:sample ["{\"code\" \"15-1252.00\" \"title\" \"Software Developers\"}"
                             "{\"code\" \"29-1141.00\" \"title\" \"Registered Nurses\"}"]})]
      (let [result (executor/execute-leaf base-node test-blackboard :openrouter)
            sample (get-in result [:outputs :sample])]
        (is (= :success (:status result)))
        (is (vector? sample) "still a vector")
        (is (every? map? sample)
            "and EVERY element is now a parsed MAP — this is the whole slice")
        (is (= "15-1252.00" (get (first sample) "code")))))))

;; obligation: invariant.NoDeclaredCollectionLandsAsText
(deftest no-element-of-a-declared-collection-lands-as-text
  (testing "the invariant, stated as a property: nothing under a declared
            collection write may remain text once the node reports success"
    (with-redefs [dscloj/predict
                  (predict-returning
                   {:sample ["{\"a\" 1}" "{\"b\" 2}"]})]
      (let [result (executor/execute-leaf base-node test-blackboard :openrouter)]
        (when (= :success (:status result))
          (is (not-any? string? (get-in result [:outputs :sample]))
              "a successful node never leaves declared-collection elements as text"))))))

(deftest an-unsalvageable-element-fails-loudly-and-is-not-dropped
  (testing "SALVAGE IS NOT TOLERANCE — an element that cannot be parsed into its
            declared shape must take the loud-failure path, never be silently
            dropped. Dropping is the same false-green disease one level down"
    (with-redefs [dscloj/predict
                  (predict-returning
                   {:sample ["{\"a\" 1}" "this is not a map at all"]})]
      (let [result (executor/execute-leaf base-node test-blackboard :openrouter)]
        (is (not= :success (:status result))
            "the node does NOT report success with a mangled collection")
        (is (not= 1 (count (get-in result [:outputs :sample])))
            "and the bad element was not quietly discarded to make it pass")))))

;; --- regression guards: PF-1's existing behaviour must be untouched ---

(deftest whole-value-string-salvage-still-works
  (testing "REGRESSION GUARD — PF-1's original case (the ENTIRE value is text)
            must keep working exactly as before"
    (with-redefs [dscloj/predict
                  (predict-returning {:sample "[{\"a\" 1} {\"b\" 2}]"})]
      (let [result (executor/execute-leaf base-node test-blackboard :openrouter)
            sample (get-in result [:outputs :sample])]
        (is (= :success (:status result)))
        (is (vector? sample))
        (is (every? map? sample))))))

(deftest already-correct-elements-are-untouched
  (testing "REGRESSION GUARD — a well-formed answer costs nothing and is not
            re-parsed or reshaped"
    (with-redefs [dscloj/predict
                  (predict-returning {:sample [{"a" 1} {"b" 2}]})]
      (let [result (executor/execute-leaf base-node test-blackboard :openrouter)]
        (is (= :success (:status result)))
        (is (= [{"a" 1} {"b" 2}] (get-in result [:outputs :sample]))
            "byte-identical to what the model returned")))))
