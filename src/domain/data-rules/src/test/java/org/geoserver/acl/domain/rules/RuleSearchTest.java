/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class RuleSearchTest {

    private final Rule rule = Rule.allow()
            .withPriority(5)
            .withUsername("alice")
            .withRolename("editors")
            .withService("WFS")
            .withRequest("GetFeature")
            .withSubfield("sub")
            .withWorkspace("topp")
            .withLayer("roads")
            .withAddressRange("192.168.1.0/24");

    @Test
    void searchesEachCriterion() {
        List<String> values = List.of("alice", "editors", "WFS", "GetFeature", "sub", "topp", "roads", "ALLOW");
        for (String value : values) {
            assertThat(RuleSearch.matches(rule, List.of(value))).as(value).isTrue();
        }
    }

    @Test
    void anyTokenMatches() {
        assertThat(RuleSearch.matches(rule, List.of("nomatch", "road"))).isTrue();
        assertThat(RuleSearch.matches(rule, List.of("nomatch"))).isFalse();
    }

    @Test
    void ignoresCase() {
        assertThat(RuleSearch.matches(rule, List.of("getfeature"))).isTrue();
        assertThat(RuleSearch.matches(rule, List.of("ALICE"))).isTrue();
    }

    @Test
    void unsetMatchesNoToken() {
        assertThat(RuleSearch.matches(Rule.deny(), List.of("*"))).isFalse();
    }

    @Test
    void noTokenMatches() {
        assertThat(RuleSearch.matches(Rule.deny(), List.of())).isTrue();
    }

    @Test
    void numbersAreNotSearched() {
        assertThat(RuleSearch.matches(rule, List.of("5"))).isFalse();
        assertThat(RuleSearch.matches(rule, List.of("192"))).isFalse();
    }
}
