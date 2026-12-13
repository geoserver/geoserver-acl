/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */

package org.geoserver.acl.domain.adminrules;

import java.util.Arrays;
import java.util.List;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.domain.listing.Tokens;
import org.jspecify.annotations.Nullable;

/** The search of a table of workspace admin rules, by the tokens of a {@link Listing}. */
public final class AdminRuleSearch {

    private AdminRuleSearch() {}

    /**
     * Whether one of the tokens is contained, ignoring case, in the user, role, workspace or access
     * name of the rule.
     *
     * <p>An unset criterion matches no token. The priority and the address range are not searched.
     * Without tokens, the result is {@code true}.
     */
    public static boolean matches(AdminRule rule, List<String> tokens) {
        return Tokens.anyContained(tokens, searchedText(rule));
    }

    private static List<@Nullable String> searchedText(AdminRule rule) {
        AdminRuleIdentifier identifier = rule.identifier();
        return Arrays.asList(identifier.username(), identifier.rolename(), identifier.workspace(), accessName(rule));
    }

    private static @Nullable String accessName(AdminRule rule) {
        AdminGrantType access = rule.access();
        if (access == null) {
            return null;
        }
        return access.name();
    }
}
