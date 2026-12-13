/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.rules;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;

/**
 * Repository port for persisting and querying data access rules.
 *
 * <p>Port in hexagonal architecture - domain defines the interface, integration layer implements it
 * (e.g., JPA adapter).
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>CRUD operations
 *   <li>Priority-based querying (always returns rules in ascending priority order)
 *   <li>Rule filtering with complex criteria
 *   <li>Priority management (shifting, swapping)
 *   <li>Layer details management (for ALLOW rules)
 * </ul>
 *
 * <p>Returns {@link Stream} for large result sets to avoid loading all rules into memory.
 *
 * @since 1.0
 * @see Rule
 * @see RuleAdminService
 * @see RuleQuery
 */
public interface RuleRepository {

    boolean existsById(String id);

    /**
     * @throws RuleIdentifierConflictException if trying to insert a rule with the same {@link
     *     RuleIdentifier} than an existing one
     * @return the rule as created, with sanitized (converted to upper case) {@literal service} and
     *     {@literal request} identifier property values.
     */
    Rule create(Rule rule, InsertPosition position);

    Rule save(Rule rule);

    boolean deleteById(String id);

    int deleteAll();

    int count();

    /**
     * @return all rules in natural order (priority)
     */
    Stream<Rule> findAll();

    int count(RuleFilter filter);

    /**
     * @return all rules matching the query in natural order (priority)
     */
    Stream<Rule> findAll(RuleQuery<RuleFilter> query);

    /**
     * Lists one page of rules for a rule table.
     *
     * <p>The rules matched by the tokens of the listing, as decided by {@link RuleSearch#matches},
     * come in ascending priority order. The page skips the first {@code offset} matches and holds
     * at most {@code limit} of them.
     */
    Stream<Rule> findAll(Listing listing);

    /**
     * Counts the rules matched by the tokens of a listing, as decided by {@link RuleSearch#matches}.
     *
     * @return the number of matching rules, or of all the rules when there is no token
     */
    int count(List<String> tokens);

    Optional<Rule> findById(String id);

    /**
     * @throws IllegalStateException if there are multiple rules with the requested priority
     */
    Optional<Rule> findOneByPriority(long priority);

    int shift(long priorityStart, long offset);

    /** @throws RuleNotFoundException if either rule does not exist */
    void swap(String id1, String id2);

    /**
     * @throws RuleNotFoundException if the rule does not exist
     * @throws IllegalArgumentException if the rule has no {@link RuleIdentifier#getLayer() layer set}
     */
    void setAllowedStyles(String ruleId, Set<String> styles);

    /**
     * @throws RuleNotFoundException if the rule does not exist
     * @throws IllegalArgumentException if the access type is not {@link GrantType#LIMIT}
     */
    void setLimits(String ruleId, RuleLimits limits);

    /**
     * @throws RuleNotFoundException if the rule does not exist
     * @throws IllegalArgumentException if the access type is not {@link GrantType#ALLOW}
     */
    void setLayerDetails(String ruleId, LayerDetails detailsNew);

    Optional<LayerDetails> findLayerDetailsByRuleId(String ruleId);
}
