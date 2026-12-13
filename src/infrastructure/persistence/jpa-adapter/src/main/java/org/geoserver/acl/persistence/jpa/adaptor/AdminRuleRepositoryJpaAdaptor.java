/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.persistence.jpa.adaptor;

import static org.geoserver.acl.persistence.jpa.adaptor.AdminRuleJpaMapper.decodeId;

import com.querydsl.core.CloseableIterator;
import com.querydsl.core.types.Order;
import com.querydsl.core.types.OrderSpecifier;
import com.querydsl.core.types.Predicate;
import com.querydsl.core.types.dsl.StringExpression;
import com.querydsl.jpa.impl.JPAQuery;
import jakarta.persistence.EntityManager;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.Spliterators;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import lombok.NonNull;
import lombok.Setter;
import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.adminrules.AdminRuleEvent;
import org.geoserver.acl.domain.adminrules.AdminRuleFilter;
import org.geoserver.acl.domain.adminrules.AdminRuleIdentifierConflictException;
import org.geoserver.acl.domain.adminrules.AdminRuleNotFoundException;
import org.geoserver.acl.domain.adminrules.AdminRuleRepository;
import org.geoserver.acl.domain.adminrules.InsertPosition;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.filter.predicate.IPAddressRangeFilter;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.persistence.jpa.domain.JpaAdminRule;
import org.geoserver.acl.persistence.jpa.domain.JpaAdminRuleIdentifier;
import org.geoserver.acl.persistence.jpa.domain.JpaAdminRuleRepository;
import org.geoserver.acl.persistence.jpa.domain.QJpaAdminRule;
import org.geoserver.acl.persistence.jpa.domain.QJpaAdminRuleIdentifier;
import org.geoserver.acl.persistence.jpa.domain.TransactionReadOnly;
import org.geoserver.acl.persistence.jpa.domain.TransactionRequired;
import org.geoserver.acl.persistence.jpa.domain.TransactionSupported;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.IncorrectResultSizeDataAccessException;

@TransactionSupported
public class AdminRuleRepositoryJpaAdaptor implements AdminRuleRepository {

    private final EntityManager em;
    private final JpaAdminRuleRepository jparepo;
    private final AdminRuleJpaMapper modelMapper;
    private final PredicateMapper queryMapper;

    @Setter
    private @NonNull Consumer<AdminRuleEvent> eventPublisher = r -> {
        // no-op
    };

    public AdminRuleRepositoryJpaAdaptor(EntityManager em, JpaAdminRuleRepository jparepo, AdminRuleJpaMapper mapper) {
        Objects.requireNonNull(em);
        Objects.requireNonNull(jparepo);
        Objects.requireNonNull(mapper);
        this.em = em;
        this.modelMapper = mapper;
        this.jparepo = jparepo;
        this.queryMapper = new PredicateMapper();
    }

    private static final long PRIORITY_LOCK_ID = "acl_adminrule_priority".hashCode();

    /** Acquires a transaction-scoped advisory lock to serialize priority modifications across instances. */
    private void lockPrioritiesForUpdate() {
        em.createNativeQuery("SELECT pg_advisory_xact_lock(:lockId)")
                .setParameter("lockId", PRIORITY_LOCK_ID)
                .getSingleResult();
    }

    private PriorityResolver<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> priorityResolver() {
        return new PriorityResolver<>(jparepo, org.geoserver.acl.persistence.jpa.domain.JpaAdminRule::getPriority);
    }

    // send an updated event for all collaterally updated rule
    private void notifyCollateralUpdates(Set<Long> ids) {
        if (!ids.isEmpty()) {
            Set<String> updatedIds = ids.stream().map(RuleJpaMapper::encodeId).collect(Collectors.toSet());
            this.eventPublisher.accept(AdminRuleEvent.updated(updatedIds));
        }
    }

    @Override
    @TransactionRequired
    public AdminRule create(AdminRule rule, InsertPosition position) {
        lockPrioritiesForUpdate();
        if (null != rule.id()) throw new IllegalArgumentException("Rule must have no id");
        findDup(rule).ifPresent(dup -> throwConflict(dup, null));

        if (rule.priority() < 0)
            throw new IllegalArgumentException("Negative priority is not allowed: " + rule.priority());

        PriorityResolver<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> priorityResolver = priorityResolver();
        final long finalPriority = priorityResolver.resolveFinalPriority(rule.priority(), map(position));

        org.geoserver.acl.persistence.jpa.domain.JpaAdminRule entity = modelMapper.toEntity(rule);
        entity.setPriority(finalPriority);

        org.geoserver.acl.persistence.jpa.domain.JpaAdminRule saved;
        try {
            // gotta use saveAndFlush to catch the exception before the method returns and the tx is
            // committed
            saved = jparepo.saveAndFlush(entity);
        } catch (DataIntegrityViolationException e) {
            throw throwConflict(rule, e);
        }
        notifyCollateralUpdates(priorityResolver.getUpdatedIds());
        return modelMapper.toModel(saved);
    }

