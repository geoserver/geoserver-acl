/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import static org.assertj.core.api.Assertions.assertThat;
import static org.geoserver.acl.autoconfigure.webapi.compression.GzipCompressorTest.gunzip;
import static org.geoserver.acl.autoconfigure.webapi.compression.GzipCompressorTest.json;
import static org.springframework.http.HttpHeaders.ACCEPT_ENCODING;
import static org.springframework.http.HttpHeaders.CONTENT_ENCODING;
import static org.springframework.http.HttpHeaders.CONTENT_LENGTH;
import static org.springframework.http.HttpHeaders.USER_AGENT;
import static org.springframework.http.HttpHeaders.VARY;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.Compression;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.util.unit.DataSize;

class GzipResponseFilterTest {

    private static final String JSON = "application/json";

    private static final String SMILE = "application/x-jackson-smile";

    private final GzipResponseFilter filter = new GzipResponseFilter(compression(), GzipCompressor.create());

    @Test
    void testJsonCompressed() throws Exception {
        byte[] body = json(8192);

        MockHttpServletResponse response = filter(request("gzip"), writing(JSON, body));

        byte[] sent = response.getContentAsByteArray();
        assertThat(response.getHeader(CONTENT_ENCODING)).isEqualTo("gzip");
        assertThat(response.getHeaders(VARY)).contains(ACCEPT_ENCODING);
        assertThat(response.getContentLength()).isEqualTo(sent.length);
        assertThat(gunzip(sent)).isEqualTo(body);
    }

    @Test
    void testOtherTypeNotCompressed() throws Exception {
        byte[] body = json(8192);

        MockHttpServletResponse response = filter(request("gzip"), writing(SMILE, body));

        assertUnchanged(response, body);
    }

    @Test
    void testSmallBodyNotCompressed() throws Exception {
        byte[] body = json(100);

        MockHttpServletResponse response = filter(request("gzip"), writing(JSON, body));

        assertUnchanged(response, body);
    }

    @Test
    void testAcceptEncodingVariants() throws Exception {
        for (String accepted : List.of("GZIP", "*", "deflate, gzip;q=0.5")) {
            assertThat(compresses(accepted)).as(accepted).isTrue();
        }
        for (String refused : List.of("gzip;q=0", "deflate")) {
            assertThat(compresses(refused)).as(refused).isFalse();
        }
        assertThat(compresses(null)).as("no Accept-Encoding").isFalse();
    }

    @Test
    void testEncodedNotCompressed() throws Exception {
        byte[] body = json(8192);
        FilterChain chain = (request, response) -> {
            response.setContentType(JSON);
            ((HttpServletResponse) response).setHeader(CONTENT_ENCODING, "br");
            response.getOutputStream().write(body);
        };

        MockHttpServletResponse response = filter(request("gzip"), chain);

        assertThat(response.getHeader(CONTENT_ENCODING)).isEqualTo("br");
        assertThat(response.getContentAsByteArray()).isEqualTo(body);
    }

    @Test
    void testErrorNotCompressed() throws Exception {
        byte[] body = json(8192);
        for (int status : List.of(500, 204, 304)) {
            FilterChain chain = (request, response) -> {
                ((HttpServletResponse) response).setStatus(status);
                response.setContentType(JSON);
                response.getOutputStream().write(body);
            };

            MockHttpServletResponse response = filter(request("gzip"), chain);

            assertThat(response.getStatus()).isEqualTo(status);
            assertUnchanged(response, body);
        }
    }

    @Test
    void testExcludedUserAgent() throws Exception {
        byte[] body = json(8192);
        MockHttpServletRequest request = request("gzip");
        request.addHeader(USER_AGENT, "test-agent");

        MockHttpServletResponse response = filter(request, writing(JSON, body));

        assertUnchanged(response, body);
    }

    @Test
    void testFlushedBodyCompressedWhole() throws Exception {
        byte[] body = json(8192);
        FilterChain chain = (request, response) -> {
            response.setContentType(JSON);
            response.getOutputStream().write(Arrays.copyOfRange(body, 0, 4096));
            response.flushBuffer();
            response.getOutputStream().write(Arrays.copyOfRange(body, 4096, 8192));
        };

        MockHttpServletResponse response = filter(request("gzip"), chain);

        byte[] sent = response.getContentAsByteArray();
        assertThat(response.getContentLength()).isEqualTo(sent.length);
        assertThat(gunzip(sent)).isEqualTo(body);
    }

