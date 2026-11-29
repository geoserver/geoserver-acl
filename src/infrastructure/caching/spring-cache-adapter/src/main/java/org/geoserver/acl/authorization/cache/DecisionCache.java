/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Policy.FixedExpiration;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;

/**
 * An async cache of authorization decisions. A decision loads on the load executor, outside the locks of the cache,
 * and the callers of a key share its load.
 *
 * <p>Caffeine handles a completed load in a callback of its future. Until that callback runs, the load does not
 * expire, and a failed load stays in the cache. A caller can wake up before the callback, and request the same key
 * again. The callers clean up instead: a caller removes a failed load, and the completed load of a cache with a
 * time-to-live of zero.
 *
 * <p>Caffeine also logs a warning with the stack trace of each failed load, unless the load was cancelled. The
 * callers report the failure already: a failed load ends as a cancellation, with the exception of the loader as its
 * cause, and the callers throw that exception.
 */
final class DecisionCache<K, V> {

    private final AsyncCache<K, V> cache;
    private final Executor loadExecutor;
    private final boolean keepsNothing;

    DecisionCache(AsyncCache<K, V> cache, Executor loadExecutor) {
        this.cache = cache;
        this.loadExecutor = loadExecutor;
        this.keepsNothing = expiresOnWrite(cache);
    }

    /** Waits for the decision, and throws the exception of a failed load as thrown by the loader. */
    V get(K key, Function<K, V> loader) {
        CompletableFuture<V> load = cache.get(key, (k, cacheExecutor) -> loadAsync(k, loader));
        V decision = join(key, load);
        if (keepsNothing) {
            cache.asMap().remove(key, load);
        }
        return decision;
    }

    /** Removes the decisions and the loads still running, and returns about how many there were. */
    long clear() {
        long size = cache.synchronous().estimatedSize();
        cache.synchronous().invalidateAll();
        return size;
    }

    private CompletableFuture<V> loadAsync(K key, Function<K, V> loader) {
        CompletableFuture<V> load = new CompletableFuture<>();
        loadExecutor.execute(() -> complete(load, key, loader));
        return load;
    }

    private static <K, V> void complete(CompletableFuture<V> load, K key, Function<K, V> loader) {
        try {
            load.complete(loader.apply(key));
        } catch (RuntimeException | Error e) {
            load.completeExceptionally(cancellation(e));
        }
    }

    private static CancellationException cancellation(Throwable failure) {
        return new FailedLoad(failure);
    }

    private V join(K key, CompletableFuture<V> load) {
        try {
            return load.join();
        } catch (CancellationException | CompletionException e) {
            cache.asMap().remove(key, load);
            throw unwrap(e);
        }
    }

    /**
     * Returns the exception of the loader. A caller joining a failed load on Java 25 gets a new cancellation, with
     * the cancellation of the load as its cause: the exception of the loader is the cause of the failed load, wherever
     * that is in the chain.
     */
    private static RuntimeException unwrap(RuntimeException e) {
        Throwable failure = loaderFailure(e);
        if (failure instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        if (failure instanceof Error error) {
            throw error;
        }
        return e;
    }

    private static @Nullable Throwable loaderFailure(Throwable e) {
        Throwable cause = e;
        while (cause != null && !(cause instanceof FailedLoad)) {
            cause = cause.getCause();
        }
        if (cause == null) {
            return e.getCause();
        }
        return cause.getCause();
    }

    private static <K, V> boolean expiresOnWrite(AsyncCache<K, V> cache) {
        Optional<FixedExpiration<K, V>> expiry = cache.synchronous().policy().expireAfterWrite();
        return expiry.map(fixed -> fixed.getExpiresAfter().isZero()).orElse(false);
    }

    /** A failed load, completed as a cancellation, with the exception of the loader as its cause. */
    private static final class FailedLoad extends CancellationException {

        private static final long serialVersionUID = 1L;

        FailedLoad(Throwable failure) {
            super(failure.getMessage());
            initCause(failure);
        }
    }
}
