/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.webapi.client;

import java.util.List;
import org.apache.hc.client5.http.impl.DefaultHttpRequestRetryStrategy;
import org.apache.hc.client5.http.protocol.HttpClientContext;
import org.apache.hc.core5.http.HttpRequest;
import org.apache.hc.core5.http.HttpResponse;
import org.apache.hc.core5.http.Method;
import org.apache.hc.core5.http.protocol.HttpContext;
import org.apache.hc.core5.util.TimeValue;

/**
 * Sends a request that only reads once again, after an I/O failure such as a pooled connection closed by the
 * service, or after a 429 or 503 answer. The requests that only read are the GET requests and the authorization
 * requests, which are POST requests. A request changing rules is never sent again, as it may have reached the
 * database. A Retry-After header delays the second request by one second at most.
 */
class ReadOnlyRetryStrategy extends DefaultHttpRequestRetryStrategy {

    private static final TimeValue MAX_RETRY_INTERVAL = TimeValue.ofSeconds(1);

    private static final List<String> AUTHORIZATION_PATHS = List.of(
            "/authorization/admin",
            "/authorization/resources",
            "/authorization/resources/matchingrules",
            "/authorization/accesssummary");

    @Override
    public boolean retryRequest(HttpResponse response, int execCount, HttpContext context) {
        if (context == null) {
            return false;
        }
        HttpRequest request = HttpClientContext.cast(context).getRequest();
        return request != null && handleAsIdempotent(request) && super.retryRequest(response, execCount, context);
    }

    @Override
    public TimeValue getRetryInterval(HttpResponse response, int execCount, HttpContext context) {
        TimeValue interval = super.getRetryInterval(response, execCount, context);
        return interval.compareTo(MAX_RETRY_INTERVAL) > 0 ? MAX_RETRY_INTERVAL : interval;
    }

    @Override
    protected boolean handleAsIdempotent(HttpRequest request) {
        return Method.isSafe(request.getMethod()) || isAuthorization(request);
    }

    private static boolean isAuthorization(HttpRequest request) {
        if (!Method.POST.isSame(request.getMethod())) {
            return false;
        }
        String path = pathWithoutQuery(request.getPath());
        return AUTHORIZATION_PATHS.stream().anyMatch(path::endsWith);
    }

    private static String pathWithoutQuery(String path) {
        int query = path.indexOf('?');
        return query < 0 ? path : path.substring(0, query);
    }
}
