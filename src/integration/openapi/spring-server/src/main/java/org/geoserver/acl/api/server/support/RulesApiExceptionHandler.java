/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.api.server.support;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

import org.geoserver.acl.api.server.DataRulesApiController;
import org.geoserver.acl.api.server.WorkspaceAdminRulesApiController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers 400 Bad Request when a rule service rejects a value of the request, such as a malformed rule id.
 *
 * <p>The rule services throw {@link IllegalArgumentException} for such values. Most delegate methods catch it and
 * answer 400 themselves, with the reason in the {@code X-Reason} header. This handler covers the others: without it,
 * they answer 500.
 */
@RestControllerAdvice(assignableTypes = {DataRulesApiController.class, WorkspaceAdminRulesApiController.class})
public class RulesApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Void> badRequest(IllegalArgumentException e) {
        return ResponseEntity.status(BAD_REQUEST)
                .header("X-Reason", e.getMessage())
                .build();
    }
}
