/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Predicate;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AccessSummary;
import org.geoserver.acl.authorization.AccessSummaryRequest;
import org.geoserver.acl.authorization.AdminAccessInfo;
import org.geoserver.acl.authorization.AdminAccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.domain.rules.Rule;

/**
 * An authorization service answering after a fixed delay, in place of the database or the REST API behind the
 * cache.
 */
public class StubAuthorizationService implements AuthorizationService {

    private final Decisions decisions;
    private final Duration latency;
    private final AtomicLong loads = new AtomicLong();
    private volatile Predicate<AccessRequest> slowRequests = request -> false;
    private volatile Duration slowLatency = Duration.ZERO;

    public StubAuthorizationService(Decisions decisions, Duration latency) {
        this.decisions = decisions;
        this.latency = latency;
    }

    /** Makes the matching requests take longer, as a load stuck on a slow database query. */
    public void slowFor(Predicate<AccessRequest> which, Duration latency) {
        this.slowLatency = latency;
        this.slowRequests = which;
    }

    /** The number of access decisions computed. */
    public long loads() {
        return loads.get();
    }

    @Override
    public AccessInfo getAccessInfo(AccessRequest request) {
        loads.incrementAndGet();
        Duration delay = slowRequests.test(request) ? slowLatency : latency;
        pause(delay);
        return decisions.forRoles(request.roles());
    }

    @Override
    public AdminAccessInfo getAdminAuthorization(AdminAccessRequest request) {
        return AdminAccessInfo.builder()
                .workspace(request.workspace())
                .admin(false)
                .build();
    }

    @Override
    public AccessSummary getUserAccessSummary(AccessSummaryRequest request) {
        return AccessSummary.of(List.of());
    }

    @Override
    public List<Rule> getMatchingRules(AccessRequest request) {
        return List.of();
    }

    /** Parks instead of sleeping: a sleep of the JVM rounds a delay of less than a millisecond up. */
    private static void pause(Duration delay) {
        long deadline = System.nanoTime() + delay.toNanos();
        long remaining = delay.toNanos();
        while (remaining > 0) {
            LockSupport.parkNanos(remaining);
            remaining = deadline - System.nanoTime();
        }
    }
}
