package com.aprism.loader.remap;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.objectweb.asm.ClassReader;

//GitHub@AprismLab | AprismLab@StarsailsClover
/**
 * Resolves the direct superclass of a runtime (obfuscated) class without
 * loading or initializing the class (v26.10-Alpha.3).
 *
 * <p>The remapper uses this to resolve inherited member references: a call may
 * name a subclass as its owner even though the referenced method or field is
 * declared on a superclass. The resolver reads only class-file headers from
 * the runtime class resources and returns {@code null} when the hierarchy is
 * unknown; callers must fail closed and leave the member unmapped rather than
 * guessing.
 */
@FunctionalInterface
public interface ClassSuperResolver {

    /**
     * @param runtimeInternalName runtime class name in internal slash form
     * @return the direct superclass internal name, or {@code null} when
     *         unknown / {@code java/lang/Object}
     */
    String superName(String runtimeInternalName);

    /**
     * A resolver that knows no hierarchy; every lookup fails closed.
     *
     * @return the empty resolver
     */
    static ClassSuperResolver none() {
        return name -> null;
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
     * Resource-backed implementation caching superclass names per runtime
     * class. Missing classes are cached as absent so repeated references do
     * not re-open resources.
     */
    final class ResourceBackedResolver implements ClassSuperResolver {

        private static final String MISSING = "\u0000";
        private final List<ClassLoader> loaders;
        private final Map<String, String> cache = new ConcurrentHashMap<>();

        ResourceBackedResolver(List<ClassLoader> loaders) {
            this.loaders = loaders;
        }

        @Override
        public String superName(String runtimeInternalName) {
            if (runtimeInternalName == null
                    || runtimeInternalName.isEmpty()
                    || runtimeInternalName.startsWith("[")) {
                return null;
            }
            if ("java/lang/Object".equals(runtimeInternalName)) {
                return null;
            }
            String cached = cache.get(runtimeInternalName);
            if (cached != null) {
                return MISSING.equals(cached) ? null : cached;
            }
            String resource = runtimeInternalName + ".class";
            for (ClassLoader loader : loaders) {
                try (InputStream in = loader.getResourceAsStream(resource)) {
                    if (in != null) {
                        ClassReader reader = new ClassReader(in);
                        String superName = reader.getSuperName();
                        if (superName == null || superName.isEmpty()) {
                            cache.put(runtimeInternalName, MISSING);
                            return null;
                        }
                        cache.put(runtimeInternalName, superName);
                        return superName;
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Fail closed on malformed/unreadable class bytes.
                    break;
                }
            }
            cache.put(runtimeInternalName, MISSING);
            return null;
        }
    }
}