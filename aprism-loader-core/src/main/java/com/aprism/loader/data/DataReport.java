package com.aprism.loader.data;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

import com.aprism.api.data.DataFailure;
import com.aprism.api.data.DataKey;
import com.aprism.api.data.DataQueries;
import com.aprism.api.data.LootTableView;
import com.aprism.api.data.RecipeView;
import com.aprism.api.data.TagType;
import com.aprism.api.data.TagView;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

/**
 * Publishes the loader-side mod data snapshot as
 * {@code <gameRoot>/aprism-data.json} (schema {@code aprism.data/v1},
 * v26.11-Alpha.3; loot tables added in v26.11-Alpha.4). The report is
 * machine-readable evidence of what the loader indexed from staged mod packs;
 * it is advisory and fail-safe.
 *
 * @author AprismLab@StarsailsClover
 */
public final class DataReport {

    public static final String SCHEMA_VERSION = "aprism.data/v1";
    public static final String FILE_NAME = "aprism-data.json";
    private static final Logger LOG = Logger.getLogger("aprism.data");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_WARNING_DETAILS = 8;

    private DataReport() {
    }

    /**
     * Writes the report for the current query snapshot. IO or query errors are
     * logged and never escape.
     *
     * @return the report path, or {@code null} when no root is available or
     *         writing failed
     */
    public static Path publish(Path gameRoot, String aprismVersion, DataQueries queries) {
        if (gameRoot == null) {
            return null;
        }
        try {
            Map<String, Object> doc = toJsonMap(aprismVersion, queries);
            Path target = gameRoot.resolve(FILE_NAME);
            Path tmp = gameRoot.resolve(FILE_NAME + ".tmp");
            Files.createDirectories(gameRoot);
            Files.writeString(tmp, GSON.toJson(doc));
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException atomicUnsupported) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            logSummary(doc, target);
            return target;
        } catch (IOException | RuntimeException e) {
            LOG.warning("Aprism data report failed: " + e.getMessage());
            return null;
        }
    }

    static Map<String, Object> toJsonMap(String aprismVersion, DataQueries queries) {
        List<RecipeView> recipes = queries == null ? List.of() : queries.recipes();
        List<TagView> itemTags = queries == null ? List.of() : queries.tags(TagType.ITEM);
        List<TagView> blockTags = queries == null ? List.of() : queries.tags(TagType.BLOCK);
        List<LootTableView> lootTables = queries == null ? List.of() : queries.lootTables();
        List<DataFailure> failures = queries == null ? List.of() : queries.failures();

        Map<String, Object> doc = new LinkedHashMap<>();
        doc.put("schemaVersion", SCHEMA_VERSION);
        doc.put("aprismVersion", aprismVersion == null ? "" : aprismVersion);
        doc.put("generatedAt", Instant.now().toString());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("recipes", recipes.size());
        summary.put("itemTags", itemTags.size());
        summary.put("blockTags", blockTags.size());
        summary.put("totalTags", itemTags.size() + blockTags.size());
        summary.put("lootTables", lootTables.size());
        summary.put("failures", failures.size());
        doc.put("summary", summary);

        List<Map<String, Object>> recipeList = new ArrayList<>();
        for (RecipeView recipe : recipes) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", recipe.id().combined());
            item.put("type", recipe.type());
            item.put("ingredients", recipe.ingredientIds());
            item.put("results", combinedKeys(recipe.resultIds()));
            item.put("sourcePack", recipe.sourcePack());
            recipeList.add(item);
        }
        doc.put("recipes", recipeList);

        List<Map<String, Object>> tagList = new ArrayList<>();
        appendTags(tagList, itemTags);
        appendTags(tagList, blockTags);
        doc.put("tags", tagList);

        List<Map<String, Object>> lootList = new ArrayList<>();
        for (LootTableView table : lootTables) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", table.id().combined());
            item.put("type", table.type());
            item.put("randomSequence", table.randomSequence());
            item.put("poolCount", table.poolCount());
            item.put("items", combinedKeys(table.itemIds()));
            item.put("sourcePack", table.sourcePack());
            lootList.add(item);
        }
        doc.put("lootTables", lootList);

        List<Map<String, Object>> failureList = new ArrayList<>();
        for (DataFailure failure : failures) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("pack", failure.pack());
            item.put("path", failure.path());
            item.put("message", failure.message());
            failureList.add(item);
        }
        doc.put("failures", failureList);
        return doc;
    }

    private static void appendTags(List<Map<String, Object>> target, List<TagView> tags) {
        for (TagView tag : tags) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("type", tag.type().folder());
            item.put("id", tag.id().combined());
            item.put("values", tag.rawValues());
            item.put("entries", combinedKeys(tag.entries()));
            item.put("references", combinedKeys(tag.references()));
            item.put("sourcePacks", tag.sourcePacks());
            target.add(item);
        }
    }

    private static List<String> combinedKeys(List<DataKey> keys) {
        List<String> out = new ArrayList<>(keys.size());
        for (DataKey key : keys) {
            out.add(key.combined());
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    private static void logSummary(Map<String, Object> doc, Path target) {
        Map<String, Object> summary = (Map<String, Object>) doc.get("summary");
        LOG.info("Aprism data report: recipes=" + summary.get("recipes")
                + ", itemTags=" + summary.get("itemTags")
                + ", blockTags=" + summary.get("blockTags")
                + ", lootTables=" + summary.get("lootTables")
                + ", failures=" + summary.get("failures")
                + " (report=" + target + ")");
        List<Map<String, Object>> failures = (List<Map<String, Object>>) doc.get("failures");
        int count = 0;
        for (Map<String, Object> failure : failures) {
            if (count++ >= MAX_WARNING_DETAILS) {
                break;
            }
            LOG.warning("Aprism data failure: pack=" + failure.get("pack")
                    + " path=" + failure.get("path") + " reason=" + failure.get("message"));
        }
    }
}
