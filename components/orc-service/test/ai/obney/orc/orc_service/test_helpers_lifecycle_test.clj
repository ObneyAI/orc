(ns ai.obney.orc.orc-service.test-helpers-lifecycle-test
  (:require [ai.obney.orc.orc-service.test-helpers :as h]
            [ai.obney.grain.command-processor-v2.interface :as cp]
            [ai.obney.grain.event-store-v3.interface :as es]
            [ai.obney.grain.kv-store.interface :as kv]
            [ai.obney.grain.kv-store-lmdb.interface :as lmdb]
            [ai.obney.grain.pubsub.interface :as pubsub]
            [ai.obney.grain.read-model-processor-v2.interface :as rmp]
            [ai.obney.grain.todo-processor-v2.interface :as tp]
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

(deftest sync-constructor-rolls-back-acquired-resources
  (testing "a cache-start failure remains primary and releases the started event store and owned directory"
    (let [calls (atom [])
          primary (ex-info "cache start failed" {:stage :cache})
          thrown (with-redefs-fn
                   {#'rmp/l1-clear! #(swap! calls conj :l1-clear)
                    #'es/start (fn [_]
                                 (swap! calls conj :event-store-start)
                                 ::event-store)
                    #'es/stop (fn [store]
                                (is (= ::event-store store))
                                (swap! calls conj :event-store-stop))
                    #'lmdb/->KV-Store-LMDB (fn [_] ::cache)
                    #'kv/start (fn [cache]
                                 (is (= ::cache cache))
                                 (swap! calls conj :cache-start)
                                 (throw primary))
                    (private-var 'delete-dir-recursively)
                    (fn [dir]
                      (is (.startsWith ^String dir "/tmp/sheet-test-"))
                      (swap! calls conj :directory-delete))}
                   #(thrown-by h/create-test-context))]
      (is (identical? primary thrown))
      (is (= [:l1-clear
              :event-store-start
              :cache-start
              :event-store-stop
              :directory-delete]
             @calls)))))

(deftest sync-stop-attempts-every-step-and-aggregates-failures
  (testing "teardown keeps the first failure and suppresses later failures in shutdown order"
    (let [calls (atom [])
          cache-failure (ex-info "cache stop failed" {:stage :cache})
          store-failure (ex-info "event store stop failed" {:stage :event-store})
          delete-failure (ex-info "directory delete failed" {:stage :directory})
          thrown (with-redefs-fn
                   {#'rmp/l1-clear! #(swap! calls conj :l1-clear)
                    #'kv/stop (fn [cache]
                                (is (= ::cache cache))
                                (swap! calls conj :cache-stop)
                                (throw cache-failure))
                    #'es/stop (fn [store]
                                (is (= ::event-store store))
                                (swap! calls conj :event-store-stop)
                                (throw store-failure))
                    (private-var 'delete-dir-recursively)
                    (fn [dir]
                      (is (= "/tmp/owned-sync-context" dir))
                      (swap! calls conj :directory-delete)
                      (throw delete-failure))}
                   #(thrown-by
                     (fn []
                       (h/stop-context
                        {:cache ::cache
                         :event-store ::event-store
                         ::h/cache-dir "/tmp/owned-sync-context"}))))]
      (is (identical? cache-failure thrown))
      (is (= [store-failure delete-failure]
             (vec (.getSuppressed ^Throwable thrown))))
      (is (= [:l1-clear :cache-stop :event-store-stop :directory-delete]
             @calls)))))

(deftest sync-scope-preserves-the-body-failure
  (testing "with-test-context keeps the body Throwable primary when teardown also fails"
    (let [primary (ex-info "body failed" {:stage :body})
          cleanup-failure (ex-info "cleanup failed" {:stage :cleanup})
          later-cleanup-failure (ex-info "later cleanup failed" {:stage :later-cleanup})
          _ (.addSuppressed ^Throwable cleanup-failure later-cleanup-failure)
          thrown (with-redefs [h/create-test-context (constantly ::context)
                               h/stop-context (fn [ctx]
                                                (is (= ::context ctx))
                                                (throw cleanup-failure))]
                   (thrown-by
                    (fn []
                      (h/with-test-context [ctx]
                        (is (= ::context ctx))
                        (throw primary)))))]
      (is (identical? primary thrown))
      (is (= [cleanup-failure later-cleanup-failure]
             (vec (.getSuppressed ^Throwable thrown)))))))

