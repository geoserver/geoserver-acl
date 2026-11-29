/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The size of an access decision for each state, geometry profile and encoding, gzipped or not. Writes
 * encoding-sizes.json in the directory given as argument.
 */
public final class EncodingSizesReport {

    public record EncodingSize(String profile, String state, int points, Encoding encoding, boolean gzip, long bytes) {}

    private static final List<String> PROFILES = List.of("100m", "full");
    private static final boolean[] GZIP = {false, true};

    private EncodingSizesReport() {}

    public static void main(String[] args) {
        ResultFiles.writeJson(Path.of(args[0]), "encoding-sizes.json", rows());
    }

    public static List<EncodingSize> rows() {
        List<EncodingSize> rows = new ArrayList<>();
        for (String profile : PROFILES) {
            StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), profile);
            for (String state : geometries.slugs()) {
                rows.addAll(sizesOf(geometries, profile, state));
            }
        }
        return rows;
    }

    private static List<EncodingSize> sizesOf(StateGeometries geometries, String profile, String state) {
        List<EncodingSize> sizes = new ArrayList<>();
        for (Encoding encoding : Encoding.values()) {
            for (boolean gzip : GZIP) {
                byte[] encoded = EncodedDecisions.encode(Decisions.allowWithin(geometries.get(state)), encoding, gzip);
                sizes.add(new EncodingSize(profile, state, geometries.points(state), encoding, gzip, encoded.length));
            }
        }
        return sizes;
    }
}
