package com.aprism.loader.data;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.logging.Logger;

import com.aprism.api.data.DataFailure;
import com.aprism.api.data.DataKey;
import com.aprism.api.data.DataQueries;
import com.aprism.api.data.LootTableView;
import com.aprism.api.data.RecipeView;
import com.aprism.api.data.TagType;
import com.aprism.api.data.TagView;
import com.aprism.loader.resources.AprismResourcePacks;
import com.aprism.loader.resources.ModResourceIndex;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Loader-side index and {@link DataQueries} implementation over the recipe,
 * item/block tag and loot table JSON shipped by staged mod packs
 * (v26.11-Alpha.3; loot tables added in v26.11-Alpha.4).
 *
 * <p>The snapshot is built from {@link AprismResourcePacks} after mod packs are
 * staged and replaced atomically on each refresh. Parsing is fail-safe: a
 * malformed file is recorded in {@link #failures()} and skipped, never thrown
 * into the runtime. The indexed view contains mod-contributed data only; it
 * does not mirror vanilla or unstaged packs.
 *
 * @author AprismLab@StarsailsClover
 */
public final class DataQueriesImpl implements DataQueries {

    private static final Logger LOG = Logger.getLogger(DataQueriesImpl.class.getName());
    /** Defensive ceiling for one indexed JSON file (hostile-archive hardening expands in Alpha.8). */
    static final int MAX_JSON_BYTES = 1024 * 1024;
    private static final Gson GSON = new Gson();
    private static final Comparator<DataKey> KEY_ORDER =
            Comparator.comparing(DataKey::combined);

    private volatile Snapshot snapshot = Snapshot.empty();

    /** Refreshes from the current staged resource packs. */
    public synchronized int refresh() {
        return refreshFrom(AprismResourcePacks.stagedPacksSnapshot());
    }

    /**
     * Refreshes from an explicit staged-pack list (used by tests and diagnostics).
     *
     * @return number of indexed recipes plus tags plus loot tables
     */
    public synchronized int refreshFrom(List<AprismResourcePacks.StagedPack> packs) {
        Snapshot next = build(packs == null ? List.of() : packs);
        snapshot = next;
        LOG.info("Aprism data index: recipes=" + next.recipes.size()
                + ", itemTags=" + next.tags(TagType.ITEM).size()
                + ", blockTags=" + next.tags(TagType.BLOCK).size()
                + ", lootTables=" + next.lootTables.size()
                + ", failures=" + next.failures.size());
        return next.recipes.size() + next.tags(TagType.ITEM).size()
                + next.tags(TagType.BLOCK).size() + next.lootTables.size();
    }

    /** Clears the snapshot (runtime shutdown/tests). */
    public synchronized void clear() {
        snapshot = Snapshot.empty();
    }

    @Override
    public List<RecipeView> recipes() {
        return snapshot.recipes;
    }

    @Override
    public Optional<RecipeView> recipe(DataKey id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshot.recipeById.get(id));
    }

    @Override
    public List<RecipeView> recipesProducing(DataKey itemId) {
        if (itemId == null) {
            return List.of();
        }
        List<RecipeView> out = new ArrayList<>();
        for (RecipeView recipe : snapshot.recipes) {
            if (recipe.resultIds().contains(itemId)) {
                out.add(recipe);
            }
        }
        return List.copyOf(out);
    }

    @Override
    public List<LootTableView> lootTables() {
        return snapshot.lootTables;
    }

    @Override
    public Optional<LootTableView> lootTable(DataKey id) {
        if (id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshot.lootTableById.get(id));
    }

    @Override
    public List<LootTableView> lootTablesProducing(DataKey itemId) {
        if (itemId == null) {
            return List.of();
        }
        List<LootTableView> out = new ArrayList<>();
        for (LootTableView table : snapshot.lootTables) {
            if (table.itemIds().contains(itemId)) {
                out.add(table);
            }
        }
        return List.copyOf(out);
    }

    @Override
    public List<TagView> tags(TagType type) {        return snapshot.tags(type);
    }

    @Override
    public Optional<TagView> tag(TagType type, DataKey id) {
        if (type == null || id == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(snapshot.tagById.get(type).get(id));
    }

    @Override
    public List<DataKey> resolvedTagEntries(TagType type, DataKey tagId) {
        return tag(type, tagId).map(TagView::entries).orElse(List.of());
    }

    @Override
    public boolean isInTag(TagType type, DataKey element, DataKey tagId) {
        if (type == null || element == null || tagId == null) {
            return false;
        }
        return resolvedTagEntries(type, tagId).contains(element);
    }

    @Override
    public Set<DataKey> tagsFor(TagType type, DataKey element) {
        if (type == null || element == null) {
            return Set.of();
        }
        TreeSet<DataKey> out = new TreeSet<>(KEY_ORDER);
        for (TagView tag : snapshot.tags(type)) {
            if (tag.entries().contains(element)) {
                out.add(tag.id());
            }
        }
        return Collections.unmodifiableSet(out);
    }

    @Override
    public List<DataFailure> failures() {
        return snapshot.failures;
    }

    // ------------------------------------------------------------------
    // Snapshot construction
    // ------------------------------------------------------------------

    private static Snapshot build(List<AprismResourcePacks.StagedPack> packs) {
        List<DataFailure> failures = new ArrayList<>();
        Map<DataKey, RecipeView> recipes = new LinkedHashMap<>();
        Map<DataKey, LootTableView> lootTables = new LinkedHashMap<>();
        Map<TagKey, TagAccumulator> tags = new LinkedHashMap<>();
        for (AprismResourcePacks.StagedPack pack : packs) {
            if (pack == null || pack.index() == null) {
                continue;
            }
            try {
                indexPack(pack, recipes, tags, lootTables, failures);
            } catch (RuntimeException e) {
                failures.add(new DataFailure(pack.id(), "",
                        "data index error: " + safeMessage(e)));
            }
        }
        Map<TagKey, List<DataKey>> resolved = new HashMap<>();
        Set<TagKey> visiting = new HashSet<>();
        EnumMap<TagType, Map<DataKey, TagView>> tagById = new EnumMap<>(TagType.class);
        for (TagType type : TagType.values()) {
            tagById.put(type, new TreeMap<>(KEY_ORDER));
        }
        for (TagKey key : tags.keySet()) {
            List<DataKey> entries = resolve(key, tags, resolved, visiting);
            TagAccumulator acc = tags.get(key);
            TreeSet<DataKey> sortedReferences = new TreeSet<>(KEY_ORDER);
            sortedReferences.addAll(acc.references);
            TagView view = new TagView(key.type, key.id,
                    List.copyOf(acc.rawValues), entries,
                    List.copyOf(sortedReferences),
                    List.copyOf(acc.sourcePacks));
            tagById.get(key.type).put(key.id, view);
        }
        List<RecipeView> recipeList = new ArrayList<>(recipes.values());
        recipeList.sort(Comparator.comparing(r -> r.id().combined()));
        Map<DataKey, RecipeView> recipeMap = new LinkedHashMap<>();
        for (RecipeView recipe : recipeList) {
            recipeMap.put(recipe.id(), recipe);
        }
        List<LootTableView> lootList = new ArrayList<>(lootTables.values());
        lootList.sort(Comparator.comparing(t -> t.id().combined()));
        Map<DataKey, LootTableView> lootMap = new LinkedHashMap<>();
        for (LootTableView table : lootList) {
            lootMap.put(table.id(), table);
        }
        return new Snapshot(List.copyOf(recipeList), Collections.unmodifiableMap(recipeMap),
                List.copyOf(lootList), Collections.unmodifiableMap(lootMap),
                tagById, List.copyOf(failures));
    }

    private static void indexPack(AprismResourcePacks.StagedPack pack,
            Map<DataKey, RecipeView> recipes, Map<TagKey, TagAccumulator> tags,
            Map<DataKey, LootTableView> lootTables, List<DataFailure> failures) {
        ModResourceIndex index = pack.index();
        for (String ns : index.namespaces(ModResourceIndex.Kind.DATA)) {
            indexRecipes(pack, index, ns, recipes, failures);
            indexLootTables(pack, index, ns, lootTables, failures);
            for (TagType type : TagType.values()) {
                indexTags(pack, index, ns, type, tags, failures);
            }
        }
    }

    private static void indexRecipes(AprismResourcePacks.StagedPack pack, ModResourceIndex index,
            String namespace, Map<DataKey, RecipeView> recipes, List<DataFailure> failures) {
        String prefix = "recipe";
        for (String path : index.list(ModResourceIndex.Kind.DATA, namespace, prefix)) {
            if (!path.startsWith(prefix + "/") || !path.endsWith(".json")) {
                continue;
            }
            String relative = path.substring(prefix.length() + 1, path.length() - ".json".length());
            String logicalPath = "data/" + namespace + "/" + path;
            DataKey id;
            try {
                id = DataKey.parse(namespace + ":" + relative);
            } catch (IllegalArgumentException e) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "invalid recipe id: " + safeMessage(e)));
                continue;
            }
            JsonObject root = readObject(pack, namespace, path, logicalPath, failures);
            if (root == null) {
                continue;
            }
            String type = stringField(root, "type");
            if (type == null || type.isBlank()) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "missing string field 'type'"));
                continue;
            }
            RecipeView view = new RecipeView(id, type, extractIngredients(root),
                    extractResults(root), pack.id(), GSON.toJson(root));
            if (recipes.put(id, view) != null) {
                LOG.fine("Data index: recipe " + id.combined() + " replaced by pack " + pack.id());
            }
        }
    }

    private static void indexLootTables(AprismResourcePacks.StagedPack pack,
            ModResourceIndex index, String namespace, Map<DataKey, LootTableView> lootTables,
            List<DataFailure> failures) {
        String prefix = "loot_table";
        for (String path : index.list(ModResourceIndex.Kind.DATA, namespace, prefix)) {
            if (!path.startsWith(prefix + "/") || !path.endsWith(".json")) {
                continue;
            }
            String relative = path.substring(prefix.length() + 1, path.length() - ".json".length());
            String logicalPath = "data/" + namespace + "/" + path;
            DataKey id;
            try {
                id = DataKey.parse(namespace + ":" + relative);
            } catch (IllegalArgumentException e) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "invalid loot table id: " + safeMessage(e)));
                continue;
            }
            JsonObject root = readObject(pack, namespace, path, logicalPath, failures);
            if (root == null) {
                continue;
            }
            String type = stringField(root, "type");
            if (type == null || type.isBlank()) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "missing string field 'type'"));
                continue;
            }
            String randomSequence = "";
            if (root.has("random_sequence")) {
                JsonElement randomEl = root.get("random_sequence");
                if (randomEl == null || !randomEl.isJsonPrimitive()
                        || !randomEl.getAsJsonPrimitive().isString()) {
                    failures.add(new DataFailure(pack.id(), logicalPath,
                            "field 'random_sequence' is not a string"));
                    continue;
                }
                randomSequence = randomEl.getAsString();
            }
            int poolCount = 0;
            LinkedHashSet<DataKey> itemIds = new LinkedHashSet<>();
            if (root.has("pools")) {
                JsonElement poolsEl = root.get("pools");
                if (poolsEl == null || !poolsEl.isJsonArray()) {
                    failures.add(new DataFailure(pack.id(), logicalPath,
                            "field 'pools' is not an array"));
                    continue;
                }
                poolCount = poolsEl.getAsJsonArray().size();
                boolean badPool = false;
                for (JsonElement poolEl : poolsEl.getAsJsonArray()) {
                    if (poolEl == null || !poolEl.isJsonObject()) {
                        failures.add(new DataFailure(pack.id(), logicalPath,
                                "loot pool is not a JSON object"));
                        badPool = true;
                        break;
                    }
                    collectLootEntries(poolEl.getAsJsonObject().get("entries"), itemIds);
                }
                if (badPool) {
                    continue;
                }
            }
            LootTableView view = new LootTableView(id, type, randomSequence, poolCount,
                    List.copyOf(itemIds), pack.id(), GSON.toJson(root));
            if (lootTables.put(id, view) != null) {
                LOG.fine("Data index: loot table " + id.combined()
                        + " replaced by pack " + pack.id());
            }
        }
    }

    private static void indexTags(AprismResourcePacks.StagedPack pack, ModResourceIndex index,
            String namespace, TagType type, Map<TagKey, TagAccumulator> tags,
            List<DataFailure> failures) {
        String prefix = type.dataDirectory();
        for (String path : index.list(ModResourceIndex.Kind.DATA, namespace, prefix)) {
            if (!path.startsWith(prefix + "/") || !path.endsWith(".json")) {
                continue;
            }
            String relative = path.substring(prefix.length() + 1, path.length() - ".json".length());
            String logicalPath = "data/" + namespace + "/" + path;
            DataKey id;
            try {
                id = DataKey.parse(namespace + ":" + relative);
            } catch (IllegalArgumentException e) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "invalid tag id: " + safeMessage(e)));
                continue;
            }
            JsonObject root = readObject(pack, namespace, path, logicalPath, failures);
            if (root == null) {
                continue;
            }
            TagFile file;
            try {
                file = parseTagFile(root);
            } catch (IllegalArgumentException e) {
                failures.add(new DataFailure(pack.id(), logicalPath, safeMessage(e)));
                continue;
            }
            tags.computeIfAbsent(new TagKey(type, id), TagAccumulator::new)
                    .apply(pack.id(), file);
        }
    }

    private static JsonObject readObject(AprismResourcePacks.StagedPack pack, String namespace,
            String path, String logicalPath, List<DataFailure> failures) {
        try {
            byte[] bytes = pack.index().read(ModResourceIndex.Kind.DATA, namespace, path);
            if (bytes == null) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "resource bytes are missing"));
                return null;
            }
            if (bytes.length > MAX_JSON_BYTES) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "JSON exceeds " + MAX_JSON_BYTES + " bytes"));
                return null;
            }
            JsonElement parsed = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) {
                failures.add(new DataFailure(pack.id(), logicalPath,
                        "root is not a JSON object"));
                return null;
            }
            return parsed.getAsJsonObject();
        } catch (IOException | RuntimeException | StackOverflowError e) {
            failures.add(new DataFailure(pack.id(), logicalPath, safeMessage(e)));
            return null;
        }
    }

    private record TagFile(boolean replace, List<String> rawValues, List<DataKey> elements,
            List<DataKey> references) {
    }

    private static TagFile parseTagFile(JsonObject root) {
        if (!root.has("values") || !root.get("values").isJsonArray()) {
            throw new IllegalArgumentException("missing array field 'values'");
        }
        boolean replace = false;
        if (root.has("replace")) {
            JsonElement replaceEl = root.get("replace");
            if (!replaceEl.isJsonPrimitive()
                    || !replaceEl.getAsJsonPrimitive().isBoolean()) {
                throw new IllegalArgumentException("field 'replace' is not a boolean");
            }
            replace = replaceEl.getAsBoolean();
        }
        LinkedHashSet<String> rawValues = new LinkedHashSet<>();
        LinkedHashSet<DataKey> elements = new LinkedHashSet<>();
        LinkedHashSet<DataKey> references = new LinkedHashSet<>();
        for (JsonElement entry : root.getAsJsonArray("values")) {
            String raw = tagValueString(entry);
            if (raw == null) {
                throw new IllegalArgumentException(
                        "tag value is not a string or {id} object");
            }
            DataKey parsed;
            if (raw.startsWith("#")) {
                parsed = parseTagReference(raw.substring(1));
                references.add(parsed);
            } else {
                parsed = parseTagReference(raw);
                elements.add(parsed);
            }
            rawValues.add(raw);
        }
        return new TagFile(replace, List.copyOf(rawValues), List.copyOf(elements),
                List.copyOf(references));
    }

    private static String tagValueString(JsonElement entry) {
        if (entry == null) {
            return null;
        }
        if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
            return entry.getAsString();
        }
        if (entry.isJsonObject()) {
            JsonObject object = entry.getAsJsonObject();
            if (object.has("required") && (!object.get("required").isJsonPrimitive()
                    || !object.get("required").getAsJsonPrimitive().isBoolean())) {
                return null;
            }
            return stringField(object, "id");
        }
        return null;
    }

    private static DataKey parseTagReference(String raw) {
        try {
            return DataKey.parse(raw);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("invalid tag reference '" + raw + "': "
                    + safeMessage(e));
        }
    }

    private static final class TagAccumulator {
        private final TagType type;
        private final DataKey id;
        private final LinkedHashSet<String> rawValues = new LinkedHashSet<>();
        private final LinkedHashSet<DataKey> directElements = new LinkedHashSet<>();
        private final LinkedHashSet<DataKey> references = new LinkedHashSet<>();
        private final LinkedHashSet<String> sourcePacks = new LinkedHashSet<>();

        private TagAccumulator(TagKey key) {
            this.type = key.type;
            this.id = key.id;
        }

        private void apply(String packId, TagFile file) {
            if (file.replace()) {
                rawValues.clear();
                directElements.clear();
                references.clear();
            }
            rawValues.addAll(file.rawValues());
            directElements.addAll(file.elements());
            references.addAll(file.references());
            sourcePacks.add(packId);
        }
    }

    private static List<DataKey> resolve(TagKey key, Map<TagKey, TagAccumulator> tags,
            Map<TagKey, List<DataKey>> cache, Set<TagKey> visiting) {
        List<DataKey> cached = cache.get(key);
        if (cached != null) {
            return cached;
        }
        TagAccumulator acc = tags.get(key);
        if (acc == null) {
            return List.of();
        }
        if (!visiting.add(key)) {
            return List.of();
        }
        TreeSet<DataKey> entries = new TreeSet<>(KEY_ORDER);
        entries.addAll(acc.directElements);
        for (DataKey reference : acc.references) {
            TagKey refKey = new TagKey(acc.type, reference);
            if (tags.containsKey(refKey)) {
                entries.addAll(resolve(refKey, tags, cache, visiting));
            }
        }
        visiting.remove(key);
        List<DataKey> out = List.copyOf(entries);
        cache.put(key, out);
        return out;
    }

    private record TagKey(TagType type, DataKey id) {
    }

    private static final class Snapshot {
        private final List<RecipeView> recipes;
        private final Map<DataKey, RecipeView> recipeById;
        private final List<LootTableView> lootTables;
        private final Map<DataKey, LootTableView> lootTableById;
        private final Map<TagType, Map<DataKey, TagView>> tagById;
        private final List<DataFailure> failures;

        private Snapshot(List<RecipeView> recipes, Map<DataKey, RecipeView> recipeById,
                List<LootTableView> lootTables, Map<DataKey, LootTableView> lootTableById,
                Map<TagType, Map<DataKey, TagView>> tagById, List<DataFailure> failures) {
            this.recipes = recipes;
            this.recipeById = recipeById;
            this.lootTables = lootTables;
            this.lootTableById = lootTableById;
            this.tagById = tagById;
            this.failures = failures;
        }

        private static Snapshot empty() {
            EnumMap<TagType, Map<DataKey, TagView>> emptyTags = new EnumMap<>(TagType.class);
            for (TagType type : TagType.values()) {
                emptyTags.put(type, Map.of());
            }
            return new Snapshot(List.of(), Map.of(), List.of(), Map.of(), emptyTags, List.of());
        }

        private List<TagView> tags(TagType type) {
            if (type == null) {
                return List.of();
            }
            Map<DataKey, TagView> map = tagById.get(type);
            return map == null ? List.of() : List.copyOf(map.values());
        }
    }

    // ------------------------------------------------------------------
    // Best-effort loot table projection
    // ------------------------------------------------------------------

    private static void collectLootEntries(JsonElement element, Set<DataKey> out) {
        if (element == null) {
            return;
        }
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collectLootEntrySpec(child, out);
            }
        } else {
            collectLootEntrySpec(element, out);
        }
    }

    private static void collectLootEntrySpec(JsonElement element, Set<DataKey> out) {
        if (element == null || !element.isJsonObject()) {
            return;
        }
        JsonObject object = element.getAsJsonObject();
        String type = stringField(object, "type");
        if (type != null && (type.equals("minecraft:item") || type.endsWith(":item"))) {
            String name = stringField(object, "name");
            if (name != null) {
                try {
                    out.add(DataKey.parse(name));
                } catch (IllegalArgumentException ignored) {
                    // Raw JSON stays authoritative; malformed projections are omitted.
                }
            }
        }
        if (object.has("children")) {
            collectLootEntries(object.get("children"), out);
        }
        if (object.has("entries")) {
            collectLootEntries(object.get("entries"), out);
        }
    }

    // ------------------------------------------------------------------
    // Best-effort recipe projection
    // ------------------------------------------------------------------

    private static List<String> extractIngredients(JsonObject root) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        collectIngredientField(root.get("ingredients"), out);
        collectIngredientField(root.get("ingredient"), out);
        JsonElement key = root.get("key");
        if (key != null && key.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : key.getAsJsonObject().entrySet()) {
                collectIngredientSpec(entry.getValue(), out);
            }
        }
        collectIngredientField(root.get("base"), out);
        collectIngredientField(root.get("addition"), out);
        collectIngredientField(root.get("template"), out);
        return List.copyOf(out);
    }

    private static void collectIngredientField(JsonElement element, Set<String> out) {
        if (element == null) {
            return;
        }
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collectIngredientSpec(child, out);
            }
        } else {
            collectIngredientSpec(element, out);
        }
    }

    private static void collectIngredientSpec(JsonElement element, Set<String> out) {
        if (element == null) {
            return;
        }
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            out.add(element.getAsString());
            return;
        }
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collectIngredientSpec(child, out);
            }
            return;
        }
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            String item = stringField(object, "item");
            if (item != null) {
                out.add(item);
            }
            String tag = stringField(object, "tag");
            if (tag != null) {
                out.add(tag.startsWith("#") ? tag : "#" + tag);
            }
            if (object.has("items")) {
                collectIngredientField(object.get("items"), out);
            }
        }
    }

    private static List<DataKey> extractResults(JsonObject root) {
        LinkedHashSet<DataKey> out = new LinkedHashSet<>();
        collectResultSpec(root.get("result"), out);
        collectResultSpec(root.get("results"), out);
        return List.copyOf(out);
    }

    private static void collectResultSpec(JsonElement element, Set<DataKey> out) {
        if (element == null) {
            return;
        }
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            addResult(element.getAsString(), out);
            return;
        }
        if (element.isJsonArray()) {
            for (JsonElement child : element.getAsJsonArray()) {
                collectResultSpec(child, out);
            }
            return;
        }
        if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            String id = stringField(object, "id");
            if (id == null) {
                id = stringField(object, "item");
            }
            if (id != null) {
                addResult(id, out);
            }
            if (object.has("items")) {
                collectResultSpec(object.get("items"), out);
            }
        }
    }

    private static void addResult(String raw, Set<DataKey> out) {
        try {
            out.add(DataKey.parse(raw));
        } catch (IllegalArgumentException ignored) {
            // Raw JSON stays authoritative; malformed projections are omitted.
        }
    }

    private static String stringField(JsonObject object, String name) {
        JsonElement element = object.get(name);
        if (element == null || !element.isJsonPrimitive()
                || !element.getAsJsonPrimitive().isString()) {
            return null;
        }
        return element.getAsString();
    }

    private static String safeMessage(Throwable e) {
        String message = e.getMessage();
        if (message == null || message.isBlank()) {
            message = e.getClass().getSimpleName();
        }
        return message.length() > 300 ? message.substring(0, 300) : message;
    }
}