(deftest sync-constructor-preserves-primary-across-rollback-failures
  (testing "constructor rollback suppresses every later distinct cleanup failure in occurrence order"
    (let [primary (ex-info "cache start failed" {:stage :cache})
          store-failure (ex-info "event store rollback failed" {:stage :event-store})
          delete-failure (ex-info "directory rollback failed" {:stage :directory})
          thrown (with-redefs-fn
                   {#'rmp/l1-clear! (constantly nil)
                    #'es/start (constantly ::event-store)
                    #'es/stop (fn [_] (throw store-failure))
                    #'lmdb/->KV-Store-LMDB (constantly ::cache)
                    #'kv/start (fn [_] (throw primary))
                    (private-var 'delete-dir-recursively)
                    (fn [_] (throw delete-failure))}
                   #(thrown-by h/create-test-context))]
      (is (identical? primary thrown))
      (is (= [store-failure delete-failure]
             (vec (.getSuppressed ^Throwable thrown)))))))

(deftest async-constructor-rolls-back-every-acquired-resource
  (testing "a processor-start failure releases prior processors, cache, event store, pubsub, and directory"
    (let [calls (atom [])
          primary (ex-info "second processor start failed" {:stage :processor})
          cache-cleanup-failure (ex-info "cache rollback failed" {:stage :cache-cleanup})
          processor-definitions
          (array-map :test/first {:handler-fn ::first-handler :topics #{:first}}
                     :test/second {:handler-fn ::second-handler :topics #{:second}})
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
                          ::cache)
             #'kv/stop (fn [cache]
                         (is (= ::cache cache))
                         (swap! calls conj :cache-stop)
                         (throw cache-cleanup-failure))
             #'tp/processor-registry* (atom processor-definitions)
             #'tp/start (fn [{:keys [handler-fn]}]
                          (swap! calls conj [:processor-start handler-fn])
                          (if (= ::second-handler handler-fn)
                            (throw primary)
                            ::first-processor))
             #'tp/stop (fn [processor]
                         (is (= ::first-processor processor))
                         (swap! calls conj :first-processor-stop))
             (private-var 'delete-dir-recursively)
             (fn [dir]
               (is (.startsWith ^String dir "/tmp/sheet-async-test-"))
               (swap! calls conj :directory-delete))}
            #(thrown-by h/create-async-test-context))]
      (is (identical? primary thrown))
      (is (= [cache-cleanup-failure]
             (vec (.getSuppressed ^Throwable thrown))))
      (is (= [:l1-clear
              :pubsub-start
              :event-store-start
              :cache-start
              [:processor-start ::first-handler]
              [:processor-start ::second-handler]
              :first-processor-stop
              :cache-stop
              :event-store-stop
              :pubsub-stop
              :directory-delete]
             @calls)))))

(deftest async-stop-attempts-every-step-and-aggregates-failures
  (testing "async teardown attempts processors, pubsub, L1, store, cache, and directory in documented order"
    (let [calls (atom [])
          failures (mapv #(ex-info (str (name %) " failed") {:stage %})
                         [:processor-1 :processor-2 :pubsub :l1 :event-store :cache :directory])
          [processor-1-failure processor-2-failure pubsub-failure l1-failure
           store-failure cache-failure delete-failure] failures
          thrown
          (with-redefs-fn
            {#'tp/stop (fn [processor]
                         (swap! calls conj [:processor-stop processor])
                         (throw (if (= ::processor-1 processor)
                                  processor-1-failure
                                  processor-2-failure)))
             #'pubsub/stop (fn [ps]
                             (is (= ::pubsub ps))
                             (swap! calls conj :pubsub-stop)
                             (throw pubsub-failure))
             #'rmp/l1-clear! (fn []
                               (swap! calls conj :l1-clear)
                               (throw l1-failure))
             #'es/stop (fn [store]
                         (is (= ::event-store store))
                         (swap! calls conj :event-store-stop)
                         (throw store-failure))
             #'kv/stop (fn [cache]
                         (is (= ::cache cache))
                         (swap! calls conj :cache-stop)
                         (throw cache-failure))
             (private-var 'delete-dir-recursively)
             (fn [dir]
               (is (= "/tmp/owned-async-context" dir))
               (swap! calls conj :directory-delete)
               (throw delete-failure))}
            #(thrown-by
              (fn []
                (h/stop-async-context
                 {:processors (array-map :first ::processor-1 :second ::processor-2)
                  :event-pubsub ::pubsub
                  :event-store ::event-store
                  :cache ::cache
                  ::h/cache-dir "/tmp/owned-async-context"}))))]
      (is (identical? processor-1-failure thrown))
      (is (= (subvec failures 1)
             (vec (.getSuppressed ^Throwable thrown))))
      (is (= [[:processor-stop ::processor-1]
              [:processor-stop ::processor-2]
              :pubsub-stop
              :l1-clear
              :event-store-stop
              :cache-stop
              :directory-delete]
             @calls)))))

