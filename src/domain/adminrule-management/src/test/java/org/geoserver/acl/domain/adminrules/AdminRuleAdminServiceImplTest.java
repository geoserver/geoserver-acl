/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.adminrules;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class AdminRuleAdminServiceImplTest {

    private final AdminRuleAdminService service = new AdminRuleAdminServiceImpl(new MemoryAdminRuleRepository());
    private final List<AdminRuleEvent> events = new ArrayList<>();

    @Test
    void deleteAllPublishesIds() {
        AdminRule r1 = service.insert(AdminRule.user().withWorkspace("ws1"));
        AdminRule r2 = service.insert(AdminRule.admin().withWorkspace("ws2"));
        service.setEventPublisher(events::add);

        assertThat(service.deleteAll()).isEqualTo(2);
        assertThat(events).containsExactly(AdminRuleEvent.deleted(r1.getId(), r2.getId()));
    }

    // an admin rule event names at least one rule
    @Test
    void deleteAllWithoutRules() {
        service.setEventPublisher(events::add);

        assertThat(service.deleteAll()).isZero();
        assertThat(events).isEmpty();
    }
}
