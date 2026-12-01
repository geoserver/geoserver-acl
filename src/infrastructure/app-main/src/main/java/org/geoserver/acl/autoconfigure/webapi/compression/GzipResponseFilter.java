/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import static org.springframework.http.HttpHeaders.ACCEPT_ENCODING;
import static org.springframework.http.HttpHeaders.USER_AGENT;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.boot.web.server.Compression;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.WebUtils;

/**
 * Compresses responses to gzip, following the {@code server.compression} settings of Spring Boot.
 *
 * <p>Tomcat compresses with zlib at level 6, about 35 MB/s: compressing a large authorization decision took more
 * CPU than producing it. This filter compresses with a {@link GzipCompressor} at once, and sends a
 * {@code Content-Length}. {@link GzipResponseWrapper} decides how each body is sent. A request that does not accept
 * gzip, or comes from an excluded user agent, passes through untouched.
 */
class GzipResponseFilter extends OncePerRequestFilter {

    /** Size above which a body is compressed as it is written, to bound the memory held by a request. */
    static final int DEFAULT_BUFFER_LIMIT = 8 * 1024 * 1024;

    private static final String GZIP = "gzip";

    private final GzipSettings settings;

    private final List<Pattern> excludedUserAgents;

    GzipResponseFilter(Compression compression, GzipCompressor compressor) {
        this(compression, compressor, DEFAULT_BUFFER_LIMIT);
    }

    GzipResponseFilter(Compression compression, GzipCompressor compressor, int bufferLimit) {
        List<MimeType> mimeTypes = Arrays.stream(compression.getAllMimeTypes())
                .map(MimeTypeUtils::parseMimeType)
                .toList();
        long minResponseSize = compression.getMinResponseSize().toBytes();
        this.settings = new GzipSettings(mimeTypes, minResponseSize, bufferLimit, compressor);
        this.excludedUserAgents = patterns(compression.getExcludedUserAgents());
    }

    /** The body of an asynchronous request is written in its async dispatch, which this filter completes. */
    @Override
    protected boolean shouldNotFilterAsyncDispatch() {
        return false;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        GzipResponseWrapper wrapper = WebUtils.getNativeResponse(response, GzipResponseWrapper.class);
        if (wrapper == null) {
            if (!acceptsGzip(request) || isExcludedUserAgent(request)) {
                chain.doFilter(request, response);
                return;
            }
            wrapper = new GzipResponseWrapper(response, settings);
        }
        chain.doFilter(request, wrapper);
        if (!isAsyncStarted(request)) {
            wrapper.finish();
        }
    }

    private boolean isExcludedUserAgent(HttpServletRequest request) {
        String userAgent = request.getHeader(USER_AGENT);
        if (userAgent == null) {
            return false;
        }
        return excludedUserAgents.stream()
                .anyMatch(pattern -> pattern.matcher(userAgent).matches());
    }

    /** Whether an {@code Accept-Encoding} header lists gzip, or any coding, with a quality above zero. */
    static boolean acceptsGzip(HttpServletRequest request) {
        Enumeration<String> headers = request.getHeaders(ACCEPT_ENCODING);
        while (headers.hasMoreElements()) {
            for (String coding : headers.nextElement().split(",")) {
                if (acceptsGzip(coding)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean acceptsGzip(String coding) {
        String[] parts = coding.split(";");
        String name = parts[0].trim();
        boolean gzipOrAny = GZIP.equalsIgnoreCase(name) || "*".equals(name);
        return gzipOrAny && quality(parts) > 0;
    }

    private static double quality(String[] codingParts) {
        for (int i = 1; i < codingParts.length; i++) {
            String parameter = codingParts[i].trim().toLowerCase(Locale.ROOT);
            if (parameter.startsWith("q=")) {
                return parseQuality(parameter.substring(2));
            }
        }
        return 1;
    }

    private static double parseQuality(String value) {
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<Pattern> patterns(String[] regularExpressions) {
        if (regularExpressions == null) {
            return List.of();
        }
        return Arrays.stream(regularExpressions).map(Pattern::compile).toList();
    }
}
