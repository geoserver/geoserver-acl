/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

/** The two configurations of the authorization cache. */
public enum CacheWiring {
    /** As in the ACL service: caches from a CaffeineCacheManager configured in application.yml, without expiry. */
    SERVICE,
    /** As in the GeoServer plugin: no cache manager, caches built with soft values and a time to live. */
    PLUGIN
}