    private org.geoserver.acl.domain.rules.InsertPosition map(InsertPosition position) {
        switch (position) {
            case FIXED:
                return org.geoserver.acl.domain.rules.InsertPosition.FIXED;
            case FROM_END:
                return org.geoserver.acl.domain.rules.InsertPosition.FROM_END;
            case FROM_START:
                return org.geoserver.acl.domain.rules.InsertPosition.FROM_START;
            default:
                throw new IllegalStateException();
        }
    }

    @Override
    public Optional<AdminRule> findById(@NonNull String id) {
        return jparepo.findById(decodeId(id)).map(modelMapper::toModel);
    }

    @Override
    public int count() {
        return (int) jparepo.count();
    }

    @Override
    public int count(AdminRuleFilter filter) {
        Optional<? extends Predicate> predicate = queryMapper.toPredicate(filter);
        return predicate.map(jparepo::count).map(Long::intValue).orElseGet(this::count);
    }

    @Override
    public Optional<AdminRule> findOneByPriority(long priority) {
        Predicate predicate = QJpaAdminRule.jpaAdminRule.priority.eq(priority);
        try {
            return jparepo.findOne(predicate).map(modelMapper::toModel);
        } catch (IncorrectResultSizeDataAccessException e) {
            throw new IllegalArgumentException("Filter matches more than one AdminRule", e);
        }
    }

    @Override
    public Optional<AdminRule> findFirst(AdminRuleFilter adminRuleFilter) {
        RuleQuery<AdminRuleFilter> query = RuleQuery.of(adminRuleFilter).setLimit(1);
        return this.findAll(query).findFirst();
    }

    @Override
    @TransactionRequired
    public AdminRule save(AdminRule rule) {
        lockPrioritiesForUpdate();
        Objects.requireNonNull(rule.id());
        findDup(rule).ifPresent(dup -> throwConflict(dup, null));

        org.geoserver.acl.persistence.jpa.domain.JpaAdminRule entity = getOrThrowIAE(rule.id());

        PriorityResolver<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> priorityResolver = priorityResolver();
        long finalPriority = priorityResolver.resolvePriorityUpdate(entity.getPriority(), rule.priority());

        modelMapper.updateEntity(entity, rule);
        entity.setPriority(finalPriority);

        try {
            jparepo.flush();
            org.geoserver.acl.persistence.jpa.domain.JpaAdminRule saved = jparepo.saveAndFlush(entity);
            notifyCollateralUpdates(priorityResolver.getUpdatedIds());
            return modelMapper.toModel(saved);
        } catch (DataIntegrityViolationException e) {
            throw throwConflict(rule, e);
        }
    }

    @Override
    public Stream<AdminRule> findAll() {
        return findAll(RuleQuery.of());
    }

    @Override
    @TransactionReadOnly
    public Stream<AdminRule> findAll(@NonNull RuleQuery<AdminRuleFilter> query) {

        Predicate predicate = queryMapper.toPredicate(query);
        final java.util.function.Predicate<? super AdminRule> postFilter = filterByAddress(query.getFilter());

        if (query.getNextId() != null) {
            Long nextId = decodeId(query.getNextId());
            predicate = QJpaAdminRule.jpaAdminRule.id.goe(nextId).and(predicate);
        }

        CloseableIterator<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> iterator =
                queryOrderByPriority(predicate);

        try (Stream<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> stream = stream(iterator)) {
            Stream<AdminRule> rules = stream.map(modelMapper::toModel).filter(postFilter);
            if (null != query.getLimit()) {
                rules = rules.limit(query.getLimit());
            }
            return rules.toList().stream();
        }
    }

    private CloseableIterator<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> queryOrderByPriority(
            Predicate predicate) {

        return new JPAQuery<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule>(em)
                .from(QJpaAdminRule.jpaAdminRule)
                .where(predicate)
                .orderBy(new OrderSpecifier<>(Order.ASC, QJpaAdminRule.jpaAdminRule.priority))
                .iterate();
    }

    private Stream<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> stream(
            CloseableIterator<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> iterator) {
        return StreamSupport.stream(Spliterators.spliteratorUnknownSize(iterator, 0), false)
                .onClose(iterator::close);
    }

