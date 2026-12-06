/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.authorization.cache;

import java.time.Duration;
import java.util.function.Function;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;
import org.springframework.core.env.PropertyResolver;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;

/**
 * The settings of the authorization caches, read from the {@code geoserver.acl.client.cache.*} properties. An
 * invalid value fails with a message naming its property, and an empty value keeps the default.
 *
 * @param ttl expire after write, from {@code ttl}: a duration such as {@code PT30S} (the default), or {@code none}
 *     for {@code null}. {@code PT0S} caches nothing.
 * @param idleExpiry expire after access, from {@code idle-expiry}: a duration, or {@code none} (the default) for
 *     {@code null}
 * @param heapPercent the weight limit of the data access decisions and their areas as a share of the max heap, from
 *     {@code heap-percent}: 1 to 100, 10 by default
 * @param maxWeight the weight limit of the data access decisions and their areas in bytes, from {@code max-weight}:
 *     a data size such as {@code 512MB}. It overrides the share of the heap. {@code null} by default.
 * @param maxEntries the entry limit of the admin and summary caches, from {@code max-entries}: 10,000 by default
 * @param executor the executor of the loads, from {@code executor}: {@code auto} (the default), {@code virtual} or
 *     {@code pool}
 * @param poolSize the threads of the pool, from {@code pool-size}: twice the processors and at least 16 by default
 * @param waitTimeout the longest wait for a decision, or for the area of a cached decision, from {@code
 *     wait-timeout}: a duration above zero, {@code PT10S} by default, or {@code none} for {@code null}. A request
 *     still waiting then fails.
 */
