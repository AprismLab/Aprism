package com.aprism.loader.gameevent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Resolves the stable world identifier used by {@link com.aprism.api.gameevent.WorldLoadEvent}
 * and {@link com.aprism.api.gameevent.WorldUnloadEvent} (v26.10-Alpha.7).
 *
 * <p>On the unobfuscated 26.x profile the client id comes from
 * {@code Minecraft.level.dimension().identifier()} and the dedicated-server
 * id comes from {@code MinecraftServer.overworld().dimension().identifier()}
 * (for example {@code minecraft:overworld}). The resolver is strictly
 * best-effort and fail-safe: missing classes, fields, or methods return an
 * empty string rather than throwing into the game loop. Remapped profiles
 * without runtime-visible official member names keep the empty-string
 * fallback.
 *
 * @author AprismLab@StarsailsClover
 */
public final class WorldIdentityResolver {

    private static volatile String lastWorldId = "";

    private WorldIdentityResolver() {
    }

    /**
     * Resolves the id for a world-load event and remembers it so the matching
     * unload can still report an id if the level reference is already gone.
     *
     * @param receiver the hooked method receiver (Minecraft, MinecraftServer, ...)
     * @return the world identifier, or an empty string when unavailable
     */
    public static String onWorldLoad(Object receiver) {
        String resolved = resolve(receiver);
        if (resolved != null && !resolved.isBlank()) {
            lastWorldId = resolved;
            return resolved;
        }
        return lastWorldId != null ? lastWorldId : "";
    }

    /**
     * Resolves the id for a world-unload event and clears the remembered id.
     *
     * @param receiver the hooked method receiver (Hud, MinecraftServer, ...)
     * @return the world identifier, or an empty string when unavailable
     */
    public static String onWorldUnload(Object receiver) {
        String resolved = resolve(receiver);
        String remembered = lastWorldId;
        lastWorldId = "";
        if (resolved != null && !resolved.isBlank()) {
            return resolved;
        }
        return remembered != null ? remembered : "";
    }

    /**
     * Resolves the current world identifier from a live object when possible.
     *
     * @param receiver optional hook receiver
     * @return the world identifier, or an empty string when unavailable
     */
    public static String resolve(Object receiver) {
        try {
            if (receiver != null) {
                if (isMinecraftServer(receiver)) {
                    return serverWorldId(receiver);
                }
                if (receiver.getClass().getName().equals("net.minecraft.client.Minecraft")) {
                    return clientWorldId(receiver);
                }
            }
            return currentClientWorldId();
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Resolves the dimension identifier from a client Minecraft instance.
     *
     * @param minecraft the live client instance
     * @return the dimension identifier, or an empty string when unavailable
     */
    public static String clientWorldId(Object minecraft) {
        if (minecraft == null) {
            return "";
        }
        try {
            Object level = readLevel(minecraft);
            if (level == null) {
                return "";
            }
            return dimensionId(level);
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Resolves the dimension identifier from the client singleton.
     *
     * @return the dimension identifier, or an empty string when unavailable
     */
    public static String currentClientWorldId() {
        try {
            Class<?> mcClass = Class.forName("net.minecraft.client.Minecraft");
            Object instance = mcClass.getMethod("getInstance").invoke(null);
            return clientWorldId(instance);
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Resolves the dimension identifier from a dedicated MinecraftServer.
     *
     * @param server the live server instance
     * @return the dimension identifier, or an empty string when unavailable
     */
    public static String serverWorldId(Object server) {
        if (server == null) {
            return "";
        }
        try {
            Object overworld = invokeNoArg(server, "overworld");
            if (overworld != null) {
                String id = dimensionId(overworld);
                if (!id.isBlank()) {
                    return id;
                }
            }
        } catch (Throwable ignored) {
            // fall through to level-name fallback
        }
        try {
            Object worldData = invokeNoArg(server, "getWorldData");
            Object name = worldData == null ? null : invokeNoArg(worldData, "getLevelName");
            return name != null ? String.valueOf(name) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    /**
     * Clears remembered state on runtime shutdown.
     */
    public static void reset() {
        lastWorldId = "";
    }

    private static boolean isMinecraftServer(Object receiver) {
        for (Class<?> c = receiver.getClass(); c != null; c = c.getSuperclass()) {
            String name = c.getName();
            if (name.equals("net.minecraft.server.MinecraftServer")
                    || name.endsWith("MinecraftServer")) {
                return true;
            }
        }
        return false;
    }

    private static Object readLevel(Object minecraft) throws Exception {
        try {
            Field field = minecraft.getClass().getField("level");
            return field.get(minecraft);
        } catch (NoSuchFieldException ignored) {
            return invokeNoArg(minecraft, "getLevel");
        }
    }

    private static String dimensionId(Object level) {
        try {
            Object dimension = invokeNoArg(level, "dimension");
            if (dimension == null) {
                return "";
            }
            Object identifier;
            try {
                identifier = invokeNoArg(dimension, "identifier");
            } catch (NoSuchMethodException older) {
                identifier = invokeNoArg(dimension, "location");
            }
            return identifier != null ? String.valueOf(identifier) : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static Object invokeNoArg(Object target, String name) throws Exception {
        Method method = target.getClass().getMethod(name);
        method.setAccessible(true);
        return method.invoke(target);
    }
}