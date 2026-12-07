/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 *
 * Original from GeoFence 3.6 under GPL 2.0 license
 */

package org.geoserver.acl.authorization.impl;

import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Objects.requireNonNull;
import static org.geoserver.acl.domain.adminrules.AdminGrantType.ADMIN;
import static org.geoserver.acl.domain.adminrules.AdminGrantType.USER;
import static org.geoserver.acl.domain.rules.GrantType.ALLOW;
import static org.geoserver.acl.domain.rules.GrantType.DENY;
import static org.geoserver.acl.domain.rules.GrantType.LIMIT;
import static org.geoserver.acl.domain.rules.SpatialFilterType.CLIP;
import static org.geoserver.acl.domain.rules.SpatialFilterType.INTERSECT;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BinaryOperator;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AccessSummary;
import org.geoserver.acl.authorization.AccessSummaryRequest;
import org.geoserver.acl.authorization.AdminAccessInfo;
import org.geoserver.acl.authorization.AdminAccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.authorization.WorkspaceAccessSummary;
import org.geoserver.acl.domain.adminrules.AdminGrantType;
import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.adminrules.AdminRuleFilter;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.filter.predicate.FilterType;
import org.geoserver.acl.domain.filter.predicate.SpecialFilterType;
import org.geoserver.acl.domain.rules.CatalogMode;
import org.geoserver.acl.domain.rules.GrantType;
import org.geoserver.acl.domain.rules.LayerAttribute;
import org.geoserver.acl.domain.rules.LayerDetails;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.geoserver.acl.domain.rules.RuleFilter;
import org.geoserver.acl.domain.rules.RuleLimits;
import org.geoserver.acl.domain.rules.SpatialFilterType;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.geometry.jts.JTS;
import org.geotools.referencing.CRS;
import org.jspecify.annotations.Nullable;
import org.locationtech.jts.geom.Geometry;

/**
 * Default implementation of {@link AuthorizationService}.
 *
 * <p>Evaluates {@link Rule}s and {@link AdminRule}s from {@link RuleAdminService} and {@link
 * AdminRuleAdminService} to make authorization decisions for GeoServer resource access.
 *
 * <p>Key responsibilities:
 *
 * <ul>
 *   <li>Matching rules against request context (user, roles, IP, service, workspace, layer)
 *   <li>Resolving multiple applicable rules into authorization decisions
 *   <li>Handling spatial restrictions with GeoTools geometry operations and CRS transformations
 *   <li>Managing attribute-level and row-level (CQL) access filters
 *   <li>Determining catalog visibility modes
 * </ul>
 *
 * @author Emanuele Tajariol (etj at geo-solutions.it) (originally as part of GeoFence)
 * @author Gabriel Roldan - Camptocamp
 */
@Slf4j(topic = "org.geoserver.acl.authorization")
@RequiredArgsConstructor
public class AuthorizationServiceImpl implements AuthorizationService {

    private final AdminRuleAdminService adminRuleService;
    private final RuleAdminService ruleService;

    @Override
    public List<Rule> getMatchingRules(@NonNull AccessRequest request) {
        request = request.validate();
        Map<String, List<Rule>> found = getMatchingRulesByRole(request);
        return flatten(found).toList();
    }

    private Stream<Rule> flatten(Map<String, List<Rule>> found) {
        return found.values().stream()
                .flatMap(List::stream)
                .sorted((r1, r2) -> Long.compare(r1.priority(), r2.priority()))
                .distinct();
    }

    @Override
    public AccessInfo getAccessInfo(@NonNull AccessRequest request) {
        request = request.validate();
        Map<String, List<Rule>> groupedRules = getMatchingRulesByRole(request);

        AccessInfo ret = null;

        for (Entry<String, List<Rule>> ruleGroup : groupedRules.entrySet()) {
            List<Rule> rules = ruleGroup.getValue();
            AccessInfo accessInfo = resolveRuleset(rules);
            ret = enlargeAccessInfo(ret, accessInfo);
        }

        if (null == ret) {
            ret = AccessInfo.DENY_ALL;
        }

        List<String> matchingIds = flatten(groupedRules).map(Rule::id).toList();
        ret = ret.withMatchingRules(matchingIds);
        log.debug("Request: {}, response: {}", request, ret);
        return ret;
    }

