package com.aprism.loader.remap;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

//GitHub@AprismLab | AprismLab@StarsailsClover
/**
 * Parser for a TSRG v2 {@code obf -> srg} mapping file (v26.10-Alpha.3).
 *
 * <p>Only the information needed to translate Forge-style SRG member names
 * ({@code m_..._} / {@code f_..._}) to obfuscated runtime names is retained:
 * the obfuscated class name, the SRG member name, and for methods the exact
 * obfuscated JVM descriptor. Class names in the mapping are internal slash
 * form; member descriptors are the obfuscated descriptors already present in
 * the TSRG file.
 */
public final class SrgMappings {

    private final Map<String, Map<String, String>> fieldsByClass;
    private final Map<String, Map<String, String>> methodsByClass;
    private final int classCount;
    private final int fieldCount;
    private final int methodCount;

    private SrgMappings(Map<String, Map<String, String>> fieldsByClass,
            Map<String, Map<String, String>> methodsByClass,
            int classCount, int fieldCount, int methodCount) {
        this.fieldsByClass = fieldsByClass;
        this.methodsByClass = methodsByClass;
        this.classCount = classCount;
        this.fieldCount = fieldCount;
        this.methodCount = methodCount;
    }

    /**
     * Parses a TSRG v2 mapping file. The header must declare {@code tsrg2};
     * unsupported formats fail closed with an {@link IOException}.
     *
     * @param file the TSRG v2 file
     * @return the parsed mappings
     * @throws IOException if the file is missing, unreadable or malformed
     */
    public static SrgMappings load(Path file) throws IOException {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IOException("SRG mapping file not found: " + file);
        }
        Map<String, Map<String, String>> fields = new HashMap<>();
        Map<String, Map<String, String>> methods = new HashMap<>();
        int classCount = 0;
        int fieldCount = 0;
        int methodCount = 0;
        String currentClass = null;
        try (BufferedReader br = Files.newBufferedReader(file,
                StandardCharsets.UTF_8)) {
            String line;
            boolean headerSeen = false;
            while ((line = br.readLine()) != null) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                if (!headerSeen) {
                    String[] header = line.trim().split("\\s+");
                    if (header.length < 3 || !"tsrg2".equals(header[0])) {
                        throw new IOException("Unsupported TSRG header: " + line);
                    }
                    headerSeen = true;
                    continue;
                }
                if (line.startsWith("\t\t")) {
                    // Static marker / parameter lines; no class or member map.
                    continue;
                }
                if (line.startsWith("\t")) {
                    if (currentClass == null) {
                        throw new IOException("TSRG member outside a class: " + line);
                    }
                    parseMemberLine(line.trim(), currentClass, fields, methods);
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 2) {
                        if (parts[1].startsWith("(")) {
                            if (parts.length >= 3) {
                                methodCount++;
                            }
                        } else {
                            fieldCount++;
                        }
                    }
                    continue;
                }
                String[] parts = line.trim().split("\\s+");
                if (parts.length < 2) {
                    throw new IOException("Malformed TSRG class line: " + line);
                }
                currentClass = parts[0].replace('.', '/');
                classCount++;
                fields.computeIfAbsent(currentClass, k -> new HashMap<>());
                methods.computeIfAbsent(currentClass, k -> new HashMap<>());
            }
            if (!headerSeen) {
                throw new IOException("Empty TSRG mapping file: " + file);
            }
        }
        return new SrgMappings(fields, methods, classCount, fieldCount,
                methodCount);
    }

    private static void parseMemberLine(String line, String obfClass,
            Map<String, Map<String, String>> fields,
            Map<String, Map<String, String>> methods) {
        String[] parts = line.split("\\s+");
        if (parts.length < 2) {
            return;
        }
        String obfMember = parts[0];
        if (parts[1].startsWith("(")) {
            // Method: obfName obfDescriptor srgName [id]
            if (parts.length < 3) {
                return;
            }
            String obfDescriptor = parts[1];
            String srgName = parts[2];
            methods.computeIfAbsent(obfClass, k -> new HashMap<>())
                    .put(methodKey(obfDescriptor, srgName), obfMember);
        } else {
            // Field: obfName srgName [id]
            String srgName = parts[1];
            fields.computeIfAbsent(obfClass, k -> new HashMap<>())
                    .put(srgName, obfMember);
        }
    }

    /**
     * @param obfClass obfuscated class internal name
     * @param obfDescriptor obfuscated JVM method descriptor
     * @param srgName SRG method name
     * @return the obfuscated runtime method name, or {@code srgName} when no
     *         exact mapping exists
     */
    public String runtimeMethodName(String obfClass, String obfDescriptor,
            String srgName) {
        if (obfClass == null || obfDescriptor == null || srgName == null
                || !isSrgMethodName(srgName)) {
            return srgName;
        }
        Map<String, String> classMethods = methodsByClass.get(obfClass);
        if (classMethods == null) {
            return srgName;
        }
        return classMethods.getOrDefault(
                methodKey(obfDescriptor, srgName), srgName);
    }

    /**
     * @param obfClass obfuscated class internal name
     * @param srgName SRG field name
     * @return the obfuscated runtime field name, or {@code srgName} when no
     *         mapping exists
     */
    public String runtimeFieldName(String obfClass, String srgName) {
        if (obfClass == null || srgName == null || !isSrgFieldName(srgName)) {
            return srgName;
        }
        Map<String, String> classFields = fieldsByClass.get(obfClass);
        if (classFields == null) {
            return srgName;
        }
        return classFields.getOrDefault(srgName, srgName);
    }

    private static String methodKey(String obfDescriptor, String srgName) {
        return obfDescriptor + "\u0000" + srgName;
    }

    /**
     * @param name member name
     * @return whether the name has the SRG method shape {@code m_<digits>_}
     */
    public static boolean isSrgMethodName(String name) {
        return name != null && name.startsWith("m_") && name.endsWith("_")
                && name.length() > 3;
    }

    /**
     * @param name member name
     * @return whether the name has the SRG field shape {@code f_<digits>_}
     */
    public static boolean isSrgFieldName(String name) {
        return name != null && name.startsWith("f_") && name.endsWith("_")
                && name.length() > 3;
    }

    public int classCount() {
        return classCount;
    }

    public int fieldCount() {
        return fieldCount;
    }

    public int methodCount() {
        return methodCount;
    }
}