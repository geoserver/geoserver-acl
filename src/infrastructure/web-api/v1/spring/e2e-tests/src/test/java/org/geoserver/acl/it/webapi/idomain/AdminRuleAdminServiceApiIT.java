/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.it.webapi.idomain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.adminrules.AdminRuleFilter;
import org.geoserver.acl.domain.adminrules.AdminRuleNotFoundException;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.it.webapi.support.ClientContextSupport;
import org.geoserver.acl.it.webapi.support.IntegrationTestsApplication;
import org.geoserver.acl.persistence.jpa.domain.JpaAdminRuleRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationContext;
import org.springframework.test.annotation.DirtiesContext;

/**
 * Checks that the workspace admin rule service reports the requests rejected by the API with an
 * {@link IllegalArgumentException}, like the data rule service does.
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

    private ClientContextSupport clientContext;
    private AdminRuleAdminService service;

    @BeforeEach
    void setUp() {
        clientContext = new ClientContextSupport().serverPort(serverPort).setUp();
        serverContext.getBean(JpaAdminRuleRepository.class).deleteAll();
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
}
