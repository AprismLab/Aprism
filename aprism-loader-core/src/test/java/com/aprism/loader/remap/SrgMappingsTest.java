package com.aprism.loader.remap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

//GitHub@AprismLab | AprismLab@StarsailsClover
class SrgMappingsTest {

    @TempDir
    Path tempDir;

    private static final String TSRG = """
            tsrg2 obf srg id
            cwa net/minecraft/src/C_1_ 1
            \ta ()I m_100_ 100
            \tb (I)I m_101_ 101
            \tc ()I m_200_ 200
            \t\tstatic
            \t\t0 o p_1_ 1
            \th f_123_ 300
            djn net/minecraft/src/C_2_ 2
            \te ()Ljava/lang/String; m_7702_ 400
            """;

    @Test
    void parsesClassesMethodsAndFieldsWithExactDescriptors() throws Exception {
        Path f = tempDir.resolve("joined.tsrg");
        Files.writeString(f, TSRG);
        SrgMappings m = SrgMappings.load(f);

        assertEquals(2, m.classCount());
        assertEquals(4, m.methodCount());
        assertEquals(1, m.fieldCount());
        assertEquals("a", m.runtimeMethodName("cwa", "()I", "m_100_"));
        assertEquals("b", m.runtimeMethodName("cwa", "(I)I", "m_101_"));
        assertEquals("h", m.runtimeFieldName("cwa", "f_123_"));
        assertEquals("e", m.runtimeMethodName("djn",
                "()Ljava/lang/String;", "m_7702_"));
    }

    @Test
    void failsClosedOnWrongDescriptorOrNonSrgName() throws Exception {
        Path f = tempDir.resolve("joined.tsrg");
        Files.writeString(f, TSRG);
        SrgMappings m = SrgMappings.load(f);

        assertEquals("m_100_", m.runtimeMethodName("cwa", "(I)I", "m_100_"));
        assertEquals("getMaxStackSize",
                m.runtimeMethodName("cwa", "()I", "getMaxStackSize"));
        assertEquals("f_999_", m.runtimeFieldName("cwa", "f_999_"));
        assertEquals("FIELD", m.runtimeFieldName("cwa", "FIELD"));
    }

    @Test
    void rejectsUnsupportedHeader() throws Exception {
        Path f = tempDir.resolve("bad.tsrg");
        Files.writeString(f, "not-a-tsrg-header\n");
        assertThrows(IOException.class, () -> SrgMappings.load(f));
        assertThrows(IOException.class,
                () -> SrgMappings.load(tempDir.resolve("missing.tsrg")));
    }
}