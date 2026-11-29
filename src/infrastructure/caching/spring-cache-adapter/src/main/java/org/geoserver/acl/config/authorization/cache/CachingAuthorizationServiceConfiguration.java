/* (c) 2024  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.concurrent.Executor;
import lombok.extern.slf4j.Slf4j;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.authorization.cache.CachingAuthorizationService;
import org.springframework.beans.factory.BeanInitializationException;
import org.springframework.beans.factory.ListableBeanFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.core.env.PropertyResolver;

/**
 * Contributes:
 * <ul>
 * <li> {@link CachingAuthorizationService}
 * <li> {@link AuthorizationCaches}, registered in the {@link CaffeineCacheManager} if there is one
 * </ul>
 * Requires:
 * <ul>
 * <li> Optional: {@link CacheManager}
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

    private static final String TTL_PROPERTY = "geoserver.acl.client.cache.ttl";
    private static final Duration DEFAULT_CACHE_TTL = Duration.ofSeconds(30);
    private static final long MAX_ENTRIES = 10_000;

    @Bean
    @Primary
    CachingAuthorizationService cachingAuthorizationService(
            AuthorizationService delegate,
            AuthorizationCaches aclAuthorizationCaches,
            PropertyResolver propertyResolver) {

        Executor loadExecutor = loadExecutor(propertyResolver);
        return new CachingAuthorizationService(
                delegate,
                aclAuthorizationCaches.dataAccess(),
                aclAuthorizationCaches.adminAccess(),
                aclAuthorizationCaches.summaries(),
                loadExecutor);
    }

    @Bean
    AuthorizationCaches aclAuthorizationCaches(ListableBeanFactory beanFactory, PropertyResolver propertyResolver) {
        Duration ttl = expireAfterWrite(beanFactory, propertyResolver);
        return new AuthorizationCaches(newCache(ttl), newCache(ttl), newCache(ttl));
    }

    @Bean
    static CaffeineCacheManagerRegistrar aclCaffeineCacheManagerRegistrar(
            ObjectProvider<AuthorizationCaches> aclAuthorizationCaches) {
        return new CaffeineCacheManagerRegistrar(aclAuthorizationCaches);
    }

    private static Executor loadExecutor(PropertyResolver propertyResolver) {
        String mode = propertyResolver.getProperty(LoadExecutors.EXECUTOR_PROPERTY, "auto");
        int poolSize = propertyResolver.getProperty(
                LoadExecutors.POOL_SIZE_PROPERTY, Integer.class, LoadExecutors.defaultPoolSize());
        return LoadExecutors.create(mode, poolSize);
    }

    /**
     * The time-to-live of the ACL caches, from the {@code geoserver.acl.client.cache.ttl} property, or none if there
     * is a {@link CaffeineCacheManager} in the application context.
     *
     * <p>The {@code geoserver.acl.client.cache.ttl} expects a {@link Duration} string, for example:
     *
     * <pre>
     * <code>
     *    {@literal PT20.345S} -- parses as "20.345 seconds"
     *    {@literal PT15M}     -- parses as "15 minutes" (where a minute is 60 seconds)
     *    {@literal PT10H}     -- parses as "10 hours" (where an hour is 3600 seconds)
     *    {@literal P2D}       -- parses as "2 days" (where a day is 24 hours or 86400 seconds)
     *    {@literal P2DT3H4M}  -- parses as "2 days, 3 hours and 4 minutes"
     * </code>
     * </pre>
     *
     * Defaults to 30 seconds otherwise.
     *
     * @return the time-to-live, or {@code null} for none
     */
    private static Duration expireAfterWrite(ListableBeanFactory beanFactory, PropertyResolver propertyResolver) {
        if (hasCaffeineCacheManager(beanFactory)) {
            log.info("CaffeineCacheManager is provided, ACL cache time-to-live won't be enforced.");
            return null;
        }
        return ttl(propertyResolver);
    }

    /**
     * Looks for the manager without creating it: the creation of the manager asks for the caches, as they are
     * registered in it right away.
     */
    private static boolean hasCaffeineCacheManager(ListableBeanFactory beanFactory) {
        String[] managers = beanFactory.getBeanNamesForType(CaffeineCacheManager.class, true, false);
        return managers.length > 0;
    }

    private static Duration ttl(PropertyResolver propertyResolver) {
        final String ttl = propertyResolver.getProperty(TTL_PROPERTY);
        if (ttl == null) {
            log.info("Using default ACL cache time-to-live of {}", DEFAULT_CACHE_TTL);
            return DEFAULT_CACHE_TTL;
        }
        Duration expireAfterWrite;
        try {
            expireAfterWrite = Duration.parse(ttl);
        } catch (DateTimeParseException e) {
            String msg = String.format(
                    "Error parsing geoserver.acl.client.cache.ttl='%s', "
                            + "expected a duration string (e.g. PT10S for 10 seconds)",
                    ttl);
            throw new BeanInitializationException(msg);
        }
        if (expireAfterWrite.isNegative()) {
            String msg = String.format(
                    "Got Negative duration from geoserver.acl.client.cache.ttl='%s', "
                            + "expected a positive duration string (e.g. PT10S for 10 seconds)",
                    ttl);
            throw new BeanInitializationException(msg);
        }
        return expireAfterWrite;
    }

    private static <K, V> AsyncCache<K, V> newCache(Duration ttl) {
        Caffeine<Object, Object> builder =
                Caffeine.newBuilder().maximumSize(MAX_ENTRIES).recordStats();
        if (ttl != null) {
            builder.expireAfterWrite(ttl);
        }
        return builder.buildAsync();
    }
}
