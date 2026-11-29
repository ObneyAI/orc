(ns ai.obney.orc.integrations.fake-provider.interface
  "Test-only provider that declares its operations as data, the way a package
   with no dependency on the integrations brick does.")

(defn ping [] :pong)

(def integration-capabilities
  {:ping #'ping})
