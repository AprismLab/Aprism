package com.aprism.loader;

import java.io.IOException;
import java.nio.file.FileSystem;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.aprism.manifest.AprismManifest;
import com.aprism.manifest.ManifestParseException;
import com.aprism.manifest.ManifestParser;

/**
 * Scans mod directories for Aprism mod archives and parses their manifests.
 *
 * <p>Per-loader folder separation (see FACT.md 9.15): each mod loader has its
 * own directory under the game instance root. The Aprism native folder is
 * always scanned; loader-specific folders ({@code fabric-mods/},
 * {@code neoforge-mods/}, ...) are scanned only when the corresponding
 * loader-support extension is registered.
 *
 * <p>The {@link #discoverAll(Path, Map)} entry point performs the full
 * per-loader scan. The legacy {@link #discover(Path)} entry point is retained
 * for single-folder scans (Aprism native only).
 *
 * @author BlockConnect@StarsailsClover
 */
public final class ModDiscoverer {

    /** Aprism native loader key (no extension needed). */
    public static final String APRISM_NATIVE = "aprism";

    /** Fabric loader key (registered by Fabric-Support.aep). */
    public static final String FABRIC_KEY = "Fa";

    /**
     * The default Fabric Loader version that Aprism's Fabric-Support emulates.
     * Fabric mods declare {@code depends.fabricloader} ranges against the
     * runtime-selected version; see
     * {@link com.aprism.loader.fabric.FabricLoaderSupport#currentVersion()}.
     *
     * @deprecated use {@link com.aprism.loader.fabric.FabricLoaderSupport#currentVersion()}
     */
    @Deprecated
    public static final String FABRIC_LOADER_VERSION =
            com.aprism.loader.fabric.FabricLoaderSupport.DEFAULT_VERSION;

    // GitHub@NDBlockConnect | BlockConnect@StarsailsClover

    /**
     * v26.9-Alpha.8: whether a real Fabric host (Fabric Loader / Knot) is on
     * the classpath. Mirrors the probe in {@code AprismMixinBootstrap}: under
     * a Fabric host, jars carrying {@code fabric.mod.json} are loaded by the
     * host loader and must not be claimed as Aprism mods — Aprism cannot
     * satisfy Fabric modular dependency ids ({@code fabric-*-v1}) and claiming
     * them aborts the boot in {@code DependencyResolver}.
     *
     * @return true when Fabric Loader classes are loadable
     */
    public static boolean isFabricHostPresent() {
        // Only probe real host-loader implementation classes. The public
        // FabricLoader API surface is shipped as a shim by AprismRefract;
        // treating that shim as a host loader falsely hides Fabric mods from
        // Aprism when the extension is loaded alongside the core.
        for (String probe : new String[] {
                "net.fabricmc.loader.impl.launch.knot.Knot",
                "net.fabricmc.loader.impl.FabricLoaderImpl",
                "org.quiltmc.loader.impl.launch.knot.Knot"}) {
            try {
                Class.forName(probe, false, ModDiscoverer.class.getClassLoader());
                return true;
            } catch (Throwable ignored) {
                // try next marker
            }
        }
        return false;
    }

    /**
     * v26.9-Alpha.8: whether the jar carries a {@code fabric.mod.json}
     * manifest, i.e. it belongs to the Fabric host loader.
     *
     * @param jar candidate jar path
     * @return true when the archive contains fabric.mod.json
     */
    public static boolean isFabricModJar(Path jar) {
        try (FileSystem zip = FileSystems.newFileSystem(jar, (ClassLoader) null)) {
            return Files.exists(zip.getPath("fabric.mod.json"));
        } catch (IOException e) {
            return false;
        }
    }


    /** NeoForge loader key (registered by NeoForge-Support.aep). */
    public static final String NEOFORGE_KEY = "N";

    /**
     * The NeoForge version that Aprism NeoForge-Support emulates. NeoForge
     * mods may declare {@code depends.neoforge} ranges against this value;
     * it mirrors the {@code neoforge} entry in gradle/libs.versions.toml.
     */
    public static final String NEOFORGE_LOADER_VERSION = "21.4.0-beta";

    /** Forge loader key (registered by Forge-Support.aep). */
    public static final String FORGE_KEY = "Fo";

    /**
     * The Forge version that Aprism Forge-Support emulates. Forge mods may
     * declare {@code depends.forge} ranges against this value; it mirrors the
     * {@code forge} entry in gradle/libs.versions.toml (the Forge line for
     * Minecraft 1.21.4).
     */
    public static final String FORGE_LOADER_VERSION = "54.0.0";

    /** Quilt loader key (registered by Quilt-Support.aep). */
    public static final String QUILT_KEY = "Q";

    /**
     * The Quilt Loader version that Aprism Quilt-Support emulates. Quilt mods
     * may declare {@code depends.quilt_loader} ranges against this value; it
     * mirrors the {@code quilt-loader} entry in gradle/libs.versions.toml.
     */
    public static final String QUILT_LOADER_VERSION = "0.29.2";

