(ns ai.obney.orc.llm.partial-json-test
  (:require [clojure.data.json :as json]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [ai.obney.orc.llm.core.partial-json :as partial-json]))

(defn- prefixes [text]
  (map #(subs text 0 %) (range 0 (inc (count text)))))

(deftest every-prefix-of-an-object-yields-the-values-started-so-far
  (let [text "{\"id\": \"ab\", \"n\": 42, \"ok\": true, \"gone\": null}"]
    (is (= [nil {} {} {} {} {} {} {}]
           (mapv partial-json/read-partial (take 8 (prefixes text)))))
    (is (= {:id ""} (partial-json/read-partial "{\"id\": \"")))
    (is (= {:id "a"} (partial-json/read-partial "{\"id\": \"a")))
    (is (= {:id "ab"} (partial-json/read-partial "{\"id\": \"ab\"")))
    (is (= {:id "ab" :n 4} (partial-json/read-partial "{\"id\": \"ab\", \"n\": 4")))
    (is (= {:id "ab" :n 42} (partial-json/read-partial "{\"id\": \"ab\", \"n\": 42")))
    (is (= {:id "ab" :n 42} (partial-json/read-partial "{\"id\": \"ab\", \"n\": 42, \"ok\": tru")))
    (is (= {:id "ab" :n 42 :ok true} (partial-json/read-partial "{\"id\": \"ab\", \"n\": 42, \"ok\": true")))
    (is (= {:id "ab" :n 42 :ok true :gone nil} (partial-json/read-partial text)))
    (is (= (json/read-str text :key-fn keyword) (partial-json/read-partial text)))))

(deftest a-key-whose-value_has_not_started_is_absent
  (is (= {:a 1} (partial-json/read-partial "{\"a\": 1, \"b\"")))
  (is (= {:a 1} (partial-json/read-partial "{\"a\": 1, \"b\":")))
  (is (= {:a 1} (partial-json/read-partial "{\"a\": 1, \"b\": ")))
  (is (= {:a 1} (partial-json/read-partial "{\"a\": 1, \"b")))
  (is (= {:a 1 :b ""} (partial-json/read-partial "{\"a\": 1, \"b\": \""))))

(deftest strings-decode-escapes-and-drop-an-unfinished-escape
  (is (= {:s "a\nb"} (partial-json/read-partial "{\"s\": \"a\\nb")))
  (is (= {:s "a"} (partial-json/read-partial "{\"s\": \"a\\")))
  (is (= {:s "a\""} (partial-json/read-partial "{\"s\": \"a\\\"")))
  (is (= {:s "a"} (partial-json/read-partial "{\"s\": \"a\\u")))
  (is (= {:s "a"} (partial-json/read-partial "{\"s\": \"a\\u00")))
  (is (= {:s "a"} (partial-json/read-partial "{\"s\": \"a\\u00e")))
  (is (= {:s "aé"} (partial-json/read-partial "{\"s\": \"a\\u00e9")))
  (is (= {:s "a\\"} (partial-json/read-partial "{\"s\": \"a\\\\")))
  (testing "a surrogate pair is complete only with both halves"
    (is (= {:s "a"} (partial-json/read-partial "{\"s\": \"a\\ud83d")))
    (is (= {:s "a"} (partial-json/read-partial "{\"s\": \"a\\ud83d\\ude")))
    (is (= {:s "a😀"} (partial-json/read-partial "{\"s\": \"a\\ud83d\\ude00")))))

(deftest every-string-prefix-is-a-prefix-of-the-decoded-whole
  (let [whole "x \"quoted\" \\ \n é 😀 end"
        text (json/write-str {:s whole} :escape-unicode true)]
    (doseq [p (prefixes text)]
      (let [value (:s (partial-json/read-partial p))]
        (is (or (nil? value) (.startsWith ^String whole ^String value)) p)))
    (is (= {:s whole} (partial-json/read-partial text)))))

(deftest numbers-show-the-longest-valid-prefix
  (doseq [[text expected] [["-" nil] ["-4" -4] ["4" 4] ["42" 42] ["4." 4] ["4.5" 4.5]
                           ["4.5e" 4.5] ["4.5e+" 4.5] ["4.5e+3" 4500.0] ["-0.25" -0.25]
                           ["0" 0] ["1E2" 100.0]]]
    (is (= (when (some? expected) {:n expected})
           (not-empty (partial-json/read-partial (str "{\"n\": " text))))
        text)))

(deftest literals-appear-only-once-complete
  (doseq [prefix ["t" "tr" "tru" "f" "fa" "fal" "fals" "n" "nu" "nul"]]
    (is (= {} (partial-json/read-partial (str "{\"v\": " prefix))) prefix))
  (is (= {:v true} (partial-json/read-partial "{\"v\": true")))
  (is (= {:v false} (partial-json/read-partial "{\"v\": false")))
  (is (= {:v nil} (partial-json/read-partial "{\"v\": null"))))

(deftest arrays-carry-their-items-with-the-item-in-progress-partial
  (let [text "[{\"id\": \"a\", \"n\": 1}, {\"id\": \"b\", \"n\": 22}]"]
    (is (= [] (partial-json/read-partial "[")))
    (is (= [{}] (partial-json/read-partial "[{")))
    (is (= [{:id "a" :n 1}] (partial-json/read-partial "[{\"id\": \"a\", \"n\": 1}")))
    (is (= [{:id "a" :n 1}] (partial-json/read-partial "[{\"id\": \"a\", \"n\": 1},")))
    (is (= [{:id "a" :n 1} {:id "b"}]
           (partial-json/read-partial "[{\"id\": \"a\", \"n\": 1}, {\"id\": \"b\"")))
    (is (= [{:id "a" :n 1} {:id "b" :n 2}]
           (partial-json/read-partial "[{\"id\": \"a\", \"n\": 1}, {\"id\": \"b\", \"n\": 2")))
    (is (= (json/read-str text :key-fn keyword) (partial-json/read-partial text)))))

(deftest nesting-works-at-any-depth
  (let [text "{\"a\": [[1, 2], [3, {\"b\": [\"x\", \"y\"]}]], \"c\": {\"d\": {\"e\": 5}}}"]
    (is (= {:a [[1 2] [3 {:b ["x" "y"]}]] :c {:d {:e 5}}} (partial-json/read-partial text)))
    (is (= {:a [[1 2] [3 {:b ["x" "y"]}]] :c {:d {}}}
           (partial-json/read-partial (subs text 0 (str/index-of text "\"e\"")))))
    (is (= {:a [[1 2] [3 {:b ["x"]}]]}
           (partial-json/read-partial "{\"a\": [[1, 2], [3, {\"b\": [\"x\"")))))
  (doseq [text ["{\"a\": [[1, 2], [3, {\"b\": [\"x\", \"y\"]}]], \"c\": {\"d\": {\"e\": 5.5, \"f\": \"g\\n\"}}}"
                "[true, false, null, -1.5e2, \"s\", [], {}]"
                "  {\"a\" : 1 }  "]]
    (is (= (json/read-str text :key-fn keyword) (partial-json/read-partial text)))
    (doseq [p (prefixes text)]
      (is (nil? (try (partial-json/read-partial p) nil (catch Throwable e e))) p)))

(deftest malformed-text-never-throws-and-never-evaluates
  (doseq [text ["#=(System/exit 1)" "{#=(System/exit 1)}" "{\"a\": #=(+ 1 2)}" "}" "]" "{\"a\" 1}"
                "[1 2]" "prose [1,2]" "" nil "{\"a\": 1}}"]]
    (is (not (instance? Throwable (try (partial-json/read-partial text) (catch Throwable e e)))) (pr-str text))))
