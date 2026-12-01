/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geolatte.geom.crs.CoordinateReferenceSystems.WGS84;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import org.geolatte.geom.G2D;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.Polygon;
import org.geolatte.geom.PositionSequence;
import org.geolatte.geom.PositionSequenceBuilder;
import org.geolatte.geom.PositionSequenceBuilders;
import org.geolatte.geom.codec.Wkt;
import org.geolatte.geom.jts.JTS;
import org.junit.jupiter.api.Test;

class AreaNormalizerTest {

    // a counter-clockwise shell starting off its lowest point, and two clockwise holes out of order
    @Test
    void testPolygonAsJts() {
        assertNormalizedAsJts(
                "SRID=4326;POLYGON((10 0,10 10,0 10,0 0,10 0),(6 6,6 8,8 8,8 6,6 6),(2 2,2 4,4 4,4 2,2 2))");
    }

    @Test
    void testMultiPolygonAsJts() {
        assertNormalizedAsJts("SRID=4326;MULTIPOLYGON(((30 20,30 30,20 30,20 20,30 20)),"
                + "((0 0,0 5,5 5,5 0,0 0)),((15 10,15 15,10 15,10 10,15 10)))");
    }

    @Test
    void testCollectionAsJts() {
        assertNormalizedAsJts("SRID=4326;GEOMETRYCOLLECTION(POLYGON((10 0,10 10,0 10,0 0,10 0)),LINESTRING(5 5,0 0))");
    }

    @Test
    void testEmptyArea() {
        Geometry<?> area = Wkt.fromWkt("SRID=4326;MULTIPOLYGON EMPTY");

        Geometry<?> normalized = AreaNormalizer.normalize(area);

        assertThat(normalized.isEmpty()).isTrue();
        assertThat(normalized.getGeometryType()).isEqualTo(area.getGeometryType());
    }

    @Test
    void testNormalRingNotCopied() {
        Polygon<?> area = (Polygon<?>) Wkt.fromWkt("SRID=4326;POLYGON((0 0,0 10,10 10,10 0,0 0))");

        Polygon<?> normalized = (Polygon<?>) AreaNormalizer.normalize(area);

        PositionSequence<?> positions = normalized.getExteriorRing().getPositions();
        assertThat(positions).isSameAs(area.getExteriorRing().getPositions());
    }

    // JTS copies a ring twice, and allocates an array for each ordinate it reads from a geolatte ring
    @Test
    void testLargeRingCopiedOnce() {
        ThreadMXBean threads = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        assumeTrue(threads.isThreadAllocatedMemorySupported());
        int points = 100_000;
        Polygon<G2D> area = counterClockwiseCircle(points);

        long before = threads.getCurrentThreadAllocatedBytes();
        AreaNormalizer.normalize(area);
        long allocated = threads.getCurrentThreadAllocatedBytes() - before;

        long ringBytes = 16L * points;
        assertThat(allocated).isLessThan(2 * ringBytes);
    }

    private static void assertNormalizedAsJts(String ewkt) {
        Geometry<?> area = Wkt.fromWkt(ewkt);
        org.locationtech.jts.geom.Geometry expected = JTS.to(area).norm();
        assertThat(JTS.to(area).equalsExact(expected))
                .as("already normal: %s", ewkt)
                .isFalse();

        Geometry<?> normalized = AreaNormalizer.normalize(area);

        assertThat(JTS.to(normalized).equalsExact(expected))
                .as("normalized %s", ewkt)
                .isTrue();
    }

    /** Starts on the right of the circle, far from its lowest point at the left. */
    private static Polygon<G2D> counterClockwiseCircle(int points) {
        PositionSequenceBuilder<G2D> builder = PositionSequenceBuilders.fixedSized(points + 1, G2D.class);
        for (int i = 0; i < points; i++) {
            double angle = 2 * Math.PI * i / points;
            builder.add(Math.cos(angle), Math.sin(angle));
        }
        builder.add(1, 0);
        return new Polygon<>(builder.toPositionSequence(), WGS84);
    }
}
