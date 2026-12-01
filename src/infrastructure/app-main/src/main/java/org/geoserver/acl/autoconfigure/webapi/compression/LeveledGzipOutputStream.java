/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.autoconfigure.webapi.compression;

import java.io.IOException;
import java.io.OutputStream;
import java.util.zip.GZIPOutputStream;

/** A gzip stream at a given compression level: {@link GZIPOutputStream} has no constructor for it. */
class LeveledGzipOutputStream extends GZIPOutputStream {

    LeveledGzipOutputStream(OutputStream out, int level) throws IOException {
        super(out, 8192);
        def.setLevel(level);
    }
}
