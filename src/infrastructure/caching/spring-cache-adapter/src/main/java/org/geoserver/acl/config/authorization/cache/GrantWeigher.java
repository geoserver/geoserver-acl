/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import com.github.benmanes.caffeine.cache.Weigher;
import java.util.Collection;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.cache.CachedGrant;
import org.geoserver.acl.authorization.cache.GeometryId;
import org.geoserver.acl.domain.rules.LayerAttribute;
import org.jspecify.annotations.Nullable;

/**
 * Weighs a cached data access decision by an estimate of its bytes on the heap, key included: a fixed cost per
 * entry, the strings of the key and of the decision, its layer attributes, and the ids of its areas. The areas have
 * their own cache, weighed by {@link AreaWeigher}.
 *
 * <p>The costs come from cached entries measured on the heap of Java 25, with compressed references (heaps below
 * 32 GB). A typical key with a decision took 774 to 789 bytes, 822 with two area ids, and an attribute 145 bytes.
 * The estimate is 1 to 5% above these measures. It counts one byte per character, as for Latin-1 strings: other
 * strings take two.
 */
final class GrantWeigher implements Weigher<AccessRequest, CachedGrant> {

    /** The cache entry, the key, the cached grant and its decision, without their strings, attributes and ids. */
    static final int BASE_BYTES = 288;

    /** A string without its characters, with its place in a collection. */
    static final int STRING_BYTES = 48;

    /** A layer attribute without its strings, with its place in the set of attributes. */
    static final int ATTRIBUTE_BYTES = 24;

    /** A {@link GeometryId}, with its reference. */
    static final int ID_BYTES = 32;

    @Override
    public int weigh(AccessRequest request, CachedGrant grant) {
        long bytes = BASE_BYTES + bytes(request) + bytes(grant.decision()) + idBytes(grant);
        return toWeight(bytes);
    }

    static int toWeight(long bytes) {
        return (int) Math.min(bytes, Integer.MAX_VALUE);
    }

    private static long bytes(AccessRequest request) {
        long user = bytes(request.user()) + bytes(request.roles()) + bytes(request.sourceAddress());
        long service = bytes(request.service()) + bytes(request.request()) + bytes(request.subfield());
        long layer = bytes(request.workspace()) + bytes(request.layer());
        return user + service + layer;
    }

    private static long bytes(AccessInfo decision) {
        long styles = bytes(decision.defaultStyle()) + bytes(decision.allowedStyles());
        long filters = bytes(decision.cqlFilterRead()) + bytes(decision.cqlFilterWrite());
        long rules = bytes(decision.matchingRules());
        long attributes = attributeBytes(decision.attributes());
        return styles + filters + rules + attributes;
    }

    private static long idBytes(CachedGrant grant) {
        return idBytes(grant.intersectAreaId()) + idBytes(grant.clipAreaId());
    }

    private static long idBytes(@Nullable GeometryId id) {
        if (id == null) {
            return 0;
        }
        return ID_BYTES;
    }

    private static long attributeBytes(Collection<LayerAttribute> attributes) {
        long bytes = 0;
        for (LayerAttribute attribute : attributes) {
            bytes += ATTRIBUTE_BYTES + bytes(attribute.name()) + bytes(attribute.dataType());
        }
        return bytes;
    }

    private static long bytes(Collection<String> strings) {
        long bytes = 0;
        for (String string : strings) {
            bytes += bytes(string);
        }
        return bytes;
    }

    private static long bytes(@Nullable String string) {
        if (string == null) {
            return 0;
        }
        return (long) STRING_BYTES + string.length();
    }
}
