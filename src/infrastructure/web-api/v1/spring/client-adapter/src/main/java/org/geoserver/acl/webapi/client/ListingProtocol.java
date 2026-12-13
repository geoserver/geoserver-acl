/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.http.ResponseEntity;

/**
 * Writes the listing parameters of the rule list operations and reads the number of matches from their answers.
 *
 * <p>A service older than 3.1.0 ignores the listing parameters and answers without the {@code X-ACL-MATCHES}
 * header. The adaptors then list the rules in memory, and this class logs a warning the first time.
 */
@Slf4j
final class ListingProtocol {

    static final String MATCHES_HEADER = "X-ACL-MATCHES";

    private final AtomicBoolean olderServiceReported = new AtomicBoolean();

    /** The {@code q} parameter: the tokens separated by one space, or {@code null} without tokens. */
    static @Nullable String query(List<String> tokens) {
        if (tokens.isEmpty()) {
            return null;
        }
        return String.join(" ", tokens);
    }

    /**
     * Whether the service answered a listing request with the number of matches. A service older than 3.1.0 does
     * not.
     */
    static boolean isListingAnswer(ResponseEntity<?> response) {
        return matchesHeader(response) != null;
    }

    /** Logs a warning that the service is older than 3.1.0, the first time only. */
    void warnOnceOfOlderService() {
        boolean firstTime = olderServiceReported.compareAndSet(false, true);
        if (firstTime) {
            log.warn("The ACL service is older than 3.1.0 and cannot list rules by page. Rules are listed in memory.");
        }
    }

    /** The number of rules matching the tokens of a listing request, from the answer of the service. */
    static int matches(ResponseEntity<?> response) {
        return Integer.parseInt(matchesHeader(response));
    }

    private static @Nullable String matchesHeader(ResponseEntity<?> response) {
        return response.getHeaders().getFirst(MATCHES_HEADER);
    }
}