    @Override
    public AdminAccessInfo getAdminAuthorization(@NonNull AdminAccessRequest request) {
        Optional<AdminRule> adminAuth = getAdminAuth(request);
        boolean adminRigths = isAdminAuth(adminAuth);
        String adminRuleId = adminAuth.map(AdminRule::id).orElse(null);
        return AdminAccessInfo.builder()
                .workspace(request.workspace())
                .admin(adminRigths)
                .matchingAdminRule(adminRuleId)
                .build();
    }

    @Override
    public AccessSummary getUserAccessSummary(AccessSummaryRequest request) {
        String user = request.user();
        Set<String> roles = request.roles();

        Map<String, List<AdminRule>> wsAdminRules = getAdminRulesByWorkspace(user, roles);
        Map<String, List<Rule>> wsRules = getRulesByWorkspace(user, roles);

        Set<String> workspaces = union(wsAdminRules.keySet(), wsRules.keySet());
        Set<String> roleNames = namedRoles(roles);

        List<WorkspaceAccessSummary> summaries = workspaces.stream()
                .map(ws -> conflateViewables(ws, roleNames, wsAdminRules, wsRules))
                .toList();

        return AccessSummary.of(summaries);
    }

    private static Set<String> union(Set<String> s1, Set<String> s2) {
        return Stream.concat(s1.stream(), s2.stream()).collect(Collectors.toSet());
    }

    /**
     * Returns the roles to check one at a time. Returns an empty set if the request uses the {@code *} wildcard to
     * ask for any role.
     */
    private Set<String> namedRoles(Set<String> roles) {
        if (roles.contains("*")) {
            return Set.of();
        }
        return roles;
    }

    private WorkspaceAccessSummary conflateViewables(
            String workspace,
            Set<String> roles,
            Map<String, List<AdminRule>> adminRulesByWorkspace,
            Map<String, List<Rule>> rulesByWorkspace) {

        WorkspaceAccessSummary.Builder builder = WorkspaceAccessSummary.builder();
        builder.workspace(workspace);
        conflateAdminRules(builder, adminRulesByWorkspace.getOrDefault(workspace, List.of()), roles);
        conflateRules(builder, rulesByWorkspace.getOrDefault(workspace, List.of()));
        return builder.build();
    }

    void conflateAdminRules(WorkspaceAccessSummary.Builder builder, List<AdminRule> rules, Set<String> roles) {
        Optional<AdminRule> rule = decidingAdminRule(rules, roles);
        if (rule.isPresent()) {
            AdminGrantType adminAccess = rule.get().access();
            builder.adminAccess(adminAccess);
        }
    }

    void conflateRules(WorkspaceAccessSummary.Builder builder, List<Rule> rules) {

        // LIMIT rules don't provide access level
        Predicate<Rule> notLimitRule = r -> r.identifier().access() != GrantType.LIMIT;
        // reverse priority sort so the most important ones are added the latest and the
        // builder creates the allowed/forbidden sets correctly
        Comparator<Rule> reversePriority = Comparator.comparing(Rule::priority).reversed();

        // add deny rules first, and allow rules after, so allow rules prevail (i.e.
        // their layer names get removed from the summary's "forbidden" list, since this
        // is a summary of somehow visible layers, we give preference to allow rules
        // regardless of the priority
        assert GrantType.ALLOW.compareTo(GrantType.DENY) < 0;
        Comparator<Rule> comparator =
                Comparator.comparing(Rule::access).reversed().thenComparing(reversePriority);

        rules.stream().filter(notLimitRule).sorted(comparator).forEach(r -> {
            GrantType access = r.identifier().access();
            String layer = r.identifier().layer();
            if (null == layer) layer = WorkspaceAccessSummary.ANY;
            switch (access) {
                case ALLOW:
                    builder.addAllowed(layer);
                    break;
                case DENY:
                    {
                        // only add forbidden layers if they're so for all services,
                        // to comply with the "somehow can see" motto of the summary
                        String service = r.identifier().service();
                        if (null == service) {
                            builder.addForbidden(layer);
                        }
                    }
                    break;
                default:
                    throw new IllegalArgumentException();
            }
        });
    }

