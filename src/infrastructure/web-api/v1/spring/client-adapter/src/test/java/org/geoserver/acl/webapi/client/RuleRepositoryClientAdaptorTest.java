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
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.webapi.v1.client.DataRulesApi;
import org.geoserver.acl.webapi.v1.model.GrantType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.http.ResponseEntity.BodyBuilder;

class RuleRepositoryClientAdaptorTest {

    private final DataRulesApi api = mock(DataRulesApi.class);
    private final RuleRepositoryClientAdaptor repository = new RuleRepositoryClientAdaptor(api);
    private final Listing listing =
            Listing.all().withTokens(List.of("cog", "roads")).withOffset(25).withLimit(25);

    @Test
    void listingSendsParameters() {
        when(api.getRulesWithHttpInfo(25, null, "cog roads", 25L)).thenReturn(page("26", apiRule("7")));

        assertThat(repository.findAll(listing)).extracting(Rule::id).containsExactly("7");
        verify(api, never()).getRules(any(), any(), any(), any());
    }

    // a service older than 3.1.0 ignores the parameters and sends no X-ACL-MATCHES
    @Test
    void listingFallsBackOnOlderService() {
        Listing firstPage = listing.withOffset(0);
        when(api.getRulesWithHttpInfo(25, null, "cog roads", 0L)).thenReturn(page(null, apiRule("1", "topp")));
        when(api.getRules(null, null, null, null))
                .thenReturn(List.of(apiRule("1", "topp"), apiRule("2", "roads"), apiRule("3", "cog")));

        assertThat(repository.findAll(firstPage)).extracting(Rule::id).containsExactly("2", "3");
    }

    @Test
    void countReadsTheHeader() {
        when(api.getRulesWithHttpInfo(0, null, "cog", 0L)).thenReturn(page("3"));
        assertThat(repository.count(List.of("cog"))).isEqualTo(3);
    }

    @Test
    void countFallsBackOnOlderService() {
        when(api.getRulesWithHttpInfo(0, null, "cog", 0L)).thenReturn(page(null));
        when(api.getRules(null, null, null, null)).thenReturn(List.of(apiRule("1", "topp"), apiRule("2", "cog")));
        assertThat(repository.count(List.of("cog"))).isEqualTo(1);
    }

    private static ResponseEntity<List<org.geoserver.acl.webapi.v1.model.Rule>> page(
            @Nullable String matches, org.geoserver.acl.webapi.v1.model.Rule... rules) {
        BodyBuilder response = ResponseEntity.ok();
        if (matches != null) {
            response.header("X-ACL-MATCHES", matches);
        }
        return response.body(List.of(rules));
    }

    private static org.geoserver.acl.webapi.v1.model.Rule apiRule(String id) {
        return apiRule(id, null);
    }

    private static org.geoserver.acl.webapi.v1.model.Rule apiRule(String id, @Nullable String layer) {
        return new org.geoserver.acl.webapi.v1.model.Rule()
                .id(id)
                .priority(Long.valueOf(id))
                .access(GrantType.ALLOW)
                .layer(layer);
    }
}
