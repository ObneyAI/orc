(ns ai.obney.orc.evaluation.without-ontology-worker
  "Runs in a fresh JVM whose classpath holds no ontology, for
   `loads-without-ontology-test`. It writes one EDN map to the file its first
   argument names:
   - whether each ontology namespace is absent from the classpath
   - the evaluation namespaces, named by the other arguments, that loaded
   - the default judges a REPL researcher node gets with the learning-judges
     switch off and then on"
  (:require [ai.obney.grain.time.interface :as time]
            [ai.obney.orc.evaluation.core.commands]
            [ai.obney.orc.evaluation.core.read-models]
            [ai.obney.orc.evaluation.interface :as evaluation]
            [ai.obney.orc.evaluation.interface.schemas]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.java.io :as io]))

(def ontology-resources
  "One namespace of ORC's ontology service and one of the ontology library."
  ["ai/obney/orc/ontology/interface.clj" "ai/obney/ontology/interface.clj"])

(defn- command! [ctx command]
  (h/run-and-apply! ctx (merge {:command/id (random-uuid) :command/timestamp (time/now)} command)))

(defn- judge-types [ctx sheet-id node-id]
  (set (map #(get-in % [:judge-config :type]) (evaluation/get-effective-judges-for-node ctx sheet-id node-id))))

(defn- default-judges-off-then-on []
  (h/with-async-test-context [ctx]
    (let [sheet-id (-> (command! ctx {:command/name :sheet/create-sheet :name "Judges without ontology"})
                       :command-result/events first :sheet-id)
          node-id (-> (command! ctx {:command/name :sheet/create-node :sheet-id sheet-id :type :repl-researcher})
                      :command-result/events first :node-id)
          off (judge-types ctx sheet-id node-id)]
      (command! ctx {:command/name :evaluation/set-learning-judges-enabled :enabled? true})
      {:off off :on (judge-types ctx sheet-id node-id)})))

(defn -main [out & namespaces]
  (let [absent (into {} (map (juxt identity #(nil? (io/resource %)))) ontology-resources)
        loaded (mapv (fn [n] (require (symbol n)) n) namespaces)]
    (spit out (pr-str {:absent absent :loaded loaded :judges (default-judges-off-then-on)}))
    (shutdown-agents)
    (System/exit 0)))
