/* (c) 2024  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.authorization.cache;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.github.benmanes.caffeine.cache.AsyncCache;
import com.github.benmanes.caffeine.cache.Caffeine;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import java.util.stream.Stream;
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

class CachingAuthorizationServiceTest {

    private static final long TIMEOUT_SECONDS = 5;

    private CachingAuthorizationService caching;
    private AuthorizationService delegate;
    private AsyncCache<AccessRequest, AccessInfo> dataAccessCache;
    private AsyncCache<AdminAccessRequest, AdminAccessInfo> adminAccessCache;
    private AsyncCache<AccessSummaryRequest, AccessSummary> viewablesCache;
    private final ExecutorService loadExecutor = Executors.newCachedThreadPool();
    private final ExecutorService callers = Executors.newCachedThreadPool();

    @BeforeEach
    void setUp() {
        delegate = mock(AuthorizationService.class);
        dataAccessCache = Caffeine.newBuilder().buildAsync();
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
                delegate, dataAccessCache, adminAccessCache, viewablesCache, loadExecutor);
    }

    @Test
    void testCachingAuthorizationService() {
        Class<NullPointerException> npe = NullPointerException.class;
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(
                        null, dataAccessCache, adminAccessCache, viewablesCache, loadExecutor));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(delegate, null, adminAccessCache, viewablesCache, loadExecutor));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(delegate, dataAccessCache, null, viewablesCache, loadExecutor));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(delegate, dataAccessCache, adminAccessCache, null, loadExecutor));
        assertThrows(
                npe,
                () -> new CachingAuthorizationService(
                        delegate, dataAccessCache, adminAccessCache, viewablesCache, null));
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
        assertSame(expected, dataAccessCache.synchronous().getIfPresent(req));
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
        dataAccessCache = Caffeine.newBuilder().expireAfterWrite(Duration.ZERO).buildAsync();
        caching = newCachingService();
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        when(delegate.getAccessInfo(req)).thenReturn(AccessInfo.ALLOW_ALL);

        caching.getAccessInfo(req);
        caching.getAccessInfo(req);

        verify(delegate, times(2)).getAccessInfo(req);
        assertThat(dataAccessMap()).isEmpty();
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
        dataAccessCache = Caffeine.newBuilder()
                .maximumWeight(1)
                .weigher((AccessRequest key, AccessInfo value) -> 10)
                .buildAsync();
        caching = newCachingService();
        AccessRequest req = AccessRequest.builder().roles("ROLE_AUTHENTICATED").build();
        AccessInfo expected = AccessInfo.ALLOW_ALL.withMatchingRules(List.of("1"));
        when(delegate.getAccessInfo(req)).thenReturn(expected);

        assertThat(caching.getAccessInfo(req)).isSameAs(expected);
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
        assertThat(dataAccessMap()).isEmpty();

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onRuleEventEvictAll(RuleEvent.deleted(rule2.id()));
        assertThat(dataAccessMap()).isEmpty();

        grantAll(rule1, rule2, rule3, req1, req2, req3);
        caching.onRuleEventEvictAll(RuleEvent.created(rule3));
        assertThat(dataAccessMap()).isEmpty();
    }

    private void grantAll(
            Rule rule1, Rule rule2, Rule rule3, AccessRequest req1, AccessRequest req2, AccessRequest req3) {
        grant(req1, rule1);
        grant(req2, rule1, rule2);
        grant(req3, rule1, rule2, rule3);
        assertThat(dataAccessMap()).containsKeys(req1, req2, req3);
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

    private Map<AccessRequest, AccessInfo> dataAccessMap() {
        return dataAccessCache.synchronous().asMap();
    }

    private Map<AdminAccessRequest, AdminAccessInfo> adminAccessMap() {
        return adminAccessCache.synchronous().asMap();
    }

    private AccessInfo grant(AccessRequest req, Rule... matching) {
        List<String> ids = Stream.of(matching).map(Rule::id).toList();
        AccessInfo grant = AccessInfo.ALLOW_ALL.withMatchingRules(ids);
        dataAccessCache.synchronous().put(req, grant);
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
