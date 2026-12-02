/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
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
import org.jspecify.annotations.Nullable;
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
 *
 * <p>The data access decisions hold one copy of each distinct area, shared by the decisions with
 * equal areas.
 *
 * <p>A request waits for its decision at most the wait timeout, if there is one. If the area of a
 * cached decision left the cache, the request waits for the area again, with the same limit. When
 * the time runs out, the request fails with a {@link DecisionTimeoutException}. The load goes on,
 * and its decision serves the next requests.
 *
 * <p>The request fails instead of being denied, because GeoServer combines several decisions per
 * request. A made-up denial among them could lift the area limit of another decision.
 *
 * @see DecisionCache
 * @see SharedAreaDecisions
 */
@Slf4j(topic = "org.geoserver.acl.authorization.cache")
public class CachingAuthorizationService extends ForwardingAuthorizationService {

    private final SharedAreaDecisions ruleAccessCache;
    private final DecisionCache<AdminAccessRequest, AdminAccessInfo> adminRuleAccessCache;
    private final DecisionCache<AccessSummaryRequest, AccessSummary> viewablesCache;
    private final LongAdder timeouts = new LongAdder();

    public CachingAuthorizationService(
            @NonNull AuthorizationService delegate,
            @NonNull DataAccessCaches dataAccessCaches,
            @NonNull AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccessCache,
            @NonNull AsyncCache<AccessSummaryRequest, AccessSummary> viewablesCache,
            @NonNull Executor loadExecutor,
            @Nullable Duration waitTimeout) {
        super(delegate);

        this.ruleAccessCache = new SharedAreaDecisions(dataAccessCaches, loadExecutor, waitTimeout);
        this.adminRuleAccessCache = new DecisionCache<>(adminAccessCache, loadExecutor, waitTimeout);
        this.viewablesCache = new DecisionCache<>(viewablesCache, loadExecutor, waitTimeout);
    }

    @EventListener(RuleEvent.class)
    public void onRuleEventEvictAll(RuleEvent event) {
        long evictCount = ruleAccessCache.clear();
        evictViewables();
        log.debug("evicted all {} authorizations upon event {}", evictCount, event);
    }

    @EventListener(AdminRuleEvent.class)
    public void onAdminRuleEventEvictAll(AdminRuleEvent event) {
        long evictCount = adminRuleAccessCache.clear();
        evictViewables();
        log.debug("evicted all {} admin authorizations upon event {}", evictCount, event);
    }

    @Override
    public AccessInfo getAccessInfo(@NonNull AccessRequest request) {
        return countingTimeouts(request, () -> ruleAccessCache.get(request, this::load));
    }

    private AccessInfo load(AccessRequest request) {
        return logLoaded(request, super.getAccessInfo(request));
    }

    @Override
    public AdminAccessInfo getAdminAuthorization(@NonNull AdminAccessRequest request) {
        return countingTimeouts(request, () -> adminRuleAccessCache.get(request, this::load));
    }

    private AdminAccessInfo load(AdminAccessRequest request) {
        return logLoaded(request, super.getAdminAuthorization(request));
    }

    @Override
    public AccessSummary getUserAccessSummary(@NonNull AccessSummaryRequest request) {
        return countingTimeouts(request, () -> viewablesCache.get(request, this::load));
    }

    private AccessSummary load(AccessSummaryRequest request) {
        return logLoaded(request, super.getUserAccessSummary(request));
    }

    private <A> A logLoaded(Object request, A accessInfo) {
        log.debug("loaded {} -> {}", request, accessInfo);
        return accessInfo;
    }

    /** Counts and logs a request whose decision did not arrive in time, and fails it. */
    private <A> A countingTimeouts(Object request, Supplier<A> decision) {
        try {
            return decision.get();
        } catch (DecisionTimeoutException e) {
            timeouts.increment();
            log.warn("{}: {}", e.getMessage(), request);
            throw e;
        }
    }

    /**
     * The requests failed because their decision did not arrive within the wait timeout, or because their thread was
     * interrupted while waiting.
     */
    public long timeouts() {
        return timeouts.sum();
    }

    public void evictAll() {
        long dataAuth = ruleAccessCache.clear();
        long adminAuth = adminRuleAccessCache.clear();
        long summaries = viewablesCache.clear();
        long total = dataAuth + adminAuth + summaries;
        log.info("evicted {} cached ACL authorizations", total);
    }

    void evictViewables() {
        viewablesCache.clear();
    }
}
