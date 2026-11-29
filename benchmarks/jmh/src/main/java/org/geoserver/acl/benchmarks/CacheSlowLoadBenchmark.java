/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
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
 * What a slow load holds up. One thread loads new keys that take 50 ms each, as a query stuck on the database.
 * Six threads load other new keys taking 1 ms, and one thread publishes rule events.
 *
 * <p>The cache answers present keys without locking: readers of cached keys never wait behind a load. A load
 * holds the lock of its hash bin until it ends. Other misses landing in that bin wait for it, and an eviction
 * waits for it while emptying the cache bin by bin. The latency of the misses and of the events shows those
 * waits.
 */
@State(Scope.Group)
@BenchmarkMode(Mode.SampleTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class CacheSlowLoadBenchmark {

    private static final Duration SLOW_LOAD = Duration.ofMillis(50);
    private static final Duration LOAD = Duration.ofMillis(1);
    private static final String SLOW_USER_PREFIX = "slow-";

    @Param({"SERVICE", "PLUGIN"})
    public CacheWiring wiring;

    private List<AccessRequest> templates;
    private AnnotationConfigApplicationContext context;
    private AuthorizationService service;

    @Setup(Level.Trial)
    public void createCache() {
        RequestKeys keys =
                RequestKeys.generate(Size.SMALL, CacheThroughputBenchmark.SEED, CacheThroughputBenchmark.ZIPF_S);
        templates = keys.distinctAccessRequests(1000);
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), Size.SMALL.profile());
        StubAuthorizationService delegate = new StubAuthorizationService(Decisions.of(geometries, keys), LOAD);
        delegate.slowFor(request -> request.user().startsWith(SLOW_USER_PREFIX), SLOW_LOAD);
        context = CachingContexts.create(wiring, delegate);
        service = context.getBean(AuthorizationService.class);
    }

    @TearDown(Level.Trial)
    public void closeCache() {
        context.close();
    }

    /** Requests never asked before: a template request with a user name of its own. */
    @State(Scope.Thread)
    public static class NewKeys {
        private String userPrefix;
        private long next;

        @Setup(Level.Trial)
        public void start(ThreadParams thread) {
            userPrefix = "thread" + thread.getThreadIndex() + "-";
        }

        AccessRequest next(List<AccessRequest> templates, String prefix) {
            AccessRequest template = templates.get((int) (next % templates.size()));
            String user = prefix + userPrefix + next++;
            return template.withUser(user);
        }
    }

    @Benchmark
    @Group("slowLoad")
    @GroupThreads(1)
    public AccessInfo slowMiss(NewKeys keys) {
        return service.getAccessInfo(keys.next(templates, SLOW_USER_PREFIX));
    }

    @Benchmark
    @Group("slowLoad")
    @GroupThreads(6)
    public AccessInfo otherMiss(NewKeys keys) {
        return service.getAccessInfo(keys.next(templates, "miss-"));
    }

    @Benchmark
    @Group("slowLoad")
    @GroupThreads(1)
    public void evict() {
        context.publishEvent(RuleEvent.deleted("1"));
    }
}
