/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.impl;

import java.util.ArrayList;
import java.util.List;
import org.geolatte.geom.Geometries;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.LinearRing;
import org.geolatte.geom.MultiPolygon;
import org.geolatte.geom.Polygon;
import org.geolatte.geom.Position;
import org.geolatte.geom.PositionSequence;
import org.geolatte.geom.PositionSequenceBuilder;
import org.geolatte.geom.PositionSequenceBuilders;
import org.geolatte.geom.jts.JTS;

/**
 * Puts an area in the normal form of JTS {@code Geometry.normalize()}. Each ring starts at its lowest position,
 * shells turn clockwise and holes counter-clockwise, and holes and polygons are sorted by their positions.
 *
 * <p>JTS reads a geolatte ring one ordinate at a time, and each read allocates an array. JTS also copies each ring
 * twice. For an area of 118,000 points, JTS allocated 16 MB and took five times longer than this class. Here a ring
 * is copied once, and only if its start or its direction changes. Geometry collections go through JTS.
 *
 * <p>The direction of a ring comes from the sign of its area, as in JTS {@code Orientation.isCCWArea}.
 */
final class AreaNormalizer {

    private static final boolean CLOCKWISE = true;
    private static final boolean COUNTER_CLOCKWISE = false;

    private AreaNormalizer() {}

    static <P extends Position> Geometry<P> normalize(Geometry<P> area) {
        if (area instanceof Polygon<P> polygon) {
            return normalizePolygon(polygon);
        }
        if (area instanceof MultiPolygon<P> multiPolygon) {
            return normalizeMultiPolygon(multiPolygon);
        }
        return normalizeWithJts(area);
    }

    private static <P extends Position> Polygon<P> normalizePolygon(Polygon<P> polygon) {
        if (polygon.isEmpty()) {
            return polygon;
        }
        List<LinearRing<P>> holes = new ArrayList<>(polygon.getNumInteriorRing());
        for (int i = 0; i < polygon.getNumInteriorRing(); i++) {
            holes.add(normalizeRing(polygon.getInteriorRingN(i), COUNTER_CLOCKWISE));
        }
        holes.sort(AreaNormalizer::compareRings);
        List<LinearRing<P>> rings = new ArrayList<>(holes.size() + 1);
        rings.add(normalizeRing(polygon.getExteriorRing(), CLOCKWISE));
        rings.addAll(holes);
        return Geometries.mkPolygon(rings);
    }

    private static <P extends Position> MultiPolygon<P> normalizeMultiPolygon(MultiPolygon<P> multiPolygon) {
        if (multiPolygon.isEmpty()) {
            return multiPolygon;
        }
        List<Polygon<P>> polygons = new ArrayList<>(multiPolygon.getNumGeometries());
        for (int i = 0; i < multiPolygon.getNumGeometries(); i++) {
            polygons.add(normalizePolygon(multiPolygon.getGeometryN(i)));
        }
        polygons.sort(AreaNormalizer::comparePolygons);
        return Geometries.mkMultiPolygon(polygons);
    }

    /** Normalizes a copy: JTS changes a geometry in place, and the area may share its positions. */
    private static <P extends Position> Geometry<P> normalizeWithJts(Geometry<P> area) {
        org.locationtech.jts.geom.Geometry normalized = JTS.to(area).norm();
        return JTS.from(normalized, area.getCoordinateReferenceSystem());
    }

    /** Starts a ring at its lowest position and turns it in the given direction. A ring in that form is kept. */
    private static <P extends Position> LinearRing<P> normalizeRing(LinearRing<P> ring, boolean clockwise) {
        PositionSequence<P> positions = ring.getPositions();
        if (positions.isEmpty()) {
            return ring;
        }
        int start = lowestPosition(positions);
        boolean reverse = isCounterClockwise(positions) == clockwise;
        if (start == 0 && !reverse) {
            return ring;
        }
        PositionSequence<P> normalized = startingAt(positions, start, reverse);
        return Geometries.mkLinearRing(normalized, ring.getCoordinateReferenceSystem());
    }

