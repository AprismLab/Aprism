package com.aprism.loader.contentbind;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;
// GitHub@NDBlockConnect | BlockConnect@StarsailsClover

/**
 * Loads Mojang's official {@code client.txt} ProGuard mapping and resolves
 * official Mojang class and static-field names to their runtime (obfuscated)
 * names (v26.8-Alpha.5/6, DEC-PRE261 Option A).
 *
 * <p>On the REMAPPED profile the runtime classes carry obfuscated names.
 * Binding targets written against official names must therefore be
 * translated: {@code official --[client.txt reverse]--> obfuscated
 * (runtime)}. Class lines are {@code obf.qual.Name -> official.qual.Name:};
 * indented member lines are {@code type name -> obf} (fields) or
 * {@code sig -> obf} (methods, skipped here).
 *
 * @author BlockConnect@StarsailsClover
 */
public final class OfficialMappings {
// GitHub@NDBlockConnect | BlockConnect@StarsailsClover

    private static final Logger LOG = Logger.getLogger("aprism.contentbind");

    private final Map<String, String> officialToRuntime;
    private final Map<String, String> runtimeToOfficial;
    private final Map<String, Map<String, String>> fieldsByOfficialClass;
    private final Map<String, Map<String, String>> methodsByOfficialClass;
    /** v26.8-Alpha.9: class -> "name(paramTypes)" -> runtime (overload-exact). */
    private final Map<String, Map<String, String>> methodsBySig;

    private OfficialMappings(Map<String, String> officialToRuntime,
            Map<String, String> runtimeToOfficial,
            Map<String, Map<String, String>> fieldsByOfficialClass,
            Map<String, Map<String, String>> methodsByOfficialClass,
            Map<String, Map<String, String>> methodsBySig) {
        this.officialToRuntime = officialToRuntime;
        this.runtimeToOfficial = runtimeToOfficial;
        this.fieldsByOfficialClass = fieldsByOfficialClass;
        this.methodsByOfficialClass = methodsByOfficialClass;
        this.methodsBySig = methodsBySig;
    }

