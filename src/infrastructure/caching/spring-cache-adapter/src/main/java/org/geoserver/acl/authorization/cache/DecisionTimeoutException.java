/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import java.time.Duration;

/**
 * A caller stopped waiting for its decision: the wait timeout ran out, or the thread of the caller was interrupted.
 * The request fails, as it fails when the ACL service cannot be reached. The load goes on, and its decision enters
 * the cache.
 *
 * <p>The message names no request, because GeoServer can return it to the client.
 */
public final class DecisionTimeoutException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private DecisionTimeoutException(String message) {
        super(message);
    }

    static DecisionTimeoutException timedOut(Duration waitTimeout) {
        return new DecisionTimeoutException("No ACL decision within " + waitTimeout);
    }

    static DecisionTimeoutException interrupted() {
        return new DecisionTimeoutException("Interrupted while waiting for an ACL decision");
    }
}
