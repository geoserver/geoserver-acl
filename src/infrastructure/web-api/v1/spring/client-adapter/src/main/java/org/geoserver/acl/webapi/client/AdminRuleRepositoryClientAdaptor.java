/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import static org.geoserver.acl.webapi.client.ClientExceptionHelper.reason;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.adminrules.AdminRuleFilter;
import org.geoserver.acl.domain.adminrules.AdminRuleIdentifierConflictException;
import org.geoserver.acl.domain.adminrules.AdminRuleNotFoundException;
import org.geoserver.acl.domain.adminrules.AdminRuleRepository;
import org.geoserver.acl.domain.adminrules.AdminRuleSearch;
import org.geoserver.acl.domain.adminrules.InsertPosition;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.webapi.v1.client.WorkspaceAdminRulesApi;
import org.geoserver.acl.webapi.v1.mapper.AclApiModelMapper;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.HttpClientErrorException;

@RequiredArgsConstructor
class AdminRuleRepositoryClientAdaptor implements AdminRuleRepository {

    private final @NonNull WorkspaceAdminRulesApi apiClient;
    private final @NonNull AclApiModelMapper mapper = new AclApiModelMapper();
    private final ListingProtocol listingProtocol = new ListingProtocol();

    @Override
    public AdminRule create(AdminRule rule, InsertPosition position) {
        if (null != rule.id()) throw new IllegalArgumentException("AdminRule must have no id");

        try {
            org.geoserver.acl.webapi.v1.model.AdminRule result = apiClient.createAdminRule(map(rule), map(position));
            return mapper.toModel(result);
        } catch (HttpClientErrorException.Conflict c) {
            throw new AdminRuleIdentifierConflictException(reason(c), c);
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(reason(e), e);
        }
    }

    @Override
    public AdminRule save(AdminRule rule) {
        Objects.requireNonNull(rule.id(), "AdminRule has no id");
        try {
            org.geoserver.acl.webapi.v1.model.AdminRuleProperties properties = mapper.toApiProperties(rule);
            org.geoserver.acl.webapi.v1.model.AdminRule response;
            response = apiClient.updateAdminRule(rule.id(), properties);
            return mapper.toModel(response);
        } catch (HttpClientErrorException.Conflict c) {
            throw new AdminRuleIdentifierConflictException(reason(c), c);
        } catch (HttpClientErrorException.NotFound e) {
            throw new AdminRuleNotFoundException(reason(e), e);
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(reason(e), e);
        }
    }

    @Override
    public Optional<AdminRule> findById(@NonNull String id) {
        org.geoserver.acl.webapi.v1.model.AdminRule rule;
        try {
            rule = apiClient.getAdminRuleById(id);
        } catch (HttpClientErrorException.NotFound e) {
            rule = null;
        }
        return Optional.ofNullable(rule).map(this::map);
    }

    @Override
    public Stream<AdminRule> findAll() {
        Integer limit = null;
        String nextCursor = null;
        return apiClient.findAllAdminRules(limit, nextCursor, null, null).stream()
                .map(this::map);
    }

    @Override
    public Stream<AdminRule> findAll(RuleQuery<AdminRuleFilter> query) {
        org.geoserver.acl.webapi.v1.model.AdminRuleFilter filter =
                query.getFilter().map(mapper::toApi).orElse(null);

        Integer limit = query.getLimit();
        String nextCursor = query.getNextId();
        List<org.geoserver.acl.webapi.v1.model.AdminRule> rules;
        try {
            rules = apiClient.findAdminRules(limit, nextCursor, filter);
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(reason(e), e);
        }
        return rules.stream().map(this::map);
    }

    @Override
    public Stream<AdminRule> findAll(Listing listing) {
        ResponseEntity<List<org.geoserver.acl.webapi.v1.model.AdminRule>> response = requestPage(listing);
        if (!ListingProtocol.isListingAnswer(response)) {
            listingProtocol.warnOnceOfOlderService();
            return listInMemory(listing);
        }
        List<org.geoserver.acl.webapi.v1.model.AdminRule> page = response.getBody();
        return page.stream().map(this::map);
    }

