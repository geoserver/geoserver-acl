/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LoadExecutorsTest {

    private static final int FIRST_RELEASE_WITHOUT_MONITOR_PINNING = 24;
    private static final Duration WAIT_TIMEOUT = Duration.ofSeconds(10);

    @Test
    void testPoolThreads() throws Exception {
        Thread thread = runOn(LoadExecutors.create("pool", 2, null));

        assertThat(thread.isDaemon()).isTrue();
        assertThat(thread.getName()).startsWith("acl-authorization-load-");
    }

    // an application context closed without shutting the pool down leaves no idle threads behind
    @Test
    void testIdlePoolThreadsEnd() {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) LoadExecutors.create("pool", 2, null);

        assertThat(pool.allowsCoreThreadTimeOut()).isTrue();
    }

    // a request that stops waiting leaves its load queued: an outage must not queue loads without end
    @Test
    void testPoolQueueBounded() {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) LoadExecutors.create("pool", 1, WAIT_TIMEOUT);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.execute(() -> awaitQuietly(release));
            for (int i = 0; i < 1_000; i++) {
                pool.execute(() -> {});
            }

            assertThatThrownBy(() -> pool.execute(() -> {}))
                    .isInstanceOf(RejectedExecutionException.class)
                    .hasMessageContaining("1000");
        } finally {
            release.countDown();
            pool.shutdown();
        }
    }

    // without a wait timeout, each request waits for its load, and the request threads bound the queue
    @Test
    void testQueueUnboundedNoTimeout() {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) LoadExecutors.create("pool", 1, null);
        CountDownLatch release = new CountDownLatch(1);
        try {
            pool.execute(() -> awaitQuietly(release));
            for (int i = 0; i < 1_001; i++) {
                pool.execute(() -> {});
            }

            assertThat(pool.getQueue()).hasSize(1_001);
        } finally {
            release.countDown();
            pool.shutdown();
        }
    }

    private static void awaitQuietly(CountDownLatch release) {
        try {
            release.await(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Test
    void testPoolSize() {
        int processors = Runtime.getRuntime().availableProcessors();

        assertThat(LoadExecutors.defaultPoolSize()).isEqualTo(Math.max(16, 2 * processors));
    }

    @Test
    void testUnknownMode() {
        assertThatThrownBy(() -> LoadExecutors.create("threads", 2, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geoserver.acl.client.cache.executor")
                .hasMessageContaining("threads");
    }

    // virtual threads only from Java 24, where a thread waiting in synchronized code frees its carrier
    @Test
    void testAutoMode() throws Exception {
        Thread thread = runOn(LoadExecutors.create("auto", 2, null));

        if (Runtime.version().feature() >= FIRST_RELEASE_WITHOUT_MONITOR_PINNING) {
            assertThat(isVirtual(thread)).isTrue();
        } else {
            assertThat(thread.getName()).startsWith("acl-authorization-load-");
        }
    }

    private static Thread runOn(Executor executor) throws Exception {
        CompletableFuture<Thread> thread = CompletableFuture.supplyAsync(Thread::currentThread, executor);
        return thread.get(5, TimeUnit.SECONDS);
    }

    // Thread.isVirtual() does not exist in the Java 17 API used to compile this module
    private static boolean isVirtual(Thread thread) throws ReflectiveOperationException {
        Method isVirtual = Thread.class.getMethod("isVirtual");
        return (boolean) isVirtual.invoke(thread);
    }
}
