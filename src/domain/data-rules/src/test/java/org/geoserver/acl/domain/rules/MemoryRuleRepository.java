/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.rules;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;
import lombok.NonNull;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.domain.rules.PriorityResolver.Position;

/**
 * Reference {@link RuleRepository} implementation, only for tests
 *
 * @since 1.0
 */
public class MemoryRuleRepository extends MemoryPriorityRepository<Rule> implements RuleRepository {

    private final AtomicLong idseq = new AtomicLong();

    private final Map<String, LayerDetails> layerDetails = new ConcurrentHashMap<>();

    private final PriorityResolver<Rule> priorityResolver;

    public MemoryRuleRepository() {
        this.priorityResolver = new PriorityResolver<>(this);
    }

    public @Override long getPriority(Rule rule) {
        return rule.priority();
    }

    @Override
    public Optional<Rule> findById(String id) {
        return rules.stream().filter(r -> id.equals(r.id())).findFirst();
    }

    @Override
    public boolean existsById(String id) {
        return rules.stream().anyMatch(r -> id.equals(r.id()));
    }

    @Override
    public Rule create(Rule rule, InsertPosition position) {
        priorityLock.lock();
        try {
            if (null != rule.id()) throw new IllegalArgumentException("Rule has id");
            checkNoDups(rule);
            rule = rule.withId(String.valueOf(idseq.incrementAndGet()));

            long finalPriority = priorityResolver.resolveFinalPriority(rule.priority(), map(position));
            rule = rule.withPriority(finalPriority);
            rules.add(rule);
            return rule;
        } finally {
            priorityLock.unlock();
        }
    }

    private Position map(InsertPosition position) {
        switch (position) {
            case FIXED:
                return Position.FIXED;
            case FROM_END:
                return Position.FROM_END;
            case FROM_START:
                return Position.FROM_START;
            default:
                throw new IllegalStateException();
        }
    }

    @Override
    public Rule save(Rule rule) {
        priorityLock.lock();
        try {
            if (null == rule.id()) throw new IllegalArgumentException("Rule has no id");
            checkNoDups(rule);
            final Rule current = getOrThrow(rule.id());

            final long finalPriority = priorityResolver.resolvePriorityUpdate(current.priority(), rule.priority());

            if (current.priority() != finalPriority) {
                rule = rule.withPriority(finalPriority);
                Optional<Rule> positionOccupied =
                        findOneByPriority(finalPriority).filter(r -> !r.id().equals(current.id()));
                if (positionOccupied.isPresent()) {
                    Rule other = positionOccupied.get();
                    rules.remove(current);
                    save(other.withPriority(other.priority() + 1));
                    rules.add(rule);
                } else {
                    replace(current, rule);
                }
            } else {
                replace(current, rule);
            }
            return rule;
        } finally {
            priorityLock.unlock();
        }
    }

    /**
     * @throws RuleIdentifierConflictException
     */
    private void checkNoDups(Rule rule) {
        rules.stream()
                .filter(r -> r.identifier().access() != GrantType.LIMIT
                        && !r.id().equals(rule.id())
                        && r.identifier().equals(rule.identifier()))
                .findFirst()
                .ifPresent(duplicate -> {
                    throw new RuleIdentifierConflictException(
                            "A Rule with the same identifier already exists: " + rule.toShortString());
                });
    }

    @Override
    public boolean deleteById(@NonNull String id) {
        layerDetails.remove(id);
        return rules.removeIf(r -> id.equals(r.id()));
    }

    @Override
    public int deleteAll() {
        int count = rules.size();
        layerDetails.clear();
        rules.clear();
        return count;
    }

    @Override
    public int count() {
        return rules.size();
    }

    @Override
    public Stream<Rule> findAll() {
        return List.copyOf(rules).stream();
    }

    @Override
    public int count(RuleFilter filter) {
        return (int) rules.stream().filter(filter).count();
    }

