package com.aprism.loader.resources;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;

/**
 * Index of the Minecraft resource/data-pack files shipped by one Aprism mod
 * (v26.11-Alpha.1).
 *
 * <p>Two canonical locations are scanned:
 * <ul>
 *   <li>the embedded {@code <modid>.jar} inside an {@code .aje} archive (normal
 *       Gradle {@code src/main/resources} output: {@code assets/...},
 *       {@code data/...});</li>
 *   <li>the {@code resources/} overlay directory of an {@code .aje} archive,
 *       produced by {@code aprismPackaging.extraResources}.</li>
 * </ul>
 * Later sources override earlier ones ({@code resources/} overrides the embedded
 * jar). The index only records entry locations; bytes are read lazily when the
 * game's resource manager asks for them. No archive is extracted to disk.
 *
 * @author AprismLab@StarsailsClover
 */
public final class ModResourceIndex {

    /** The two Minecraft pack resource namespaces. */
    public enum Kind {
        CLIENT("assets"),
        DATA("data");

        private final String directory;

        Kind(String directory) {
            this.directory = directory;
        }

        public String directory() {
            return directory;
        }
    }

    /** A lightweight description of one indexed resource. */
    public record ResourceRef(Kind kind, String namespace, String path, long size) {
    }

    private enum LocatorType {
        DIRECTORY,
        ZIP_ENTRY,
        NESTED_JAR_ENTRY
    }

    private record Locator(LocatorType type, String entry, String nestedEntry, long size) {
    }

    private final String modId;
    private final Path source;
    private final boolean directorySource;
    private final Map<Kind, Map<String, TreeMap<String, Locator>>> resources;

