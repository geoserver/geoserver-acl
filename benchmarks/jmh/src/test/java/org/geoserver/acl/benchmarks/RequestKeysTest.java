/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.geoserver.acl.authorization.AccessRequest;
import org.geoserver.acl.benchmarks.RequestKeys.Size;
import org.junit.jupiter.api.Test;

class RequestKeysTest {

    @Test
    void keysAreDeterministic() {
        RequestKeys first = RequestKeys.generate(Size.LARGE, 7, 1.0);
        RequestKeys second = RequestKeys.generate(Size.LARGE, 7, 1.0);

        for (int index = 0; index < 1000; index++) {
            assertThat(second.accessRequestAt(index)).isEqualTo(first.accessRequestAt(index));
        }
    }

    @Test
    void largeHasTenThousandKeys() {
        List<AccessRequest> keys = RequestKeys.generate(Size.LARGE, 7, 1.0).distinctAccessRequests(10_000);

        assertThat(keys).hasSize(10_000);
        assertThat(new HashSet<>(keys)).hasSize(10_000);
    }

    @Test
    void smallHasSixThousandKeys() {
        assertThat(RequestKeys.generate(Size.SMALL, 7, 1.0).distinctCount()).isEqualTo(6000);
    }

    @Test
    void roleCountsFollowTheShares() {
        List<AccessRequest> keys = RequestKeys.generate(Size.LARGE, 7, 1.0).distinctAccessRequests(100_000);

        Map<String, Integer> rolesByUser = new HashMap<>();
        for (AccessRequest key : keys) {
            rolesByUser.put(key.user(), key.roles().size());
        }
        Map<Integer, Integer> usersByRoleCount = new HashMap<>();
        for (Integer roleCount : rolesByUser.values()) {
            usersByRoleCount.merge(roleCount, 1, Integer::sum);
        }

        assertThat(rolesByUser).hasSize(2000);
        assertThat(usersByRoleCount).isEqualTo(Map.of(1, 1000, 2, 700, 3, 300));
    }

    @Test
    void firstRoleOnBayern() {
        RequestKeys keys = RequestKeys.generate(Size.LARGE, 7, 1.0);

        assertThat(keys.rolesState("ROLE_R01")).isEqualTo("bayern");
        assertThat(keys.rolesState("ROLE_R17")).isEqualTo("bayern");
    }

    @Test
    void popularUserFirst() {
        RequestKeys keys = RequestKeys.generate(Size.SMALL, 7, 1.0);

        Map<String, Integer> requestsByUser = new HashMap<>();
        for (int index = 0; index < 10_000; index++) {
            requestsByUser.merge(keys.accessRequestAt(index).user(), 1, Integer::sum);
        }
        String mostFrequent = requestsByUser.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .orElseThrow()
                .getKey();

        assertThat(mostFrequent).isEqualTo("u0001");
        Set<String> services = new HashSet<>();
        for (int index = 0; index < 1000; index++) {
            AccessRequest request = keys.accessRequestAt(index);
            services.add(request.service() + " " + request.request());
        }
        assertThat(services).containsExactlyInAnyOrder("WMS GetMap", "WMS GetFeatureInfo", "WFS GetFeature");
    }
}
