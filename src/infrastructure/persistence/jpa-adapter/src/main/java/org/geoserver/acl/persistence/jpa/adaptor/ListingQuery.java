/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.persistence.jpa.adaptor;

import com.querydsl.core.BooleanBuilder;
import com.querydsl.core.types.Predicate;
import com.querydsl.core.types.dsl.BooleanExpression;
import com.querydsl.core.types.dsl.StringExpression;
import java.util.List;
import java.util.Locale;

/**
 * The search condition of a rule listing, run by the database.
 *
 * <p>The rule tables store {@code *} for an unset criterion. An unset value matches no token.
 *
 * @see org.geoserver.acl.domain.rules.RuleRepository#findAll(org.geoserver.acl.domain.listing.Listing)
 */
final class ListingQuery {

    private static final String UNSET = "*";

    private ListingQuery() {}

    /**
     * The rows where one of the tokens is contained, ignoring case, in one of the text columns.
     *
     * @return no condition when there is no token
     */
    static Predicate anyTokenIn(List<String> tokens, List<StringExpression> textColumns) {
        BooleanBuilder condition = new BooleanBuilder();
        for (String token : tokens) {
            for (StringExpression column : textColumns) {
                condition.or(containedIn(token, column));
            }
        }
        return condition;
    }

    // QueryDSL escapes % and _ in the token: a LIKE wildcard typed by the user is searched as typed
    private static BooleanExpression containedIn(String token, StringExpression column) {
        BooleanExpression isSet = column.ne(UNSET);
        // QueryDSL lower-cases the token with the JVM locale. The database lower-cases the column by its
        // own rules. With a Turkish default locale, the JVM turns I into a dotless i, and the match would
        // be missed.
        String lowerCaseToken = token.toLowerCase(Locale.ROOT);
        BooleanExpression contains = column.containsIgnoreCase(lowerCaseToken);
        return isSet.and(contains);
    }
}
