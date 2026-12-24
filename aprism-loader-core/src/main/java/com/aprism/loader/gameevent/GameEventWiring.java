package com.aprism.loader.gameevent;

import java.util.List;

import com.aprism.loader.contentbind.OfficialMappings;
import com.aprism.loader.gameevent.GameEventHookInstaller.EventType;
import com.aprism.loader.gameevent.GameEventHookInstaller.HookTarget;

/**
 * Version-aware production hook targets for game events (v26.10-Alpha.6).
 *
 * <p>The hook targets use official Mojang class/method names and are
 * translated to the running runtime names when the pre-26.1 remapped profile
 * is active. Registration only stores strings in {@link
 * com.aprism.loader.lowlevel.MethodHookRegistry}; it never loads a Minecraft
 * class on the premain thread, so the transformer can inject on the first
 * class load.
 *
 * @author AprismLab@StarsailsClover
 */
public final class GameEventWiring {

    public static final String CLIENT = "client";
    public static final String SERVER = "server";

    private static final String CLIENT_CLASS = "net.minecraft.client.Minecraft";
    private static final String CLIENT_HUD_CLASS = "net.minecraft.client.gui.Hud";
    private static final String SERVER_CLASS = "net.minecraft.server.MinecraftServer";

    private static final String CLIENT_TICK_DESC = "()V";
    private static final String SET_LEVEL_DESC =
            "(Lnet/minecraft/client/multiplayer/ClientLevel;)V";
    private static final String HUD_DISCONNECT_DESC = "()V";
    private static final String SERVER_TICK_DESC =
            "(Ljava/util/function/BooleanSupplier;)V";
    private static final String SERVER_WORLD_DESC = "()V";

    private GameEventWiring() {
    }

    /**
     * Returns the production game-event targets for the selected distribution.
     *
     * <p>The client distribution hooks {@code Minecraft.tick()} (entry/exit)
     * and the client world load/unload transitions. The dedicated server hooks
     * {@code MinecraftServer.tickServer(BooleanSupplier)} (entry/exit),
     * {@code createLevels()} (world load, exit) and {@code stopServer()}
     * (world unload, entry). The integrated server is not hooked separately in
     * a client JVM, so one tick event stream belongs to exactly one
     * distribution.
     *
     * @param side         {@code client} or {@code server}
     * @param remapProfile whether the running profile uses intermediary remaps
     * @param mappings     official-to-runtime mappings, required for remapped
     * @return hook targets in install order; empty when remapped without mappings
     */
    public static List<HookTarget> targetsFor(String side, boolean remapProfile,
            OfficialMappings mappings) {
        if (side == null) {
            return List.of();
        }
        String normalized = side.trim().toLowerCase(java.util.Locale.ROOT);
        if (remapProfile && mappings == null) {
            return List.of();
        }
        if (CLIENT.equals(normalized)) {
            return List.of(
                    translate(CLIENT_CLASS, "tick", CLIENT_TICK_DESC,
                            EventType.TICK_START, remapProfile, mappings),
                    translate(CLIENT_CLASS, "tick", CLIENT_TICK_DESC,
                            EventType.TICK_END, remapProfile, mappings),
                    translate(CLIENT_CLASS, "setLevel", SET_LEVEL_DESC,
                            EventType.WORLD_LOAD, remapProfile, mappings),
                    translate(CLIENT_HUD_CLASS, "onDisconnected", HUD_DISCONNECT_DESC,
                            EventType.WORLD_UNLOAD, remapProfile, mappings));
        }
        if (SERVER.equals(normalized)) {
            return List.of(
                    translate(SERVER_CLASS, "tickServer", SERVER_TICK_DESC,
                            EventType.TICK_START, remapProfile, mappings),
                    translate(SERVER_CLASS, "tickServer", SERVER_TICK_DESC,
                            EventType.TICK_END, remapProfile, mappings),
                    translate(SERVER_CLASS, "createLevels", SERVER_WORLD_DESC,
                            EventType.WORLD_LOAD, remapProfile, mappings),
                    translate(SERVER_CLASS, "stopServer", SERVER_WORLD_DESC,
                            EventType.WORLD_UNLOAD, remapProfile, mappings));
        }
        return List.of();
    }

    private static HookTarget translate(String officialClass, String officialMethod,
            String officialDescriptor, EventType eventType, boolean remapProfile,
            OfficialMappings mappings) {
        String runtimeClass = officialClass;
        String runtimeMethod = officialMethod;
        String runtimeDescriptor = officialDescriptor;
        if (remapProfile) {
            runtimeClass = mappings.runtimeName(officialClass);
            runtimeMethod = mappings.runtimeMethodName(officialClass, officialMethod,
                    officialDescriptor);
            runtimeDescriptor = mappings.runtimeDescriptor(officialDescriptor);
        }
        return new HookTarget(runtimeClass.replace('.', '/'), runtimeMethod,
                runtimeDescriptor, eventType);
    }

    /**
     * Detects the distribution without loading a Minecraft class (which would
     * miss first-load hook injection on the premain thread).
     *
     * @return {@code client} when the client class resource is visible,
     *         otherwise {@code server} when the server class resource is
     *         visible; defaults to {@code client} for legacy embedders
     */
    public static String detectDistributionSide() {
        ClassLoader loader = GameEventWiring.class.getClassLoader();
        if (loader.getResource("net/minecraft/client/Minecraft.class") != null) {
            return CLIENT;
        }
        if (loader.getResource("net/minecraft/server/MinecraftServer.class") != null) {
            return SERVER;
        }
        return CLIENT;
    }
}