/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.server;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.geoserver.acl.config.webapi.v1.server.ApiServerConfiguration;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.http.converter.autoconfigure.ServerHttpMessageConvertersCustomizer;
import org.springframework.boot.jackson.autoconfigure.JacksonProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.converter.smile.JacksonSmileHttpMessageConverter;
import org.springframework.web.filter.CommonsRequestLoggingFilter;
import tools.jackson.dataformat.smile.SmileMapper;
import tools.jackson.dataformat.smile.SmileWriteFeature;

@AutoConfiguration
@Import(ApiServerConfiguration.class)
public class GeoServerAclWebApiServerAutoConfiguration {

    @Bean
    CommonsRequestLoggingFilter commonsRequestLoggingFilter() {
        CommonsRequestLoggingFilter filter = new CommonsRequestLoggingFilter();
        filter.setHeaderPredicate(h -> h.toLowerCase().startsWith("x-forward"));
        filter.setIncludeHeaders(true);
        filter.setIncludeQueryString(true);
        filter.setIncludePayload(true);
        filter.setIncludeClientInfo(true);
        return filter;
    }

    /**
     * Writes Smile responses with the property inclusion of JSON responses, from
     * {@code spring.jackson.default-property-inclusion}, and binary values as raw bytes. Spring Boot applies its
     * Jackson settings to JSON only, and Jackson writes binary values in a 7-bit form by default: areas encoded
     * as WKB grow by 14% and take four times longer to decode. Smile parsers read either form, as the header of
     * the document tells which one it uses.
     */
    @Bean
    ServerHttpMessageConvertersCustomizer smileConverterCustomizer(ObjectProvider<JacksonProperties> jackson) {
        SmileMapper.Builder smileMapper = smileMapper(jackson.getIfAvailable());
        return converters -> converters.withSmileConverter(new JacksonSmileHttpMessageConverter(smileMapper));
    }

    private static SmileMapper.Builder smileMapper(JacksonProperties jackson) {
        SmileMapper.Builder builder = SmileMapper.builder().disable(SmileWriteFeature.ENCODE_BINARY_AS_7BIT);
        JsonInclude.Include inclusion = jackson == null ? null : jackson.getDefaultPropertyInclusion();
        if (inclusion != null) {
            builder.changeDefaultPropertyInclusion(
                    value -> value.withValueInclusion(inclusion).withContentInclusion(inclusion));
        }
        return builder;
    }
}
