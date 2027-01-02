package com.aprism.loader.resources;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Logger;

import com.aprism.api.ModContainer;

/**
 * Holds the resource/data packs staged from loaded Aprism mods and exposes them
 * as a Minecraft {@code RepositorySource} (v26.11-Alpha.1).
 *
 * <p>The runtime calls {@link #install(Collection)} after mod discovery. The
 * {@code PackRepository} Mixin then calls {@link #withRepositorySource(Set)}
 * for every repository constructed by the client, integrated server, or
 * dedicated server. If no mod ships resources, {@code withRepositorySource}
 * returns the original set untouched and never loads a Minecraft class.
 *
 * @author AprismLab@StarsailsClover
 */
public final class AprismResourcePacks {

    private static final Logger LOG = Logger.getLogger(AprismResourcePacks.class.getName());
    private static final Set<String> OFFERED_LOGGED = ConcurrentHashMap.newKeySet();
    private static final Set<String> FAILED_LOGGED = ConcurrentHashMap.newKeySet();

    /** One staged mod pack; the id is the Minecraft pack id ({@code aprism/<modid>}). */
    public record StagedPack(String id, String modId, String displayName, Path source,
            ModResourceIndex index) {
    }

    /** Stable summary for diagnostics/tests. */
    public record PackSummary(String id, String modId, int total, int client, int data,
            Set<String> clientNamespaces, Set<String> dataNamespaces) {
    }

    private static volatile List<StagedPack> stagedPacks = List.of();
    private static volatile Object cachedRepositorySource;

    private AprismResourcePacks() {
    }

    /**
     * Scans every loaded mod and replaces the staged pack snapshot.
     *
     * @return number of mods that contributed at least one asset/data resource
     */
    public static synchronized int install(Collection<? extends ModContainer> mods) {
        List<StagedPack> next = new ArrayList<>();
        if (mods != null) {
            for (ModContainer mod : mods) {
                if (mod == null || mod.getId() == null || mod.getSourcePath() == null) {
                    continue;
                }
                try {
                    ModResourceIndex index = ModResourceIndex.scan(mod.getId(), mod.getSourcePath());
                    if (!index.hasResources()) {
                        continue;
                    }
                    String display = mod.getDisplayName();
                    if (display == null || display.isBlank()) {
                        display = mod.getId();
                    }
                    next.add(new StagedPack("aprism/" + mod.getId(), mod.getId(),
                            display, mod.getSourcePath(), index));
                } catch (IOException | RuntimeException e) {
                    LOG.warning("Aprism resource pack scan failed for mod "
                            + mod.getId() + ": " + e);
                }
            }
        }
        stagedPacks = List.copyOf(next);
        cachedRepositorySource = null;
        OFFERED_LOGGED.clear();
        FAILED_LOGGED.clear();
        if (!stagedPacks.isEmpty()) {
            LOG.info("Aprism resource packs staged: " + summarizeForLog(stagedPacks));
        }
        return stagedPacks.size();
    }

    /** Clears the staged snapshot (tests only). */
    static synchronized void resetForTests() {
        stagedPacks = List.of();
        cachedRepositorySource = null;
        OFFERED_LOGGED.clear();
        FAILED_LOGGED.clear();
    }

    /** Returns the current staged packs (read-only snapshot, v26.11-Alpha.2). */
    public static List<StagedPack> stagedPacksSnapshot() {
        return stagedPacks;
    }

    /** Returns the current staged pack summaries. */
    public static List<PackSummary> stagedSummaries() {
        List<PackSummary> out = new ArrayList<>();
        for (StagedPack pack : stagedPacks) {
            ModResourceIndex index = pack.index();
            out.add(new PackSummary(pack.id(), pack.modId(), index.resourceCount(),
                    index.count(ModResourceIndex.Kind.CLIENT),
                    index.count(ModResourceIndex.Kind.DATA),
                    index.namespaces(ModResourceIndex.Kind.CLIENT),
                    index.namespaces(ModResourceIndex.Kind.DATA)));
        }
        return List.copyOf(out);
    }

    /**
     * Returns a new source set containing the Aprism repository source. The
     * original set is returned unchanged when no packs are staged or when the
     * Minecraft 26.2 pack API cannot be resolved.
     */
    public static Set<Object> withRepositorySource(Set<Object> existing) {
        Object source = repositorySource();
        if (source == null) {
            return existing;
        }
        LinkedHashSet<Object> updated = new LinkedHashSet<>();
        if (existing != null) {
            updated.addAll(existing);
        }
        updated.add(source);
        LOG.info("Aprism resource pack source attached to PackRepository (packs="
                + stagedPacks.size() + ")");
        return updated;
    }

    private static Object repositorySource() {
        List<StagedPack> snapshot = stagedPacks;
        if (snapshot.isEmpty()) {
            return null;
        }
        Object cached = cachedRepositorySource;
        if (cached != null) {
            return cached;
        }
        try {
            Class<?> repoSourceClass =
                    Class.forName("net.minecraft.server.packs.repository.RepositorySource");
            Object proxy = Proxy.newProxyInstance(
                    repoSourceClass.getClassLoader(),
                    new Class<?>[] {repoSourceClass},
                    (p, method, args) -> {
                        String name = method.getName();
                        if ("loadPacks".equals(name)) {
                            if (args != null && args.length > 0
                                    && args[0] instanceof Consumer<?>) {
                                @SuppressWarnings("unchecked")
                                Consumer<Object> consumer = (Consumer<Object>) args[0];
                                offerPacks(snapshot, consumer);
                            }
                            return null;
                        }
                        if ("toString".equals(name)) {
                            return "AprismResourcePacks[source,packs=" + snapshot.size() + "]";
                        }
                        if ("hashCode".equals(name)) {
                            return System.identityHashCode(p);
                        }
                        if ("equals".equals(name)) {
                            return p == args[0];
                        }
                        return null;
                    });
            cachedRepositorySource = proxy;
            return proxy;
        } catch (Throwable t) {
            LOG.warning("Aprism resource pack source unavailable (PackRepository API not found): "
                    + t);
            return null;
        }
    }

    private static void offerPacks(List<StagedPack> snapshot, Consumer<Object> consumer) {
        for (StagedPack pack : snapshot) {
            try {
                Object mcPack = AprismPackBuilder.createPack(pack);
                if (mcPack == null) {
                    continue;
                }
                consumer.accept(mcPack);
                if (OFFERED_LOGGED.add(pack.id())) {
                    LOG.info("Aprism pack source offering " + pack.id()
                            + " (client=" + pack.index().count(ModResourceIndex.Kind.CLIENT)
                            + ", data=" + pack.index().count(ModResourceIndex.Kind.DATA) + ")");
                }
            } catch (Throwable t) {
                if (FAILED_LOGGED.add(pack.id())) {
                    LOG.warning("Failed to offer Aprism pack " + pack.id() + ": " + t);
                }
            }
        }
    }

    private static String summarizeForLog(List<StagedPack> packs) {
        StringBuilder sb = new StringBuilder();
        for (StagedPack pack : packs) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(pack.id()).append(" (client=")
                    .append(pack.index().count(ModResourceIndex.Kind.CLIENT))
                    .append(", data=").append(pack.index().count(ModResourceIndex.Kind.DATA))
                    .append(")");
        }
        return sb.toString();
    }
}
