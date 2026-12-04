(ns ai.obney.orc.ontology.ev6-explicit-safety-cap-overflow-inspection-test
  "Inspection regression: a schema-valid CQ budget at the largest supported
   integer must not overflow while deriving the strictly larger execution cap
   after the Evolution start fact has already landed."
  (:require [clojure.test :refer [deftest is testing]]
            [cognitect.anomalies :as anom]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.ontology.ev6-execution-safety-cap-test :as fixture]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.orc-service.interface :as orc]
            [ai.obney.orc.orc-service.test-helpers :as h]))

(deftest unrepresentable-explicit-safety-cap-is-rejected-before-durable-start
  (testing "admission fails closed instead of orphaning an unlinked running run"
    (h/with-async-test-context [ctx]
      (#'fixture/publish-capped-loop! ctx)
      (let [ontology-id
            (:ontology-id
             (ontology/create-ontology!
              ctx {:name (str "EV-6 explicit safety-cap overflow inspection "
                              (random-uuid))
                   :scope :custom}))
            run-id (random-uuid)
            request
            (assoc (#'fixture/request ontology-id run-id)
                   :budget {:limits [{:dimension :model-calls
                                      :amount 3
                                      :enforcement :enforced}
                                     {:dimension :cq-interventions
                                      :amount Long/MAX_VALUE
                                      :enforcement :enforced}]})
            result
            (try
              (ontology/run-evolution! ctx request)
              (catch Throwable throwable throwable))
            started-events
            (into []
                  (es/read (:event-store ctx)
                           {:tenant-id (:tenant-id ctx)
                            :types #{:ontology/evolution-run-started}
                            :tags #{[:evolution-run run-id]}}))
            trace-id
            (java.util.UUID/nameUUIDFromBytes
             (.getBytes
              (str ontology/canonical-evolution-workflow-name "/" run-id)
              java.nio.charset.StandardCharsets/UTF_8))]
        (is (not (instance? Throwable result))
            (str "public admission threw instead of returning an anomaly: "
                 result))
        (is (= ::anom/incorrect (::anom/category result)) (pr-str result))
        (is (nil? (ontology/get-evolver-run ctx run-id)))
        (is (empty? started-events) (pr-str started-events))
        (is (nil? (orc/get-tick ctx trace-id)))))))
