/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.geoserver.acl.config.authorization.cache.AuthorizationCaches.ACCESS_SUMMARY;
import static org.geoserver.acl.config.authorization.cache.AuthorizationCaches.ADMIN_ACCESS;
import static org.geoserver.acl.config.authorization.cache.AuthorizationCaches.DATA_ACCESS;
import static org.geoserver.acl.config.authorization.cache.AuthorizationCaches.GRANT_AREAS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Policy;
import com.github.benmanes.caffeine.cache.Policy.Eviction;
import com.github.benmanes.caffeine.cache.Policy.FixedExpiration;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.codec.Wkt;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.authorization.cache.CachedGrant;
import org.geoserver.acl.authorization.cache.CachingAuthorizationService;
import org.geoserver.acl.authorization.cache.DecisionTimeoutException;
import org.geoserver.acl.authorization.cache.GeometryId;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.cache.autoconfigure.CacheAutoConfiguration;
import org.springframework.boot.cache.autoconfigure.metrics.CacheMetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.MetricsAutoConfiguration;
import org.springframework.boot.micrometer.metrics.autoconfigure.export.simple.SimpleMetricsExportAutoConfiguration;
import org.springframework.boot.test.context.FilteredClassLoader;
import org.springframework.boot.test.context.assertj.AssertableApplicationContext;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Configuration;

class CachingAuthorizationServiceConfigurationTest {

    private static final List<String> CACHE_NAMES = List.of(DATA_ACCESS, GRANT_AREAS, ADMIN_ACCESS, ACCESS_SUMMARY);

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(CachingAuthorizationServiceConfiguration.class)
            .withBean("delegate", AuthorizationService.class, () -> mock(AuthorizationService.class));

    @Test
    void testRegistersInCacheManager() {
        runner.withBean(CaffeineCacheManager.class, CaffeineCacheManager::new).run(context -> {
            CaffeineCacheManager manager = context.getBean(CaffeineCacheManager.class);
            AuthorizationCaches caches = context.getBean(AuthorizationCaches.class);

            assertThat(manager.getCacheNames()).containsAll(CACHE_NAMES);
            Object dataAccess = manager.getCache(DATA_ACCESS).getNativeCache();
            assertThat(dataAccess).isSameAs(caches.dataAccess().grants().synchronous());
            Object areas = manager.getCache(GRANT_AREAS).getNativeCache();
            assertThat(areas).isSameAs(caches.dataAccess().areas().synchronous());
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

            FixedExpiration<AccessRequest, CachedGrant> expiry = caches.dataAccess()
                    .grants()
                    .synchronous()
                    .policy()
                    .expireAfterWrite()
                    .orElseThrow();
            assertThat(expiry.getExpiresAfter()).isEqualTo(Duration.ofSeconds(30));
        });
    }

    @Test
    void testWeightLimit() {
        runner.run(context -> {
            long expected = Runtime.getRuntime().maxMemory() / 100 * 10;
            assertThat(eviction(dataAccessPolicy(context)).getMaximum()).isEqualTo(expected);
            assertThat(eviction(dataAccessPolicy(context)).isWeighted()).isTrue();
        });
        runner.withPropertyValues("geoserver.acl.client.cache.max-weight=64MB").run(context -> {
            assertThat(eviction(dataAccessPolicy(context)).getMaximum()).isEqualTo(64L << 20);
        });
    }

    @Test
    void testEntryLimits() {
        runner.run(context -> {
            AuthorizationCaches caches = context.getBean(AuthorizationCaches.class);

            assertThat(eviction(policy(caches.adminAccess())).getMaximum()).isEqualTo(10_000);
            assertThat(eviction(policy(caches.summaries())).getMaximum()).isEqualTo(10_000);
        });
    }

    @Test
    void testTtlWithCacheManager() {
        runner.withBean(CaffeineCacheManager.class, CaffeineCacheManager::new).run(context -> {
            FixedExpiration<?, ?> expiry =
                    dataAccessPolicy(context).expireAfterWrite().orElseThrow();
            assertThat(expiry.getExpiresAfter()).isEqualTo(Duration.ofSeconds(30));
        });
    }

    @Test
    void testServiceExpiry() {
        runner.withPropertyValues("geoserver.acl.client.cache.ttl=none", "geoserver.acl.client.cache.idle-expiry=PT10M")
                .run(context -> {
                    Policy<AccessRequest, CachedGrant> policy = dataAccessPolicy(context);

                    assertThat(policy.expireAfterWrite()).isEmpty();
                    FixedExpiration<?, ?> idle = policy.expireAfterAccess().orElseThrow();
                    assertThat(idle.getExpiresAfter()).isEqualTo(Duration.ofMinutes(10));
                });
    }

    @Test
    void testAreasExpireUnused() {
        runner.withPropertyValues("geoserver.acl.client.cache.ttl=none", "geoserver.acl.client.cache.idle-expiry=PT10M")
                .run(context -> {
                    AuthorizationCaches caches = context.getBean(AuthorizationCaches.class);
                    Policy<GeometryId, Geometry<?>> policy =
                            policy(caches.dataAccess().areas());

                    assertThat(policy.expireAfterWrite()).isEmpty();
                    FixedExpiration<?, ?> idle = policy.expireAfterAccess().orElseThrow();
                    assertThat(idle.getExpiresAfter()).isEqualTo(Duration.ofMinutes(10));
                });
    }

