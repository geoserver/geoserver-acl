/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.Scheduler;
import java.time.Duration;
import lombok.NonNull;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AccessSummary;
import org.geoserver.acl.authorization.AccessSummaryRequest;
import org.geoserver.acl.authorization.AdminAccessInfo;
import org.geoserver.acl.authorization.AdminAccessRequest;
import org.geoserver.acl.authorization.cache.CachingAuthorizationService;
import org.springframework.cache.caffeine.CaffeineCacheManager;

/**
 * The three caches of {@link CachingAuthorizationService}, and their names in a {@link CaffeineCacheManager}.
 * Registered there, they appear in {@code /actuator/caches} and in the cache metrics of Spring Boot. The settings of
 * the manager do not apply to them.
 *
 * <p>The data access cache is bounded by an estimate of its bytes, as its decisions hold geometries of very
 * different sizes. The admin and summary caches are bounded by their entry count.
 */
public record AuthorizationCaches(
        @NonNull AsyncCache<AccessRequest, AccessInfo> dataAccess,
        @NonNull AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccess,
        @NonNull AsyncCache<AccessSummaryRequest, AccessSummary> summaries) {

    public static final String DATA_ACCESS = "acl-data-grants";
    public static final String ADMIN_ACCESS = "acl-admin-grants";
    public static final String ACCESS_SUMMARY = "acl-access-summary";

    public static AuthorizationCaches create(AuthorizationCacheSettings settings, long maxHeapBytes) {
        AsyncCache<AccessRequest, AccessInfo> dataAccess = newBuilder(settings)
                .maximumWeight(settings.maximumWeight(maxHeapBytes))
                .weigher(new AccessInfoWeigher())
                .buildAsync();
        AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccess = entryLimited(settings);
        AsyncCache<AccessSummaryRequest, AccessSummary> summaries = entryLimited(settings);
        return new AuthorizationCaches(dataAccess, adminAccess, summaries);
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
        manager.registerCustomCache(DATA_ACCESS, untyped(dataAccess));
        manager.registerCustomCache(ADMIN_ACCESS, untyped(adminAccess));
        manager.registerCustomCache(ACCESS_SUMMARY, untyped(summaries));
    }

    @SuppressWarnings("unchecked")
    private static AsyncCache<Object, Object> untyped(AsyncCache<?, ?> cache) {
        return (AsyncCache<Object, Object>) cache;
    }
}
