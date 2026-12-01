/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.nio.file.Path;
import tools.jackson.databind.json.JsonMapper;

/** Writes the results of the reports next to the results of JMH. */
final class ResultFiles {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private ResultFiles() {}

    static void writeJson(Path directory, String name, Object value) {
        Path file = directory.resolve(name);
        MAPPER.writerWithDefaultPrettyPrinter().writeValue(file.toFile(), value);
        System.out.println("written: " + file);
    }
}
