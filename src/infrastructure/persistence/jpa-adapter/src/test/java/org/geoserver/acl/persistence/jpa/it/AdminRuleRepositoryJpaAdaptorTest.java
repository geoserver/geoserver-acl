/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.persistence.jpa.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.persistence.EntityManagerFactory;
import java.util.List;
import java.util.stream.IntStream;
import org.geoserver.acl.config.persistence.jpa.AuthorizationJPAPropertiesTestConfiguration;
import org.geoserver.acl.config.persistence.jpa.JPAIntegrationConfiguration;
import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.adminrules.AdminRuleIdentifier;
import org.geoserver.acl.domain.adminrules.AdminRuleIdentifierConflictException;
import org.geoserver.acl.domain.adminrules.AdminRuleNotFoundException;
import org.geoserver.acl.domain.adminrules.AdminRuleRepository;
import org.geoserver.acl.domain.adminrules.InsertPosition;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.persistence.jpa.domain.JpaAdminRuleRepository;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(classes = {AuthorizationJPAPropertiesTestConfiguration.class, JPAIntegrationConfiguration.class})
@ActiveProfiles("test") // see config props in src/test/resource/application-test.yaml
@DirtiesContext
class AdminRuleRepositoryJpaAdaptorTest {

    @SuppressWarnings("unused")
    private static final String WORLD = "SRID=4326;MULTIPOLYGON (((-180 -90, -180 90, 180 90, 180 -90, -180 -90)))";

    private @Autowired AdminRuleRepository repo;
    private @Autowired JpaAdminRuleRepository jpaRepo;
    private @Autowired EntityManagerFactory emf;

    private AdminRule a1;
    private AdminRule a2;
    private AdminRule a3;
    private AdminRule a4;

    @BeforeEach
    void setup() {
        jpaRepo.deleteAll();
    }

    @Test
    void create_fixedPriorityPosition() {
        AdminRule r1 = AdminRule.user().withPriority(1);

        AdminRule r1Created = repo.create(r1, InsertPosition.FIXED);
        assertThat(repo.count()).isOne();
        assertThat(r1Created).isNotNull();
        assertThat(r1Created.id()).isNotNull();
        assertThat(r1Created.withId(null)).isEqualTo(r1);
    }

    @Test
    void create_duplicateKey() {
        AdminRule r = AdminRule.user();
        testCreateDuplicateIdentifier(r);
        testCreateDuplicateIdentifier(r = r.withPriority(2).withUsername("user"));
        testCreateDuplicateIdentifier(r = r.withPriority(3).withRolename("role"));
        testCreateDuplicateIdentifier(r = r.withPriority(6).withAddressRange("10.0.0.1/24"));
        testCreateDuplicateIdentifier(r.withPriority(8).withWorkspace("ws"));
    }

    private void testCreateDuplicateIdentifier(AdminRule r1) {
        assertNotNull(repo.create(r1, InsertPosition.FIXED));

        assertThrows(AdminRuleIdentifierConflictException.class, () -> repo.create(r1, InsertPosition.FIXED));
    }

    @Test
    void update_duplicateKey() {
        AdminRule r1 = AdminRule.admin().withPriority(1).withRolename("role").withUsername("user1");
        r1 = repo.create(r1, InsertPosition.FIXED);

        AdminRule r2 = repo.create(r1.withId(null).withPriority(2).withUsername("user2"), InsertPosition.FIXED);

        AdminRule r1dup = r2.withUsername("user1");
        String message = assertThrows(AdminRuleIdentifierConflictException.class, () -> repo.save(r1dup))
                .getMessage();
        assertThat(message).contains(r1.toShortString());

        AdminRule r2dup = r1.withUsername("user2");
        message = assertThrows(AdminRuleIdentifierConflictException.class, () -> repo.save(r2dup))
                .getMessage();
        assertThat(message).contains(r2.toShortString());
    }

    @Test
    void swapUnknownRule() {
        AdminRule r1 = repo.create(AdminRule.user().withPriority(1), InsertPosition.FIXED);
        AdminRule deleted = repo.create(AdminRule.user().withPriority(2).withWorkspace("ws"), InsertPosition.FIXED);
        repo.deleteById(deleted.id());

        String reason = assertThrows(AdminRuleNotFoundException.class, () -> repo.swap(r1.id(), deleted.id()))
                .getMessage();
        assertThat(reason).isEqualTo("AdminRule " + deleted.id() + " does not exist");
    }

