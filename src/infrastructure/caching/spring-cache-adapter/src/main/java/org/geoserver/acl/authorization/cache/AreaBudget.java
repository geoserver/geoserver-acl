/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Policy.Eviction;
import java.util.Optional;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.AccessRequest;
import org.jspecify.annotations.Nullable;

/**
 * Splits one weight limit between the cached decisions and their shared areas. The areas get at most three quarters
 * of it. The decisions get the rest, and at least a quarter: without area rules, they get almost all of it.
 *
 * <p>The limit of the decisions follows the weight of the areas. It is set again when an area enters or leaves its
 * cache. In between, both caches together may exceed the total by the weight of the areas added last.
 */
public final class AreaBudget {

    private final long totalWeight;

    private @Nullable Cache<GeometryId, Geometry<?>> areas;
    private @Nullable Eviction<GeometryId, Geometry<?>> areasEviction;
    private @Nullable Eviction<AccessRequest, CachedGrant> grantsEviction;

    public AreaBudget(long totalWeight) {
        this.totalWeight = totalWeight;
    }

    public long areasMaximum() {
        return totalWeight - totalWeight / 4;
    }

    public long grantsMaximum(long areasWeight) {
        return Math.max(totalWeight / 4, totalWeight - areasWeight);
    }

    /** Resizes the decisions cache from then on, if both caches have a weight limit. */
    public synchronized void watch(
            AsyncCache<AccessRequest, CachedGrant> grants, AsyncCache<GeometryId, Geometry<?>> areas) {
        Optional<Eviction<AccessRequest, CachedGrant>> grantsLimit = weightLimit(grants.synchronous());
        Optional<Eviction<GeometryId, Geometry<?>>> areasLimit = weightLimit(areas.synchronous());
        if (grantsLimit.isPresent() && areasLimit.isPresent()) {
            this.areas = areas.synchronous();
            this.areasEviction = areasLimit.get();
            this.grantsEviction = grantsLimit.get();
        }
    }

    /**
     * Sets the limit of the decisions from the weight of the areas held now. Caffeine counts a new entry at its next
     * maintenance: the areas cache runs one first.
     */
    public synchronized void rebalance() {
        if (areas == null || areasEviction == null || grantsEviction == null) {
            return;
        }
        areas.cleanUp();
        long areasWeight = areasEviction.weightedSize().orElse(0);
        long grantsMaximum = grantsMaximum(areasWeight);
        if (grantsEviction.getMaximum() != grantsMaximum) {
            grantsEviction.setMaximum(grantsMaximum);
        }
    }

    private static <K, V> Optional<Eviction<K, V>> weightLimit(Cache<K, V> cache) {
        return cache.policy().eviction().filter(Eviction::isWeighted);
    }
}
