/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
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
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.geoserver.acl.domain.rules.RuleAdminServiceIT;
import org.geoserver.acl.domain.rules.RuleFilter;
import org.geoserver.acl.it.webapi.support.ClientContextSupport;
import org.geoserver.acl.it.webapi.support.IntegrationTestsApplication;
import org.geoserver.acl.persistence.jpa.domain.JpaRuleRepository;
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

@DirtiesContext
@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "geoserver.acl.jpa.show-sql=false",
            "geoserver.acl.jpa.properties.hibernate.hbm2ddl.auto=create",
            "geoserver.acl.datasource.url=jdbc:h2:mem:geoserver-acl"
        },
        classes = {IntegrationTestsApplication.class})
class RuleAdminServiceApiIT extends RuleAdminServiceIT {

    private @Autowired ApplicationContext serverContext;
    private @LocalServerPort int serverPort;
    private @MockitoSpyBean RuleAdminService serverRules;

    private ClientContextSupport clientContext;

    @Override
    @BeforeEach
    protected void setUp() {
        clientContext = new ClientContextSupport().serverPort(serverPort).setUp();
        JpaRuleRepository jparepo = serverContext.getBean(JpaRuleRepository.class);
        jparepo.deleteAll();
        super.setUp();
    }

    @Override
    protected RuleAdminService getRuleAdminService() {
        return clientContext.getRuleAdminServiceClient();
    }

    @AfterEach
    void tearDown() {
        clientContext.close();
    }

    // the API spec accepts only an IPv4 address or range in an address filter
    @Test
    void queryMalformedAddress() {
        RuleQuery<RuleFilter> query = RuleQuery.of(RuleFilter.any().setSourceAddress("BADIP"));
        assertThrows(IllegalArgumentException.class, () -> ruleAdminService.getAll(query));
    }

    @Test
    void countMalformedAddress() {
        RuleFilter filter = RuleFilter.any().setSourceAddress("BADIP");
        assertThrows(IllegalArgumentException.class, () -> ruleAdminService.count(filter));
    }

    // without the listing answer of the server, the client would read the plain list and list it in memory
    @Test
    void listingAnsweredByServer() {
        ruleAdminService.insert(Rule.allow().withPriority(1).withLayer("roads1"));
        Rule second = ruleAdminService.insert(Rule.allow().withPriority(2).withLayer("roads2"));
        ruleAdminService.insert(Rule.allow().withPriority(3).withLayer("states"));
        Listing page = Listing.all().withTokens(List.of("roads")).withOffset(1).withLimit(1);
        clearInvocations(serverRules);

        List<Rule> rules = ruleAdminService.getAll(page).toList();
        int matches = ruleAdminService.count(List.of("roads"));

        assertThat(rules).containsExactly(second);
        assertThat(matches).isEqualTo(2);
        verify(serverRules).getAll(page);
        verify(serverRules, never()).getAll(any(RuleQuery.class));
    }
}
