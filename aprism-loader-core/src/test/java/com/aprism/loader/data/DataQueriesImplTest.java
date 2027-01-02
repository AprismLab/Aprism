package com.aprism.loader.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.api.data.DataFailure;
import com.aprism.api.data.DataKey;
import com.aprism.api.data.LootTableView;
import com.aprism.api.data.RecipeView;
import com.aprism.api.data.TagType;
import com.aprism.api.data.TagView;
import com.aprism.loader.resources.AprismResourcePacks;
import com.aprism.loader.resources.ModResourceIndex;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

class DataQueriesImplTest {

    @Test
    void indexesRecipesAndAnswersQueries(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        write(mod, "data/mymod/recipe/smoke_ruby.json", """
                {
                  "type": "minecraft:crafting_shapeless",
                  "ingredients": ["minecraft:cobblestone"],
                  "result": {"id": "aprism:smoke_ruby", "count": 1}
                }
                """);
        write(mod, "data/mymod/recipe/group/shaped_token.json", """
                {
                  "type": "minecraft:crafting_shaped",
                  "pattern": ["AB"],
                  "key": {
                    "A": "#mymod:gems",
                    "B": {"item": "minecraft:stick"}
                  },
                  "result": {"id": "aprism:smoke_ruby", "count": 2}
                }
                """);
        write(mod, "data/mymod/recipe/cooked_ruby.json", """
                {
                  "type": "minecraft:smelting",
                  "ingredient": {"tag": "mymod:raw_materials"},
                  "result": "aprism:cooked_ruby"
                }
                """);
        write(mod, "data/mymod/recipe/custom.json", """
                {"type": "mymod:custom_machine", "secret": true}
                """);
        DataQueriesImpl queries = queries(pack(mod, "mymod"));

        assertEquals(4, queries.recipes().size());
        assertTrue(queries.failures().isEmpty());

        RecipeView smoke = queries.recipe(DataKey.parse("mymod:smoke_ruby")).orElseThrow();
        assertEquals("minecraft:crafting_shapeless", smoke.type());
        assertEquals(List.of("minecraft:cobblestone"), smoke.ingredientIds());
        assertEquals(List.of(DataKey.parse("aprism:smoke_ruby")), smoke.resultIds());
        assertEquals("aprism/mymod", smoke.sourcePack());
        assertTrue(smoke.rawJson().contains("crafting_shapeless"));

        RecipeView shaped = queries.recipe(DataKey.parse("mymod:group/shaped_token")).orElseThrow();
        assertEquals(List.of("#mymod:gems", "minecraft:stick"), shaped.ingredientIds());
        assertEquals(List.of(DataKey.parse("aprism:smoke_ruby")), shaped.resultIds());

        RecipeView cooked = queries.recipe(DataKey.parse("mymod:cooked_ruby")).orElseThrow();
        assertEquals(List.of("#mymod:raw_materials"), cooked.ingredientIds());
        assertEquals(List.of(DataKey.parse("aprism:cooked_ruby")), cooked.resultIds());

        RecipeView custom = queries.recipe(DataKey.parse("mymod:custom")).orElseThrow();
        assertEquals("mymod:custom_machine", custom.type());
        assertTrue(custom.ingredientIds().isEmpty());
        assertTrue(custom.resultIds().isEmpty());

        List<RecipeView> producing = queries.recipesProducing(DataKey.parse("aprism:smoke_ruby"));
        assertEquals(List.of("mymod:group/shaped_token", "mymod:smoke_ruby"),
                producing.stream().map(r -> r.id().combined()).toList());
        assertTrue(queries.recipesProducing(DataKey.parse("aprism:absent")).isEmpty());
        assertTrue(queries.recipe((DataKey) null).isEmpty());
        assertTrue(queries.recipesProducing(null).isEmpty());
        assertTrue(queries.tags((TagType) null).isEmpty());
        assertTrue(queries.tag(null, DataKey.parse("mymod:x")).isEmpty());
        assertFalse(queries.isInTag(null, DataKey.parse("a:b"), DataKey.parse("c:d")));
        assertTrue(queries.tagsFor(null, DataKey.parse("a:b")).isEmpty());
    }

