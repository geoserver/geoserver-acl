/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AuthorizationCacheSettingsTest {

    private static final String TTL = "geoserver.acl.client.cache.ttl";
    private static final String IDLE_EXPIRY = "geoserver.acl.client.cache.idle-expiry";
    private static final String HEAP_PERCENT = "geoserver.acl.client.cache.heap-percent";
    private static final String MAX_WEIGHT = "geoserver.acl.client.cache.max-weight";
    private static final String MAX_ENTRIES = "geoserver.acl.client.cache.max-entries";
    private static final String POOL_SIZE = "geoserver.acl.client.cache.pool-size";
    private static final String WAIT_TIMEOUT = "geoserver.acl.client.cache.wait-timeout";
    private static final String EXECUTOR = "geoserver.acl.client.cache.executor";

    private final MockEnvironment environment = new MockEnvironment();

    @Test
    void testDefaults() {
        AuthorizationCacheSettings settings = AuthorizationCacheSettings.from(environment);

        assertThat(settings.ttl()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.idleExpiry()).isNull();
        assertThat(settings.heapPercent()).isEqualTo(10);
        assertThat(settings.maxWeight()).isNull();
        assertThat(settings.maxEntries()).isEqualTo(10_000);
        assertThat(settings.executor()).isEqualTo("auto");
        assertThat(settings.poolSize()).isEqualTo(LoadExecutors.defaultPoolSize());
        assertThat(settings.waitTimeout()).isEqualTo(Duration.ofSeconds(10));
    }

    // deployment templates set a variable to an empty value when the user gives none
    @Test
    void testBlankValues() {
        AuthorizationCacheSettings defaults = AuthorizationCacheSettings.from(environment);
        for (String property :
                new String[] {TTL, IDLE_EXPIRY, HEAP_PERCENT, MAX_WEIGHT, MAX_ENTRIES, EXECUTOR, POOL_SIZE, WAIT_TIMEOUT
                }) {
            environment.setProperty(property, " ");
        }

        assertThat(AuthorizationCacheSettings.from(environment)).isEqualTo(defaults);
    }

    @Test
    void testNoneKeyword() {
        environment.setProperty(TTL, "none");
        environment.setProperty(IDLE_EXPIRY, "NONE");
        environment.setProperty(WAIT_TIMEOUT, "none");

        AuthorizationCacheSettings settings = AuthorizationCacheSettings.from(environment);

        assertThat(settings.ttl()).isNull();
        assertThat(settings.idleExpiry()).isNull();
        assertThat(settings.waitTimeout()).isNull();
    }

    @Test
    void testZeroTtl() {
        environment.setProperty(TTL, "PT0S");

        assertThat(AuthorizationCacheSettings.from(environment).ttl()).isEqualTo(Duration.ZERO);
    }

    // a request that may not wait at all would fail each time its decision is not cached
    @Test
    void testZeroWaitTimeout() {
        environment.setProperty(WAIT_TIMEOUT, "PT0S");

        assertFailsNaming(WAIT_TIMEOUT);
    }

    @Test
    void testInvalidDuration() {
        environment.setProperty(TTL, "30 seconds");

        assertFailsNaming(TTL);
    }

    @Test
    void testNegativeDuration() {
        environment.setProperty(IDLE_EXPIRY, "-PT1S");

        assertFailsNaming(IDLE_EXPIRY);
    }

    @Test
    void testHeapPercentRange() {
        environment.setProperty(HEAP_PERCENT, "0");
        assertFailsNaming(HEAP_PERCENT);

        environment.setProperty(HEAP_PERCENT, "101");
        assertFailsNaming(HEAP_PERCENT);

        environment.setProperty(HEAP_PERCENT, "ten");
        assertFailsNaming(HEAP_PERCENT);
    }

    @Test
    void testHeapShare() {
        environment.setProperty(HEAP_PERCENT, "50");

        assertThat(AuthorizationCacheSettings.from(environment).maximumWeight(1000))
                .isEqualTo(500);
    }

    @Test
    void testMaxWeightSize() {
        environment.setProperty(MAX_WEIGHT, "512MB");

        AuthorizationCacheSettings settings = AuthorizationCacheSettings.from(environment);

        assertThat(settings.maxWeight()).isEqualTo(536_870_912L);
        assertThat(settings.maximumWeight(8L << 30)).isEqualTo(536_870_912L);
    }

    @Test
    void testInvalidMaxWeight() {
        environment.setProperty(MAX_WEIGHT, "lots");
        assertFailsNaming(MAX_WEIGHT);

        environment.setProperty(MAX_WEIGHT, "0MB");
        assertFailsNaming(MAX_WEIGHT);
    }

    @Test
    void testInvalidCounts() {
        environment.setProperty(MAX_ENTRIES, "-1");
        assertFailsNaming(MAX_ENTRIES);

        environment.setProperty(MAX_ENTRIES, "10000");
        environment.setProperty(POOL_SIZE, "many");
        assertFailsNaming(POOL_SIZE);
    }

    @Test
    void testAreaExpiry() {
        assertThat(areaExpiry("PT30S", "none")).isEqualTo(Duration.ofSeconds(30));
        assertThat(areaExpiry("none", "PT10M")).isEqualTo(Duration.ofMinutes(10));
        assertThat(areaExpiry("PT1M", "PT10M")).isEqualTo(Duration.ofMinutes(10));
        assertThat(areaExpiry("none", "none")).isNull();
    }

    // a time-to-live of zero turns the cache off: the areas must not outlive the decisions
    @Test
    void testZeroTtlAreaExpiry() {
        assertThat(areaExpiry("PT0S", "PT10M")).isEqualTo(Duration.ZERO);
    }

    private Duration areaExpiry(String ttl, String idleExpiry) {
        environment.setProperty(TTL, ttl);
        environment.setProperty(IDLE_EXPIRY, idleExpiry);
        return AuthorizationCacheSettings.from(environment).areaExpiry();
    }

    private void assertFailsNaming(String property) {
        assertThatThrownBy(() -> AuthorizationCacheSettings.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(property);
    }
}
