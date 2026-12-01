/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.geoserver.acl.webapi.client.AclClientSettings.ResponseFormat;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

class AclClientSettingsTest {

    @Test
    void testDefaults() {
        AclClientSettings settings = AclClientSettings.from(new MockEnvironment());

        assertThat(settings).isEqualTo(AclClientSettings.defaults());
        assertThat(settings.format()).isEqualTo(ResponseFormat.SMILE);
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
