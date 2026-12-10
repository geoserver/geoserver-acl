/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.v1.server;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import jakarta.validation.ConstraintViolationException;
import org.geoserver.acl.domain.adminrules.AdminRuleNotFoundException;
import org.geoserver.acl.domain.rules.RuleNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Answers 404 Not Found when a rule service finds no rule with the requested id, and 400 Bad Request when it rejects a
 * value of the request, such as a malformed rule id, or when a request parameter breaks a constraint of the API spec,
 * such as a shift offset below 1.
 *
 * <p>The rule services throw {@link RuleNotFoundException} or {@link AdminRuleNotFoundException} for an unknown id, and
 * {@link IllegalArgumentException} for other rejected values. Most delegate methods catch them and answer themselves,
 * with the reason in the {@code X-Reason} header. This handler covers the others: without it, they answer 500.
 *
 * <p>The generated controllers validate their parameters against the constraints of the spec, and throw
 * {@link ConstraintViolationException} for a value out of bounds. Spring answers 500 for that exception unless a
 * handler maps it.
 */
@RestControllerAdvice(assignableTypes = {DataRulesApiController.class, WorkspaceAdminRulesApiController.class})
public class RulesApiExceptionHandler {

    @ExceptionHandler({RuleNotFoundException.class, AdminRuleNotFoundException.class})
    ResponseEntity<Void> notFound(IllegalArgumentException e) {
        return error(NOT_FOUND, e.getMessage());
    }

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
