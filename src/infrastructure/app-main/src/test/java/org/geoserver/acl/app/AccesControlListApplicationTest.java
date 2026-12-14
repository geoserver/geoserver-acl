/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.smile.SmileFactory;
import com.github.benmanes.caffeine.cache.Policy;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.zip.GZIPInputStream;
import org.apache.tomcat.util.threads.VirtualThreadExecutor;
import org.geolatte.geom.ByteBuffer;
import org.geolatte.geom.Geometry;
import org.geolatte.geom.codec.Wkb;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.authorization.cache.CachedGrant;
import org.geoserver.acl.authorization.cache.GeometryId;
import org.geoserver.acl.autoconfigure.security.SecurityConfigProperties;
import org.geoserver.acl.autoconfigure.security.SecurityConfigProperties.PreauthHeaders;
import org.geoserver.acl.config.authorization.cache.AuthorizationCacheSettings;
import org.geoserver.acl.config.authorization.cache.AuthorizationCaches;
import org.geoserver.acl.webapi.v1.model.Rule;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledForJreRange;
import org.junit.jupiter.api.condition.JRE;
import org.springframework.amqp.rabbit.connection.ConnectionFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@ActiveProfiles("dev")
class AccesControlListApplicationTest extends AbstractAccesControlListApplicationTest {

    @Autowired
    private SecurityConfigProperties securityConfig;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private AuthorizationCaches authorizationCaches;

    @Autowired
    private CacheManager cacheManager;

    @LocalManagementPort
    private int managementPort;

    @Test
    void rootRedirectsToSwaggerUI() {
        String expected = "/acl/openapi/swagger-ui/index.html";

        ResponseEntity<String> response = get("/", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().get("Location")).containsExactly(expected);
    }