    Map<String, List<AdminRule>> getAdminRulesByWorkspace(String user, Set<String> roles) {

        // Filter is SpecialFilterType.ANY to return all rules
        AdminRuleFilter filter = new AdminRuleFilter(SpecialFilterType.ANY);
        filter.getUser().setHeuristically(user);
        filter.getRole().setHeuristically(roles);

        Function<AdminRule, String> workspaceMapper =
                workspaceMapper(r -> r.identifier().workspace());
        Comparator<AdminRule> workspaceComparator = workspaceComparator(workspaceMapper);
        RuleQuery<AdminRuleFilter> query = RuleQuery.of(filter);
        BinaryOperator<List<AdminRule>> mergeFunction = mergeFunction();
        try (Stream<AdminRule> all = this.adminRuleService.getAll(query)) {
            return all.sorted(workspaceComparator)
                    .distinct()
                    .collect(Collectors.toMap(workspaceMapper, List::of, mergeFunction));
        }
    }

    Map<String, List<Rule>> getRulesByWorkspace(String user, Set<String> roles) {

        // Filter is SpecialFilterType.ANY to return all rules
        RuleFilter filter = new RuleFilter(SpecialFilterType.ANY);
        filter.getUser().setHeuristically(user);
        filter.getRole().setHeuristically(roles);
        List<Rule> rules = getRulesByRoleIncludeDefault(filter);

        Function<Rule, String> workspaceMapper =
                workspaceMapper(r -> r.identifier().workspace());
        Comparator<Rule> workspaceComparator = workspaceComparator(workspaceMapper);

        Function<Rule, List<Rule>> valueMapper = List::of;
        BinaryOperator<List<Rule>> mergeFunction = mergeFunction();
        return rules.stream()
                .sorted(workspaceComparator)
                .distinct()
                .sorted(Comparator.comparing(Rule::priority))
                .collect(Collectors.toMap(workspaceMapper, valueMapper, mergeFunction));
    }

    private <R> Comparator<R> workspaceComparator(Function<R, String> workspaceMapper) {
        return comparing(workspaceMapper, naturalOrder());
    }

    private <R> Function<R, String> workspaceMapper(Function<R, String> workspaceExtractor) {
        return workspaceExtractor.andThen(ws -> null == ws ? WorkspaceAccessSummary.ANY : ws);
    }

    private <T> BinaryOperator<List<T>> mergeFunction() {
        return (l1, l2) -> {
            if (l1 instanceof ArrayList) {
                l1.addAll(l2);
                return l1;
            }
            if (l2 instanceof ArrayList) {
                l2.addAll(l1);
                return l2;
            }
            List<T> ret = new ArrayList<>();
            ret.addAll(l1);
            ret.addAll(l2);
            return ret;
        };
    }

    /**
     * Unions two {@link AccessInfo} objects to create a more permissive combined access.
     *
     * <p>This method implements the access enlargement logic when a user has multiple roles. It
     * combines permissions by taking the union (most permissive) of restrictions:
     *
     * <ul>
     *   <li><strong>Grant Type</strong>: DENY blocks enlargement; only ALLOW grants are combined
     *   <li><strong>Spatial Filters</strong>: Geometries are unioned to allow access to larger areas
     *   <li><strong>CQL Filters</strong>: Combined with OR to allow access to more rows
     *   <li><strong>Attributes</strong>: Unioned with READWRITE > READONLY access level
     *   <li><strong>Styles</strong>: Unioned to allow more style choices
     *   <li><strong>Catalog Mode</strong>: Uses less restrictive mode (CHALLENGE > MIXED > HIDE)
     * </ul>
     *
     * @param baseAccess the base access info, may be {@code null}
     * @param moreAccess additional access info to union, may be {@code null}
     * @return combined access info, {@code null} if both inputs are {@code null} or if any is
     *     DENY
     */
    private AccessInfo enlargeAccessInfo(AccessInfo baseAccess, AccessInfo moreAccess) {
        if (baseAccess == null) {
            if (moreAccess == null) {
                return null;
            } else if (moreAccess.grant() == ALLOW) {
                return moreAccess;
            }
            return null;
        }
        if (moreAccess == null) {
            return baseAccess;
        } else if (moreAccess.grant() == DENY) {
            return baseAccess;
        } else {
            // ok: extending grants
            AccessInfo.Builder ret = AccessInfo.builder().grant(ALLOW);

            String cqlRead = unionCQL(baseAccess.cqlFilterRead(), moreAccess.cqlFilterRead());
            ret.cqlFilterRead(cqlRead);
            String cqlWrite = unionCQL(baseAccess.cqlFilterWrite(), moreAccess.cqlFilterWrite());
            ret.cqlFilterWrite(cqlWrite);

            CatalogMode catalogMode = CatalogMode.lenient(baseAccess.catalogMode(), moreAccess.catalogMode());
            ret.catalogMode(catalogMode);

            if (baseAccess.defaultStyle() == null || moreAccess.defaultStyle() == null) {
                ret.defaultStyle(null);
            } else {
                ret.defaultStyle(baseAccess.defaultStyle()); // just pick one
            }

            Set<String> allowedStyles = unionAllowedStyles(baseAccess, moreAccess);
            ret.allowedStyles(allowedStyles);

            Set<LayerAttribute> attributes = union(baseAccess, moreAccess);
            ret.attributes(attributes);

            setAllowedAreas(baseAccess, moreAccess, ret);
            return ret.build();
        }
    }

