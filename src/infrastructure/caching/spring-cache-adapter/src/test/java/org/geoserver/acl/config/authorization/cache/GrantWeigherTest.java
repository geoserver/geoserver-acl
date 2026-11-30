/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geoserver.acl.config.authorization.cache.GrantWeigher.BASE_BYTES;
import static org.geoserver.acl.config.authorization.cache.GrantWeigher.ID_BYTES;

import java.util.HashSet;
import java.util.Set;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.cache.CachedGrant;
import org.geoserver.acl.authorization.cache.GeometryId;
import org.geoserver.acl.domain.rules.LayerAttribute;
import org.geoserver.acl.domain.rules.LayerAttribute.AccessType;
import org.junit.jupiter.api.Test;

/**
 * The measured costs come from cached entries on the heap of Java 25, with compressed references: a decision with
 * 100 attributes takes 145 bytes per attribute, and a CQL filter of 1000 characters takes 1037 bytes.
 */
class GrantWeigherTest {

    private static final int MEASURED_BYTES_PER_ATTRIBUTE = 145;
    private static final int MEASURED_FILTER_BYTES = 1037;

    private final GrantWeigher weigher = new GrantWeigher();
    private final AccessRequest emptyKey = AccessRequest.builder().build();

    @Test
    void testIdsCounted() {
        CachedGrant withIds = new CachedGrant(AccessInfo.ALLOW_ALL, new GeometryId(1, 2), new GeometryId(3, 4));

        assertThat(weigher.weigh(emptyKey, withIds)).isEqualTo(BASE_BYTES + 2 * ID_BYTES);
    }

    @Test
    void testNoIds() {
        assertThat(weigh(emptyKey, AccessInfo.DENY_ALL)).isEqualTo(BASE_BYTES);
    }

    @Test
    void testAttributesCounted() {
        Set<LayerAttribute> attributes = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            String name = String.format("attribute_%03d", i);
            attributes.add(new LayerAttribute(name, "java.lang.String", AccessType.READONLY));
        }
        AccessInfo decision = AccessInfo.ALLOW_ALL.withAttributes(attributes);

        int attributesWeight = weigh(emptyKey, decision) - weigh(emptyKey, AccessInfo.ALLOW_ALL);
        assertThat(attributesWeight).isGreaterThanOrEqualTo(100 * MEASURED_BYTES_PER_ATTRIBUTE);
    }

    @Test
    void testFilterCounted() {
        AccessInfo decision = AccessInfo.ALLOW_ALL.withCqlFilterRead("a".repeat(1000));

        int filterWeight = weigh(emptyKey, decision) - weigh(emptyKey, AccessInfo.ALLOW_ALL);
        assertThat(filterWeight).isGreaterThanOrEqualTo(MEASURED_FILTER_BYTES);
    }

    @Test
    void testKeyStringsCounted() {
        AccessRequest key = AccessRequest.builder()
                .roles("ROLE_AUTHENTICATED")
                .layer("l".repeat(1000))
                .build();

        int keyWeight = weigh(key, AccessInfo.DENY_ALL) - weigh(emptyKey, AccessInfo.DENY_ALL);
        assertThat(keyWeight).isGreaterThan(1000 + "ROLE_AUTHENTICATED".length());
    }

    @Test
    void testWeightCapped() {
        assertThat(GrantWeigher.toWeight(Long.MAX_VALUE)).isEqualTo(Integer.MAX_VALUE);
    }

    private int weigh(AccessRequest key, AccessInfo decision) {
        return weigher.weigh(key, new CachedGrant(decision, null, null));
    }
}
