package com.aprism.loader.remap;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.loader.contentbind.OfficialMappings;

//GitHub@AprismLab | AprismLab@StarsailsClover
class OfficialNamedRemapperTest {

    @TempDir
    Path tempDir;

    private static final String CLIENT_TXT = """
            net.minecraft.world.item.Item -> ghi:
                int onlyOnItem() -> o
            net.minecraft.world.item.Item$Properties -> ghi$a:
                net.minecraft.world.item.Item$Properties stacksTo(int) -> b
            net.minecraft.resources.ResourceKey -> aku:
            net.minecraft.resources.ResourceLocation -> akv:
            net.minecraft.core.registries.Registries -> mc:
                net.minecraft.resources.ResourceKey ITEM -> K
            net.minecraft.core.Registry -> ke:
                boolean containsKey(net.minecraft.resources.ResourceLocation) -> d
                boolean containsKey(net.minecraft.resources.ResourceKey) -> e
            net.minecraft.world.level.block.Block -> djn:
            net.minecraft.world.level.block.state.BlockBehaviour -> djb:
                java.lang.String getDescriptionId() -> c
                int inheritedField -> f
            net.minecraft.world.level.ItemLike -> dnv:
                net.minecraft.world.item.Item asItem() -> x
            net.minecraft.world.level.ItemProvider -> dnp:
                int getId() -> y
            """;

    private OfficialNamedRemapper remapper() throws Exception {
        Path f = tempDir.resolve("client.txt");
        Files.writeString(f, CLIENT_TXT);
        return new OfficialNamedRemapper(OfficialMappings.load(f));
    }

    @Test
    void mapsClassesAndDescriptors() throws Exception {
        OfficialNamedRemapper r = remapper();
        assertEquals("ghi", r.mapClassName("net/minecraft/world/item/Item"));
        assertEquals("ghi$a",
                r.mapClassName("net/minecraft/world/item/Item$Properties"));
        assertEquals("java/lang/String", r.mapClassName("java/lang/String"));
        assertEquals("(Lghi;Lghi$a;I)[Laku;",
                r.mapDesc("(Lnet/minecraft/world/item/Item;"
                        + "Lnet/minecraft/world/item/Item$Properties;I)"
                        + "[Lnet/minecraft/resources/ResourceKey;"));
    }

    @Test
    void mapsFieldsAndDeclaredOwnerMethodsByExactDescriptor() throws Exception {
        OfficialNamedRemapper r = remapper();
        assertEquals("K", r.mapFieldName(
                "net/minecraft/core/registries/Registries", "ITEM",
                "Lnet/minecraft/resources/ResourceKey;"));
        assertEquals("b", r.mapMethodName(
                "net/minecraft/world/item/Item$Properties", "stacksTo",
                "(I)Lnet/minecraft/world/item/Item$Properties;"));
        assertEquals("d", r.mapMethodName("net/minecraft/core/Registry",
                "containsKey",
                "(Lnet/minecraft/resources/ResourceLocation;)Z"));
        assertEquals("e", r.mapMethodName("net/minecraft/core/Registry",
                "containsKey", "(Lnet/minecraft/resources/ResourceKey;)Z"));
    }

    @Test
    void leavesConstructorsAndUnmappedMembersUnchanged() throws Exception {
        OfficialNamedRemapper r = remapper();
        assertEquals("<init>", r.mapMethodName(
                "net/minecraft/world/item/Item", "<init>",
                "(Lnet/minecraft/world/item/Item$Properties;)V"));
        assertEquals("toString", r.mapMethodName(
                "net/minecraft/world/item/Item", "toString", "()Ljava/lang/String;"));
        assertEquals("UNKNOWN", r.mapFieldName(
                "net/minecraft/world/item/Item", "UNKNOWN", "I"));
        assertEquals("net/minecraft/world/item/Unknown",
                r.mapClassName("net/minecraft/world/item/Unknown"));
    }

    @Test
    void resolvesInheritedMembersThroughRuntimeSuperclassChain() throws Exception {
        Path f = tempDir.resolve("client.txt");
        Files.writeString(f, CLIENT_TXT);
        OfficialMappings mappings = OfficialMappings.load(f);
        OfficialNamedRemapper r = new OfficialNamedRemapper(mappings, runtime -> {
            if ("djn".equals(runtime)) {
                return "djb";
            }
            return null;
        });

        assertEquals("c", r.mapMethodName("net/minecraft/world/level/block/Block",
                "getDescriptionId", "()Ljava/lang/String;"));
        assertEquals("f", r.mapFieldName("net/minecraft/world/level/block/Block",
                "inheritedField", "I"));
    }

    @Test
    void leavesInheritedMembersUnchangedWhenHierarchyIsUnknown() throws Exception {
        Path f = tempDir.resolve("client.txt");
        Files.writeString(f, CLIENT_TXT);
        OfficialNamedRemapper r = new OfficialNamedRemapper(
                OfficialMappings.load(f), ClassSuperResolver.none());

        assertEquals("getDescriptionId", r.mapMethodName(
                "net/minecraft/world/level/block/Block", "getDescriptionId",
                "()Ljava/lang/String;"));
        assertEquals("inheritedField", r.mapFieldName(
                "net/minecraft/world/level/block/Block", "inheritedField", "I"));
    }

    @Test
    void resolvesInterfaceAndSuperinterfaceMethods() throws Exception {
        Path f = tempDir.resolve("client.txt");
        Files.writeString(f, CLIENT_TXT);
        OfficialMappings mappings = OfficialMappings.load(f);
        OfficialNamedRemapper r = new OfficialNamedRemapper(mappings,
                new ClassSuperResolver() {
                    @Override
                    public String superName(String runtime) {
                        return "djn".equals(runtime) ? "djb" : null;
                    }

                    @Override
                    public java.util.List<String> interfaces(String runtime) {
                        if ("djn".equals(runtime)) {
                            return java.util.List.of("dnv");
                        }
                        if ("dnv".equals(runtime)) {
                            return java.util.List.of("dnp");
                        }
                        return java.util.List.of();
                    }
                });

        assertEquals("x", r.mapMethodName("net/minecraft/world/level/block/Block",
                "asItem", "()Lnet/minecraft/world/item/Item;"));
        assertEquals("y", r.mapMethodName("net/minecraft/world/level/block/Block",
                "getId", "()I"));
    }
}