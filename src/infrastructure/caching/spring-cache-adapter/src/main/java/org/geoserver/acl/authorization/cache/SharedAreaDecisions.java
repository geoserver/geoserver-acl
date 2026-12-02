/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.function.Function;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.jspecify.annotations.Nullable;

/**
 * Caches data access decisions with one copy of each distinct area. A decision enters the decisions cache without
 * its areas, with the ids of its areas. Each area enters the areas cache, unless an equal area is there already: the
 * decision then points to that one. A hit sets the shared areas back on the decision.
 *
 * <p>An area may leave its cache before the decisions pointing to it. A hit that finds an area missing reloads the
 * decision of its own key, and takes the area with that id from it. The hits waiting for the same area share this
 * reload. If the reloaded decision has no area with that id, the rules changed in between: the key loads again.
 */
final class SharedAreaDecisions {

    private final DecisionCache<AccessRequest, CachedGrant> grants;
    private final DecisionCache<GeometryId, Geometry<?>> areas;
    private final AreaBudget budget;

    SharedAreaDecisions(DataAccessCaches caches, Executor loadExecutor, @Nullable Duration waitTimeout) {
        this.grants = new DecisionCache<>(caches.grants(), loadExecutor, waitTimeout);
        this.areas = new DecisionCache<>(caches.areas(), loadExecutor, waitTimeout);
        this.budget = caches.budget();
    }

    AccessInfo get(AccessRequest key, Function<AccessRequest, AccessInfo> loader) {
        try {
            return getShared(key, loader);
        } catch (AreaChangedException changed) {
            return getAfterChange(key, loader);
        }
    }

    /** Removes the decisions, the areas and the loads still running, and returns about how many decisions. */
    long clear() {
        long cleared = grants.clear();
        areas.clear();
        return cleared;
    }

    /** Rules changing twice in a row during the reloads of a key: it gets its decision without the cache. */
    private AccessInfo getAfterChange(AccessRequest key, Function<AccessRequest, AccessInfo> loader) {
        try {
            return getShared(key, loader);
        } catch (AreaChangedException changedAgain) {
            return loader.apply(key);
        }
    }

    private AccessInfo getShared(AccessRequest key, Function<AccessRequest, AccessInfo> loader) {
        return grants.get(key, loader, this::toStored, grant -> fromStored(key, grant, loader));
    }

    /**
     * A cache with a time-to-live of zero keeps nothing, and shares nothing: the callers of a load get the decision
     * with its own areas, without hashing them.
     */
    private CachedGrant toStored(AccessInfo decision) {
        Geometry<?> intersectArea = decision.intersectArea();
        Geometry<?> clipArea = decision.clipArea();
        boolean noAreas = intersectArea == null && clipArea == null;
        if (noAreas || grants.keepsNothing()) {
            return new CachedGrant(decision, null, null);
        }
        GeometryId intersectAreaId = share(intersectArea);
        GeometryId clipAreaId = share(clipArea);
        AccessInfo withoutAreas = decision.withIntersectArea(null).withClipArea(null);
        return new CachedGrant(withoutAreas, intersectAreaId, clipAreaId);
    }

    private @Nullable GeometryId share(@Nullable Geometry<?> area) {
        if (area == null) {
            return null;
        }
        GeometryId id = GeometryId.of(area);
        share(id, area);
        return id;
    }

    private void share(GeometryId id, Geometry<?> area) {
        Geometry<?> held = areas.share(id, area);
        if (held == area) {
            budget.rebalance();
        }
    }

    private AccessInfo fromStored(AccessRequest key, CachedGrant grant, Function<AccessRequest, AccessInfo> loader) {
        if (!grant.hasAreas()) {
            return grant.decision();
        }
        try {
            Geometry<?> intersectArea = area(grant.intersectAreaId(), key, loader);
            Geometry<?> clipArea = area(grant.clipAreaId(), key, loader);
            return grant.withAreas(intersectArea, clipArea);
        } catch (AreaChangedException changed) {
            grants.removeStored(key, grant);
            throw changed;
        }
    }

    private @Nullable Geometry<?> area(
            @Nullable GeometryId id, AccessRequest key, Function<AccessRequest, AccessInfo> loader) {
        if (id == null) {
            return null;
        }
        return areas.get(id, areaId -> reload(areaId, key, loader), budget::rebalance);
    }

    /** Reloads the decision of the key, and returns its area with this id. Its other area is shared. */
    private Geometry<?> reload(GeometryId id, AccessRequest key, Function<AccessRequest, AccessInfo> loader) {
        AccessInfo decision = loader.apply(key);
        Geometry<?> intersectArea = withIdOrShared(id, decision.intersectArea());
        Geometry<?> clipArea = withIdOrShared(id, decision.clipArea());
        if (intersectArea != null) {
            return intersectArea;
        }
        if (clipArea != null) {
            return clipArea;
        }
        throw new AreaChangedException(id);
    }

    /** Returns the area if it has this id. Shares it otherwise, and returns null. */
    private @Nullable Geometry<?> withIdOrShared(GeometryId id, @Nullable Geometry<?> area) {
        if (area == null) {
            return null;
        }
        GeometryId areaId = GeometryId.of(area);
        if (areaId.equals(id)) {
            return area;
        }
        share(areaId, area);
        return null;
    }
}