    /** The lowest position by x, then by y, before the closing one. The first of equal positions wins, as in JTS. */
    private static int lowestPosition(PositionSequence<?> positions) {
        double[] coordinates = new double[positions.getCoordinateDimension()];
        positions.getCoordinates(0, coordinates);
        int lowest = 0;
        double lowestX = coordinates[0];
        double lowestY = coordinates[1];
        for (int i = 1; i < positions.size() - 1; i++) {
            positions.getCoordinates(i, coordinates);
            if (compare(coordinates[0], coordinates[1], lowestX, lowestY) < 0) {
                lowest = i;
                lowestX = coordinates[0];
                lowestY = coordinates[1];
            }
        }
        return lowest;
    }

    /**
     * Sums twice the signed area of the ring. The x values are taken relative to the first position, to keep the
     * precision of the sum. A flat ring counts as clockwise, as in JTS.
     */
    private static boolean isCounterClockwise(PositionSequence<?> positions) {
        double[] coordinates = new double[positions.getCoordinateDimension()];
        positions.getCoordinates(0, coordinates);
        double originX = coordinates[0];
        double previousX = 0;
        double previousY = coordinates[1];
        double twiceArea = 0;
        for (int i = 1; i < positions.size(); i++) {
            positions.getCoordinates(i, coordinates);
            double x = coordinates[0] - originX;
            double y = coordinates[1];
            twiceArea += previousX * y - x * previousY;
            previousX = x;
            previousY = y;
        }
        return twiceArea > 0;
    }

    /**
     * Copies the positions of a closed ring from a new start, in the same direction or in the reverse one. The copy
     * closes on its new start.
     */
    private static <P extends Position> PositionSequence<P> startingAt(
            PositionSequence<P> positions, int start, boolean reverse) {
        int distinct = positions.size() - 1;
        PositionSequenceBuilder<P> builder =
                PositionSequenceBuilders.fixedSized(positions.size(), positions.getPositionClass());
        double[] coordinates = new double[positions.getCoordinateDimension()];
        for (int step = 0; step <= distinct; step++) {
            int offset = reverse ? distinct - step : step;
            positions.getCoordinates((start + offset) % distinct, coordinates);
            builder.add(coordinates);
        }
        return builder.toPositionSequence();
    }

    /** By shell, then by holes in their order, then by the number of holes, as in JTS. */
    private static int comparePolygons(Polygon<?> polygon, Polygon<?> other) {
        int byShell = compareRings(polygon.getExteriorRing(), other.getExteriorRing());
        if (byShell != 0) {
            return byShell;
        }
        int commonHoles = Math.min(polygon.getNumInteriorRing(), other.getNumInteriorRing());
        for (int i = 0; i < commonHoles; i++) {
            int byHole = compareRings(polygon.getInteriorRingN(i), other.getInteriorRingN(i));
            if (byHole != 0) {
                return byHole;
            }
        }
        return Integer.compare(polygon.getNumInteriorRing(), other.getNumInteriorRing());
    }

    /** By positions in their order, then by the number of positions, as in JTS. */
    private static int compareRings(LinearRing<?> ring, LinearRing<?> other) {
        PositionSequence<?> positions = ring.getPositions();
        PositionSequence<?> otherPositions = other.getPositions();
        double[] coordinates = new double[positions.getCoordinateDimension()];
        double[] otherCoordinates = new double[otherPositions.getCoordinateDimension()];
        int commonPositions = Math.min(positions.size(), otherPositions.size());
        for (int i = 0; i < commonPositions; i++) {
            positions.getCoordinates(i, coordinates);
            otherPositions.getCoordinates(i, otherCoordinates);
            int byPosition = compare(coordinates[0], coordinates[1], otherCoordinates[0], otherCoordinates[1]);
            if (byPosition != 0) {
                return byPosition;
            }
        }
        return Integer.compare(positions.size(), otherPositions.size());
    }

    /** By x, then by y, as JTS {@code Coordinate.compareTo}. */
    private static int compare(double x, double y, double otherX, double otherY) {
        if (x < otherX) {
            return -1;
        }
        if (x > otherX) {
            return 1;
        }
        if (y < otherY) {
            return -1;
        }
        if (y > otherY) {
            return 1;
        }
        return 0;
    }
}
