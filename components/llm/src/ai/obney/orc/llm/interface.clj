(ns ai.obney.orc.llm.interface
  "ORC's provider-facing structured prediction boundary."
  (:require [ai.obney.orc.llm.core :as core]))

(def predict core/predict)
(def predict-stream-v2 core/predict-stream-v2)
(def decode-provider-value core/decode-provider-value)
(def register-provider! core/register-provider!)
(def scripted-provider-requests core/scripted-provider-requests)
(def unrepresentable-input core/unrepresentable-input)
(def quick-setup! core/quick-setup!)
(def list-providers core/list-providers)

(def preflight-provider! core/preflight-provider!)
(def transport-timeout? core/transport-timeout?)
(def close-reply-maps core/close-reply-maps)
(def close-unmarked-reply-maps core/close-unmarked-reply-maps)
