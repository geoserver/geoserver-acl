/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import lombok.NonNull;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.AccessInfo;
import org.jspecify.annotations.Nullable;

/**
 * A cached data access decision without its areas, and the ids of its areas in the cache of shared areas. Equal
 * areas of several decisions are held once.
 *
 * @param decision the decision, without its areas when their ids are set
 * @param intersectAreaId the id of the intersect area of the decision, null if it has none
 * @param clipAreaId the id of the clip area of the decision, null if it has none
 */
public record CachedGrant(
        @NonNull AccessInfo decision, @Nullable GeometryId intersectAreaId, @Nullable GeometryId clipAreaId) {

    boolean hasAreas() {
        return intersectAreaId != null || clipAreaId != null;
    }

    AccessInfo withAreas(@Nullable Geometry<?> intersectArea, @Nullable Geometry<?> clipArea) {
        return decision.withIntersectArea(intersectArea).withClipArea(clipArea);
    }
}