    @Test
    void testOtherTypeSentDirectly() throws Exception {
        byte[] body = json(8192);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<Integer> sentDuringChain = new AtomicReference<>();
        FilterChain chain = (request, wrapped) -> {
            wrapped.setContentType(SMILE);
            wrapped.getOutputStream().write(body);
            sentDuringChain.set(response.getContentAsByteArray().length);
        };

        filter.doFilter(request("gzip"), response, chain);

        assertThat(sentDuringChain.get()).isEqualTo(body.length);
        assertUnchanged(response, body);
    }

    @Test
    void testLargeBodyStreamed() throws Exception {
        GzipResponseFilter limited = new GzipResponseFilter(compression(), GzipCompressor.create(), 16 * 1024);
        byte[] body = json(64 * 1024);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> encodingDuringChain = new AtomicReference<>();
        FilterChain chain = (request, wrapped) -> {
            wrapped.setContentType(JSON);
            for (int offset = 0; offset < body.length; offset += 4096) {
                wrapped.getOutputStream().write(body, offset, 4096);
            }
            encodingDuringChain.set(response.getHeader(CONTENT_ENCODING));
        };

        limited.doFilter(request("gzip"), response, chain);

        assertThat(encodingDuringChain.get()).isEqualTo("gzip");
        assertThat(response.getHeader(CONTENT_LENGTH)).isNull();
        assertThat(gunzip(response.getContentAsByteArray())).isEqualTo(body);
    }

    @Test
    void testAsyncBodyCompressed() throws Exception {
        byte[] body = json(8192);
        MockHttpServletRequest request = request("gzip");
        request.setAsyncSupported(true);
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<ServletResponse> asyncResponse = new AtomicReference<>();
        FilterChain startAsync = (req, res) -> {
            req.startAsync(req, res);
            asyncResponse.set(res);
        };

        filter.doFilter(request, response, startAsync);
        request.setAsyncStarted(false);
        request.setDispatcherType(DispatcherType.ASYNC);
        filter.doFilter(request, asyncResponse.get(), writing(JSON, body));

        assertThat(response.getHeader(CONTENT_ENCODING)).isEqualTo("gzip");
        assertThat(gunzip(response.getContentAsByteArray())).isEqualTo(body);
    }

    @Test
    void testWriterCompressed() throws Exception {
        String body = new String(json(8192), StandardCharsets.UTF_8);
        FilterChain chain = (request, response) -> {
            response.setContentType(JSON);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(body);
        };

        MockHttpServletResponse response = filter(request("gzip"), chain);

        assertThat(response.getHeader(CONTENT_ENCODING)).isEqualTo("gzip");
        assertThat(new String(gunzip(response.getContentAsByteArray()), StandardCharsets.UTF_8))
                .isEqualTo(body);
    }

    @Test
    void testContentLengthKept() throws Exception {
        byte[] body = json(8192);
        FilterChain chain = (request, response) -> {
            response.setContentType(SMILE);
            response.setContentLength(body.length);
            response.getOutputStream().write(body);
        };

        MockHttpServletResponse response = filter(request("gzip"), chain);

        assertThat(response.getContentLength()).isEqualTo(body.length);
        assertUnchanged(response, body);
    }

    private boolean compresses(String acceptEncoding) throws Exception {
        MockHttpServletResponse response = filter(request(acceptEncoding), writing(JSON, json(8192)));
        return "gzip".equals(response.getHeader(CONTENT_ENCODING));
    }

    private MockHttpServletResponse filter(MockHttpServletRequest request, FilterChain chain) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, chain);
        return response;
    }

    private static void assertUnchanged(MockHttpServletResponse response, byte[] body) {
        assertThat(response.getHeader(CONTENT_ENCODING)).isNull();
        assertThat(response.getContentAsByteArray()).isEqualTo(body);
    }

    private static MockHttpServletRequest request(String acceptEncoding) {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/rules");
        if (acceptEncoding != null) {
            request.addHeader(ACCEPT_ENCODING, acceptEncoding);
        }
        return request;
    }

    private static FilterChain writing(String contentType, byte[] body) {
        return (request, response) -> {
            response.setContentType(contentType);
            response.getOutputStream().write(body);
        };
    }

    private static Compression compression() {
        Compression compression = new Compression();
        compression.setEnabled(true);
        compression.setMimeTypes(new String[] {JSON});
        compression.setMinResponseSize(DataSize.ofKilobytes(2));
        compression.setExcludedUserAgents(new String[] {"test-agent"});
        return compression;
    }
}
