/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;

/**
 * The executor for the loads of the authorization caches. The {@code geoserver.acl.client.cache.executor} property
 * picks it:
 *
 * <ul>
 *   <li>{@code auto} (default): virtual threads on Java 24 and later, otherwise the pool
 *   <li>{@code virtual}: virtual threads, failing on a runtime without them
 *   <li>{@code pool}: a fixed pool of daemon threads; {@code geoserver.acl.client.cache.pool-size} sets its size.
 *       A full pool queues the extra loads. With a wait timeout, it queues up to 1,000 loads and rejects the next
 *       ones: their requests fail at once
 * </ul>
 *
 * <p>With a wait timeout, the queue of the pool has a limit, because a request that stops waiting leaves its load
 * behind. During an outage of the ACL service, the requests for decisions missing from the cache would queue loads
 * without end, and the loads queued during the outage would delay the requests after it. Without a wait timeout, each
 * request waits for its load, and the request threads bound the queue.
 *
 * <p>A load waits for the database or for the ACL service, and drivers and HTTP clients often wait inside
 * {@code synchronized} code. Before Java 24, a virtual thread waiting there keeps its carrier thread. Once such waits
 * hold all the carriers, the other loads cannot run. The {@code virtual} mode exposes Java 21 to 23 to this.
 *
 * <p>The lookup of the virtual thread executor goes through {@link MethodHandles}, because the plugin must compile
 * and run on Java 17. The executor is never shut down: the pool threads end after a minute without loads.
 */
final class LoadExecutors {

    /** The first Java release where a virtual thread waiting inside {@code synchronized} code frees its carrier. */
    private static final int FIRST_RELEASE_WITHOUT_MONITOR_PINNING = 24;

    private static final String THREAD_NAME_PREFIX = "acl-authorization-load-";
    private static final long IDLE_SECONDS = 60;

    /** The loads waiting for a thread of the pool, with a wait timeout. A request that needs one more load fails. */
    static final int QUEUE_CAPACITY = 1_000;

    private LoadExecutors() {}

    /** The pool size when none is configured: twice the processors, and at least 16 for loads waiting on I/O. */
    static int defaultPoolSize() {
        return Math.max(16, 2 * Runtime.getRuntime().availableProcessors());
    }

    static Executor create(String mode, int poolSize, @Nullable Duration waitTimeout) {
        switch (mode) {
            case "virtual":
                return requireVirtualThreadExecutor();
            case "pool":
                return platformPool(poolSize, waitTimeout);
            case "auto":
                return automaticExecutor(poolSize, waitTimeout);
            default:
                throw new IllegalArgumentException("unknown " + AuthorizationCacheSettings.EXECUTOR_PROPERTY
                        + " value '" + mode + "': expected auto, virtual, or pool");
        }
    }

    private static Executor automaticExecutor(int poolSize, @Nullable Duration waitTimeout) {
        if (Runtime.version().feature() >= FIRST_RELEASE_WITHOUT_MONITOR_PINNING) {
            return requireVirtualThreadExecutor();
        }
        return platformPool(poolSize, waitTimeout);
    }

    private static ExecutorService requireVirtualThreadExecutor() {
        ExecutorService virtualThreads = tryVirtualThreadExecutor();
        if (virtualThreads == null) {
            throw new IllegalStateException(AuthorizationCacheSettings.EXECUTOR_PROPERTY
                    + "=virtual requested, but this runtime does not provide virtual threads");
        }
        return virtualThreads;
    }

    @SuppressWarnings("java:S1181") // MethodHandle.invoke declares Throwable; a narrower catch does not compile
    private static ExecutorService tryVirtualThreadExecutor() {
        try {
            MethodHandle factory = MethodHandles.publicLookup()
                    .findStatic(
                            Executors.class,
                            "newVirtualThreadPerTaskExecutor",
                            MethodType.methodType(ExecutorService.class));
            return (ExecutorService) factory.invoke();
        } catch (NoSuchMethodException | IllegalAccessException java17Runtime) {
            return null;
        } catch (Throwable unexpected) {
            throw new IllegalStateException("virtual thread executor lookup failed", unexpected);
        }
    }

    private static ExecutorService platformPool(int poolSize, @Nullable Duration waitTimeout) {
        if (poolSize <= 0) {
            throw new IllegalArgumentException(
                    AuthorizationCacheSettings.POOL_SIZE_PROPERTY + " must be positive: " + poolSize);
        }
        LinkedBlockingQueue<Runnable> queue = queue(waitTimeout);
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                poolSize, poolSize, IDLE_SECONDS, TimeUnit.SECONDS, queue, new NamedDaemons(), LoadExecutors::reject);
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static LinkedBlockingQueue<Runnable> queue(@Nullable Duration waitTimeout) {
        if (waitTimeout == null) {
            return new LinkedBlockingQueue<>();
        }
        return new LinkedBlockingQueue<>(QUEUE_CAPACITY);
    }

    private static void reject(Runnable load, ThreadPoolExecutor pool) {
        throw new RejectedExecutionException("Too many ACL decision loads: "
                + pool.getQueue().size() + " wait for the " + pool.getMaximumPoolSize() + " threads of the pool");
    }

    private static final class NamedDaemons implements ThreadFactory {

        private final AtomicInteger created = new AtomicInteger();

        @Override
        public Thread newThread(Runnable work) {
            Thread thread = new Thread(work, THREAD_NAME_PREFIX + created.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        }
    }
}
