/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.geoserver.acl.authorization.AccessInfo;
import org.geoserver.acl.webapi.v1.client.ApiClient;
import org.geoserver.acl.webapi.v1.mapper.AclApiModelMapper;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.smile.SmileMapper;

/**
 * Access decisions as the API sends them: mapped to the API model and written as JSON or Smile, gzipped or not.
 * Decoding follows the client: the Jackson mapper of the generated client, then the model mapping.
 */
public final class EncodedDecisions {

    private static final ObjectMapper JSON = ApiClient.createDefaultMapper(null);
    private static final ObjectMapper SMILE = SmileMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();
    private static final AclApiModelMapper MODEL_MAPPER = new AclApiModelMapper();

    private EncodedDecisions() {}

    public static byte[] encode(AccessInfo info, Encoding encoding, boolean gzip) {
        // the geometry encoding is a thread-local setting of the mapper, as in the service
        MODEL_MAPPER.setUseWkb(encoding == Encoding.SMILE_WKB);
        org.geoserver.acl.webapi.v1.model.AccessInfo response = MODEL_MAPPER.toApi(info);
        byte[] body = mapperFor(encoding).writeValueAsBytes(response);
        return gzip ? gzip(body) : body;
    }

    public static AccessInfo decode(byte[] bytes, Encoding encoding, boolean gzip) {
        byte[] body = gzip ? gunzip(bytes) : bytes;
        org.geoserver.acl.webapi.v1.model.AccessInfo response =
                mapperFor(encoding).readValue(body, org.geoserver.acl.webapi.v1.model.AccessInfo.class);
        return MODEL_MAPPER.toModel(response);
    }

    private static ObjectMapper mapperFor(Encoding encoding) {
        return encoding == Encoding.SMILE_WKB ? SMILE : JSON;
    }

    private static byte[] gzip(byte[] body) {
        ByteArrayOutputStream compressed = new ByteArrayOutputStream(body.length / 4);
        try (OutputStream out = new GZIPOutputStream(compressed)) {
            out.write(body);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return compressed.toByteArray();
    }

    private static byte[] gunzip(byte[] bytes) {
        try (InputStream in = new GZIPInputStream(new ByteArrayInputStream(bytes))) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
