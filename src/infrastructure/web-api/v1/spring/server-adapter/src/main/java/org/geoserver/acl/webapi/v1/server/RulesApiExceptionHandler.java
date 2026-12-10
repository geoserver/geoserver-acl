/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.v1.server;

import static org.springframework.http.HttpStatus.BAD_REQUEST;

import jakarta.validation.ConstraintViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers 400 Bad Request when a rule service rejects a value of the request, such as a malformed rule id, or when a
 * request parameter breaks a constraint of the API spec, such as a shift offset below 1.
 *
 * <p>The rule services throw {@link IllegalArgumentException} for such values. Most delegate methods catch it and
 * answer 400 themselves, with the reason in the {@code X-Reason} header. This handler covers the others: without it,
 * they answer 500.
 *
 * <p>The generated controllers validate their parameters against the constraints of the spec, and throw
 * {@link ConstraintViolationException} for a value out of bounds. Spring answers 500 for that exception unless a
 * handler maps it.
 */
@RestControllerAdvice(assignableTypes = {DataRulesApiController.class, WorkspaceAdminRulesApiController.class})
public class RulesApiExceptionHandler {

    @ExceptionHandler(IllegalArgumentException.class)
    ResponseEntity<Void> badRequest(IllegalArgumentException e) {
        return error(BAD_REQUEST, e.getMessage());
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ResponseEntity<Void> invalidParameter(ConstraintViolationException e) {
        return error(BAD_REQUEST, e.getMessage());
    }

    private static ResponseEntity<Void> error(HttpStatus status, String reason) {
        return ResponseEntity.status(status).header("X-Reason", reason).build();
    }
}