    @Override
    public Stream<Rule> findAll(RuleQuery<RuleFilter> query) {
        RuleFilter filter = query.getFilter().orElse(RuleFilter.any());
        Stream<Rule> matches = findAll().filter(filter);

        String nextId = query.getNextId();
        if (nextId != null) {
            final AtomicBoolean nextIdFound = new AtomicBoolean();
            matches = matches.peek(r -> {
                        if (r.id().equals(nextId)) {
                            nextIdFound.set(true);
                        }
                    })
                    .filter(r -> nextIdFound.get());
        }
        Integer limit = query.getLimit();
        if (limit != null) {
            matches = matches.limit(limit);
        }
        return matches;
    }

    @Override
    public Stream<Rule> findAll(Listing listing) {
        Stream<Rule> matches = findAll().filter(rule -> RuleSearch.matches(rule, listing.tokens()));
        return listing.page(matches);
    }

    @Override
    public int count(List<String> tokens) {
        Stream<Rule> matches = findAll().filter(rule -> RuleSearch.matches(rule, tokens));
        return Math.toIntExact(matches.count());
    }

    @Override
    public Optional<Rule> findOneByPriority(long priority) {
        return rules.stream().filter(r -> r.priority() == priority).findFirst();
    }

    @Override
    public int shift(long priorityStart, long offset) {
        priorityLock.lock();
        try {
            return super.shift(priorityStart, offset);
        } finally {
            priorityLock.unlock();
        }
    }

    @Override
    public void swap(String id1, String id2) {
        priorityLock.lock();
        try {
            Rule r1 = getOrThrow(id1);
            Rule r2 = getOrThrow(id2);

            Rule s1 = r1.withPriority(r2.priority());
            Rule s2 = r2.withPriority(r1.priority());
            rules.removeAll(List.of(r1, r2));
            rules.addAll(List.of(s1, s2));
        } finally {
            priorityLock.unlock();
        }
    }

    private Rule getOrThrow(@NonNull String id) {
        try {
            Long.valueOf(id);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid id");
        }
        return findById(id).orElseThrow(() -> new RuleNotFoundException("Rule " + id + " does not exist"));
    }

    @Override
    public void setAllowedStyles(String ruleId, Set<String> styles) {
        Rule rule = getOrThrow(ruleId);
        if (null == rule.identifier().layer()) {
            throw new IllegalArgumentException("Rule has no layer, can't set allowed styles");
        }

        LayerDetails ld = findLayerDetailsByRuleId(ruleId)
                .orElseThrow(() -> new IllegalArgumentException("Rule has no details associated"));

        ld = ld.toBuilder().allowedStyles(styles == null ? Set.of() : styles).build();
        setLayerDetails(ruleId, ld);
    }

    @Override
    public void setLimits(String ruleId, RuleLimits limits) {
        Rule rule = getOrThrow(ruleId);
        if (limits != null && rule.identifier().access() != GrantType.LIMIT) {
            throw new IllegalArgumentException("Rule is not of LIMIT type");
        }
        replace(rule, rule.withRuleLimits(limits));
    }

    @Override
    public void setLayerDetails(String ruleId, LayerDetails detailsNew) {
        Rule rule = getOrThrow(ruleId);
        if (detailsNew == null) layerDetails.remove(ruleId);
        else {
            if (rule.identifier().access() != GrantType.ALLOW) {
                throw new IllegalArgumentException("Rule is not of ALLOW type");
            }
            if (rule.identifier().layer() == null) {
                throw new IllegalArgumentException("Rule does not refer to a fixed layer");
            }
            layerDetails.put(ruleId, detailsNew);
        }
    }

    @Override
    public Optional<LayerDetails> findLayerDetailsByRuleId(String ruleId) {
        return Optional.ofNullable(layerDetails.get(getOrThrow(ruleId).id()));
    }

    protected @Override Rule withPriority(Rule rule, long priority) {
        return rule.withPriority(priority);
    }

    protected @Override String getId(Rule rule) {
        return rule.id();
    }
}
