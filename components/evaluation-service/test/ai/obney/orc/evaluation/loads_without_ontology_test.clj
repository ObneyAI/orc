(ns ai.obney.orc.evaluation.loads-without-ontology-test
  "Judges are a capability of their own: evaluation loads, and its
   learning-judges switch decides a REPL researcher's default judges, in a JVM
   whose classpath holds no ontology. The test starts that JVM with this
   test's classpath minus every root that provides an ontology namespace.
   Derived from E11 and from evaluation owning the learning-judges switch."
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.test :refer [deftest is]])
  (:import [java.io File]
           [java.util.concurrent TimeUnit]
           [java.util.jar JarFile]))

(def ^:private ontology-packages ["ai/obney/orc/ontology/" "ai/obney/ontology/"])

(defn- provides-ontology?
  "True when a classpath root holds a namespace of ORC's ontology service or of
   the ontology library, whatever the root is called."
  [root]
  (let [f (io/file root)]
    (cond
      (.isDirectory f) (boolean (some #(.isDirectory (io/file f %)) ontology-packages))
      (and (.isFile f) (str/ends-with? root ".jar"))
      (with-open [jar (JarFile. f)]
        (boolean (some (fn [entry] (some #(str/starts-with? (.getName entry) %) ontology-packages))
                       (enumeration-seq (.entries jar)))))
      :else false)))

(defn- classpath-without-ontology []
  (->> (str/split (h/fresh-jvm-classpath) (re-pattern (java.util.regex.Pattern/quote File/pathSeparator)))
       (remove provides-ontology?)
       (str/join File/pathSeparator)))

(defn- evaluation-namespaces
  "Every namespace in evaluation's source tree."
  []
  (let [dir (.getParentFile (io/file (io/resource "ai/obney/orc/evaluation/interface.clj")))
        src-root (-> dir .getParentFile .getParentFile .getParentFile .getParentFile)]
    (sort (for [^File f (file-seq dir)
                :when (str/ends-with? (.getName f) ".clj")]
            (-> (str (.relativize (.toPath src-root) (.toPath f)))
                (str/replace #"\.clj$" "")
                (str/replace File/separator ".")
                (str/replace "_" "-"))))))

(deftest evaluation-loads-without-ontology-on-the-classpath
  (let [dir (.toFile (java.nio.file.Files/createTempDirectory "orc-evaluation-without-ontology-" (make-array java.nio.file.attribute.FileAttribute 0)))
        out (io/file dir "result.edn")
        console (io/file dir "console.txt")
        namespaces (evaluation-namespaces)
        java (str (System/getProperty "java.home") "/bin/java")
        command (into [java "--add-opens=java.base/java.nio=ALL-UNNAMED" "--add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
                       "-Xmx768m" "-cp" (classpath-without-ontology) "clojure.main" "-m"
                       "ai.obney.orc.evaluation.without-ontology-worker" (str out)]
                      namespaces)
        process (-> (ProcessBuilder. ^java.util.List command)
                    (.redirectErrorStream true)
                    (.redirectOutput console)
                    (.start))]
    (try
      (let [exited? (.waitFor process 180 TimeUnit/SECONDS)]
        (is exited? (h/worker-diagnostic "The evaluation JVM did not finish" process console))
        (when exited?
          (is (zero? (.exitValue process)) (h/worker-diagnostic "The evaluation JVM failed" process console)))
        (is (some #{"ai.obney.orc.evaluation.interface"} namespaces) "evaluation's source namespaces were found")
        (when (.exists out)
          (let [{:keys [absent loaded judges]} (edn/read-string (slurp out))]
            (is (every? true? (vals absent)) (str "no ontology namespace is on the classpath: " absent))
            (is (= namespaces loaded) "every evaluation namespace loads")
            (is (= #{} (:off judges)) "with the switch off, a REPL researcher has no default judges")
            (is (= #{:heuristic-structural :grounding :reasoning :completeness :instruction-following} (:on judges))
                "with the switch on, it has the five default judges"))))
      (finally
        (when (.isAlive process)
          (.destroyForcibly process)
          (.waitFor process 10 TimeUnit/SECONDS))))))
