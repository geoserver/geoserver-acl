/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.v1.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpStatus.NO_CONTENT;

import java.util.List;
import java.util.stream.Stream;
import org.geoserver.acl.config.webapi.v1.server.ApiServerConfiguration;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.geoserver.acl.webapi.v1.model.AdminRule;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(classes = ApiServerConfiguration.class, properties = "spring.main.banner-mode=off")
class WorkspaceAdminRulesApiDelegateImplTest {

    private @MockitoBean RuleAdminService rules;
    private @MockitoBean AdminRuleAdminService adminRules;

    private @Autowired WorkspaceAdminRulesApiDelegateImpl api;

    // the delegate reads one rule past the limit to find where the next page starts
    @Test
    void pageHoldsLimitRules() {
        when(adminRules.getAll(any())).thenReturn(Stream.of(stored("r1", 1), stored("r2", 2), stored("r3", 3)));

        ResponseEntity<List<AdminRule>> page = api.findAllAdminRules(2, null);

        List<String> ids = page.getBody().stream().map(AdminRule::getId).toList();
        assertThat(ids).containsExactly("r1", "r2");
        assertThat(page.getHeaders().getFirst("X-ACL-NEXTCURSOR")).isEqualTo("r3");
    }

    @Test
    void swapAnswersNoContent() {
        ResponseEntity<Void> response = api.swapAdminRules("r1", "r2");

        assertThat(response.getStatusCode()).isEqualTo(NO_CONTENT);
        verify(adminRules).swap("r1", "r2");
    }

    private org.geoserver.acl.domain.adminrules.AdminRule stored(String id, long priority) {
        return org.geoserver.acl.domain.adminrules.AdminRule.user().withId(id).withPriority(priority);
    }
}
