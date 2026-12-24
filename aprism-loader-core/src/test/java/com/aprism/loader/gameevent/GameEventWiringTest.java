package com.aprism.loader.gameevent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.loader.contentbind.OfficialMappings;
import com.aprism.loader.gameevent.GameEventHookInstaller.EventType;
import com.aprism.loader.gameevent.GameEventHookInstaller.HookTarget;

/**
 * Tests for version-aware production game-event wiring targets
 * (v26.10-Alpha.6).
 *
 * @author AprismLab@StarsailsClover
 */
class GameEventWiringTest {

    @Test
    void clientTargetsCoverTickStartEndAndWorldTransitions() {
        List<HookTarget> targets = GameEventWiring.targetsFor(
                GameEventWiring.CLIENT, false, null);

        assertThat(targets).hasSize(4);
        assertThat(targets.get(0).className())
                .isEqualTo("net/minecraft/client/Minecraft");
        assertThat(targets.get(1).className())
                .isEqualTo("net/minecraft/client/Minecraft");
        assertThat(targets.get(2).className())
                .isEqualTo("net/minecraft/client/Minecraft");
        assertThat(targets.get(3).className())
                .isEqualTo("net/minecraft/client/gui/Hud");
        assertThat(targets).extracting(HookTarget::methodName)
                .containsExactly("tick", "tick", "setLevel", "onDisconnected");
        assertThat(targets).extracting(HookTarget::descriptor)
                .containsExactly("()V", "()V",
                        "(Lnet/minecraft/client/multiplayer/ClientLevel;)V", "()V");
        assertThat(targets).extracting(HookTarget::eventType)
                .containsExactly(EventType.TICK_START, EventType.TICK_END,
                        EventType.WORLD_LOAD, EventType.WORLD_UNLOAD);
    }

    @Test
    void serverTargetsCoverTickAndWorldTransitions() {
        List<HookTarget> targets = GameEventWiring.targetsFor(
                GameEventWiring.SERVER, false, null);

        assertThat(targets).hasSize(4);
        assertThat(targets).extracting(HookTarget::className)
                .containsOnly("net/minecraft/server/MinecraftServer");
        assertThat(targets).extracting(HookTarget::methodName)
                .containsExactly("tickServer", "tickServer", "createLevels", "stopServer");
        assertThat(targets).extracting(HookTarget::descriptor)
                .containsExactly("(Ljava/util/function/BooleanSupplier;)V",
                        "(Ljava/util/function/BooleanSupplier;)V", "()V", "()V");
        assertThat(targets).extracting(HookTarget::eventType)
                .containsExactly(EventType.TICK_START, EventType.TICK_END,
                        EventType.WORLD_LOAD, EventType.WORLD_UNLOAD);
    }

    @Test
    void remappedProfileWithoutMappingsFailsClosed() {
        assertThat(GameEventWiring.targetsFor(
                GameEventWiring.CLIENT, true, null)).isEmpty();
        assertThat(GameEventWiring.targetsFor(
                GameEventWiring.SERVER, true, null)).isEmpty();
    }

    @Test
    void remappedProfileTranslatesClassMethodAndDescriptor(@TempDir Path tempDir)
            throws Exception {
        Path mappingsFile = tempDir.resolve("client.txt");
        Files.writeString(mappingsFile, """
                net.minecraft.client.Minecraft -> cwm:
                    void tick() -> a
                    void setLevel(net.minecraft.client.multiplayer.ClientLevel) -> b
                net.minecraft.client.gui.Hud -> gui:
                    void onDisconnected() -> c
                net.minecraft.client.multiplayer.ClientLevel -> gga:
                """);

        OfficialMappings mappings = OfficialMappings.load(mappingsFile);
        List<HookTarget> targets = GameEventWiring.targetsFor(
                GameEventWiring.CLIENT, true, mappings);

        assertThat(targets).hasSize(4);
        assertThat(targets.get(0).className()).isEqualTo("cwm");
        assertThat(targets.get(0).methodName()).isEqualTo("a");
        assertThat(targets.get(0).descriptor()).isEqualTo("()V");
        assertThat(targets.get(2).methodName()).isEqualTo("b");
        assertThat(targets.get(2).descriptor()).isEqualTo("(Lgga;)V");
        assertThat(targets.get(3).className()).isEqualTo("gui");
        assertThat(targets.get(3).methodName()).isEqualTo("c");
        assertThat(targets.get(3).descriptor()).isEqualTo("()V");
    }

    @Test
    void remappedServerProfileTranslatesWorldTargets(@TempDir Path tempDir)
            throws Exception {
        Path mappingsFile = tempDir.resolve("server-client.txt");
        Files.writeString(mappingsFile, """
                net.minecraft.server.MinecraftServer -> srv:
                    void tickServer(java.util.function.BooleanSupplier) -> t
                    void createLevels() -> c
                    void stopServer() -> s
                """);

        OfficialMappings mappings = OfficialMappings.load(mappingsFile);
        List<HookTarget> targets = GameEventWiring.targetsFor(
                GameEventWiring.SERVER, true, mappings);

        assertThat(targets).hasSize(4);
        assertThat(targets).extracting(HookTarget::className).containsOnly("srv");
        assertThat(targets).extracting(HookTarget::methodName)
                .containsExactly("t", "t", "c", "s");
        assertThat(targets.get(0).descriptor())
                .isEqualTo("(Ljava/util/function/BooleanSupplier;)V");
    }

    @Test
    void unknownSideProducesNoTargets() {
        assertThat(GameEventWiring.targetsFor("be", false, null)).isEmpty();
        assertThat(GameEventWiring.targetsFor(null, false, null)).isEmpty();
    }

    @Test
    void detectDistributionSideFallsBackWithoutMinecraftClasses() {
        assertThat(GameEventWiring.detectDistributionSide())
                .isIn(GameEventWiring.CLIENT, GameEventWiring.SERVER);
    }
}