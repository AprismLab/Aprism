package com.aprism.loader.resources;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import com.aprism.api.registry.ResourceKey;
import com.aprism.loader.registry.GameRegistries;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

/**
 * Audits the canonical Minecraft 26.2 client assets for every Aprism-native
 * item and block (v26.11-Alpha.2).
 *
 * <p>Asset conventions (all paths are under the content key's own namespace):
 * <ul>
 *   <li>item: {@code assets/<ns>/items/<path>.json} (26.2 item definition),
 *       {@code models/item/<path>.json}, {@code textures/item/<path>.png},
 *       lang key {@code item.<ns>.<path>} in {@code lang/en_us.json};</li>
 *   <li>block: {@code blockstates/<path>.json}, {@code models/block/<path>.json},
 *       {@code textures/block/<path>.png}, lang key {@code block.<ns>.<path>}
 *       in {@code lang/en_us.json}.</li>
 * </ul>
 *
 * <p>The audit is advisory and fail-safe: it never throws into the runtime and
 * reports missing files instead of altering or generating mod assets. Results
 * are published atomically to {@code <gameRoot>/aprism-assets.json}
 * (schema {@code aprism.assets/v1}).
 *
 * @author AprismLab@StarsailsClover
 */
public final class ContentAssetAudit {

    public static final String SCHEMA_VERSION = "aprism.assets/v1";
    public static final String FILE_NAME = "aprism-assets.json";
    private static final Logger LOG = Logger.getLogger("aprism.assets");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_WARNING_DETAILS = 8;

    private ContentAssetAudit() {
    }

    /** Audit outcome for a single native item or block. */
    public record Entry(String type, String id, Map<String, Boolean> checks,
            Map<String, String> expected, String langKey, List<String> missing) {
        public boolean complete() {
            return missing.isEmpty();
        }
    }

