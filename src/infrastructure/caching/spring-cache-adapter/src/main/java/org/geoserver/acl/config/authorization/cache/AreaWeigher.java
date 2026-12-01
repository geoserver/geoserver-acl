/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import com.github.benmanes.caffeine.cache.Weigher;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.cache.GeometryId;

/**
 * Weighs a shared area by an estimate of its bytes on the heap: a fixed cost per entry, and a cost per point.
 *
 * <p>Measured on the heap of Java 25, with compressed references: an area of 100 points took 1,902 bytes, one of
 * 1,000 points 16,441 bytes, and a point 16.3 bytes. Each polygon of a multipolygon adds about 150 bytes. The cost
 * per point covers them for polygons of 200 points and more.
 */
final class AreaWeigher implements Weigher<GeometryId, Geometry<?>> {

    /** The cache entry, the id, and the geometry without its points. */
    static final int BASE_BYTES = 256;

    static final int BYTES_PER_POINT = 17;

    @Override
    public int weigh(GeometryId id, Geometry<?> area) {
        long bytes = BASE_BYTES + (long) BYTES_PER_POINT * area.getNumPositions();
        return GrantWeigher.toWeight(bytes);
    }
}
