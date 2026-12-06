/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Policy.FixedExpiration;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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
 *
 * <p>A caller waits at most the wait timeout, if there is one, and then throws a {@link DecisionTimeoutException}.
 * Its load goes on, and the decision enters the cache for the next callers.
 */
final class DecisionCache<K, V> {

    private final AsyncCache<K, V> cache;
    private final Executor loadExecutor;
    private final boolean keepsNothing;
    private final @Nullable Duration waitTimeout;

    DecisionCache(AsyncCache<K, V> cache, Executor loadExecutor, @Nullable Duration waitTimeout) {
        this.cache = cache;
        this.loadExecutor = loadExecutor;
        this.keepsNothing = expiresOnWrite(cache);
        this.waitTimeout = waitTimeout;
    }

    /** Waits for the decision, and throws the exception of a failed load as thrown by the loader. */
    V get(K key, Function<K, V> loader) {
        CompletableFuture<V> load = cache.get(key, (k, cacheExecutor) -> loadAsync(k, loader));
        V decision = join(key, load, load);
        if (keepsNothing) {
            cache.asMap().remove(key, load);
        }
        return decision;
    }

    /**
     * Waits for the value as {@link #get(Object, Function)} does. If this call loaded the value, afterLoad runs once
     * the cache counts its weight. Caffeine counts a load when it handles its completion, and that may happen after
     * the caller wakes up. Replacing the completed load with itself counts it at once.
     */
    V get(K key, Function<K, V> loader, Runnable afterLoad) {
        AtomicBoolean started = new AtomicBoolean();
        CompletableFuture<V> load = cache.get(key, (k, cacheExecutor) -> {
            started.set(true);
            return loadAsync(k, loader);
        });
        V value = join(key, load, load);
        if (started.get()) {
            cache.asMap().replace(key, load, load);
            afterLoad.run();
        }
        if (keepsNothing) {
            cache.asMap().remove(key, load);
        }
        return value;
    }

    /**
     * Waits for a value held by the cache in another form. The caller that loads the value gets it as loaded, and
     * does not wait for its stored form. The other callers rebuild the value from its stored form.
     */
    <R> R get(K key, Function<K, R> loader, Function<R, V> toStored, Function<V, R> fromStored) {
        AtomicReference<CompletableFuture<R>> started = new AtomicReference<>();
        CompletableFuture<V> stored = cache.get(key, (k, cacheExecutor) -> {
            CompletableFuture<R> loaded = new CompletableFuture<>();
            started.set(loaded);
            return loadAsync(k, loader, toStored, loaded);
        });
        CompletableFuture<R> loaded = started.get();
        R value;
        if (loaded == null) {
            value = fromStored.apply(join(key, stored, stored));
        } else {
            value = join(key, stored, loaded);
        }
        if (keepsNothing) {
            cache.asMap().remove(key, stored);
        }
        return value;
    }

    /** Stores the value unless the key holds one: returns the value held then, or else the given value. */
    V share(K key, V value) {
        CompletableFuture<V> held = cache.asMap().putIfAbsent(key, CompletableFuture.completedFuture(value));
        V heldValue = held == null ? null : valueIfReady(held);
        return heldValue == null ? value : heldValue;
    }

    /** Removes the entry of the key if it still holds this value. */
    void removeStored(K key, V value) {
        CompletableFuture<V> held = cache.getIfPresent(key);
        if (held != null && valueIfReady(held) == value) {
            cache.asMap().remove(key, held);
        }
    }

    /** Whether the cache drops each value once its callers have it: a time-to-live of zero. */
    boolean keepsNothing() {
        return keepsNothing;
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

    private <R> CompletableFuture<V> loadAsync(
            K key, Function<K, R> loader, Function<R, V> toStored, CompletableFuture<R> loaded) {
        CompletableFuture<V> stored = new CompletableFuture<>();
        loadExecutor.execute(() -> complete(loaded, stored, key, loader, toStored));
        return stored;
    }

    /**
     * Completes the loaded value, then its stored form. A failed load fails both with the same cancellation:
     * Caffeine logs other failures. An {@link Error} of the loader must fail them too: the callers would wait forever.
     */
    @SuppressWarnings("java:S1181")
    private static <K, R, V> void complete(
            CompletableFuture<R> loaded,
            CompletableFuture<V> stored,
            K key,
            Function<K, R> loader,
            Function<R, V> toStored) {
        R value;
        try {
            value = loader.apply(key);
        } catch (RuntimeException | Error e) {
            CancellationException failure = cancellation(e);
            loaded.completeExceptionally(failure);
            stored.completeExceptionally(failure);
            return;
        }
        loaded.complete(value);
        complete(stored, value, toStored);
    }

    @SuppressWarnings("java:S1181") // an Error of the loader must fail the load, or the callers wait forever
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

    /**
     * Waits for the result of the entry. If it failed, removes the entry and throws the failure of the loader. A
     * caller that stops waiting leaves the entry in the cache, with its load.
     */
    private <R> R join(K key, CompletableFuture<V> entry, CompletableFuture<R> result) {
        try {
            return await(result);
        } catch (CancellationException | CompletionException e) {
            cache.asMap().remove(key, entry);
            throw unwrap(e);
        }
    }

    /** Waits for the result, at most the wait timeout if there is one. An interrupted caller stays interrupted. */
    private <R> R await(CompletableFuture<R> result) {
        if (waitTimeout == null) {
            return result.join();
        }
        try {
            long nanos = TimeUnit.NANOSECONDS.convert(waitTimeout);
            return result.get(nanos, TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            throw DecisionTimeoutException.timedOut(waitTimeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw DecisionTimeoutException.interrupted();
        } catch (ExecutionException e) {
            throw new CompletionException(e.getCause());
        }
    }

    private static <T> @Nullable T valueIfReady(CompletableFuture<T> future) {
        if (future.isDone() && !future.isCompletedExceptionally()) {
            return future.join();
        }
        return null;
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
    @SuppressWarnings("java:S110") // Caffeine does not log a load failed with a cancellation
    private static final class FailedLoad extends CancellationException {

        private static final long serialVersionUID = 1L;

        FailedLoad(Throwable failure) {
            super(failure.getMessage());
            initCause(failure);
        }
    }
}