    /** LiteLoader key (registered by LiteLoader-Support.aep). */
    public static final String LITELOADER_KEY = "L";

    /**
     * The LiteLoader version that Aprism LiteLoader-Support emulates.
     * LiteLoader mods rarely declare loader dependencies, but the environment
     * exposes this value for {@code depends.liteloader} resolution.
     */
    public static final String LITELOADER_LOADER_VERSION = "1.12.2";

    /** The archive format of a discovered mod. */
    public enum ModFormat { AJE, JAR, LITEMOD }

    /** A mod discovered on disk. */
    public record DiscoveredMod(
            Path path,
            AprismManifest manifest,
            ModFormat format,
            String loaderKey,
            String loaderFolder) {
    }

    /**
     * A mod archive whose manifest could not be read or parsed.
     *
     * @param path      the archive path
     * @param loaderKey the loader key for the folder that contained it
     * @param id        best-effort unit id (file stem)
     * @param message   human-readable failure description
     */
    public record DiscoveryFailure(Path path, String loaderKey, String id, String message) {
    }

    /**
     * Result of a discovery pass: valid mods plus per-archive failures. A
     * malformed archive is isolated into {@code failures} and never aborts the
     * scan of the remaining folder entries.
     *
     * @param mods     discovered valid mods
     * @param failures per-archive manifest/read failures
     */
    public record DiscoveryResult(List<DiscoveredMod> mods, List<DiscoveryFailure> failures) {
        public DiscoveryResult {
            mods = List.copyOf(mods);
            failures = List.copyOf(failures);
        }
    }

    private final ManifestParser parser = new ManifestParser();

    /**
     * Discovers Aprism native mods in a single directory. Equivalent to
     * {@code discoverAll(root, Map.of())} but returns only the mods from the
     * given directory tagged as Aprism native.
     *
     * @param modsDir the mods directory
     * @return the list of discovered mods
     */
    public List<DiscoveredMod> discover(Path modsDir) {
        DiscoveryResult result = discoverResult(modsDir);
        logFailures(result.failures());
        return new ArrayList<>(result.mods());
    }

    /**
     * Single-directory discovery retaining per-archive failures.
     *
     * @param modsDir the mods directory
     * @return discovered mods and failures
     */
    public DiscoveryResult discoverResult(Path modsDir) {
        List<DiscoveredMod> out = new ArrayList<>();
        List<DiscoveryFailure> failures = new ArrayList<>();
        scanFolder(modsDir, APRISM_NATIVE, out, failures);
        out.sort((a, b) -> a.path().compareTo(b.path()));
        return new DiscoveryResult(out, failures);
    }

    /**
     * Scans the Aprism native {@code mods/} folder plus every loader-specific
     * folder declared by registered loader-support extensions.
     *
     * <p>The {@code loaderFolders} map comes from {@link ExtensionLoader} and
     * maps loader key (e.g. {@code "Fa"}) to the folder name relative to the
     * game root (e.g. {@code "fabric-mods"}).
     *
     * @param gameRoot       the game instance root (contains {@code mods/},
     *                       {@code fabric-mods/}, etc.)
     * @param loaderFolders  the registered loader-support folders (may be empty)
     * @return the discovered mods, sorted by loader key then path
     */
    public List<DiscoveredMod> discoverAll(Path gameRoot, Map<String, String> loaderFolders) {
        DiscoveryResult result = discoverAllResult(gameRoot, loaderFolders);
        logFailures(result.failures());
        return new ArrayList<>(result.mods());
    }

    /**
     * Full per-loader scan retaining per-archive failures. The runtime uses
     * this entry point so broken manifests become FAILED entries in the load
     * report instead of silently disappearing.
     *
     * @param gameRoot      the game instance root
     * @param loaderFolders registered loader-support folders (may be empty)
     * @return discovered mods and failures
     */
    public DiscoveryResult discoverAllResult(Path gameRoot, Map<String, String> loaderFolders) {
        List<DiscoveredMod> out = new ArrayList<>();
        List<DiscoveryFailure> failures = new ArrayList<>();

        // Phase 1: always scan Aprism native mods/ folder
        Path nativeDir = gameRoot.resolve("mods");
        scanFolder(nativeDir, APRISM_NATIVE, out, failures);

        // Phase 2: scan each registered loader folder
        if (loaderFolders != null) {
            for (Map.Entry<String, String> entry : loaderFolders.entrySet()) {
                Path dir = gameRoot.resolve(entry.getValue());
                scanFolder(dir, entry.getKey(), out, failures);
            }
        }

        out.sort((a, b) -> {
            int c = a.loaderKey().compareTo(b.loaderKey());
            if (c != 0) {
                return c;
            }
            return a.path().compareTo(b.path());
        });
        return new DiscoveryResult(out, failures);
    }

