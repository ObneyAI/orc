#!/usr/bin/env bb

(ns lint-no-any-schemas-test
  (:require [clojure.test :refer [deftest is]]))

(load-file "scripts/lint_no_any_schemas.bb")
(alias 'lint 'lint-no-any-schemas)

(defn- hits [source]
  (vec (lint/any-hits-in-file "components/x/src/x/interface/schemas.clj" source)))

(deftest a-field-typed-any-in-a-schema-map-is-found
  (is (= [{:file "components/x/src/x/interface/schemas.clj" :schema-key :x/created :field :value}]
         (hits "(defschemas events {:x/created [:map [:value :any]]})"))))

(deftest a-schema-map-wrapped-in-a-call-is-read
  (is (= [{:file "components/x/src/x/interface/schemas.clj" :schema-key :x/merged :field :current}]
         (hits "(defschemas events
                  (names/with-legacy-aliases
                   :events
                   {:x/merged [:map [:source [:map [:current {:optional true} :any]]]]}))"))))

(deftest any-as-an-enum-value-is-not-a-schema
  (is (= [] (hits "(defschemas commands {:x/run [:map [:failure-policy [:enum :all :any]]]})"))))

(let [{:keys [fail error]} (clojure.test/run-tests 'lint-no-any-schemas-test)]
  (System/exit (if (zero? (+ fail error)) 0 1)))
