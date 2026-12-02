/* (c) 2024  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.codec.Wkt;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AccessSummary;
import org.geoserver.acl.authorization.AccessSummaryRequest;
import org.geoserver.acl.authorization.AdminAccessInfo;
import org.geoserver.acl.authorization.AdminAccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.domain.adminrules.AdminRule;
import org.geoserver.acl.domain.adminrules.AdminRuleEvent;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.domain.rules.RuleEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.stubbing.Answer;

class CachingAuthorizationServiceTest {

    private static final long TIMEOUT_SECONDS = 5;

    private static final String AREA = "SRID=4326;MULTIPOLYGON(((0 0,0 10,10 10,10 0,0 0)))";
    private static final String OTHER_AREA = "SRID=4326;MULTIPOLYGON(((0 0,0 5,5 5,5 0,0 0)))";

    private CachingAuthorizationService caching;
    private AuthorizationService delegate;
    private AsyncCache<AccessRequest, CachedGrant> grantsCache;
    private AsyncCache<GeometryId, Geometry<?>> areasCache;
    private AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccessCache;
    private AsyncCache<AccessSummaryRequest, AccessSummary> viewablesCache;
    private final ExecutorService loadExecutor = Executors.newCachedThreadPool();
    private final ExecutorService callers = Executors.newCachedThreadPool();
    private Duration waitTimeout;

    @BeforeEach
    void setUp() {
        delegate = mock(AuthorizationService.class);
        grantsCache = Caffeine.newBuilder().buildAsync();
        areasCache = Caffeine.newBuilder().buildAsync();
        adminAccessCache = Caffeine.newBuilder().buildAsync();
        viewablesCache = Caffeine.newBuilder().buildAsync();
        caching = newCachingService();
    }

    @AfterEach
    void tearDown() {
        callers.shutdownNow();
        loadExecutor.shutdownNow();
    }

    private CachingAuthorizationService newCachingService() {
        return new CachingAuthorizationService(
                delegate, dataAccessCaches(), adminAccessCache, viewablesCache, loadExecutor, waitTimeout);
    }

    private DataAccessCaches dataAccessCaches() {
        return new DataAccessCaches(grantsCache, areasCache, new AreaBudget(Long.MAX_VALUE));
    }

    @Test
    void testCachingAuthorizationService() {
        Class<NullPointerException> npe = NullPointerException.class;
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(
                        null, dataAccessCaches(), adminAccessCache, viewablesCache, loadExecutor, null));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(
                        delegate, null, adminAccessCache, viewablesCache, loadExecutor, null));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(
                        delegate, dataAccessCaches(), null, viewablesCache, loadExecutor, null));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(
                        delegate, dataAccessCaches(), adminAccessCache, null, loadExecutor, null));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(
                        delegate, dataAccessCaches(), adminAccessCache, viewablesCache, null, null));
    }

    @Test
    void testGetAccessInfo() {
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        AccessInfo expected = AccessInfo.DENY_ALL.withMatchingRules(List.of("1", "2"));
        when(delegate.getAccessInfo(req)).thenReturn(expected);

        AccessInfo r1 = caching.getAccessInfo(req);
        AccessInfo r2 = caching.getAccessInfo(req);
        AccessInfo r3 = caching.getAccessInfo(req);
        assertSame(expected, r1);
        assertSame(r1, r2);
        assertSame(r2, r3);
        assertSame(expected, grantsMap().get(req).decision());
        verify(delegate, times(1)).getAccessInfo(req);
    }

    @Test
    void testGetAdminAuthorization() {
        AdminAccessRequest req = AdminAccessRequest.builder()
                .roles("ROLE_AUTHENTICATED")
                .workspace("test")
                .build();
        AdminAccessInfo expected = AdminAccessInfo.builder()
                .admin(false)
                .workspace("test")
                .matchingAdminRule("1")
                .build();
        when(delegate.getAdminAuthorization(req)).thenReturn(expected);

        AdminAccessInfo r1 = caching.getAdminAuthorization(req);
        AdminAccessInfo r2 = caching.getAdminAuthorization(req);
        AdminAccessInfo r3 = caching.getAdminAuthorization(req);
        assertSame(expected, r1);
        assertSame(r1, r2);
        assertSame(r2, r3);
        assertSame(expected, adminAccessCache.synchronous().getIfPresent(req));
        verify(delegate, times(1)).getAdminAuthorization(req);
    }

    // a rule change during a load must not leave the decision of the old rules in the cache
    @Test
    void testClearDuringLoad() throws Exception {
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        AccessInfo before = AccessInfo.DENY_ALL.withMatchingRules(List.of("1"));
        AccessInfo after = AccessInfo.ALLOW_ALL.withMatchingRules(List.of("2"));
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> answerWhenReleased(loading, release, before))
                .thenReturn(after);

        Future<AccessInfo> first = callers.submit(() -> caching.getAccessInfo(req));
        await(loading);
        caching.onRuleEventEvictAll(RuleEvent.updated(Rule.allow().withId("r1")));
        release.countDown();

        assertThat(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isSameAs(before);
        assertThat(caching.getAccessInfo(req)).isSameAs(after);
    }

    @Test
    void testSameKeyOneLoad() throws Exception {
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        AccessInfo expected = AccessInfo.ALLOW_ALL.withMatchingRules(List.of("1"));
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req)).thenAnswer(invocation -> answerWhenReleased(loading, release, expected));

        Future<AccessInfo> first = callers.submit(() -> caching.getAccessInfo(req));
        await(loading);
        FutureTask<AccessInfo> second = new FutureTask<>(() -> caching.getAccessInfo(req));
        Thread secondCaller = new Thread(second);
        secondCaller.start();
        awaitWaiting(secondCaller);
        release.countDown();

        assertThat(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isSameAs(expected);
        assertThat(second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isSameAs(expected);
        verify(delegate, times(1)).getAccessInfo(req);
    }

    @Test
    void testOtherKeyNoWait() throws Exception {
        AccessRequest blocked = AccessRequest.builder().roles("ROLE_A").build();
        AccessRequest other = AccessRequest.builder().roles("ROLE_B").build();
        AccessInfo expected = AccessInfo.ALLOW_ALL.withMatchingRules(List.of("2"));
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(blocked))
                .thenAnswer(invocation -> answerWhenReleased(loading, release, AccessInfo.DENY_ALL));
        when(delegate.getAccessInfo(other)).thenReturn(expected);

        Future<AccessInfo> first = callers.submit(() -> caching.getAccessInfo(blocked));
        await(loading);
        Future<AccessInfo> second = callers.submit(() -> caching.getAccessInfo(other));

        assertThat(second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isSameAs(expected);
        release.countDown();
        assertThat(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isSameAs(AccessInfo.DENY_ALL);
    }

    // a cancellation is an IllegalStateException with the same message: the type must match exactly
    @Test
    void testFailedLoadNotCached() {
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        AccessInfo expected = AccessInfo.ALLOW_ALL.withMatchingRules(List.of("1"));
        when(delegate.getAccessInfo(req))
                .thenThrow(new IllegalStateException("service unavailable"))
                .thenReturn(expected);

        assertThatThrownBy(() -> caching.getAccessInfo(req))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("service unavailable");
        assertThat(caching.getAccessInfo(req)).isSameAs(expected);
        verify(delegate, times(2)).getAccessInfo(req);
    }

    // a time-to-live of zero is how vanilla GeoServer turns the cache off
    @Test
    void testZeroTtlKeepsNothing() {
        grantsCache = Caffeine.newBuilder().expireAfterWrite(Duration.ZERO).buildAsync();
        caching = newCachingService();
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        when(delegate.getAccessInfo(req)).thenReturn(AccessInfo.ALLOW_ALL);

        caching.getAccessInfo(req);
        caching.getAccessInfo(req);

        verify(delegate, times(2)).getAccessInfo(req);
        assertThat(grantsMap()).isEmpty();
    }

    // the caller reports the failure: Caffeine must not log a stack trace for each failed load
    @Test
    void testFailedLoadNotLogged() throws InterruptedException {
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        when(delegate.getAccessInfo(req)).thenThrow(new IllegalStateException("service unavailable"));
        List<LogRecord> warnings = new ArrayList<>();
        Handler handler = new Handler() {
            @Override
            public void publish(LogRecord logRecord) {
                warnings.add(logRecord);
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        Logger caffeine = Logger.getLogger("com.github.benmanes.caffeine.cache.LocalAsyncCache");
        caffeine.addHandler(handler);
        try {
            assertThatThrownBy(() -> caching.getAccessInfo(req)).isInstanceOf(IllegalStateException.class);
            awaitLoadCallbacks();
        } finally {
            caffeine.removeHandler(handler);
        }

        assertThat(warnings)
                .filteredOn(logRecord -> logRecord.getLevel().intValue() >= Level.WARNING.intValue())
                .isEmpty();
    }

    // a decision heavier than the whole cache is evicted at once, its caller still gets it
    @Test
    void testHeavyDecisionReturned() {
        grantsCache = Caffeine.newBuilder()
                .maximumWeight(1)
                .weigher((AccessRequest key, CachedGrant value) -> 10)
                .buildAsync();
        caching = newCachingService();
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        AccessInfo expected = AccessInfo.ALLOW_ALL.withMatchingRules(List.of("1"));
        when(delegate.getAccessInfo(req)).thenReturn(expected);

        assertThat(caching.getAccessInfo(req)).isSameAs(expected);
    }

    @Test
    void testEqualAreasShared() {
        AccessRequest req1 = request("ROLE_A").withLayer("l1");
        AccessRequest req2 = req1.withLayer("l2");
        when(delegate.getAccessInfo(any())).thenAnswer(invocation -> allowedIn(AREA));

        caching.getAccessInfo(req1);
        caching.getAccessInfo(req2);
        AccessInfo hit1 = caching.getAccessInfo(req1);
        AccessInfo hit2 = caching.getAccessInfo(req2);

        assertThat(hit1.intersectArea()).isSameAs(hit2.intersectArea());
        assertThat(areasMap()).hasSize(1);
    }

    @Test
    void testBothAreasShared() {
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> allowedIn(AREA).withClipArea(area(OTHER_AREA)));

        caching.getAccessInfo(req);
        AccessInfo hit = caching.getAccessInfo(req);

        assertThat(hit.intersectArea()).isEqualTo(area(AREA));
        assertThat(hit.clipArea()).isEqualTo(area(OTHER_AREA));
        assertThat(areasMap()).hasSize(2);
    }

    @Test
    void testClipOnlyArea() {
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req)).thenAnswer(invocation -> AccessInfo.ALLOW_ALL.withClipArea(area(AREA)));

        caching.getAccessInfo(req);
        AccessInfo hit = caching.getAccessInfo(req);

        assertThat(hit.intersectArea()).isNull();
        assertThat(hit.clipArea()).isEqualTo(area(AREA));
    }

    // level 2 may reject a new area at once: the caller of the load must not read it there
    @Test
    void testLoaderGetsOwnDecision() {
        AccessRequest req = request("ROLE_A");
        AccessInfo loaded = allowedIn(AREA);
        when(delegate.getAccessInfo(req)).thenReturn(loaded);

        assertThat(caching.getAccessInfo(req)).isSameAs(loaded);
    }

    @Test
    void testEvictedAreaReloadsOnce() throws Exception {
        List<AccessRequest> keys = Stream.of("l1", "l2", "l3", "l4")
                .map(layer -> request("ROLE_A").withLayer(layer))
                .toList();
        CountDownLatch reloading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        when(delegate.getAccessInfo(any())).thenAnswer(invocation -> {
            if (calls.incrementAndGet() > keys.size()) {
                return answerWhenReleased(reloading, release, allowedIn(AREA));
            }
            return allowedIn(AREA);
        });
        keys.forEach(key -> caching.getAccessInfo(key));
        keys.forEach(key -> caching.getAccessInfo(key));
        areasCache.synchronous().invalidateAll();

        List<FutureTask<AccessInfo>> hits = keys.stream()
                .map(key -> new FutureTask<>(() -> caching.getAccessInfo(key)))
                .toList();
        List<Thread> threads = hits.stream().map(Thread::new).toList();
        threads.forEach(Thread::start);
        await(reloading);
        for (Thread thread : threads) {
            awaitWaiting(thread);
        }
        release.countDown();

        for (FutureTask<AccessInfo> hit : hits) {
            assertThat(hit.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).intersectArea())
                    .isEqualTo(area(AREA));
        }
        verify(delegate, times(keys.size() + 1)).getAccessInfo(any());
    }

    @Test
    void testChangedAreaReloadsKey() {
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> allowedIn(AREA))
                .thenAnswer(invocation -> allowedIn(OTHER_AREA));
        caching.getAccessInfo(req);
        caching.getAccessInfo(req);
        areasCache.synchronous().invalidateAll();

        AccessInfo afterChange = caching.getAccessInfo(req);

        assertThat(afterChange.intersectArea()).isEqualTo(area(OTHER_AREA));
        assertThat(caching.getAccessInfo(req).intersectArea()).isEqualTo(area(OTHER_AREA));
    }

    // the caller that reloads may get the old decision, the next request must not
    @Test
    void testClearDuringAreaReload() throws Exception {
        AccessRequest req = request("ROLE_A");
        AccessInfo after = allowedIn(OTHER_AREA);
        CountDownLatch reloading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> allowedIn(AREA))
                .thenAnswer(invocation -> answerWhenReleased(reloading, release, allowedIn(AREA)))
                .thenReturn(after);
        caching.getAccessInfo(req);
        caching.getAccessInfo(req);
        areasCache.synchronous().invalidateAll();

        Future<AccessInfo> hit = callers.submit(() -> caching.getAccessInfo(req));
        await(reloading);
        caching.onRuleEventEvictAll(RuleEvent.updated(Rule.allow().withId("r1")));
        release.countDown();

        assertThat(hit.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).intersectArea()).isEqualTo(area(AREA));
        assertThat(caching.getAccessInfo(req)).isSameAs(after);
    }

    @Test
    void testFailedReloadNotKept() {
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> allowedIn(AREA))
                .thenThrow(new IllegalStateException("service unavailable"))
                .thenAnswer(invocation -> allowedIn(AREA));
        caching.getAccessInfo(req);
        caching.getAccessInfo(req);
        areasCache.synchronous().invalidateAll();

        assertThatThrownBy(() -> caching.getAccessInfo(req))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("service unavailable");
        assertThat(caching.getAccessInfo(req).intersectArea()).isEqualTo(area(AREA));
        verify(delegate, times(3)).getAccessInfo(req);
    }

    @Test
    void testClearEmptiesBothLevels() {
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req)).thenAnswer(invocation -> allowedIn(AREA));
        caching.getAccessInfo(req);
        caching.getAccessInfo(req);
        assertThat(areasMap()).hasSize(1);

        caching.onRuleEventEvictAll(RuleEvent.updated(Rule.allow().withId("r1")));

        assertThat(grantsMap()).isEmpty();
        assertThat(areasMap()).isEmpty();
    }

    // with a time-to-live of zero, the callers sharing a load must not reload its area from the empty level 2
    @Test
    void testZeroTtlSharedLoad() throws Exception {
        grantsCache = Caffeine.newBuilder().expireAfterWrite(Duration.ZERO).buildAsync();
        areasCache = Caffeine.newBuilder().expireAfterAccess(Duration.ZERO).buildAsync();
        caching = newCachingService();
        AccessRequest req = request("ROLE_A");
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> answerWhenReleased(loading, release, allowedIn(AREA)));

        Future<AccessInfo> first = callers.submit(() -> caching.getAccessInfo(req));
        await(loading);
        FutureTask<AccessInfo> second = new FutureTask<>(() -> caching.getAccessInfo(req));
        Thread secondCaller = new Thread(second);
        secondCaller.start();
        awaitWaiting(secondCaller);
        release.countDown();

        assertThat(first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).intersectArea()).isEqualTo(area(AREA));
        assertThat(second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS).intersectArea())
                .isEqualTo(area(AREA));
        verify(delegate, times(1)).getAccessInfo(req);
        assertThat(areasMap()).isEmpty();
    }

    // an area heavier than all of level 2 is evicted at once, each request still gets it
    @Test
    void testAreaAboveBudget() {
        areasCache = Caffeine.newBuilder()
                .maximumWeight(1)
                .weigher((GeometryId id, Geometry<?> area) -> 10)
                .buildAsync();
        caching = newCachingService();
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req)).thenAnswer(invocation -> allowedIn(AREA));

        for (int i = 0; i < 3; i++) {
            assertThat(caching.getAccessInfo(req).intersectArea()).isEqualTo(area(AREA));
        }
    }

    // GeoServer combines decisions: a made-up denial among them could lift the area limit of another
    @Test
    void testWaitTimeoutFails() {
        caching = withWaitTimeout(Duration.ofMillis(100));
        AccessRequest req = request("ROLE_A");
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req)).thenAnswer(blocked(release, AccessInfo.ALLOW_ALL));

        assertThatThrownBy(() -> caching.getAccessInfo(req))
                .isInstanceOf(DecisionTimeoutException.class)
                .hasMessageContaining("PT0.1S")
                .satisfies(timeout -> assertThat(timeout.getStackTrace()).isNotEmpty());
        assertThat(caching.timeouts()).isEqualTo(1);
        release.countDown();
    }

    // the load goes on after the timeout, and its decision serves the next requests
    @Test
    void testLateDecisionCached() throws Exception {
        caching = withWaitTimeout(Duration.ofMillis(100));
        AccessRequest req = request("ROLE_A");
        AccessInfo expected = AccessInfo.ALLOW_ALL.withMatchingRules(List.of("1"));
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req)).thenAnswer(blocked(release, expected));

        assertThatThrownBy(() -> caching.getAccessInfo(req)).isInstanceOf(DecisionTimeoutException.class);
        release.countDown();
        awaitLoadCallbacks();

        assertThat(caching.getAccessInfo(req)).isSameAs(expected);
        verify(delegate, times(1)).getAccessInfo(req);
    }

    @Test
    void testJoinerTimesOut() throws Exception {
        caching = withWaitTimeout(Duration.ofMillis(100));
        AccessRequest req = request("ROLE_A");
        CountDownLatch loading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> answerWhenReleased(loading, release, AccessInfo.ALLOW_ALL));

        Future<AccessInfo> first = callers.submit(() -> caching.getAccessInfo(req));
        await(loading);
        Future<AccessInfo> second = callers.submit(() -> caching.getAccessInfo(req));

        assertThatThrownBy(() -> first.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .hasCauseInstanceOf(DecisionTimeoutException.class);
        assertThatThrownBy(() -> second.get(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .hasCauseInstanceOf(DecisionTimeoutException.class);
        assertThat(caching.timeouts()).isEqualTo(2);
        verify(delegate, times(1)).getAccessInfo(req);
        release.countDown();
    }

    @Test
    void testAdminTimeoutFails() {
        caching = withWaitTimeout(Duration.ofMillis(100));
        AdminAccessRequest req =
                AdminAccessRequest.builder().roles("ROLE_A").workspace("ws").build();
        AdminAccessInfo admin =
                AdminAccessInfo.builder().workspace("ws").admin(true).build();
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAdminAuthorization(req)).thenAnswer(blocked(release, admin));

        assertThatThrownBy(() -> caching.getAdminAuthorization(req)).isInstanceOf(DecisionTimeoutException.class);
        release.countDown();
    }

    @Test
    void testSummaryTimeoutFails() {
        caching = withWaitTimeout(Duration.ofMillis(100));
        AccessSummaryRequest req =
                AccessSummaryRequest.builder().roles("ROLE_A").build();
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getUserAccessSummary(req)).thenAnswer(blocked(release, AccessSummary.of()));

        assertThatThrownBy(() -> caching.getUserAccessSummary(req)).isInstanceOf(DecisionTimeoutException.class);
        release.countDown();
    }

    // the caller stays interrupted, for its own code to stop
    @Test
    void testInterruptFails() throws Exception {
        caching = withWaitTimeout(Duration.ofSeconds(TIMEOUT_SECONDS));
        AccessRequest req = request("ROLE_A");
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req)).thenAnswer(blocked(release, AccessInfo.ALLOW_ALL));

        Future<Boolean> stillInterrupted = callers.submit(() -> {
            Thread.currentThread().interrupt();
            assertThatThrownBy(() -> caching.getAccessInfo(req)).isInstanceOf(DecisionTimeoutException.class);
            return Thread.currentThread().isInterrupted();
        });

        assertThat(stillInterrupted.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
        release.countDown();
    }

    // a load that fails in time is a failure, not a timeout
    @Test
    void testTimeoutKeepsFailure() {
        caching = withWaitTimeout(Duration.ofSeconds(TIMEOUT_SECONDS));
        AccessRequest req = request("ROLE_A");
        IllegalStateException failure = new IllegalStateException("service unavailable");
        when(delegate.getAccessInfo(req)).thenThrow(failure);

        assertThatThrownBy(() -> caching.getAccessInfo(req)).isSameAs(failure);
        assertThat(caching.timeouts()).isZero();
    }

    // a hit whose area left the cache waits for the area with the same limit, and its decision stays cached
    @Test
    void testAreaReloadTimesOut() throws Exception {
        caching = withWaitTimeout(Duration.ofMillis(100));
        AccessRequest req = request("ROLE_A");
        CountDownLatch release = new CountDownLatch(1);
        when(delegate.getAccessInfo(req))
                .thenAnswer(invocation -> allowedIn(AREA))
                .thenAnswer(blocked(release, allowedIn(AREA)));
        caching.getAccessInfo(req);
        // the hit waits for the stored decision, whose area is then in the cache
        caching.getAccessInfo(req);
        areasCache.synchronous().invalidateAll();

        assertThatThrownBy(() -> caching.getAccessInfo(req)).isInstanceOf(DecisionTimeoutException.class);
        assertThat(caching.timeouts()).isEqualTo(1);
        release.countDown();
        awaitLoadCallbacks();

        assertThat(caching.getAccessInfo(req).intersectArea()).isEqualTo(area(AREA));
        verify(delegate, times(2)).getAccessInfo(req);
    }

    // a load rejected by a full executor fails its request, and leaves nothing in the cache
    @Test
    void testRejectedLoadFails() {
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req)).thenReturn(AccessInfo.ALLOW_ALL);
        AtomicBoolean full = new AtomicBoolean(true);
        Executor fullOnce = load -> {
            if (full.getAndSet(false)) {
                throw new RejectedExecutionException("queue full");
            }
            loadExecutor.execute(load);
        };
        waitTimeout = Duration.ofSeconds(1);
        caching = new CachingAuthorizationService(
                delegate, dataAccessCaches(), adminAccessCache, viewablesCache, fullOnce, waitTimeout);

        assertThatThrownBy(() -> caching.getAccessInfo(req)).isInstanceOf(RejectedExecutionException.class);
        assertThat(caching.getAccessInfo(req)).isSameAs(AccessInfo.ALLOW_ALL);
    }

    // a timeout too long to count in nanoseconds waits as long as it can, instead of failing each request
    @Test
    void testHugeWaitTimeout() {
        caching = withWaitTimeout(ChronoUnit.FOREVER.getDuration());
        AccessRequest req = request("ROLE_A");
        when(delegate.getAccessInfo(req)).thenReturn(AccessInfo.ALLOW_ALL);

        assertThat(caching.getAccessInfo(req)).isSameAs(AccessInfo.ALLOW_ALL);
    }

    private CachingAuthorizationService withWaitTimeout(Duration timeout) {
        waitTimeout = timeout;
        return newCachingService();
    }

    private static <T> Answer<T> blocked(CountDownLatch release, T answer) {
        return invocation -> answerWhenReleased(new CountDownLatch(1), release, answer);
    }

    private static AccessRequest request(String role) {
        return AccessRequest.builder().roles(role).build();
    }

    // a decoded response holds a new copy of its areas
    private static AccessInfo allowedIn(String wkt) {
        return AccessInfo.ALLOW_ALL.withIntersectArea(area(wkt));
    }

    private static Geometry<?> area(String wkt) {
        return Wkt.fromWkt(wkt);
    }

    // the callbacks of a load run on its thread, or on the caller's thread before it returns
    private void awaitLoadCallbacks() throws InterruptedException {
        loadExecutor.shutdown();
        assertThat(loadExecutor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS))
                .isTrue();
    }

    private static <T> T answerWhenReleased(CountDownLatch loading, CountDownLatch release, T answer)
            throws InterruptedException {
        loading.countDown();
        await(release);
        return answer;
    }

    private static void await(CountDownLatch latch) throws InterruptedException {
        assertThat(latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
    }

    private static void awaitWaiting(Thread thread) throws InterruptedException, TimeoutException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TIMEOUT_SECONDS);
        while (!isWaiting(thread)) {
            if (System.nanoTime() > deadline) {
                throw new TimeoutException(thread + " did not wait, state " + thread.getState());
            }
            Thread.sleep(1);
        }
    }

    private static boolean isWaiting(Thread thread) {
        Thread.State state = thread.getState();
        return state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING;
    }

    @Test
    void testOnRuleEventEvictsAll() {
        Rule rule1 = Rule.allow().withId("r1").withWorkspace("ws1").withLayer("l1");
        Rule rule2 = rule1.withId("r2").withLayer("l2");
        Rule rule3 = rule1.withId("r3").withLayer("l3");

        AccessRequest req1 = req(rule1);
        AccessRequest req2 = req(rule2);
        AccessRequest req3 = req(rule3);

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onRuleEventEvictAll(RuleEvent.updated(rule1));
        assertThat(grantsMap()).isEmpty();

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onRuleEventEvictAll(RuleEvent.deleted(rule2.id()));
        assertThat(grantsMap()).isEmpty();

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onRuleEventEvictAll(RuleEvent.created(rule3));
        assertThat(grantsMap()).isEmpty();
    }

    private void grantAll(
            Rule rule1, Rule rule2, Rule rule3, AccessRequest req1, AccessRequest req2, AccessRequest req3) {
        grant(req1, rule1);
        grant(req2, rule1, rule2);
        grant(req3, rule1, rule2, rule3);
        assertThat(grantsMap()).containsKeys(req1, req2, req3);
    }

    @Test
    void testOnAdminRuleEventEvictsAll() {
        AdminRule rule1 = AdminRule.admin().withId("r1").withWorkspace("ws1");
        AdminRule rule2 = rule1.withId("r2");
        AdminRule rule3 = rule1.withId("r3");

        AdminAccessRequest req1 =
                AdminAccessRequest.builder().user("user1").workspace("ws1").build();
        AdminAccessRequest req2 = req1.withUser("user2");
        AdminAccessRequest req3 = req1.withUser("user3");

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onAdminRuleEventEvictAll(AdminRuleEvent.created(rule1));
        assertThat(adminAccessMap()).isEmpty();

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onAdminRuleEventEvictAll(AdminRuleEvent.updated(rule2));
        assertThat(adminAccessMap()).isEmpty();

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onAdminRuleEventEvictAll(AdminRuleEvent.deleted(rule3.id()));
        assertThat(adminAccessMap()).isEmpty();
    }

    private void grantAll(
            AdminRule rule1,
            AdminRule rule2,
            AdminRule rule3,
            AdminAccessRequest req1,
            AdminAccessRequest req2,
            AdminAccessRequest req3) {
        grant(req1, rule1);
        grant(req2, rule2);
        grant(req3, rule3);
        assertThat(adminAccessMap()).hasSize(3);
    }

    private Map<AccessRequest, CachedGrant> grantsMap() {
        return grantsCache.synchronous().asMap();
    }

    private Map<GeometryId, Geometry<?>> areasMap() {
        return areasCache.synchronous().asMap();
    }

    private Map<AdminAccessRequest, AdminAccessInfo> adminAccessMap() {
        return adminAccessCache.synchronous().asMap();
    }

    private AccessInfo grant(AccessRequest req, Rule... matching) {
        List<String> ids = Stream.of(matching).map(Rule::id).toList();
        AccessInfo grant = AccessInfo.ALLOW_ALL.withMatchingRules(ids);
        grantsCache.synchronous().put(req, new CachedGrant(grant, null, null));
        return grant;
    }

    private AdminAccessInfo grant(AdminAccessRequest req, AdminRule matching) {
        AdminAccessInfo grant = AdminAccessInfo.builder()
                .admin(false)
                .matchingAdminRule(matching.id())
                .build();
        adminAccessCache.synchronous().put(req, grant);
        return grant;
    }

    private AccessRequest req(Rule r) {
        return AccessRequest.builder()
                .roles("TEST_ROLE")
                .workspace(r.identifier().workspace())
                .layer(r.identifier().layer())
                .build();
    }
}
