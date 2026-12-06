/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import lombok.With;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.PropertyResolver;
import org.springframework.util.StringUtils;

/**
 * The transport settings of {@link AclClientAdapter}, read from the {@code geoserver.acl.client.*} properties. An
 * invalid value fails with a message naming its property, and an empty value keeps the default. Durations are
 * ISO-8601, such as {@code PT30S}.
 *
 * @param format the format asked for the responses, from {@code format}: {@code smile} (the default) or
 *     {@code json}. Smile responses hold areas as WKB, parsed faster than the WKT of JSON responses.
 * @param maxConnections the connections to the ACL service, from {@code max-connections}: 50 by default. It bounds
 *     the concurrent calls of a GeoServer instance; the extra calls wait for a connection.
 * @param connectTimeout the time to open a connection, from {@code connect-timeout}: {@code PT5S} by default
 * @param poolTimeout the time a call waits for a free connection, from {@code pool-timeout}: {@code PT30S} by
 *     default. At a cold start, calls queue for the pool while the service computes the missing decisions.
 * @param responseTimeout the time to wait for a response, from {@code response-timeout}: {@code PT30S} by default
 * @param idleTimeout the time after which an unused connection closes, from {@code idle-timeout}: {@code PT30S} by
 *     default, below the 60 seconds after which the service closes it
 * @param timeToLive the time after which a connection closes once its call ends, from {@code time-to-live}:
 *     {@code PT1M} by default. Kubernetes balances each connection, not each call: new ACL instances receive
 *     calls as the connections are replaced.
 * @param trustAllCertificates whether to accept any certificate from an HTTPS service, from {@code
 *     trust-all-certificates}: {@code false} by default. The client checks the certificate of the service against
 *     the trust store of the JVM, set with {@code javax.net.ssl.trustStore}, and checks its host name. {@code true}
 *     skips both checks, for a test service with a self-signed certificate.
 */
@With
public record AclClientSettings(
        ResponseFormat format,
        int maxConnections,
        Duration connectTimeout,
        Duration poolTimeout,
        Duration responseTimeout,
        Duration idleTimeout,
        Duration timeToLive,
        boolean trustAllCertificates) {

    /** The formats of the responses. */
    public enum ResponseFormat {
        SMILE,
        JSON
    }

    private static final String PREFIX = "geoserver.acl.client.";
    static final String FORMAT_PROPERTY = PREFIX + "format";
    static final String MAX_CONNECTIONS_PROPERTY = PREFIX + "max-connections";
    static final String CONNECT_TIMEOUT_PROPERTY = PREFIX + "connect-timeout";
    static final String POOL_TIMEOUT_PROPERTY = PREFIX + "pool-timeout";
    static final String RESPONSE_TIMEOUT_PROPERTY = PREFIX + "response-timeout";
    static final String IDLE_TIMEOUT_PROPERTY = PREFIX + "idle-timeout";
    static final String TIME_TO_LIVE_PROPERTY = PREFIX + "time-to-live";
    static final String TRUST_ALL_CERTIFICATES_PROPERTY = PREFIX + "trust-all-certificates";

    public static AclClientSettings defaults() {
        return new AclClientSettings(
                ResponseFormat.SMILE,
                50,
                Duration.ofSeconds(5),
                Duration.ofSeconds(30),
                Duration.ofSeconds(30),
                Duration.ofSeconds(30),
                Duration.ofMinutes(1),
                false);
    }

    public static AclClientSettings from(PropertyResolver resolver) {
        AclClientSettings defaults = defaults();
        return new AclClientSettings(
                format(resolver, defaults.format()),
                maxConnections(resolver, defaults.maxConnections()),
                duration(resolver, CONNECT_TIMEOUT_PROPERTY, defaults.connectTimeout()),
                duration(resolver, POOL_TIMEOUT_PROPERTY, defaults.poolTimeout()),
                duration(resolver, RESPONSE_TIMEOUT_PROPERTY, defaults.responseTimeout()),
                duration(resolver, IDLE_TIMEOUT_PROPERTY, defaults.idleTimeout()),
                duration(resolver, TIME_TO_LIVE_PROPERTY, defaults.timeToLive()),
                trustAllCertificates(resolver, defaults.trustAllCertificates()));
    }

    private static ResponseFormat format(PropertyResolver resolver, ResponseFormat defaultValue) {
        String value = value(resolver, FORMAT_PROPERTY);
        if (value == null) {
            return defaultValue;
        }
        try {
            return ResponseFormat.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw invalid(FORMAT_PROPERTY, value, "smile or json");
        }
    }

    private static int maxConnections(PropertyResolver resolver, int defaultValue) {
        String value = value(resolver, MAX_CONNECTIONS_PROPERTY);
        if (value == null) {
            return defaultValue;
        }
        String expected = "a number of connections above zero";
        int connections;
        try {
            connections = Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw invalid(MAX_CONNECTIONS_PROPERTY, value, expected);
        }
        if (connections < 1) {
            throw invalid(MAX_CONNECTIONS_PROPERTY, value, expected);
        }
        return connections;
    }

    private static Duration duration(PropertyResolver resolver, String property, Duration defaultValue) {
        String value = value(resolver, property);
        if (value == null) {
            return defaultValue;
        }
        String expected = "a duration above zero, such as PT30S";
        Duration duration;
        try {
            duration = Duration.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw invalid(property, value, expected);
        }
        if (duration.isNegative() || duration.isZero()) {
            throw invalid(property, value, expected);
        }
        return duration;
    }

    private static boolean trustAllCertificates(PropertyResolver resolver, boolean defaultValue) {
        String value = value(resolver, TRUST_ALL_CERTIFICATES_PROPERTY);
        if (value == null) {
            return defaultValue;
        }
        return switch (value.trim().toLowerCase(Locale.ROOT)) {
            case "true" -> true;
            case "false" -> false;
            default -> throw invalid(TRUST_ALL_CERTIFICATES_PROPERTY, value, "true or false");
        };
    }

    /**
     * The value of the property, or null when it is missing or blank. Deployment templates often set a variable to an
     * empty value when the user gives none.
     */
    private static @Nullable String value(PropertyResolver resolver, String property) {
        String value = resolver.getProperty(property);
        return StringUtils.hasText(value) ? value : null;
    }

    private static IllegalArgumentException invalid(String property, String value, String expected) {
        return new IllegalArgumentException("invalid %s value '%s': expected %s".formatted(property, value, expected));
    }
}
