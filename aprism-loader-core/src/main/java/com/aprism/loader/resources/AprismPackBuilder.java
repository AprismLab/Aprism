package com.aprism.loader.resources;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.logging.Logger;

/**
 * Reflection bridge that materialises a Minecraft 26.2 {@code Pack} and a
 * {@code PackResources} implementation backed by a {@link ModResourceIndex}
 * (v26.11-Alpha.1).
 *
 * <p>The loader core is deliberately compiled without a Minecraft dependency;
 * every Minecraft type is resolved reflectively at first pack discovery. If the
 * running game does not expose the expected 26.2 shape, pack creation fails
 * closed (returns {@code null}) and the rest of the loader continues.
 *
 * @author AprismLab@StarsailsClover
 */
final class AprismPackBuilder {

    private static final Logger LOG = Logger.getLogger(AprismPackBuilder.class.getName());
    private static final Map<String, AtomicInteger> SERVED_COUNTS = new ConcurrentHashMap<>();
    private static final Set<String> LISTED_MARKERS = ConcurrentHashMap.newKeySet();
    private static final int MAX_SERVED_LOGS_PER_KIND = 8;

    private AprismPackBuilder() {
    }

    /**
     * Creates a required fixed-position Minecraft Pack for the given staged mod.
     *
     * @return a {@code net.minecraft.server.packs.repository.Pack}, or null if
     *         the 26.2 pack API is unavailable
     */
    static Object createPack(AprismResourcePacks.StagedPack staged) throws Exception {
        Class<?> packClass = Class.forName("net.minecraft.server.packs.repository.Pack");
        Class<?> locationClass = Class.forName("net.minecraft.server.packs.PackLocationInfo");
        Class<?> metadataClass = Class.forName("net.minecraft.server.packs.repository.Pack$Metadata");
        Class<?> selectionClass = Class.forName("net.minecraft.server.packs.PackSelectionConfig");
        Class<?> positionClass = Class.forName("net.minecraft.server.packs.repository.Pack$Position");
        Class<?> compatibilityClass = Class.forName("net.minecraft.server.packs.repository.PackCompatibility");
        Class<?> featureFlagSetClass = Class.forName("net.minecraft.world.flag.FeatureFlagSet");
        Class<?> packSourceClass = Class.forName("net.minecraft.server.packs.repository.PackSource");
        Class<?> componentClass = Class.forName("net.minecraft.network.chat.Component");
        Class<?> resourcesSupplierClass = Class.forName("net.minecraft.server.packs.repository.Pack$ResourcesSupplier");

        String packId = staged.id();
        Object title = componentClass.getMethod("literal", String.class)
                .invoke(null, "Aprism · " + staged.displayName());
        Object description = componentClass.getMethod("literal", String.class)
                .invoke(null, "Aprism native mod resources: " + staged.modId());
        Object builtInSource = packSourceClass.getField("BUILT_IN").get(null);
        Object location = locationClass
                .getConstructor(String.class, componentClass, packSourceClass, Optional.class)
                .newInstance(packId, title, builtInSource, Optional.empty());

        Object compatible = compatibilityClass.getField("COMPATIBLE").get(null);
        Object emptyFlags = featureFlagSetClass.getMethod("of").invoke(null);
        Object metadata = metadataClass
                .getConstructor(componentClass, compatibilityClass, featureFlagSetClass, List.class)
                .newInstance(description, compatible, emptyFlags, List.of());

        Object top = positionClass.getField("TOP").get(null);
        Object selection = selectionClass
                .getConstructor(boolean.class, positionClass, boolean.class)
                .newInstance(true, top, true);

        Object supplier = Proxy.newProxyInstance(
                resourcesSupplierClass.getClassLoader(),
                new Class<?>[] {resourcesSupplierClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    switch (name) {
                        case "openPrimary":
                        case "openFull":
                            return createPackResources(staged, location);
                        case "toString":
                            return "AprismPackResourcesSupplier[" + packId + "]";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            return null;
                    }
                });

        Constructor<?> ctor = packClass.getConstructor(
                locationClass, resourcesSupplierClass, metadataClass, selectionClass);
        return ctor.newInstance(location, supplier, metadata, selection);
    }

