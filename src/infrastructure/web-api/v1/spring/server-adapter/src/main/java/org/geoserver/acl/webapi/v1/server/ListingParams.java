/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.v1.server;

import java.util.List;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.domain.listing.Tokens;
import org.jspecify.annotations.Nullable;

/**
 * Reads the listing parameters {@code q} and {@code offset} of the rule list operations.
 *
 * <p>A request with one of them is a listing request: it asks for one page of a rule table. A request
 * without them pages through the rules in priority order with a cursor.
 */
final class ListingParams {

    /** The response header with the number of rules matching {@code q}, before paging. */
    static final String MATCHES_HEADER = "X-ACL-MATCHES";

    /** The reason of the 400 answer to a listing request with a cursor. */
    static final String CURSOR_NOT_ALLOWED = "nextCursor cannot be combined with q or offset";

    private ListingParams() {}

    static boolean isListing(@Nullable String q, @Nullable Long offset) {
        return q != null || offset != null;
    }

    /**
     * The listing asked for by the parameters of a listing request.
     *
     * @throws IllegalArgumentException for a negative offset or a negative limit
     */
    static Listing parse(@Nullable String q, @Nullable Long offset, @Nullable Integer limit) {
        List<String> tokens = Tokens.split(q);
        long skipped = offset == null ? 0 : offset;
        return new Listing(tokens, skipped, limit);
    }

    /** Whether a listing asks for the number of matches alone, with a limit of zero. */
    static boolean countsOnly(Listing listing) {
        Integer limit = listing.limit();
        return limit != null && limit == 0;
    }
}
