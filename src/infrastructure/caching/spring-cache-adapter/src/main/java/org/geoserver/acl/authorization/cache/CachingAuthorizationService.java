/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import java.util.concurrent.Executor;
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
 *
 * <p>The data access decisions hold one copy of each distinct area, shared by the decisions with
 * equal areas.
 *
 * @see DecisionCache
 * @see SharedAreaDecisions
 */
@Slf4j(topic = "org.geoserver.acl.authorization.cache")
public class CachingAuthorizationService extends ForwardingAuthorizationService {

    private final SharedAreaDecisions ruleAccessCache;
    private final DecisionCache<AdminAccessRequest, AdminAccessInfo> adminRuleAccessCache;
    private final DecisionCache<AccessSummaryRequest, AccessSummary> viewablesCache;

    public CachingAuthorizationService(
            @NonNull AuthorizationService delegate,
            @NonNull DataAccessCaches dataAccessCaches,
            @NonNull AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccessCache,
            @NonNull AsyncCache<AccessSummaryRequest, AccessSummary> viewablesCache,
            @NonNull Executor loadExecutor) {
        super(delegate);

        this.ruleAccessCache = new SharedAreaDecisions(dataAccessCaches, loadExecutor);
        this.adminRuleAccessCache = new DecisionCache<>(adminAccessCache, loadExecutor);
        this.viewablesCache = new DecisionCache<>(viewablesCache, loadExecutor);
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
        return ruleAccessCache.get(request, this::load);
    }

    private AccessInfo load(AccessRequest request) {
        return logLoaded(request, super.getAccessInfo(request));
    }

    @Override
    public AdminAccessInfo getAdminAuthorization(@NonNull AdminAccessRequest request) {
        return adminRuleAccessCache.get(request, this::load);
    }

    private AdminAccessInfo load(AdminAccessRequest request) {
        return logLoaded(request, super.getAdminAuthorization(request));
    }

    @Override
    public AccessSummary getUserAccessSummary(@NonNull AccessSummaryRequest request) {
        return viewablesCache.get(request, this::load);
    }

    private AccessSummary load(AccessSummaryRequest request) {
        return logLoaded(request, super.getUserAccessSummary(request));
    }

    private <A> A logLoaded(Object request, A accessInfo) {
        log.debug("loaded {} -> {}", request, accessInfo);
        return accessInfo;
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
