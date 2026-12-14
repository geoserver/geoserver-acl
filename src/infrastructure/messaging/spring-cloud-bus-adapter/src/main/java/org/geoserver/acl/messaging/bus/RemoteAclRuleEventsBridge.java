/* (c) 2024  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.messaging.bus;

import java.util.concurrent.atomic.AtomicLong;
import lombok.NonNull;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.geoserver.acl.domain.adminrules.AdminRuleEvent;
import org.geoserver.acl.domain.rules.RuleEvent;
import org.springframework.cloud.bus.ServiceMatcher;
import org.springframework.cloud.bus.event.Destination;
import org.springframework.cloud.bus.event.RemoteApplicationEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;

/**
 * Sends the rule changes made on this instance to the other instances over the bus, and publishes the changes received
 * from them as local events.
 *
 * <p>A rule change is acknowledged once stored, and its propagation is best effort. A failed send is logged and
 * counted, and the caller does not see it. The other instances miss the change until their cached decisions expire.
 *
 * @since 2.0
 */
@RequiredArgsConstructor
@Slf4j(topic = "org.geoserver.acl.bus.bridge")
public class RemoteAclRuleEventsBridge {
    /** Constant indicating a remote event is destined to all services */
    private static final String DESTINATION_ALL_SERVICES = "**";

    private final @NonNull ApplicationEventPublisher publisher;
    private final @NonNull ServiceMatcher serviceMatcher;
    private final @NonNull Destination.Factory destinationFactory;

    private final AtomicLong ruleSendFailures = new AtomicLong();
    private final AtomicLong adminRuleSendFailures = new AtomicLong();

    /** The rule changes stored on this instance but not sent over the bus. */
    public long ruleSendFailures() {
        return ruleSendFailures.get();
    }

    /** The admin rule changes stored on this instance but not sent over the bus. */
    public long adminRuleSendFailures() {
        return adminRuleSendFailures.get();
    }

    private Destination destinationService() {
        return destinationFactory.getDestination(DESTINATION_ALL_SERVICES);
    }

    @EventListener(RuleEvent.class)
    public void publishRemoteRuleEvent(RuleEvent event) {
        if (isLocal(event)) {
            String busId = serviceMatcher.getBusId();
            Destination destination = destinationService();
            RemoteRuleEvent remote = RemoteRuleEvent.valueOf(this, busId, destination, event);
            log.debug("RuleEvent produced on this instance, publishing {}", remote);
            send(remote, ruleSendFailures);
        }
    }

    @EventListener(RemoteRuleEvent.class)
    public void publishLocalRuleEvent(RemoteRuleEvent remote) {
        if (!serviceMatcher.isFromSelf(remote)) {
            RuleEvent local = remote.toLocal();
            log.debug("Publishing RuleEvent from incoming {}", remote);
            publisher.publishEvent(local);
        }
    }

    @EventListener(AdminRuleEvent.class)
    public void publishRemoteAdminRuleEvent(AdminRuleEvent event) {
        if (isLocal(event)) {
            String busId = serviceMatcher.getBusId();
            Destination destination = destinationService();
            RemoteAdminRuleEvent remote = RemoteAdminRuleEvent.valueOf(this, busId, destination, event);
            log.debug("AdminRuleEvent produced on this instance, publishing {}", remote);
            send(remote, adminRuleSendFailures);
        }
    }

    private void send(RemoteApplicationEvent remote, AtomicLong failures) {
        try {
            publisher.publishEvent(remote);
        } catch (RuntimeException e) {
            failures.incrementAndGet();
            log.warn("Rule change stored but not sent to the other instances: {}", remote, e);
        }
    }

    @EventListener(RemoteAdminRuleEvent.class)
    public void publishLocalAdminRuleEvent(RemoteAdminRuleEvent remote) {
        if (!serviceMatcher.isFromSelf(remote)) {
            AdminRuleEvent local = remote.toLocal();
            log.debug("Publishing AdminRuleEvent from incoming {}", remote);
            publisher.publishEvent(local);
        }
    }

    private boolean isLocal(AdminRuleEvent local) {
        return !RemoteAdminRuleEvent.isRemote(local);
    }

    private boolean isLocal(RuleEvent local) {
        return !RemoteRuleEvent.isRemote(local);
    }
}
