package com.aprism.loader.remap;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.objectweb.asm.ClassReader;

//GitHub@AprismLab | AprismLab@StarsailsClover
/**
 * Resolves the direct superclass and direct interfaces of a runtime
 * (obfuscated) class without loading or initializing the class
 * (v26.10-Alpha.3/4).
 *
 * <p>The remapper uses this to resolve inherited member references: a call may
 * name a subclass as its owner even though the referenced method or field is
 * declared on a superclass or inherited from an interface. The resolver reads
 * only class-file headers from the runtime class resources and fails closed
 * when the hierarchy is unknown; callers must leave the member unmapped rather
 * than guessing.
 */
@FunctionalInterface
public interface ClassSuperResolver {

    int MAX_CLASS_DEPTH = 64;
    int MAX_HIERARCHY_SIZE = 256;

    /**
     * @param runtimeInternalName runtime class name in internal slash form
     * @return the direct superclass internal name, or {@code null} when
     *         unknown / {@code java/lang/Object}
     */
    String superName(String runtimeInternalName);

    /**
     * Direct interface names of a runtime class/interface, in class-file order.
     * The default returns none (for simple test lambdas).
     *
     * @param runtimeInternalName runtime class name in internal slash form
     * @return direct interface internal names
     */
    default List<String> interfaces(String runtimeInternalName) {
        return List.of();
    }

    /**
     * Returns ancestors in deterministic order: the superclass chain first,
     * then the direct interfaces of the starting class followed by interfaces
     * discovered along superclasses and superinterfaces (breadth-first). The
     * starting class itself is not included. Cycles and malformed hierarchies
     * fail closed at bounded limits; a resolver failure returns whatever was
     * resolved so far.
     *
     * @param runtimeInternalName runtime class name in internal slash form
     * @return ancestor internal names (superclasses + interfaces)
     */
    default List<String> hierarchy(String runtimeInternalName) {
        if (runtimeInternalName == null || runtimeInternalName.isEmpty()
                || runtimeInternalName.startsWith("[")) {
            return List.of();
        }
        Set<String> result = new LinkedHashSet<>();
        Set<String> queuedInterfaces = new LinkedHashSet<>();
        try {
            for (String iface : interfaces(runtimeInternalName)) {
                if (iface != null && !iface.isEmpty()) {
                    queuedInterfaces.add(iface);
                }
            }
        } catch (RuntimeException ignored) {
            // Keep whatever can be resolved without interfaces.
        }
        String current = runtimeInternalName;
        int depth = 0;
        while (depth++ < MAX_CLASS_DEPTH && result.size() < MAX_HIERARCHY_SIZE) {
            String superRuntime;
            try {
                superRuntime = superName(current);
            } catch (RuntimeException failure) {
                return List.copyOf(result);
            }
            if (superRuntime == null || superRuntime.isEmpty()
                    || "java/lang/Object".equals(superRuntime)
                    || superRuntime.equals(runtimeInternalName)
                    || result.contains(superRuntime)) {
                break;
            }
            result.add(superRuntime);
            try {
                for (String iface : interfaces(superRuntime)) {
                    if (iface != null && !iface.isEmpty()) {
                        queuedInterfaces.add(iface);
                    }
                }
            } catch (RuntimeException ignored) {
                // Continue with the superclass chain.
            }
            current = superRuntime;
        }
        Deque<String> queue = new ArrayDeque<>(queuedInterfaces);
        Set<String> seenInterfaces = new HashSet<>(queuedInterfaces);
        while (!queue.isEmpty() && result.size() < MAX_HIERARCHY_SIZE) {
            String iface = queue.removeFirst();
            if (iface == null || iface.isEmpty()
                    || iface.equals(runtimeInternalName)
                    || !result.add(iface)) {
                continue;
            }
            try {
                for (String parent : interfaces(iface)) {
                    if (parent != null && !parent.isEmpty()
                            && !result.contains(parent)
                            && seenInterfaces.add(parent)) {
                        queue.addLast(parent);
                    }
                }
            } catch (RuntimeException ignored) {
                // Keep the interfaces already resolved.
            }
        }
        return List.copyOf(result);
    }

