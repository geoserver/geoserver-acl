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
import org.geoserver.acl.domain.rules.RuleEvent;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Group;
import org.openjdk.jmh.annotations.GroupThreads;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.TearDown;
import org.openjdk.jmh.infra.ThreadParams;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;

/**
 * Latency of readers while rule changes evict the cache: seven threads ask for access decisions, and one thread
 * publishes a rule event at a fixed interval. Each event empties the cache, as a rule change does in the service.
 */
@State(Scope.Group)
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class CacheEvictionBenchmark {

    private static final Duration DELEGATE_LATENCY = Duration.ofMillis(1);

    @Param({"SERVICE", "PLUGIN"})
    public CacheWiring wiring;

    @Param({"SMALL", "LARGE"})
    public Size size;

    @Param({"100", "1000"})
    public int evictIntervalMillis;

    RequestKeys keys;
    private AnnotationConfigApplicationContext context;
    private AuthorizationService service;

    @Setup(Level.Trial)
    public void createCache() {
        keys = RequestKeys.generate(size, CacheThroughputBenchmark.SEED, CacheThroughputBenchmark.ZIPF_S);
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), size.profile());
        Decisions decisions = Decisions.of(geometries, keys);
        context = CachingContexts.create(wiring, new StubAuthorizationService(decisions, DELEGATE_LATENCY));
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
        public void generate(CacheEvictionBenchmark benchmark, ThreadParams thread) {
            cursor = new KeyCursor(benchmark.keys, thread.getThreadIndex());
        }
    }

    @Benchmark
    @Group("eviction")
    @GroupThreads(7)
    public AccessInfo read(ThreadKeys keys) {
        return service.getAccessInfo(keys.cursor.next());
    }

    /** Its own samples hold the interval: the readers are the measure. */
    @Benchmark
    @Group("eviction")
    @GroupThreads(1)
    public void evict() throws InterruptedException {
        context.publishEvent(RuleEvent.deleted("1"));
        Thread.sleep(evictIntervalMillis);
    }
}
