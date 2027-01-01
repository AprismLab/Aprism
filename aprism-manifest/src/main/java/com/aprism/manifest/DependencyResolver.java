package com.aprism.manifest;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.aprism.api.ModContainer;

/**
 * Resolves mod dependencies via topological sort. Detects missing dependencies,
 * version conflicts, and dependency cycles, ordering mods so that a mod's
 * dependencies are always loaded before it.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class DependencyResolver {

    /**
     * A directed dependency edge between two mods.
     *
     * @param from          the mod that depends on {@code to}
     * @param to            the mod that is depended upon
     * @param versionRange  the required version range of {@code to}
     */
    public record DependencyEdge(String from, String to, String versionRange) {
    }

    /**
     * Result of a lenient dependency resolution: the loadable subset in
     * dependency order plus one failure message per isolated mod id.
     *
     * @param ordered  containers that can be loaded
     * @param failures mod id -> human-readable dependency failure
     */
    public record ResolutionResult(List<ModContainer> ordered, Map<String, String> failures) {
        public ResolutionResult {
            ordered = List.copyOf(ordered);
            failures = Map.copyOf(failures);
        }
    }

    /**
     * Resolves the load order for the given manifests.
     *
     * @param manifests the manifests to resolve
     * @return the manifests' mod containers in dependency order
     * @throws DependencyResolutionException if a dependency is missing, conflicts, or forms a cycle
     */
    public List<ModContainer> resolve(Collection<AprismManifest> manifests) throws DependencyResolutionException {
        return resolve(manifests, Map.of());
    }

    /**
     * Resolves the load order for the given manifests against a provided
     * runtime environment.
     *
     * <p>Fabric mods routinely declare dependencies on the <em>environment</em>
     * rather than on other mods, e.g. {@code fabricloader >= 0.14.21} or
     * {@code minecraft >=1.21.4 <1.22}. Those ids do not correspond to any mod
     * jar on disk; they are satisfied by the loader, the game, and the JVM.
     * The {@code environment} map supplies the versions for such environment
     * ids (for example {@code fabricloader=0.16.0}, {@code minecraft=1.21.4},
     * {@code java=21}). When a {@code depends} key is found in the environment
     * map it is validated against the environment version and never treated as
     * a missing mod.
     *
     * @param manifests   the manifests to resolve
     * @param environment environment-provided ids mapped to their versions
     * @return the manifests' mod containers in dependency order
     * @throws DependencyResolutionException if a dependency is missing, conflicts, or forms a cycle
     */
    public List<ModContainer> resolve(Collection<AprismManifest> manifests,
            Map<String, String> environment) throws DependencyResolutionException {
        Map<String, AprismManifest> byId = new LinkedHashMap<>();
        for (AprismManifest m : manifests) {
            if (byId.put(m.id(), m) != null) {
                throw new DependencyResolutionException("Duplicate mod id: " + m.id());
            }
        }

        List<DependencyEdge> edges = new ArrayList<>();
        for (AprismManifest m : manifests) {
            if (m.depends() == null) {
                continue;
            }
            for (Map.Entry<String, String> dep : m.depends().entrySet()) {
                String depId = dep.getKey();
                String depRange = dep.getValue();

                // Environment-provided dependency (loader, game, java, ...):
                // validate against the environment version, not another mod.
                if (environment.containsKey(depId)) {
                    String envVersion = environment.get(depId);
                    if (!rangeSatisfies(envVersion, depRange)) {
                        throw new DependencyResolutionException(
                                "Mod " + m.id() + " requires environment " + depId + " "
                                        + depRange + " but found " + envVersion);
                    }
                    continue;
                }

                AprismManifest target = byId.get(depId);
                if (target == null) {
                    throw new DependencyResolutionException(
                            "Mod " + m.id() + " requires missing dependency " + depId);
                }
                if (!rangeSatisfies(target.version(), depRange)) {
                    throw new DependencyResolutionException(
                            "Mod " + m.id() + " requires " + depId + " " + depRange
                                    + " but found " + target.version());
                }
                edges.add(new DependencyEdge(m.id(), depId, depRange));
            }
        }

        List<String> ordered = topologicalSort(byId.keySet(), edges);
        List<ModContainer> result = new ArrayList<>(ordered.size());
        for (String id : ordered) {
            result.add(new SimpleModContainer(byId.get(id)));
        }
        return result;
    }

    /**
     * Resolves as much of the mod set as possible without aborting the load.
     * A mod with a missing dependency, an unsatisfied version range, or an
     * unsatisfied environment dependency is isolated into {@code failures};
     * dependents of a failed mod are then isolated in the same way. Remaining
     * mods caught in a dependency cycle are isolated together. The loadable
     * remainder is returned in dependency order.
     *
     * @param manifests   the manifests to resolve
     * @param environment environment-provided ids mapped to their versions
     * @return loadable ordered containers plus per-mod failure messages
     */
    public ResolutionResult resolveLenient(Collection<AprismManifest> manifests,
            Map<String, String> environment) {
        Map<String, AprismManifest> active = new LinkedHashMap<>();
        Map<String, String> failures = new LinkedHashMap<>();
        for (AprismManifest m : manifests) {
            if (active.putIfAbsent(m.id(), m) != null) {
                failures.putIfAbsent(m.id(), "Duplicate mod id: " + m.id());
            }
        }
        for (String duplicateId : failures.keySet()) {
            active.remove(duplicateId);
        }
        Map<String, String> env = environment == null ? Map.of() : environment;

        boolean changed = true;
        while (changed) {
            changed = false;
            List<String> newlyFailed = new ArrayList<>();
            for (AprismManifest m : active.values()) {
                String failure = dependencyFailure(m, active, env);
                if (failure != null) {
                    failures.put(m.id(), failure);
                    newlyFailed.add(m.id());
                }
            }
            for (String id : newlyFailed) {
                active.remove(id);
                changed = true;
            }
        }

        List<DependencyEdge> edges = new ArrayList<>();
        for (AprismManifest m : active.values()) {
            if (m.depends() == null) {
                continue;
            }
            for (Map.Entry<String, String> dep : m.depends().entrySet()) {
                if (!env.containsKey(dep.getKey())) {
                    edges.add(new DependencyEdge(m.id(), dep.getKey(), dep.getValue()));
                }
            }
        }

        List<String> ordered = new ArrayList<>(active.size());
        Map<String, Integer> inDegree = new LinkedHashMap<>();
        Map<String, List<String>> adj = new LinkedHashMap<>();
        for (String id : active.keySet()) {
            inDegree.put(id, 0);
            adj.put(id, new ArrayList<>());
        }
        for (DependencyEdge e : edges) {
            if (!adj.containsKey(e.to())) {
                continue;
            }
            adj.get(e.to()).add(e.from());
            inDegree.merge(e.from(), 1, Integer::sum);
        }
        Deque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> en : inDegree.entrySet()) {
            if (en.getValue() == 0) {
                queue.add(en.getKey());
            }
        }
        while (!queue.isEmpty()) {
            String id = queue.poll();
            ordered.add(id);
            for (String next : adj.get(id)) {
                int remaining = inDegree.merge(next, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(next);
                }
            }
        }
        if (ordered.size() != active.size()) {
            List<String> cyclic = new ArrayList<>();
            for (String id : active.keySet()) {
                if (!ordered.contains(id)) {
                    cyclic.add(id);
                }
            }
            java.util.Collections.sort(cyclic);
            String message = "Dependency cycle detected among mods: " + String.join(", ", cyclic);
            for (String id : cyclic) {
                failures.put(id, message);
            }
        }

        List<ModContainer> result = new ArrayList<>(ordered.size());
        for (String id : ordered) {
            result.add(new SimpleModContainer(active.get(id)));
        }
        return new ResolutionResult(result, failures);
    }

    private String dependencyFailure(AprismManifest m, Map<String, AprismManifest> active,
            Map<String, String> environment) {
        if (m.depends() == null) {
            return null;
        }
        for (Map.Entry<String, String> dep : m.depends().entrySet()) {
            String depId = dep.getKey();
            String depRange = dep.getValue();
            if (environment.containsKey(depId)) {
                String envVersion = environment.get(depId);
                if (!rangeSatisfies(envVersion, depRange)) {
                    return "Mod " + m.id() + " requires environment " + depId + " "
                            + depRange + " but found " + envVersion;
                }
                continue;
            }
            AprismManifest target = active.get(depId);
            if (target == null) {
                return "Mod " + m.id() + " requires missing dependency " + depId;
            }
            if (!rangeSatisfies(target.version(), depRange)) {
                return "Mod " + m.id() + " requires " + depId + " " + depRange
                        + " but found " + target.version();
            }
        }
        return null;
    }

    /**
     * Performs a topological sort (Kahn's algorithm) over the dependency graph.
     *
     * @param nodes the set of mod ids
     * @param edges the dependency edges
     * @return the mod ids in dependency order
     * @throws DependencyResolutionException if a cycle is detected
     */
    private List<String> topologicalSort(Set<String> nodes, List<DependencyEdge> edges)
            throws DependencyResolutionException {
        Map<String, Integer> inDegree = new HashMap<>();
        Map<String, List<String>> adj = new HashMap<>();
        for (String n : nodes) {
            inDegree.put(n, 0);
            adj.put(n, new ArrayList<>());
        }
        for (DependencyEdge e : edges) {
            adj.get(e.to()).add(e.from());
            inDegree.merge(e.from(), 1, Integer::sum);
        }

        Deque<String> queue = new ArrayDeque<>();
        for (Map.Entry<String, Integer> en : inDegree.entrySet()) {
            if (en.getValue() == 0) {
                queue.add(en.getKey());
            }
        }

        List<String> sorted = new ArrayList<>(nodes.size());
        while (!queue.isEmpty()) {
            String n = queue.poll();
            sorted.add(n);
            for (String next : adj.get(n)) {
                int remaining = inDegree.merge(next, -1, Integer::sum);
                if (remaining == 0) {
                    queue.add(next);
                }
            }
        }

        if (sorted.size() != nodes.size()) {
            throw new DependencyResolutionException("Dependency cycle detected among mods");
        }
        return sorted;
    }

    /**
     * Checks whether a concrete version satisfies a range expression, using the
     * full Aprism/SemVer {@link VersionRange} (which understands comparators,
     * tilde, caret, comma/space-AND, and Maven brackets). A {@code null},
     * empty, or {@code *} range matches anything. An unparseable range or
     * version falls back to "satisfied" so that non-conforming manifests do
     * not block the load; the manifest validator is the authoritative gate.
     *
     * @param actual the available version
     * @param range  the required range expression
     * @return whether {@code actual} satisfies {@code range}
     */
    private boolean rangeSatisfies(String actual, String range) {
        if (range == null || range.isEmpty() || "*".equals(range.trim())) {
            return true;
        }
        try {
            return VersionRange.parse(range).contains(actual);
        } catch (IllegalArgumentException e) {
            // Non-conforming range or version: do not block on it here.
            return true;
        }
    }

    /**
     * Minimal {@link ModContainer} backed by a manifest. Used so that the
     * resolver can return mod containers before the full runtime is wired.
     *
     * @author BlockConnect@StarsailsClover
     */
    private record SimpleModContainer(AprismManifest manifest) implements ModContainer {
        @Override
        public String getId() {
            return manifest.id();
        }

        @Override
        public String getVersion() {
            return manifest.version();
        }

        @Override
        public String getDisplayName() {
            return manifest.displayName();
        }

        @Override
        public String getDescription() {
            return manifest.description();
        }

        @Override
        public Path getSourcePath() {
            return null;
        }

        @Override
        public Object getInstance() {
            return null;
        }

        @Override
        public <T> Optional<T> getInstance(Class<T> type) {
            return Optional.empty();
        }
    }
}
