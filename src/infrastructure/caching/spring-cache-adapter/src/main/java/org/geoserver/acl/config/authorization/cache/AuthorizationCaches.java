/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import lombok.NonNull;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AccessSummary;
import org.geoserver.acl.authorization.AccessSummaryRequest;
import org.geoserver.acl.authorization.AdminAccessInfo;
import org.geoserver.acl.authorization.AdminAccessRequest;
import org.springframework.cache.caffeine.CaffeineCacheManager;

/**
 * The three caches of {@link org.geoserver.acl.authorization.cache.CachingAuthorizationService}, and the names
 * they get in a {@link CaffeineCacheManager}. Registered there, they appear in {@code /actuator/caches} and in the
 * cache metrics of Spring Boot. The settings of the manager do not apply to them.
 */
public record AuthorizationCaches(
        @NonNull AsyncCache<AccessRequest, AccessInfo> dataAccess,
        @NonNull AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccess,
        @NonNull AsyncCache<AccessSummaryRequest, AccessSummary> summaries) {

    public static final String DATA_ACCESS = "acl-data-grants";
    public static final String ADMIN_ACCESS = "acl-admin-grants";
    public static final String ACCESS_SUMMARY = "acl-access-summary";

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
