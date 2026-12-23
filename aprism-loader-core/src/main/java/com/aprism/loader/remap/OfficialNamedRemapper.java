package com.aprism.loader.remap;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.aprism.loader.contentbind.OfficialMappings;

/**
 * Remaps Mojang official named Minecraft references (as used by Forge and
 * NeoForge mod bytecode) to the obfuscated runtime names of a pre-26.1 game
 * jar. Backed by {@link OfficialMappings} parsed from a Mojang client.txt.
 *
 * <p>Scope: class names, fields and methods declared on the referenced owner
 * are resolved first; when the member is not declared there, the remapper
 * walks the runtime superclass chain (through {@link ClassSuperResolver}) and
 * resolves a member declared on a superclass. Inheritance lookup is
 * class-superclass only (interfaces are not traversed), and unresolvable or
 * unmapped members pass through unchanged so this remapper can be composed
 * with the Intermediary remapper.
 */
//GitHub@AprismLab | AprismLab@StarsailsClover
public final class OfficialNamedRemapper implements Remapper {

    private static final int MAX_HIERARCHY_DEPTH = 64;

    private final OfficialMappings mappings;
    private final ClassSuperResolver superResolver;

    public OfficialNamedRemapper(OfficialMappings mappings) {
        this(mappings, ClassSuperResolver.fromClassLoaders());
    }

    public OfficialNamedRemapper(OfficialMappings mappings,
            ClassSuperResolver superResolver) {
        if (mappings == null) {
            throw new IllegalArgumentException("mappings required");
        }
        this.mappings = mappings;
        this.superResolver = superResolver != null
                ? superResolver : ClassSuperResolver.none();
    }

    @Override
    public String mapClassName(String internalName) {
        if (internalName == null || internalName.isEmpty()) {
            return internalName;
        }
        String official = internalName.replace('/', '.');
        String runtime = mappings.runtimeName(official);
        if (runtime.equals(official)) {
            return internalName;
        }
        return runtime.replace('.', '/');
    }

    @Override
    public String mapMethodName(String owner, String name, String descriptor) {
        if (owner == null || name == null || name.isEmpty()
                || "<init>".equals(name) || "<clinit>".equals(name)) {
            return name;
        }
        String officialOwner = owner.replace('/', '.');
        String[] params = parameterTypes(descriptor);
        String mapped = mappings.runtimeMethodName(officialOwner, name, params);
        if (!mapped.equals(name)) {
            return mapped;
        }
        return inheritedMethodName(officialOwner, name, params);
    }

    @Override
    public String mapFieldName(String owner, String name, String descriptor) {
        if (owner == null || name == null || name.isEmpty()) {
            return name;
        }
        String officialOwner = owner.replace('/', '.');
        String mapped = mappings.runtimeFieldName(officialOwner, name);
        if (!mapped.equals(name)) {
            return mapped;
        }
        return inheritedFieldName(officialOwner, name);
    }

    private String inheritedMethodName(String officialOwner, String name,
            String[] params) {
        for (String superOfficial : superOfficialChain(officialOwner)) {
            String mapped = mappings.runtimeMethodName(superOfficial, name, params);
            if (!mapped.equals(name)) {
                return mapped;
            }
        }
        return name;
    }

    private String inheritedFieldName(String officialOwner, String name) {
        for (String superOfficial : superOfficialChain(officialOwner)) {
            String mapped = mappings.runtimeFieldName(superOfficial, name);
            if (!mapped.equals(name)) {
                return mapped;
            }
        }
        return name;
    }

    /**
     * Walks the runtime superclass chain of an official class. Returns an
     * empty iterable when the owner is unmapped or the hierarchy cannot be
     * resolved, which keeps unresolved references fail-closed.
     */
    private Iterable<String> superOfficialChain(String officialOwner) {
        String runtimeOwner = mappings.runtimeName(officialOwner);
        if (runtimeOwner.equals(officialOwner)) {
            return List.of();
        }
        List<String> chain = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String currentRuntime = runtimeOwner.replace('.', '/');
        seen.add(currentRuntime);
        for (int depth = 0; depth < MAX_HIERARCHY_DEPTH; depth++) {
            String superRuntime;
            try {
                superRuntime = superResolver.superName(currentRuntime);
            } catch (RuntimeException failure) {
                return chain;
            }
            if (superRuntime == null || superRuntime.isEmpty()
                    || !seen.add(superRuntime)) {
                return chain;
            }
            String superOfficial = mappings.officialNameOrNull(superRuntime);
            if (superOfficial == null) {
                return chain;
            }
            chain.add(superOfficial);
            currentRuntime = superRuntime;
        }
        return chain;
    }

    @Override
    public String mapDesc(String descriptor) {
        return mappings.runtimeDescriptor(descriptor);
    }

    /**
     * Converts a method descriptor's parameter list into the Java-source type
     * names used as keys by Mojang client.txt mappings (e.g.
     * {@code net.minecraft.world.item.Item$Properties}, {@code int}).
     */
    private static String[] parameterTypes(String descriptor) {
        if (descriptor == null || !descriptor.startsWith("(")) {
            return new String[0];
        }
        List<String> params = new ArrayList<>();
        int[] index = {1};
        while (index[0] < descriptor.length()) {
            char c = descriptor.charAt(index[0]);
            if (c == ')') {
                break;
            }
            String type = readType(descriptor, index);
            if (type == null) {
                return new String[0];
            }
            params.add(type);
        }
        return params.toArray(String[]::new);
    }

    private static String readType(String descriptor, int[] index) {
        if (index[0] >= descriptor.length()) {
            return null;
        }
        char c = descriptor.charAt(index[0]++);
        return switch (c) {
            case 'B' -> "byte";
            case 'C' -> "char";
            case 'D' -> "double";
            case 'F' -> "float";
            case 'I' -> "int";
            case 'J' -> "long";
            case 'S' -> "short";
            case 'Z' -> "boolean";
            case 'V' -> "void";
            case 'L' -> {
                int end = descriptor.indexOf(';', index[0]);
                if (end < 0) {
                    yield null;
                }
                String type = descriptor.substring(index[0], end)
                        .replace('/', '.');
                index[0] = end + 1;
                yield type;
            }
            case '[' -> {
                String element = readType(descriptor, index);
                yield element == null ? null : element + "[]";
            }
            default -> null;
        };
    }
}