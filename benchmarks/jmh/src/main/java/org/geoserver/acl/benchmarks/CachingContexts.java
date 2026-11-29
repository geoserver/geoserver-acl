/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.config.authorization.cache.CachingAuthorizationServiceConfiguration;
import org.springframework.cache.CacheManager;
import org.springframework.cache.caffeine.CaffeineCacheManager;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * Spring contexts holding the caching authorization service in front of a delegate, wired as in the service or
 * as in the plugin. They only use the configuration class and the events, present in each release since 3.0.5,
 * and never construct the caching service themselves.
 */
public final class CachingContexts {

    /** The cache specification of the service, in its application.yml. */
    static final String SERVICE_CACHE_SPECIFICATION = "softValues,initialCapacity=10000,recordStats";

    private CachingContexts() {}

    /** A refreshed context: its primary AuthorizationService is the caching one. */
    public static AnnotationConfigApplicationContext create(CacheWiring wiring, AuthorizationService delegate) {
        AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
        context.registerBean("authorizationServiceDelegate", AuthorizationService.class, () -> delegate);
        if (wiring == CacheWiring.SERVICE) {
            context.registerBean("cacheManager", CacheManager.class, CachingContexts::serviceCacheManager);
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
