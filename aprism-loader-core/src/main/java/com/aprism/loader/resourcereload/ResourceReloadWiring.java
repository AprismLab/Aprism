package com.aprism.loader.resourcereload;

import java.util.ArrayList;
import java.util.List;

import com.aprism.loader.contentbind.OfficialMappings;
import com.aprism.loader.gameevent.GameEventWiring;

/**
 * Version-aware production hook targets for resource-reload events
 * (v26.10-Alpha.7).
 *
 * <p>Client distributions hook both {@code Minecraft.reloadResourcePacks()}
 * (F3+T/options/client resource reload) and
 * {@code MinecraftServer.reloadResources(Collection)} (the server-side
 * {@code /reload} command path, including the integrated server). Dedicated
 * servers hook {@code MinecraftServer.reloadResources(Collection)} only.
 * Remapped profiles translate class/method/descriptor names through
 * {@link OfficialMappings} and fail closed when mappings are absent.
 *
 * @author AprismLab@StarsailsClover
 */
public final class ResourceReloadWiring {

    private static final String CLIENT_CLASS = "net.minecraft.client.Minecraft";
    private static final String SERVER_CLASS = "net.minecraft.server.MinecraftServer";

    private static final String CLIENT_RELOAD_DESC =
            "()Ljava/util/concurrent/CompletableFuture;";
    private static final String SERVER_RELOAD_DESC =
            "(Ljava/util/Collection;)Ljava/util/concurrent/CompletableFuture;";

    private ResourceReloadWiring() {
    }

    /**
     * Returns production resource-reload targets for the selected side.
     *
     * @param side         {@code client} or {@code server}
     * @param remapProfile whether the profile uses intermediary remaps
     * @param mappings     official mappings, required for remapped profiles
     * @return targets in install order; empty when remapped without mappings
     */
    public static List<ResourceReloadTrigger.ReloadHookTarget> targetsFor(
            String side, boolean remapProfile, OfficialMappings mappings) {
        if (side == null) {
            return List.of();
        }
        String normalized = side.trim().toLowerCase(java.util.Locale.ROOT);
        if (remapProfile && mappings == null) {
            return List.of();
        }
        List<ResourceReloadTrigger.ReloadHookTarget> targets = new ArrayList<>();
        boolean client = GameEventWiring.CLIENT.equals(normalized);
        boolean server = GameEventWiring.SERVER.equals(normalized);
        if (!client && !server) {
            return List.of();
        }
        if (client) {
            targets.add(translate(CLIENT_CLASS, "reloadResourcePacks",
                    CLIENT_RELOAD_DESC, remapProfile, mappings));
        }
        targets.add(translate(SERVER_CLASS, "reloadResources",
                SERVER_RELOAD_DESC, remapProfile, mappings));
        return List.copyOf(targets);
    }

    private static ResourceReloadTrigger.ReloadHookTarget translate(
            String officialClass, String officialMethod, String officialDescriptor,
            boolean remapProfile, OfficialMappings mappings) {
        String runtimeClass = officialClass;
        String runtimeMethod = officialMethod;
        String runtimeDescriptor = officialDescriptor;
        if (remapProfile) {
            runtimeClass = mappings.runtimeName(officialClass);
            runtimeMethod = mappings.runtimeMethodName(officialClass, officialMethod,
                    officialDescriptor);
            runtimeDescriptor = mappings.runtimeDescriptor(officialDescriptor);
        }
        return new ResourceReloadTrigger.ReloadHookTarget(
                runtimeClass.replace('.', '/'), runtimeMethod, runtimeDescriptor);
    }
}