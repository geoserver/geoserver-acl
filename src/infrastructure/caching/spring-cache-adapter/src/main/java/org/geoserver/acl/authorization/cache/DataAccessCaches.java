/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import lombok.NonNull;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.AccessRequest;

/**
 * The two caches of the data access decisions: the decisions without their areas, and the areas, held once for each
 * distinct area. The budget gives the decisions the room left by the areas.
 */
public record DataAccessCaches(
        @NonNull AsyncCache<AccessRequest, CachedGrant> grants,
        @NonNull AsyncCache<GeometryId, Geometry<?>> areas,
        @NonNull AreaBudget budget) {}
