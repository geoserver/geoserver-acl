/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.persistence.jpa.it;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.geoserver.acl.domain.filter.RuleQuery;
import org.geoserver.acl.domain.filter.predicate.SpecialFilterType;
import org.geoserver.acl.domain.rules.Rule;
import org.geoserver.acl.domain.rules.RuleFilter;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Runs the tests of {@link RuleAdminServiceJpaIT} against PostgreSQL. */
@Testcontainers(disabledWithoutDocker = true)
class RuleAdminServiceJpaPostGIS_IT extends RuleAdminServiceJpaIT {

    private static final DockerImageName POSTGIS_IMAGE_NAME =
            DockerImageName.parse("imresamu/postgis:15-3.4").asCompatibleSubstituteFor("postgres");

    @Container
    static PostgreSQLContainer postgis = new PostgreSQLContainer(POSTGIS_IMAGE_NAME);

    @DynamicPropertySource
    static void registerPostgresProperties(DynamicPropertyRegistry registry) {
        registry.add("geoserver.acl.datasource.url", postgis::getJdbcUrl);
        registry.add("geoserver.acl.datasource.username", postgis::getUsername);
        registry.add("geoserver.acl.datasource.password", postgis::getPassword);
    }

    // not in the shared tests: H2 lower-cases the column with the JVM locale and would fail once tokens ignore it
    @Test
    void tokenIgnoresJvmLocale() {
        ruleAdminService.insert(Rule.limit().withPriority(1));
        Locale defaultLocale = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            assertThat(ruleAdminService.count(List.of("LIMIT"))).isEqualTo(1);
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }

    // a Turkish locale upper-cases the i of gs:Clip to a dotted capital, PostgreSQL does not
    @Test
    void processIgnoresJvmLocale() {
        Rule clip = ruleAdminService.insert(Rule.deny().withPriority(1).withSubfield("gs:Clip"));
        Locale defaultLocale = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("tr"));
        try {
            RuleFilter byClip = new RuleFilter(SpecialFilterType.ANY).setSubfield("gs:Clip");
            List<Rule> matches = ruleAdminService.getAll(RuleQuery.of(byClip)).toList();
            assertThat(matches).containsExactly(clip);
        } finally {
            Locale.setDefault(defaultLocale);
        }
    }
}
