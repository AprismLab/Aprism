package com.aprism.loader.gameevent;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.api.scheduler.TickSide;
import com.aprism.loader.AprismRuntime;

/**
 * End-to-end runtime wiring tests for v26.10-Alpha.6 production game events.
 *
 * @author AprismLab@StarsailsClover
 */
class GameEventProductionWiringTest {

    @TempDir
    Path gameRoot;

    @AfterEach
    void tearDown() {
        AprismRuntime.instance().shutdown();
    }

    @Test
    void clientBootstrapInstallsHooksAndActivatesClientTickSide() throws Exception {
        AprismRuntime runtime = AprismRuntime.instance();
        runtime.initialize(null, "v26.10-Alpha.6", "JE", "26.2");

        runtime.bootstrapProduction(gameRoot, "client");

        assertThat(runtime.getGameEventDispatcher().isAttached()).isTrue();
        assertThat(runtime.getTickSchedulerDriver().isAttached()).isTrue();
        assertThat(runtime.getTickSchedulerDriver().getActiveSide())
                .isEqualTo(TickSide.CLIENT);
        assertThat(runtime.getGameEventHookInstaller().getRegisteredTargets())
                .hasSize(4)
                .anySatisfy(target -> {
                    assertThat(target.className())
                            .isEqualTo("net/minecraft/client/Minecraft");
                    assertThat(target.methodName()).isEqualTo("tick");
                });
    }

    @Test
    void serverBootstrapInstallsServerTickHooksAndActivatesServerSide() throws Exception {
        AprismRuntime runtime = AprismRuntime.instance();
        runtime.initialize(null, "v26.10-Alpha.6", "JE", "26.2");

        runtime.bootstrapProduction(gameRoot, "server");

        assertThat(runtime.getGameEventDispatcher().isAttached()).isTrue();
        assertThat(runtime.getTickSchedulerDriver().isAttached()).isTrue();
        assertThat(runtime.getTickSchedulerDriver().getActiveSide())
                .isEqualTo(TickSide.SERVER);
        assertThat(runtime.getGameEventHookInstaller().getRegisteredTargets())
                .hasSize(2)
                .allSatisfy(target -> {
                    assertThat(target.className())
                            .isEqualTo("net/minecraft/server/MinecraftServer");
                    assertThat(target.methodName()).isEqualTo("tickServer");
                });
    }

    @Test
    void shutdownDetachesAndClearsEventWiring() throws Exception {
        AprismRuntime runtime = AprismRuntime.instance();
        runtime.initialize(null, "v26.10-Alpha.6", "JE", "26.2");
        runtime.bootstrapProduction(gameRoot, "client");

        runtime.shutdown();

        assertThat(runtime.getGameEventDispatcher()).isNull();
        assertThat(runtime.getTickSchedulerDriver()).isNull();
        assertThat(runtime.getGameEventHookInstaller()).isNull();
        assertThat(com.aprism.loader.lowlevel.MethodHookRegistry.hasAnyHookForClass(
                "net/minecraft/client/Minecraft")).isFalse();
        assertThat(com.aprism.loader.lowlevel.MethodHookRegistry.hasAnyHookForClass(
                "net/minecraft/client/gui/Hud")).isFalse();
    }
}