    // PT0S is how vanilla GeoServer turns the cache off
    @Test
    void testZeroTtlCachesNothing() {
        runner.withPropertyValues("geoserver.acl.client.cache.ttl=PT0S").run(context -> {
            AuthorizationService delegate = context.getBean("delegate", AuthorizationService.class);
            AuthorizationService caching = context.getBean(AuthorizationService.class);
            AccessRequest request =
                    AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
            Geometry<?> area = Wkt.fromWkt("SRID=4326;POLYGON((0 0,0 1,1 1,1 0,0 0))");
            when(delegate.getAccessInfo(request)).thenReturn(AccessInfo.ALLOW_ALL.withIntersectArea(area));

            caching.getAccessInfo(request);
            caching.getAccessInfo(request);

            verify(delegate, times(2)).getAccessInfo(request);
            AuthorizationCaches caches = context.getBean(AuthorizationCaches.class);
            assertThat(caches.dataAccess().grants().synchronous().getIfPresent(request))
                    .isNull();
            assertThat(caches.dataAccess().areas().synchronous().getIfPresent(GeometryId.of(area)))
                    .isNull();
        });
    }

    @Test
    void testWaitTimeoutProperty() {
        runner.withPropertyValues("geoserver.acl.client.cache.wait-timeout=PT0.1S")
                .run(context -> {
                    AuthorizationService delegate = context.getBean("delegate", AuthorizationService.class);
                    AuthorizationService caching = context.getBean(AuthorizationService.class);
                    AccessRequest request =
                            AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
                    CountDownLatch release = new CountDownLatch(1);
                    when(delegate.getAccessInfo(request)).thenAnswer(invocation -> {
                        release.await(5, TimeUnit.SECONDS);
                        return AccessInfo.ALLOW_ALL;
                    });

                    assertThatThrownBy(() -> caching.getAccessInfo(request))
                            .isInstanceOf(DecisionTimeoutException.class);
                    release.countDown();
                });
    }

    @Test
    void testTimeoutMetric() {
        runner.withConfiguration(AutoConfigurations.of(
                        MetricsAutoConfiguration.class, SimpleMetricsExportAutoConfiguration.class))
                .withPropertyValues("geoserver.acl.client.cache.wait-timeout=PT0.1S")
                .run(context -> {
                    AuthorizationService delegate = context.getBean("delegate", AuthorizationService.class);
                    AccessRequest request =
                            AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
                    CountDownLatch release = new CountDownLatch(1);
                    when(delegate.getAccessInfo(request)).thenAnswer(invocation -> {
                        release.await(5, TimeUnit.SECONDS);
                        return AccessInfo.ALLOW_ALL;
                    });

                    AuthorizationService caching = context.getBean(AuthorizationService.class);
                    assertThatThrownBy(() -> caching.getAccessInfo(request))
                            .isInstanceOf(DecisionTimeoutException.class);
                    release.countDown();

                    MeterRegistry registry = context.getBean(MeterRegistry.class);
                    FunctionCounter timeouts =
                            registry.find("acl.authorization.timeouts").functionCounter();
                    assertThat(timeouts).isNotNull();
                    assertThat(timeouts.count()).isEqualTo(1);
                });
    }

    // plain GeoServer has no Micrometer
    @Test
    void testNoMicrometer() {
        runner.withClassLoader(new FilteredClassLoader(MeterBinder.class)).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean("aclAuthorizationTimeouts");
        });
    }

    // plain GeoServer loads the outer class only if no Micrometer type appears in its bytecode
    @Test
    void testOuterClassNoMicrometer() throws IOException {
        String bytecode = classFile(CachingAuthorizationServiceConfiguration.class);

        assertThat(bytecode).doesNotContain("io/micrometer");
    }

    private static String classFile(Class<?> type) throws IOException {
        String resource = type.getSimpleName() + ".class";
        try (InputStream in = type.getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    @Test
    void testInvalidProperty() {
        runner.withPropertyValues("geoserver.acl.client.cache.heap-percent=200").run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure())
                    .rootCause()
                    .hasMessageContaining("geoserver.acl.client.cache.heap-percent");
        });
    }

    private static Policy<AccessRequest, CachedGrant> dataAccessPolicy(AssertableApplicationContext context) {
        AuthorizationCaches caches = context.getBean(AuthorizationCaches.class);
        return policy(caches.dataAccess().grants());
    }

    private static <K, V> Policy<K, V> policy(AsyncCache<K, V> cache) {
        return cache.synchronous().policy();
    }

    private static Eviction<?, ?> eviction(Policy<?, ?> policy) {
        return policy.eviction().orElseThrow();
    }

    // Spring Boot binds the meters of a cache manager once, to the caches held by the manager at that moment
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
