package com.aprism.loader.remap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.loader.contentbind.OfficialMappings;

//GitHub@AprismLab | AprismLab@StarsailsClover
class SrgRemapperTest {

    @TempDir
    Path tempDir;

    private static final String CLIENT_TXT = """
            net.minecraft.world.item.Item -> cwa:
                int getMaxStackSize() -> d
            net.minecraft.world.level.block.Block -> djn:
            net.minecraft.world.level.block.state.BlockBehaviour -> djb:
                java.lang.String getDescriptionId() -> c
                int inheritedField -> f
            net.minecraft.world.level.ItemLike -> dnv:
                net.minecraft.world.item.Item asItem() -> x
            """;

    private static final String TSRG = """
            tsrg2 obf srg id
            cwa net/minecraft/src/C_1_ 1
            \ta ()I m_100_ 100
            \td ()I m_300_ 300
            djn net/minecraft/src/C_2_ 2
            djb net/minecraft/src/C_3_ 3
            \te ()Ljava/lang/String; m_7702_ 200
            \th f_123_ 300
            dnv net/minecraft/src/C_4_ 4
            \tx ()Lcwa; m_8888_ 888
            """;

    private SrgRemapper remapper(ClassSuperResolver resolver) throws Exception {
        Path client = tempDir.resolve("client.txt");
        Files.writeString(client, CLIENT_TXT);
        Path tsrg = tempDir.resolve("joined.tsrg");
        Files.writeString(tsrg, TSRG);
        return new SrgRemapper(OfficialMappings.load(client),
                SrgMappings.load(tsrg), resolver);
    }

    @Test
    void mapsNamedClassAndSrgMethodThroughOfficialMappings() throws Exception {
        SrgRemapper r = remapper(ClassSuperResolver.none());
        assertEquals("cwa", r.mapClassName("net/minecraft/world/item/Item"));
        assertEquals("(Lcwa;)V", r.mapDesc("(Lnet/minecraft/world/item/Item;)V"));
        assertEquals("a", r.mapMethodName("net/minecraft/world/item/Item",
                "m_100_", "()I"));
        // A non-SRG named method is left to OfficialNamedRemapper.
        assertEquals("getMaxStackSize", r.mapMethodName(
                "net/minecraft/world/item/Item", "getMaxStackSize", "()I"));
        // Wrong descriptor fails closed.
        assertEquals("m_100_", r.mapMethodName("net/minecraft/world/item/Item",
                "m_100_", "(I)I"));
    }

    @Test
    void resolvesInheritedSrgMethodAndFieldThroughSuperChain() throws Exception {
        SrgRemapper r = remapper(runtime -> {
            if ("djn".equals(runtime)) {
                return "djb";
            }
            return null;
        });

        assertEquals("e", r.mapMethodName("net/minecraft/world/level/block/Block",
                "m_7702_", "()Ljava/lang/String;"));
        assertEquals("h", r.mapFieldName("net/minecraft/world/level/block/Block",
                "f_123_", "I"));
    }

    @Test
    void leavesInheritedSrgMembersUnchangedWhenHierarchyUnknown() throws Exception {
        SrgRemapper r = remapper(ClassSuperResolver.none());
        assertEquals("m_7702_", r.mapMethodName(
                "net/minecraft/world/level/block/Block", "m_7702_",
                "()Ljava/lang/String;"));
        assertEquals("f_123_", r.mapFieldName(
                "net/minecraft/world/level/block/Block", "f_123_", "I"));
    }

    @Test
    void resolvesInheritedSrgMethodThroughInterfaceHierarchy() throws Exception {
        SrgRemapper r = remapper(new ClassSuperResolver() {
            @Override
            public String superName(String runtime) {
                return null;
            }

            @Override
            public java.util.List<String> interfaces(String runtime) {
                return "djn".equals(runtime)
                        ? java.util.List.of("dnv") : java.util.List.of();
            }
        });
        assertEquals("x", r.mapMethodName("net/minecraft/world/level/block/Block",
                "m_8888_", "()Lnet/minecraft/world/item/Item;"));
    }
}