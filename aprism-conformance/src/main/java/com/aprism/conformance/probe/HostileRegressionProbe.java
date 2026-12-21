package com.aprism.conformance.probe;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import com.aprism.api.registry.ResourceKey;
import com.aprism.conformance.CoverageMatrix;
import com.aprism.conformance.Probe;
import com.aprism.conformance.ProbeResult;
import com.aprism.loader.mapping.MappingCache;
import com.aprism.loader.netinterop.NetworkEnvelope;
import com.aprism.loader.reginterop.RegistrySchema;

/**
 * Hostile-regression probe (v26.9-Alpha.9): a representative adversarial
 * sweep across the infrastructure surface must fail CLOSED everywhere -
 * traversal logical names, oversize frames, illegal schema attributes. The
 * deep per-area attacks live in the hostile test suite; this probe keeps the
 * matrix honest about the hostile posture on every conformance run.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class HostileRegressionProbe implements Probe {
    //GitHub@NDBlockConnect | BlockConnect@StarsailsClover

    @Override
    public ProbeResult run() {
        CoverageMatrix.Cell cell = new CoverageMatrix.Cell("lifecycle",
                "hostile-input regression sweep", "unit",
                CoverageMatrix.Status.CONTRACT_ONLY,
                "executed by ConformanceKit on every run; deep attacks in"
                        + " com.aprism.loader.hostile");
        try {
            // 1. Cache traversal must be refused.
            boolean traversalRefused;
            try (var temp = new TempDirHolder()) {
                MappingCache cache = new MappingCache(temp.path());
                try {
                    cache.put("../escape", new byte[] {1});
                    traversalRefused = false;
                } catch (Exception refused) {
                    traversalRefused = true;
                }
            }
            // 2. Oversize frame must be refused.
            boolean oversizeRefused;
            try {
                new NetworkEnvelope(1, "src",
                        com.aprism.api.networking.NetworkDirection.CLIENT_TO_SERVER,
                        "a:b", null,
                        new byte[NetworkEnvelope.DEFAULT_MAX_PAYLOAD + 1]);
                oversizeRefused = false;
            } catch (Exception refused) {
                oversizeRefused = true;
            }
            // 3. Illegal schema attribute must be refused.
            boolean schemaRefused;
            try {
                new RegistrySchema.Entry(RegistrySchema.Kind.ITEM,
                        ResourceKey.parse("aprism:atk"),
                        Map.of("mystery", "1"));
                schemaRefused = false;
            } catch (IllegalArgumentException refused) {
                schemaRefused = true;
            }
            boolean pass = traversalRefused && oversizeRefused && schemaRefused;
            return new ProbeResult(cell, pass, "traversalRefused="
                    + traversalRefused + " oversizeRefused=" + oversizeRefused
                    + " schemaRefused=" + schemaRefused);
        } catch (Throwable t) {
            return new ProbeResult(cell, false, t.toString());
        }
    }

    /** Tiny scoped temp directory for the probe. */
    private static final class TempDirHolder implements AutoCloseable {
        private final Path path;

        TempDirHolder() throws Exception {
            path = Files.createTempDirectory("aprism-hostile-probe");
        }

        Path path() {
            return path;
        }

        @Override
        public void close() {
            try {
                Files.walk(path)
                        .sorted(java.util.Comparator.reverseOrder())
                        .forEach(p -> p.toFile().delete());
            } catch (Exception ignored) {
                // best effort cleanup
            }
        }
    }
}
