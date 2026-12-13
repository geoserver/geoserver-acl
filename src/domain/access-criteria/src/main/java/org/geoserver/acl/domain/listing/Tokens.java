/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */

package org.geoserver.acl.domain.listing;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** The search tokens of a {@link Listing}, and the test of a rule against them. */
public final class Tokens {

    // Splitting and checking share this definition of whitespace. A Unicode space left inside a
    // split token would make a valid search text fail the check.
    private static final Pattern WHITESPACE = Pattern.compile("\\s+", Pattern.UNICODE_CHARACTER_CLASS);

    private Tokens() {}

    /**
     * Splits a search text on whitespace, Unicode spaces included. A token is a non-blank text without
     * whitespace.
     *
     * @return the tokens of {@code text}, empty when the text is {@code null} or blank
     */
    public static List<String> split(@Nullable String text) {
        if (text == null) {
            return List.of();
        }
        Stream<String> parts = Arrays.stream(WHITESPACE.split(text));
        return parts.filter(part -> !part.isEmpty()).toList();
    }

    /**
     * Checks the tokens of a listing and copies them.
     *
     * <p>A token is a non-blank text without whitespace, as given by {@link #split} for a search text.
     *
     * @return an immutable copy of {@code tokens}
     * @throws IllegalArgumentException if {@code tokens} is {@code null}, or if a token is {@code null},
     *     blank or holds whitespace
     */
    public static List<String> requireValid(@Nullable List<String> tokens) {
        if (tokens == null) {
            throw new IllegalArgumentException("tokens must not be null");
        }
        for (String token : tokens) {
            requireValidToken(token);
        }
        return List.copyOf(tokens);
    }

    private static void requireValidToken(@Nullable String token) {
        if (token == null || token.isEmpty() || WHITESPACE.matcher(token).find()) {
            throw new IllegalArgumentException(
                    "Invalid search token: '" + token + "'. A token must be a non-blank text without whitespace");
        }
    }

    /**
     * Whether one of the tokens is contained in one of the values, ignoring case.
     *
     * <p>A {@code null} value is an unset criterion and matches no token. Without tokens, the
     * result is {@code true}: a search without tokens keeps all the rules.
     */
    public static boolean anyContained(List<String> tokens, Collection<@Nullable String> values) {
        if (tokens.isEmpty()) {
            return true;
        }
        for (String token : tokens) {
            if (containedInAny(token, values)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containedInAny(String token, Collection<@Nullable String> values) {
        String lowerCaseToken = lowerCase(token);
        for (String value : values) {
            if (value != null && lowerCase(value).contains(lowerCaseToken)) {
                return true;
            }
        }
        return false;
    }

    private static String lowerCase(String text) {
        return text.toLowerCase(Locale.ROOT);
    }
}
