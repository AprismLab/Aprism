package com.aprism.loader.remap;

import java.util.List;

import com.aprism.loader.contentbind.OfficialMappings;

//GitHub@AprismLab | AprismLab@StarsailsClover
/**
 * Remaps official-forge-style bytecode that uses Mojang named class names but
 * SRG field/method names ({@code f_..._} / {@code m_..._}) to obfuscated
 * runtime names (v26.10-Alpha.2, Minecraft 1.20.1 Forge 47 line).
 *
 * <p>Class names and descriptors come from {@link OfficialMappings}; member
 * names are resolved through {@link SrgMappings} after translating the owner
 * and descriptor to the obfuscated namespace. Superclass and interface
 * hierarchy traversal uses the same fail-closed resolver as official named
 * remapping, so an inherited SRG member called through a subclass owner
 * resolves only when the runtime hierarchy is actually available.
 */
public final class SrgRemapper implements Remapper {

    private final OfficialMappings officialMappings;
    private final SrgMappings srgMappings;
    private final ClassSuperResolver superResolver;

    public SrgRemapper(OfficialMappings officialMappings,
            SrgMappings srgMappings) {
        this(officialMappings, srgMappings, ClassSuperResolver.fromClassLoaders());
    }

    public SrgRemapper(OfficialMappings officialMappings,
            SrgMappings srgMappings, ClassSuperResolver superResolver) {
        if (officialMappings == null) {
            throw new IllegalArgumentException("official mappings required");
        }
        if (srgMappings == null) {
            throw new IllegalArgumentException("SRG mappings required");
        }
        this.officialMappings = officialMappings;
        this.srgMappings = srgMappings;
        this.superResolver = superResolver != null
                ? superResolver : ClassSuperResolver.none();
    }

    @Override
    public String mapClassName(String internalName) {
        if (internalName == null || internalName.isEmpty()) {
            return internalName;
        }
        String official = internalName.replace('/', '.');
        String runtime = officialMappings.runtimeName(official);
        if (runtime.equals(official)) {
            return internalName;
        }
        return runtime.replace('.', '/');
    }

    @Override
    public String mapMethodName(String owner, String name, String descriptor) {
        if (owner == null || name == null || descriptor == null
                || "<init>".equals(name) || "<clinit>".equals(name)
                || !SrgMappings.isSrgMethodName(name)) {
            return name;
        }
        String current = runtimeOwner(owner);
        if (current == null) {
            return name;
        }
        String obfDescriptor = officialMappings.runtimeDescriptor(descriptor);
        String mapped = srgMappings.runtimeMethodName(current, obfDescriptor, name);
        if (!mapped.equals(name)) {
            return mapped;
        }
        List<String> ancestors;
        try {
            ancestors = superResolver.hierarchy(current);
        } catch (RuntimeException failure) {
            return name;
        }
        for (String ancestor : ancestors) {
            mapped = srgMappings.runtimeMethodName(ancestor, obfDescriptor, name);
            if (!mapped.equals(name)) {
                return mapped;
            }
        }
        return name;
    }

    @Override
    public String mapFieldName(String owner, String name, String descriptor) {
        if (owner == null || name == null || !SrgMappings.isSrgFieldName(name)) {
            return name;
        }
        String current = runtimeOwner(owner);
        if (current == null) {
            return name;
        }
        String mapped = srgMappings.runtimeFieldName(current, name);
        if (!mapped.equals(name)) {
            return mapped;
        }
        List<String> ancestors;
        try {
            ancestors = superResolver.hierarchy(current);
        } catch (RuntimeException failure) {
            return name;
        }
        for (String ancestor : ancestors) {
            mapped = srgMappings.runtimeFieldName(ancestor, name);
            if (!mapped.equals(name)) {
                return mapped;
            }
        }
        return name;
    }

    @Override
    public String mapDesc(String descriptor) {
        return officialMappings.runtimeDescriptor(descriptor);
    }

    private String runtimeOwner(String owner) {
        if (owner.startsWith("[")) {
            return null;
        }
        String official = owner.replace('/', '.');
        String runtime = officialMappings.runtimeName(official);
        if (runtime.equals(official) && !official.startsWith("net.minecraft.")) {
            // Library/mod classes cannot carry SRG members.
            return null;
        }
        return runtime.replace('.', '/');
    }
}