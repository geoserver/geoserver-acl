/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication.Type;
import org.springframework.boot.web.server.Compression;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.boot.web.server.autoconfigure.ServerProperties;
import org.springframework.boot.web.server.servlet.ConfigurableServletWebServerFactory;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.core.Ordered;

/**
 * Compresses responses with {@link GzipResponseFilter} instead of the web server, when
 * {@code server.compression.enabled} is true. The filter reads the other {@code server.compression} settings.
 */
@AutoConfiguration
@ConditionalOnWebApplication(type = Type.SERVLET)
@ConditionalOnProperty(prefix = "server.compression", name = "enabled", havingValue = "true")
public class ResponseCompressionAutoConfiguration {

    @Bean
    FilterRegistrationBean<GzipResponseFilter> gzipResponseFilter(ServerProperties serverProperties) {
        Compression compression = serverProperties.getCompression();
        GzipResponseFilter filter = new GzipResponseFilter(compression, GzipCompressor.create());
        FilterRegistrationBean<GzipResponseFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }

    @Bean
    ServerCompressionOffCustomizer serverCompressionOffCustomizer() {
        return new ServerCompressionOffCustomizer();
    }

    /**
     * Turns the compression of the web server off. It runs after the customizer of Spring Boot, as that customizer
     * applies {@code server.compression} to the web server.
     */
    static class ServerCompressionOffCustomizer
            implements WebServerFactoryCustomizer<ConfigurableServletWebServerFactory>, Ordered {

        @Override
        public void customize(ConfigurableServletWebServerFactory factory) {
            Compression off = new Compression();
            off.setEnabled(false);
            factory.setCompression(off);
        }

        @Override
        public int getOrder() {
            return Ordered.LOWEST_PRECEDENCE;
        }
    }
}