    /** Full audit report for all registered native content. */
    public record Report(String schemaVersion, String aprismVersion, String generatedAt,
            int items, int blocks, int complete, int incomplete, List<Entry> entries) {

        public Map<String, Object> toJsonMap() {
            Map<String, Object> doc = new LinkedHashMap<>();
            doc.put("schemaVersion", schemaVersion);
            doc.put("aprismVersion", aprismVersion == null ? "" : aprismVersion);
            doc.put("generatedAt", generatedAt);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("items", items);
            summary.put("blocks", blocks);
            summary.put("total", items + blocks);
            summary.put("complete", complete);
            summary.put("incomplete", incomplete);
            doc.put("summary", summary);
            List<Map<String, Object>> list = new ArrayList<>();
            for (Entry entry : entries) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("type", entry.type());
                item.put("id", entry.id());
                item.put("complete", entry.complete());
                item.put("checks", entry.checks());
                item.put("expected", entry.expected());
                item.put("langKey", entry.langKey());
                item.put("missing", entry.missing());
                list.add(item);
            }
            doc.put("entries", list);
            return doc;
        }
    }

    /**
     * Audits all currently registered content against the staged mod packs.
     */
    public static Report audit(String aprismVersion, GameRegistries registries) {
        return audit(aprismVersion, registries, AprismResourcePacks.stagedPacksSnapshot());
    }

    /**
     * Audits all currently registered content against an explicit pack snapshot.
     */
    public static Report audit(String aprismVersion, GameRegistries registries,
            List<AprismResourcePacks.StagedPack> packs) {
        List<AprismResourcePacks.StagedPack> snapshot = packs == null ? List.of() : packs;
        Map<String, Set<String>> langKeys = new LinkedHashMap<>();
        List<Entry> entries = new ArrayList<>();
        int items = 0;
        int blocks = 0;
        if (registries != null) {
            for (ResourceKey key : registries.items().keys()) {
                items++;
                entries.add(auditItem(key, snapshot, langKeys));
            }
            for (ResourceKey key : registries.blocks().keys()) {
                blocks++;
                entries.add(auditBlock(key, snapshot, langKeys));
            }
        }
        int complete = 0;
        for (Entry entry : entries) {
            if (entry.complete()) {
                complete++;
            }
        }
        return new Report(SCHEMA_VERSION, aprismVersion == null ? "" : aprismVersion,
                Instant.now().toString(), items, blocks, complete,
                entries.size() - complete, Collections.unmodifiableList(entries));
    }

    private static Entry auditItem(ResourceKey key, List<AprismResourcePacks.StagedPack> packs,
            Map<String, Set<String>> langKeys) {
        String ns = key.namespace();
        String path = key.name();
        String definitionPath = "items/" + path + ".json";
        String modelPath = "models/item/" + path + ".json";
        String texturePath = "textures/item/" + path + ".png";
        String langKey = "item." + ns + "." + path;
        return buildEntry("item", key, packs, langKeys, langKey,
                "item_definition", definitionPath,
                "model", modelPath,
                "texture", texturePath);
    }

    private static Entry auditBlock(ResourceKey key, List<AprismResourcePacks.StagedPack> packs,
            Map<String, Set<String>> langKeys) {
        String ns = key.namespace();
        String path = key.name();
        String blockstatePath = "blockstates/" + path + ".json";
        String modelPath = "models/block/" + path + ".json";
        String texturePath = "textures/block/" + path + ".png";
        String langKey = "block." + ns + "." + path;
        return buildEntry("block", key, packs, langKeys, langKey,
                "blockstate", blockstatePath,
                "model", modelPath,
                "texture", texturePath);
    }

    private static Entry buildEntry(String type, ResourceKey key,
            List<AprismResourcePacks.StagedPack> packs, Map<String, Set<String>> langKeys,
            String langKey, String... pathChecks) {
        String ns = key.namespace();
        Map<String, Boolean> checks = new LinkedHashMap<>();
        Map<String, String> expected = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (int i = 0; i + 1 < pathChecks.length; i += 2) {
            String name = pathChecks[i];
            String path = pathChecks[i + 1];
            boolean present = containsClientAsset(packs, ns, path);
            checks.put(name, present);
            expected.put(name, "assets/" + ns + "/" + path);
            if (!present) {
                missing.add(name);
            }
        }
        boolean langPresent = langKeys(packs, ns, langKeys).contains(langKey);
        checks.put("lang", langPresent);
        expected.put("lang", "assets/" + ns + "/lang/en_us.json#" + langKey);
        if (!langPresent) {
            missing.add("lang");
        }
        return new Entry(type, key.combined(), Collections.unmodifiableMap(checks),
                Collections.unmodifiableMap(expected), langKey,
                Collections.unmodifiableList(missing));
    }

    private static boolean containsClientAsset(List<AprismResourcePacks.StagedPack> packs,
            String namespace, String path) {
        for (AprismResourcePacks.StagedPack pack : packs) {
            if (pack != null && pack.index() != null
                    && pack.index().contains(ModResourceIndex.Kind.CLIENT, namespace, path)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> langKeys(List<AprismResourcePacks.StagedPack> packs,
            String namespace, Map<String, Set<String>> cache) {
        Set<String> cached = cache.get(namespace);
        if (cached != null) {
            return cached;
        }
        LinkedHashSet<String> keys = new LinkedHashSet<>();
        for (AprismResourcePacks.StagedPack pack : packs) {
            if (pack == null || pack.index() == null
                    || !pack.index().contains(ModResourceIndex.Kind.CLIENT,
                            namespace, "lang/en_us.json")) {
                continue;
            }
            try {
                byte[] bytes = pack.index().read(ModResourceIndex.Kind.CLIENT,
                        namespace, "lang/en_us.json");
                if (bytes == null) {
                    continue;
                }
                JsonElement root = JsonParser.parseString(
                        new String(bytes, StandardCharsets.UTF_8));
                if (!root.isJsonObject()) {
                    continue;
                }
                JsonObject object = root.getAsJsonObject();
                for (String key : object.keySet()) {
                    keys.add(key);
                }
            } catch (IOException | JsonParseException | IllegalStateException e) {
                LOG.warning("Content asset audit: ignoring unreadable lang file for namespace '"
                        + namespace + "' in pack " + pack.id() + ": " + e.getMessage());
            }
        }
        Set<String> snapshot = Collections.unmodifiableSet(keys);
        cache.put(namespace, snapshot);
        return snapshot;
    }

    /**
     * Audits current content and writes {@code <gameRoot>/aprism-assets.json}.
     * Fail-safe: IO or audit errors are logged and never escape.
     */
    public static Path publish(Path gameRoot, String aprismVersion, GameRegistries registries) {
        if (gameRoot == null) {
            return null;
        }
        try {
            Report report = audit(aprismVersion, registries);
            Path target = gameRoot.resolve(FILE_NAME);
            Path tmp = gameRoot.resolve(FILE_NAME + ".tmp");
            Files.createDirectories(gameRoot);
            Files.writeString(tmp, GSON.toJson(report.toJsonMap()));
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            logSummary(report, target);
            return target;
        } catch (IOException | RuntimeException e) {
            LOG.warning("Content asset audit failed: " + e.getMessage());
            return null;
        }
    }

    private static void logSummary(Report report, Path target) {
        int total = report.items() + report.blocks();
        LOG.info("Content asset audit: " + report.complete() + "/" + total
                + " complete, " + report.incomplete() + " incomplete (items="
                + report.items() + ", blocks=" + report.blocks() + ", report="
                + target + ")");
        for (Entry entry : report.entries()) {
            if (entry.complete()) {
                LOG.info("Content asset complete: " + entry.id()
                        + " checks=" + entry.checks().keySet());
            }
        }
        int warnings = 0;
        int remaining = 0;
        for (Entry entry : report.entries()) {
            if (entry.complete()) {
                continue;
            }
            if (warnings < MAX_WARNING_DETAILS) {
                LOG.warning("Content asset incomplete: " + entry.type() + " '" + entry.id()
                        + "' missing=" + entry.missing() + " expected=" + entry.expected());
                warnings++;
            } else {
                remaining++;
            }
        }
        if (remaining > 0) {
            LOG.info("Content asset audit: " + remaining
                    + " more incomplete entr" + (remaining == 1 ? "y" : "ies")
                    + " listed in " + target);
        }
    }
}