    /**
     * Parses a Mojang {@code client.txt} mapping file.
     *
     * @param clientTxt path to the mapping file
     * @return the loaded mapping, or null when the file is absent
     * @throws IOException when the file exists but cannot be read
     */
    public static OfficialMappings load(Path clientTxt) throws IOException {
        if (clientTxt == null || !Files.isRegularFile(clientTxt)) {
            return null;
        }
        Map<String, String> classes = new HashMap<>(30_000);
        Map<String, String> reverseClasses = new HashMap<>(30_000);
        Map<String, Map<String, String>> fields = new HashMap<>();
        Map<String, Map<String, String>> methods = new HashMap<>();
        Map<String, Map<String, String>> methodsBySig = new HashMap<>();
        String lastOfficialClass = null;
        try (BufferedReader br = Files.newBufferedReader(clientTxt,
                StandardCharsets.UTF_8)) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (line.startsWith(" ")) {
                    // Member line under the last class line.
                    if (lastOfficialClass != null) {
                        if (line.contains("(")) {
                            parseMethodLine(line, lastOfficialClass, methods,
                                    methodsBySig);
                        } else {
                            parseFieldLine(line, lastOfficialClass, fields);
                        }
                    }
                    continue;
                }
                int arrow = line.indexOf(" -> ");
                if (arrow < 0) {
                    continue;
                }
                // v26.8-Alpha.7 fix: Mojang client.txt class lines are
                // REVERSED vs standard ProGuard: "official -> obfuscated:".
                // Key = LEFT (official), value = RIGHT (runtime obfuscated).
                String officialPart = line.substring(0, arrow);
                String obfPart = line.substring(arrow + 4);
                if (obfPart.endsWith(":")) {
                    obfPart = obfPart.substring(0, obfPart.length() - 1);
                }
                // Keep the LAST occurrence (inner-class lines may repeat).
                classes.put(officialPart, obfPart);
                reverseClasses.put(obfPart, officialPart);
                lastOfficialClass = officialPart;
            }
        }
        int size = classes.size();
        LOG.info("OfficialMappings loaded: " + size + " classes, "
                + fields.values().stream().mapToInt(Map::size).sum()
                + " fields");
        return new OfficialMappings(classes, reverseClasses, fields, methods,
                methodsBySig);
    }

    /**
     * Parses an indented method line: {@code sig -> obf} where sig is
     * {@code returnType officialName(args)}. Keyed by official name only -
     * overloads collapse to the last entry (binder targets have unique names).
     */
    private static void parseMethodLine(String line, String officialClass,
            Map<String, Map<String, String>> methods,
            Map<String, Map<String, String>> methodsBySig) {
        int arrow = line.indexOf(" -> ");
        if (arrow < 0) {
            return;
        }
        String officialSig = line.substring(0, arrow).trim();
        int paren = officialSig.indexOf('(');
        int closeParen = paren > 0 ? officialSig.indexOf(')', paren) : -1;
        if (paren <= 0 || closeParen < paren) {
            return;
        }
        int nameStart = officialSig.lastIndexOf(' ', paren) + 1;
        String officialName = officialSig.substring(nameStart, paren);
        String obfName = line.substring(arrow + 4).trim();
        int obfParen = obfName.indexOf('(');
        if (obfParen > 0) {
            obfName = obfName.substring(0, obfParen);
        }
        methods.computeIfAbsent(officialClass, k -> new HashMap<>())
                .put(officialName, obfName);
        // v26.8-Alpha.9: keep the parameter-type key so same-name overloads
        // (e.g. containsKey(ResourceLocation) vs containsKey(ResourceKey))
        // resolve to their own runtime names instead of last-wins.
        // v26.10-Alpha.6: strip whitespace inside the parameter list so
        // multi-argument ProGuard mappings (", ") match descriptor lookups.
        String params = officialSig.substring(paren + 1, closeParen)
                .replaceAll("\\s+", "");
        methodsBySig.computeIfAbsent(officialClass, k -> new HashMap<>())
                .put(officialName + "(" + params + ")", obfName);
    }

    /**
     * Resolves an official method name within an official class to its
     * runtime name. Returns the input unchanged when unmapped.
     */
    public String runtimeMethodName(String officialClassName,
            String officialMethodName) {
        Map<String, String> methods =
                methodsByOfficialClass.get(officialClassName);
        return methods == null ? officialMethodName
                : methods.getOrDefault(officialMethodName, officialMethodName);
    }

    /**
     * Translates every object type inside a JVM method descriptor
     * (v26.9-Alpha.8).
     *
     * <p>Live method hooks must name the runtime class AND every parameter
     * and return type the runtime declares, so {@code (Lnet/minecraft/client/
     * multiplayer/ClientLevel;)V} becomes e.g. {@code (Lgga;)V} on 1.21.4.
     * Primitives, arrays, and unmapped (library) types pass through, and
     * unmapped types are returned with their dots converted to slashes so the
     * descriptor stays structurally valid.
     *
     * @param descriptor the official JVM descriptor
     * @return the runtime descriptor
     */
    public String runtimeDescriptor(String descriptor) {
        if (descriptor == null || descriptor.isEmpty()) {
            return descriptor;
        }
        StringBuilder out = new StringBuilder(descriptor.length());
        int i = 0;
        while (i < descriptor.length()) {
            char c = descriptor.charAt(i);
            if (c == 'L') {
                int end = descriptor.indexOf(';', i);
                if (end < 0) {
                    out.append(descriptor.substring(i));
                    break;
                }
                String officialType = descriptor.substring(i + 1, end)
                        .replace('/', '.');
                out.append('L')
                        .append(runtimeName(officialType).replace('.', '/'))
                        .append(';');
                i = end + 1;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /**
     * Resolves an official method within an official class to its runtime
     * name, disambiguating same-name overloads by parameter types
     * (v26.8-Alpha.9). Falls back to the name-only lookup when the exact
     * signature is not mapped.
     *
     * @param officialClassName the official class name
     * @param officialMethodName the official method name
     * @param paramTypes official parameter type names as written in
     *        client.txt, comma-joined at the call site (e.g.
     *        {@code ["net.minecraft.resources.ResourceLocation"]})
     * @return the runtime method name
     */
    public String runtimeMethodName(String officialClassName,
            String officialMethodName, String[] paramTypes) {
        Map<String, String> bySig = methodsBySig.get(officialClassName);
        if (bySig != null) {
            String exact = bySig.get(officialMethodName + "("
                    + String.join(",", paramTypes) + ")");
            if (exact != null) {
                return exact;
            }
        }
        return runtimeMethodName(officialClassName, officialMethodName);
    }

    /**
     * Resolves an official method to its runtime name using a JVM descriptor
     * to disambiguate overloads (v26.10-Alpha.6). For example,
     * {@code (Lnet/minecraft/client/gui/screens/Screen;ZZ)V} selects the
     * three-argument {@code disconnect} mapping rather than a same-name
     * two-argument overload.
     *
     * @param officialClassName the official class name
     * @param officialMethodName the official method name
     * @param officialDescriptor the official JVM method descriptor
     * @return the runtime method name
     */
    public String runtimeMethodName(String officialClassName,
            String officialMethodName, String officialDescriptor) {
        String[] paramTypes = parameterTypeNames(officialDescriptor);
        if (paramTypes == null) {
            return runtimeMethodName(officialClassName, officialMethodName);
        }
        return runtimeMethodName(officialClassName, officialMethodName, paramTypes);
    }

    private static String[] parameterTypeNames(String descriptor) {
        if (descriptor == null || descriptor.isEmpty()
                || descriptor.charAt(0) != '(') {
            return null;
        }
        java.util.List<String> params = new java.util.ArrayList<>();
        int i = 1;
        while (i < descriptor.length() && descriptor.charAt(i) != ')') {
            int dims = 0;
            while (i < descriptor.length() && descriptor.charAt(i) == '[') {
                dims++;
                i++;
            }
            if (i >= descriptor.length()) {
                return null;
            }
            char c = descriptor.charAt(i++);
            String base;
            switch (c) {
                case 'B' -> base = "byte";
                case 'C' -> base = "char";
                case 'D' -> base = "double";
                case 'F' -> base = "float";
                case 'I' -> base = "int";
                case 'J' -> base = "long";
                case 'S' -> base = "short";
                case 'Z' -> base = "boolean";
                case 'L' -> {
                    int end = descriptor.indexOf(';', i);
                    if (end < 0) {
                        return null;
                    }
                    base = descriptor.substring(i, end).replace('/', '.');
                    i = end + 1;
                }
                default -> {
                    return null;
                }
            }
            params.add(base + "[]".repeat(dims));
        }
        if (i >= descriptor.length() || descriptor.charAt(i) != ')') {
            return null;
        }
        return params.toArray(new String[0]);
    }

    private static void parseFieldLine(String line, String officialClass,
            Map<String, Map<String, String>> fields) {
        int arrow = line.indexOf(" -> ");
        if (arrow < 0) {
            return;
        }
        String officialField = line.substring(0, arrow).trim();
        int sp = officialField.lastIndexOf(' ');
        if (sp > 0) {
            officialField = officialField.substring(sp + 1);
        }
        String obfField = line.substring(arrow + 4).trim();
        fields.computeIfAbsent(officialClass, k -> new HashMap<>())
                .put(officialField, obfField);
    }

    /**
     * Resolves an official Mojang class name to its runtime name.
     *
     * @param officialName e.g. {@code net.minecraft.core.registries.BuiltInRegistries}
     * @return the runtime (obfuscated) name, or the input unchanged when the
     *         name is not in the mapping (e.g. already-runtime or library)
     */
    public String runtimeName(String officialName) {
        return officialToRuntime.getOrDefault(officialName, officialName);
    }

    /**
     * Resolves a runtime (obfuscated) class name back to its official Mojang
     * name. Returns the input unchanged when the class is not in the mapping
     * (for example a library class or a mod class).
     *
     * @param runtimeName e.g. {@code cwm}
     * @return the official name, or {@code runtimeName} when unmapped
     */
    public String officialName(String runtimeName) {
        return runtimeToOfficial.getOrDefault(runtimeName, runtimeName);
    }

    /**
     * @param runtimeName runtime (obfuscated) class name
     * @return the official name, or {@code null} when the runtime class is
     *         not present in the mapping
     */
    public String officialNameOrNull(String runtimeName) {
        return runtimeToOfficial.get(runtimeName);
    }

    /**
     * Resolves an official static field name within an official class to its
     * runtime name. Returns the input unchanged when unmapped.
     *
     * @param officialClassName the official class name
     * @param officialFieldName e.g. {@code ITEM}
     * @return the runtime field name
     */
    public String runtimeFieldName(String officialClassName,
            String officialFieldName) {
        Map<String, String> fields =
                fieldsByOfficialClass.get(officialClassName);
        return fields == null ? officialFieldName
                : fields.getOrDefault(officialFieldName, officialFieldName);
    }

    /**
     * @return the number of mapped classes
     */
    public int size() {
        return officialToRuntime.size();
    }
}
