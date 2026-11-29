/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Function;
import lombok.NonNull;
import lombok.extern.slf4j.Slf4j;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AccessSummary;
import org.geoserver.acl.authorization.AccessSummaryRequest;
import org.geoserver.acl.authorization.AdminAccessInfo;
import org.geoserver.acl.authorization.AdminAccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.authorization.ForwardingAuthorizationService;
import org.geoserver.acl.domain.adminrules.AdminRuleEvent;
import org.geoserver.acl.domain.rules.RuleEvent;
import org.springframework.context.event.EventListener;

/**
 * {@link AuthorizationService} decorator that caches requests and responses, listens to events for
 * eviction.
 *
 * <p>All {@link RuleEvent rule events} result in a full eviction of the {@link AccessInfo} cache,
 * and all {@link AdminRuleEvent adminrule events} in the eviction of the {@link AdminAccessInfo}
 * cache.
 *
 * <p>Decisions load on the load executor, outside the locks of the caches. A request waits only for
 * the load of its own key, and callers of the same key share one load. An eviction also removes the
 * loads still running: their callers get the decision, and the cache does not keep it.
 */
@Slf4j(topic = "org.geoserver.acl.authorization.cache")
public class CachingAuthorizationService extends ForwardingAuthorizationService {

    private final AsyncCache<AccessRequest, AccessInfo> ruleAccessCache;
    private final AsyncCache<AdminAccessRequest, AdminAccessInfo> adminRuleAccessCache;
    private final AsyncCache<AccessSummaryRequest, AccessSummary> viewablesCache;
    private final Executor loadExecutor;

    public CachingAuthorizationService(
            @NonNull AuthorizationService delegate,
            @NonNull AsyncCache<AccessRequest, AccessInfo> dataAccessCache,
            @NonNull AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccessCache,
            @NonNull AsyncCache<AccessSummaryRequest, AccessSummary> viewablesCache,
            @NonNull Executor loadExecutor) {
        super(delegate);

        this.ruleAccessCache = dataAccessCache;
        this.adminRuleAccessCache = adminAccessCache;
        this.viewablesCache = viewablesCache;
        this.loadExecutor = loadExecutor;
    }

    @EventListener(RuleEvent.class)
    public void onRuleEventEvictAll(RuleEvent event) {
        long evictCount = evictAll(ruleAccessCache);
        evictViewables();
        log.debug("evicted all {} authorizations upon event {}", evictCount, event);
    }

    @EventListener(AdminRuleEvent.class)
    public void onAdminRuleEventEvictAll(AdminRuleEvent event) {
        long evictCount = evictAll(adminRuleAccessCache);
        evictViewables();
        log.debug("evicted all {} admin authorizations upon event {}", evictCount, event);
    }

    @Override
    public AccessInfo getAccessInfo(@NonNull AccessRequest request) {
        return get(ruleAccessCache, request, this::load);
    }

    private AccessInfo load(AccessRequest request) {
        return logLoaded(request, super.getAccessInfo(request));
    }

    @Override
    public AdminAccessInfo getAdminAuthorization(@NonNull AdminAccessRequest request) {
        return get(adminRuleAccessCache, request, this::load);
    }

    private AdminAccessInfo load(AdminAccessRequest request) {
        return logLoaded(request, super.getAdminAuthorization(request));
    }

    @Override
    public AccessSummary getUserAccessSummary(@NonNull AccessSummaryRequest request) {
        return get(viewablesCache, request, this::load);
    }

    private AccessSummary load(AccessSummaryRequest request) {
        return logLoaded(request, super.getUserAccessSummary(request));
    }

    private <A> A logLoaded(Object request, A accessInfo) {
        log.debug("loaded and cached {} -> {}", request, accessInfo);
        return accessInfo;
    }

    /**
     * Waits for the decision, and throws the exception of a failed load as thrown by the delegate. Caffeine
     * removes a failed load once its callbacks run, and a caller can wake up before them: the caller removes
     * the failed load itself, so that its next request loads again.
     */
    private <K, V> V get(AsyncCache<K, V> cache, K key, Function<K, V> loader) {
        CompletableFuture<V> decision = cache.get(key, (k, cacheExecutor) -> loadAsync(k, loader));
        try {
            return decision.join();
        } catch (CompletionException e) {
            cache.asMap().remove(key, decision);
            throw unwrap(e);
        }
    }

    private <K, V> CompletableFuture<V> loadAsync(K key, Function<K, V> loader) {
        return CompletableFuture.supplyAsync(() -> loader.apply(key), loadExecutor);
    }

    private static RuntimeException unwrap(CompletionException e) {
        Throwable cause = e.getCause();
        if (cause instanceof RuntimeException runtimeException) {
            return runtimeException;
        }
        if (cause instanceof Error error) {
            throw error;
        }
        return e;
    }

    public void evictAll() {
        long dataAuth = evictAll(ruleAccessCache);
        long adminAuth = evictAll(adminRuleAccessCache);
        long summaries = evictAll(viewablesCache);
        long total = dataAuth + adminAuth + summaries;
        log.info("evicted {} cached ACL authorizations", total);
    }

    private long evictAll(AsyncCache<?, ?> cache) {
        long size = cache.synchronous().estimatedSize();
        cache.synchronous().invalidateAll();
        return size;
    }

    void evictViewables() {
        evictAll(viewablesCache);
    }
}
