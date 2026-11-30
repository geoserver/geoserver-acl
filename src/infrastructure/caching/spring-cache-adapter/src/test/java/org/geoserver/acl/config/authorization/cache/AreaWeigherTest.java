/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geoserver.acl.config.authorization.cache.AreaWeigher.BASE_BYTES;
import static org.geoserver.acl.config.authorization.cache.AreaWeigher.BYTES_PER_POINT;

import org.geolatte.geom.Geometry;
import org.geolatte.geom.codec.Wkt;
import org.geoserver.acl.authorization.cache.GeometryId;
import org.junit.jupiter.api.Test;

class AreaWeigherTest {

    @Test
    void testPointsCounted() {
        Geometry<?> fivePoints = Wkt.fromWkt("SRID=4326;POLYGON((0 0,1 0,1 1,0 1,0 0))");

        int weight = new AreaWeigher().weigh(GeometryId.of(fivePoints), fivePoints);

        assertThat(weight).isEqualTo(BASE_BYTES + 5 * BYTES_PER_POINT);
    }
}
