/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LoadExecutorsTest {

    private static final int FIRST_RELEASE_WITHOUT_MONITOR_PINNING = 24;

    @Test
    void testPoolThreads() throws Exception {
        Thread thread = runOn(LoadExecutors.create("pool", 2));

        assertThat(thread.isDaemon()).isTrue();
        assertThat(thread.getName()).startsWith("acl-authorization-load-");
    }

    // an application context closed without shutting the pool down leaves no idle threads behind
    @Test
    void testIdlePoolThreadsEnd() {
        ThreadPoolExecutor pool = (ThreadPoolExecutor) LoadExecutors.create("pool", 2);

        assertThat(pool.allowsCoreThreadTimeOut()).isTrue();
    }

    @Test
    void testPoolSize() {
        int processors = Runtime.getRuntime().availableProcessors();

        assertThat(LoadExecutors.defaultPoolSize()).isEqualTo(Math.max(16, 2 * processors));
    }

    @Test
    void testUnknownMode() {
        assertThatThrownBy(() -> LoadExecutors.create("threads", 2))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geoserver.acl.client.cache.executor")
                .hasMessageContaining("threads");
    }

    // virtual threads only from Java 24, where a thread waiting in synchronized code frees its carrier
    @Test
    void testAutoMode() throws Exception {
        Thread thread = runOn(LoadExecutors.create("auto", 2));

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
