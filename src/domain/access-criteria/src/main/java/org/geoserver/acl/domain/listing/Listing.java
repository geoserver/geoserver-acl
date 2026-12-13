/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */

package org.geoserver.acl.domain.listing;

import java.util.List;
import java.util.stream.Stream;
import lombok.With;
import org.jspecify.annotations.Nullable;

/**
 * The request of a rule table for one page of rules.
 *
 * <p>The page holds the rules matching one of the tokens, in ascending priority order, starting at a
 * position and limited to a page size.
 *
 * @param tokens the search tokens, see {@link Tokens#anyContained}; no token keeps all the rules. A token is a
 *     non-blank text without whitespace, as given by {@link Tokens#split} for a search text.
 * @param offset the number of rules to skip before the page starts
 * @param limit the maximum number of rules in the page, or {@code null} for no maximum
 */
@With
public record Listing(List<String> tokens, long offset, @Nullable Integer limit) {

    // Invalid components, null ones included, throw IllegalArgumentException instead of the
    // NullPointerException of List.copyOf or of Lombok's @NonNull
    public Listing {
        tokens = Tokens.requireValid(tokens);
        requireNotNegative("offset", offset);
        if (limit != null) {
            requireNotNegative("limit", limit);
        }
    }

    /** A listing of all the rules: no token, no offset and no limit. */
    public static Listing all() {
        return new Listing(List.of(), 0, null);
    }

    /**
     * Cuts the page of this listing out of its matches.
     *
     * @param matches the rules matching the tokens of this listing, in ascending priority order
     * @return the matches after the first {@code offset} ones, at most {@code limit} of them
     */
    public <T> Stream<T> page(Stream<T> matches) {
        Stream<T> skipped = matches.skip(offset);
        if (limit == null) {
            return skipped;
        }
        return skipped.limit(limit);
    }

    private static void requireNotNegative(String component, long value) {
        if (value < 0) {
            throw new IllegalArgumentException(component + " must not be negative: " + value);
        }
    }
}
