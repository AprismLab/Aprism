package com.aprism.loader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.api.data.DataKey;
import com.aprism.api.data.TagType;
import com.aprism.loader.resources.AprismResourcePacks;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

class DataQueriesRuntimeTest {

    @TempDir
    Path gameRoot;

    @AfterEach
    void tearDown() {
        AprismRuntime.instance().shutdown();
        AprismResourcePacks.install(List.of());
    }

    @Test
    void performLoadIndexesModDataAndPublishesReport() throws Exception {
        AprismRuntime runtime = AprismRuntime.instance();
        runtime.initialize(null, "v26.11-Alpha.4", "JE", "26.2");
        writeAjeWithData(gameRoot.resolve("mods").resolve("datamod.aje"), "datamod");

        runtime.performLoad(gameRoot, gameRoot.resolve("aprism-extensions"));

        assertTrue(runtime.getDataQueries().recipe(DataKey.parse("datamod:smoke")).isPresent());
        assertTrue(runtime.getDataQueries().isInTag(TagType.ITEM,
                DataKey.parse("aprism:smoke_ruby"), DataKey.parse("datamod:gems")));
        assertTrue(runtime.getDataQueries().isInTag(TagType.BLOCK,
                DataKey.parse("aprism:soak_block_1"), DataKey.parse("datamod:blocks")));
        assertTrue(runtime.getDataQueries().lootTable(DataKey.parse("datamod:blocks/smoke")).isPresent());
        assertEquals(List.of("datamod:blocks/smoke"),
                runtime.getDataQueries().lootTablesProducing(DataKey.parse("aprism:smoke_ruby"))
                        .stream().map(t -> t.id().combined()).toList());
        Path report = gameRoot.resolve("aprism-data.json");
        assertTrue(Files.exists(report));
        JsonObject doc = JsonParser.parseString(Files.readString(report, StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals("aprism.data/v1", doc.get("schemaVersion").getAsString());
        assertEquals("v26.11-Alpha.4", doc.get("aprismVersion").getAsString());
        assertEquals(1, doc.getAsJsonObject("summary").get("recipes").getAsInt());
        assertEquals(1, doc.getAsJsonObject("summary").get("itemTags").getAsInt());
        assertEquals(1, doc.getAsJsonObject("summary").get("blockTags").getAsInt());
        assertEquals(1, doc.getAsJsonObject("summary").get("lootTables").getAsInt());
        JsonObject loot = doc.getAsJsonArray("lootTables").get(0).getAsJsonObject();
        assertEquals("datamod:blocks/smoke", loot.get("id").getAsString());
        assertEquals("minecraft:block", loot.get("type").getAsString());
        assertEquals("aprism:smoke_ruby", loot.getAsJsonArray("items").get(0).getAsString());

        runtime.shutdown();
        runtime.initialize(null, "v26.11-Alpha.4", "JE", "26.2");
        assertTrue(runtime.getDataQueries().recipes().isEmpty());
        assertTrue(runtime.getDataQueries().lootTables().isEmpty());
        assertFalse(runtime.getDataQueries().isInTag(TagType.ITEM,
                DataKey.parse("aprism:smoke_ruby"), DataKey.parse("datamod:gems")));
    }

    private static void writeAjeWithData(Path aje, String id) throws IOException {
        Files.createDirectories(aje.getParent());
        String manifest = """
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "1.0.0",
                  "displayName": "%s",
                  "description": "data test",
                  "environment": "*",
                  "entrypoints": {},
                  "mixins": [],
                  "depends": {},
                  "platforms": {},
                  "accessWidener": null,
                  "provides": [],
                  "custom": {}
                }
                """.formatted(id, id);
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(aje))) {
            zipEntry(zos, "aprism.manifest.json", manifest);
            zipEntry(zos, "data/datamod/recipe/smoke.json", """
                    {"type":"minecraft:crafting_shapeless","ingredients":["minecraft:cobblestone"],
                     "result":{"id":"aprism:smoke_ruby","count":1}}
                    """);
            zipEntry(zos, "data/datamod/tags/item/gems.json",
                    "{\"values\":[\"aprism:smoke_ruby\"]}");
            zipEntry(zos, "data/datamod/tags/block/blocks.json",
                    "{\"values\":[\"aprism:soak_block_1\"]}");
            zipEntry(zos, "data/datamod/loot_table/blocks/smoke.json", """
                    {"type":"minecraft:block","pools":[{"rolls":1.0,"entries":[
                      {"type":"minecraft:item","name":"aprism:smoke_ruby"}]}],
                     "random_sequence":"datamod:blocks/smoke"}
                    """);
        }
    }

    private static void zipEntry(ZipOutputStream zos, String name, String content)
            throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }
}
