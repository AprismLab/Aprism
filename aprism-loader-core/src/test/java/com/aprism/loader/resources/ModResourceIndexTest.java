package com.aprism.loader.resources;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.loader.resources.ModResourceIndex.Kind;

class ModResourceIndexTest {

    private static final byte[] LANG = "{\"item.demo.ruby\":\"Ruby\"}".getBytes(StandardCharsets.UTF_8);

    @Test
    void scansDirectoryAndHonoursOverlayPrecedence(@TempDir Path dir) throws IOException {
        write(dir.resolve("assets/demo/lang/en_us.json"), "{\"from\":\"root\"}");
        write(dir.resolve("data/demo/recipe/ruby.json"), "{\"type\":\"minecraft:crafting_shapeless\"}");
        write(dir.resolve("resources/assets/demo/lang/en_us.json"), "{\"from\":\"overlay\"}");
        write(dir.resolve("resources/data/demo/tags/item/rubies.json"), "{\"values\":[]}");

        ModResourceIndex index = ModResourceIndex.scan("demo", dir);

        assertTrue(index.hasResources());
        assertEquals(1, index.count(Kind.CLIENT));
        assertEquals(2, index.count(Kind.DATA));
        assertEquals(3, index.resourceCount());
        assertEquals(java.util.Set.of("demo"), index.namespaces(Kind.CLIENT));
        assertEquals(java.util.List.of("lang/en_us.json"),
                index.list(Kind.CLIENT, "demo", "lang"));
        assertTrue(index.list(Kind.CLIENT, "demo", "models").isEmpty());
        assertNull(index.read(Kind.CLIENT, "demo", "models/item/x.json"));
        assertEquals("{\"from\":\"overlay\"}",
                new String(index.read(Kind.CLIENT, "demo", "lang/en_us.json"), StandardCharsets.UTF_8));
        assertEquals("{\"values\":[]}",
                new String(index.read(Kind.DATA, "demo", "tags/item/rubies.json"), StandardCharsets.UTF_8));
        assertArrayEquals("{\"from\":\"overlay\"}".getBytes(StandardCharsets.UTF_8),
                index.open(Kind.CLIENT, "demo", "lang/en_us.json").readAllBytes());
    }

    @Test
    void skipsInvalidNamespacesPathsAndTraversal(@TempDir Path dir) throws IOException {
        Path archive = dir.resolve("hostile.aje");
        writeZip(archive,
                "assets/demo/lang/en_us.json", "{}",
                "assets/BAD/lang/en_us.json", "{}",
                "assets/demo/lang/../evil.json", "{}",
                "resources/assets/demo/../../escape.txt", "{}");

        ModResourceIndex index = ModResourceIndex.scan("demo", archive);

        assertEquals(1, index.resourceCount());
        assertTrue(index.contains(Kind.CLIENT, "demo", "lang/en_us.json"));
        assertFalse(index.contains(Kind.CLIENT, "BAD", "lang/en_us.json"));
        assertFalse(index.contains(Kind.CLIENT, "demo", "lang/../evil.json"));
        assertEquals(java.util.List.of("lang/en_us.json"), index.list(Kind.CLIENT, "demo", ""));
    }

    @Test
    void scansZipWithEmbeddedJarAndResourcesOverlay(@TempDir Path dir) throws IOException {
        byte[] embeddedJar = zipBytes(
                "assets/demo/lang/en_us.json", "{\"from\":\"jar\"}",
                "data/demo/recipe/ruby.json", "{\"type\":\"minecraft:crafting_shapeless\"}",
                "../evil.txt", "nope",
                "assets/demo/bad/UPPER.json", "{}");
        Path aje = dir.resolve("demo-1.0.0.aje");
        writeZip(aje,
                "demo.jar", embeddedJar,
                "resources/assets/demo/lang/en_us.json", "{\"from\":\"resources\"}",
                "resources/data/demo/tags/item/rubies.json", "{\"values\":[\"demo:ruby\"]}",
                "aprism.manifest.json", "{\"id\":\"demo\"}");

        ModResourceIndex index = ModResourceIndex.scan("demo", aje);

        assertTrue(index.hasResources());
        assertEquals(1, index.count(Kind.CLIENT));
        assertEquals(2, index.count(Kind.DATA));
        assertEquals("{\"from\":\"resources\"}",
                new String(index.read(Kind.CLIENT, "demo", "lang/en_us.json"), StandardCharsets.UTF_8));
        assertEquals("{\"type\":\"minecraft:crafting_shapeless\"}",
                new String(index.read(Kind.DATA, "demo", "recipe/ruby.json"), StandardCharsets.UTF_8));
        assertFalse(index.contains(Kind.CLIENT, "demo", "bad/UPPER.json"));
    }

    @Test
    void emptySourceHasNoResources(@TempDir Path dir) throws IOException {
        Path empty = dir.resolve("empty.aje");
        writeZip(empty, "aprism.manifest.json", "{\"id\":\"demo\"}");
        ModResourceIndex index = ModResourceIndex.scan("demo", empty);
        assertFalse(index.hasResources());
        assertEquals(0, index.resourceCount());
        assertTrue(index.namespaces(Kind.CLIENT).isEmpty());
        assertTrue(index.list(Kind.CLIENT, "demo", "").isEmpty());
        assertEquals(null, index.read(Kind.DATA, "demo", "recipe/x.json"));
    }

    private static void write(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }

    private static byte[] zipBytes(Object... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry((String) entries[i]));
                if (entries[i + 1] instanceof byte[] bytes) {
                    zip.write(bytes);
                } else {
                    zip.write(String.valueOf(entries[i + 1]).getBytes(StandardCharsets.UTF_8));
                }
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }

    private static void writeZip(Path archive, Object... entries) throws IOException {
        try (OutputStream out = Files.newOutputStream(archive);
                ZipOutputStream zip = new ZipOutputStream(out)) {
            for (int i = 0; i < entries.length; i += 2) {
                zip.putNextEntry(new ZipEntry((String) entries[i]));
                if (entries[i + 1] instanceof byte[] bytes) {
                    zip.write(bytes);
                } else {
                    zip.write(String.valueOf(entries[i + 1]).getBytes(StandardCharsets.UTF_8));
                }
                zip.closeEntry();
            }
        }
    }
}
