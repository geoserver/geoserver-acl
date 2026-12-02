/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.geoserver.acl.webapi.client.AclClientSettings.ResponseFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AclClientSettingsTest {

    @Test
    void testDefaults() {
        AclClientSettings settings = AclClientSettings.from(new MockEnvironment());

        assertThat(settings).isEqualTo(AclClientSettings.defaults());
        assertThat(settings.format()).isEqualTo(ResponseFormat.SMILE);
        assertThat(settings.maxConnections()).isEqualTo(50);
        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(settings.poolTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.responseTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.idleTimeout()).isEqualTo(Duration.ofSeconds(30));
        assertThat(settings.timeToLive()).isEqualTo(Duration.ofMinutes(1));
        assertThat(settings.trustAllCertificates()).isFalse();
    }

    // deployment templates set a variable to an empty value when the user gives none
    @Test
    void testBlankValues() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("geoserver.acl.client.format", "")
                .withProperty("geoserver.acl.client.max-connections", " ")
                .withProperty("geoserver.acl.client.connect-timeout", "")
                .withProperty("geoserver.acl.client.pool-timeout", "")
                .withProperty("geoserver.acl.client.response-timeout", "")
                .withProperty("geoserver.acl.client.idle-timeout", "")
                .withProperty("geoserver.acl.client.time-to-live", "")
                .withProperty("geoserver.acl.client.trust-all-certificates", "");

        assertThat(AclClientSettings.from(environment)).isEqualTo(AclClientSettings.defaults());
    }

    @Test
    void testTrustAllCertificates() {
        MockEnvironment environment =
                new MockEnvironment().withProperty("geoserver.acl.client.trust-all-certificates", " TRUE ");

        assertThat(AclClientSettings.from(environment).trustAllCertificates()).isTrue();
    }

    @Test
    void testInvalidTrustAll() {
        MockEnvironment environment =
                new MockEnvironment().withProperty("geoserver.acl.client.trust-all-certificates", "yes");

        assertThatThrownBy(() -> AclClientSettings.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geoserver.acl.client.trust-all-certificates");
    }

    @Test
    void testOverrides() {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("geoserver.acl.client.max-connections", "100")
                .withProperty("geoserver.acl.client.connect-timeout", "PT2S")
                .withProperty("geoserver.acl.client.pool-timeout", "PT10S")
                .withProperty("geoserver.acl.client.response-timeout", "PT1M")
                .withProperty("geoserver.acl.client.idle-timeout", "PT15S")
                .withProperty("geoserver.acl.client.time-to-live", "PT5M");

        AclClientSettings settings = AclClientSettings.from(environment);

        assertThat(settings.maxConnections()).isEqualTo(100);
        assertThat(settings.connectTimeout()).isEqualTo(Duration.ofSeconds(2));
        assertThat(settings.poolTimeout()).isEqualTo(Duration.ofSeconds(10));
        assertThat(settings.responseTimeout()).isEqualTo(Duration.ofMinutes(1));
        assertThat(settings.idleTimeout()).isEqualTo(Duration.ofSeconds(15));
        assertThat(settings.timeToLive()).isEqualTo(Duration.ofMinutes(5));
    }

    @Test
    void testInvalidDuration() {
        MockEnvironment environment = new MockEnvironment().withProperty("geoserver.acl.client.pool-timeout", "30");

        assertThatThrownBy(() -> AclClientSettings.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geoserver.acl.client.pool-timeout");
    }

    // a zero timeout means no timeout to HttpClient
    @Test
    void testZeroDuration() {
        MockEnvironment environment =
                new MockEnvironment().withProperty("geoserver.acl.client.response-timeout", "PT0S");

        assertThatThrownBy(() -> AclClientSettings.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geoserver.acl.client.response-timeout");
    }

    @Test
    void testZeroConnections() {
        MockEnvironment environment = new MockEnvironment().withProperty("geoserver.acl.client.max-connections", "0");

        assertThatThrownBy(() -> AclClientSettings.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geoserver.acl.client.max-connections");
    }

    @Test
    void testJsonFormat() {
        MockEnvironment environment = new MockEnvironment().withProperty("geoserver.acl.client.format", " JSON ");

        assertThat(AclClientSettings.from(environment).format()).isEqualTo(ResponseFormat.JSON);
    }

    @Test
    void testInvalidFormat() {
        MockEnvironment environment = new MockEnvironment().withProperty("geoserver.acl.client.format", "xml");

        assertThatThrownBy(() -> AclClientSettings.from(environment))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("geoserver.acl.client.format");
    }
}