    @Test
    void mergesTagsAcrossPacksAndHonoursReplace(@TempDir Path tmp) throws IOException {
        Path a = tmp.resolve("a");
        write(a, "data/mymod/tags/item/gems.json",
                "{\"values\":[\"aprism:smoke_ruby\",\"#mymod:base\"]}");
        Path b = tmp.resolve("b");
        write(b, "data/mymod/tags/item/gems.json",
                "{\"values\":[\"minecraft:diamond\"]}");
        DataQueriesImpl merged = queries(pack(a, "moda"), pack(b, "modb"));

        TagView gems = merged.tag(TagType.ITEM, DataKey.parse("mymod:gems")).orElseThrow();
        assertEquals(List.of("aprism:smoke_ruby", "#mymod:base", "minecraft:diamond"),
                gems.rawValues());
        assertEquals(List.of("aprism/moda", "aprism/modb"), gems.sourcePacks());
        assertTrue(merged.isInTag(TagType.ITEM, DataKey.parse("aprism:smoke_ruby"),
                DataKey.parse("mymod:gems")));
        assertTrue(merged.isInTag(TagType.ITEM, DataKey.parse("minecraft:diamond"),
                DataKey.parse("mymod:gems")));
        assertEquals(Set.of(DataKey.parse("mymod:gems")),
                merged.tagsFor(TagType.ITEM, DataKey.parse("aprism:smoke_ruby")));

        Path c = tmp.resolve("c");
        write(c, "data/mymod/tags/item/gems.json",
                "{\"replace\":true,\"values\":[\"minecraft:emerald\"]}");
        DataQueriesImpl replaced = queries(pack(a, "moda"), pack(b, "modb"), pack(c, "modc"));
        TagView afterReplace = replaced.tag(TagType.ITEM, DataKey.parse("mymod:gems")).orElseThrow();
        assertEquals(List.of("minecraft:emerald"), afterReplace.rawValues());
        assertEquals(List.of(DataKey.parse("minecraft:emerald")), afterReplace.entries());
        assertEquals(List.of("aprism/moda", "aprism/modb", "aprism/modc"),
                afterReplace.sourcePacks());
        assertFalse(replaced.isInTag(TagType.ITEM, DataKey.parse("aprism:smoke_ruby"),
                DataKey.parse("mymod:gems")));
        assertFalse(replaced.isInTag(TagType.ITEM, DataKey.parse("minecraft:diamond"),
                DataKey.parse("mymod:gems")));
    }

