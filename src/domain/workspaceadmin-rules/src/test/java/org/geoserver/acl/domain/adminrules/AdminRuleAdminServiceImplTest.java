/* (c) 2026  Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.domain.adminrules;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class AdminRuleAdminServiceImplTest {

    private final AdminRuleAdminService service = new AdminRuleAdminServiceImpl(new MemoryAdminRuleRepository());
    private final List<AdminRuleEvent> events = new ArrayList<>();

    @Test
    void deleteAllPublishesIds() {
        AdminRule r1 = service.insert(AdminRule.user().withWorkspace("ws1"));
        AdminRule r2 = service.insert(AdminRule.admin().withWorkspace("ws2"));
        service.setEventPublisher(events::add);

        assertThat(service.deleteAll()).isEqualTo(2);
        assertThat(events).containsExactly(AdminRuleEvent.deleted(r1.id(), r2.id()));
    }

    // an admin rule event names at least one rule
    @Test
    void deleteAllWithoutRules() {
        service.setEventPublisher(events::add);

        assertThat(service.deleteAll()).isZero();
        assertThat(events).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void shiftOffsetBelowOne(long offset) {
        AdminRule rule = service.insert(AdminRule.user().withWorkspace("ws1").withPriority(2));

        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> service.shift(1, offset));
        assertThat(e).hasMessageContaining("Positive offset required");
        assertThat(service.get(rule.id()))
                .hasValueSatisfying(r -> assertThat(r.priority()).isEqualTo(2));
    }

    @Test
    void updateUnknownRule() {
        AdminRule deleted = service.insert(AdminRule.user().withWorkspace("ws1"));
        service.delete(deleted.id());

        AdminRuleNotFoundException e = assertThrows(AdminRuleNotFoundException.class, () -> service.update(deleted));
        assertThat(e).hasMessage("AdminRule " + deleted.id() + " does not exist");
    }

    @Test
    void swapUnknownRule() {
        AdminRule r1 = service.insert(AdminRule.user().withWorkspace("ws1"));
        AdminRule deleted = service.insert(AdminRule.user().withWorkspace("ws2"));
        service.delete(deleted.id());

        assertThrows(AdminRuleNotFoundException.class, () -> service.swap(r1.id(), deleted.id()));
    }
}
