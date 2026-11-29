/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.geolatte.geom.ByteBuffer;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.MultiPolygon;
import org.geolatte.geom.codec.Wkb;

/** The German federal states of the benchmark data, as MultiPolygons of one geometry profile. */
public final class StateGeometries {

    private static final String DATA_PROPERTY = "acl.bench.data";
    private static final String DEFAULT_MANIFEST = "../data/de-states/manifest.json";

    private final Map<String, MultiPolygon<?>> geometries;
    private final Map<String, Integer> points;

    private StateGeometries(Map<String, MultiPolygon<?>> geometries, Map<String, Integer> points) {
        this.geometries = geometries;
        this.points = points;
    }

    /** The manifest named by the system property acl.bench.data, by default the one of this checkout. */
    public static Path defaultManifest() {
        return Path.of(System.getProperty(DATA_PROPERTY, DEFAULT_MANIFEST));
    }

    /** Reads the geometries of a profile, full or 100m. */
    public static StateGeometries load(Path manifestPath, String profile) {
        Manifest manifest = Manifest.read(manifestPath);
        Map<String, MultiPolygon<?>> geometries = new LinkedHashMap<>();
        Map<String, Integer> points = new LinkedHashMap<>();
        for (Manifest.State state : manifest.states()) {
            Manifest.ProfileFile file = state.profiles().get(profile);
            if (file == null) {
                throw new IllegalArgumentException("no profile " + profile + " for " + state.slug());
            }
            geometries.put(state.slug(), readMultiPolygon(manifestPath.resolveSibling(file.file())));
            points.put(state.slug(), file.points());
        }
        return new StateGeometries(geometries, points);
    }

    public MultiPolygon<?> get(String slug) {
        MultiPolygon<?> geometry = geometries.get(slug);
        if (geometry == null) {
            throw new IllegalArgumentException("no state " + slug);
        }
        return geometry;
    }

    public List<String> slugs() {
        return List.copyOf(geometries.keySet());
    }

    /** The number of points of a state, as listed in the manifest. */
    public int points(String slug) {
        return points.get(slug);
    }

    private static MultiPolygon<?> readMultiPolygon(Path ewkb) {
        try {
            Geometry<?> geometry = Wkb.fromWkb(ByteBuffer.from(Files.readAllBytes(ewkb)));
            return (MultiPolygon<?>) geometry;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
