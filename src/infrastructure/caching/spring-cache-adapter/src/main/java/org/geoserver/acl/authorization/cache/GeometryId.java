/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import org.geolatte.geom.Geometry;

/**
 * The content id of an area: the first 128 bits of the SHA-256 hash of its SRID, its structure and its ordinates,
 * rounded to 7 decimals. Equal areas get equal ids, whichever object holds them, and the cache keeps one copy for
 * each id. Ids never leave the JVM.
 *
 * <p>The grid makes an id mean "equal within 1e-7 units": about 1 cm in degrees. Two values on either side of a
 * rounding boundary still get different ids. That costs one more copy, never a wrong area.
 *
 * @param high the first 64 bits of the hash
 * @param low the next 64 bits of the hash
 */
public record GeometryId(long high, long low) {

    /** Hashes the geometry without encoding it or copying its coordinates. */
    public static GeometryId of(Geometry<?> geometry) {
        return new GeometryHasher().hash(geometry);
    }
}