    @Override
    public int count(List<String> tokens) {
        ResponseEntity<List<org.geoserver.acl.webapi.v1.model.AdminRule>> response = requestCount(tokens);
        if (!ListingProtocol.isListingAnswer(response)) {
            listingProtocol.warnOnceOfOlderService();
            return countInMemory(tokens);
        }
        return ListingProtocol.matches(response);
    }

    private ResponseEntity<List<org.geoserver.acl.webapi.v1.model.AdminRule>> requestPage(Listing listing) {
        String query = ListingProtocol.query(listing.tokens());
        return apiClient.findAllAdminRulesWithHttpInfo(listing.limit(), null, query, listing.offset());
    }

    private ResponseEntity<List<org.geoserver.acl.webapi.v1.model.AdminRule>> requestCount(List<String> tokens) {
        String query = ListingProtocol.query(tokens);
        return apiClient.findAllAdminRulesWithHttpInfo(0, null, query, 0L);
    }

    private Stream<AdminRule> listInMemory(Listing listing) {
        Stream<AdminRule> matches = findAll().filter(rule -> AdminRuleSearch.matches(rule, listing.tokens()));
        return listing.page(matches);
    }

    private int countInMemory(List<String> tokens) {
        Stream<AdminRule> matches = findAll().filter(rule -> AdminRuleSearch.matches(rule, tokens));
        return Math.toIntExact(matches.count());
    }

    @Override
    public Optional<AdminRule> findFirst(AdminRuleFilter adminRuleFilter) {

        org.geoserver.acl.webapi.v1.model.AdminRule found;
        try {
            found = apiClient.findFirstAdminRule(map(adminRuleFilter));
        } catch (HttpClientErrorException.NotFound e) {
            found = null;
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(reason(e), e);
        }

        return Optional.ofNullable(found).map(this::map);
    }

    @Override
    public int count() {
        return apiClient.countAllAdminRules();
    }

    @Override
    public int count(AdminRuleFilter filter) {
        try {
            return apiClient.countAdminRules(map(filter));
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(reason(e), e);
        }
    }

    @Override
    public int shiftPriority(long priorityStart, long offset) {
        try {
            return apiClient.shiftAdminRulesByPriority(priorityStart, offset);
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(reason(e), e);
        }
    }

    @Override
    public void swap(@NonNull String id1, @NonNull String id2) {
        try {
            apiClient.swapAdminRules(id1, id2);
        } catch (HttpClientErrorException.NotFound e) {
            throw new AdminRuleNotFoundException(reason(e), e);
        } catch (HttpClientErrorException.BadRequest e) {
            throw new IllegalArgumentException(reason(e), e);
        }
    }

    @Override
    public boolean deleteById(@NonNull String id) {
        try {
            apiClient.deleteAdminRuleById(id);
            return true;
        } catch (HttpClientErrorException.NotFound e) {
            return false;
        }
    }

    @Override
    public int deleteAll() {
        return apiClient.deleteAllAdminRules();
    }

    @Override
    public Optional<AdminRule> findOneByPriority(long priority) {
        org.geoserver.acl.webapi.v1.model.AdminRule found;
        try {
            found = apiClient.findOneAdminRuleByPriority(priority);
        } catch (HttpClientErrorException.NotFound e) {
            found = null;
        }
        return Optional.ofNullable(found).map(this::map);
    }

    private org.geoserver.acl.webapi.v1.model.AdminRuleFilter map(AdminRuleFilter filter) {
        return mapper.toApi(filter);
    }

    private org.geoserver.acl.webapi.v1.model.AdminRule map(AdminRule rule) {
        return mapper.toApi(rule);
    }

    private AdminRule map(org.geoserver.acl.webapi.v1.model.AdminRule rule) {
        return mapper.toModel(rule);
    }

    private org.geoserver.acl.webapi.v1.model.InsertPosition map(InsertPosition position) {
        return mapper.toApi(position);
    }
}