    private ModResourceIndex(String modId, Path source, boolean directorySource) {
        this.modId = modId;
        this.source = source.toAbsolutePath().normalize();
        this.directorySource = directorySource;
        this.resources = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) {
            resources.put(kind, new TreeMap<>());
        }
    }

    /**
     * Scans a mod source (directory, {@code .jar}, or {@code .aje} archive).
     *
     * @param modId owning mod id
     * @param source mod source path
     * @return the populated index (possibly empty)
     * @throws IOException if the source cannot be read
     */
    public static ModResourceIndex scan(String modId, Path source) throws IOException {
        if (source == null) {
            throw new IOException("null mod source");
        }
        Path normalized = source.toAbsolutePath().normalize();
        ModResourceIndex index = new ModResourceIndex(modId, normalized, Files.isDirectory(normalized));
        if (Files.isDirectory(normalized)) {
            index.scanDirectory(normalized);
        } else if (Files.isRegularFile(normalized)) {
            index.scanZipArchive(normalized);
        } else {
            throw new IOException("mod source does not exist: " + normalized);
        }
        return index;
    }

    private void scanDirectory(Path root) throws IOException {
        // 1. Standard Gradle resources at the root (assets/, data/) take the
        //    same precedence as an embedded main jar.
        for (Kind kind : Kind.values()) {
            Path base = root.resolve(kind.directory());
            scanDirectoryTree(root, base, kind, true);
        }
        // 2. The .aje resources/ overlay wins on collisions.
        for (Kind kind : Kind.values()) {
            Path base = root.resolve("resources").resolve(kind.directory());
            scanDirectoryTree(root, base, kind, true);
        }
    }

    private void scanDirectoryTree(Path root, Path base, Kind kind, boolean overlay) throws IOException {
        if (!Files.isDirectory(base)) {
            return;
        }
        try (var stream = Files.walk(base)) {
            List<Path> files = stream.filter(Files::isRegularFile)
                    .sorted()
                    .toList();
            for (Path file : files) {
                String relative = base.relativize(file).toString().replace('\\', '/');
                Parsed parsed = parseRelative(kind, relative);
                if (parsed == null) {
                    continue;
                }
                String rootRelative = root.relativize(file).toString().replace('\\', '/');
                Locator locator = new Locator(LocatorType.DIRECTORY, rootRelative, null, safeSize(file));
                put(kind, parsed.namespace, parsed.path, safeSize(file), locator);
            }
        }
    }

    private void scanZipArchive(Path archive) throws IOException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            // 1. Embedded root jars (the canonical <modid>.jar, plus any other
            //    top-level jar for compatibility with hand-built archives).
            List<ZipEntry> embeddedJars = new ArrayList<>();
            List<ZipEntry> directAssets = new ArrayList<>();
            List<ZipEntry> overlayAssets = new ArrayList<>();
            var entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) {
                    continue;
                }
                String name = normalizeEntryName(entry.getName());
                if (!name.contains("/") && name.endsWith(".jar")) {
                    if (name.equals(modId + ".jar")) {
                        embeddedJars.add(0, entry);
                    } else {
                        embeddedJars.add(entry);
                    }
                } else if (name.startsWith("resources/")) {
                    overlayAssets.add(entry);
                } else if (name.startsWith("assets/") || name.startsWith("data/")) {
                    directAssets.add(entry);
                }
            }
            for (ZipEntry jar : embeddedJars) {
                scanNestedJar(zip, jar);
            }
            for (ZipEntry entry : directAssets) {
                addZipEntry(entry, normalizeEntryName(entry.getName()), null);
            }
            for (ZipEntry entry : overlayAssets) {
                String name = normalizeEntryName(entry.getName());
                if (name.startsWith("resources/")) {
                    addZipEntryStream(entry, name, name.substring("resources/".length()), null);
                }
            }
        }
    }

    private void scanNestedJar(ZipFile outer, ZipEntry jarEntry) throws IOException {
        try (InputStream raw = outer.getInputStream(jarEntry);
                ZipInputStream nested = new ZipInputStream(raw)) {
            ZipEntry entry;
            while ((entry = nested.getNextEntry()) != null) {
                if (entry.isDirectory()) {
                    continue;
                }
                String name = normalizeEntryName(entry.getName());
                if (name.startsWith("assets/") || name.startsWith("data/")) {
                    addZipEntryStream(entry, name, name, jarEntry.getName());
                }
            }
        }
    }

    private void addZipEntry(ZipEntry entry, String actualName, String nestedJar) {
        addZipEntryStream(entry, actualName, actualName, nestedJar);
    }

    private void addZipEntryStream(ZipEntry entry, String actualName, String logicalName,
            String nestedJar) {
        Parsed parsed = parseLogical(logicalName);
        if (parsed == null) {
            return;
        }
        long size = entry.getSize();
        Locator locator = nestedJar == null
                ? new Locator(LocatorType.ZIP_ENTRY, actualName, null, size)
                : new Locator(LocatorType.NESTED_JAR_ENTRY, nestedJar, logicalName, size);
        put(parsed.kind, parsed.namespace, parsed.path, size, locator);
    }

    private void put(Kind kind, String namespace, String path, long size, Locator locator) {
        resources.get(kind).computeIfAbsent(namespace, k -> new TreeMap<>()).put(path, locator);
    }

    private record Parsed(Kind kind, String namespace, String path) {
    }

    private static Parsed parseLogical(String logicalName) {
        String name = normalizeEntryName(logicalName);
        for (Kind kind : Kind.values()) {
            String prefix = kind.directory() + "/";
            if (name.startsWith(prefix)) {
                return parseRelative(kind, name.substring(prefix.length()));
            }
        }
        return null;
    }

    private static Parsed parseRelative(Kind kind, String relative) {
        if (relative == null || relative.isEmpty()) {
            return null;
        }
        int slash = relative.indexOf('/');
        if (slash <= 0 || slash == relative.length() - 1) {
            return null;
        }
        String namespace = relative.substring(0, slash);
        String path = relative.substring(slash + 1);
        if (!isValidSegment(namespace) || !isValidPath(path)) {
            return null;
        }
        return new Parsed(kind, namespace, path);
    }

    private static boolean isValidSegment(String segment) {
        return segment != null && !segment.isEmpty()
                && !segment.equals(".") && !segment.equals("..")
                && segment.matches("[a-z0-9_.-]+");
    }

    private static boolean isValidPath(String path) {
        if (path == null || path.isEmpty()) {
            return false;
        }
        for (String segment : path.split("/", -1)) {
            if (!isValidSegment(segment)) {
                // Resource filenames are lowercase in vanilla identifiers; the
                // dot/hyphen/underscore set is already covered above.
                return false;
            }
        }
        return true;
    }

    private static String normalizeEntryName(String name) {
        return name.replace('\\', '/');
    }

    private static long safeSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return -1L;
        }
    }

    public String modId() {
        return modId;
    }

    public Path source() {
        return source;
    }

    public boolean hasResources() {
        for (Kind kind : Kind.values()) {
            if (!resources.get(kind).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    public int resourceCount() {
        int count = 0;
        for (Kind kind : Kind.values()) {
            count += count(kind);
        }
        return count;
    }

    public int count(Kind kind) {
        int count = 0;
        for (TreeMap<String, Locator> byPath : resources.get(kind).values()) {
            count += byPath.size();
        }
        return count;
    }

    /** Returns the sorted namespaces that contain at least one file of {@code kind}. */
    public Set<String> namespaces(Kind kind) {
        return Collections.unmodifiableSet(new TreeSet<>(resources.get(kind).keySet()));
    }

    public boolean contains(Kind kind, String namespace, String path) {
        Map<String, TreeMap<String, Locator>> byNamespace = resources.get(kind);
        TreeMap<String, Locator> byPath = byNamespace.get(namespace);
        return byPath != null && byPath.containsKey(path);
    }

    /** Returns all indexed resources for diagnostics and tests, sorted. */
    public List<ResourceRef> entries() {
        List<ResourceRef> out = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            for (Map.Entry<String, TreeMap<String, Locator>> ns : resources.get(kind).entrySet()) {
                for (Map.Entry<String, Locator> path : ns.getValue().entrySet()) {
                    out.add(new ResourceRef(kind, ns.getKey(), path.getKey(), sizeOf(kind, ns.getKey(), path.getKey())));
                }
            }
        }
        out.sort((a, b) -> {
            int c = a.kind.compareTo(b.kind);
            if (c != 0) return c;
            c = a.namespace.compareTo(b.namespace);
            if (c != 0) return c;
            return a.path.compareTo(b.path);
        });
        return Collections.unmodifiableList(out);
    }

    private long sizeOf(Kind kind, String namespace, String path) {
        Map<String, TreeMap<String, Locator>> byNamespace = resources.get(kind);
        TreeMap<String, Locator> byPath = byNamespace.get(namespace);
        Locator locator = byPath == null ? null : byPath.get(path);
        return locator == null ? -1L : locator.size;
    }

    /**
     * Lists resource paths for a namespace under a directory prefix, sorted.
     *
     * @param kind client assets or server data
     * @param namespace resource namespace
     * @param prefix directory prefix (may be empty)
     * @return sorted relative paths (relative to the namespace directory)
     */
    public List<String> list(Kind kind, String namespace, String prefix) {
        Map<String, TreeMap<String, Locator>> byNamespace = resources.get(kind);
        TreeMap<String, Locator> byPath = byNamespace.get(namespace);
        if (byPath == null) {
            return List.of();
        }
        String normalized = prefix == null ? "" : prefix;
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        List<String> result = new ArrayList<>();
        String prefixWithSlash = normalized.isEmpty() ? "" : normalized + "/";
        for (String path : byPath.keySet()) {
            if (normalized.isEmpty() || path.startsWith(prefixWithSlash) || path.equals(normalized)) {
                result.add(path);
            }
        }
        return result;
    }

    /**
     * Reads a resource as bytes.
     *
     * @return bytes, or {@code null} if absent
     * @throws IOException if the underlying archive/file cannot be read
     */
    public byte[] read(Kind kind, String namespace, String path) throws IOException {
        Map<String, TreeMap<String, Locator>> byNamespace = resources.get(kind);
        TreeMap<String, Locator> byPath = byNamespace.get(namespace);
        if (byPath == null) {
            return null;
        }
        Locator locator = byPath.get(path);
        if (locator == null) {
            return null;
        }
        return switch (locator.type) {
            case DIRECTORY -> Files.readAllBytes(resolveSafe(locator.entry));
            case ZIP_ENTRY -> readZipEntry(source, locator.entry);
            case NESTED_JAR_ENTRY -> readNestedEntry(source, locator.entry, locator.nestedEntry);
        };
    }

    /**
     * Opens a resource stream; the caller owns the returned stream.
     *
     * @return stream, or {@code null} if absent
     * @throws IOException if the underlying archive/file cannot be read
     */
    public InputStream open(Kind kind, String namespace, String path) throws IOException {
        byte[] bytes = read(kind, namespace, path);
        return bytes == null ? null : new ByteArrayInputStream(bytes);
    }

    private Path resolveSafe(String rootRelative) throws IOException {
        Path resolved = source.resolve(rootRelative).normalize();
        if (!resolved.startsWith(source)) {
            throw new IOException("resource path escapes mod root: " + rootRelative);
        }
        return resolved;
    }

    private static byte[] readZipEntry(Path archive, String entryName) throws IOException {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            ZipEntry entry = zip.getEntry(entryName);
            if (entry == null) {
                throw new IOException("missing zip entry " + entryName + " in " + archive);
            }
            try (InputStream in = zip.getInputStream(entry)) {
                return in.readAllBytes();
            }
        }
    }

    private static byte[] readNestedEntry(Path archive, String jarEntryName, String nestedName)
            throws IOException {
        try (ZipFile outer = new ZipFile(archive.toFile())) {
            ZipEntry jarEntry = outer.getEntry(jarEntryName);
            if (jarEntry == null) {
                throw new IOException("missing embedded jar " + jarEntryName + " in " + archive);
            }
            try (InputStream raw = outer.getInputStream(jarEntry);
                    ZipInputStream nested = new ZipInputStream(raw)) {
                ZipEntry entry;
                while ((entry = nested.getNextEntry()) != null) {
                    if (!entry.isDirectory() && normalizeEntryName(entry.getName()).equals(nestedName)) {
                        return nested.readAllBytes();
                    }
                }
            }
        }
        throw new IOException("missing nested resource " + nestedName + " in " + jarEntryName
                + " of " + archive);
    }
}
