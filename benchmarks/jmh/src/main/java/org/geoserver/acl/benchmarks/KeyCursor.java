/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.util.ArrayList;
import java.util.List;
import org.geoserver.acl.authorization.AccessRequest;

/**
 * The requests of one benchmark thread, generated before the measurement: the benchmarks then measure the cache,
 * not the generation of keys. Each thread starts at its own position of the request sequence.
 */
final class KeyCursor {

    private static final int KEYS_PER_THREAD = 1 << 16;
    private static final int THREAD_STRIDE = 1_000_000;

    private final List<AccessRequest> requests;
    private int next;

    KeyCursor(RequestKeys keys, int threadIndex) {
        requests = new ArrayList<>(KEYS_PER_THREAD);
        int start = threadIndex * THREAD_STRIDE;
        for (int offset = 0; offset < KEYS_PER_THREAD; offset++) {
            requests.add(keys.accessRequestAt(start + offset));
        }
    }

    AccessRequest next() {
        AccessRequest request = requests.get(next);
        next = (next + 1) % requests.size();
        return request;
    }
}
