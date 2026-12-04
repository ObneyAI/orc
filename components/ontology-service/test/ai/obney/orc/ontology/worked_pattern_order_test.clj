(ns ai.obney.orc.ontology.worked-pattern-order-test
  "A worked pattern a campaign proved is offered before one that was only emitted more often:
   the assembled strengths list the more corroborated first, and keep the support order within
   equal corroboration."
  (:require [ai.obney.orc.ontology.core.read-models]
            [ai.obney.orc.ontology.core.queries]
            [ai.obney.orc.ontology.core.commands]
            [ai.obney.orc.ontology.interface :as ontology]
            [ai.obney.orc.ontology.interface.schemas]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.ontology.description-search-parity :as parity]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.time.interface :as time]
            [clojure.test :refer [deftest is]]))

(defmacro ^:private with-ctx [[sym] & body]
  `(let [~sym (parity/fresh-ctx {})] (try ~@body (finally (parity/stop-ctx ~sym)))))

(def ^:private target :alpha)

(defn- decide! [ctx deltas]
  (let [result (cp/process-command
                (assoc ctx :command
                       {:command/name :living-description/record-claim-deltas
                        :command/id (random-uuid) :command/timestamp (time/now)
                        :granularity :node-type :target-identifier target :evidence-event-count 0
                        :claim-set-version (ontology/get-claim-set-version ctx :node-type target)
                        :deltas deltas}))]
    (when (:cognitect.anomalies/category result) (throw (ex-info "rejected" {:result result})))))

(defn- add! [ctx content]
  (decide! ctx [{:operation :add :kind :strength :content content :episodes []
                 :from-legacy-corpus false :evidence-basis :authored}])
  (first (filter #(= content (:content %)) (ontology/get-claims ctx :node-type target))))

(defn- reinforce! [ctx claim basis n]
  (dotimes [_ n]
    (decide! ctx [{:operation :support :target-claim (:claim-id claim) :kind :strength
                   :content (:content claim) :episodes [] :from-legacy-corpus false
                   :evidence-basis basis}])))

(defn- traits [ctx]
  (mapv :trait (:strengths (ontology/get-description ctx :node-type target))))

(deftest a-campaign-proved-pattern-precedes-one-only-emitted-more-often
  (with-ctx [ctx]
    (let [emitted (add! ctx "emitted often")
          proved (add! ctx "proved once")]
      (reinforce! ctx emitted :authored 3)
      (reinforce! ctx proved :campaign-verdict 1)
      (let [by (fn [content] (first (filter #(= content (:content %)) (ontology/get-claims ctx :node-type target))))]
        (is (< (:support (by "proved once")) (:support (by "emitted often")))
            "precondition: the emitted pattern has the greater support")
        (is (= 1 (:verdict-corroborations (by "proved once")))))
      (is (= ["proved once" "emitted often"] (traits ctx))))))

(deftest equal-corroboration-keeps-the-support-order
  (with-ctx [ctx]
    (let [weak (add! ctx "weak")
          strong (add! ctx "strong")]
      (reinforce! ctx weak :authored 1)
      (reinforce! ctx strong :authored 3)
      (is (= ["strong" "weak"] (traits ctx)))
      (reinforce! ctx weak :campaign-verdict 1)
      (reinforce! ctx strong :campaign-verdict 1)
      (is (= ["strong" "weak"] (traits ctx))
          "equal corroboration: the greater support leads"))))
