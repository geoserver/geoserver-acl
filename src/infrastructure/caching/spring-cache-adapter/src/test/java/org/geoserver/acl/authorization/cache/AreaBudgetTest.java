/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.codec.Wkt;
import org.geoserver.acl.authorization.AccessRequest;
import org.junit.jupiter.api.Test;

class AreaBudgetTest {

    private final AreaBudget budget = new AreaBudget(1000);

    @Test
    void testAreasMaximum() {
        assertThat(budget.areasMaximum()).isEqualTo(750);
        assertThat(new AreaBudget(Long.MAX_VALUE).areasMaximum()).isPositive();
    }

    @Test
    void testGrantsGetTheRest() {
        assertThat(budget.grantsMaximum(0)).isEqualTo(1000);
        assertThat(budget.grantsMaximum(100)).isEqualTo(900);
    }

    @Test
    void testGrantsFloor() {
        assertThat(budget.grantsMaximum(900)).isEqualTo(250);
    }

    @Test
    void testRebalanceResizes() {
        AsyncCache<AccessRequest, CachedGrant> grants = Caffeine.newBuilder()
                .maximumWeight(1000)
                .weigher((AccessRequest key, CachedGrant grant) -> 1)
                .buildAsync();
        AsyncCache<GeometryId, Geometry<?>> areas = Caffeine.newBuilder()
                .maximumWeight(budget.areasMaximum())
                .weigher((GeometryId id, Geometry<?> area) -> 300)
                .buildAsync();
        budget.watch(grants, areas);
        Geometry<?> area = Wkt.fromWkt("SRID=4326;POLYGON((0 0,0 1,1 1,1 0,0 0))");

        areas.synchronous().put(GeometryId.of(area), area);
        budget.rebalance();

        long grantsMaximum =
                grants.synchronous().policy().eviction().orElseThrow().getMaximum();
        assertThat(grantsMaximum).isEqualTo(700);
    }

    @Test
    void testUnboundedNotResized() {
        AsyncCache<AccessRequest, CachedGrant> grants = Caffeine.newBuilder().buildAsync();
        AsyncCache<GeometryId, Geometry<?>> areas = Caffeine.newBuilder().buildAsync();
        budget.watch(grants, areas);

        budget.rebalance();

        assertThat(grants.synchronous().policy().eviction()).isEmpty();
    }
}
