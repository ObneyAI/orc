(ns parity.replay
  "Record and replay model calls at litellm.router/completion, the one call every
   ORC model request goes through.

   Record mode calls the real provider and appends each request and its answer to
   an EDN-lines file. Replay mode answers each request from that file:
   - a request matches a recorded one when their texts are equal after masking
     uuids, ISO timestamps and the documented rules;
   - recorded uuids are aligned position by position with the replaying request's
     uuids, and the answer's uuids are translated through that alignment, so an
     answer that echoes an id names the replaying run's own id;
   - a request with no recorded twin is a miss: the request and its closest
     recorded twin are written to disk and the call throws.

   Every masking rule is listed in `rules` with the reason it is noise and not a
   difference in behaviour."
  (:require [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.string :as str]
            [clojure.walk :as walk]))

(def uuid-re #"(?i)\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\b")
(def iso-re #"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?")

(defonce rules
  ;; [regex replacement reason]; extended only with a reason that shows the text
  ;; differs between two runs of the SAME code.
  (atom [[#":timeout \d+" ":timeout <ms>"
          "The provider timeout is the time left in the run's budget, so it depends on how long earlier calls took (seen in the main-vs-main control)."]
         [#"(succeeded(?:, \d+ failed)?) \| \d+ ms" "$1 | <ms>"
          "A researcher's iteration history prints each emitted tree's wall-clock run time (orc-service logic.clj, the 'Tree executed' line); it differs between runs of the same code (main-vs-main control)."]
         [#":orc/idempotency-key \"sha256:[0-9a-f]+\"" ":orc/idempotency-key \"sha256:<hash>\""
          "The idempotency key is a hash over the call's identity, which includes per-run random ids; the request it guards is compared in full (main-vs-main control)."]
         [#"([a-z][a-z-]*-ms[\\\"]*\s*:?\s*)\d+" "$1<ms>"
          "Researcher traces quoted to judges carry wall-clock milliseconds: duration-ms, provider-latency-ms (main-vs-main control). Every *-ms number is masked; configured millisecond settings are the same on both sides."]
         [#"([a-z][a-z-]*duration[a-z-]*[\\\"]*\s*:?\s*)\d+(?:\.\d+)?" "$1<duration>"
          "Consolidation prompts carry aggregate metrics such as total-duration, a sum of wall-clock durations (tier-2b main-vs-main: 56 against 3)."]
         [#"(\\\"rank\\\":)\d+" "$1<rank>"
          "A description-search row's rank is its position among documents that may tie exactly (the seed corpus records each tree-class seed twice with identical text); main's own tie order differs between runs (tier-2 main-vs-main: same score 452.6029380033786, rank 20 against 19). Candidate identity, order and scores are still compared."]]))

(defn- canonical [x]
  (walk/postwalk (fn [v] (if (map? v)
                           (into (sorted-map-by (fn [a b] (compare (pr-str a) (pr-str b)))) v)
                           v))
                 x))

(defn request-text [config-name request]
  (pr-str [config-name (canonical request)]))

(defn mask [text]
  (reduce (fn [s [re replacement _]] (str/replace s re replacement))
          (-> text (str/replace uuid-re "<uuid>") (str/replace iso-re "<time>"))
          @rules))

(defn- uuids-in [text] (vec (map str/lower-case (re-seq uuid-re text))))

(defonce state (atom nil))

(defonce in-flight (atom 0))

(defn- write-line! [file x]
  (locking state
    (with-open [w (io/writer file :append true)]
      (.write w (pr-str x))
      (.write w "\n"))))

(defn- read-lines [file]
  (with-open [r (io/reader file)]
    (->> (line-seq r) (remove str/blank?) (mapv edn/read-string))))

(defn- consistent? [uuid-map reverse-map recorded current]
  (every? (fn [[r c]]
            (and (or (nil? (uuid-map r)) (= c (uuid-map r)))
                 (or (nil? (reverse-map c)) (= r (reverse-map c)))))
          (map vector recorded current)))

(defn- translate [x uuid-map]
  (walk/postwalk (fn [v]
                   (if (string? v)
                     (str/replace v uuid-re (fn [u] (get uuid-map (str/lower-case u) u)))
                     v))
                 x))

(defn- shared-ends [a b]
  (let [n (min (count a) (count b))
        prefix (loop [i 0] (if (and (< i n) (= (.charAt ^String a i) (.charAt ^String b i))) (recur (inc i)) i))
        suffix (loop [i 0] (if (and (< i (- n prefix))
                                    (= (.charAt ^String a (- (count a) 1 i)) (.charAt ^String b (- (count b) 1 i))))
                             (recur (inc i)) i))]
    (+ prefix suffix)))

(defn- record-call [real config-name request]
  (let [text (request-text config-name request)
        response (real config-name request)
        printed (pr-str response)]
    (when-not (= response (edn/read-string printed))
      (throw (ex-info "parity record: the answer does not survive EDN printing" {:printed (subs printed 0 (min 500 (count printed)))})))
    (let [i (:calls (swap! state update :calls inc))]
      (write-line! (:file @state) {:i i :thread (.getName (Thread/currentThread)) :text text :response response}))
    ;; Return the answer as a replay returns it, read back from EDN: a live JSON
    ;; parse gives Integers where EDN gives Longs, and ORC prints them differently.
    (edn/read-string printed)))

(defn- extend-call
  "Mode :extend: a request with no recorded twin is answered by the provider and
   added to the recording, so repeated runs converge on a recording that covers
   the path the code takes on replay."
  [real config-name request text]
  (let [response (real config-name request)
        printed (pr-str response)]
    (when-not (= response (edn/read-string printed))
      (throw (ex-info "parity record: the answer does not survive EDN printing" {})))
    (locking state
      (let [i (inc (count (:entries @state)))
            entry {:i i :thread (.getName (Thread/currentThread)) :text text :response response}]
        (write-line! (:file @state) entry)
        (swap! state (fn [s] (-> s
                                 (update :entries conj (assoc entry :key (mask text) :uuids (uuids-in text)))
                                 (update :used conj (dec i))
                                 (update :live-calls (fnil inc 0)))))))
    (edn/read-string printed)))

(defn- replay-call [config-name request]
  (let [text (request-text config-name request)
        key (mask text)
        current (uuids-in text)
        outcome (locking state
                  (let [{:keys [entries used uuid-map reverse-map]} @state
                        twins (keep-indexed (fn [idx e] (when (and (not (used idx)) (= key (:key e))) idx)) entries)
                        ;; The first unused twin by recording position: a choice that depends only on
                        ;; which requests came before, never on the order parallel calls were answered.
                        chosen (first twins)]
                    (swap! state update :calls inc)
                    (if chosen
                      (let [pairs (map vector (:uuids (entries chosen)) current)
                            fits? (consistent? uuid-map reverse-map (:uuids (entries chosen)) current)]
                        (swap! state (fn [s] (-> s
                                                 (update :used conj chosen)
                                                 (update :uuid-map into pairs)
                                                 (update :reverse-map into (map (fn [[r c]] [c r]) pairs))
                                                 (cond-> (not fits?) (update :uuid-conflicts conj chosen)))))
                        ;; this entry's own pairs first, then what the run has learned
                        {:response (translate (:response (entries chosen)) (merge (:uuid-map @state) (into {} pairs)))})
                      (let [n (count (:misses (swap! state update :misses conj {:key key})))
                            closest (when (seq entries) (apply max-key #(shared-ends key (:key %)) entries))
                            dir (io/file (:dir @state) "misses")]
                        (.mkdirs dir)
                        (spit (io/file dir (format "%03d-current.txt" n)) (str key "\n"))
                        (when closest (spit (io/file dir (format "%03d-closest-recorded-%d.txt" n (:i closest))) (str (:key closest) "\n")))
                        {:miss n}))))]
    (if-let [n (:miss outcome)]
      (if-let [real (:extend-with @state)]
        (extend-call real config-name request text)
        (throw (ex-info (str "parity replay: no recorded answer for this request (miss " n ")") {:miss n})))
      (:response outcome))))

(defn install!
  "Mode :record calls the provider and writes `file`; :replay answers from it;
   :extend answers from it and asks the provider only for unrecorded requests."
  [mode file]
  (let [v (requiring-resolve 'litellm.router/completion)
        real (or (::real (meta v)) @v)
        entries (when (#{:replay :extend} mode)
                  (mapv (fn [e] (assoc e :key (mask (:text e)) :uuids (uuids-in (:text e))))
                        (if (.exists (io/file file)) (read-lines file) [])))]
    (alter-meta! v assoc ::real real)
    (reset! state (cond-> {:mode mode :file (str file) :dir (str (.getParentFile (io/file file))) :calls 0}
                    entries (merge {:entries entries :used #{} :uuid-map {} :reverse-map {} :misses [] :uuid-conflicts []})
                    (= mode :extend) (assoc :extend-with real :live-calls 0)))
    (alter-var-root v (constantly
                       (fn [config-name request]
                         (when (:stream request)
                           (throw (ex-info "parity: a streamed model call is not recorded" {})))
                         (swap! in-flight inc)
                         (try
                           (case (:mode @state)
                             :record (record-call real config-name request)
                             (:replay :extend) (replay-call config-name request))
                           (finally (swap! in-flight dec))))))
    mode))

(defn report []
  (let [{:keys [mode calls entries used misses uuid-conflicts live-calls]} @state]
    (cond-> {:mode mode :calls calls}
      (= mode :extend) (assoc :live-calls live-calls)
      (#{:replay :extend} mode) (assoc :recorded (count entries)
                                       :replayed (count used)
                                       :unused (vec (remove used (range (count entries))))
                                       :misses (count misses)
                                       :uuid-conflicts uuid-conflicts))))
