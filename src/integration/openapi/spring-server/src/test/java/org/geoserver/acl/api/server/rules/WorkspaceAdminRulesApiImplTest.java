/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.api.server.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.stream.Stream;
import org.geoserver.acl.api.model.AdminRule;
import org.geoserver.acl.api.server.config.RulesApiConfiguration;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.http.ResponseEntity;

@SpringBootTest(classes = RulesApiConfiguration.class, properties = "spring.main.banner-mode=off")
class WorkspaceAdminRulesApiImplTest {

    private @MockBean RuleAdminService rules;
    private @MockBean AdminRuleAdminService adminRules;

    private @Autowired WorkspaceAdminRulesApiImpl api;

    // the delegate reads one rule past the limit to find where the next page starts
    @Test
    void pageHoldsLimitRules() {
        when(adminRules.getAll(any())).thenReturn(Stream.of(stored("r1", 1), stored("r2", 2), stored("r3", 3)));

        ResponseEntity<List<AdminRule>> page = api.findAllAdminRules(2, null);

        List<String> ids = page.getBody().stream().map(AdminRule::getId).toList();
        assertThat(ids).containsExactly("r1", "r2");
        assertThat(page.getHeaders().getFirst("X-ACL-NEXTCURSOR")).isEqualTo("r3");
    }

    private org.geoserver.acl.domain.adminrules.AdminRule stored(String id, long priority) {
        return org.geoserver.acl.domain.adminrules.AdminRule.user().withId(id).withPriority(priority);
    }
}
