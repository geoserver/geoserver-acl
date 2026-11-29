/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import com.github.benmanes.caffeine.cache.Weigher;
import java.util.Collection;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.domain.rules.LayerAttribute;
import org.jspecify.annotations.Nullable;

/**
 * Weighs a cached data access decision by an estimate of its bytes on the heap, key included: a fixed cost per
 * entry, the strings of the key and of the decision, its layer attributes, and the points of its intersect and clip
 * areas.
 *
 * <p>The costs come from cached entries measured on the heap of Java 25, with compressed references (heaps below
 * 32 GB). A typical key with a decision without geometries took 745 bytes, an attribute 145 bytes, a point 16.3
 * bytes. The estimate is 2 to 5% above these measures. It counts one byte per character, as for Latin-1 strings:
 * other strings take two.
 */
final class AccessInfoWeigher implements Weigher<AccessRequest, AccessInfo> {

    /** The cache entry, the key and the decision, without their strings, attributes and geometries. */
    static final int BASE_BYTES = 256;

    /** A string without its characters, with its place in a collection. */
    static final int STRING_BYTES = 48;

    /** A layer attribute without its strings, with its place in the set of attributes. */
    static final int ATTRIBUTE_BYTES = 24;

    static final int BYTES_PER_POINT = 17;

    @Override
    public int weigh(AccessRequest request, AccessInfo decision) {
        long bytes = BASE_BYTES + bytes(request) + bytes(decision);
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
        long points = points(decision.intersectArea()) + points(decision.clipArea());
        return styles + filters + rules + attributes + BYTES_PER_POINT * points;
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
        return STRING_BYTES + string.length();
    }

    private static long points(@Nullable Geometry<?> geometry) {
        if (geometry == null) {
            return 0;
        }
        return geometry.getNumPositions();
    }
}
