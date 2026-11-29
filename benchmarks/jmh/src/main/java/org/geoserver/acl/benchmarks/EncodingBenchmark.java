/* (c) 2026 Open Source Geospatial Foundation - all rights reserved
 * This code is licensed under the GPL 2.0 license, available at the root
 * application directory.
 */
package org.geoserver.acl.benchmarks;

import java.util.concurrent.TimeUnit;
import org.geoserver.acl.authorization.AccessInfo;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;

/**
 * The time taken by the client to decode one access decision, for a small, a medium and the largest state, as
 * JSON with WKT or Smile with WKB. The plugin receives gzipped responses: the gzip runs include decompression.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
public class EncodingBenchmark {

    @Param({"100m", "full"})
    public String profile;

    @Param({"hamburg", "hessen", "bayern"})
    public String state;

    @Param({"JSON_WKT", "SMILE_WKB"})
    public Encoding encoding;

    @Param({"false", "true"})
    public boolean gzip;

    private byte[] encoded;

    @Setup(Level.Trial)
    public void encode() {
        StateGeometries geometries = StateGeometries.load(StateGeometries.defaultManifest(), profile);
        encoded = EncodedDecisions.encode(Decisions.allowWithin(geometries.get(state)), encoding, gzip);
    }

    @Benchmark
    public AccessInfo decode() {
        return EncodedDecisions.decode(encoded, encoding, gzip);
    }
}
