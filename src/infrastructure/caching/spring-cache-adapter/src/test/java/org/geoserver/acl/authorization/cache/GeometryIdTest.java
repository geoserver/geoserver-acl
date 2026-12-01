/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geolatte.geom.builder.DSL.c;
import static org.geolatte.geom.builder.DSL.g;
import static org.geolatte.geom.builder.DSL.polygon;
import static org.geolatte.geom.builder.DSL.ring;
import static org.geolatte.geom.crs.CoordinateReferenceSystems.PROJECTED_2D_METER;
import static org.geolatte.geom.crs.CoordinateReferenceSystems.WGS84;

import java.util.List;
import java.util.stream.Stream;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.codec.Wkt;
import org.junit.jupiter.api.Test;

class GeometryIdTest {

    private static final String SQUARE = "MULTIPOLYGON(((0 0,0 10,10 10,10 0,0 0)))";

    @Test
    void testEqualGeometriesEqualIds() {
        GeometryId id1 = GeometryId.of(Wkt.fromWkt("SRID=4326;" + SQUARE));
        GeometryId id2 = GeometryId.of(Wkt.fromWkt("SRID=4326;" + SQUARE));
        assertThat(id1).isEqualTo(id2);
    }

    @Test
    void testSridMatters() {
        GeometryId wgs84 = GeometryId.of(Wkt.fromWkt("SRID=4326;" + SQUARE));
        GeometryId webMercator = GeometryId.of(Wkt.fromWkt("SRID=3857;" + SQUARE));
        assertThat(wgs84).isNotEqualTo(webMercator);
    }

    // the same rings, as two polygons or as a polygon with a hole
    @Test
    void testStructureMatters() {
        String twoPolygons = "MULTIPOLYGON(((0 0,0 10,10 10,10 0,0 0)),((2 2,8 2,8 8,2 8,2 2)))";
        String polygonWithHole = "MULTIPOLYGON(((0 0,0 10,10 10,10 0,0 0),(2 2,8 2,8 8,2 8,2 2)))";
        GeometryId parts = GeometryId.of(Wkt.fromWkt(twoPolygons));
        GeometryId hole = GeometryId.of(Wkt.fromWkt(polygonWithHole));
        assertThat(parts).isNotEqualTo(hole);
    }

    @Test
    void testCoordinateMatters() {
        GeometryId square = GeometryId.of(Wkt.fromWkt(SQUARE));
        GeometryId moved = GeometryId.of(Wkt.fromWkt("MULTIPOLYGON(((0 0,0 10,10.000001 10,10 0,0 0)))"));
        assertThat(square).isNotEqualTo(moved);
    }

    @Test
    void testLastBitsIgnored() {
        double lon = 50.0;
        double easting = 5_000_000.0;
        Geometry<?> degrees = polygon(WGS84, ring(g(lon, 0), g(lon, 1), g(lon + 1, 1), g(lon, 0)));
        Geometry<?> degreesNext =
                polygon(WGS84, ring(g(Math.nextUp(lon), 0), g(lon, 1), g(lon + 1, 1), g(Math.nextUp(lon), 0)));
        Geometry<?> meters =
                polygon(PROJECTED_2D_METER, ring(c(easting, 0), c(easting, 1), c(easting + 1, 1), c(easting, 0)));
        Geometry<?> metersNext = polygon(
                PROJECTED_2D_METER,
                ring(c(Math.nextUp(easting), 0), c(easting, 1), c(easting + 1, 1), c(Math.nextUp(easting), 0)));
        assertThat(GeometryId.of(degrees)).isEqualTo(GeometryId.of(degreesNext));
        assertThat(GeometryId.of(meters)).isEqualTo(GeometryId.of(metersNext));
    }

    // twin: an ordinate with a grid value equal to the bits of 1e12
    @Test
    void testHugeOrdinateHashed() {
        double twin = Double.doubleToLongBits(1e12) / 1e7;
        List<GeometryId> ids = Stream.of(1e12, 2e12, twin, Double.NaN, Double.POSITIVE_INFINITY)
                .map(x -> polygon(PROJECTED_2D_METER, ring(c(x, 0), c(x, 1), c(0, 1), c(x, 0))))
                .map(GeometryId::of)
                .toList();
        assertThat(ids).doesNotHaveDuplicates();
    }

    @Test
    void testOtherGeometryTypes() {
        List<GeometryId> ids = Stream.of(
                        "POLYGON((0 0,0 10,10 10,10 0,0 0))",
                        SQUARE,
                        "GEOMETRYCOLLECTION(POLYGON((0 0,0 10,10 10,10 0,0 0)))",
                        "GEOMETRYCOLLECTION(MULTIPOLYGON(((0 0,0 10,10 10,10 0,0 0))))",
                        "POLYGON Z((0 0 0,0 10 0,10 10 0,10 0 0,0 0 0))",
                        "LINESTRING(0 0,0 10,10 10,10 0,0 0)",
                        "POLYGON EMPTY",
                        "MULTIPOLYGON EMPTY",
                        "GEOMETRYCOLLECTION EMPTY")
                .map(Wkt::fromWkt)
                .map(GeometryId::of)
                .toList();
        assertThat(ids).doesNotHaveDuplicates();
    }
}
