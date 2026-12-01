/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

/** The response encodings of the API: the service writes WKT with JSON and WKB with Smile. */
public enum Encoding {
    JSON_WKT,
    SMILE_WKB
}
