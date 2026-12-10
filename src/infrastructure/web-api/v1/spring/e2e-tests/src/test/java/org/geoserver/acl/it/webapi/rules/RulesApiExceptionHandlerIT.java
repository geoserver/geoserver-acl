/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.it.webapi.rules;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import org.geoserver.acl.it.webapi.support.IntegrationTestsApplication;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(
        webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {
            "geoserver.acl.jpa.show-sql=false",
            "geoserver.acl.jpa.properties.hibernate.hbm2ddl.auto=create",
            "geoserver.acl.datasource.url=jdbc:h2:mem:geoserver-acl"
        },
        classes = IntegrationTestsApplication.class)
class RulesApiExceptionHandlerIT {

    private final HttpClient http = HttpClient.newHttpClient();

    private @LocalServerPort int serverPort;

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
            GET    | /rules/id/zz                      |
            PATCH  | /rules/id/zz                      | {"priority": 1, "access": "ALLOW"}
            DELETE | /rules/id/zz                      |
            GET    | /rules/id/zz/exists               |
            GET    | /rules/id/zz/layer-details        |
            PUT    | /rules/id/zz/layer-details        | {}
            PUT    | /rules/id/zz/limits               | {}
            PUT    | /rules/id/zz/styles               | []
            POST   | /rules/id/zz/swapwith/zz          |
            GET    | /rules?limit=1&nextCursor=zz      |
            GET    | /adminrules/id/zz                 |
            PATCH  | /adminrules/id/zz                 | {"priority": 1, "access": "ADMIN"}
            DELETE | /adminrules/id/zz                 |
            GET    | /adminrules/id/zz/exists          |
            POST   | /adminrules/id/zz/swapwith/zz     |
            GET    | /adminrules?limit=1&nextCursor=zz |
            """)
    void malformedIdIsBadRequest(String method, String path, String body) throws IOException, InterruptedException {
        HttpResponse<Void> response = send(method, path, body);

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.headers().firstValue("X-Reason")).hasValue("Invalid id: zz");
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            textBlock =
                    """
            GET  | /rules/id/ffff/layer-details      |    | Rule ffff does not exist
            PUT  | /rules/id/ffff/layer-details      | {} | Rule ffff does not exist
            PUT  | /rules/id/ffff/limits             | {} | Rule ffff does not exist
            PUT  | /rules/id/ffff/styles             | [] | Rule ffff does not exist
            POST | /rules/id/ffff/swapwith/fffe      |    | Rule ffff does not exist
            POST | /adminrules/id/ffff/swapwith/fffe |    | AdminRule ffff does not exist
            """)
    void unknownIdIsNotFound(String method, String path, String body, String reason)
            throws IOException, InterruptedException {
        HttpResponse<Void> response = send(method, path, body);

        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.headers().firstValue("X-Reason")).hasValue(reason);
    }

    private HttpResponse<Void> send(String method, String path, String body) throws IOException, InterruptedException {
        BodyPublisher content = body == null ? BodyPublishers.noBody() : BodyPublishers.ofString(body);
        URI uri = URI.create("http://localhost:%d/api%s".formatted(serverPort, path));
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("Content-Type", "application/json")
                .method(method, content)
                .build();
        return http.send(request, BodyHandlers.discarding());
    }
}
