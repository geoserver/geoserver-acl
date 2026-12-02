/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.util.Map;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.config.authorization.cache.CachingAuthorizationServiceConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

/**
 * Spring contexts holding the caching authorization service in front of a delegate, wired as in the service or
 * as in the plugin. They only use the configuration class and the events, present in each release since 3.0.5,
 * and never construct the caching service themselves.
 *
 * <p>The service wiring holds a cache manager and the cache properties of the service. Releases up to 3.0.5 take
 * their caches from the manager and ignore the properties. Later releases build their caches from the properties,
 * and register them in the manager.
 */
public final class CachingContexts {

    /** The cache specification of the service, in the application.yml of 3.0.5. */
    static final String SERVICE_CACHE_SPECIFICATION = "softValues,initialCapacity=10000,recordStats";

    /** The cache properties of the service, in its application.yml. */
    static final Map<String, Object> SERVICE_CACHE_PROPERTIES = Map.of(
            "geoserver.acl.client.cache.ttl", "none",
            "geoserver.acl.client.cache.idle-expiry", "PT10M",
            "geoserver.acl.client.cache.heap-percent", "25",
            "geoserver.acl.client.cache.wait-timeout", "none");

    private CachingContexts() {}

    /** A refreshed context: its primary AuthorizationService is the caching one. */
    public static AnnotationConfigApplicationContext create(CacheWiring wiring, AuthorizationService delegate) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean("authorizationServiceDelegate", AuthorizationService.class, () -> delegate);
        if (wiring == CacheWiring.SERVICE) {
            context.registerBean("cacheManager", CacheManager.class, CachingContexts::serviceCacheManager);
            MapPropertySource serviceProperties = new MapPropertySource("service", SERVICE_CACHE_PROPERTIES);
            context.getEnvironment().getPropertySources().addFirst(serviceProperties);
        }
        context.register(CachingAuthorizationServiceConfiguration.class);
        context.refresh();
        return context;
    }

    private static CacheManager serviceCacheManager() {
        CaffeineCacheManager cacheManager = new CaffeineCacheManager();
        cacheManager.setCacheSpecification(SERVICE_CACHE_SPECIFICATION);
        return cacheManager;
    }
}