    @Test
    void resolvesNestedAndCyclicTagsSafely(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        write(mod, "data/mymod/tags/item/base.json",
                "{\"values\":[\"aprism:smoke_ruby\"]}");
        write(mod, "data/mymod/tags/item/derived.json",
                "{\"values\":[\"#mymod:base\",\"aprism:other\"]}");
        write(mod, "data/mymod/tags/item/external.json",
                "{\"values\":[\"#minecraft:planks\",\"aprism:x\"]}");
        write(mod, "data/mymod/tags/item/cycle_a.json",
                "{\"values\":[\"#mymod:cycle_b\",\"aprism:a\"]}");
        write(mod, "data/mymod/tags/item/cycle_b.json",
                "{\"values\":[\"#mymod:cycle_a\",\"aprism:b\"]}");
        DataQueriesImpl queries = queries(pack(mod, "mymod"));

        TagView base = queries.tag(TagType.ITEM, DataKey.parse("mymod:base")).orElseThrow();
        assertEquals(List.of(DataKey.parse("aprism:smoke_ruby")), base.entries());

        TagView derived = queries.tag(TagType.ITEM, DataKey.parse("mymod:derived")).orElseThrow();
        assertEquals(List.of(DataKey.parse("aprism:other"), DataKey.parse("aprism:smoke_ruby")),
                derived.entries());
        assertEquals(List.of(DataKey.parse("mymod:base")), derived.references());
        assertTrue(queries.tagsFor(TagType.ITEM, DataKey.parse("aprism:smoke_ruby"))
                .containsAll(Set.of(DataKey.parse("mymod:base"), DataKey.parse("mymod:derived"))));
        assertEquals(List.of(DataKey.parse("aprism:other"), DataKey.parse("aprism:smoke_ruby")),
                queries.resolvedTagEntries(TagType.ITEM, DataKey.parse("mymod:derived")));

        TagView external = queries.tag(TagType.ITEM, DataKey.parse("mymod:external")).orElseThrow();
        assertEquals(List.of(DataKey.parse("aprism:x")), external.entries());
        assertEquals(List.of(DataKey.parse("minecraft:planks")), external.references());
        assertFalse(queries.isInTag(TagType.ITEM, DataKey.parse("minecraft:oak_planks"),
                DataKey.parse("mymod:external")));

        TagView cycleA = queries.tag(TagType.ITEM, DataKey.parse("mymod:cycle_a")).orElseThrow();
        assertEquals(List.of(DataKey.parse("aprism:a"), DataKey.parse("aprism:b")),
                cycleA.entries());
        assertNotNull(queries.tag(TagType.ITEM, DataKey.parse("mymod:cycle_b")).orElse(null));
        assertTrue(queries.resolvedTagEntries(TagType.ITEM, DataKey.parse("mymod:missing")).isEmpty());
        assertTrue(queries.resolvedTagEntries(TagType.ITEM, null).isEmpty());
    }

    @Test
    void keepsItemAndBlockTagsSeparate(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        write(mod, "data/mymod/tags/item/shared.json",
                "{\"values\":[\"aprism:smoke_ruby\"]}");
        write(mod, "data/mymod/tags/block/shared.json",
                "{\"values\":[\"aprism:soak_block_1\"]}");
        DataQueriesImpl queries = queries(pack(mod, "mymod"));

        assertEquals(1, queries.tags(TagType.ITEM).size());
        assertEquals(1, queries.tags(TagType.BLOCK).size());
        assertTrue(queries.isInTag(TagType.ITEM, DataKey.parse("aprism:smoke_ruby"),
                DataKey.parse("mymod:shared")));
        assertFalse(queries.isInTag(TagType.BLOCK, DataKey.parse("aprism:smoke_ruby"),
                DataKey.parse("mymod:shared")));
        assertTrue(queries.isInTag(TagType.BLOCK, DataKey.parse("aprism:soak_block_1"),
                DataKey.parse("mymod:shared")));
        assertTrue(queries.tag(TagType.ITEM, DataKey.parse("mymod:shared")).orElseThrow()
                .type().equals(TagType.ITEM));
        assertEquals(Set.of(DataKey.parse("mymod:shared")),
                queries.tagsFor(TagType.BLOCK, DataKey.parse("aprism:soak_block_1")));
    }