    private void scanFolder(Path dir, String loaderKey, List<DiscoveredMod> out,
            List<DiscoveryFailure> failures) {
        if (!Files.isDirectory(dir)) {
            return;
        }
        try (Stream<Path> stream = Files.list(dir)) {
            stream.sorted().forEach(file -> parseFile(file, loaderKey, dir, out, failures));
        } catch (IOException e) {
            throw new RuntimeException("Failed to scan mods directory: " + dir, e);
        }
    }

    /**
     * Parses a single candidate file and appends it to the results if it is a
     * recognized mod archive. A malformed archive is recorded as a failure
     * and does not abort the scan.
     *
     * @param file       the candidate file
     * @param loaderKey  the loader key for this folder
     * @param folder     the folder being scanned
     * @param out        the accumulator for discovered mods
     * @param failures   the accumulator for per-archive failures
     */
    private void parseFile(Path file, String loaderKey, Path folder,
            List<DiscoveredMod> out, List<DiscoveryFailure> failures) {
        String fileName = file.getFileName().toString();
        String name = fileName.toLowerCase();
        String fallbackId = fileName.contains(".")
                ? fileName.substring(0, fileName.lastIndexOf('.'))
                : fileName;
        try {
            if (name.endsWith(".aje")) {
                AprismManifest m = readAjeManifest(file);
                if (m != null) {
                    out.add(new DiscoveredMod(file, m, ModFormat.AJE, loaderKey,
                            folder.getFileName().toString()));
                } else {
                    failures.add(new DiscoveryFailure(file, loaderKey, fallbackId,
                            "missing aprism.manifest.json"));
                }
            } else if (name.endsWith(".litemod")) {
                AprismManifest m = parser.tryParseLiteLoaderManifest(file).orElse(null);
                if (m != null) {
                    out.add(new DiscoveredMod(file, m, ModFormat.LITEMOD, loaderKey,
                            folder.getFileName().toString()));
                }
            } else if (name.endsWith(".jar")) {
                // Quilt first: Quilt mods carry quilt.mod.json (and sometimes a
                // fabric.mod.json compat stub too); the native Quilt projection
                // preserves the quilt_loader entrypoints that the compat stub
                // would lose. Fabric mods never carry quilt.mod.json, so this
                // ordering cannot misroute a pure Fabric mod.
                AprismManifest m = parser.tryParseQuiltManifest(file)
                        .or(() -> parser.tryParseFabricManifest(file))
                        .or(() -> parser.tryParseNeoForgeManifest(file))
                        .or(() -> parser.tryParseLegacyForgeManifest(file))
                        .orElse(null);
                if (m != null) {
                    out.add(new DiscoveredMod(file, m, ModFormat.JAR, loaderKey,
                            folder.getFileName().toString()));
                }
            }
        } catch (Exception e) {
            Throwable cause = e.getCause() != null ? e.getCause() : e;
            String detail = cause.getMessage() != null && !cause.getMessage().isBlank()
                    ? cause.getClass().getSimpleName() + ": " + cause.getMessage()
                    : cause.getClass().getSimpleName();
            if (name.endsWith(".aje")) {
                detail = "aprism.manifest.json: " + detail;
            }
            failures.add(new DiscoveryFailure(file, loaderKey, fallbackId, detail));
        }
    }

    /**
     * Reads the {@code aprism.manifest.json} from the root of a {@code .aje}
     * zip archive. Missing entry returns {@code null}; unreadable archives and
     * malformed manifests propagate to the caller so they can be reported.
     *
     * @param ajeFile the .aje archive path
     * @return the parsed manifest, or {@code null} if the entry is absent
     * @throws IOException            if the archive cannot be opened
     * @throws ManifestParseException if the manifest cannot be parsed
     */
    private AprismManifest readAjeManifest(Path ajeFile)
            throws IOException, ManifestParseException {
        try (FileSystem fs = FileSystems.newFileSystem(ajeFile, (ClassLoader) null)) {
            Path entry = fs.getPath("aprism.manifest.json");
            if (Files.exists(entry)) {
                return parser.parse(entry);
            }
            return null;
        }
    }

    private static void logFailures(List<DiscoveryFailure> failures) {
        for (DiscoveryFailure failure : failures) {
            java.util.logging.Logger.getLogger("aprism.loader").warning(
                    "Skipping unreadable mod archive " + failure.path().getFileName()
                            + ": " + failure.message());
        }
    }

    /**
     * Groups discovered mods by their loader key.
     *
     * @param mods the discovered mods
     * @return a map of loader key to mods (insertion order preserved)
     */
    public static Map<String, List<DiscoveredMod>> groupByLoader(List<DiscoveredMod> mods) {
        Map<String, List<DiscoveredMod>> groups = new LinkedHashMap<>();
        for (DiscoveredMod dm : mods) {
            groups.computeIfAbsent(dm.loaderKey(), k -> new ArrayList<>()).add(dm);
        }
        return groups;
    }
}
