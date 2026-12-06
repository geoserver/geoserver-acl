/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.AuthorizationService;
import org.geoserver.acl.domain.rules.GrantType;
import org.geoserver.acl.domain.rules.InsertPosition;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.domain.rules.RuleRepository;
import org.geoserver.acl.webapi.client.AclClientSettings.ResponseFormat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import tools.jackson.dataformat.smile.SmileMapper;

class AclClientAdapterTest {

    private static final String SMILE = "application/x-jackson-smile";
    private static final String JSON = "application/json";
    private static final String ALLOW = "{\"grant\": \"ALLOW\"}";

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

    @Test
    void testFiftyConnections() throws Exception {
        service.answer(JSON, utf8(ALLOW));
        service.hold();
        AuthorizationService authorization = client().createAuthorizationService();
        ExecutorService callers = Executors.newFixedThreadPool(60);
        try {
            List<Future<AccessInfo>> calls = new ArrayList<>();
            for (int i = 0; i < 60; i++) {
                calls.add(callers.submit(() -> authorization.getAccessInfo(request())));
            }
            await().atMost(Duration.ofSeconds(10)).until(() -> service.inFlight() == 50);
            await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2)).until(() -> service.inFlight() == 50);
            service.release();
            for (Future<AccessInfo> call : calls) {
                assertThat(call.get(10, TimeUnit.SECONDS).grant()).isEqualTo(GrantType.ALLOW);
            }
        } finally {
            callers.shutdownNow();
        }
    }

    @Test
    void testConnectionReused() {
        service.answer(JSON, utf8(ALLOW));
        AuthorizationService authorization = client().createAuthorizationService();

        authorization.getAccessInfo(request());
        authorization.getAccessInfo(request());

        assertThat(service.connections()).isEqualTo(1);
    }

    @Test
    void testIdleConnectionClosed() throws InterruptedException {
        service.answer(JSON, utf8(ALLOW));
        AclClientSettings settings = AclClientSettings.defaults().withIdleTimeout(Duration.ofSeconds(1));
        AuthorizationService authorization = client(settings).createAuthorizationService();

        authorization.getAccessInfo(request());
        pause(Duration.ofSeconds(3));
        authorization.getAccessInfo(request());

        assertThat(service.connections()).isEqualTo(2);
    }

    @Test
    void testExpiredConnectionReplaced() throws InterruptedException {
        service.answer(JSON, utf8(ALLOW));
        AclClientSettings settings = AclClientSettings.defaults().withTimeToLive(Duration.ofSeconds(1));
        AuthorizationService authorization = client(settings).createAuthorizationService();

        authorization.getAccessInfo(request());
        pause(Duration.ofMillis(1500));
        authorization.getAccessInfo(request());

        assertThat(service.connections()).isEqualTo(2);
    }

    @Test
    void testPoolTimeout() throws Exception {
        service.answer(JSON, utf8(ALLOW));
        service.hold();
        AclClientSettings settings =
                AclClientSettings.defaults().withMaxConnections(1).withPoolTimeout(Duration.ofMillis(500));
        AuthorizationService authorization = client(settings).createAuthorizationService();
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<AccessInfo> held = caller.submit(() -> authorization.getAccessInfo(request()));
            await().atMost(Duration.ofSeconds(5)).until(() -> service.inFlight() == 1);

            AccessRequest request = request();
            long start = System.nanoTime();
            assertThatThrownBy(() -> authorization.getAccessInfo(request)).isInstanceOf(ResourceAccessException.class);
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));

            service.release();
            assertThat(held.get(10, TimeUnit.SECONDS).grant()).isEqualTo(GrantType.ALLOW);
        } finally {
            caller.shutdownNow();
        }
    }

    @Test
    void testResponseTimeout() {
        service.answer(JSON, utf8(ALLOW));
        service.hold();
        AclClientSettings settings = AclClientSettings.defaults().withResponseTimeout(Duration.ofMillis(500));
        AuthorizationService authorization = client(settings).createAuthorizationService();

        AccessRequest request = request();
        long start = System.nanoTime();
        assertThatThrownBy(() -> authorization.getAccessInfo(request)).isInstanceOf(ResourceAccessException.class);
        assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    }

    // the service closed the pooled connection: an authorization request only reads, sending it again is safe
    @Test
    void testAuthorizationRetried() throws IOException {
        try (DroppingService dropping = new DroppingService()) {
            AclClientAdapter client = new AclClientAdapter().setBasePath(dropping.basePath());

            AccessInfo access = client.createAuthorizationService().getAccessInfo(request());

            assertThat(access.grant()).isEqualTo(GrantType.ALLOW);
            assertThat(dropping.connections()).isEqualTo(2);
        }
    }

    // a rule write may have reached the database: sending it again could insert it twice
    @Test
    void testRuleInsertNotRetried() throws IOException {
        try (DroppingService dropping = new DroppingService()) {
            AclClientAdapter client = new AclClientAdapter().setBasePath(dropping.basePath());
            RuleRepository rules = client.createRuleRepository();
            Rule rule = Rule.allow();

            assertThatThrownBy(() -> rules.create(rule, InsertPosition.FIXED))
                    .isInstanceOf(ResourceAccessException.class);
            assertThat(dropping.connections()).isEqualTo(1);
        }
    }

    @Test
    void testAuthorizationRetriedOn503() {
        service.answer(JSON, utf8(ALLOW));
        service.failFirst(503, null);

        AccessInfo access = client().createAuthorizationService().getAccessInfo(request());

        assertThat(access.grant()).isEqualTo(GrantType.ALLOW);
        assertThat(service.requests()).isEqualTo(2);
    }

    // a proxy may answer 503 after the service changed the rules: sending the change again repeats it
    @Test
    void testRuleInsertNotRetriedOn503() {
        service.answer(JSON, utf8("{\"id\": \"r1\"}"));
        service.failFirst(503, null);
        RuleRepository rules = client().createRuleRepository();

        assertThatThrownBy(() -> rules.create(Rule.allow(), InsertPosition.FIXED))
                .isInstanceOf(HttpServerErrorException.ServiceUnavailable.class);
        assertThat(service.requests()).isEqualTo(1);
    }

    @Test
    void testRetryAfterCapped() throws Exception {
        service.answer(JSON, utf8(ALLOW));
        service.failFirst(503, "300");
        AuthorizationService authorization = client().createAuthorizationService();
        ExecutorService caller = Executors.newSingleThreadExecutor();
        try {
            Future<AccessInfo> call = caller.submit(() -> authorization.getAccessInfo(request()));

            assertThat(call.get(5, TimeUnit.SECONDS).grant()).isEqualTo(GrantType.ALLOW);
        } finally {
            caller.shutdownNow();
        }
    }

    // a rule update may have reached the database: the client does not send it again
    @Test
    void testRuleUpdateNotRetried() throws IOException {
        try (DroppingService dropping = new DroppingService()) {
            AclClientAdapter client = new AclClientAdapter().setBasePath(dropping.basePath());
            RuleRepository rules = client.createRuleRepository();
            Rule rule = Rule.allow().withId("r1");

            assertThatThrownBy(() -> rules.save(rule)).isInstanceOf(ResourceAccessException.class);
            assertThat(dropping.connections()).isEqualTo(1);
        }
    }

    @Test
    void testRuleDeleteNotRetried() throws IOException {
        try (DroppingService dropping = new DroppingService()) {
            AclClientAdapter client = new AclClientAdapter().setBasePath(dropping.basePath());
            RuleRepository rules = client.createRuleRepository();

            assertThatThrownBy(() -> rules.deleteById("r1")).isInstanceOf(ResourceAccessException.class);
            assertThat(dropping.connections()).isEqualTo(1);
        }
    }

    @Test
    void testClosedClient() {
        service.answer(JSON, utf8(ALLOW));
        AclClientAdapter client = client();
        AuthorizationService authorization = client.createAuthorizationService();
        authorization.getAccessInfo(request());

        client.close();
        AccessRequest request = request();

        assertThatThrownBy(() -> authorization.getAccessInfo(request)).isInstanceOf(IllegalStateException.class);
    }

    // the trust store of the JVM does not hold a self-signed certificate
    @Test
    void testUntrustedCertificate(@TempDir Path directory) throws Exception {
        service.stop();
        service = FakeAclService.startTls(selfSigned(directory));
        service.answer(JSON, utf8(ALLOW));
        AuthorizationService authorization = client().createAuthorizationService();
        AccessRequest request = request();

        assertThatThrownBy(() -> authorization.getAccessInfo(request))
                .isInstanceOf(ResourceAccessException.class)
                .hasCauseInstanceOf(SSLHandshakeException.class);
    }

    @Test
    void testTrustAllCertificates(@TempDir Path directory) throws Exception {
        service.stop();
        service = FakeAclService.startTls(selfSigned(directory));
        service.answer(JSON, utf8(ALLOW));
        AclClientSettings settings = AclClientSettings.defaults().withTrustAllCertificates(true);

        AccessInfo access = client(settings).createAuthorizationService().getAccessInfo(request());

        assertThat(access.grant()).isEqualTo(GrantType.ALLOW);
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

    /** Lets the time pass, for the client to close a connection that stayed idle or lived too long. */
    private static void pause(Duration duration) {
        await().pollDelay(duration).atMost(duration.plusSeconds(1)).until(() -> true);
    }

    private static byte[] smile(Map<String, Object> value) {
        return SmileMapper.builder().build().writeValueAsBytes(value);
    }

    private static byte[] utf8(String value) {
        return value.getBytes(StandardCharsets.UTF_8);
    }

    /** A TLS context serving a self-signed certificate for 127.0.0.1, made by the keytool of the running JDK. */
    private static SSLContext selfSigned(Path directory) throws Exception {
        Path keystore = directory.resolve("service.p12");
        char[] password = "changeit".toCharArray();
        generateKeyPair(keystore, password);
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            store.load(in, password);
        }
        KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keys.init(store, password);
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(keys.getKeyManagers(), null, null);
        return context;
    }

    private static void generateKeyPair(Path keystore, char[] password) throws Exception {
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        String secret = new String(password);
        Process process = new ProcessBuilder(
                        keytool.toString(),
                        "-genkeypair",
                        "-alias",
                        "service",
                        "-keyalg",
                        "RSA",
                        "-dname",
                        "CN=localhost",
                        "-ext",
                        "SAN=ip:127.0.0.1",
                        "-validity",
                        "1",
                        "-storetype",
                        "PKCS12",
                        "-keystore",
                        keystore.toString(),
                        "-storepass",
                        secret,
                        "-keypass",
                        secret)
                .redirectErrorStream(true)
                .start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertThat(process.waitFor()).as(output).isZero();
    }

    /**
     * An ACL service answering each request with the same body. It keeps the Accept header of the last request,
     * counts the requests in progress and the connections, and can hold the requests until released.
     */
    private static class FakeAclService {

        private final HttpServer server;
        private final ExecutorService executor;
        private final AtomicInteger inFlight = new AtomicInteger();
        private final Set<Integer> clientPorts = ConcurrentHashMap.newKeySet();
        private final AtomicInteger requests = new AtomicInteger();
        private volatile CountDownLatch gate = new CountDownLatch(0);
        private volatile int firstStatus = 200;
        private volatile String retryAfter;
        private volatile String contentType = JSON;
        private volatile byte[] body = new byte[0];
        private volatile String accept;

        private FakeAclService(HttpServer server, ExecutorService executor) {
            this.server = server;
            this.executor = executor;
        }

        static FakeAclService start() throws IOException {
            return start(HttpServer.create(loopback(), 0));
        }

        static FakeAclService startTls(SSLContext context) throws IOException {
            HttpsServer server = HttpsServer.create(loopback(), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(context));
            return start(server);
        }

        private static InetSocketAddress loopback() {
            return new InetSocketAddress(InetAddress.getLoopbackAddress(), 0);
        }

        private static FakeAclService start(HttpServer server) {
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

        /** Answers the first request with this status, and a Retry-After header when not null. */
        void failFirst(int status, String retryAfter) {
            this.firstStatus = status;
            this.retryAfter = retryAfter;
        }

        int requests() {
            return requests.get();
        }

        void hold() {
            gate = new CountDownLatch(1);
        }

        void release() {
            gate.countDown();
        }

        int inFlight() {
            return inFlight.get();
        }

        int connections() {
            return clientPorts.size();
        }

        String basePath() {
            if (server instanceof HttpsServer) {
                // one address: a failed handshake on 127.0.0.1 would otherwise give way to a refused ::1
                InetSocketAddress address = server.getAddress();
                return "https://" + address.getAddress().getHostAddress() + ":" + address.getPort() + "/api";
            }
            return "http://localhost:" + server.getAddress().getPort() + "/api";
        }

        void stop() {
            release();
            server.stop(0);
            executor.shutdownNow();
        }

        private void handle(HttpExchange exchange) throws IOException {
            clientPorts.add(exchange.getRemoteAddress().getPort());
            accept = exchange.getRequestHeaders().getFirst("Accept");
            exchange.getRequestBody().readAllBytes();
            inFlight.incrementAndGet();
            try {
                awaitRelease();
            } finally {
                inFlight.decrementAndGet();
            }
            if (requests.incrementAndGet() == 1 && firstStatus != 200) {
                sendFailure(exchange);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", contentType);
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }

        private void sendFailure(HttpExchange exchange) throws IOException {
            if (retryAfter != null) {
                exchange.getResponseHeaders().set("Retry-After", retryAfter);
            }
            exchange.sendResponseHeaders(firstStatus, -1);
            exchange.close();
        }

        private void awaitRelease() {
            try {
                gate.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * A service closing the first connection after reading its request, as a service closing an idle pooled
     * connection does. It answers the requests of the next connections with {@code ALLOW}.
     */
    private static class DroppingService implements Closeable {

        private final ServerSocket socket;
        private final AtomicInteger connections = new AtomicInteger();

        DroppingService() throws IOException {
            socket = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
            Thread acceptor = new Thread(this::serve, "dropping-service");
            acceptor.setDaemon(true);
            acceptor.start();
        }

        String basePath() {
            return "http://localhost:" + socket.getLocalPort() + "/api";
        }

        int connections() {
            return connections.get();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }

        private void serve() {
            while (!socket.isClosed()) {
                try (Socket connection = socket.accept()) {
                    int count = connections.incrementAndGet();
                    readRequest(connection.getInputStream());
                    if (count > 1) {
                        respond(connection.getOutputStream());
                    }
                } catch (IOException e) {
                    // the socket closed at the end of the test
                }
            }
        }

        private static void readRequest(InputStream in) throws IOException {
            long contentLength = 0;
            boolean chunked = false;
            String line = readLine(in);
            while (!line.isEmpty()) {
                String header = line.toLowerCase(Locale.ROOT);
                if (header.startsWith("content-length:")) {
                    contentLength = Long.parseLong(
                            header.substring("content-length:".length()).trim());
                }
                if (header.startsWith("transfer-encoding:") && header.contains("chunked")) {
                    chunked = true;
                }
                line = readLine(in);
            }
            if (chunked) {
                readChunks(in);
            } else {
                in.readNBytes((int) contentLength);
            }
        }

        private static void readChunks(InputStream in) throws IOException {
            int size = Integer.parseInt(readLine(in).trim(), 16);
            while (size > 0) {
                in.readNBytes(size);
                readLine(in);
                size = Integer.parseInt(readLine(in).trim(), 16);
            }
            readLine(in);
        }

        private static String readLine(InputStream in) throws IOException {
            StringBuilder line = new StringBuilder();
            int c = in.read();
            while (c != -1 && c != '\n') {
                if (c != '\r') {
                    line.append((char) c);
                }
                c = in.read();
            }
            return line.toString();
        }

        private static void respond(OutputStream out) throws IOException {
            byte[] answer = utf8(ALLOW);
            String head = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + answer.length
                    + "\r\nConnection: close\r\n\r\n";
            out.write(head.getBytes(StandardCharsets.US_ASCII));
            out.write(answer);
            out.flush();
        }
    }
}
