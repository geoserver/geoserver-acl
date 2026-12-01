/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** The manifest of the German federal state geometries, written by the extraction in benchmarks/data. */
record Manifest(List<State> states) {

    record State(String name, String slug, List<String> neighbors, Map<String, ProfileFile> profiles) {}

    /** One geometry file of a state. The path is relative to the manifest. */
    record ProfileFile(String file, int points, String sha256) {}

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    static Manifest read(Path path) {
        try {
            return MAPPER.readValue(Files.readAllBytes(path), Manifest.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    State state(String slug) {
        return states.stream()
                .filter(state -> state.slug().equals(slug))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("no state " + slug));
    }
}