    private static Object createPackResources(AprismResourcePacks.StagedPack staged, Object location)
            throws Exception {
        Class<?> packResourcesClass = Class.forName("net.minecraft.server.packs.PackResources");
        Class<?> packTypeClass = Class.forName("net.minecraft.server.packs.PackType");
        Class<?> identifierClass = Class.forName("net.minecraft.resources.Identifier");
        Class<?> ioS = Class.forName("net.minecraft.server.packs.resources.IoSupplier");
        return Proxy.newProxyInstance(
                packResourcesClass.getClassLoader(),
                new Class<?>[] {packResourcesClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    switch (name) {
                        case "getResource": {
                            ModResourceIndex.Kind kind = kindOf(packTypeClass, args[0]);
                            String[] parts = identifierParts(identifierClass, args[1]);
                            if (kind == null || parts == null) {
                                return null;
                            }
                            String ns = parts[0];
                            String path = parts[1];
                            if (!staged.index().contains(kind, ns, path)) {
                                return null;
                            }
                            logServed(staged, kind, ns, path);
                            return createIoSupplier(staged, ioS, kind, ns, path);
                        }
                        case "listResources": {
                            ModResourceIndex.Kind kind = kindOf(packTypeClass, args[0]);
                            if (kind == null || args[1] == null || args[3] == null) {
                                return null;
                            }
                            String ns = String.valueOf(args[1]);
                            String prefix = args[2] == null ? "" : String.valueOf(args[2]);
                            List<String> paths = staged.index().list(kind, ns, prefix);
                            if (paths.isEmpty()) {
                                return null;
                            }
                            String marker = staged.id() + "|" + kind + "|" + ns + "|" + prefix;
                            if (LISTED_MARKERS.add(marker)) {
                                LOG.info("Aprism pack " + staged.id() + " listing " + kind
                                        + " resources for " + ns + " prefix='" + prefix
                                        + "' count=" + paths.size());
                            }
                            Object output = args[3];
                            if (!(output instanceof BiConsumer<?, ?>)) {
                                return null;
                            }
                            @SuppressWarnings("unchecked")
                            BiConsumer<Object, Object> consumer = (BiConsumer<Object, Object>) output;
                            Method fromNs = identifierClass.getMethod(
                                    "fromNamespaceAndPath", String.class, String.class);
                            for (String path : paths) {
                                try {
                                    Object id = fromNs.invoke(null, ns, path);
                                    Object supplier = createIoSupplier(staged, ioS, kind, ns, path);
                                    consumer.accept(id, supplier);
                                } catch (IllegalArgumentException invalidId) {
                                    // Skip paths that are not valid Minecraft identifiers.
                                }
                            }
                            return null;
                        }
                        case "getNamespaces": {
                            ModResourceIndex.Kind kind = kindOf(packTypeClass, args[0]);
                            if (kind == null) {
                                return Set.of();
                            }
                            return staged.index().namespaces(kind);
                        }
                        case "getRootResource":
                        case "getMetadataSection":
                            return null;
                        case "location":
                            return location;
                        case "packId":
                            return staged.id();
                        case "knownPackInfo":
                            return Optional.empty();
                        case "close":
                            return null;
                        case "toString":
                            return "AprismPackResources[" + staged.id() + "]";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        default:
                            return null;
                    }
                });
    }

    private static Object createIoSupplier(AprismResourcePacks.StagedPack staged,
            Class<?> ioSClass, ModResourceIndex.Kind kind, String namespace, String path) {
        return Proxy.newProxyInstance(
                ioSClass.getClassLoader(),
                new Class<?>[] {ioSClass},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("get".equals(name)) {
                        logServed(staged, kind, namespace, path);
                        return staged.index().open(kind, namespace, path);
                    }
                    if ("toString".equals(name)) {
                        return "AprismIoSupplier[" + namespace + ":" + path + "]";
                    }
                    if ("hashCode".equals(name)) {
                        return System.identityHashCode(proxy);
                    }
                    if ("equals".equals(name)) {
                        return proxy == args[0];
                    }
                    return null;
                });
    }

    private static ModResourceIndex.Kind kindOf(Class<?> packTypeClass, Object packType) {
        if (packType == null) {
            return null;
        }
        try {
            Object name = packTypeClass.getMethod("name").invoke(packType);
            if ("CLIENT_RESOURCES".equals(name)) {
                return ModResourceIndex.Kind.CLIENT;
            }
            if ("SERVER_DATA".equals(name)) {
                return ModResourceIndex.Kind.DATA;
            }
        } catch (Throwable ignored) {
            // fall through
        }
        String text = String.valueOf(packType);
        if (text.contains("CLIENT_RESOURCES")) {
            return ModResourceIndex.Kind.CLIENT;
        }
        if (text.contains("SERVER_DATA")) {
            return ModResourceIndex.Kind.DATA;
        }
        return null;
    }

    private static String[] identifierParts(Class<?> identifierClass, Object identifier) {
        if (identifier == null) {
            return null;
        }
        try {
            Method getNamespace = identifierClass.getMethod("getNamespace");
            Method getPath = identifierClass.getMethod("getPath");
            return new String[] {
                    String.valueOf(getNamespace.invoke(identifier)),
                    String.valueOf(getPath.invoke(identifier))
            };
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void logServed(AprismResourcePacks.StagedPack staged,
            ModResourceIndex.Kind kind, String namespace, String path) {
        String key = staged.id() + "|" + kind;
        int n = SERVED_COUNTS.computeIfAbsent(key, k -> new AtomicInteger()).incrementAndGet();
        if (n <= MAX_SERVED_LOGS_PER_KIND) {
            LOG.info("Aprism pack " + staged.id() + " serving " + kind
                    + " resource " + namespace + ":" + path);
        }
    }
}
