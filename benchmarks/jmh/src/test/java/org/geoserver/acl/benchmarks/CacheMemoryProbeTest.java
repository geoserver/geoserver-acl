/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;
import org.geoserver.acl.benchmarks.CacheMemoryProbe.MemoryReport;
import org.geoserver.acl.benchmarks.RequestKeys.Size;
import org.junit.jupiter.api.Test;

class CacheMemoryProbeTest {

    // each cached key holds its own copy of the geometries, at least one state
    @Test
    void probeCountsDecisionCopies() throws IOException {
        MemoryReport report = CacheMemoryProbe.measure(CacheWiring.PLUGIN, Size.SMALL, 1000);

        assertThat(report.keys()).isEqualTo(1000);
        assertThat(report.bytesPerKey()).isGreaterThan(smallestStateBytes("100m"));
        assertThat(report.heapAfterBytes()).isGreaterThan(report.heapBeforeBytes());
        assertThat(report.pointsPerKey()).isPositive();
    }

    // the large size holds the geometries as published, the small one simplified to about 100 m
    @Test
    void largeKeysHoldMorePoints() {
        MemoryReport small = CacheMemoryProbe.measure(CacheWiring.PLUGIN, Size.SMALL, 100);
        MemoryReport large = CacheMemoryProbe.measure(CacheWiring.PLUGIN, Size.LARGE, 100);

        assertThat(large.pointsPerKey()).isGreaterThan(small.pointsPerKey());
    }

    private static long smallestStateBytes(String profile) throws IOException {
        Path directory = StateGeometries.defaultManifest().resolveSibling(profile);
        try (Stream<Path> files = Files.list(directory)) {
            return files.mapToLong(CacheMemoryProbeTest::size).min().orElseThrow();
        }
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
