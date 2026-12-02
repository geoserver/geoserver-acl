/* (c) 2024  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.binder.MeterBinder;
import java.time.Duration;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.authorization.cache.CachingAuthorizationService;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.PropertyResolver;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.util.ClassUtils;

/**
 * Contributes:
 * <ul>
 * <li> {@link CachingAuthorizationService}
 * <li> {@link AuthorizationCaches}, registered in the {@link CaffeineCacheManager} if there is one
 * <li> {@link AuthorizationCacheSettings}, from the {@code geoserver.acl.client.cache.*} properties
 * <li> the {@code acl.authorization.timeouts} counter of the requests failed on timeout, if Micrometer is present
 * </ul>
 * Requires:
 * <ul>
 * <li> Optional: a {@link CaffeineCacheManager}, for {@code /actuator/caches} and the cache metrics
 * </ul>
 *
 * <p>The executor of the loads is not a bean: Spring Boot leaves out its own task executor when the context holds
 * an {@link Executor} bean.
 *
 * @since 2.0
 */
@Configuration
@Slf4j(topic = "org.geoserver.acl.config.application.cache")
public class CachingAuthorizationServiceConfiguration {

    private static final long MEGABYTE = 1024L * 1024L;

    @Bean
    @Primary
    CachingAuthorizationService cachingAuthorizationService(
            AuthorizationService delegate,
            AuthorizationCaches aclAuthorizationCaches,
            AuthorizationCacheSettings aclAuthorizationCacheSettings) {

        Executor loadExecutor = LoadExecutors.create(
                aclAuthorizationCacheSettings.executor(),
                aclAuthorizationCacheSettings.poolSize(),
                aclAuthorizationCacheSettings.waitTimeout());
        return new CachingAuthorizationService(
                delegate,
                aclAuthorizationCaches.dataAccess(),
                aclAuthorizationCaches.adminAccess(),
                aclAuthorizationCaches.summaries(),
                loadExecutor,
                aclAuthorizationCacheSettings.waitTimeout());
    }

    @Bean
    AuthorizationCacheSettings aclAuthorizationCacheSettings(PropertyResolver propertyResolver) {
        return AuthorizationCacheSettings.from(propertyResolver);
    }

    @Bean
    AuthorizationCaches aclAuthorizationCaches(AuthorizationCacheSettings aclAuthorizationCacheSettings) {
        long maxHeapBytes = Runtime.getRuntime().maxMemory();
        logSettings(aclAuthorizationCacheSettings, maxHeapBytes);
        return AuthorizationCaches.create(aclAuthorizationCacheSettings, maxHeapBytes);
    }

    @Bean
    static CaffeineCacheManagerRegistrar aclCaffeineCacheManagerRegistrar(
            ObjectProvider<AuthorizationCaches> aclAuthorizationCaches) {
        return new CaffeineCacheManagerRegistrar(aclAuthorizationCaches);
    }

    private static void logSettings(AuthorizationCacheSettings settings, long maxHeapBytes) {
        long maxWeightMegabytes = settings.maximumWeight(maxHeapBytes) / MEGABYTE;
        log.info(
                "ACL authorization caches: data access decisions and their areas up to {} MB, admin decisions and"
                        + " summaries up to {}"
                        + " entries each, time-to-live {}, idle expiry {}, wait timeout {}",
                maxWeightMegabytes,
                settings.maxEntries(),
                describe(settings.ttl()),
                describe(settings.idleExpiry()),
                describe(settings.waitTimeout()));
    }

    private static String describe(@Nullable Duration expiry) {
        if (expiry == null) {
            return "none";
        }
        return expiry.toString();
    }

    /** Plain GeoServer has no Micrometer: its timeouts appear in the log only. */
    @Configuration(proxyBeanMethods = false)
    @Conditional(MicrometerPresent.class)
    static class TimeoutMetricConfiguration {

        @Bean
        MeterBinder aclAuthorizationTimeouts(CachingAuthorizationService cachingAuthorizationService) {
            return registry -> FunctionCounter.builder(
                            "acl.authorization.timeouts",
                            cachingAuthorizationService,
                            CachingAuthorizationService::timeouts)
                    .description("Requests failed because their decision did not arrive within the wait timeout,"
                            + " or because their wait was interrupted")
                    .register(registry);
        }
    }

    static class MicrometerPresent implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return ClassUtils.isPresent("io.micrometer.core.instrument.binder.MeterBinder", context.getClassLoader());
        }
    }
}