    @Test
    void recordsMalformedFilesAsFailuresAndContinues(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        write(mod, "data/mymod/recipe/good.json", """
                {"type":"minecraft:crafting_shapeless","ingredients":["minecraft:stone"],
                 "result":{"id":"aprism:good"}}
                """);
        write(mod, "data/mymod/recipe/broken.json", "{not json");
        write(mod, "data/mymod/recipe/missing_type.json", "{\"result\":\"aprism:x\"}");
        write(mod, "data/mymod/recipe/array_root.json", "[]");
        write(mod, "data/mymod/tags/item/good_tag.json",
                "{\"values\":[\"aprism:good\",{\"id\":\"aprism:good2\",\"required\":false}]}");
        write(mod, "data/mymod/tags/item/no_values.json", "{\"replace\":true}");
        write(mod, "data/mymod/tags/item/bad_replace.json",
                "{\"replace\":\"yes\",\"values\":[]}");
        write(mod, "data/mymod/tags/item/bad_value.json",
                "{\"values\":[\"NOT A KEY\"]}");
        write(mod, "data/mymod/tags/block/bad_obj.json",
                "{\"values\":[{\"id\":5}]}");
        DataQueriesImpl queries = queries(pack(mod, "mymod"));

        assertEquals(1, queries.recipes().size());
        assertTrue(queries.recipe(DataKey.parse("mymod:good")).isPresent());
        assertEquals(List.of(DataKey.parse("aprism:good"), DataKey.parse("aprism:good2")),
                queries.resolvedTagEntries(TagType.ITEM, DataKey.parse("mymod:good_tag")));
        assertEquals(7, queries.failures().size());
        assertTrue(queries.failures().stream().anyMatch(f ->
                f.path().equals("data/mymod/recipe/broken.json")));
        assertTrue(queries.failures().stream().anyMatch(f ->
                f.path().equals("data/mymod/tags/item/bad_value.json")));
        assertTrue(queries.failures().stream().allMatch(f ->
                f.pack().equals("aprism/mymod") && !f.message().isBlank()));
    }

    @Test
    void rejectsOversizedJsonFile(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        String huge = "{\"type\":\"x\",\"padding\":\"" + "a".repeat(DataQueriesImpl.MAX_JSON_BYTES)
                + "\"}";
        write(mod, "data/mymod/recipe/huge.json", huge);
        DataQueriesImpl queries = queries(pack(mod, "mymod"));

        assertTrue(queries.recipes().isEmpty());
        List<DataFailure> failures = queries.failures();
        assertEquals(1, failures.size());
        assertTrue(failures.get(0).message().contains("exceeds"));
    }

    @Test
    void indexesLootTablesAndProjectsNestedItemEntries(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        write(mod, "data/mymod/loot_table/blocks/drop_block.json", """
                {
                  "type": "minecraft:block",
                  "pools": [
                    {
                      "rolls": 1.0,
                      "entries": [
                        {"type": "minecraft:item", "name": "aprism:smoke_ruby"},
                        {
                          "type": "minecraft:alternatives",
                          "children": [
                            {"type": "minecraft:item", "name": "minecraft:diamond"},
                            {
                              "type": "minecraft:group",
                              "children": [
                                {"type": "minecraft:item", "name": "aprism:smoke_ruby"},
                                {"type": "minecraft:dynamic", "name": "minecraft:contents"}
                              ]
                            }
                          ]
                        }
                      ]
                    },
                    {
                      "rolls": 2.0,
                      "entries": [
                        {"type": "minecraft:item", "name": "minecraft:emerald"}
                      ]
                    }
                  ],
                  "random_sequence": "mymod:blocks/drop_block"
                }
                """);
        write(mod, "data/mymod/loot_table/entities/group/drop_entity.json", """
                {
                  "type": "minecraft:entity",
                  "pools": [
                    {"entries": [{"type": "minecraft:item", "name": "aprism:smoke_ruby"}]}
                  ]
                }
                """);
        DataQueriesImpl queries = queries(pack(mod, "mymod"));

        assertEquals(2, queries.lootTables().size());
        assertTrue(queries.failures().isEmpty());
        assertEquals(List.of("mymod:blocks/drop_block", "mymod:entities/group/drop_entity"),
                queries.lootTables().stream().map(t -> t.id().combined()).toList());

        LootTableView block = queries.lootTable(DataKey.parse("mymod:blocks/drop_block"))
                .orElseThrow();
        assertEquals("minecraft:block", block.type());
        assertEquals("mymod:blocks/drop_block", block.randomSequence());
        assertEquals(2, block.poolCount());
        assertEquals(List.of(DataKey.parse("aprism:smoke_ruby"),
                DataKey.parse("minecraft:diamond"), DataKey.parse("minecraft:emerald")),
                block.itemIds());
        assertEquals("aprism/mymod", block.sourcePack());
        assertTrue(block.rawJson().contains("drop_block"));

        LootTableView entity = queries.lootTable(DataKey.parse("mymod:entities/group/drop_entity"))
                .orElseThrow();
        assertEquals("minecraft:entity", entity.type());
        assertEquals("", entity.randomSequence());
        assertEquals(1, entity.poolCount());
        assertEquals(List.of(DataKey.parse("aprism:smoke_ruby")), entity.itemIds());

        assertEquals(List.of("mymod:blocks/drop_block", "mymod:entities/group/drop_entity"),
                queries.lootTablesProducing(DataKey.parse("aprism:smoke_ruby")).stream()
                        .map(t -> t.id().combined()).toList());
        assertEquals(List.of("mymod:blocks/drop_block"),
                queries.lootTablesProducing(DataKey.parse("minecraft:diamond")).stream()
                        .map(t -> t.id().combined()).toList());
        assertTrue(queries.lootTablesProducing(DataKey.parse("aprism:absent")).isEmpty());
        assertTrue(queries.lootTable((DataKey) null).isEmpty());
        assertTrue(queries.lootTablesProducing(null).isEmpty());
    }