    @Test
    void rootRedirectsToSwaggerUIWithXForwardedHeaders() {
        HttpHeaders headers = new HttpHeaders();
        headers.add("X-Forwarded-Prefix", "/geoserver/cloud");

        String expected = "/geoserver/cloud/acl/openapi/swagger-ui/index.html";
        ResponseEntity<String> response = get("/", String.class, headers);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SEE_OTHER);
        assertThat(response.getHeaders().get("Location")).containsExactly(expected);
    }

    @Test
    void preAuthDefaultconfig() {
        PreauthHeaders config = securityConfig.getHeaders();
        assertThat(config.getUserHeader()).isEqualTo("sec-username");
        assertThat(config.getRolesHeader()).isEqualTo("sec-roles");
        assertThat(config.getAdminRoles()).containsExactly("ROLE_ADMINISTRATOR");
    }

    // the bus is off by default: no RabbitMQ connection, and no RabbitMQ health check to fail
    @Test
    void testNoRabbitWithoutBus() {
        assertThat(context.getBeanNamesForType(ConnectionFactory.class)).isEmpty();
    }

    // Tomcat ignores the server.tomcat.threads.* settings when requests run on virtual threads
    @Test
    @EnabledForJreRange(min = JRE.JAVA_21)
    void testVirtualThreadRequests() {
        WebServerApplicationContext webContext = (WebServerApplicationContext) context;
        TomcatWebServer server = (TomcatWebServer) webContext.getWebServer();
        Executor executor =
                server.getTomcat().getConnector().getProtocolHandler().getExecutor();
        assertThat(executor).isInstanceOf(VirtualThreadExecutor.class);
    }

    // the service evicts on rule changes, gives the memory of idle decisions back, and leaves most of the heap to
    // the requests: at half of a 1.6 GB heap, the cold scenario of the large benchmark ran out of memory
    @Test
    void testServiceCacheSettings() {
        Policy<AccessRequest, CachedGrant> policy =
                authorizationCaches.dataAccess().grants().synchronous().policy();
        long quarterOfTheHeap = Runtime.getRuntime().maxMemory() / 100 * 25;

        assertThat(policy.expireAfterWrite()).isEmpty();
        assertThat(policy.expireAfterAccess().orElseThrow().getExpiresAfter()).isEqualTo(Duration.ofMinutes(10));
        assertThat(policy.eviction().orElseThrow().getMaximum()).isEqualTo(quarterOfTheHeap);
        Policy<GeometryId, Geometry<?>> areas =
                authorizationCaches.dataAccess().areas().synchronous().policy();
        assertThat(areas.eviction().orElseThrow().getMaximum()).isEqualTo(quarterOfTheHeap - quarterOfTheHeap / 4);
        assertThat(areas.expireAfterAccess().orElseThrow().getExpiresAfter()).isEqualTo(Duration.ofMinutes(10));
        assertThat(cacheManager.getCacheNames())
                .contains(
                        AuthorizationCaches.DATA_ACCESS,
                        AuthorizationCaches.GRANT_AREAS,
                        AuthorizationCaches.ADMIN_ACCESS,
                        AuthorizationCaches.ACCESS_SUMMARY);
    }

    // GeoServer caches a late decision, but not a failed call
    @Test
    void testNoWaitTimeout() {
        AuthorizationCacheSettings settings = context.getBean(AuthorizationCacheSettings.class);

        assertThat(settings.waitTimeout()).isNull();
    }

    @Test
    void testJsonGzipped() throws Exception {
        String ruleId = createRuleWithArea();

        HttpResponse<byte[]> response = fetchRule(ruleId, MediaType.APPLICATION_JSON_VALUE);

        byte[] body = response.body();
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_ENCODING)).hasValue("gzip");
        assertThat(response.headers().firstValueAsLong(HttpHeaders.CONTENT_LENGTH))
                .hasValue(body.length);
        assertThat(new String(gunzip(body), StandardCharsets.UTF_8)).contains("MULTIPOLYGON");
    }

    @Test
    void testSmileNotGzipped() throws Exception {
        String ruleId = createRuleWithArea();

        HttpResponse<byte[]> response = fetchRule(ruleId, "application/x-jackson-smile");

        byte[] body = response.body();
        assertThat(response.headers().firstValue(HttpHeaders.CONTENT_ENCODING)).isEmpty();
        assertThat(new String(body, 0, 3, StandardCharsets.US_ASCII)).isEqualTo(":)\n");
    }

    @Test
    void testSmileBinaryRaw() throws Exception {
        String ruleId = createRuleWithArea();

        byte[] body = fetchRule(ruleId, "application/x-jackson-smile").body();

        // the fourth byte of the Smile header holds the flags; 0x04 marks raw binary values
        assertThat(body[3] & 0x04).isEqualTo(0x04);
    }

    @Test
    void testJackson2ReadsSmile() throws Exception {
        String ruleId = createRuleWithArea();
        byte[] body = fetchRule(ruleId, "application/x-jackson-smile").body();

        Map<?, ?> rule = new ObjectMapper(new SmileFactory()).readValue(body, Map.class);

        Map<?, ?> limits = (Map<?, ?>) rule.get("limits");
        Map<?, ?> area = (Map<?, ?>) limits.get("allowedArea");
        Geometry<?> geometry = Wkb.fromWkb(ByteBuffer.from((byte[]) area.get("wkb")));
        assertThat(geometry.getNumPositions()).isEqualTo(301);
    }

    @Test
    void testSmileFieldsMatchJson() throws Exception {
        String ruleId = createRuleWithArea();
        byte[] json = gunzip(fetchRule(ruleId, MediaType.APPLICATION_JSON_VALUE).body());
        byte[] smile = fetchRule(ruleId, "application/x-jackson-smile").body();

        Map<?, ?> fromJson = new ObjectMapper().readValue(json, Map.class);
        Map<?, ?> fromSmile = new ObjectMapper(new SmileFactory()).readValue(smile, Map.class);

        assertThat(fromSmile.keySet()).isEqualTo(fromJson.keySet());
    }

    // Prometheus scrapes the management port without credentials, as for the other GeoServer Cloud services
    @Test
    void prometheusMetrics() throws IOException, InterruptedException {
        HttpResponse<String> response = scrape("/actuator/prometheus");

        assertThat(response.statusCode()).isEqualTo(HttpStatus.OK.value());
        assertThat(response.body()).contains("acl_authorization_timeouts_total");
    }

    @Test
    void otherEndpointsNeedLogin() throws IOException, InterruptedException {
        HttpResponse<String> response = scrape("/actuator/env");

        assertThat(response.statusCode()).isEqualTo(HttpStatus.UNAUTHORIZED.value());
    }

    private HttpResponse<String> scrape(String path) throws IOException, InterruptedException {
        URI uri = URI.create("http://localhost:" + managementPort + path);
        HttpRequest request = HttpRequest.newBuilder(uri).GET().build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** Creates a rule limited to a polygon of 300 vertices, large enough for its responses to be compressed. */
    private String createRuleWithArea() {
        loginAsAdmin();
        String rule = "{\"priority\": 0, \"access\": \"LIMIT\"}";
        ResponseEntity<Rule> created = post("/api/rules", rule, Rule.class);
        String ruleId = created.getBody().getId();

        String area = "SRID=4326;MULTIPOLYGON (((" + circle(300) + ")))";
        String limits = "{\"allowedArea\": {\"wkt\": \"" + area + "\"}}";
        client.put()
                .uri("/api/rules/id/{id}/limits", ruleId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(limits)
                .exchange()
                .expectStatus()
                .is2xxSuccessful();
        return ruleId;
    }

    /** Fetches a rule without decompressing the response, as {@code HttpClient} of the JDK does. */
    private HttpResponse<byte[]> fetchRule(String ruleId, String accept) throws IOException, InterruptedException {
        String credentials = adminUsername + ":" + adminUserPassword;
        String encoded = Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
        URI uri = URI.create("http://localhost:" + port + "/acl/api/rules/id/" + ruleId);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header(HttpHeaders.AUTHORIZATION, "Basic " + encoded)
                .header(HttpHeaders.ACCEPT, accept)
                .header(HttpHeaders.ACCEPT_ENCODING, "gzip")
                .GET()
                .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofByteArray());
    }

    private static String circle(int vertices) {
        StringBuilder ring = new StringBuilder();
        for (int i = 0; i <= vertices; i++) {
            double angle = 2 * Math.PI * (i % vertices) / vertices;
            if (i > 0) {
                ring.append(", ");
            }
            ring.append(10 + Math.cos(angle)).append(' ').append(50 + Math.sin(angle));
        }
        return ring.toString();
    }

    private static byte[] gunzip(byte[] gzipped) throws IOException {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            return in.readAllBytes();
        }
    }
}
