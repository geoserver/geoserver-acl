/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

/**
 * Thrown when a reloaded decision has no area with the id held by its cached decision: the rules changed since the
 * decision was cached. It has no stack trace, as the cache recovers from it.
 */
final class AreaChangedException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    AreaChangedException(GeometryId id) {
        super("the reloaded decision has no area with id " + id, null, false, false);
    }
}
