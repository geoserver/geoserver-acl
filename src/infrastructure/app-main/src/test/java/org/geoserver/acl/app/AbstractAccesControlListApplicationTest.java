/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpClient;
import java.util.List;
import org.geoserver.acl.webapi.v1.model.GrantType;
import org.geoserver.acl.webapi.v1.model.Rule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.EntityExchangeResult;
import org.springframework.test.web.servlet.client.RestTestClient;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
abstract class AbstractAccesControlListApplicationTest {

    protected final String adminUsername = "admin";
    protected final String adminUserPassword = "s3cr3t";

    protected final String testUsername = "testuser";
    protected final String testUserPassword = "changeme";

    @DynamicPropertySource
    static void registerTestUser(DynamicPropertyRegistry registry) {
        // define a non-admin test user
        registry.add("geoserver.acl.security.internal.users.testuser.enabled", () -> "true");
        registry.add("geoserver.acl.security.internal.users.testuser.admin", () -> "false");
        registry.add("geoserver.acl.security.internal.users.testuser.password", () -> "changeme");
    }

    @LocalServerPort
    protected int port;

    // client to be used, may have login credentials
    RestTestClient client;

    @BeforeEach
    void setup() {
        client = RestTestClient.bindToServer(withoutRedirects())
                .baseUrl("http://localhost:" + port + "/acl")
                .build();
    }

    // the tests check the redirect responses themselves
    private static ClientHttpRequestFactory withoutRedirects() {
        HttpClient httpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        return new JdkClientHttpRequestFactory(httpClient);
    }

    @Test
    void getRulesUnauthorizedIfNotLoggedIn() {
        ResponseEntity<String> response = get("/api/rules", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void getRulesLoggedInAsNonAdminUser() {
        loginAsUser();
        ResponseEntity<String> response = get("/api/rules", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void createAllowRule() {
        loginAsAdmin();
        ResponseEntity<Rule> response = createRule(
                """
                        {
                          "priority": 0,
                          "access": "ALLOW"
                        }
                        """);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().getPriority()).isPositive();
        assertThat(response.getBody().getAccess()).isEqualTo(GrantType.ALLOW);
    }

    @Test
    void createDenyRule() {
        loginAsAdmin();
        ResponseEntity<Rule> response = createRule(
                """
                        {
                          "priority": 0,
                          "access": "DENY"
                        }
                        """);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getBody().getPriority()).isPositive();
        assertThat(response.getBody().getAccess()).isEqualTo(GrantType.DENY);
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/rules/shift", "/api/adminrules/shift"})
    void shiftByZeroIsBadRequest(String path) {
        loginAsAdmin();
        ResponseEntity<String> response = post(path + "?priorityStart=1&offset=0", "", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getFirst("X-Reason")).endsWith("must be greater than or equal to 1");
    }

    protected void loginAsAdmin() {
        login(adminUsername, adminUserPassword);
    }

    protected void loginAsUser() {
        login(testUsername, testUserPassword);
    }

    protected void login(String user, String pwd) {
        client = client.mutate()
                .defaultHeaders(headers -> headers.setBasicAuth(user, pwd))
                .build();
    }

    protected <T> ResponseEntity<T> get(String path, Class<T> responseType) {
        return get(path, responseType, new HttpHeaders());
    }

    protected <T> ResponseEntity<T> get(String path, Class<T> responseType, HttpHeaders headers) {
        if (headers.getAccept().isEmpty()) {
            headers.setAccept(List.of(MediaType.APPLICATION_JSON));
        }
        EntityExchangeResult<T> result = client.get()
                .uri(path)
                .headers(requestHeaders -> requestHeaders.addAll(headers))
                .exchange()
                .returnResult(responseType);
        return toResponseEntity(result);
    }

    private ResponseEntity<Rule> createRule(String json) {
        return post("/api/rules", json, Rule.class);
    }

    protected <T> ResponseEntity<T> post(
            String path, String requestBodyJson, Class<T> responseType, Object... urlVariables) {

        EntityExchangeResult<T> result = client.post()
                .uri(path, urlVariables)
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON)
                .body(requestBodyJson)
                .exchange()
                .returnResult(responseType);
        return toResponseEntity(result);
    }

    private static <T> ResponseEntity<T> toResponseEntity(EntityExchangeResult<T> result) {
        return ResponseEntity.status(result.getStatus())
                .headers(result.getResponseHeaders())
                .body(result.getResponseBody());
    }
}