    /**
     * A resolver that knows no hierarchy; every lookup fails closed.
     *
     * @return the empty resolver
     */
    static ClassSuperResolver none() {
        return new ClassSuperResolver() {
            @Override
            public String superName(String runtimeInternalName) {
                return null;
            }
        };
    }

    /**
     * Creates a resource-backed resolver trying the supplied class loaders in
     * order, followed by the context and system class loaders. Reads are
     * cached, and no class is loaded or initialized.
     *
     * @param loaders preferred class loaders (may be {@code null})
     * @return the resolver
     */
    static ClassSuperResolver fromClassLoaders(ClassLoader... loaders) {
        List<ClassLoader> ordered = new ArrayList<>();
        if (loaders != null) {
            for (ClassLoader loader : loaders) {
                if (loader != null && !ordered.contains(loader)) {
                    ordered.add(loader);
                }
            }
        }
        ClassLoader context = Thread.currentThread().getContextClassLoader();
        if (context != null && !ordered.contains(context)) {
            ordered.add(context);
        }
        ClassLoader system = ClassLoader.getSystemClassLoader();
        if (system != null && !ordered.contains(system)) {
            ordered.add(system);
        }
        return new ResourceBackedResolver(List.copyOf(ordered));
    }

    /**
     * Resource-backed implementation caching superclass + interface names per
     * runtime class. Missing classes are cached as absent so repeated
     * references do not re-open resources.
     */
    final class ResourceBackedResolver implements ClassSuperResolver {

        private static final ClassInfo EMPTY = new ClassInfo(null, List.of());
        private final List<ClassLoader> loaders;
        private final Map<String, ClassInfo> cache = new ConcurrentHashMap<>();

        ResourceBackedResolver(List<ClassLoader> loaders) {
            this.loaders = loaders;
        }

        @Override
        public String superName(String runtimeInternalName) {
            return info(runtimeInternalName).superName();
        }

        @Override
        public List<String> interfaces(String runtimeInternalName) {
            return info(runtimeInternalName).interfaces();
        }

        private ClassInfo info(String runtimeInternalName) {
            if (runtimeInternalName == null
                    || runtimeInternalName.isEmpty()
                    || runtimeInternalName.startsWith("[")
                    || "java/lang/Object".equals(runtimeInternalName)) {
                return EMPTY;
            }
            ClassInfo cached = cache.get(runtimeInternalName);
            if (cached != null) {
                return cached;
            }
            ClassInfo loaded = readInfo(runtimeInternalName);
            ClassInfo existing = cache.putIfAbsent(runtimeInternalName, loaded);
            return existing != null ? existing : loaded;
        }

        private ClassInfo readInfo(String runtimeInternalName) {
            String resource = runtimeInternalName + ".class";
            for (ClassLoader loader : loaders) {
                try (InputStream in = loader.getResourceAsStream(resource)) {
                    if (in != null) {
                        ClassReader reader = new ClassReader(in);
                        String superName = reader.getSuperName();
                        String[] rawInterfaces = reader.getInterfaces();
                        List<String> interfaces = rawInterfaces == null
                                || rawInterfaces.length == 0
                                ? List.of() : List.of(rawInterfaces);
                        if ((superName == null || superName.isEmpty())
                                && interfaces.isEmpty()) {
                            return EMPTY;
                        }
                        return new ClassInfo(superName, interfaces);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Fail closed on malformed/unreadable class bytes.
                    break;
                }
            }
            return EMPTY;
        }
    }

    /**
     * Cached class-header summary.
     *
     * @param superName direct superclass internal name, or null
     * @param interfaces direct interface internal names
     */
    record ClassInfo(String superName, List<String> interfaces) {
    }
}