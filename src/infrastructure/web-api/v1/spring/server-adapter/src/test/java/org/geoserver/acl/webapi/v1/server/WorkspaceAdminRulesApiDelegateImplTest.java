/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.v1.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NO_CONTENT;

import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.geoserver.acl.config.webapi.v1.server.ApiServerConfiguration;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.geoserver.acl.webapi.v1.model.AdminRule;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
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
        when(adminRules.getAll(any(RuleQuery.class)))
                .thenReturn(Stream.of(stored("r1", 1), stored("r2", 2), stored("r3", 3)));

        ResponseEntity<List<AdminRule>> page = api.findAllAdminRules(2, null, null, null);

        List<String> ids = page.getBody().stream().map(AdminRule::getId).toList();
        assertThat(ids).containsExactly("r1", "r2");
        assertThat(page.getHeaders().getFirst("X-ACL-NEXTCURSOR")).isEqualTo("r3");
        assertThat(page.getHeaders().getFirst("X-ACL-MATCHES")).isNull();
    }

    @Test
    void swapAnswersNoContent() {
        ResponseEntity<Void> response = api.swapAdminRules("r1", "r2");

        assertThat(response.getStatusCode()).isEqualTo(NO_CONTENT);
        verify(adminRules).swap("r1", "r2");
    }

    @Test
    void listingRequest() {
        Listing expected =
                Listing.all().withTokens(List.of("edit")).withOffset(1).withLimit(2);
        when(adminRules.getAll(expected)).thenReturn(Stream.of(stored("r2", 2), stored("r3", 3)));
        when(adminRules.count(List.of("edit"))).thenReturn(3);

        ResponseEntity<List<AdminRule>> page = api.findAllAdminRules(2, null, "edit", 1L);

        List<String> ids = page.getBody().stream().map(AdminRule::getId).toList();
        assertThat(ids).containsExactly("r2", "r3");
        assertThat(page.getHeaders().getFirst("X-ACL-MATCHES")).isEqualTo("3");
        assertThat(page.getHeaders().getFirst("X-ACL-NEXTCURSOR")).isNull();
    }

    @Test
    void limitZeroOnlyCounts() {
        when(adminRules.count(List.of("edit"))).thenReturn(3);
        ResponseEntity<List<AdminRule>> page = api.findAllAdminRules(0, null, "edit", null);
        assertThat(page.getBody()).isEmpty();
        assertThat(page.getHeaders().getFirst("X-ACL-MATCHES")).isEqualTo("3");
        verify(adminRules, never()).getAll(any(Listing.class));
    }

    @Test
    void badListingRequests() {
        assertError(() -> api.findAllAdminRules(null, "r1", "edit", null), BAD_REQUEST, "nextCursor");
        assertError(() -> api.findAllAdminRules(null, null, null, -1L), BAD_REQUEST, "offset");
        assertError(() -> api.findAllAdminRules(-1, null, "edit", null), BAD_REQUEST, "limit");
    }

    private <T> void assertError(Supplier<ResponseEntity<T>> call, HttpStatus status, String reason) {
        ResponseEntity<T> response = call.get();
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getHeaders().get("X-Reason")).singleElement();
        assertThat(response.getHeaders().get("X-Reason").get(0)).contains(reason);
    }

    private org.geoserver.acl.domain.adminrules.AdminRule stored(String id, long priority) {
        return org.geoserver.acl.domain.adminrules.AdminRule.user().withId(id).withPriority(priority);
    }
}
