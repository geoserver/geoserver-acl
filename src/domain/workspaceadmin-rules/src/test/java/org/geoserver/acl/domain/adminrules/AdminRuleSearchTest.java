/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.adminrules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class AdminRuleSearchTest {

    private final AdminRule rule = AdminRule.admin()
            .withPriority(5)
            .withUsername("alice")
            .withRolename("editors")
            .withWorkspace("topp")
            .withAddressRange("10.0.0.0/8");

    @Test
    void searchesEachCriterion() {
        for (String value : List.of("alice", "editors", "topp", "ADMIN")) {
            assertThat(AdminRuleSearch.matches(rule, List.of(value))).as(value).isTrue();
        }
    }

    @Test
    void anyTokenMatches() {
        assertThat(AdminRuleSearch.matches(rule, List.of("nomatch", "edit"))).isTrue();
        assertThat(AdminRuleSearch.matches(rule, List.of("nomatch"))).isFalse();
    }

    @Test
    void ignoresCase() {
        assertThat(AdminRuleSearch.matches(rule, List.of("ALICE"))).isTrue();
        assertThat(AdminRuleSearch.matches(rule, List.of("admin"))).isTrue();
    }

    @Test
    void unsetMatchesNoToken() {
        AdminRule unset = AdminRule.user().withAccess(null);
        assertThat(AdminRuleSearch.matches(unset, List.of("*"))).isFalse();
        assertThat(AdminRuleSearch.matches(unset, List.of("user"))).isFalse();
    }

    @Test
    void noTokenMatches() {
        assertThat(AdminRuleSearch.matches(AdminRule.user(), List.of())).isTrue();
    }

    @Test
    void numbersAreNotSearched() {
        assertThat(AdminRuleSearch.matches(rule, List.of("5"))).isFalse();
        assertThat(AdminRuleSearch.matches(rule, List.of("10"))).isFalse();
    }
}
