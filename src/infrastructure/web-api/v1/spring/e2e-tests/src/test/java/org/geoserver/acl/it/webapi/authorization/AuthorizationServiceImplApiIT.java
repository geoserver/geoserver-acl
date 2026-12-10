/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.it.webapi.authorization;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.authorization.impl.AuthorizationServiceTest;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.adminrules.AdminRuleRepository;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.geoserver.acl.domain.rules.RuleRepository;
import org.geoserver.acl.it.webapi.support.ClientContextSupport;
import org.geoserver.acl.it.webapi.support.IntegrationTestsApplication;
import org.geoserver.acl.it.webapi.support.ServerContextSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;

/**
 * {@link AuthorizationService} end to end integration test with {@link AuthorizationService}
 * hitting {@link RuleAdminService} and {@link AdminRuleAdminService} backed by OpenAPI Java Client
 * adaptors for {@link RuleRepository} and {@link AdminRuleRepository}, which in turn make real HTTP
 * calls to a running server API.
 *
 * <pre>{@code
 * CLIENT:                     AuthorizationService
 *                                |          |
 *                                v          v
 *                     RuleAdminService  AdminRuleAdminService
 *                          |                    |
 *                          v                    v
 *         RuleRepositoryClientAdaptor    AdminRuleRepositoryClientAdaptor
 *                    |                             |
 *                    v                             v
 *                RulesApi <codegen>           AdminRulesApi <codegen>
 *                    |                             |
 *                    |                             |
 *                    | <HTTP>                      | <HTTP>
 * SERVER:            |                             |
 *                    v                             v
 *       DataRulesApiController <codegen>  WorkspaceAdminRulesApiController <codegen>
 *                    |                             |
 *                    v                             v
 *            DataRulesApiImpl              WorkspaceAdminRulesApiImpl
 *                    |                             |
 *                    v                             v
 *            RuleAdminService            AdminRuleAdminService
 *                    |                             |
 *                    v                             v
 *        RuleRepositoryJpaAdaptor      AdminRuleRepositoryJpaAdaptor
 *                       \                   /
 *                        \                 /
 *                         \               /
 *                          \_____________/
 *                          |             |
 *                          |  Database   |
 *                          |_____________|
 *
 * }</pre>
 *
 * @since 1.0
 * @see AuthorizationServiceTest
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
class AuthorizationServiceImplApiIT extends AuthorizationServiceTest {

    private @Autowired ServerContextSupport serverContext;
    private @LocalServerPort int serverPort;

    private ClientContextSupport clientContext;

    @Override
    @BeforeEach
    protected void setUp() {
        clientContext = new ClientContextSupport().serverPort(serverPort).setUp();
        serverContext.setUp();
        super.setUp();
    }

    @AfterEach
    void tearDown() {
        clientContext.close();
    }

    // the API rejects a rule query with a malformed address, unlike the repositories of the same process
    @Test
    @Override
    public void testMalformedIPAddress() {
        insert(Rule.allow().withPriority(10).withRolename("g1"));
        AccessRequest request = createRequest(null, "g1").withSourceAddress("BADIP");

        assertThrows(IllegalArgumentException.class, () -> authorizationService.getMatchingRules(request));
    }

    @Override
    protected RuleAdminService getRuleAdminService() {
        return clientContext.getRuleAdminServiceClient();
    }

    @Override
    protected AdminRuleAdminService getAdminRuleAdminService() {
        return clientContext.getAdminRuleAdminServiceClient();
    }

    @Override
    protected AuthorizationService getAuthorizationService() {
        return clientContext.getInProcessAuthorizationService();
    }
}
