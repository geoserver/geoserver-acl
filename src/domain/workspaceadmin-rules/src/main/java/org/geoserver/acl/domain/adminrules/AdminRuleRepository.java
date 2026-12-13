/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.adminrules;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;

/**
 * Persistence port for {@link AdminRule}s.
 *
 * <p>Repository abstraction in the hexagonal architecture: the domain defines the contract,
 * infrastructure modules (for example the JPA adapter) provide the implementation. Exposes
 * CRUD, priority-ordered queries, priority management (shift, swap), and filtered lookups
 * driven by {@link AdminRuleFilter}. {@link AdminRuleAdminService} sits on top of this port
 * and adds business rules and event publishing.
 *
 * @see AdminRule
 * @see AdminRuleAdminService
 */
public interface AdminRuleRepository {

    /**
     * @throws AdminRuleIdentifierConflictException
     */
    AdminRule create(AdminRule rule, InsertPosition position);

    /**
     * @param rule
     * @return
     * @throws AdminRuleNotFoundException if the rule does not exist
     * @throws AdminRuleIdentifierConflictException
     */
    AdminRule save(AdminRule rule);

    Optional<AdminRule> findById(String id);

    Stream<AdminRule> findAll();

    Stream<AdminRule> findAll(RuleQuery<AdminRuleFilter> query);

    /**
     * Lists one page of rules for a rule table.
     *
     * <p>The rules matched by the tokens of the listing, as decided by {@link
     * AdminRuleSearch#matches}, come in ascending priority order. The page skips the first {@code
     * offset} matches and holds at most {@code limit} of them.
     */
    Stream<AdminRule> findAll(Listing listing);

    /**
     * Counts the rules matched by the tokens of a listing, as decided by {@link
     * AdminRuleSearch#matches}.
     *
     * @return the number of matching rules, or of all the rules when there is no token
     */
    int count(List<String> tokens);

    Optional<AdminRule> findFirst(AdminRuleFilter adminRuleFilter);

    int count();

    int count(AdminRuleFilter filter);

    int shiftPriority(long priorityStart, long offset);

    /** @throws AdminRuleNotFoundException if either rule does not exist */
    void swap(String id1, String id2);

    boolean deleteById(String id);

    int deleteAll();

    Optional<AdminRule> findOneByPriority(long priority);
}
