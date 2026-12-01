/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.geoserver.acl.benchmarks.EncodingSizesReport.EncodingSize;
import org.junit.jupiter.api.Test;

class EncodingSizesReportTest {

    @Test
    void reportsEachCombination() {
        List<EncodingSize> rows = EncodingSizesReport.rows();

        assertThat(rows).hasSize(2 * 16 * 2 * 2);
        EncodingSize bayern = rows.stream()
                .filter(row -> row.profile().equals("full") && row.state().equals("bayern"))
                .filter(row -> row.encoding() == Encoding.SMILE_WKB && !row.gzip())
                .findFirst()
                .orElseThrow();
        assertThat(bayern.points()).isEqualTo(118_310);
        // WKB stores 16 bytes per point
        assertThat(bayern.bytes()).isGreaterThan(118_310L * 16);
    }
}
