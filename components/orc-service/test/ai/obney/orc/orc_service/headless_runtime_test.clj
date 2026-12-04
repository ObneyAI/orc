(ns ai.obney.orc.orc-service.headless-runtime-test
  "Guards the JVM mode required by deterministic document-rendering tests.

   PDFBox and other document libraries can lazily initialize AWT. The ORC test
   runtime has no UI contract, so it must stay headless and never register a
   native macOS application while a long brick run is in progress."
  (:require [clojure.test :refer [deftest is]]))

(deftest orc-test-runtime-is-headless
  (is (java.awt.GraphicsEnvironment/isHeadless)
      "the ORC test JVM must not initialize a native desktop application"))
