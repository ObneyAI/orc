;; Compare two parity observation files.
;;   clojure -M compare.clj <names.clj> <a/observations.edn> <b/observations.edn> <out-report.edn>
;; Both sides' event names go to one vocabulary through the branch's D10 alias
;; table. Uuids are labelled by first appearance over a canonical order of the
;; compared events, so corresponding ids get the same label on both sides;
;; times become <time>. Each step's ORC-owned events are compared as multisets,
;; library-owned `:ontology/*` events by type count, and the learned state
;; target by target.
(ns parity.compare
  (:require [clojure.edn :as edn]
            [clojure.pprint :as pp]
            [clojure.set :as set]
            [clojure.string :as str]
            [clojure.walk :as walk]))

(declare strip-trace-trajectory)
(let [[names-file] *command-line-args*] (load-file names-file))
(def legacy->new (into {} (mapcat val) @(resolve 'ai.obney.orc.orc-service.core.names/name-aliases)))
(defn canonical [k] (get legacy->new k k))

(def uuid-re #"(?i)^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(#\d+)?$")
(def uuid-in-text-re #"(?i)[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}(?:#\d+)?")
(def iso-re #"\d{4}-\d{2}-\d{2}T\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?(?:Z|[+-]\d{2}:?\d{2})?")

(defn read-obs [f] (edn/read-string {:readers {} :default (fn [_ v] v)} (slurp f)))

(defn uuid-token? [v] (or (uuid? v) (and (string? v) (re-matches uuid-re v))))
(defn time-token? [v] (and (string? v) (or (str/starts-with? v "#time ")
                                            (str/starts-with? v "#java.time.")
                                            (re-matches iso-re v))))

(defn name-based? [u]
  ;; UUID versions 3 and 5 are computed from content, so they must agree across
  ;; runs and sides; versions 4 and 7 are random or time-based.
  (#{\3 \5} (.charAt ^String (str/lower-case (str u)) 14)))

(defn norm-uuid [u] (let [u (str/lower-case (str u))] (if (name-based? u) u "<uuid>")))

(defn mask [x]
  (walk/postwalk (fn [v] (cond (uuid-token? v) (norm-uuid v)
                               (time-token? v) "<time>"
                               (string? v) (-> v (str/replace uuid-in-text-re (fn [u] (norm-uuid u))) (str/replace iso-re "<time>"))
                               :else v))
                 x))

(def dropped-keys #{:event/id :event/timestamp :command/id :command/timestamp})

(defn mask-ranks
  "A description-search row's :rank among exactly tied documents varies between runs of main itself."
  [v]
  (cond (map? v) (into (empty v) (map (fn [[k x]] [k (if (and (= k :rank) (number? x)) "<rank>" (mask-ranks x))])) v)
        (vector? v) (mapv mask-ranks v) (seq? v) (doall (map mask-ranks v)) (set? v) (into #{} (map mask-ranks) v) :else v))

(defn event-core [e]
  (-> (apply dissoc e dropped-keys) (update :event/type canonical) strip-trace-trajectory mask-ranks))

(def trace-types
  ;; ORC builds execution traces asynchronously from the event log, so a trace's
  ;; contents and refresh count depend on when it is built (main-vs-main control).
  #{:sheet/execution-traced :sheet/execution-trace-refreshed})

(def timer-types
  ;; Periodic recovery scans run on a timer, so the step they land in depends on wall-clock time.
  #{:gepa/recovery-scan-triggered :sheet/recovery-scan-triggered})

(defn infrastructure? [e] (or (= "grain" (namespace (:event/type e))) (trace-types (:event/type e)) (timer-types (:event/type e))))

;; Classified differences, applied only when comparing main with the branch
;; (PARITY_BRANCH_COMPARE=1). Each names the decision or analysis behind it; the
;; report counts what each one set aside.
(def branch-compare? (= "1" (System/getenv "PARITY_BRANCH_COMPARE")))
(def expected-only-types
  {:colbert/index-created "D11: main rebuilt a ColBERT index; the branch's library index catches up on read"
   :ontology/reindex-config-set "D11: main's reindex threshold and timer; the branch has no reindex"
   :ontology/mint-reindex-forced "D11: main forced a reindex after a behaviour mint"
   :ontology/living-description-enabled-set "D10: the learning-judges switch moved to :evaluation/*"
   :evaluation/learning-judges-enabled-set "D10: the learning-judges switch moved to :evaluation/*"})
(def set-aside (atom {}))
(defn classify-event [e]
  (if-not branch-compare? e
    (let [mask-ranks (fn mask-ranks [v] (cond (map? v) (into (empty v) (map (fn [[k x]] [k (if (and (= k :rank) (number? x)) (do (swap! set-aside update :rank-number (fnil inc 0)) "<rank>") (mask-ranks x))])) v)
                                              (vector? v) (mapv mask-ranks v) (seq? v) (doall (map mask-ranks v)) (set? v) (into #{} (map mask-ranks) v) :else v))
          e (mask-ranks e)
          e (cond-> e (contains? e :claim-ids) (-> (dissoc :claim-ids) (doto (do (swap! set-aside update :claim-ids (fnil inc 0))))))
          e (cond-> e (and (= :classification/domain-child-minted (:event/type e)) (contains? e :birth-description))
                (-> (dissoc :birth-description) (doto (do (swap! set-aside update :birth-description (fnil inc 0))))))]
      e)))
(defn expected-only? [e] (and branch-compare? (contains? expected-only-types (:event/type e))
                              (do (swap! set-aside update (:event/type e) (fnil inc 0)) true)))

(defn strip-trace-trajectory
  "Remove trace entries from every :trajectory, wherever it is nested."
  [e]
  (walk/postwalk (fn [v] (if (and (map? v) (vector? (:trajectory v)))
                           (update v :trajectory (fn [t] (vec (remove #(and (map? %) (trace-types (:event-type %))) t))))
                           v))
                 e))
(defn orc-owned? [e] (not= "ontology" (namespace (:event/type e))))

(defn label-map [obs fixed] fixed)

(def sha-re #"sha256:[0-9a-f]{64}")
(defn ms-key? [k] (and (keyword? k) (or (str/ends-with? (name k) "-ms") (str/includes? (name k) "duration"))))

(defn normalize
  "Events (keep-name-based? false): every uuid but the driver's own becomes <uuid>.
   State (keep-name-based? true): name-based uuids (v3/v5) are kept, since the
   learned targets' ids are computed from content. Both: times, sha256 values and
   numbers under *-ms keys are masked."
  [x labels keep-name-based?]
  (let [u (fn [s] (let [s (str/lower-case (str s))]
                    (or (get labels s) (if (and keep-name-based? (name-based? s)) s "<uuid>"))))
        go (fn go [v]
             (cond (map? v) (into (if (sorted? v) (sorted-map-by (fn [a b] (compare (pr-str a) (pr-str b)))) {})
                                  (map (fn [[k x]] [(go k) (if (and (ms-key? k) (number? x)) "<ms>" (go x))]) v))
                   (vector? v) (mapv go v)
                   (set? v) (into #{} (map go) v)
                   (seq? v) (doall (map go v))
                   (uuid-token? v) (u v)
                   (time-token? v) "<time>"
                   (string? v) (-> v (str/replace uuid-in-text-re (fn [m] (u m))) (str/replace iso-re "<time>") (str/replace sha-re "sha256:<hash>") (str/replace #"([a-z][a-z-]*-ms[\\\"]*\s*:?\s*)\d+" "$1<ms>") (str/replace #"([a-z][a-z-]*duration[a-z-]*[\\\"]*\s*:?\s*)\d+(?:\.\d+)?" "$1<duration>"))
                   :else v))]
    (go x)))

(defn relabel [x labels] (normalize x labels true))

(defn fixed-labels [obs]
  (merge (into {} (map (fn [[t l]] [(str/lower-case (str t)) (str "tick:" l)]) (:ticks obs)))
         (into {} (map (fn [[s l]] [(str/lower-case (str s)) (str "sheet:" l)]) (:sheets obs)))))

(defn multiset-diff [as bs]
  (let [fa (frequencies as) fb (frequencies bs)
        ks (set/union (set (keys fa)) (set (keys fb)))]
    {:only-a (vec (mapcat (fn [k] (repeat (max 0 (- (fa k 0) (fb k 0))) k)) (sort-by pr-str ks)))
     :only-b (vec (mapcat (fn [k] (repeat (max 0 (- (fb k 0) (fa k 0))) k)) (sort-by pr-str ks)))}))

(defn compare-events [a la b lb]
  (let [norm (fn [events labels] (map #(normalize (classify-event (event-core %)) labels false)
                                      (remove #(or (infrastructure? %) (expected-only? (event-core %))) events)))
        ea (norm a la) eb (norm b lb)
        orc-a (filter orc-owned? ea) orc-b (filter orc-owned? eb)
        lib-a (frequencies (map :event/type (remove orc-owned? ea)))
        lib-b (frequencies (map :event/type (remove orc-owned? eb)))]
    {:orc (multiset-diff orc-a orc-b)
     :orc-counts [(count orc-a) (count orc-b)]
     :library-type-counts (into (sorted-map) (for [k (set/union (set (keys lib-a)) (set (keys lib-b)))
                                                   :when (not= (lib-a k 0) (lib-b k 0))]
                                               [k [(lib-a k 0) (lib-b k 0)]]))}))

(defn target-key
  "A target's key: its granularity and identifier as recorded, with only the driver's
   per-run sheet and tick ids labelled. Seed and minted identifiers are the same on both
   sides, so they are compared as they are (masking them would merge distinct targets)."
  [t labels]
  (let [id (:target-id t)]
    (conj (walk/postwalk (fn [v] (if (uuid-token? v) (get labels (str/lower-case (str v)) (str/lower-case (str v))) v))
                         [(:granularity t) id])
          (cond (uuid? id) :as-uuid (string? id) :as-string :else :as-other))))

(defn compare-state [sa la sb lb]
  (let [empty-target? (fn [t] (and (nil? (:description t)) (empty? (:claims t)) (empty? (:retired t)) (empty? (:history t)) (contains? #{0 nil} (:version t))))
        claim-ids (fn [v] (if-not branch-compare? v
                            (walk/postwalk (fn [x] (if (and (map? x) (contains? x :claim-id)) (assoc x :claim-id "<claim-id>") x)) v)))
        index (fn [s labels]
                (let [pairs (map (fn [t] [(target-key t labels) (relabel (claim-ids (dissoc t :granularity :target-id)) labels)])
                                 (remove empty-target? (:targets s)))
                      dupes (keep (fn [[k n]] (when (> n 1) k)) (frequencies (map first pairs)))]
                  (when (seq dupes) (println " WARNING: targets sharing a key:" (vec dupes)))
                  (into {} pairs)))
        ta (index sa la) tb (index sb lb)]
    {:targets-only-a (vec (sort-by pr-str (set/difference (set (keys ta)) (set (keys tb)))))
     :targets-only-b (vec (sort-by pr-str (set/difference (set (keys tb)) (set (keys ta)))))
     :target-diffs (into (sorted-map-by #(compare (pr-str %1) (pr-str %2)))
                         (for [k (set/intersection (set (keys ta)) (set (keys tb)))
                               :let [x (ta k) y (tb k)]
                               :when (not= x y)]
                           [k (into {} (for [f (set/union (set (keys x)) (set (keys y)))
                                             :when (not= (get x f) (get y f))]
                                         [f {:a (get x f) :b (get y f)}]))]))
     :families-equal? (= (relabel (:families sa) la) (relabel (:families sb) lb))
     :families [(relabel (:families sa) la) (relabel (:families sb) lb)]}))

(let [[_ fa fb out] *command-line-args*
      a (read-obs fa) b (read-obs fb)
      la (label-map a (fixed-labels a)) lb (label-map b (fixed-labels b))
      steps-a (into {} (map (juxt :label identity) (:steps a)))
      report {:sides [(select-keys a [:side :mode :replay :driver-error]) (select-keys b [:side :mode :replay :driver-error])]
              :setup (compare-events (:setup-events a) la (:setup-events b) lb)
              :steps (vec (for [sb (:steps b) :let [sa (steps-a (:label sb))]]
                            {:label (:label sb)
                             :status [(:status sa) (:status sb)]
                             :threw [(:threw sa) (:threw sb)]
                             :outputs-equal? (= (relabel (:outputs sa) la) (relabel (:outputs sb) lb))
                             :events (compare-events (:events sa) la (:events sb) lb)}))
              :state (compare-state (:state a) la (:state b) lb)}]
  (with-open [w (clojure.java.io/writer out)]
    (binding [*out* w *print-length* nil] (pp/pprint report)))
  (println "SUMMARY")
  (when branch-compare? (println " classified differences set aside:" @set-aside))
  (println " replay" (mapv #(select-keys (:replay %) [:mode :calls :replayed :misses :unused]) (:sides report)))
  (println " setup ORC events only-a" (count (get-in report [:setup :orc :only-a])) "only-b" (count (get-in report [:setup :orc :only-b]))
           "library type-count diffs" (count (get-in report [:setup :library-type-counts])))
  (doseq [s (:steps report)]
    (println " step" (:label s) "status" (:status s) "outputs-equal?" (:outputs-equal? s)
             "ORC events" (get-in s [:events :orc-counts])
             "only-a" (count (get-in s [:events :orc :only-a])) "only-b" (count (get-in s [:events :orc :only-b]))
             "library type-count diffs" (count (get-in s [:events :library-type-counts]))))
  (println " state targets only-a" (count (get-in report [:state :targets-only-a]))
           "only-b" (count (get-in report [:state :targets-only-b]))
           "differing" (count (get-in report [:state :target-diffs]))
           "families-equal?" (get-in report [:state :families-equal?])))
