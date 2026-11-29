/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.benchmarks.RequestKeys.Size;
import org.geoserver.acl.domain.rules.RuleEvent;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.Environment;

class CachingContextsTest {

    private static RequestKeys keys;
    private static Decisions decisions;

    @BeforeAll
    static void loadDecisions() {
        keys = RequestKeys.generate(Size.SMALL, 7, 1.0);
        decisions = Decisions.of(StateGeometries.load(StateGeometries.defaultManifest(), "100m"), keys);
    }

    @Test
    void serviceWiringCaches() {
        assertOneLoadForTwoCalls(CacheWiring.SERVICE);
    }

    @Test
    void pluginWiringCaches() {
        assertOneLoadForTwoCalls(CacheWiring.PLUGIN);
    }

    // the cache settings of the service, from its application.yml
    @Test
    void serviceWiringSettings() {
        StubAuthorizationService delegate = new StubAuthorizationService(decisions, Duration.ZERO);
        try (AnnotationConfigApplicationContext context = CachingContexts.create(CacheWiring.SERVICE, delegate)) {
            Environment environment = context.getEnvironment();

            assertThat(environment.getProperty("geoserver.acl.client.cache.ttl"))
                    .isEqualTo("none");
            assertThat(environment.getProperty("geoserver.acl.client.cache.idle-expiry"))
                    .isEqualTo("PT10M");
            assertThat(environment.getProperty("geoserver.acl.client.cache.heap-percent"))
                    .isEqualTo("25");
        }
    }

    @Test
    void ruleEventEvicts() {
        StubAuthorizationService delegate = new StubAuthorizationService(decisions, Duration.ZERO);
        try (AnnotationConfigApplicationContext context = CachingContexts.create(CacheWiring.SERVICE, delegate)) {
            AuthorizationService service = context.getBean(AuthorizationService.class);
            AccessRequest request = keys.accessRequestAt(0);

            service.getAccessInfo(request);
            context.publishEvent(RuleEvent.deleted("1"));
            service.getAccessInfo(request);

            assertThat(delegate.loads()).isEqualTo(2);
        }
    }

    private void assertOneLoadForTwoCalls(CacheWiring wiring) {
        StubAuthorizationService delegate = new StubAuthorizationService(decisions, Duration.ZERO);
        try (AnnotationConfigApplicationContext context = CachingContexts.create(wiring, delegate)) {
            AuthorizationService service = context.getBean(AuthorizationService.class);
            AccessRequest request = keys.accessRequestAt(0);

            service.getAccessInfo(request);
            service.getAccessInfo(request);

            assertThat(service).isNotSameAs(delegate);
            assertThat(delegate.loads()).isEqualTo(1);
        }
    }
}
