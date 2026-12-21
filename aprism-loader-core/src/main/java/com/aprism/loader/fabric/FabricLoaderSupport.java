package com.aprism.loader.fabric;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fabric Loader compatibility profile selection (v26.10-Alpha.1).
 *
 * <p>Aprism's Fabric support emulates a Fabric Loader version so Fabric mods
 * can resolve {@code depends.fabricloader} ranges. The v26.10 line explicitly
 * supports the 0.19 and 0.20 loader lines. The active version defaults to
 * {@link #DEFAULT_VERSION} and can be selected per launch with the
 * {@value #VERSION_PROPERTY} system property; an unsupported or malformed
 * value fails closed instead of silently pretending to be another loader.
 *
 * <p>This class is deliberately loader-version policy only: Fabric API /
 * entrypoint translation stays in the AprismRefract Fabric-Support extension.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class FabricLoaderSupport {
    // GitHub@AprismLab | AprismLab@StarsailsClover

    /** System property selecting the emulated Fabric Loader version. */
    public static final String VERSION_PROPERTY = "aprism.fabricLoaderVersion";

    /** Default emulated Fabric Loader version for the v26.10 line. */
    public static final String DEFAULT_VERSION = "0.20.1";

    /** Emulated Fabric Loader minor lines supported by this adapter layer. */
    public static final List<MinorLine> SUPPORTED_LINES =
            List.of(MinorLine.V0_19, MinorLine.V0_20);

    private static final Pattern VERSION_PATTERN =
            Pattern.compile("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?([-+].*)?$");

    /** The supported Fabric Loader minor lines. */
    public enum MinorLine {
        /** Fabric Loader 0.19.x. */
        V0_19("0.19"),
        /** Fabric Loader 0.20.x. */
        V0_20("0.20");

        private final String label;

        MinorLine(String label) {
            this.label = label;
        }

        /** @return the minor-line label (e.g. {@code "0.19"}) */
        public String label() {
            return label;
        }
    }

    /**
     * A resolved compatibility profile.
     *
     * @param version the exact loader version string exposed to mods
     * @param line    the supported loader minor line
     */
    public record Profile(String version, MinorLine line) {
        /** Validates the profile. */
        public Profile {
            if (version == null || version.isBlank() || line == null) {
                throw new IllegalArgumentException("version and line required");
            }
        }
    }

    private FabricLoaderSupport() {
    }

    /**
     * @return the active Fabric Loader version (system property or default)
     * @throws IllegalStateException when the configured version is unsupported
     */
    public static String currentVersion() {
        String configured = System.getProperty(VERSION_PROPERTY);
        try {
            return resolve(configured).version();
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Unsupported Fabric Loader version '"
                    + configured + "' in " + VERSION_PROPERTY
                    + "; supported lines: 0.19, 0.20", e);
        }
    }

    /**
     * Resolves a configured Fabric Loader version. A null or blank value
     * selects {@link #DEFAULT_VERSION}.
     *
     * @param configured the configured version (may be null/blank)
     * @return the resolved compatibility profile
     * @throws IllegalArgumentException when the version is malformed or outside
     *                                  the supported 0.19/0.20 lines
     */
    public static Profile resolve(String configured) {
        String version = configured == null || configured.isBlank()
                ? DEFAULT_VERSION : configured.trim();
        Matcher matcher = VERSION_PATTERN.matcher(version);
        if (!matcher.matches()) {
            throw new IllegalArgumentException("malformed Fabric Loader version: " + version);
        }
        String major = matcher.group(1);
        String minor = matcher.group(2);
        MinorLine line = null;
        for (MinorLine candidate : SUPPORTED_LINES) {
            if (("0".equals(major))
                    && candidate.label().equals("0." + minor)) {
                line = candidate;
                break;
            }
        }
        if (line == null) {
            throw new IllegalArgumentException("unsupported Fabric Loader line: "
                    + version + " (supported: 0.19.x, 0.20.x)");
        }
        return new Profile(version, line);
    }

    /**
     * @param version the version string to test
     * @return true when the version parses and belongs to a supported line
     */
    public static boolean isSupported(String version) {
        try {
            resolve(version);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}