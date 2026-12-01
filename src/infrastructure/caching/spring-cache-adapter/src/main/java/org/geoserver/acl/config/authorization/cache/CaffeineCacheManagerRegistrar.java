/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.cache.caffeine.CaffeineCacheManager;

/**
 * Registers the {@link AuthorizationCaches} in each {@link CaffeineCacheManager}, as soon as the manager is
 * initialized. Spring Boot binds the meters of a cache manager once, to the caches held by the manager at that
 * moment: a bean receiving the manager must find the ACL caches in it already, whatever the order of bean creation.
 */
final class CaffeineCacheManagerRegistrar implements BeanPostProcessor {

    private final ObjectProvider<AuthorizationCaches> caches;

    CaffeineCacheManagerRegistrar(ObjectProvider<AuthorizationCaches> caches) {
        this.caches = caches;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) {
        if (bean instanceof CaffeineCacheManager manager) {
            caches.getObject().registerIn(manager);
        }
        return bean;
    }
}