    private java.util.function.Predicate<? super AdminRule> filterByAddress(Optional<AdminRuleFilter> filter) {
        if (filter.isEmpty()) return r -> true;

        IPAddressRangeFilter ipFilter = filter.get().getSourceAddress();
        return rule -> ipFilter.test(rule.identifier().addressRange());
    }

    @Override
    @TransactionReadOnly
    public Stream<AdminRule> findAll(@NonNull Listing listing) {
        Integer limit = listing.limit();
        if (limit != null && limit == 0) {
            return Stream.empty();
        }
        CloseableIterator<JpaAdminRule> iterator = listingQuery(listing).iterate();
        try (Stream<JpaAdminRule> stream = stream(iterator)) {
            return stream.map(modelMapper::toModel).toList().stream();
        }
    }

    @Override
    public int count(@NonNull List<String> tokens) {
        Predicate predicate = ListingQuery.anyTokenIn(tokens, searchedColumns());
        return Math.toIntExact(jparepo.count(predicate));
    }

    private JPAQuery<JpaAdminRule> listingQuery(Listing listing) {
        Predicate predicate = ListingQuery.anyTokenIn(listing.tokens(), searchedColumns());
        OrderSpecifier<Long> byPriority = QJpaAdminRule.jpaAdminRule.priority.asc();

        JPAQuery<JpaAdminRule> query = new JPAQuery<JpaAdminRule>(em).from(QJpaAdminRule.jpaAdminRule);
        query.where(predicate).orderBy(byPriority).offset(listing.offset());
        Integer limit = listing.limit();
        if (limit != null) {
            query.limit(limit);
        }
        return query;
    }

    // The columns searched by AdminRuleSearch.matches
    private static List<StringExpression> searchedColumns() {
        QJpaAdminRuleIdentifier identifier = QJpaAdminRule.jpaAdminRule.identifier;
        StringExpression access = QJpaAdminRule.jpaAdminRule.access.stringValue();
        return List.of(identifier.username, identifier.rolename, identifier.workspace, access);
    }

    @Override
    @TransactionRequired
    public int shiftPriority(long priorityStart, long offset) {
        lockPrioritiesForUpdate();
        Set<Long> shiftedIds = jparepo.streamIdsByShiftPriority(priorityStart).collect(Collectors.toSet());
        if (shiftedIds.isEmpty()) {
            return -1;
        }
        int affectedCount = jparepo.shiftPriority(priorityStart, offset);
        notifyCollateralUpdates(shiftedIds);
        return affectedCount > 0 ? affectedCount : -1;
    }

    @Override
    @TransactionRequired
    public void swap(@NonNull String id1, @NonNull String id2) {
        lockPrioritiesForUpdate();
        org.geoserver.acl.persistence.jpa.domain.JpaAdminRule rule1 = getOrThrowIAE(id1);
        org.geoserver.acl.persistence.jpa.domain.JpaAdminRule rule2 = getOrThrowIAE(id2);

        jparepo.swapPriorities(rule1.getId(), rule1.getPriority(), rule2.getId(), rule2.getPriority());
    }

    @Override
    @TransactionRequired
    public boolean deleteById(@NonNull String id) {
        return 1 == jparepo.deleteById(decodeId(id).longValue());
    }

    @Override
    @TransactionRequired
    public int deleteAll() {
        int count = count();
        jparepo.deleteAll();
        return count;
    }

    private org.geoserver.acl.persistence.jpa.domain.JpaAdminRule getOrThrowIAE(@NonNull String ruleId) {
        Long id = decodeId(ruleId);
        return jparepo.findById(id)
                .orElseThrow(() -> new AdminRuleNotFoundException("AdminRule " + ruleId + " does not exist"));
    }

    private Optional<AdminRule> findDup(AdminRule rule) {

        final Long id = decodeId(rule.id());
        final JpaAdminRuleIdentifier identifier = modelMapper.toEntity(rule.identifier());

        List<org.geoserver.acl.persistence.jpa.domain.JpaAdminRule> matches;
        matches = jparepo.findAllByIdentifier(identifier);

        return matches.stream().filter(r -> !r.getId().equals(id)).findFirst().map(modelMapper::toModel);
    }

    private AdminRuleIdentifierConflictException throwConflict(AdminRule rule, DataIntegrityViolationException e) {
        throw new AdminRuleIdentifierConflictException(
                "An AdminRule with the same identifier already exists: " + rule.toShortString(), e);
    }
}
