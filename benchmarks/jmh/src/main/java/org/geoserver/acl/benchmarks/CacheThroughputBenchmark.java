/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.benchmarks.RequestKeys.Size;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.annotations.Threads;
import org.openjdk.jmh.infra.ThreadParams;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * Throughput and latency of the authorization cache: eight threads ask for access decisions with Zipf
 * popularity, and the misses load from a delegate taking a fixed time.
 */
@State(Scope.Benchmark)
@BenchmarkMode({Mode.Throughput, Mode.SampleTime})
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Threads(8)
public class CacheThroughputBenchmark {

    static final long SEED = 1;
    static final double ZIPF_S = 1.0;

    @Param({"SERVICE", "PLUGIN"})
    public CacheWiring wiring;

    @Param({"SMALL", "LARGE"})
    public Size size;

    @Param({"1000", "10000"})
    public int delegateLatencyMicros;

    RequestKeys keys;
    private AnnotationConfigApplicationContext context;
    private AuthorizationService service;

    @Setup(Level.Trial)
    public void createCache() {
        keys = RequestKeys.generate(size, SEED, ZIPF_S);
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), size.profile());
        Duration latency = Duration.ofNanos(TimeUnit.MICROSECONDS.toNanos(delegateLatencyMicros));
        StubAuthorizationService delegate = new StubAuthorizationService(Decisions.of(geometries, keys), latency);
        context = CachingContexts.create(wiring, delegate);
        service = context.getBean(AuthorizationService.class);
    }

    @TearDown(Level.Trial)
    public void closeCache() {
        context.close();
    }

    @State(Scope.Thread)
    public static class ThreadKeys {
        KeyCursor cursor;

        @Setup(Level.Trial)
        public void generate(CacheThroughputBenchmark benchmark, ThreadParams thread) {
            cursor = new KeyCursor(benchmark.keys, thread.getThreadIndex());
        }
    }

    @Benchmark
    public AccessInfo getAccessInfo(ThreadKeys keys) {
        return service.getAccessInfo(keys.cursor.next());
    }
}
