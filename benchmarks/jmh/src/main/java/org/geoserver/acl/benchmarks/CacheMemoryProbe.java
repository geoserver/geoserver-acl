/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryMXBean;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.geolatte.geom.Geometry;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.benchmarks.RequestKeys.Size;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * The live heap held by the authorization cache, per cached key, and the points of the geometries of the cached
 * decisions. Writes cache-memory.json in the directory given as argument, for both wirings, both sizes and 1,000,
 * 5,000 and 10,000 keys. The small size has 6,000 distinct keys: its last row holds them all.
 *
 * <p>Run it in a JVM of its own with a large heap, for example -Xmx16g. The probe lifts the weight limit of the
 * cache, but up to 3.0.5 a heap close to full clears the soft values of the cache, and the probe would measure
 * fewer decisions.
 */
public final class CacheMemoryProbe {

    public record MemoryReport(
            int keys, long heapBeforeBytes, long heapAfterBytes, long bytesPerKey, long pointsPerKey) {}

    record Row(
            CacheWiring wiring,
            Size size,
            int keys,
            long heapBeforeBytes,
            long heapAfterBytes,
            long bytesPerKey,
            long pointsPerKey) {}

    private static final int[] KEY_COUNTS = {1000, 5000, 10_000};
    private static final int GC_RUNS = 3;
    // The caches of the plugin expire after 30 s: filling the large size takes longer.
    private static final String PLUGIN_TTL_PROPERTY = "geoserver.acl.client.cache.ttl";
    private static final String PROBE_TTL = "PT1H";
    // The weight limit of the cache is a share of the heap: the probe measures what it fills, without evictions.
    private static final String MAX_WEIGHT_PROPERTY = "geoserver.acl.client.cache.max-weight";
    private static final String PROBE_MAX_WEIGHT = "1TB";

    private CacheMemoryProbe() {}

    public static void main(String[] args) {
        List<Row> rows = new ArrayList<>();
        for (CacheWiring wiring : CacheWiring.values()) {
            for (Size size : Size.values()) {
                for (int keys : KEY_COUNTS) {
                    MemoryReport report = measure(wiring, size, keys);
                    System.out.printf(
                            "%s %s %d keys: %d bytes per key%n", wiring, size, report.keys(), report.bytesPerKey());
                    rows.add(new Row(
                            wiring,
                            size,
                            report.keys(),
                            report.heapBeforeBytes(),
                            report.heapAfterBytes(),
                            report.bytesPerKey(),
                            report.pointsPerKey()));
                }
            }
        }
        ResultFiles.writeJson(Path.of(args[0]), "cache-memory.json", rows);
    }

    /** Fills a cache with distinct keys and compares the live heap before and after. */
    public static MemoryReport measure(CacheWiring wiring, Size size, int keyCount) {
        String previousTtl = System.setProperty(PLUGIN_TTL_PROPERTY, PROBE_TTL);
        String previousMaxWeight = System.setProperty(MAX_WEIGHT_PROPERTY, PROBE_MAX_WEIGHT);
        try {
            return fillAndMeasure(wiring, size, keyCount);
        } finally {
            restoreProperty(PLUGIN_TTL_PROPERTY, previousTtl);
            restoreProperty(MAX_WEIGHT_PROPERTY, previousMaxWeight);
        }
    }

    private static MemoryReport fillAndMeasure(CacheWiring wiring, Size size, int keyCount) {
        RequestKeys keys = RequestKeys.generate(size, CacheThroughputBenchmark.SEED, CacheThroughputBenchmark.ZIPF_S);
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), size.profile());
        List<AccessRequest> requests = keys.distinctAccessRequests(Math.min(keyCount, keys.distinctCount()));
        CopyingAuthorizationService delegate =
                new CopyingAuthorizationService(Decisions.of(geometries, keys), requests);
        try (AnnotationConfigApplicationContext context = CachingContexts.create(wiring, delegate)) {
            AuthorizationService service = context.getBean(AuthorizationService.class);
            long before = usedHeapAfterGc();
            long points = 0;
            for (AccessRequest request : requests) {
                points += points(service.getAccessInfo(request));
            }
            long after = usedHeapAfterGc();
            int count = requests.size();
            return new MemoryReport(count, before, after, (after - before) / count, points / count);
        }
    }

    private static long points(AccessInfo decision) {
        return points(decision.intersectArea()) + points(decision.clipArea());
    }

    private static long points(Geometry<?> geometry) {
        if (geometry == null) {
            return 0;
        }
        return geometry.getNumPositions();
    }

    private static long usedHeapAfterGc() {
        MemoryMXBean memory = ManagementFactory.getMemoryMXBean();
        for (int run = 0; run < GC_RUNS; run++) {
            System.gc();
        }
        return memory.getHeapMemoryUsage().getUsed();
    }

    private static void restoreProperty(String property, String previousValue) {
        if (previousValue == null) {
            System.clearProperty(property);
        } else {
            System.setProperty(property, previousValue);
        }
    }

    /**
     * Answers with a decoded copy of the decision of the roles, as the plugin holds after reading a response, and
     * as the service holds after computing one. The encoded decisions are ready before the measure starts.
     */
    private static final class CopyingAuthorizationService extends StubAuthorizationService {

        private final Map<Set<String>, byte[]> encodedByRoles = new HashMap<>();

        CopyingAuthorizationService(Decisions decisions, List<AccessRequest> requests) {
            super(decisions, Duration.ZERO);
            for (AccessRequest request : requests) {
                encodedByRoles.computeIfAbsent(request.roles(), roles -> encode(decisions, roles));
            }
        }

        @Override
        public AccessInfo getAccessInfo(AccessRequest request) {
            return EncodedDecisions.decode(encodedByRoles.get(request.roles()), Encoding.SMILE_WKB, false);
        }

        private static byte[] encode(Decisions decisions, Set<String> roles) {
            return EncodedDecisions.encode(decisions.forRoles(roles), Encoding.SMILE_WKB, false);
        }
    }
}
