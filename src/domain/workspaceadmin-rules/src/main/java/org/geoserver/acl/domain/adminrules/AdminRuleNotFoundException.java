/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.adminrules;

import java.io.Serial;

/**
 * Thrown when no {@link AdminRule admin rule} has the id given to an operation.
 *
 * <p>It extends {@link IllegalArgumentException}, the exception thrown by the rule services for invalid arguments:
 * callers catching that exception keep working.
 */
public class AdminRuleNotFoundException extends IllegalArgumentException {

    @Serial
    private static final long serialVersionUID = 1L;

    public AdminRuleNotFoundException(String msg) {
        super(msg);
    }

    public AdminRuleNotFoundException(String msg, Throwable cause) {
        super(msg, cause);
    }
}
