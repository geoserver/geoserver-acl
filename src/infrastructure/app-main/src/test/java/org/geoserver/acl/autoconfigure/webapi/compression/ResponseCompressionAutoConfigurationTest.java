/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import static org.assertj.core.api.Assertions.assertThat;

import org.geoserver.acl.autoconfigure.webapi.compression.ResponseCompressionAutoConfiguration.ServerCompressionOffCustomizer;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.Compression;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

class ResponseCompressionAutoConfigurationTest {

    private final WebApplicationContextRunner runner = new WebApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ResponseCompressionAutoConfiguration.class))
            .withUserConfiguration(ServerPropertiesConfiguration.class);

    @Test
    void testFilterRegistered() {
        runner.withPropertyValues("server.compression.enabled=true").run(context -> {
            assertThat(context).hasNotFailed().hasSingleBean(FilterRegistrationBean.class);
            FilterRegistrationBean<?> registration = context.getBean(FilterRegistrationBean.class);
            assertThat(registration.getFilter()).isInstanceOf(GzipResponseFilter.class);
            assertThat(registration.getOrder()).isEqualTo(Ordered.HIGHEST_PRECEDENCE + 10);
        });
    }

    @Test
    void testTomcatCompressionOff() {
        runner.withPropertyValues("server.compression.enabled=true").run(context -> {
            TomcatServletWebServerFactory factory = new TomcatServletWebServerFactory();
            Compression enabled = new Compression();
            enabled.setEnabled(true);
            factory.setCompression(enabled);
            ServerCompressionOffCustomizer customizer = context.getBean(ServerCompressionOffCustomizer.class);

            customizer.customize(factory);

            assertThat(factory.getCompression().getEnabled()).isFalse();
            assertThat(customizer.getOrder()).isEqualTo(Ordered.LOWEST_PRECEDENCE);
        });
    }

    @Test
    void testDisabled() {
        runner.withPropertyValues("server.compression.enabled=false").run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context).doesNotHaveBean(FilterRegistrationBean.class);
            assertThat(context).doesNotHaveBean(ServerCompressionOffCustomizer.class);
        });
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(ServerProperties.class)
    static class ServerPropertiesConfiguration {}
}
