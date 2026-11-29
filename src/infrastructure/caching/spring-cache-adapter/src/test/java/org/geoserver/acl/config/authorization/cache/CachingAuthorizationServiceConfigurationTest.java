/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geoserver.acl.config.authorization.cache.AuthorizationCaches.ACCESS_SUMMARY;
import static org.geoserver.acl.config.authorization.cache.AuthorizationCaches.ADMIN_ACCESS;
import static org.geoserver.acl.config.authorization.cache.AuthorizationCaches.DATA_ACCESS;
import static org.mockito.Mockito.mock;

import com.github.benmanes.caffeine.cache.Policy.FixedExpiration;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.List;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.authorization.cache.CachingAuthorizationService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.boot.cache.autoconfigure.metrics.CacheMetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Configuration;

class CachingAuthorizationServiceConfigurationTest {

    private static final List<String> CACHE_NAMES = List.of(DATA_ACCESS, ADMIN_ACCESS, ACCESS_SUMMARY);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CachingAuthorizationServiceConfiguration.class)
            .withBean(AuthorizationService.class, () -> mock(AuthorizationService.class));

    @Test
    void testRegistersInCacheManager() {
        runner.withBean(CaffeineCacheManager.class, CaffeineCacheManager::new).run(context -> {
            CaffeineCacheManager manager = context.getBean(CaffeineCacheManager.class);
            AuthorizationCaches caches = context.getBean(AuthorizationCaches.class);

            assertThat(manager.getCacheNames()).containsAll(CACHE_NAMES);
            Object dataAccess = manager.getCache(DATA_ACCESS).getNativeCache();
            assertThat(dataAccess).isSameAs(caches.dataAccess().synchronous());
        });
    }

    @Test
    void testNoCacheManager() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(CacheManager.class);
            assertThat(context).hasSingleBean(AuthorizationCaches.class);
            assertThat(context.getBean(AuthorizationService.class)).isInstanceOf(CachingAuthorizationService.class);
        });
    }

    @Test
    void testDefaultTtl() {
        runner.run(context -> {
            AuthorizationCaches caches = context.getBean(AuthorizationCaches.class);

            FixedExpiration<AccessRequest, AccessInfo> expiry = caches.dataAccess()
                    .synchronous()
                    .policy()
                    .expireAfterWrite()
                    .orElseThrow();
            assertThat(expiry.getExpiresAfter()).isEqualTo(Duration.ofSeconds(30));
        });
    }

    // Spring Boot binds the meters of a cache manager once, with the caches it holds at that moment
    @Test
    void testCacheMetrics() {
        runner.withConfiguration(AutoConfigurations.of(
                        CacheAutoConfiguration.class,
                        MetricsAutoConfiguration.class,
                        SimpleMetricsExportAutoConfiguration.class,
                        CacheMetricsAutoConfiguration.class))
                .withUserConfiguration(CachingEnabled.class)
                .withPropertyValues("spring.cache.type=caffeine")
                .run(context -> {
                    MeterRegistry registry = context.getBean(MeterRegistry.class);

                    for (String cacheName : CACHE_NAMES) {
                        assertThat(registry.find("cache.gets")
                                        .tag("cache", cacheName)
                                        .meters())
                                .as(cacheName)
                                .isNotEmpty();
                    }
                });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableCaching
    static class CachingEnabled {}
}