    @Test
    void recordsMalformedLootTablesAsFailuresAndContinues(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        write(mod, "data/mymod/loot_table/good.json", """
                {"type":"minecraft:block","pools":[{"entries":[
                  {"type":"minecraft:item","name":"aprism:good"}]}]}
                """);
        write(mod, "data/mymod/loot_table/broken.json", "{nope");
        write(mod, "data/mymod/loot_table/missing_type.json", "{\"pools\":[]}");
        write(mod, "data/mymod/loot_table/bad_sequence.json",
                "{\"type\":\"minecraft:block\",\"random_sequence\":5}");
        write(mod, "data/mymod/loot_table/bad_pools.json",
                "{\"type\":\"minecraft:block\",\"pools\":{}}");
        write(mod, "data/mymod/loot_table/bad_pool_entry.json",
                "{\"type\":\"minecraft:block\",\"pools\":[\"not-an-object\"]}");
        DataQueriesImpl queries = queries(pack(mod, "mymod"));

        assertEquals(1, queries.lootTables().size());
        assertTrue(queries.lootTable(DataKey.parse("mymod:good")).isPresent());
        assertEquals(5, queries.failures().size());
        assertTrue(queries.failures().stream().anyMatch(f ->
                f.path().equals("data/mymod/loot_table/broken.json")));
        assertTrue(queries.failures().stream().anyMatch(f ->
                f.path().equals("data/mymod/loot_table/missing_type.json")));
        assertTrue(queries.failures().stream().anyMatch(f ->
                f.path().equals("data/mymod/loot_table/bad_pool_entry.json")
                        && f.message().contains("loot pool")));
    }

    @Test
    void emptyAndNullSnapshotsAreSafe() {
        DataQueriesImpl queries = new DataQueriesImpl();
        assertTrue(queries.recipes().isEmpty());
        assertTrue(queries.lootTables().isEmpty());
        assertTrue(queries.failures().isEmpty());
        assertTrue(queries.lootTable((DataKey) null).isEmpty());
        assertTrue(queries.lootTablesProducing(null).isEmpty());
        assertEquals(0, queries.refreshFrom(null));
        queries.clear();
        assertEquals(0, queries.refreshFrom(List.of()));
        assertTrue(queries.recipes().isEmpty());
        assertTrue(queries.tags(TagType.BLOCK).isEmpty());
        assertTrue(queries.tagsFor(TagType.ITEM, DataKey.parse("a:b")).isEmpty());
    }

