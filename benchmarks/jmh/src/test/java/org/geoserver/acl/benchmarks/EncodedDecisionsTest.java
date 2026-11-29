/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Set;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.benchmarks.RequestKeys.Size;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EncodedDecisionsTest {

    private static AccessInfo decision;

    @BeforeAll
    static void createDecision() {
        RequestKeys keys = RequestKeys.generate(Size.SMALL, 7, 1.0);
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), "100m");
        decision = Decisions.of(geometries, keys).forRoles(Set.of("ROLE_R01", "ROLE_R02"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void jsonRoundTripKeepsArea(boolean gzip) {
        byte[] encoded = EncodedDecisions.encode(decision, Encoding.JSON_WKT, gzip);
        AccessInfo decoded = EncodedDecisions.decode(encoded, Encoding.JSON_WKT, gzip);

        assertThat(decoded.intersectArea()).isEqualTo(decision.intersectArea());
        assertThat(decoded.grant()).isEqualTo(decision.grant());
        if (!gzip) {
            assertThat(new String(encoded, UTF_8)).contains("\"wkt\"");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void smileRoundTripKeepsArea(boolean gzip) {
        byte[] encoded = EncodedDecisions.encode(decision, Encoding.SMILE_WKB, gzip);
        AccessInfo decoded = EncodedDecisions.decode(encoded, Encoding.SMILE_WKB, gzip);

        assertThat(decoded.intersectArea()).isEqualTo(decision.intersectArea());
        if (!gzip) {
            assertThat(Arrays.copyOf(encoded, 3)).isEqualTo(":)\n".getBytes(ISO_8859_1));
            assertThat(new String(encoded, ISO_8859_1)).contains("wkb");
        }
    }
}