    /**
     * When the union of two allowed areas is null, fall back to setting both originals so the user
     * cannot acquire visibility on geometries that neither rule allowed individually.
     */
    private void setAllowedAreas(AccessInfo baseAccess, AccessInfo moreAccess, AccessInfo.Builder ret) {
        final @Nullable Geometry baseIntersects = toJTS(baseAccess.intersectArea());
        final @Nullable Geometry baseClip = toJTS(baseAccess.clipArea());
        final @Nullable Geometry moreIntersects = toJTS(moreAccess.intersectArea());
        final @Nullable Geometry moreClip = toJTS(moreAccess.clipArea());
        final @Nullable Geometry unionIntersects = unionGeometry(baseIntersects, moreIntersects);
        final @Nullable Geometry unionClip = unionGeometry(baseClip, moreClip);
        if (unionIntersects == null) {
            if (baseIntersects != null && moreClip != null) {
                ret.intersectArea(baseAccess.intersectArea());
            } else if (moreIntersects != null && baseClip != null) {
                ret.intersectArea(moreAccess.intersectArea());
            }
        } else {
            ret.intersectArea(toGeolatteNormalized(unionIntersects));
        }
        if (unionClip == null) {
            if (baseClip != null && moreIntersects != null) {
                ret.clipArea(baseAccess.clipArea());
            } else if (moreClip != null && baseIntersects != null) {
                ret.clipArea(moreAccess.clipArea());
            }
        } else {
            ret.clipArea(toGeolatteNormalized(unionClip));
        }
    }

    /**
     * Converts an area computed here to geolatte, in JTS normal form. Equal areas then get equal coordinates,
     * whatever the ring start and orientation produced by the overlay, and caches can share them.
     */
    private static org.geolatte.geom.Geometry<?> toGeolatteNormalized(Geometry area) {
        org.geolatte.geom.Geometry<?> geolatteArea = org.geolatte.geom.jts.JTS.from(area);
        return AreaNormalizer.normalize(geolatteArea);
    }

    @Nullable
    private Geometry toJTS(org.geolatte.geom.@Nullable Geometry<?> geom) {
        return geom == null ? null : org.geolatte.geom.jts.JTS.to(geom);
    }

    private String unionCQL(String c1, String c2) {
        if (c1 == null || c2 == null) return null;
        return "(%s) OR (%s)".formatted(c1, c2);
    }

    /**
     * Returns the union of two geometries, or {@code null} if either argument is {@code null}.
     *
     * <p>The {@code null}-on-either-null contract is what {@link #setAllowedAreas} relies on:
     * a {@code null} result tells it "one of the two rules has no geometry of this kind (intersect|clip)" so
     * it can decide whether to carry the surviving geometry forward or leave the field unset
     * (the latter when the other rule has no spatial restriction at all). Returning the
     * non-null operand here would silently restrict access that the rule with no spatial
     * restriction was granting in full.
     */
    private @Nullable Geometry unionGeometry(@Nullable Geometry g1, @Nullable Geometry g2) {
        if (g1 == null || g2 == null) return null;

        int targetSRID = g1.getSRID();
        Geometry result = g1.union(reprojectGeometry(targetSRID, g2));
        result.setSRID(targetSRID);
        return result;
    }

    private static Set<LayerAttribute> union(AccessInfo a0, AccessInfo a1) {
        return unionAttributes(a0.attributes(), a1.attributes());
    }

