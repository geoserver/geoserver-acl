/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.geolatte.geom.MultiPolygon;
import org.geolatte.geom.Polygon;
import org.geolatte.geom.Position;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.domain.rules.GrantType;

/**
 * The authorization decisions answered by the stub service: access granted within the states of the roles. The
 * area holds the polygons of the states side by side, without a union: the benchmarks measure the cache, not
 * the geometry library.
 */
public final class Decisions {

    private final StateGeometries geometries;
    private final RequestKeys keys;

    private Decisions(StateGeometries geometries, RequestKeys keys) {
        this.geometries = geometries;
        this.keys = keys;
    }

    public static Decisions of(StateGeometries geometries, RequestKeys keys) {
        return new Decisions(geometries, keys);
    }

    /** A new decision on each call, as each load of the service builds its own. */
    public AccessInfo forRoles(Set<String> roles) {
        return allowWithin(areaOf(roles));
    }

    /** Access granted within an area. */
    public static AccessInfo allowWithin(MultiPolygon<?> area) {
        return AccessInfo.builder().grant(GrantType.ALLOW).intersectArea(area).build();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private MultiPolygon<?> areaOf(Set<String> roles) {
        List<Polygon> polygons = new ArrayList<>();
        for (String role : new TreeSet<>(roles)) {
            MultiPolygon<?> state = geometries.get(keys.rolesState(role));
            for (int index = 0; index < state.getNumGeometries(); index++) {
                polygons.add(state.getGeometryN(index));
            }
        }
        Polygon<Position>[] components = polygons.toArray(new Polygon[0]);
        return new MultiPolygon<>(components);
    }
}