public record AuthorizationCacheSettings(
        @Nullable Duration ttl,
        @Nullable Duration idleExpiry,
        int heapPercent,
        @Nullable Long maxWeight,
        long maxEntries,
        String executor,
        int poolSize,
        @Nullable Duration waitTimeout) {

    private static final String PREFIX = "geoserver.acl.client.cache.";
    static final String TTL_PROPERTY = PREFIX + "ttl";
    static final String IDLE_EXPIRY_PROPERTY = PREFIX + "idle-expiry";
    static final String HEAP_PERCENT_PROPERTY = PREFIX + "heap-percent";
    static final String MAX_WEIGHT_PROPERTY = PREFIX + "max-weight";
    static final String MAX_ENTRIES_PROPERTY = PREFIX + "max-entries";
    static final String EXECUTOR_PROPERTY = PREFIX + "executor";
    static final String POOL_SIZE_PROPERTY = PREFIX + "pool-size";
    static final String WAIT_TIMEOUT_PROPERTY = PREFIX + "wait-timeout";

    private static final String NONE = "none";
    private static final Duration DEFAULT_TTL = Duration.ofSeconds(30);
    private static final int DEFAULT_HEAP_PERCENT = 10;
    private static final long DEFAULT_MAX_ENTRIES = 10_000;
    private static final String DEFAULT_EXECUTOR = "auto";
    private static final Duration DEFAULT_WAIT_TIMEOUT = Duration.ofSeconds(10);

    public static AuthorizationCacheSettings from(PropertyResolver resolver) {
        Duration ttl = expiry(resolver, TTL_PROPERTY, DEFAULT_TTL);
        Duration idleExpiry = expiry(resolver, IDLE_EXPIRY_PROPERTY, null);
        int heapPercent = heapPercent(resolver);
        Long maxWeight = maxWeight(resolver);
        long maxEntries = maxEntries(resolver);
        String executor = executor(resolver);
        int poolSize = poolSize(resolver);
        Duration waitTimeout = waitTimeout(resolver);
        return new AuthorizationCacheSettings(
                ttl, idleExpiry, heapPercent, maxWeight, maxEntries, executor, poolSize, waitTimeout);
    }

    /**
     * The expiry after access of the shared areas: the longest of the time-to-live and the idle expiry, null when
     * neither is set. An area outlives its last use by that time at most. A time-to-live of zero turns the cache off,
     * and the areas expire at once too.
     */
    public @Nullable Duration areaExpiry() {
        if (ttl == null) {
            return idleExpiry;
        }
        if (ttl.isZero() || idleExpiry == null) {
            return ttl;
        }
        return ttl.compareTo(idleExpiry) >= 0 ? ttl : idleExpiry;
    }

    /** The weight limit of the data access cache: the absolute limit if there is one, the share of the heap otherwise. */
    public long maximumWeight(long maxHeapBytes) {
        if (maxWeight != null) {
            return maxWeight;
        }
        return maxHeapBytes / 100 * heapPercent;
    }

    private static @Nullable Duration expiry(
            PropertyResolver resolver, String property, @Nullable Duration defaultValue) {
        String expected = "a duration such as PT30S, or none";
        return duration(resolver, property, defaultValue, duration -> !duration.isNegative(), expected);
    }

    private static @Nullable Duration waitTimeout(PropertyResolver resolver) {
        String expected = "a duration above zero such as PT10S, or none";
        Predicate<Duration> aboveZero = duration -> duration.compareTo(Duration.ZERO) > 0;
        return duration(resolver, WAIT_TIMEOUT_PROPERTY, DEFAULT_WAIT_TIMEOUT, aboveZero, expected);
    }

    private static @Nullable Duration duration(
            PropertyResolver resolver,
            String property,
            @Nullable Duration defaultValue,
            Predicate<Duration> valid,
            String expected) {
        String value = value(resolver, property);
        if (value != null && NONE.equalsIgnoreCase(value.trim())) {
            return null;
        }
        return read(resolver, property, defaultValue, Duration::parse, valid, expected);
    }

    private static int heapPercent(PropertyResolver resolver) {
        String expected = "a percentage from 1 to 100";
        return read(
                resolver,
                HEAP_PERCENT_PROPERTY,
                DEFAULT_HEAP_PERCENT,
                Integer::valueOf,
                percent -> percent >= 1 && percent <= 100,
                expected);
    }

    private static @Nullable Long maxWeight(PropertyResolver resolver) {
        String expected = "a data size such as 512MB";
        return read(resolver, MAX_WEIGHT_PROPERTY, null, AuthorizationCacheSettings::bytes, size -> size > 0, expected);
    }

    private static long maxEntries(PropertyResolver resolver) {
        String expected = "a number of entries, zero or more";
        return read(resolver, MAX_ENTRIES_PROPERTY, DEFAULT_MAX_ENTRIES, Long::valueOf, count -> count >= 0, expected);
    }

    private static String executor(PropertyResolver resolver) {
        String value = value(resolver, EXECUTOR_PROPERTY);
        return value == null ? DEFAULT_EXECUTOR : value.trim();
    }

    private static int poolSize(PropertyResolver resolver) {
        String expected = "a number of threads above zero";
        int defaultSize = LoadExecutors.defaultPoolSize();
        return read(resolver, POOL_SIZE_PROPERTY, defaultSize, Integer::valueOf, count -> count > 0, expected);
    }

    private static <T> T read(
            PropertyResolver resolver,
            String property,
            T defaultValue,
            Function<String, T> parser,
            Predicate<T> valid,
            String expected) {
        String value = value(resolver, property);
        if (value == null) {
            return defaultValue;
        }
        T parsed = parse(property, value, parser, expected);
        if (!valid.test(parsed)) {
            throw invalid(property, value, expected);
        }
        return parsed;
    }

    /**
     * The value of the property, or null when it is missing or blank. Deployment templates often set a variable to an
     * empty value when the user gives none.
     */
    private static @Nullable String value(PropertyResolver resolver, String property) {
        String value = resolver.getProperty(property);
        return StringUtils.hasText(value) ? value : null;
    }

    private static <T> T parse(String property, String value, Function<String, T> parser, String expected) {
        try {
            return parser.apply(value.trim());
        } catch (RuntimeException e) {
            throw invalid(property, value, expected);
        }
    }

    private static IllegalArgumentException invalid(String property, String value, String expected) {
        return new IllegalArgumentException("Invalid " + property + "='" + value + "', expected " + expected);
    }

    private static Long bytes(String size) {
        return DataSize.parse(size).toBytes();
    }
}
