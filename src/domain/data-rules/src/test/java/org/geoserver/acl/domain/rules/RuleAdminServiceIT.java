/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.rules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geoserver.acl.domain.rules.InsertPosition.FROM_END;
import static org.geoserver.acl.domain.rules.InsertPosition.FROM_START;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.assertj.core.api.AbstractObjectAssert;
import org.geolatte.geom.MultiPolygon;
import org.geolatte.geom.codec.Wkt;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.filter.predicate.SpecialFilterType;
import org.geoserver.acl.domain.listing.Listing;
import org.geoserver.acl.domain.rules.LayerAttribute.AccessType;
import org.geoserver.acl.domain.rules.LayerDetails.LayerType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;

@SuppressWarnings("java:S5786")
public class RuleAdminServiceIT {

    protected RuleAdminService ruleAdminService;

    private Rule listed1;
    private Rule listed2;
    private Rule listed3;
    private Rule listed4;
    private Rule listed5;
    private Rule listed6;

    @BeforeEach
    protected void setUp() {
        this.ruleAdminService = getRuleAdminService();
    }

    protected RuleAdminService getRuleAdminService() {
        return new RuleAdminServiceImpl(new MemoryRuleRepository());
    }

    @Test
    void testCreateRule(TestInfo testInfo) {
        Rule insert = Rule.allow().withPriority(1).withWorkspace(testInfo.getDisplayName());
        Rule rule = ruleAdminService.insert(insert);
        assertThat(rule).isNotNull();
        assertThat(rule.id()).isNotNull();
        assertThat(rule).isNotEqualTo(insert);
        assertThat(rule.withId(null)).isEqualTo(insert);
    }

    @Test
    void testCreateRule_duplicate_identifier(TestInfo testInfo) {
        Rule insert = Rule.allow().withPriority(1).withWorkspace(testInfo.getDisplayName());
        Rule created = ruleAdminService.insert(insert);
        assertThat(created.withId(null)).isEqualTo(insert);

        RuleIdentifierConflictException expected =
                assertThrows(RuleIdentifierConflictException.class, () -> ruleAdminService.insert(insert));
        assertThat(expected.getMessage()).contains("A Rule with the same identifier already exists");
    }

