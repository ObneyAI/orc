(ns ai.obney.orc.orc-service.gepa-recovery-evidence
  "Opt-in full GEPA test evidence; observers preserve actual workflow-node model calls and metric calls and their results."
  (:require [ai.obney.orc.gepa.core.logic :as logic]
            [clojure.java.io :as io]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.orc-service.living-description-evidence :as evidence]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.orc.orc-service.core.todo-processors :as service-processors]))

(defn capture-test [f]
  (if-let [root (System/getenv "ORC_GEPA_EVIDENCE_DIR")]
    (let [directory (str (io/file root (str (random-uuid))))
          contexts (atom [])
          create-context h/create-async-test-context
          stop-store es/stop
          execute-ai service-processors/execute-ai
          invoke-metric logic/invoke-once!]
      (evidence/capture-http (str directory "/http")
        #(with-redefs
           [h/create-async-test-context
            (fn [& args]
              (let [ctx (apply create-context args)]
                (swap! contexts conj ctx)
                ctx))
            service-processors/execute-ai
            (fn [node blackboard provider & args]
              (let [options (:options (apply hash-map args))]
                (binding [evidence/*execution*
                          (merge {:kind :workflow-node :node-id (:id node)
                                  :node-name (:name node)}
                                 (select-keys options [:tick-id :node-attempt :exec-context]))]
                  (apply execute-ai node blackboard provider args))))
            logic/invoke-once!
            (fn [ctx descriptor input output]
              (binding [evidence/*execution*
                        {:kind :gepa-metric :metric-id (:metric-id descriptor)
                         :metric-revision (:revision descriptor)}]
                (invoke-metric ctx descriptor input output)))
            es/stop
            (fn [store]
              (doseq [[index ctx] (map-indexed vector @contexts)
                      :when (identical? store (:event-store ctx))]
                (try
                  (evidence/write-evidence! directory (str "context-" index)
                    {:tenant-id (:tenant-id ctx) :events (h/read-all-events ctx)})
                  (catch Throwable error
                    (evidence/write-evidence! directory (str "context-" index "-error")
                      {:error-class (.getName (class error))}))))
              (stop-store store))]
           (f))))
    (f)))
