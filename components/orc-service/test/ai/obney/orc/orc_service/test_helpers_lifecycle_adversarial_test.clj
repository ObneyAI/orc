(ns ai.obney.orc.orc-service.test-helpers-lifecycle-adversarial-test
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [clojure.test :refer [deftest is testing]]))

(defn- thrown-by [f]
  (try
    (f)
    nil
    (catch Throwable t
      t)))

(defn- private-var [sym]
  (or (ns-resolve 'ai.obney.orc.orc-service.test-helpers sym)
      (throw (ex-info "Missing test-helper lifecycle seam" {:symbol sym}))))

(deftest async-counting-wrapper-failure-releases-the-started-raw-cache
  (testing "failure while wrapping a started LMDB cache rolls that cache back first"
    (let [calls (atom [])
          primary (ex-info "counting wrapper failed" {:stage :counting-wrapper})
          thrown
          (with-redefs-fn
            {#'rmp/l1-clear! #(swap! calls conj :l1-clear)
             #'pubsub/start (fn [_]
                              (swap! calls conj :pubsub-start)
                              ::pubsub)
             #'pubsub/stop (fn [ps]
                             (is (= ::pubsub ps))
                             (swap! calls conj :pubsub-stop))
             #'es/start (fn [_]
                          (swap! calls conj :event-store-start)
                          ::event-store)
             #'es/stop (fn [store]
                         (is (= ::event-store store))
                         (swap! calls conj :event-store-stop))
             #'lmdb/->KV-Store-LMDB (constantly ::raw-cache)
             #'kv/start (fn [cache]
                          (is (= ::raw-cache cache))
                          (swap! calls conj :cache-start)
                          ::started-cache)
             #'kv/stop (fn [cache]
                         (is (= ::started-cache cache))
                         (swap! calls conj :cache-stop))
             #'h/counting-kv (fn [cache]
                               (is (= ::started-cache cache))
                               (swap! calls conj :counting-wrapper)
                               (throw primary))
             (private-var 'delete-dir-recursively)
             (fn [dir]
               (is (.startsWith ^String dir "/tmp/sheet-async-test-"))
               (swap! calls conj :directory-delete))}
            #(thrown-by
              (fn []
                (h/create-async-test-context {:count-cache? true}))))]
      (is (identical? primary thrown))
      (is (= [:l1-clear
              :pubsub-start
              :event-store-start
              :cache-start
              :counting-wrapper
              :cache-stop
              :event-store-stop
              :pubsub-stop
              :directory-delete]
             @calls)))))

(deftest async-rollback-owns-the-started-cache-not-its-wrapper
  (testing "failure after decoration stops the acquired raw cache exactly once"
    (let [stopped (atom [])
          primary (ex-info "context assembly failed" {:stage :context-assembly})
          thrown
          (with-redefs-fn
            {#'rmp/l1-clear! (constantly nil)
             #'pubsub/start (constantly ::pubsub)
             #'pubsub/stop (constantly nil)
             #'es/start (constantly ::event-store)
             #'es/stop (constantly nil)
             #'lmdb/->KV-Store-LMDB (constantly ::raw-cache-constructor)
             #'kv/start (fn [cache]
                          (is (= ::raw-cache-constructor cache))
                          ::started-raw-cache)
             #'kv/stop (fn [cache]
                         (swap! stopped conj cache))
             #'h/counting-kv (fn [cache]
                               (is (= ::started-raw-cache cache))
                               ::different-wrapper)
             #'cp/global-command-registry (fn [] (throw primary))
             (private-var 'delete-dir-recursively) (constantly nil)}
            #(thrown-by
              (fn []
                (h/create-async-test-context {:count-cache? true}))))]
      (is (identical? primary thrown))
      (is (= [::started-raw-cache] @stopped)))))

(deftest sync-scope-does-not-duplicate-existing-suppressed-cleanup-failures
  (testing "an identical body/cleanup primary keeps each later cleanup failure exactly once"
    (let [primary (ex-info "body and cleanup failed identically" {:stage :body})
          later-cleanup-failure (ex-info "later cleanup failed" {:stage :later-cleanup})
          _ (.addSuppressed ^Throwable primary later-cleanup-failure)
          thrown
          (with-redefs [h/create-test-context (constantly ::context)
                        h/stop-context (fn [ctx]
                                         (is (= ::context ctx))
                                         (throw primary))]
            (thrown-by
             (fn []
               (h/with-test-context [ctx]
                 (is (= ::context ctx))
                 (throw primary)))))]
      (is (identical? primary thrown))
      (is (= [later-cleanup-failure]
             (vec (.getSuppressed ^Throwable thrown)))
          "the macro must not append a failure already suppressed on the identical primary"))))

(deftest async-scope-does-not-duplicate-existing-suppressed-cleanup-failures
  (testing "an identical async body/cleanup primary keeps each later cleanup failure exactly once"
    (let [primary (ex-info "async body and cleanup failed identically" {:stage :body})
          later-cleanup-failure (ex-info "later async cleanup failed" {:stage :later-cleanup})
          _ (.addSuppressed ^Throwable primary later-cleanup-failure)
          thrown
          (with-redefs [h/create-async-test-context (fn [opts]
                                                      (is (= {} opts))
                                                      ::context)
                        h/stop-async-context (fn [ctx]
                                               (is (= ::context ctx))
                                               (throw primary))]
            (thrown-by
             (fn []
               (h/with-async-test-context [ctx]
                 (is (= ::context ctx))
                 (throw primary)))))]
      (is (identical? primary thrown))
      (is (= [later-cleanup-failure]
             (vec (.getSuppressed ^Throwable thrown)))
          "the async macro must not append a failure already suppressed on the identical primary"))))

(deftest sync-stop-does-not-duplicate-a-repeated-cleanup-failure-object
  (testing "one Throwable raised by multiple cleanup steps is represented once"
    (let [calls (atom [])
          repeated-failure (ex-info "shared cleanup failure" {:stage :cleanup})
          thrown
          (with-redefs-fn
            {#'rmp/l1-clear! #(swap! calls conj :l1-clear)
             #'kv/stop (fn [cache]
                         (is (= ::cache cache))
                         (swap! calls conj :cache-stop)
                         (throw repeated-failure))
             #'es/stop (fn [store]
                         (is (= ::event-store store))
                         (swap! calls conj :event-store-stop)
                         (throw repeated-failure))
             (private-var 'delete-dir-recursively)
             (fn [dir]
               (is (= "/tmp/repeated-cleanup-context" dir))
               (swap! calls conj :directory-delete)
               (throw repeated-failure))}
            #(thrown-by
              (fn []
                (h/stop-context
                 {:cache ::cache
                  :event-store ::event-store
                  ::h/cache-dir "/tmp/repeated-cleanup-context"}))))]
      (is (identical? repeated-failure thrown))
      (is (empty? (.getSuppressed ^Throwable thrown)))
      (is (= [:l1-clear :cache-stop :event-store-stop :directory-delete]
             @calls)))))
