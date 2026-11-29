(ns ai.obney.orc.llm.core.partial-json
  "Read the structured value so far from unfinished JSON text.

  The text is the start of one JSON document. An object carries the keys whose
  values have started, with object keys as keywords. A string is decoded as far
  as it has arrived, and an unfinished escape is dropped until it is complete. A
  number is its longest valid prefix. A true, false or null literal appears
  once complete. An array carries its items so far, and an item still being
  written is its own partial value, at any depth. The reader is pure, never
  throws on malformed text, and never evaluates it.")

(defn- skip-whitespace ^long [^String s ^long i]
  (let [n (.length s)]
    (loop [i i]
      (if (and (< i n) (Character/isWhitespace (.charAt s i))) (recur (inc i)) i))))

(defn- hex-digit? [c]
  (or (<= (int \0) (int c) (int \9))
      (<= (int \a) (int c) (int \f))
      (<= (int \A) (int c) (int \F))))

(defn- unpaired-high-surrogate-at-end? [^StringBuilder sb]
  (let [n (.length sb)]
    (and (pos? n) (Character/isHighSurrogate (.charAt sb (dec n))))))

(defn- read-string-value [^String s ^long start]
  (let [n (.length s)
        sb (StringBuilder.)
        finish (fn [i done?]
                 (when (and (not done?) (unpaired-high-surrogate-at-end? sb))
                   (.setLength sb (dec (.length sb))))
                 {:value (str sb) :end i :complete? done?})]
    (loop [i (inc start)]
      (if (>= i n)
        (finish n false)
        (let [c (.charAt s i)]
          (cond
            (= c \") (finish (inc i) true)

            (= c \\)
            (if (>= (inc i) n)
              (finish n false)
              (let [e (.charAt s (inc i))]
                (case e
                  \u (if (> (+ i 6) n)
                       (finish n false)
                       (let [hex (subs s (+ i 2) (+ i 6))]
                         (if (every? hex-digit? hex)
                           (do (.append sb (char (Integer/parseInt hex 16)))
                               (recur (+ i 6)))
                           (finish n false))))
                  \n (do (.append sb \newline) (recur (+ i 2)))
                  \t (do (.append sb \tab) (recur (+ i 2)))
                  \r (do (.append sb \return) (recur (+ i 2)))
                  \b (do (.append sb \backspace) (recur (+ i 2)))
                  \f (do (.append sb \formfeed) (recur (+ i 2)))
                  (\" \\ \/) (do (.append sb e) (recur (+ i 2)))
                  (finish n false))))

            :else (do (.append sb c) (recur (inc i)))))))))

(def ^:private number-prefix
  #"-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

(defn- read-number-value [^String s ^long start]
  (let [n (.length s)
        end (loop [i start]
              (if (and (< i n) (contains? #{\- \+ \. \e \E \0 \1 \2 \3 \4 \5 \6 \7 \8 \9} (.charAt s i)))
                (recur (inc i))
                i))
        token (subs s start end)
        valid (re-find (re-matcher number-prefix token))]
    (when (seq valid)
      (let [decimal? (re-find #"[.eE]" valid)]
        {:value (if decimal? (Double/parseDouble valid) (let [big (BigInteger. ^String valid)]
                                (if (< (.bitLength big) 64) (.longValue big) (bigint big))))
         :end end
         :complete? false}))))

(defn- read-literal-value [^String s ^long start]
  (let [rest-text (subs s start)]
    (some (fn [[word value]]
            (when (.startsWith rest-text ^String word)
              {:value value :end (+ start (count word)) :complete? true}))
          [["true" true] ["false" false] ["null" nil]])))

(defn- read-object [read-value ^String s ^long start]
  (let [n (.length s)]
    (loop [i (inc start) acc {}]
      (let [i (skip-whitespace s i)]
        (if (>= i n)
          {:value acc :end n :complete? false}
          (let [c (.charAt s i)]
            (cond
              (= c \}) {:value acc :end (inc i) :complete? true}
              (= c \,) (recur (inc i) acc)
              (= c \")
              (let [key-read (read-string-value s i)]
                (if-not (:complete? key-read)
                  {:value acc :end n :complete? false}
                  (let [j (skip-whitespace s (:end key-read))]
                    (if (or (>= j n) (not= \: (.charAt s j)))
                      {:value acc :end n :complete? false}
                      (let [value-read (read-value s (inc j))
                            acc (if value-read (assoc acc (keyword (:value key-read)) (:value value-read)) acc)]
                        (if (and value-read (:complete? value-read))
                          (recur (:end value-read) acc)
                          {:value acc :end n :complete? false}))))))
              :else {:value acc :end n :complete? false})))))))

(defn- read-array [read-value ^String s ^long start]
  (let [n (.length s)]
    (loop [i (inc start) acc []]
      (let [i (skip-whitespace s i)]
        (if (>= i n)
          {:value acc :end n :complete? false}
          (let [c (.charAt s i)]
            (cond
              (= c \]) {:value acc :end (inc i) :complete? true}
              (= c \,) (recur (inc i) acc)
              :else
              (let [item (read-value s i)
                    acc (if item (conj acc (:value item)) acc)]
                (if (and item (:complete? item))
                  (recur (:end item) acc)
                  {:value acc :end n :complete? false})))))))))

(defn- read-value [^String s ^long start]
  (let [i (skip-whitespace s start)]
    (when (< i (.length s))
      (let [c (.charAt s i)]
        (cond
          (= c \{) (read-object read-value s i)
          (= c \[) (read-array read-value s i)
          (= c \") (read-string-value s i)
          (or (= c \-) (Character/isDigit c))
          (when-let [number (read-number-value s i)]
            (assoc number :complete? (< (:end number) (.length s))))
          (contains? #{\t \f \n} c) (read-literal-value s i)
          :else nil)))))

(defn read-partial
  "The structured value so far of the JSON document that `text` starts, or nil
   when no value has started. Numbers are Long or Double."
  [text]
  (when (string? text)
    (:value (read-value text 0))))