    @Test
    void testCreateRule_insertPosition_Fixed_No_Shifts_Required() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withPriority(10).withLayer("L1"));
        assertThat(r1.priority()).isEqualTo(10);

        Rule r2 = ruleAdminService.insert(Rule.allow().withPriority(20).withLayer("L2"));
        assertThat(r2.priority()).isEqualTo(20);

        Rule r3 = ruleAdminService.insert(Rule.allow().withPriority(15).withLayer("L3"));
        assertThat(r3.priority()).isEqualTo(15);

        assertThat(ruleAdminService.getAll()).isEqualTo(List.of(r1, r3, r2));
    }

    @Test
    void testCreateRule_insertPosition_Fixed() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withLayer("L1"));
        assertThat(r1.priority()).isEqualTo(1);

        Rule r2 = ruleAdminService.insert(Rule.allow().withLayer("L2"));
        assertThat(r2.priority()).isEqualTo(2);

        Rule r3 = ruleAdminService.insert(Rule.allow().withLayer("L3"));
        assertThat(r3.priority()).isEqualTo(3);

        // create another with priority 2, should displace r2 and r3
        Rule r4 = ruleAdminService.insert(Rule.allow().withLayer("L4").withPriority(2));
        assertThat(r4.priority()).isEqualTo(2);

        Rule r2Displaced = ruleAdminService.getRuleByPriority(3).orElseThrow();
        assertThat(r2Displaced.id()).isEqualTo(r2.id());
        assertThat(r2Displaced.identifier()).isEqualTo(r2.identifier());

        Rule r3Displaced = ruleAdminService.getRuleByPriority(4).orElseThrow();
        assertThat(r3Displaced.id()).isEqualTo(r3.id());
        assertThat(r3Displaced.identifier()).isEqualTo(r3.identifier());
    }

    @Test
    void testCreateRule_insertPosition_FromStart() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withPriority(10).withLayer("L1"), FROM_START);
        assertThat(r1.priority())
                .as("With an empty repo, should have assigned priority 1")
                .isEqualTo(1);

        Rule r2 = ruleAdminService.insert(Rule.deny().withLayer("L2"), FROM_START);
        assertThat(r2.priority())
                .as("With requested position == 0, should have assigned priority 1")
                .isEqualTo(1);

        assertThat(ruleAdminService.get(r1.id()).orElseThrow().priority())
                .as("R1 shoud have been displaced")
                .isEqualTo(2);

        Rule r3 = ruleAdminService.insert(Rule.limit().withPriority(2).withLayer("L3"), FROM_START);
        assertThat(r3.priority()).isEqualTo(2);
        assertThat(ruleAdminService.get(r1.id()).orElseThrow().priority())
                .as("R1 shoud have been displaced")
                .isEqualTo(3);
        assertThat(ruleAdminService.get(r2.id()).orElseThrow().priority())
                .as("r2 shoud have NOT been displaced")
                .isEqualTo(1);

        Rule r4 = ruleAdminService.insert(Rule.limit().withPriority(20).withLayer("L4"), FROM_START);
        assertThat(r4.priority())
                .as("r4 should have been assigned 1 + max(priority)")
                .isEqualTo(4);
    }

    @Test
    void testCreateRule_insertPosition_FromEnd() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withPriority(10).withLayer("L1"), FROM_END);
        assertThat(r1.priority())
                .as("With an empty repo, should have assigned priority 1")
                .isEqualTo(1);

        Rule r2 = ruleAdminService.insert(Rule.deny().withLayer("L2"), FROM_END);
        assertThat(r2.priority())
                .as("With requested position == 0, should have assigned 1 + max(priority)")
                .isEqualTo(2);

        Rule r3 = ruleAdminService.insert(Rule.limit().withPriority(1).withLayer("L3"), FROM_END);
        assertThat(r3.priority())
                .as("With requested position == 1, should have assigned max(priority) - 1")
                .isEqualTo(2);

        assertThat(ruleAdminService.get(r2.id()).orElseThrow().priority())
                .as("r2 shoud have been displaced")
                .isEqualTo(3);

        Rule r4 = ruleAdminService.insert(Rule.limit().withPriority(2).withLayer("L4"), FROM_END);
        assertThat(r4.priority())
                .as("With requested position == 2, should have assigned max(priority) - 2")
                .isEqualTo(2);

        assertThat(ruleAdminService.get(r3.id()).orElseThrow().priority())
                .as("r3 shoud have been displaced")
                .isEqualTo(3);
        assertThat(ruleAdminService.get(r2.id()).orElseThrow().priority())
                .as("r2 shoud have been displaced")
                .isEqualTo(4);

        Rule r5 = ruleAdminService.insert(Rule.limit().withPriority(20).withLayer("L5"), FROM_END);
        assertThat(r5.priority())
                .as("With requested position == 20, should have assigned min(priority)")
                .isEqualTo(1);

        assertThat(ruleAdminService.getAll())
                .as("Underflow priority index should result in priority 1 and displaced alll others")
                .isEqualTo(List.of(
                        r5.withPriority(1),
                        r1.withPriority(2),
                        r4.withPriority(3),
                        r3.withPriority(4),
                        r2.withPriority(5)));
    }

    @Test
    void testDeleteAll() {
        ruleAdminService.insert(Rule.allow().withPriority(10).withLayer("L1"));
        ruleAdminService.insert(Rule.limit().withPriority(11).withLayer("L2").withRuleLimits(sampleLimits()));

        Rule r3 = ruleAdminService.insert(Rule.allow().withPriority(12).withLayer("L2"));
        ruleAdminService.setLayerDetails(r3.id(), sampleDetails(0));
        ruleAdminService.setAllowedStyles(r3.id(), Set.of("style1", "style2", "style3"));

        final int expected = 3;
        assertThat(ruleAdminService.count()).isEqualTo(expected);

        int ret = ruleAdminService.deleteAll();
        assertThat(ret).isEqualTo(expected);
        assertThat(ruleAdminService.deleteAll()).isZero();

        assertThat(ruleAdminService.getAll()).isEmpty();
    }

    @Test
    void testDeleteRuleById() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withPriority(10).withLayer("L1"));
        Rule r2 = ruleAdminService.insert(Rule.allow().withPriority(11).withLayer("L2"));

        assertThat(ruleAdminService.delete(r1.id())).isTrue();
        assertThat(ruleAdminService.delete(r1.id())).isFalse();
        assertThat(ruleAdminService.getAll()).isEqualTo(List.of(r2));

        assertThat(ruleAdminService.delete(r2.id())).isTrue();
        assertThat(ruleAdminService.delete(r2.id())).isFalse();
        assertThat(ruleAdminService.getAll()).isEmpty();
    }

    @Test
    void testDeleteRuleWithLayerDetails() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l1"));
        Rule r2 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l2"));

        ruleAdminService.setLayerDetails(r1.id(), sampleDetails(1));
        ruleAdminService.setLayerDetails(r2.id(), sampleDetails(2));

        assertThat(ruleAdminService.getLayerDetails(r1)).isPresent();
        assertThat(ruleAdminService.getLayerDetails(r2)).isPresent();

        assertThat(ruleAdminService.delete(r1.id())).isTrue();
        assertThat(ruleAdminService.delete(r1.id())).isFalse();
        assertThat(ruleAdminService.getAll()).isEqualTo(List.of(r2));

        assertThat(ruleAdminService.delete(r2.id())).isTrue();
        assertThat(ruleAdminService.delete(r2.id())).isFalse();

        assertThrows(RuleNotFoundException.class, () -> ruleAdminService.getLayerDetails(r1));
        assertThrows(RuleNotFoundException.class, () -> ruleAdminService.getLayerDetails(r2));
    }

    @Test
    void testGetAll() {
        assertThat(ruleAdminService.getAll()).isNotNull().isEmpty();
        Rule r1 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l1"));
        Rule r2 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l2"));

        final LayerDetails details1 = sampleDetails(1);
        final LayerDetails details2 = sampleDetails(2);
        ruleAdminService.setLayerDetails(r1.id(), details1);
        ruleAdminService.setLayerDetails(r2.id(), details2);

        List<Rule> expected = List.of(r1, r2);
        List<Rule> actual = ruleAdminService.getAll().toList();
        assertThat(actual).isEqualTo(expected);
    }

    @Test
    void testGetAll_and_GetList_paginated() {
        assertThat(ruleAdminService.getAll()).isNotNull().isEmpty();

        final List<Rule> all = new ArrayList<>();
        IntStream.range(0, 250).forEach(i -> {
            all.add(addOneForLayer(i));
            assertThat(ruleAdminService.getAll()).isEqualTo(all);
        });

        final int pageSize = 25;
        final int maxPages = all.size() / pageSize;
        RuleQuery<RuleFilter> query = RuleQuery.of();
        query.setLimit(1 + pageSize);
        String nextCursorId = null;
        for (int page = 0; page < maxPages; page++) {
            query.setNextId(nextCursorId);
            List<Rule> result = ruleAdminService.getAll(query).toList();
            if (result.size() > pageSize) {
                assertThat(result).hasSize(1 + pageSize);
                nextCursorId = result.get(pageSize).id();
                result = result.subList(0, pageSize);
            }

            int fromIndex = page * pageSize;
            List<Rule> expected = all.subList(fromIndex, pageSize + fromIndex);
            assertThat(result).isEqualTo(expected);
        }
    }

    @Test
    void testQueryRules() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l1"));
        Rule r2 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l2"));
        Rule r3 = ruleAdminService.insert(Rule.allow().withWorkspace("ws2").withLayer("l1"));
        Rule rCatchAll = ruleAdminService.insert(Rule.allow());

        assertThat(query(RuleFilter.any())).containsExactly(r1, r2, r3, rCatchAll);

        RuleFilter byWs1 = new RuleFilter(SpecialFilterType.ANY).setWorkspace("ws1");
        assertThat(query(byWs1))
                .as("default includeDefault=true: matches ws1 plus catch-all (workspace=null)")
                .containsExactly(r1, r2, rCatchAll);

        RuleFilter byWs1Strict = new RuleFilter(SpecialFilterType.ANY).setWorkspace("ws1");
        byWs1Strict.getWorkspace().setIncludeDefault(false);
        assertThat(query(byWs1Strict))
                .as("includeDefault=false: only exact workspace matches")
                .containsExactly(r1, r2);

        RuleFilter byWs1AndL1 =
                new RuleFilter(SpecialFilterType.ANY).setWorkspace("ws1").setLayer("l1");
        assertThat(query(byWs1AndL1))
                .as("workspace AND layer, both including default")
                .containsExactly(r1, rCatchAll);

        RuleFilter unmatched = new RuleFilter(SpecialFilterType.ANY).setWorkspace("nope");
        unmatched.getWorkspace().setIncludeDefault(false);
        assertThat(query(unmatched)).isEmpty();
    }

    // Rules keep the case of their subfield, a WPS process name chosen in the GeoServer UI
    @Test
    void subfieldMatchIgnoresCase() {
        Rule buffer = ruleAdminService.insert(Rule.deny().withPriority(1).withSubfield("JTS:buffer"));
        Rule area = ruleAdminService.insert(Rule.deny().withPriority(2).withSubfield("JTS:AREA"));

        RuleFilter byBuffer = new RuleFilter(SpecialFilterType.ANY).setSubfield("jts:Buffer");
        RuleFilter byArea = new RuleFilter(SpecialFilterType.ANY).setSubfield("JTS:area");

        assertThat(query(byBuffer)).containsExactly(buffer);
        assertThat(query(byArea)).containsExactly(area);
        Rule stored = ruleAdminService.get(buffer.id()).orElseThrow();
        assertThat(stored.identifier().subfield()).isEqualTo("JTS:buffer");
    }

    private List<Rule> query(RuleFilter filter) {
        return ruleAdminService.getAll(RuleQuery.of(filter)).toList();
    }

    @Test
    void testGetRuleById() {
        assertThrows(NullPointerException.class, () -> ruleAdminService.get(null));

        RuleLimits limits = sampleLimits();

        Rule r1 = ruleAdminService.insert(
                Rule.limit().withRuleLimits(limits).withWorkspace("ws").withLayer("l1"));
        Rule r2 = ruleAdminService.insert(Rule.allow().withWorkspace("ws").withLayer("l1"));
        Rule r3 = ruleAdminService.insert(Rule.deny());

        assertGet(r1).isEqualTo(r1);
        assertGet(r2).isEqualTo(r2);
        assertGet(r3).isEqualTo(r3);

        assertThat(ruleAdminService.get("abcd")).isEmpty();
    }

    @Test
    void testFindOneRuleByPriority() {
        assertThat(ruleAdminService.getRuleByPriority(1)).isEmpty();

        RuleLimits limits = sampleLimits();
        Rule r1 = ruleAdminService.insert(Rule.limit()
                .withPriority(1_000)
                .withRuleLimits(limits)
                .withWorkspace("ws")
                .withLayer("l1"));

        Rule r2 = ruleAdminService.insert(
                Rule.allow().withPriority(1_000_1).withWorkspace("ws").withLayer("l1"));

        Rule r3 = ruleAdminService.insert(Rule.deny().withPriority(1_000_000));

        assertThat(ruleAdminService.getRuleByPriority(1_000)).isPresent().get().isEqualTo(r1);
        assertThat(ruleAdminService.getRuleByPriority(1_000_1))
                .isPresent()
                .get()
                .isEqualTo(r2);
        assertThat(ruleAdminService.getRuleByPriority(1_000_000))
                .isPresent()
                .get()
                .isEqualTo(r3);

        assertThat(ruleAdminService.getRuleByPriority(1)).isEmpty();
    }

    @Test
    void testCountAllRules() {
        IntStream.range(0, 10).forEach(i -> {
            assertThat(ruleAdminService.count()).isEqualTo(i);
            addOneForLayer(i);
        });
    }

    private Rule addOneForLayer(int i) {
        return ruleAdminService.insert(Rule.limit().withWorkspace("ws").withLayer("l_" + i));
    }

    @Test
    void testCountRules_Filter() {
        ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l1"));
        ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l2"));
        ruleAdminService.insert(Rule.allow().withWorkspace("ws2").withLayer("l1"));
        ruleAdminService.insert(Rule.allow()); // catch-all (no workspace, no layer)

        assertThat(ruleAdminService.count(RuleFilter.any())).isEqualTo(4);

        RuleFilter byWs1 = new RuleFilter(SpecialFilterType.ANY).setWorkspace("ws1");
        assertThat(ruleAdminService.count(byWs1))
                .as("default includeDefault=true: matches ws1 plus catch-all")
                .isEqualTo(3);

        RuleFilter byWs1Strict = new RuleFilter(SpecialFilterType.ANY).setWorkspace("ws1");
        byWs1Strict.getWorkspace().setIncludeDefault(false);
        assertThat(ruleAdminService.count(byWs1Strict))
                .as("includeDefault=false: only exact workspace matches")
                .isEqualTo(2);

        RuleFilter byWs1AndL1 =
                new RuleFilter(SpecialFilterType.ANY).setWorkspace("ws1").setLayer("l1");
        assertThat(ruleAdminService.count(byWs1AndL1))
                .as("workspace AND layer, both including default")
                .isEqualTo(2);

        RuleFilter unmatched = new RuleFilter(SpecialFilterType.ANY).setWorkspace("nope");
        unmatched.getWorkspace().setIncludeDefault(false);
        assertThat(ruleAdminService.count(unmatched)).isZero();
    }

    @Test
    void testSetRuleAllowedStyles_preconditions() {
        Rule r1 = addOneForLayer(1);
        Rule r2 = addOneForLayer(2);

        assertThat(ruleAdminService.getAllowedStyles(r1.id())).isEmpty();
        assertThat(ruleAdminService.getAllowedStyles(r2.id())).isEmpty();

        final Set<String> styles = Set.of("style1", "style2");

        final Class<IllegalArgumentException> expectedType = IllegalArgumentException.class;
        IllegalArgumentException ex;

        ex = assertThrows(expectedType, () -> ruleAdminService.setAllowedStyles("blahblahblah", styles));
        assertThat(ex.getMessage()).contains("Invalid id");

        final String id = r2.id();
        ruleAdminService.delete(id);

        ex = assertThrows(RuleNotFoundException.class, () -> ruleAdminService.setAllowedStyles(id, styles));
        assertThat(ex.getMessage()).contains("Rule " + id + " does not exist");

        Rule ruleWithNoLayer = ruleAdminService.insert(Rule.deny());
        ex = assertThrows(expectedType, () -> ruleAdminService.setAllowedStyles(ruleWithNoLayer.id(), styles));
        assertThat(ex.getMessage()).contains("Rule has no layer, can't set allowed styles");
    }

    @Test
    void testSetGetRuleAllowedStyles() {
        Rule r1 = addOneForLayer(1);
        Rule r2 = addOneForLayer(2);

        String r1Id = r1.id();

        assertThat(ruleAdminService.getAllowedStyles(r1.id())).isEmpty();
        assertThat(ruleAdminService.getAllowedStyles(r2.id())).isEmpty();

        final Set<String> styles = Set.of("style1", "style2");
        String reason = assertThrows(
                        IllegalArgumentException.class, () -> ruleAdminService.setAllowedStyles(r1Id, styles))
                .getMessage();
        assertThat(reason).contains("Rule has no details associated");

        r1 = ruleAdminService.update(r1.withAccess(GrantType.ALLOW));
        ruleAdminService.setLayerDetails(
                r1Id,
                LayerDetails.builder().spatialFilterType(SpatialFilterType.CLIP).build());

        ruleAdminService.setAllowedStyles(r1Id, styles);

        assertThat(ruleAdminService.getAllowedStyles(r1.id())).isEqualTo(styles);
        assertThat(ruleAdminService.getAllowedStyles(r2.id())).isEmpty();

        ruleAdminService.setAllowedStyles(r1.id(), null);
        assertThat(ruleAdminService.getAllowedStyles(r1.id())).isEmpty();
        assertThat(ruleAdminService.getAllowedStyles(r2.id())).isEmpty();
    }

    @Test
    void testSetLayerDetails_preconditions() {
        Rule limit = ruleAdminService.insert(Rule.limit());
        Rule deny = ruleAdminService.insert(Rule.deny());

        LayerDetails details1 = sampleDetails(1);

        final Class<IllegalArgumentException> expectedType = IllegalArgumentException.class;

        IllegalArgumentException ex;
        ex = assertThrows(expectedType, () -> ruleAdminService.setLayerDetails("blahblahblah", details1));
        assertThat(ex.getMessage()).contains("Invalid id");

        ex = assertThrows(expectedType, () -> ruleAdminService.setLayerDetails(limit.id(), details1));
        assertThat(ex.getMessage()).contains("Rule is not of ALLOW type");

        ex = assertThrows(expectedType, () -> ruleAdminService.setLayerDetails(deny.id(), details1));
        assertThat(ex.getMessage()).contains("Rule is not of ALLOW type");

        final String id = deny.id();
        ruleAdminService.delete(id);

        ex = assertThrows(RuleNotFoundException.class, () -> ruleAdminService.setLayerDetails(id, details1));
        assertThat(ex.getMessage()).contains("Rule " + id + " does not exist");

        Rule allowWithNoLayer =
                ruleAdminService.insert(Rule.allow().withWorkspace("ws").withLayer(null));
        ex = assertThrows(expectedType, () -> ruleAdminService.setLayerDetails(allowWithNoLayer.id(), details1));
        assertThat(ex.getMessage()).contains("Rule does not refer to a fixed layer");
    }

    @Test
    void testSetGetLayerDetails() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l1"));
        Rule r2 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l2"));

        final LayerDetails details1 = sampleDetails(1);
        final LayerDetails details2 = sampleDetails(2);

        assertThat(ruleAdminService.getLayerDetails(r1)).isEmpty();
        assertThat(ruleAdminService.getLayerDetails(r1.id())).isEmpty();
        assertThat(ruleAdminService.getLayerDetails(r2)).isEmpty();
        assertThat(ruleAdminService.getLayerDetails(r2.id())).isEmpty();

        ruleAdminService.setLayerDetails(r1.id(), details1);
        assertThat(ruleAdminService.getLayerDetails(r1)).isPresent().get().isEqualTo(details1);

        ruleAdminService.setLayerDetails(r2.id(), details2);
        assertThat(ruleAdminService.getLayerDetails(r2)).isPresent().get().isEqualTo(details2);

        ruleAdminService.setLayerDetails(r1.id(), null);
        assertThat(ruleAdminService.getLayerDetails(r1)).isEmpty();
        assertThat(ruleAdminService.getLayerDetails(r2)).isPresent().get().isEqualTo(details2);

        ruleAdminService.setLayerDetails(r2.id(), null);
        assertThat(ruleAdminService.getLayerDetails(r2)).isEmpty();
    }

    @Test
    void testUpdateRuleById_allows_several_limit_rules() {
        Rule r1 = ruleAdminService.insert(Rule.limit().withWorkspace("ws1").withLayer("l1"));
        Rule r2 = ruleAdminService.insert(Rule.limit().withWorkspace("ws1").withLayer("l2"));
        assertThat(r1.id()).isNotSameAs(r2.id());

        r1 = r1.withRuleLimits(sampleLimits());

        assertThat(ruleAdminService.update(r1)).isEqualTo(r1);

        Rule r2WithDupIdentifier = r2.withLayer("l1");
        assertThat(r2WithDupIdentifier.identifier()).isEqualTo(r1.identifier());

        Rule updated = ruleAdminService.update(r2WithDupIdentifier);
        assertThat(updated).isEqualTo(r2WithDupIdentifier);

        final Rule deleted = r2;
        assertTrue(ruleAdminService.delete(deleted.id()));
        String msg = assertThrows(RuleNotFoundException.class, () -> ruleAdminService.update(deleted))
                .getMessage();
        assertThat(msg).contains("Rule " + deleted.id() + " does not exist");
    }

    @Test
    void testUpdateRuleById_fails_with_non_limit_duplicate_identifier() {
        Rule limit1 = ruleAdminService.insert(Rule.limit().withWorkspace("ws1").withLayer("l1"));
        Rule limit2 = ruleAdminService.insert(Rule.limit().withWorkspace("ws1").withLayer("l2"));
        Rule allow = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l2"));
        Rule deny = ruleAdminService.insert(Rule.deny().withWorkspace("ws1").withLayer("l2"));

        // this is allowed
        Rule allowToLimit = allow.withAccess(GrantType.LIMIT);
        assertThat(ruleAdminService.update(allowToLimit)).isEqualTo(allowToLimit);
        assertThat(ruleAdminService.getAll()).isEqualTo(List.of(limit1, limit2, allowToLimit, deny));
        // revert
        ruleAdminService.update(allowToLimit.withAccess(GrantType.ALLOW));

        final List<Rule> expected = List.of(limit1, limit2, allow, deny);
        assertThat(ruleAdminService.getAll()).isEqualTo(expected);

        // this is not, there's another deny with the same exact coordinates
        Rule allowToDeny = allow.withAccess(GrantType.DENY);
        String ex;
        ex = assertThrows(RuleIdentifierConflictException.class, () -> ruleAdminService.update(allowToDeny))
                .getMessage();
        assertThat(ex).contains("A Rule with the same identifier already exists");
        assertThat(ruleAdminService.getAll()).as("Nothing should have changed").isEqualTo(expected);

        // same thing the other way around
        Rule denyToAllow = deny.withAccess(GrantType.ALLOW);
        ex = assertThrows(RuleIdentifierConflictException.class, () -> ruleAdminService.update(denyToAllow))
                .getMessage();
        assertThat(ex).contains("A Rule with the same identifier already exists");
        assertThat(ruleAdminService.getAll()).as("Nothing should have changed").isEqualTo(expected);
    }

    @Test
    void testUpdateRuleById_shifts_other_priorities_if_needed() {
        Rule r1 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l1"));
        Rule r2 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l2"));
        Rule r3 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l3"));
        Rule r4 = ruleAdminService.insert(Rule.allow().withWorkspace("ws1").withLayer("l4"));
        assertEquals(1, r1.priority());
        assertEquals(2, r2.priority());
        assertEquals(3, r3.priority());
        assertEquals(4, r4.priority());

        // moving r2 one slot up, should only swap with r1, ending in
        // r2(1),r1(2),r3(3),r4(4)
        r2 = r2.withPriority(1);
        assertThat(ruleAdminService.update(r2)).isEqualTo(r2);

        assertGet(r1).as("r1 should have been displaced to priority 2").isEqualTo(r1.withPriority(2));

        assertGet(r3).as("r3 should have kept priority 3").isEqualTo(r3);

        assertGet(r4).as("r4 should have kept priority 4").isEqualTo(r4);

        // moving r3 three slots up, should shift r1 and r2 only, ending in
        // r3(1),r2(2),r1(3),r4(4)
        r3 = r3.withPriority(1);
        r2 = r2.withPriority(2);
        r1 = r1.withPriority(3);
        assertThat(ruleAdminService.update(r3)).isEqualTo(r3);

        assertGet(r2).as("r2 should have been displaced to priority 2").isEqualTo(r2);

        assertGet(r1).as("r1 should have been displaced to priority 3").isEqualTo(r1.withPriority(3));

        assertGet(r4).as("r4 should have kept priority 4").isEqualTo(r4);

        // moving r3 two slots down, should shift r1 and r4
        // from: r3(1),r2(2),r1(3),r4(4)
        // to:         r2(2),r3(3),r1(4),r4(5)
        r2 = r2.withPriority(2);
        r3 = r3.withPriority(3);
        r1 = r1.withPriority(4);
        r4 = r4.withPriority(5);
        assertThat(ruleAdminService.update(r3)).isEqualTo(r3);

        assertGet(r2).as("r2 should have kept priority 2").isEqualTo(r2);

        assertGet(r1).as("r1 should have been displaced to priority 4").isEqualTo(r1);

        assertGet(r4).as("r4 should have been displaced to priority 5").isEqualTo(r4.withPriority(5));
    }

    @Test
    @SuppressWarnings("java:S5778")
    void testSetLimits() {
        final RuleLimits limits = sampleLimits();

        Rule limit = ruleAdminService.insert(Rule.limit());
        Rule allow = ruleAdminService.insert(Rule.allow());
        Rule deny = ruleAdminService.insert(Rule.deny());

        // no failure if setting limits to null on a non-limit rule
        ruleAdminService.setLimits(allow.id(), null);
        ruleAdminService.setLimits(deny.id(), null);
        assertGet(allow).isEqualTo(allow);
        assertGet(deny).isEqualTo(deny);

        // expected failure if setting limits to a non-limit rule
        IllegalArgumentException ex;
        ex = assertThrows(IllegalArgumentException.class, () -> ruleAdminService.setLimits(allow.id(), limits));
        assertThat(ex.getMessage()).contains("Rule is not of LIMIT type");

        ex = assertThrows(IllegalArgumentException.class, () -> ruleAdminService.setLimits(deny.id(), limits));
        assertThat(ex.getMessage()).contains("Rule is not of LIMIT type");

        ruleAdminService.delete(deny.id());
        ex = assertThrows(RuleNotFoundException.class, () -> ruleAdminService.setLimits(deny.id(), limits));
        assertThat(ex.getMessage()).contains("Rule " + deny.id() + " does not exist");

        ruleAdminService.setLimits(limit.id(), limits);
        assertGet(limit).isEqualTo(limit.withRuleLimits(limits));

        ruleAdminService.setLimits(limit.id(), null);
        assertGet(limit).isEqualTo(limit.withRuleLimits(null));
    }

    @Test
    void testShiftRulesByPriority() {
        Rule r1 = addOneForLayer(1);
        Rule r2 = addOneForLayer(2);
        Rule r3 = addOneForLayer(3);
        Rule r4 = addOneForLayer(4);
        Rule r5 = addOneForLayer(5);
        assertThat(ruleAdminService.count()).isEqualTo(5);

        assertThat(ruleAdminService.shift(1, 10)).isEqualTo(5);
        List<Rule> expected = List.of(r1, r2, r3, r4, r5);
        assertPriorities(expected, List.of(11, 12, 13, 14, 15));

        assertThat(ruleAdminService.shift(13, 5)).isEqualTo(3);
        assertPriorities(expected, List.of(11, 12, 18, 19, 20));

        assertThat(ruleAdminService.shift(20, 1)).isEqualTo(1);
        assertPriorities(expected, List.of(11, 12, 18, 19, 21));

        assertThat(ruleAdminService.shift(22, 1)).isEqualTo(-1);

        String msg = assertThrows(IllegalArgumentException.class, () -> ruleAdminService.shift(1, -1))
                .getMessage();
        assertThat(msg).contains("Positive offset required");
    }

    private void assertPriorities(List<Rule> expectedOrder, List<Integer> expectedPriorities) {
        assertThat(expectedOrder).as("mismatch in expectations").hasSize(expectedPriorities.size());
        List<Rule> all = ruleAdminService.getAll().toList();
        assertThat(all).hasSize(expectedPriorities.size());

        for (int i = 0; i < expectedOrder.size(); i++) {
            int p = expectedPriorities.get(i);
            Rule expected = expectedOrder.get(i).withPriority(p);
            Rule actual = all.get(i);
            assertThat(actual).isEqualTo(expected);
        }
    }

    @Test
    @SuppressWarnings("java:S5778")
    void testSwapPriority() {
        Rule r1 = addOneForLayer(1);
        Rule r2 = addOneForLayer(2);
        Rule r3 = addOneForLayer(3);
        Rule r4 = addOneForLayer(4);
        Rule r5 = addOneForLayer(5);
        Rule deleted = addOneForLayer(6);
        ruleAdminService.delete(deleted.id());

        String reason = assertThrows(
                        RuleNotFoundException.class, () -> ruleAdminService.swapPriority(deleted.id(), r1.id()))
                .getMessage();
        assertThat(reason).contains("Rule " + deleted.id() + " does not exist");
        reason = assertThrows(RuleNotFoundException.class, () -> ruleAdminService.swapPriority(r1.id(), deleted.id()))
                .getMessage();
        assertThat(reason).contains("Rule " + deleted.id() + " does not exist");

        final List<Integer> expectedPriorities = List.of(1, 2, 3, 4, 5);
        assertPriorities(List.of(r1, r2, r3, r4, r5), expectedPriorities);

        ruleAdminService.swapPriority(r1.id(), r5.id());
        assertPriorities(List.of(r5, r2, r3, r4, r1), expectedPriorities);

        ruleAdminService.swapPriority(r3.id(), r2.id());
        assertPriorities(List.of(r5, r3, r2, r4, r1), expectedPriorities);
    }

    @Test
    void listsByToken() {
        insertListingRules();
        assertListing(search("cog"), listed5);
    }

    @Test
    void tokenIgnoresCase() {
        insertListingRules();
        assertListing(search("getfeature"), listed4);
        assertListing(search("ALICE"), listed2);
    }

    @Test
    void tokenMatchesInsideValue() {
        insertListingRules();
        assertListing(search("tate"), listed1);
    }

    @Test
    void anyTokenMatches() {
        insertListingRules();
        assertListing(search("roads", "editors"), listed1, listed2);
    }

    @Test
    void tokenMatchesAccess() {
        insertListingRules();
        assertListing(search("deny"), listed2, listed6);
    }

    @Test
    void unsetMatchesNoToken() {
        insertListingRules();
        assertListing(search("*"));
    }

    @Test
    void numbersAreNotSearched() {
        insertListingRules();
        assertListing(search("192"));
        assertListing(search("5"));
    }

    // the SQL wildcards of LIKE are searched as typed
    @Test
    void tokenIsLiteral() {
        insertListingRules();
        Rule underscore = ruleAdminService.insert(Rule.allow().withPriority(7).withLayer("a_b"));
        ruleAdminService.insert(Rule.allow().withPriority(8).withLayer("axb"));
        assertListing(search("_"), underscore);
        assertListing(search("%"));
    }

    @Test
    void pagesByPosition() {
        insertListingRules();
        Listing all = Listing.all();
        assertListing(all.withOffset(0).withLimit(4), listed1, listed2, listed3, listed4);
        assertListing(all.withOffset(4).withLimit(4), listed5, listed6);
        assertListing(all.withOffset(6).withLimit(4));
        assertListing(all.withOffset(2), listed3, listed4, listed5, listed6);
    }

    // the rules go in by descending priority: a listing in insertion order would fail
    @Test
    void matchesFollowPriority() {
        Rule third = ruleAdminService.insert(Rule.allow().withPriority(30).withLayer("roads3"));
        ruleAdminService.insert(Rule.allow().withPriority(25).withLayer("states"));
        Rule second = ruleAdminService.insert(Rule.allow().withPriority(20).withLayer("roads2"));
        Rule first = ruleAdminService.insert(Rule.allow().withPriority(10).withLayer("roads1"));
        assertListing(search("roads"), first, second, third);
        assertListing(search("roads").withOffset(1).withLimit(1), second);
    }

    @Test
    void limitZeroListsNothing() {
        insertListingRules();
        assertListing(search().withLimit(0));
    }

    @Test
    void searchAndPage() {
        insertListingRules();
        Listing listing = search("topp", "sf").withOffset(1).withLimit(2);
        assertListing(listing, listed2, listed3);
    }

    @Test
    void countsMatches() {
        insertListingRules();
        assertThat(ruleAdminService.count(List.of())).isEqualTo(6);
        assertThat(ruleAdminService.count(List.of("topp"))).isEqualTo(2);
        assertThat(ruleAdminService.count(List.of("roads", "editors"))).isEqualTo(2);
        assertThat(ruleAdminService.count(List.of("nomatch"))).isZero();
    }

    @Test
    void tokenCannotHoldSpace() {
        List<String> phrase = List.of("new york");
        Listing all = Listing.all();
        assertThrows(IllegalArgumentException.class, () -> all.withTokens(phrase));
        assertThrows(IllegalArgumentException.class, () -> ruleAdminService.count(phrase));
    }

    private void insertListingRules() {
        listed1 = ruleAdminService.insert(Rule.allow()
                .withPriority(1)
                .withWorkspace("topp")
                .withLayer("states")
                .withRolename("editors"));
        listed2 = ruleAdminService.insert(Rule.deny()
                .withPriority(2)
                .withWorkspace("topp")
                .withLayer("roads")
                .withUsername("alice"));
        listed3 = ruleAdminService.insert(Rule.limit()
                .withPriority(3)
                .withWorkspace("sf")
                .withLayer("archsites")
                .withService("WMS"));
        listed4 = ruleAdminService.insert(Rule.allow()
                .withPriority(4)
                .withWorkspace("sf")
                .withService("WFS")
                .withRequest("GetFeature"));
        listed5 = ruleAdminService.insert(
                Rule.allow().withPriority(5).withLayer("cog").withAddressRange("192.168.1.0/24"));
        listed6 = ruleAdminService.insert(Rule.deny().withPriority(6));
    }

    private Listing search(String... tokens) {
        return Listing.all().withTokens(List.of(tokens));
    }

    private void assertListing(Listing listing, Rule... expected) {
        List<Rule> actual = ruleAdminService.getAll(listing).toList();
        assertThat(actual).containsExactly(expected);
    }

    private AbstractObjectAssert<?, Rule> assertGet(Rule rule) {
        return assertThat(get(rule)).isPresent().get();
    }

    private Optional<Rule> get(Rule r) {
        return get(r.id());
    }

    private Optional<Rule> get(String id) {
        return ruleAdminService.get(id);
    }

    private RuleLimits sampleLimits() {
        return RuleLimits.builder()
                .allowedArea(world())
                .catalogMode(CatalogMode.CHALLENGE)
                .spatialFilterType(SpatialFilterType.CLIP)
                .build();
    }

    private MultiPolygon<?> world() {
        return (MultiPolygon<?>)
                Wkt.fromWkt("SRID=4326;MULTIPOLYGON (((-180 -90, -180 90, 180 90, 180 -90, -180 -90)))");
    }

    private LayerDetails sampleDetails(int i) {
        return LayerDetails.builder()
                .area(world())
                .allowedStyles(Set.of("s-" + i + "-1", "s-" + i + "-2"))
                .attributes(sampleAttributes())
                .catalogMode(CatalogMode.MIXED)
                .cqlFilterRead("intAtt = 1")
                .cqlFilterWrite("stringAtt = 'Foo'")
                .defaultStyle("def_style_" + i)
                .spatialFilterType(SpatialFilterType.CLIP)
                .type(LayerType.VECTOR)
                .build();
    }

    private Set<LayerAttribute> sampleAttributes() {
        LayerAttribute att1 = LayerAttribute.builder()
                .name("intAtt")
                .access(AccessType.READONLY)
                .build();
        LayerAttribute att2 = att1.withName("stringAtt");
        return Set.of(att1, att2);
    }
}
