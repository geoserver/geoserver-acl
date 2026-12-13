/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.adminrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.geoserver.acl.domain.listing.Listing;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AdminRuleAdminServiceImplTest {

    private final AdminRuleAdminService service = new AdminRuleAdminServiceImpl(new MemoryAdminRuleRepository());
    private final List<AdminRuleEvent> events = new ArrayList<>();

    private AdminRule a1;
    private AdminRule a2;
    private AdminRule a3;
    private AdminRule a4;

    @Test
    void deleteAllPublishesIds() {
        AdminRule r1 = service.insert(AdminRule.user().withWorkspace("ws1"));
        AdminRule r2 = service.insert(AdminRule.admin().withWorkspace("ws2"));
        service.setEventPublisher(events::add);

        assertThat(service.deleteAll()).isEqualTo(2);
        assertThat(events).containsExactly(AdminRuleEvent.deleted(r1.id(), r2.id()));
    }

    // an admin rule event names at least one rule
    @Test
    void deleteAllWithoutRules() {
        service.setEventPublisher(events::add);

        assertThat(service.deleteAll()).isZero();
        assertThat(events).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void shiftOffsetBelowOne(long offset) {
        AdminRule rule = service.insert(AdminRule.user().withWorkspace("ws1").withPriority(2));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.shift(1, offset));
        assertThat(e).hasMessageContaining("Positive offset required");
        assertThat(service.get(rule.id()))
                .hasValueSatisfying(r -> assertThat(r.priority()).isEqualTo(2));
    }

    @Test
    void updateUnknownRule() {
        AdminRule deleted = service.insert(AdminRule.user().withWorkspace("ws1"));
        service.delete(deleted.id());

        AdminRuleNotFoundException e = assertThrows(AdminRuleNotFoundException.class, () -> service.update(deleted));
        assertThat(e).hasMessage("AdminRule " + deleted.id() + " does not exist");
    }

    @Test
    void swapUnknownRule() {
        AdminRule r1 = service.insert(AdminRule.user().withWorkspace("ws1"));
        AdminRule deleted = service.insert(AdminRule.user().withWorkspace("ws2"));
        service.delete(deleted.id());

        assertThrows(AdminRuleNotFoundException.class, () -> service.swap(r1.id(), deleted.id()));
    }

    @Test
    void listsByToken() {
        insertListingRules();
        assertListing(search("EDIT"), a1);
    }

    @Test
    void tokenMatchesAccess() {
        insertListingRules();
        assertListing(search("admin"), a1, a4);
        assertListing(search("user"), a2, a3);
    }

    @Test
    void addressesAreNotSearched() {
        insertListingRules();
        assertListing(search("10"));
    }

    @Test
    void pagesByPosition() {
        insertListingRules();
        assertListing(Listing.all().withOffset(1).withLimit(2), a2, a3);
    }

    // the rules go in by descending priority: a listing in insertion order would fail
    @Test
    void matchesFollowPriority() {
        AdminRule third = service.insert(AdminRule.user().withPriority(30).withWorkspace("topp3"));
        service.insert(AdminRule.user().withPriority(25).withWorkspace("sf"));
        AdminRule second = service.insert(AdminRule.user().withPriority(20).withWorkspace("topp2"));
        AdminRule first = service.insert(AdminRule.user().withPriority(10).withWorkspace("topp1"));
        assertListing(search("topp"), first, second, third);
        assertListing(search("topp").withOffset(1).withLimit(1), second);
    }

    @Test
    void countsMatches() {
        insertListingRules();
        assertThat(service.count(List.of())).isEqualTo(4);
        assertThat(service.count(List.of("sf", "topp"))).isEqualTo(2);
    }

    @Test
    void tokenCannotHoldSpace() {
        List<String> phrase = List.of("new york");
        assertThatIllegalArgumentException().isThrownBy(() -> service.count(phrase));
    }

    private void insertListingRules() {
        a1 = service.insert(
                AdminRule.admin().withPriority(1).withWorkspace("topp").withRolename("editors"));
        a2 = service.insert(AdminRule.user().withPriority(2).withWorkspace("sf").withUsername("alice"));
        a3 = service.insert(AdminRule.user().withPriority(3).withRolename("viewers"));
        a4 = service.insert(
                AdminRule.admin().withPriority(4).withWorkspace("cog").withAddressRange("10.0.0.0/8"));
    }

    private Listing search(String... tokens) {
        return Listing.all().withTokens(List.of(tokens));
    }

    private void assertListing(Listing listing, AdminRule... expected) {
        List<AdminRule> actual = service.getAll(listing).toList();
        assertThat(actual).containsExactly(expected);
    }
}