    private static Set<LayerAttribute> unionAttributes(Set<LayerAttribute> a0, Set<LayerAttribute> a1) {
        Set<LayerAttribute> union;

        // if either side is empty, the result is empty (no attribute restriction)
        if (a0.isEmpty() || a1.isEmpty()) {
            union = Set.of();
        } else {
            Map<String, LayerAttribute> byName0 = byName(a0);
            Map<String, LayerAttribute> byName1 = byName(a1);
            union = unionAttributes(byName0, byName1);
        }
        return union;
    }

    private static Set<LayerAttribute> unionAttributes(
            Map<String, LayerAttribute> byName0, Map<String, LayerAttribute> byName1) {

        Set<String> allAttNames = union(byName0.keySet(), byName1.keySet());

        Set<LayerAttribute> union = new HashSet<>();
        for (String name : allAttNames) {
            LayerAttribute attr0 = byName0.get(name);
            LayerAttribute attr1 = byName1.get(name);
            if (attr0 == null) {
                union.add(attr1);
            } else if (attr1 == null) {
                union.add(attr0);
            } else {
                LayerAttribute attribute = enlargeAccess(attr0, attr1);
                union.add(attribute);
            }
        }
        return union;
    }

    private static Map<String, LayerAttribute> byName(Set<LayerAttribute> atts) {
        return atts.stream().collect(Collectors.toMap(LayerAttribute::name, Function.identity()));
    }

    private static LayerAttribute enlargeAccess(LayerAttribute attr0, LayerAttribute attr1) {
        return attr0.withAccess(LayerAttribute.AccessType.lenient(attr0.access(), attr1.access()));
    }

    private static Set<String> unionAllowedStyles(AccessInfo a0, AccessInfo a1) {
        return unionAllowedStyles(a0.allowedStyles(), a1.allowedStyles());
    }

    private static Set<String> unionAllowedStyles(Set<String> a0, Set<String> a1) {
        if (null == a0) a0 = Set.of();
        if (null == a1) a1 = Set.of();

        // if at least one of the two set is empty, the result will be an empty set,
        // that means styles are not restricted
        if (a0.isEmpty() || a1.isEmpty()) return Set.of();

        Set<String> allowedStyles = new HashSet<>();
        allowedStyles.addAll(a0);
        allowedStyles.addAll(a1);
        return allowedStyles;
    }

    /**
     * Resolves a per-role list of rules (already in priority order) into a single {@link
     * AccessInfo} decision.
     *
     * <p>The semantics are "first decisive rule wins, with preceding LIMITs accumulated":
     *
     * <ul>
     *   <li>{@link GrantType#LIMIT LIMIT} rules don't decide on their own; their {@link RuleLimits}
     *       (allowed area, spatial filter type, catalog mode) are stashed in a list to be applied
     *       to the first subsequent ALLOW.
     *   <li>{@link GrantType#DENY DENY} short-circuits to {@link AccessInfo#DENY_ALL}, discarding
     *       any pending LIMITs (a DENY before any ALLOW means access is denied regardless of what
     *       the LIMITs would have restricted).
     *   <li>{@link GrantType#ALLOW ALLOW} hands off to {@link #buildAllowAccessInfo(Rule, List)},
     *       which is where the accumulated LIMITs are actually consumed (intersected into the
     *       allowed area, folded into the catalog mode, etc.).
     * </ul>
     *
     * <p>Returning {@code null} means the role list contained only LIMITs (no terminating ALLOW or
     * DENY), so this role doesn't grant or deny on its own. Callers union per-role decisions in
     * {@link #enlargeAccessInfo}, where a {@code null} from one role just leaves the running
     * decision unchanged; if every role returns {@code null}, {@link #getAccessInfo} falls back to
     * {@link AccessInfo#DENY_ALL}.
     *
     * @param matchingRoleRules rules matched for a single role, ordered by priority
     * @return the resolved {@link AccessInfo}, or {@code null} if the list contained only LIMITs
     */
    private AccessInfo resolveRuleset(List<Rule> matchingRoleRules) {

        List<RuleLimits> limits = new ArrayList<>();

        for (Rule rule : matchingRoleRules) {
            final GrantType access = rule.identifier().access();
            switch (access) {
                case ALLOW:
                    return buildAllowAccessInfo(rule, limits);
                case DENY:
                    return AccessInfo.DENY_ALL;
                case LIMIT:
                    if (null != rule.ruleLimits()) {
                        limits.add(rule.ruleLimits());
                    }
                    break;
                default:
                    throw new IllegalStateException("Unknown GrantType " + access);
            }
        }
        if (!limits.isEmpty()) {
            log.warn(
                    "{} LIMIT rule(s) with no terminating ALLOW or DENY; the accumulated limits will be discarded. Rule IDs: {}",
                    limits.size(),
                    matchingRoleRules.stream().map(Rule::id).toList());
        }
        return null;
    }

