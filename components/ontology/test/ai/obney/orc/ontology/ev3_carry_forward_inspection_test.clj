(ns ai.obney.orc.ontology.ev3-carry-forward-inspection-test
  "Independent EV-3 inspection probe. This test deliberately exposes the
   missing runtime binding between the durable prior and the Model delegate."
  (:require [clojure.test :refer [deftest is]]
            [ai.obney.orc.ontology.core.central-evolver :as ce]))

(deftest offered-prior-must-reach-the-model-delegate-as-context
  (let [delegated (atom nil)
        prior {:entity-types [{:type "Account"
                               :kind "entity"
                               :uri-keying-fields ["account id"]}]}
        fake-delegate
        (fn [_ctx request]
          (reset! delegated request)
          {:status :success
           :outputs {:model-spec prior
                     :candidate-axioms {:axioms []}
                     :concept-drafts [{:uri "urn:account:1"
                                       :type "Account"
                                       :label "Account 1"}]
                     :relationship-drafts []
                     :extraction-report {}}})]
    (ce/delegate-model-extract!
     {}
     {:source {:type :csv :path "fixture.csv"}
      :goal "Accrete current evidence"
      :profile {}
      :landed-model-spec prior
      :landed-types #{"Account"}
      :delegate-fn fake-delegate})
    (is (= prior (get-in @delegated [:inputs "prior-model-spec-revision"]))
        "the real Model delegate must receive the exact offered prior as context")))
