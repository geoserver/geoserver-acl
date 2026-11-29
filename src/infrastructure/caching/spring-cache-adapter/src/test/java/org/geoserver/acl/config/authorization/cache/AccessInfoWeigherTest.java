/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geoserver.acl.config.authorization.cache.AccessInfoWeigher.BASE_BYTES;
import static org.geoserver.acl.config.authorization.cache.AccessInfoWeigher.BYTES_PER_POINT;

import java.util.HashSet;
import java.util.Set;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.codec.Wkt;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.domain.rules.LayerAttribute;
import org.geoserver.acl.domain.rules.LayerAttribute.AccessType;
import org.junit.jupiter.api.Test;

/**
 * The measured costs come from cached entries on the heap of Java 25, with compressed references: a decision with
 * 100 attributes takes 145 bytes per attribute, and a CQL filter of 1000 characters takes 1037 bytes.
 */
class AccessInfoWeigherTest {

    private static final int MEASURED_BYTES_PER_ATTRIBUTE = 145;
    private static final int MEASURED_FILTER_BYTES = 1037;

    private final AccessInfoWeigher weigher = new AccessInfoWeigher();
    private final AccessRequest emptyKey = AccessRequest.builder().build();

    @Test
    void testBothGeometries() {
        Geometry<?> fivePositions = Wkt.fromWkt("SRID=4326;POLYGON((0 0,1 0,1 1,0 1,0 0))");
        Geometry<?> fourPositions = Wkt.fromWkt("SRID=4326;POLYGON((0 0,1 0,1 1,0 0))");
        AccessInfo decision =
                AccessInfo.ALLOW_ALL.withIntersectArea(fivePositions).withClipArea(fourPositions);

        assertThat(weigher.weigh(emptyKey, decision)).isEqualTo(BASE_BYTES + 9 * BYTES_PER_POINT);
    }

    @Test
    void testNoGeometry() {
        assertThat(weigher.weigh(emptyKey, AccessInfo.DENY_ALL)).isEqualTo(BASE_BYTES);
    }

    @Test
    void testAttributesCounted() {
        Set<LayerAttribute> attributes = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String name = String.format("attribute_%03d", i);
            attributes.add(new LayerAttribute(name, "java.lang.String", AccessType.READONLY));
        }
        AccessInfo decision = AccessInfo.ALLOW_ALL.withAttributes(attributes);

        int attributesWeight = weigher.weigh(emptyKey, decision) - weigher.weigh(emptyKey, AccessInfo.ALLOW_ALL);
        assertThat(attributesWeight).isGreaterThanOrEqualTo(100 * MEASURED_BYTES_PER_ATTRIBUTE);
    }

    @Test
    void testFilterCounted() {
        AccessInfo decision = AccessInfo.ALLOW_ALL.withCqlFilterRead("a".repeat(1000));

        int filterWeight = weigher.weigh(emptyKey, decision) - weigher.weigh(emptyKey, AccessInfo.ALLOW_ALL);
        assertThat(filterWeight).isGreaterThanOrEqualTo(MEASURED_FILTER_BYTES);
    }

    @Test
    void testKeyStringsCounted() {
        AccessRequest key = AccessRequest.builder()
                .roles("ROLE_AUTHENTICATED")
                .layer("l".repeat(1000))
                .build();

        int keyWeight = weigher.weigh(key, AccessInfo.DENY_ALL) - weigher.weigh(emptyKey, AccessInfo.DENY_ALL);
        assertThat(keyWeight).isGreaterThan(1000 + "ROLE_AUTHENTICATED".length());
    }

    @Test
    void testWeightCapped() {
        assertThat(AccessInfoWeigher.toWeight(Long.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
    }
}