    /**
     * Builds an ALLOW {@link AccessInfo} by combining accumulated LIMIT restrictions with the
     * rule's layer details.
     *
     * <p>This method is called when an ALLOW rule is found after processing LIMIT rules. It:
     *
     * <ol>
     *   <li>Intersects spatial filters from all LIMIT rules
     *   <li>Retrieves layer details (attributes, CQL, styles) from the ALLOW rule
     *   <li>Combines LIMIT and layer-level spatial restrictions
     *   <li>Determines final spatial filter type (INTERSECT vs CLIP)
     *   <li>Resolves catalog mode (most restrictive from limits and layer details)
     * </ol>
     *
     * <h3>Spatial Filter Resolution</h3>
     *
     * <ul>
     *   <li><strong>INTERSECT</strong>: Allowed area bounds query results (geometry check)
     *   <li><strong>CLIP</strong>: Features are clipped to allowed area (geometry modification)
     *   <li>If any LIMIT or layer detail uses CLIP, the result uses CLIP
     *   <li>Multiple geometries are intersected to get the most restrictive area
     * </ul>
     *
     * @param rule the ALLOW rule granting access
     * @param limits accumulated restrictions from preceding LIMIT rules
     * @return access info with grant=ALLOW and all applicable restrictions
     */
    private AccessInfo buildAllowAccessInfo(Rule rule, List<RuleLimits> limits) {
        AccessInfo.Builder accessInfo = AccessInfo.builder().grant(ALLOW);

        // first intersects geometry of same type
        Geometry area = intersect(limits);
        boolean atLeastOneClip =
                limits.stream().map(RuleLimits::spatialFilterType).anyMatch(CLIP::equals);
        CatalogMode cmode = resolveCatalogMode(limits);
        final LayerDetails details = getLayerDetails(rule);
        if (null != details) {
            // intersect the allowed area of the rule to the proper type
            SpatialFilterType spatialFilterType = getSpatialFilterType(rule, details);
            if (spatialFilterType == CLIP) {
                atLeastOneClip = true;
            }

            area = intersect(area, toJTS(details.area()));

            cmode = CatalogMode.stricter(cmode, details.catalogMode());

            accessInfo.attributes(details.attributes());
            accessInfo.cqlFilterRead(details.cqlFilterRead());
            accessInfo.cqlFilterWrite(details.cqlFilterWrite());
            accessInfo.defaultStyle(details.defaultStyle());
            accessInfo.allowedStyles(details.allowedStyles());
        }

        accessInfo.catalogMode(cmode);

        if (area != null) {
            // if we have a clip area we apply clip type since is more restrictive,
            // otherwise we keep the intersect
            org.geolatte.geom.Geometry<?> finalArea = toGeolatteNormalized(area);
            if (atLeastOneClip) {
                accessInfo.clipArea(finalArea);
            } else {
                accessInfo.intersectArea(finalArea);
            }
        }
        return accessInfo.build();
    }

    private LayerDetails getLayerDetails(Rule rule) {
        final boolean hasLayer = null != rule.identifier().layer();
        if (hasLayer) {
            return ruleService.getLayerDetails(requireNonNull(rule.id())).orElse(null);
        }
        return null;
    }

    private SpatialFilterType getSpatialFilterType(Rule rule, LayerDetails details) {
        SpatialFilterType spatialFilterType = null;

        @Nullable RuleLimits ruleLimits = rule.ruleLimits();
        if (LIMIT == rule.access() && null != ruleLimits) {
            spatialFilterType = ruleLimits.spatialFilterType();
        } else if (null != details) {
            spatialFilterType = details.spatialFilterType();
        }
        if (null == spatialFilterType) {
            spatialFilterType = INTERSECT;
        }

        return spatialFilterType;
    }

    private Geometry intersect(List<RuleLimits> limits) {
        List<Geometry> geoms = limits.stream()
                .map(RuleLimits::allowedArea)
                .filter(Objects::nonNull)
                .map(this::toJTS)
                .toList();
        if (geoms.isEmpty()) return null;
        if (1 == geoms.size()) return geoms.get(0);

        org.locationtech.jts.geom.Geometry intersection = geoms.get(0);
        for (int i = 1; i < geoms.size(); i++) {
            intersection = intersect(intersection, geoms.get(i));
        }
        return intersection;
    }

