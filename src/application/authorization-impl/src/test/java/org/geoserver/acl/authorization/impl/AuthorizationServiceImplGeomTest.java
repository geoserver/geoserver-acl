/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.impl;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geoserver.acl.domain.rules.GrantType.ALLOW;
import static org.geoserver.acl.domain.rules.GrantType.LIMIT;

import org.geolatte.geom.jts.JTS;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminServiceImpl;
import org.geoserver.acl.domain.adminrules.MemoryAdminRuleRepository;
import org.geoserver.acl.domain.rules.MemoryRuleRepository;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.geoserver.acl.domain.rules.RuleAdminServiceImpl;
import org.junit.jupiter.api.Test;
import org.locationtech.jts.geom.Geometry;

/**
 * {@link AuthorizationService} integration/conformance test working with geometries
 *
 * <p>Concrete implementations must supply the required services in {@link
 * BaseAuthorizationServiceTest}
 */
class AuthorizationServiceImplGeomTest extends AuthorizationServiceGeomTest {

    @Override
    protected RuleAdminService getRuleAdminService() {
        return new RuleAdminServiceImpl(new MemoryRuleRepository());
    }

    @Override
    protected AdminRuleAdminService getAdminRuleAdminService() {
        return new AdminRuleAdminServiceImpl(new MemoryAdminRuleRepository());
    }

    @Override
    protected AuthorizationService getAuthorizationService() {
        return new AuthorizationServiceImpl(super.adminruleAdminService, super.ruleAdminService);
    }

    // a counter-clockwise shell, starting at a vertex other than its lowest
    @Test
    void testAreaNormalized() {
        Rule limit = insert(10, null, "g1", null, "s1", "r1", null, "w1", "l1", LIMIT);
        setRuleLimits(limit, "SRID=4326;MULTIPOLYGON(((10 0,10 10,0 10,0 0,10 0)))");
        insert(11, null, "g1", null, "s1", "r1", null, "w1", "l1", ALLOW);

        AccessInfo accessInfo = authorizationService.getAccessInfo(request("g1"));

        Geometry area = JTS.to(accessInfo.intersectArea());
        assertThat(area.equalsExact(area.norm())).isTrue();
    }

    @Test
    void testUnionNormalized() {
        Rule limit1 = insert(10, null, "g1", null, "s1", "r1", null, "w1", "l1", LIMIT);
        setRuleLimits(limit1, "SRID=4326;MULTIPOLYGON(((10 0,10 10,0 10,0 0,10 0)))");
        insert(11, null, "g1", null, "s1", "r1", null, "w1", "l1", ALLOW);
        Rule limit2 = insert(12, null, "g2", null, "s1", "r1", null, "w1", "l1", LIMIT);
        setRuleLimits(limit2, "SRID=4326;MULTIPOLYGON(((15 5,15 15,5 15,5 5,15 5)))");
        insert(13, null, "g2", null, "s1", "r1", null, "w1", "l1", ALLOW);

        AccessInfo accessInfo = authorizationService.getAccessInfo(request("g1", "g2"));

        Geometry area = JTS.to(accessInfo.intersectArea());
        assertThat(area.getArea()).isEqualTo(175.0);
        assertThat(area.equalsExact(area.norm())).isTrue();
    }

    private AccessRequest request(String... roles) {
        return createRequest("u1", roles)
                .withService("s1")
                .withRequest("r1")
                .withWorkspace("w1")
                .withLayer("l1");
    }
}
