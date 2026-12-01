/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.geoserver.acl.webapi.client.AclClientSettings.ResponseFormat;
import org.geoserver.acl.webapi.v1.client.ApiClient;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/**
 * Asks for Smile responses when an operation offers them. The generated client asks for JSON whenever an operation
 * offers it. JSON stays in the Accept header at a lower quality, for a service or a proxy without Smile.
 */
class ResponseFormatApiClient extends ApiClient {

    private static final String SMILE = "application/x-jackson-smile";
    private static final MediaType JSON_FALLBACK = MediaType.valueOf("application/json;q=0.9");

    private final ResponseFormat format;

    ResponseFormatApiClient(RestClient restClient, ResponseFormat format) {
        super(restClient);
        this.format = format;
    }

    @Override
    public List<MediaType> selectHeaderAccept(String[] accepts) {
        List<String> offered = Arrays.asList(accepts);
        if (format == ResponseFormat.SMILE && offered.contains(SMILE)) {
            return smileFirst(offered);
        }
        return super.selectHeaderAccept(accepts);
    }

    private static List<MediaType> smileFirst(List<String> offered) {
        List<MediaType> accept = new ArrayList<>();
        accept.add(MediaType.valueOf(SMILE));
        if (offered.contains(MediaType.APPLICATION_JSON_VALUE)) {
            accept.add(JSON_FALLBACK);
        }
        return accept;
    }
}