    private Geometry intersect(Geometry g1, Geometry g2) {
        if (g1 == null) return g2;
        if (g2 == null) return g1;

        int targetSRID = g1.getSRID();
        Geometry result = g1.intersection(reprojectGeometry(targetSRID, g2));
        result.setSRID(targetSRID);
        return result;
    }

    /** Returns the stricter catalog mode. */
    private CatalogMode resolveCatalogMode(List<RuleLimits> limits) {
        CatalogMode ret = null;
        for (RuleLimits limit : limits) {
            ret = CatalogMode.stricter(ret, limit.catalogMode());
        }
        return ret;
    }

    // ==========================================================================

    /**
     * Queries matching rules and groups them by role for independent resolution.
     *
     * <p>This method is a key part of the authorization algorithm. It:
     *
     * <ol>
     *   <li>Builds a {@link RuleFilter} from the access request
     *   <li>Queries {@link RuleAdminService} for matching rules
     *   <li>Groups results by role name (or {@code null} for DEFAULT role)
     *   <li>Ensures DEFAULT role rules are included in every role's list
     * </ol>
     *
     * <h3>Role-Based Grouping Logic</h3>
     *
     * <ul>
     *   <li><strong>User has no roles</strong>: Returns DEFAULT role rules only (key = {@code null})
     *   <li><strong>User has roles</strong>: Returns map with one entry per role, each containing:
     *       <ul>
     *         <li>Rules specific to that role
     *         <li>DEFAULT role rules (rules with no role assignment)
     *       </ul>
     * </ul>
     *
     * <p><strong>Note</strong>: DEFAULT rules match all users and are duplicated across all roles
     * to ensure consistent evaluation. This allows each role's ruleset to be resolved independently
     * without cross-role dependencies.
     *
     * @param request the validated access request
     * @return map of role name to matching rules, with {@code null} key for DEFAULT role when user
     *     has no roles
     * @throws IllegalArgumentException if the request is invalid
     */
    @SuppressWarnings("java:S125")
    protected Map<String, List<Rule>> getMatchingRulesByRole(AccessRequest request) throws IllegalArgumentException {

        RuleFilter filter = new RuleFilter(SpecialFilterType.DEFAULT);
        filter.getUser().setHeuristically(request.user());

        Set<String> userRoles = request.roles();
        filter.getRole().setHeuristically(userRoles);

        filter.getSourceAddress().setHeuristically(request.sourceAddress());
        filter.getService().setHeuristically(request.service());
        filter.getRequest().setHeuristically(request.request());
        filter.getSubfield().setHeuristically(request.subfield());
        filter.getWorkspace().setHeuristically(request.workspace());
        filter.getLayer().setHeuristically(request.layer());

        Map<String, List<Rule>> ret = new LinkedHashMap<>();

        final Set<String> finalRoleFilter = filter.getRole().getValues();
        if (finalRoleFilter.isEmpty()) {
            if (filter.getRole().getType() != FilterType.ANY) {
                filter = new RuleFilter(filter);
                filter.getRole().setType(SpecialFilterType.DEFAULT);
            }
            List<Rule> found = ruleService.getAll(RuleQuery.of(filter)).toList();
            ret.put(null, found);
        } else {
            // used to be: for(role: finalRoleFilter) getRulesByRole(filter, role);,
            // conflated to a single query with all roles here
            List<Rule> rules = getRulesByRoleIncludeDefault(filter);
            // the areas of the roles are combined in this order: it must not change between JVMs
            Set<String> sortedRoles = new TreeSet<>(finalRoleFilter);
            sortedRoles.forEach(r -> ret.put(r, new ArrayList<>()));
            for (Rule rule : rules) {
                String rolename = rule.identifier().rolename();
                boolean isdefault = null == rolename;
                if (isdefault) {
                    finalRoleFilter.forEach(role -> ret.get(role).add(rule));
                } else {
                    ret.get(rolename).add(rule);
                }
            }
        }
        return ret;
    }

    private List<Rule> getRulesByRoleIncludeDefault(RuleFilter filter) {
        filter = new RuleFilter(filter);
        filter.getRole().setIncludeDefault(true);
        return ruleService.getAll(RuleQuery.of(filter)).toList();
    }

