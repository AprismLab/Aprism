package com.aprism.loader.resourcereload;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.loader.contentbind.OfficialMappings;
import com.aprism.loader.gameevent.GameEventWiring;

/**
 * Tests for version-aware production resource-reload targets
 * (v26.10-Alpha.7).
 *
 * @author AprismLab@StarsailsClover
 */
class ResourceReloadWiringTest {

    @Test
    void clientTargetsCoverClientAndServerReloadPaths() {
        List<ResourceReloadTrigger.ReloadHookTarget> targets =
                ResourceReloadWiring.targetsFor(
                        GameEventWiring.CLIENT, false, null);

        assertThat(targets).hasSize(2);
        assertThat(targets).extracting(
                ResourceReloadTrigger.ReloadHookTarget::className)
                .containsExactly("net/minecraft/client/Minecraft",
                        "net/minecraft/server/MinecraftServer");
        assertThat(targets).extracting(
                ResourceReloadTrigger.ReloadHookTarget::methodName)
                .containsExactly("reloadResourcePacks", "reloadResources");
        assertThat(targets).extracting(
                ResourceReloadTrigger.ReloadHookTarget::descriptor)
                .containsExactly("()Ljava/util/concurrent/CompletableFuture;",
                        "(Ljava/util/Collection;)Ljava/util/concurrent/CompletableFuture;");
    }

    @Test
    void serverTargetsCoverReloadResourcesOnly() {
        List<ResourceReloadTrigger.ReloadHookTarget> targets =
                ResourceReloadWiring.targetsFor(
                        GameEventWiring.SERVER, false, null);

        assertThat(targets).hasSize(1);
        assertThat(targets.get(0).className())
                .isEqualTo("net/minecraft/server/MinecraftServer");
        assertThat(targets.get(0).methodName()).isEqualTo("reloadResources");
    }

    @Test
    void remappedWithoutMappingsFailsClosed() {
        assertThat(ResourceReloadWiring.targetsFor(
                GameEventWiring.CLIENT, true, null)).isEmpty();
        assertThat(ResourceReloadWiring.targetsFor(
                GameEventWiring.SERVER, true, null)).isEmpty();
    }

    @Test
    void remappedProfileTranslatesReloadTargets(@TempDir Path tempDir)
            throws Exception {
        Path mappingsFile = tempDir.resolve("client.txt");
        Files.writeString(mappingsFile, """
                net.minecraft.client.Minecraft -> cwm:
                    java.util.concurrent.CompletableFuture reloadResourcePacks() -> rp
                net.minecraft.server.MinecraftServer -> srv:
                    java.util.concurrent.CompletableFuture reloadResources(java.util.Collection) -> rr
                """);
        OfficialMappings mappings = OfficialMappings.load(mappingsFile);

        List<ResourceReloadTrigger.ReloadHookTarget> targets =
                ResourceReloadWiring.targetsFor(
                        GameEventWiring.CLIENT, true, mappings);

        assertThat(targets).hasSize(2);
        assertThat(targets.get(0).className()).isEqualTo("cwm");
        assertThat(targets.get(0).methodName()).isEqualTo("rp");
        assertThat(targets.get(1).className()).isEqualTo("srv");
        assertThat(targets.get(1).methodName()).isEqualTo("rr");
        assertThat(targets.get(1).descriptor())
                .isEqualTo("(Ljava/util/Collection;)Ljava/util/concurrent/CompletableFuture;");
    }

    @Test
    void unknownSideProducesNoTargets() {
        assertThat(ResourceReloadWiring.targetsFor("be", false, null)).isEmpty();
        assertThat(ResourceReloadWiring.targetsFor(null, false, null)).isEmpty();
    }
}