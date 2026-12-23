package com.aprism.loader.remap;

import java.util.ArrayList;
import java.util.List;

import com.aprism.loader.contentbind.OfficialMappings;

/**
 * Remaps Mojang official named Minecraft references (as used by Forge and
 * NeoForge mod bytecode) to the obfuscated runtime names of a pre-26.1 game
 * jar. Backed by {@link OfficialMappings} parsed from a Mojang client.txt.
 *
 * <p>Scope is intentionally narrow: class names, fields declared on the
 * referenced owner, and methods declared on the referenced owner resolved by
 * exact parameter descriptor. Unmapped or inherited members pass through
 * unchanged so this remapper can be composed with the Intermediary remapper.
 */
//GitHub@AprismLab | AprismLab@StarsailsClover
public final class OfficialNamedRemapper implements Remapper {

    private final OfficialMappings mappings;

    public OfficialNamedRemapper(OfficialMappings mappings) {
        if (mappings == null) {
            throw new IllegalArgumentException("mappings required");
        }
        this.mappings = mappings;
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
        return mappings.runtimeMethodName(officialOwner, name, params);
    }

    @Override
    public String mapFieldName(String owner, String name, String descriptor) {
        if (owner == null || name == null || name.isEmpty()) {
            return name;
        }
        String officialOwner = owner.replace('/', '.');
        return mappings.runtimeFieldName(officialOwner, name);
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