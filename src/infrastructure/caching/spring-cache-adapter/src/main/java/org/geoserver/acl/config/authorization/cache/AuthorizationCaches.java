/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.RemovalCause;
import com.github.benmanes.caffeine.cache.Scheduler;
import java.time.Duration;
import lombok.NonNull;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AccessSummary;
import org.geoserver.acl.authorization.AccessSummaryRequest;
import org.geoserver.acl.authorization.AdminAccessInfo;
import org.geoserver.acl.authorization.AdminAccessRequest;
import org.geoserver.acl.authorization.cache.AreaBudget;
import org.geoserver.acl.authorization.cache.CachedGrant;
import org.geoserver.acl.authorization.cache.CachingAuthorizationService;
import org.geoserver.acl.authorization.cache.DataAccessCaches;
import org.geoserver.acl.authorization.cache.GeometryId;
import org.springframework.cache.caffeine.CaffeineCacheManager;

/**
 * The caches of {@link CachingAuthorizationService}, and their names in a {@link CaffeineCacheManager}.
 * Registered there, they appear in {@code /actuator/caches} and in the cache metrics of Spring Boot. The settings of
 * the manager do not apply to them.
 *
 * <p>The data access decisions and their shared areas are bounded together by an estimate of their bytes, as areas
 * hold geometries of very different sizes. The admin and summary caches are bounded by their entry count.
 */
public record AuthorizationCaches(
        @NonNull DataAccessCaches dataAccess,
        @NonNull AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccess,
        @NonNull AsyncCache<AccessSummaryRequest, AccessSummary> summaries) {

    public static final String DATA_ACCESS = "acl-data-grants";
    public static final String GRANT_AREAS = "acl-data-grant-areas";
    public static final String ADMIN_ACCESS = "acl-admin-grants";
    public static final String ACCESS_SUMMARY = "acl-access-summary";

    public static AuthorizationCaches create(AuthorizationCacheSettings settings, long maxHeapBytes) {
        DataAccessCaches dataAccess = dataAccess(settings, settings.maximumWeight(maxHeapBytes));
        AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccess = entryLimited(settings);
        AsyncCache<AccessSummaryRequest, AccessSummary> summaries = entryLimited(settings);
        return new AuthorizationCaches(dataAccess, adminAccess, summaries);
    }

    private static DataAccessCaches dataAccess(AuthorizationCacheSettings settings, long totalWeight) {
        AreaBudget budget = new AreaBudget(totalWeight);
        AsyncCache<AccessRequest, CachedGrant> grants = newBuilder(settings)
                .maximumWeight(totalWeight)
                .weigher(new GrantWeigher())
                .buildAsync();
        AsyncCache<GeometryId, Geometry<?>> areas = areas(settings, budget);
        budget.watch(grants, areas);
        return new DataAccessCaches(grants, areas, budget);
    }

    /** Areas expire after access only: an id follows the content of its area, and an area is never stale. */
    private static AsyncCache<GeometryId, Geometry<?>> areas(AuthorizationCacheSettings settings, AreaBudget budget) {
        Caffeine<Object, Object> builder = Caffeine.newBuilder()
                .scheduler(Scheduler.systemScheduler())
                .recordStats()
                .maximumWeight(budget.areasMaximum());
        Duration areaExpiry = settings.areaExpiry();
        if (areaExpiry != null) {
            builder.expireAfterAccess(areaExpiry);
        }
        return builder.weigher(new AreaWeigher())
                .removalListener((GeometryId id, Geometry<?> area, RemovalCause cause) -> budget.rebalance())
                .buildAsync();
    }

    private static <K, V> AsyncCache<K, V> entryLimited(AuthorizationCacheSettings settings) {
        return newBuilder(settings).maximumSize(settings.maxEntries()).buildAsync();
    }

    /**
     * The system scheduler removes expired entries on time, instead of at the next operation on the cache: an idle
     * cache gives its memory back too.
     */
    private static Caffeine<Object, Object> newBuilder(AuthorizationCacheSettings settings) {
        Caffeine<Object, Object> builder =
                Caffeine.newBuilder().scheduler(Scheduler.systemScheduler()).recordStats();
        Duration ttl = settings.ttl();
        if (ttl != null) {
            builder.expireAfterWrite(ttl);
        }
        Duration idleExpiry = settings.idleExpiry();
        if (idleExpiry != null) {
            builder.expireAfterAccess(idleExpiry);
        }
        return builder;
    }

    public void registerIn(CaffeineCacheManager manager) {
        manager.registerCustomCache(DATA_ACCESS, untyped(dataAccess.grants()));
        manager.registerCustomCache(GRANT_AREAS, untyped(dataAccess.areas()));
        manager.registerCustomCache(ADMIN_ACCESS, untyped(adminAccess));
        manager.registerCustomCache(ACCESS_SUMMARY, untyped(summaries));
    }

    @SuppressWarnings("unchecked")
    private static AsyncCache<Object, Object> untyped(AsyncCache<?, ?> cache) {
        return (AsyncCache<Object, Object>) cache;
    }
}
