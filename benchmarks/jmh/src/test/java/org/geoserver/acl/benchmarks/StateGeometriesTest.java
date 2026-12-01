/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import static org.assertj.core.api.Assertions.assertThat;

import org.geolatte.geom.MultiPolygon;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class StateGeometriesTest {

    @ParameterizedTest
    @ValueSource(strings = {"full", "100m"})
    void loadsAllStates(String profile) {
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), profile);

        assertThat(geometries.slugs()).hasSize(16).contains("bayern", "baden-wuerttemberg", "thueringen");
        for (String slug : geometries.slugs()) {
            MultiPolygon<?> geometry = geometries.get(slug);
            assertThat(geometry.getSRID()).as(slug).isEqualTo(4326);
            assertThat(geometry.getNumPositions()).as(slug).isEqualTo(geometries.points(slug));
        }
    }

    @Test
    void fullHasAllPoints() {
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), "full");

        int total = geometries.slugs().stream().mapToInt(geometries::points).sum();

        assertThat(total).isEqualTo(479_383);
    }
}
