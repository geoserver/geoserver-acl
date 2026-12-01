/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;

class GzipCompressorTest {

    @Test
    void testLibdeflateRoundTrip() {
        assertRoundTrip(new LibdeflateGzipCompressor(1));
    }

    @Test
    void testJdkRoundTrip() {
        assertRoundTrip(new JdkGzipCompressor(1));
    }

    @Test
    void testLengthHonored() {
        byte[] data = json(100);
        byte[] expected = Arrays.copyOf(data, 10);

        assertThat(gunzip(new LibdeflateGzipCompressor(1).gzip(data, 10))).isEqualTo(expected);
        assertThat(gunzip(new JdkGzipCompressor(1).gzip(data, 10))).isEqualTo(expected);
    }

    @Test
    void testFallsBackWithoutNative() {
        GzipCompressor compressor = GzipCompressor.create(() -> {
            throw new UnsatisfiedLinkError("test");
        });
        assertThat(compressor).isInstanceOf(JdkGzipCompressor.class);
    }

    @Test
    void testConcurrentUse() throws Exception {
        LibdeflateGzipCompressor compressor = new LibdeflateGzipCompressor(1);
        ExecutorService executor = Executors.newFixedThreadPool(32);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int task = 0; task < 32; task++) {
                results.add(executor.submit(roundTrips(compressor, task)));
            }
            for (Future<Boolean> result : results) {
                assertThat(result.get()).isTrue();
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private Callable<Boolean> roundTrips(GzipCompressor compressor, int task) {
        return () -> {
            for (int call = 0; call < 50; call++) {
                byte[] data = json(1000 + task * 50 + call);
                byte[] restored = gunzip(compressor.gzip(data, data.length));
                if (!Arrays.equals(data, restored)) {
                    return false;
                }
            }
            return true;
        };
    }

    private void assertRoundTrip(GzipCompressor compressor) {
        byte[] data = json(100_000);

        byte[] gzipped = compressor.gzip(data, data.length);

        assertThat(gunzip(gzipped)).isEqualTo(data);
        assertThat(gzipped.length).isLessThan(data.length);
    }

    static byte[] json(int size) {
        StringBuilder json = new StringBuilder("[");
        int item = 0;
        while (json.length() < size) {
            json.append("{\"name\":\"attribute_").append(item++).append("\",\"access\":\"READONLY\"},");
        }
        return Arrays.copyOf(json.toString().getBytes(StandardCharsets.UTF_8), size);
    }

    static byte[] gunzip(byte[] gzipped) {
        try (GZIPInputStream in = new GZIPInputStream(new ByteArrayInputStream(gzipped))) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
