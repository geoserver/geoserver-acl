/* (c) 2023  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.config.webapi.v1.server;

import org.geoserver.acl.config.application.ApplicationServicesConfiguration;
import org.geoserver.acl.config.domain.DomainServicesConfiguration;
import org.geoserver.acl.domain.adminrules.AdminRuleAdminService;
import org.geoserver.acl.domain.rules.RuleAdminService;
import org.geoserver.acl.webapi.v1.server.DataRulesApiController;
import org.geoserver.acl.webapi.v1.server.DataRulesApiDelegate;
import org.geoserver.acl.webapi.v1.server.DataRulesApiDelegateImpl;
import org.geoserver.acl.webapi.v1.server.DataRulesApiSupport;
import org.geoserver.acl.webapi.v1.server.RequestBodyBufferingServletFilter;
import org.geoserver.acl.webapi.v1.server.RulesApiExceptionHandler;
import org.geoserver.acl.webapi.v1.server.WorkspaceAdminRulesApiController;
import org.geoserver.acl.webapi.v1.server.WorkspaceAdminRulesApiDelegate;
import org.geoserver.acl.webapi.v1.server.WorkspaceAdminRulesApiDelegateImpl;
import org.geoserver.acl.webapi.v1.server.WorkspaceAdminRulesApiSupport;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.web.context.request.NativeWebRequest;

/**
 * Provides the {@link DataRulesApiController} and {@link WorkspaceAdminRulesApiController}, and the
 * {@link RulesApiExceptionHandler} of their errors
 */
@Configuration(proxyBeanMethods = false)
@Import({DomainServicesConfiguration.class, ApplicationServicesConfiguration.class})
class WebapiServerDomainServicesConfiguration {

    @Bean
    RequestBodyBufferingServletFilter patchBufferingFilter() {
        return new RequestBodyBufferingServletFilter();
    }

    @Bean
    DataRulesApiController rulesApiController(DataRulesApiDelegate delegate) {
        return new DataRulesApiController(delegate);
    }

    @Bean
    WorkspaceAdminRulesApiController adminRulesApiController(WorkspaceAdminRulesApiDelegate delegate) {
        return new WorkspaceAdminRulesApiController(delegate);
    }

    @Bean
    RulesApiExceptionHandler rulesApiExceptionHandler() {
        return new RulesApiExceptionHandler();
    }

    @Bean
    DataRulesApiDelegate rulesApiDelegate(RuleAdminService rules, DataRulesApiSupport support) {
        return new DataRulesApiDelegateImpl(rules, support);
    }

    @Bean
    DataRulesApiSupport rulesApiImplSupport(NativeWebRequest nativeReq) {

        return new DataRulesApiSupport(nativeReq);
    }

    @Bean
    WorkspaceAdminRulesApiDelegate adminRulesApiDelegate(
            AdminRuleAdminService service, WorkspaceAdminRulesApiSupport support) {
        return new WorkspaceAdminRulesApiDelegateImpl(service, support);
    }

    @Bean
    WorkspaceAdminRulesApiSupport adminRulesApiImplSupport(NativeWebRequest nativeReq) {

        return new WorkspaceAdminRulesApiSupport(nativeReq);
    }
}
