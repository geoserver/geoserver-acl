/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.webapi.v1.client.WorkspaceAdminRulesApi;
import org.geoserver.acl.webapi.v1.model.AdminGrantType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ResponseEntity.BodyBuilder;

class AdminRuleRepositoryClientAdaptorTest {

    private final WorkspaceAdminRulesApi api = mock(WorkspaceAdminRulesApi.class);
    private final AdminRuleRepositoryClientAdaptor repository = new AdminRuleRepositoryClientAdaptor(api);
    private final Listing listing =
            Listing.all().withTokens(List.of("cog", "roads")).withOffset(25).withLimit(25);

    @Test
    void listingSendsParameters() {
        when(api.findAllAdminRulesWithHttpInfo(25, null, "cog roads", 25L)).thenReturn(page("26", apiRule("7")));

        assertThat(repository.findAll(listing)).extracting(AdminRule::id).containsExactly("7");
        verify(api, never()).findAllAdminRules(any(), any(), any(), any());
    }

    // a service older than 3.1.0 ignores the parameters and sends no X-ACL-MATCHES
    @Test
    void listingFallsBackOnOlderService() {
        Listing firstPage = listing.withOffset(0);
        when(api.findAllAdminRulesWithHttpInfo(25, null, "cog roads", 0L)).thenReturn(page(null, apiRule("1", "topp")));
        when(api.findAllAdminRules(null, null, null, null))
                .thenReturn(List.of(apiRule("1", "topp"), apiRule("2", "roads"), apiRule("3", "cog")));

        assertThat(repository.findAll(firstPage)).extracting(AdminRule::id).containsExactly("2", "3");
    }

    @Test
    void countReadsTheHeader() {
        when(api.findAllAdminRulesWithHttpInfo(0, null, "cog", 0L)).thenReturn(page("3"));
        assertThat(repository.count(List.of("cog"))).isEqualTo(3);
    }

    @Test
    void countFallsBackOnOlderService() {
        when(api.findAllAdminRulesWithHttpInfo(0, null, "cog", 0L)).thenReturn(page(null));
        when(api.findAllAdminRules(null, null, null, null))
                .thenReturn(List.of(apiRule("1", "topp"), apiRule("2", "cog")));
        assertThat(repository.count(List.of("cog"))).isEqualTo(1);
    }

    private static ResponseEntity<List<org.geoserver.acl.webapi.v1.model.AdminRule>> page(
            @Nullable String matches, org.geoserver.acl.webapi.v1.model.AdminRule... rules) {
        BodyBuilder response = ResponseEntity.ok();
        if (matches != null) {
            response.header("X-ACL-MATCHES", matches);
        }
        return response.body(List.of(rules));
    }

    private static org.geoserver.acl.webapi.v1.model.AdminRule apiRule(String id) {
        return apiRule(id, null);
    }

    private static org.geoserver.acl.webapi.v1.model.AdminRule apiRule(String id, @Nullable String workspace) {
        return new org.geoserver.acl.webapi.v1.model.AdminRule()
                .id(id)
                .priority(Long.valueOf(id))
                .access(AdminGrantType.ADMIN)
                .workspace(workspace);
    }
}
