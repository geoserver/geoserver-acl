/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import org.geolatte.geom.AbstractGeometryCollection;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.LLAPositionVisitor;
import org.geolatte.geom.Polygon;
import org.geolatte.geom.PositionSequence;

/**
 * Computes a {@link GeometryId}. The structure goes into the hash before the ordinates: the type of each part, the
 * number of parts, rings and positions. Two geometries with the same coordinates split another way get different
 * ids. Each call to {@link #hash(Geometry)} uses a new instance, because {@link MessageDigest} is not thread-safe.
 */
final class GeometryHasher implements LLAPositionVisitor {

    private static final double GRID_SCALE = 1e7;

    /** At this magnitude and above, an ordinate on the grid would overflow a {@code long}. */
    private static final double MAX_GRID_ORDINATE = 9.2e11;

    /** Written in place of an ordinate off the grid. No ordinate on the grid reaches this value. */
    private static final long OFF_GRID = Long.MAX_VALUE;

    private static final int BUFFER_BYTES = 4096;

    // never shared: an instance hashes a single geometry
    @SuppressWarnings("java:S9428")
    private final MessageDigest digest = newSha256();

    private final ByteBuffer buffer = ByteBuffer.allocate(BUFFER_BYTES);

    private final List<Long> offGridOrdinates = new ArrayList<>();

    private GeometryHasher() {}

    static GeometryId hash(Geometry<?> geometry) {
        return new GeometryHasher().hashOnce(geometry);
    }

    private GeometryId hashOnce(Geometry<?> geometry) {
        putInt(geometry.getSRID());
        putInt(geometry.getCoordinateDimension());
        walk(geometry);
        putOffGridOrdinates();
        flush();
        ByteBuffer hash = ByteBuffer.wrap(digest.digest());
        return new GeometryId(hash.getLong(), hash.getLong());
    }

    private void walk(Geometry<?> geometry) {
        putInt(geometry.getGeometryType().ordinal());
        if (geometry instanceof AbstractGeometryCollection<?, ?> collection) {
            walkParts(collection);
        } else if (geometry instanceof Polygon<?> polygon) {
            walkRings(polygon);
        } else {
            walkPositions(geometry.getPositions());
        }
    }

    private void walkParts(AbstractGeometryCollection<?, ?> collection) {
        int parts = collection.getNumGeometries();
        putInt(parts);
        for (int i = 0; i < parts; i++) {
            walk(collection.getGeometryN(i));
        }
    }

    private void walkRings(Polygon<?> polygon) {
        if (polygon.isEmpty()) {
            putInt(0);
            return;
        }
        int holes = polygon.getNumInteriorRing();
        putInt(1 + holes);
        walkPositions(polygon.getExteriorRing().getPositions());
        for (int i = 0; i < holes; i++) {
            walkPositions(polygon.getInteriorRingN(i).getPositions());
        }
    }

    private void walkPositions(PositionSequence<?> positions) {
        putInt(positions.size());
        positions.accept(this);
    }

    /** Called by {@link PositionSequence#accept(LLAPositionVisitor)} with the ordinates of each position. */
    @Override
    public void visit(double[] ordinates) {
        for (double ordinate : ordinates) {
            putOrdinate(ordinate);
        }
    }

    /**
     * Writes the ordinate rounded to the grid. An ordinate too large for the grid, infinite or NaN keeps its exact
     * bits, hashed after the others. Written in place, its bits could equal the grid value of another ordinate.
     */
    private void putOrdinate(double ordinate) {
        if (Math.abs(ordinate) < MAX_GRID_ORDINATE) {
            putLong(Math.round(ordinate * GRID_SCALE));
        } else {
            putLong(OFF_GRID);
            offGridOrdinates.add(Double.doubleToLongBits(ordinate));
        }
    }

    private void putOffGridOrdinates() {
        putInt(offGridOrdinates.size());
        for (long bits : offGridOrdinates) {
            putLong(bits);
        }
    }

    private void putInt(int value) {
        makeRoom(Integer.BYTES);
        buffer.putInt(value);
    }

    private void putLong(long value) {
        makeRoom(Long.BYTES);
        buffer.putLong(value);
    }

    private void makeRoom(int bytes) {
        if (buffer.remaining() < bytes) {
            flush();
        }
    }

    private void flush() {
        digest.update(buffer.array(), 0, buffer.position());
        buffer.clear();
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("Java platforms must provide SHA-256", e);
        }
    }
}
