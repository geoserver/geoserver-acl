/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.domain.rules.GrantType;
import org.geoserver.acl.webapi.client.AclClientSettings.ResponseFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.dataformat.smile.SmileMapper;

class AclClientAdapterTest {

    private static final String SMILE = "application/x-jackson-smile";
    private static final String JSON = "application/json";

    private FakeAclService service;

    @BeforeEach
    void startService() throws IOException {
        service = FakeAclService.start();
    }

    @AfterEach
    void stopService() {
        service.stop();
    }

    @Test
    void testSmileRequested() {
        service.answer(SMILE, smile(Map.of("grant", "ALLOW")));
        AuthorizationService authorization = client().createAuthorizationService();

        AccessInfo access = authorization.getAccessInfo(request());

        assertThat(service.lastAccept()).isEqualTo(SMILE + ", application/json;q=0.9");
        assertThat(access.grant()).isEqualTo(GrantType.ALLOW);
    }

    @Test
    void testJsonFormat() {
        service.answer(JSON, utf8("{\"grant\": \"ALLOW\"}"));
        AclClientSettings settings = AclClientSettings.defaults().withFormat(ResponseFormat.JSON);
        AuthorizationService authorization = client(settings).createAuthorizationService();

        AccessInfo access = authorization.getAccessInfo(request());

        assertThat(service.lastAccept()).isEqualTo(JSON);
        assertThat(access.grant()).isEqualTo(GrantType.ALLOW);
    }

    // a service behind a proxy, or one without Smile, may answer JSON to a Smile request
    @Test
    void testJsonAnswerDecoded() {
        service.answer(JSON, utf8("{\"grant\": \"DENY\"}"));
        AuthorizationService authorization = client().createAuthorizationService();

        AccessInfo access = authorization.getAccessInfo(request());

        assertThat(access.grant()).isEqualTo(GrantType.DENY);
    }

    @Test
    void testJsonOnlyOperation() {
        service.answer(JSON, utf8("3"));

        int shifted = client().createAdminRuleAdminService().shift(10, 1);

        assertThat(service.lastAccept()).isEqualTo(JSON);
        assertThat(shifted).isEqualTo(3);
    }

    private AclClientAdapter client() {
        return client(AclClientSettings.defaults());
    }

    private AclClientAdapter client(AclClientSettings settings) {
        return new AclClientAdapter(settings).setBasePath(service.basePath());
    }

    private static AccessRequest request() {
        return AccessRequest.builder().user("john").roles("ROLE_USER").build();
    }

    private static byte[] smile(Map<String, Object> value) {
        return SmileMapper.builder().build().writeValueAsBytes(value);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /** An ACL service answering each request with the same body, and keeping the Accept header of the last one. */
    private static class FakeAclService {

        private final HttpServer server;
        private final ExecutorService executor;
        private volatile String contentType = JSON;
        private volatile byte[] body = new byte[0];
        private volatile String accept;

        private FakeAclService(HttpServer server, ExecutorService executor) {
            this.server = server;
            this.executor = executor;
        }

        static FakeAclService start() throws IOException {
            InetSocketAddress address = new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
            HttpServer server = HttpServer.create(address, 0);
            ExecutorService executor = Executors.newCachedThreadPool();
            FakeAclService service = new FakeAclService(server, executor);
            server.createContext("/api/", service::handle);
            server.setExecutor(executor);
            server.start();
            return service;
        }

        void answer(String contentType, byte[] body) {
            this.contentType = contentType;
            this.body = body;
        }

        String lastAccept() {
            return accept;
        }

        String basePath() {
            return "http://localhost:" + server.getAddress().getPort() + "/api";
        }

        void stop() {
            server.stop(0);
            executor.shutdownNow();
        }

        private void handle(HttpExchange exchange) throws IOException {
            accept = exchange.getRequestHeaders().getFirst("Accept");
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }
}