    @Test
    void count() {
        assertThat(repo.count()).isZero();
        AdminRule r1 = AdminRule.admin().withPriority(1);

        r1 = repo.create(r1, InsertPosition.FIXED);
        assertThat(repo.count()).isOne();

        AdminRule r2 = r1.withId(null).withPriority(2).withWorkspace("w1");
        r2 = repo.create(r2, InsertPosition.FIXED);
        assertThat(repo.count()).isEqualTo(2);

        assertThat(repo.findAll().count()).isEqualTo(2);

        repo.findById(r1.id());
        repo.findById(r2.id());

        List<AdminRule> collect = repo.findAll().toList();
        assertEquals(2, collect.size());
    }

    @Test
    void streamAll() {
        List<AdminRule> all =
                IntStream.rangeClosed(1, 100).mapToObj(this::addFull).toList();
        List<AdminRule> result = repo.findAll(RuleQuery.of()).toList();
        assertThat(result).isEqualTo(all);
    }

    @Test
    void deleteById() {
        AdminRule r1 = repo.create(AdminRule.user().withWorkspace("w1"), InsertPosition.FIXED);
        AdminRule r2 = repo.create(AdminRule.admin().withWorkspace("w2"), InsertPosition.FIXED);

        assertThat(repo.count()).isEqualTo(2);

        assertThat(repo.deleteById(r2.id())).isTrue();
        assertThat(repo.count()).isOne();
        assertThat(repo.deleteById(r2.id())).isFalse();
        assertThat(repo.count()).isOne();

        assertThat(repo.deleteById(r1.id())).isTrue();
        assertThat(repo.count()).isZero();
        assertThat(repo.deleteById(r1.id())).isFalse();
        assertThat(repo.count()).isZero();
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
        AdminRule third = repo.create(AdminRule.user().withPriority(30).withWorkspace("topp3"), InsertPosition.FIXED);
        repo.create(AdminRule.user().withPriority(25).withWorkspace("sf"), InsertPosition.FIXED);
        AdminRule second = repo.create(AdminRule.user().withPriority(20).withWorkspace("topp2"), InsertPosition.FIXED);
        AdminRule first = repo.create(AdminRule.user().withPriority(10).withWorkspace("topp1"), InsertPosition.FIXED);
        assertListing(search("topp"), first, second, third);
        assertListing(search("topp").withOffset(1).withLimit(1), second);
    }

    @Test
    void countsMatches() {
        insertListingRules();
        assertThat(repo.count(List.of())).isEqualTo(4);
        assertThat(repo.count(List.of("sf", "topp"))).isEqualTo(2);
    }

    @Test
    void listingLoadsOnlyThePage() {
        for (int i = 1; i <= 4; i++) {
            repo.create(AdminRule.user().withPriority(i).withWorkspace("ws" + i), InsertPosition.FIXED);
        }
        Statistics statistics = hibernateStatistics();

        Listing page = Listing.all().withOffset(1).withLimit(2);
        List<AdminRule> rules = repo.findAll(page).toList();

        assertThat(rules).extracting(AdminRule::priority).containsExactly(2L, 3L);
        assertThat(statistics.getEntityLoadCount()).isEqualTo(2);
    }

    private void insertListingRules() {
        a1 = repo.create(
                AdminRule.admin().withPriority(1).withWorkspace("topp").withRolename("editors"), InsertPosition.FIXED);
        a2 = repo.create(
                AdminRule.user().withPriority(2).withWorkspace("sf").withUsername("alice"), InsertPosition.FIXED);
        a3 = repo.create(AdminRule.user().withPriority(3).withRolename("viewers"), InsertPosition.FIXED);
        a4 = repo.create(
                AdminRule.admin().withPriority(4).withWorkspace("cog").withAddressRange("10.0.0.0/8"),
                InsertPosition.FIXED);
    }

    private Listing search(String... tokens) {
        return Listing.all().withTokens(List.of(tokens));
    }

    private void assertListing(Listing listing, AdminRule... expected) {
        List<AdminRule> actual = repo.findAll(listing).toList();
        assertThat(actual).containsExactly(expected);
    }

    private Statistics hibernateStatistics() {
        Statistics statistics = emf.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        return statistics;
    }

    private AdminRule addFull(int priority) {
        return repo.create(createFull(priority), InsertPosition.FIXED);
    }

    private AdminRule createFull(int priority) {
        return AdminRule.user().toBuilder()
                .priority(priority)
                .name("p" + priority)
                .description("desc " + priority)
                .extId("extId-" + priority)
                .identifier(AdminRuleIdentifier.builder()
                        .addressRange("10.1.1.1/32")
                        .workspace("ws-" + priority)
                        .rolename("ROLE_1")
                        .username("user-" + priority)
                        .build())
                .build();
    }
}