(deftest async-scope-preserves-the-body-failure-and-options
  (testing "with-async-test-context passes options and keeps the body Throwable primary"
    (let [primary (ex-info "async body failed" {:stage :body})
          cleanup-failure (ex-info "async cleanup failed" {:stage :cleanup})
          later-cleanup-failure (ex-info "later async cleanup failed" {:stage :later-cleanup})
          _ (.addSuppressed ^Throwable cleanup-failure later-cleanup-failure)
          observed-options (atom nil)
          thrown (with-redefs [h/create-async-test-context
                               (fn [opts]
                                 (reset! observed-options opts)
                                 ::context)
                               h/stop-async-context
                               (fn [ctx]
                                 (is (= ::context ctx))
                                 (throw cleanup-failure))]
                   (thrown-by
                    (fn []
                      (h/with-async-test-context
                        [ctx {:count-cache? true :context {:tenant-id ::tenant}}]
                        (is (= ::context ctx))
                        (throw primary)))))]
      (is (= {:count-cache? true :context {:tenant-id ::tenant}}
             @observed-options))
      (is (identical? primary thrown))
      (is (= [cleanup-failure later-cleanup-failure]
             (vec (.getSuppressed ^Throwable thrown)))))))

(deftest real-sync-context-still-owns-a-working-lmdb-cache
  (testing "the lifecycle guard leaves ordinary synchronous context behavior unchanged"
    (let [owned-dir (atom nil)]
      (h/with-test-context [ctx]
        (reset! owned-dir (::h/cache-dir ctx))
        (is (:event-store ctx))
        (is (:cache ctx))
        (is (.isDirectory (java.io.File. ^String @owned-dir))))
      (is (not (.exists (java.io.File. ^String @owned-dir)))))))

(deftest real-async-counting-context-still-works
  (testing "the lifecycle guard preserves async processors, option merging, and count-cache semantics"
    (let [owned-dir (atom nil)]
      (h/with-async-test-context
        [ctx {:count-cache? true :context {:llm-provider ::provider}}]
        (reset! owned-dir (::h/cache-dir ctx))
        (is (= ::provider (:llm-provider ctx)))
        (is (map? (:processors ctx)))
        (is (= {:put-count 0 :put-bytes 0 :get-count 0 :get-bytes 0 :by-key {}}
               (h/l2-stats ctx)))
        (is (.isDirectory (java.io.File. ^String @owned-dir))))
      (is (not (.exists (java.io.File. ^String @owned-dir)))))))

(deftest sync-constructor-rolls-back-cache-after-later-assembly-failure
  (testing "a failure after cache acquisition closes the cache before the event store and directory"
    (let [calls (atom [])
          primary (ex-info "registry lookup failed" {:stage :context-assembly})
          thrown (with-redefs-fn
                   {#'rmp/l1-clear! (constantly nil)
                    #'es/start (constantly ::event-store)
                    #'es/stop (fn [_] (swap! calls conj :event-store-stop))
                    #'lmdb/->KV-Store-LMDB (constantly ::raw-cache)
                    #'kv/start (constantly ::cache)
                    #'kv/stop (fn [_] (swap! calls conj :cache-stop))
                    #'cp/global-command-registry (fn [] (throw primary))
                    (private-var 'delete-dir-recursively)
                    (fn [_] (swap! calls conj :directory-delete))}
                   #(thrown-by h/create-test-context))]
      (is (identical? primary thrown))
      (is (= [:cache-stop :event-store-stop :directory-delete]
             @calls)))))
