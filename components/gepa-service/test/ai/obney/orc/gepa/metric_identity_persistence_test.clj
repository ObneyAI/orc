(ns ai.obney.orc.gepa.metric-identity-persistence-test
  (:require [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.orc.gepa.core.logic :as logic]
            [ai.obney.orc.gepa.interface :as gepa]
            [ai.obney.orc.orc-service.interface :as sheet]
            [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.test :refer [deftest is]]))

(defmacro ^:private with-workflow [[ctx sheet-id] & body]
  `(let [provider# (keyword (str "gepa-metric-identity-" (random-uuid)))]
     (sheet/register-provider! provider# {:provider :scripted :reply-fn (fn [_#] {:answer "a"})})
     (h/with-async-test-context [~ctx {:context {:llm-provider provider#}}]
       (let [~sheet-id (sheet/build-workflow! ~ctx
                         (sheet/workflow (str "gepa-metric-identity-" (random-uuid))
                           (sheet/blackboard {:question :string :answer :string})
                           (sheet/llm "answer" :instruction "Answer."
                                      :reads [:question] :writes [:answer])))]
         ~@body))))

(deftest optimization-persists-the-metric-before-evaluation-can-start
  (with-workflow [ctx sheet-id]
    (let [started (gepa/optimize! ctx
                    {:sheet-id sheet-id :trainset [{"question" "q"}]
                     :valset [{"question" "q"}]
                     :metric-fn (fn [_ _] {:score 0.8 :feedback "Original metric"})
                     :metric-id "domain/evidence" :metric-revision "2"
                     :metric-retry-safe? true :config {:max-metric-calls 1}
                     :block? true})
          opt (:optimization-id started)
          event (first (into [] (es/read (:event-store ctx)
                                {:tenant-id (:tenant-id ctx)
                                 :types #{:gepa/optimization-started}
                                 :tags #{[:optimization opt]}})))
          descriptor (:metric-descriptor event)]
      (is (uuid? opt) (pr-str started))
      (is (= {:kind :custom :metric-id "domain/evidence" :revision "2"
              :retry-safe? true}
             (select-keys descriptor [:kind :metric-id :revision :retry-safe?])))
      (is (= descriptor (:metric-descriptor (gepa/get-optimization-summary ctx opt))))
      (when descriptor
        (is (= {:score 0.8 :feedback "Original metric"}
               ((:metric-fn (logic/resolve-metric ctx descriptor)) {} {})))
        (logic/unregister! ctx descriptor)
        (is (= :metric-registration-missing
               (:reason (logic/resolve-metric ctx descriptor))))))))

(deftest omitted-configuration-uses-the-public-defaults
  (with-workflow [ctx sheet-id]
    (let [started (gepa/optimize! ctx {:sheet-id sheet-id
                                      :trainset [{"question" "q"}]
                                      :valset [{"question" "q"}]})]
      (is (uuid? (:optimization-id started)) (pr-str started))
      (is (= 50 (get-in started [:config :max-metric-calls]))))))
