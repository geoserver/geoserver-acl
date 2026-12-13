/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.it.webapi.idomain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.util.List;
import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.adminrules.AdminRuleFilter;
import org.geoserver.acl.domain.adminrules.AdminRuleNotFoundException;
import org.geoserver.acl.domain.adminrules.AdminRuleRepository;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.it.webapi.support.ClientContextSupport;
import org.geoserver.acl.it.webapi.support.IntegrationTestsApplication;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * Checks the workspace admin rule service of the Java client against a running service. Requests rejected by the API
 * reach the caller as an {@link IllegalArgumentException}, like with the data rule service. Listings search and page
 * through the API.
 */
@DirtiesContext
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "geoserver.acl.jpa.show-sql=false",
            "geoserver.acl.jpa.properties.hibernate.hbm2ddl.auto=create",
            "geoserver.acl.datasource.url=jdbc:h2:mem:geoserver-acl"
        },
        classes = {IntegrationTestsApplication.class})
class AdminRuleAdminServiceApiIT {

    private @Autowired ApplicationContext serverContext;
    private @LocalServerPort int serverPort;
    private @MockitoSpyBean AdminRuleAdminService serverAdminRules;

    private ClientContextSupport clientContext;
    private AdminRuleAdminService service;

    private AdminRule a1;
    private AdminRule a2;
    private AdminRule a3;
    private AdminRule a4;

    @BeforeEach
    void setUp() {
        clientContext = new ClientContextSupport().serverPort(serverPort).setUp();
        serverContext.getBean(AdminRuleRepository.class).deleteAll();
        service = clientContext.getAdminRuleAdminServiceClient();
    }

    @AfterEach
    void tearDown() {
        clientContext.close();
    }

    @Test
    void createNegativePriority() {
        AdminRule rule = AdminRule.user().withPriority(-1).withWorkspace("ws");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.insert(rule));
        assertThat(e).hasMessage("Negative priority is not allowed: -1");
    }

    @Test
    void updateUnknownRule() {
        AdminRule rule = AdminRule.user().withId("1").withWorkspace("ws");
        AdminRuleNotFoundException e = assertThrows(AdminRuleNotFoundException.class, () -> service.update(rule));
        assertThat(e).hasMessage("AdminRule 1 does not exist");
    }

    @Test
    void updateMalformedId() {
        AdminRule rule = AdminRule.user().withId("zz").withWorkspace("ws");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.update(rule));
        assertThat(e).hasMessage("Invalid id: zz");
    }

    @Test
    void swapUnknownRule() {
        AdminRule rule = service.insert(AdminRule.user().withWorkspace("ws"));
        AdminRuleNotFoundException e =
                assertThrows(AdminRuleNotFoundException.class, () -> service.swap(rule.id(), "ffff"));
        assertThat(e).hasMessage("AdminRule ffff does not exist");
    }

    @Test
    void swapMalformedId() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.swap("zz", "zz"));
        assertThat(e).hasMessage("Invalid id: zz");
    }

    // the API spec accepts only an IPv4 address or range in an address filter
    @Test
    void queryMalformedAddress() {
        RuleQuery<AdminRuleFilter> query = RuleQuery.of(AdminRuleFilter.any().setSourceAddress("BADIP"));
        assertThrows(IllegalArgumentException.class, () -> service.getAll(query));
    }

    @Test
    void countMalformedAddress() {
        AdminRuleFilter filter = AdminRuleFilter.any().setSourceAddress("BADIP");
        assertThrows(IllegalArgumentException.class, () -> service.count(filter));
    }

    @Test
    void firstMatchMalformedAddress() {
        AdminRuleFilter filter = AdminRuleFilter.any().setSourceAddress("BADIP");
        assertThrows(IllegalArgumentException.class, () -> service.getFirstMatch(filter));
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

    @Test
    void countsMatches() {
        insertListingRules();
        assertThat(service.count(List.of())).isEqualTo(4);
        assertThat(service.count(List.of("sf", "topp"))).isEqualTo(2);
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

    // without the listing answer of the server, the client would read the plain list and list it in memory
    @Test
    void listingAnsweredByServer() {
        insertListingRules();
        Listing page = search("admin").withOffset(1).withLimit(1);
        clearInvocations(serverAdminRules);

        List<AdminRule> rules = service.getAll(page).toList();
        int matches = service.count(List.of("admin"));

        assertThat(rules).containsExactly(a4);
        assertThat(matches).isEqualTo(2);
        verify(serverAdminRules).getAll(page);
        verify(serverAdminRules, never()).getAll(any(RuleQuery.class));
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
