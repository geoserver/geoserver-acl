/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import com.fulcrumgenomics.jlibdeflate.LibdeflateCompressor;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;

/**
 * Compresses with libdeflate at level 1, about ten times faster than zlib at level 6.
 *
 * <p>A libdeflate compressor cannot be shared between threads. Each call borrows one from a pool holding one per
 * processor; when the pool is empty, the call creates a compressor and closes it afterwards if the pool is full.
 */
class LibdeflateGzipCompressor implements GzipCompressor {

    private final int level;

    private final BlockingQueue<LibdeflateCompressor> pool;

    LibdeflateGzipCompressor(int level) {
        this.level = level;
        this.pool = new ArrayBlockingQueue<>(Runtime.getRuntime().availableProcessors());
    }

    @Override
    public byte[] gzip(byte[] data, int length) {
        LibdeflateCompressor compressor = borrow();
        try {
            return compressor.gzipCompress(data, 0, length);
        } finally {
            giveBack(compressor);
        }
    }

    private LibdeflateCompressor borrow() {
        LibdeflateCompressor pooled = pool.poll();
        if (pooled != null) {
            return pooled;
        }
        return new LibdeflateCompressor(level);
    }

    private void giveBack(LibdeflateCompressor compressor) {
        boolean pooled = pool.offer(compressor);
        if (!pooled) {
            compressor.close();
        }
    }
}