    @Test
    void dataReportPublishesJsonAndHandlesNullRoot(@TempDir Path tmp) throws IOException {
        Path mod = tmp.resolve("mymod");
        write(mod, "data/mymod/recipe/smoke.json", """
                {"type":"minecraft:crafting_shapeless","ingredients":["minecraft:cobblestone"],
                 "result":{"id":"aprism:smoke_ruby","count":1}}
                """);
        write(mod, "data/mymod/tags/item/smoke.json",
                "{\"values\":[\"aprism:smoke_ruby\"]}");
        write(mod, "data/mymod/loot_table/smoke_loot.json", """
                {"type":"minecraft:block","pools":[{"entries":[
                  {"type":"minecraft:item","name":"aprism:smoke_ruby"}]}],
                 "random_sequence":"mymod:blocks/smoke_loot"}
                """);
        write(mod, "data/mymod/recipe/broken.json", "{oops");
        DataQueriesImpl queries = queries(pack(mod, "mymod"));
        Path root = tmp.resolve("game");

        Path report = DataReport.publish(root, "v26.11-Alpha.4", queries);

        assertNotNull(report);
        assertEquals(root.resolve("aprism-data.json"), report);
        assertNull(DataReport.publish(null, "v26.11-Alpha.4", queries));
        JsonObject doc = JsonParser.parseString(Files.readString(report, StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals("aprism.data/v1", doc.get("schemaVersion").getAsString());
        assertEquals("v26.11-Alpha.4", doc.get("aprismVersion").getAsString());
        JsonObject summary = doc.getAsJsonObject("summary");
        assertEquals(1, summary.get("recipes").getAsInt());
        assertEquals(1, summary.get("itemTags").getAsInt());
        assertEquals(0, summary.get("blockTags").getAsInt());
        assertEquals(1, summary.get("lootTables").getAsInt());
        assertEquals(1, summary.get("failures").getAsInt());
        JsonObject recipe = doc.getAsJsonArray("recipes").get(0).getAsJsonObject();
        assertEquals("mymod:smoke", recipe.get("id").getAsString());
        assertEquals("minecraft:crafting_shapeless", recipe.get("type").getAsString());
        JsonArray results = recipe.getAsJsonArray("results");
        assertEquals("aprism:smoke_ruby", results.get(0).getAsString());
        assertEquals("aprism/mymod", recipe.get("sourcePack").getAsString());
        JsonObject tag = doc.getAsJsonArray("tags").get(0).getAsJsonObject();
        assertEquals("item", tag.get("type").getAsString());
        assertEquals("mymod:smoke", tag.get("id").getAsString());
        assertEquals("aprism:smoke_ruby",
                tag.getAsJsonArray("entries").get(0).getAsString());
        assertEquals("data/mymod/recipe/broken.json",
                doc.getAsJsonArray("failures").get(0).getAsJsonObject()
                        .get("path").getAsString());
        JsonObject loot = doc.getAsJsonArray("lootTables").get(0).getAsJsonObject();
        assertEquals("mymod:smoke_loot", loot.get("id").getAsString());
        assertEquals("minecraft:block", loot.get("type").getAsString());
        assertEquals("mymod:blocks/smoke_loot", loot.get("randomSequence").getAsString());
        assertEquals(1, loot.get("poolCount").getAsInt());
        assertEquals("aprism:smoke_ruby", loot.getAsJsonArray("items").get(0).getAsString());
        assertEquals("aprism/mymod", loot.get("sourcePack").getAsString());
        assertNotNull(DataReport.publish(root, "v26.11-Alpha.4", null));
    }

    private static DataQueriesImpl queries(AprismResourcePacks.StagedPack... packs) {
        DataQueriesImpl queries = new DataQueriesImpl();
        queries.refreshFrom(List.of(packs));
        return queries;
    }

    private static AprismResourcePacks.StagedPack pack(Path dir, String modId)
            throws IOException {
        ModResourceIndex index = ModResourceIndex.scan(modId, dir);
        return new AprismResourcePacks.StagedPack("aprism/" + modId, modId, modId, dir, index);
    }

    private static void write(Path root, String relative, String content) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.writeString(file, content, StandardCharsets.UTF_8);
    }
}