    private boolean isAdminAuth(Optional<AdminRule> rule) {
        return rule.map(AdminRule::access).orElse(USER) == ADMIN;
    }

    private Optional<AdminRule> getAdminAuth(AdminAccessRequest request) {
        request = request.validate();
        AdminRuleFilter adminRuleFilter = new AdminRuleFilter();
        adminRuleFilter.getSourceAddress().setHeuristically(request.sourceAddress());
        adminRuleFilter.getUser().setHeuristically(request.user());
        adminRuleFilter.getRole().setHeuristically(request.roles());
        adminRuleFilter.getWorkspace().setHeuristically(request.workspace());

        Set<String> roles = adminRuleFilter.getRole().getValues();

        if (roles.isEmpty()) {
            return adminRuleService.getFirstMatch(adminRuleFilter);
        }

        adminRuleFilter.getRole().setIncludeDefault(true);
        List<AdminRule> rules;
        try (Stream<AdminRule> matches = adminRuleService.getAll(RuleQuery.of(adminRuleFilter))) {
            rules = matches.toList();
        }
        return decidingAdminRule(rules, roles);
    }

    /**
     * Picks the admin rule for a request from a user with several roles.
     *
     * <p>Each role is checked separately, as with data rules. For each role, this method takes the rules for that role
     * and the rules with no role, and picks the first one in priority order. If one of the picked rules is an ADMIN
     * rule, the user is an administrator.
     *
     * @param rules the admin rules matching the request
     * @param roles the role names of the request. If empty, the first rule in priority order applies.
     * @return the first ADMIN rule among the picked rules, in priority order, or else the first picked rule. Empty if
     *     no rule matches.
     */
    private Optional<AdminRule> decidingAdminRule(List<AdminRule> rules, Set<String> roles) {
        List<AdminRule> byPriority = rules.stream()
                .sorted(Comparator.comparingLong(AdminRule::priority))
                .toList();
        if (roles.isEmpty()) {
            return byPriority.stream().findFirst();
        }
        List<AdminRule> firstOfEachRole = firstRuleOfEachRole(byPriority, roles);
        Optional<AdminRule> adminRule =
                firstOfEachRole.stream().filter(rule -> rule.access() == ADMIN).findFirst();
        if (adminRule.isPresent()) {
            return adminRule;
        }
        return firstOfEachRole.stream().findFirst();
    }

    private List<AdminRule> firstRuleOfEachRole(List<AdminRule> byPriority, Set<String> roles) {
        return roles.stream()
                .map(role -> firstRuleOfRole(byPriority, role))
                .flatMap(Optional::stream)
                .distinct()
                .sorted(Comparator.comparingLong(AdminRule::priority))
                .toList();
    }

    private Optional<AdminRule> firstRuleOfRole(List<AdminRule> byPriority, String role) {
        return byPriority.stream().filter(rule -> appliesToRole(rule, role)).findFirst();
    }

    private boolean appliesToRole(AdminRule rule, String role) {
        String rolename = rule.identifier().rolename();
        return rolename == null || rolename.equals(role);
    }

    /**
     * Reprojects a geometry to the target coordinate reference system.
     *
     * <p>When combining spatial filters from multiple rules, geometries may have different SRIDs.
     * This method uses GeoTools to transform geometries to a common CRS for geometric operations.
     *
     * @param targetSRID the target SRID (EPSG code)
     * @param geom the geometry to reproject
     * @return reprojected geometry with target SRID set, or original geometry if SRIDs match
     * @throws IllegalStateException if CRS transformation fails
     */
    private Geometry reprojectGeometry(int targetSRID, Geometry geom) {
        if (targetSRID == geom.getSRID()) return geom;
        try {
            CoordinateReferenceSystem crs = CRS.decode("EPSG:" + geom.getSRID());
            CoordinateReferenceSystem target = CRS.decode("EPSG:" + targetSRID);
            MathTransform transformation = CRS.findMathTransform(crs, target);
            Geometry result = JTS.transform(geom, transformation);
            result.setSRID(targetSRID);
            return result;
        } catch (FactoryException e) {
            throw new IllegalStateException(
                    "Unable to find transformation for SRIDs: " + geom.getSRID() + " to " + targetSRID);
        } catch (TransformException e) {
            throw new IllegalStateException(
                    "Unable to reproject geometry from " + geom.getSRID() + " to " + targetSRID);
        }
    }
}
