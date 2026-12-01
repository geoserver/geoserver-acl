/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import java.util.List;
import org.springframework.util.MimeType;
import org.springframework.util.MimeTypeUtils;

/**
 * What {@link GzipResponseWrapper} compresses, and how.
 *
 * @param mimeTypes the content types to compress
 * @param minResponseSize the size below which a body is sent as it is
 * @param bufferLimit the size above which a body is compressed as it is written, instead of at once
 * @param compressor compresses the bodies held in memory
 */
record GzipSettings(List<MimeType> mimeTypes, long minResponseSize, int bufferLimit, GzipCompressor compressor) {

    /** Only responses with status 200. */
    boolean isCompressible(int status) {
        return status == 200;
    }

    boolean isCompressible(String contentType) {
        if (contentType == null) {
            return false;
        }
        MimeType type = MimeTypeUtils.parseMimeType(contentType);
        return mimeTypes.stream().anyMatch(compressible -> compressible.includes(type));
    }
}
