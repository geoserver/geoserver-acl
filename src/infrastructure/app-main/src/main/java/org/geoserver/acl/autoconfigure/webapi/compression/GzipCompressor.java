/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Compresses response bodies to the gzip format. */
public interface GzipCompressor {

    /** The fastest level. With libdeflate, its output is 2.5% larger than zlib's level 6 on JSON responses. */
    int COMPRESSION_LEVEL = 1;

    /**
     * @return the first {@code length} bytes of {@code data}, compressed as a gzip member
     */
    byte[] gzip(byte[] data, int length);

    /**
     * Returns the libdeflate compressor, or the JDK's gzip when the native library does not load: on another
     * platform, or with a read-only temporary directory.
     */
    static GzipCompressor create() {
        return create(() -> new LibdeflateGzipCompressor(COMPRESSION_LEVEL));
    }

    /**
     * Returns the preferred compressor once it has compressed a byte, which loads its native library, or the
     * JDK's gzip if that fails.
     */
    static GzipCompressor create(Supplier<GzipCompressor> preferred) {
        try {
            GzipCompressor compressor = preferred.get();
            compressor.gzip(new byte[1], 1);
            return compressor;
        } catch (LinkageError e) {
            Logger log = LoggerFactory.getLogger(GzipCompressor.class);
            log.warn("libdeflate is not available, compressing responses with the JDK's gzip: {}", e.toString());
            return new JdkGzipCompressor(COMPRESSION_LEVEL);
        }
    }
}
