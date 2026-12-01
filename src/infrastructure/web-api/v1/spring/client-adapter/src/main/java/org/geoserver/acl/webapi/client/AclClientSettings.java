/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import java.util.Locale;
import lombok.With;
import org.springframework.core.env.PropertyResolver;

/**
 * The transport settings of {@link AclClientAdapter}, read from the {@code geoserver.acl.client.*} properties. An
 * invalid value fails with a message naming its property.
 *
 * @param format the format asked for the responses, from {@code format}: {@code smile} (the default) or
 *     {@code json}. Smile responses hold areas as WKB, parsed faster than the WKT of JSON responses.
 */
@With
public record AclClientSettings(ResponseFormat format) {

    /** The formats of the responses. */
    public enum ResponseFormat {
        SMILE,
        JSON
    }

    private static final String PREFIX = "geoserver.acl.client.";
    static final String FORMAT = PREFIX + "format";

    public static AclClientSettings defaults() {
        return new AclClientSettings(ResponseFormat.SMILE);
    }

    public static AclClientSettings from(PropertyResolver resolver) {
        AclClientSettings defaults = defaults();
        ResponseFormat format = format(resolver, defaults.format());
        return new AclClientSettings(format);
    }

    private static ResponseFormat format(PropertyResolver resolver, ResponseFormat defaultValue) {
        String value = resolver.getProperty(FORMAT);
        if (value == null) {
            return defaultValue;
        }
        try {
            return ResponseFormat.valueOf(value.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw invalid(FORMAT, value, "smile or json");
        }
    }

    private static IllegalArgumentException invalid(String property, String value, String expected) {
        return new IllegalArgumentException("invalid %s value '%s': expected %s".formatted(property, value, expected));
    }
}
