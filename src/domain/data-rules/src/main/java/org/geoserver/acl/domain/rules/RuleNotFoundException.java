/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.rules;

import java.io.Serial;

/**
 * Thrown when no {@link Rule rule} has the id given to an operation.
 *
 * <p>It extends {@link IllegalArgumentException}, the exception thrown by the rule services for invalid arguments:
 * callers catching that exception keep working.
 */
public class RuleNotFoundException extends IllegalArgumentException {

    @Serial
    private static final long serialVersionUID = 1L;

    public RuleNotFoundException(String msg) {
        super(msg);
    }

    public RuleNotFoundException(String msg, Throwable cause) {
        super(msg, cause);
    }
}
