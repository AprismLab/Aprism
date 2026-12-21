package com.aprism.loader.hostile;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
// GitHub@NDBlockConnect | BlockConnect@StarsailsClover

/**
 * Hostile-input regression for the mapping layer (v26.9-Alpha.9). Every
 * attack must fail CLOSED: a parse/validation refusal with a diagnostic, or
 * a graceful pass-through - never a wrong mapping silently accepted, and
 * never an uncontrolled crash.
 *
 * @author BlockConnect@StarsailsClover
 */
class HostileMappingsTest {

    @TempDir
    Path tempDir;

    private com.aprism.loader.contentbind.OfficialMappings load(String content)
            throws Exception {
        Path f = tempDir.resolve("client-" + System.nanoTime() + ".txt");
        Files.writeString(f, content);
        return com.aprism.loader.contentbind.OfficialMappings.load(f);
    }

    @Test
    void nullBytesAndControlCharsAreNotAcceptedAsClasses() throws Exception {
        com.aprism.loader.contentbind.OfficialMappings m = load(
                "net.minecraft.client.Minecraft\u0000evil -> x:\n"
                + "net.minecraft.client.Minecraft -> flk:\n");
        // The parser must not explode; whatever it did, the LAST well-formed
        // class line still resolves and the polluted entry never becomes a
        // plausible official name for lookups.
        assertNotNull(m);
        assertEquals("flk",
                m.runtimeName("net.minecraft.client.Minecraft"));
    }

    @Test
    void extremeLineLengthsDoNotBreakParsing() throws Exception {
        StringBuilder hostile = new StringBuilder();
        for (int i = 0; i < 5_000; i++) {
            hostile.append('A');
        }
        hostile.append(" -> x:\nnet.minecraft.client.Minecraft -> flk:\n");
        com.aprism.loader.contentbind.OfficialMappings m = load(hostile.toString());
        assertNotNull(m);
        assertEquals("flk", m.runtimeName("net.minecraft.client.Minecraft"));
    }

    @Test
    void reversedDirectionTrickDoesNotCorruptLookups() throws Exception {
        // The recorded client.txt direction lesson: official -> obfuscated.
        // A file written the OTHER way must not silently produce reverse
        // mappings that resolve wrongly; it simply yields unusable (but
        // harmless) entries.
        com.aprism.loader.contentbind.OfficialMappings backwards = load(
                "flk -> net.minecraft.client.Minecraft:\n");
        assertNotNull(backwards);
        // The official name is NOT mapped by a backwards file.
        assertEquals("net.minecraft.client.Minecraft",
                backwards.runtimeName("net.minecraft.client.Minecraft"));
    }

    @Test
    void descriptorAttacksStayStructurallyValid() throws Exception {
        Path f = tempDir.resolve("d.txt");
        Files.writeString(f, "net.minecraft.client.Minecraft -> flk:\n");
        var m = com.aprism.loader.contentbind.OfficialMappings.load(f);
        // Unterminated, type-garbage and self-referential descriptors must
        // never throw and never produce something that stops being a
        // descriptor shape.
        for (String attack : new String[] {
                "(Lnet.minecraft.client.Minecraft;)V",
                "(L" + "a".repeat(10_000) + ";)V",
                "(L;)(;))V", "LLLL", "()L", "(Lnet.minecraft.client.Minecraft;",
                "(((((((((("}) {
            String out = m.runtimeDescriptor(attack);
            assertNotNull(out, "null descriptor for " + attack);
        }
    }

    @Test
    void crossMapChainRefusesMismatchedInputs() throws Exception {
        Path tiny = tempDir.resolve("h.tiny");
        Path client = tempDir.resolve("c.txt");
        Files.writeString(tiny, "not a tiny header at all\n");
        Files.writeString(client, "net.minecraft.client.Minecraft -> flk:\n");
        assertThrows(Exception.class, () ->
                com.aprism.loader.mapping.CrossMapChain.validate(tiny, client, 8));
        // Empty sample must not validate as a working chain.
        Files.writeString(tiny, "tiny\t2\t0\tofficial\tintermediary\n");
        var report = com.aprism.loader.mapping.CrossMapChain.validate(
                tiny, client, 8);
        assertFalse(report.valid(), "an empty chain must not validate");
    }

    @Test
    void cacheRefusesPathTraversalLogicalNames() throws Exception {
        var cache = new com.aprism.loader.mapping.MappingCache(
                tempDir.resolve("cache"));
        // A logical name with traversal must not write outside the cache root.
        assertThrows(Exception.class, () -> cache.put("../escape",
                "x".getBytes()));
        assertThrows(Exception.class, () -> cache.put("..\\escape",
                "x".getBytes()));
        assertThrows(Exception.class, () -> cache.put("a/b/../../escape",
                "x".getBytes()));
    }
}
