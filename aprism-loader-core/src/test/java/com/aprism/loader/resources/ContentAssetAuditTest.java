package com.aprism.loader.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.api.ModContainer;
import com.aprism.api.registry.BlockContent;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.ResourceKey;
import com.aprism.loader.registry.GameRegistries;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

class ContentAssetAuditTest {

    @AfterEach
    void cleanUp() {
        AprismResourcePacks.resetForTests();
    }

    @Test
    void completeItemPassesAllChecks(@TempDir Path dir) throws IOException {
        Path mod = dir.resolve("examplemod");
        write(mod, "assets/aprism/items/smoke_ruby.json", "{}");
        write(mod, "assets/aprism/models/item/smoke_ruby.json", "{}");
        write(mod, "assets/aprism/textures/item/smoke_ruby.png", "png");
        write(mod, "assets/aprism/lang/en_us.json",
                "{\"item.aprism.smoke_ruby\":\"Smoke Ruby\"}");
        stage(mod);

        GameRegistries registries = new GameRegistries();
        registries.items().register(ResourceKey.parse("aprism:smoke_ruby"),
                new ItemContent(ResourceKey.parse("aprism:smoke_ruby"), 32));

        ContentAssetAudit.Report report = ContentAssetAudit.audit("v26.11-Alpha.2", registries);

        assertEquals("aprism.assets/v1", report.schemaVersion());
        assertEquals(1, report.items());
        assertEquals(0, report.blocks());
        assertEquals(1, report.complete());
        assertEquals(0, report.incomplete());
        ContentAssetAudit.Entry entry = report.entries().get(0);
        assertEquals("item", entry.type());
        assertEquals("aprism:smoke_ruby", entry.id());
        assertEquals("item.aprism.smoke_ruby", entry.langKey());
        assertTrue(entry.complete());
        assertTrue(entry.checks().get("item_definition"));
        assertTrue(entry.checks().get("model"));
        assertTrue(entry.checks().get("texture"));
        assertTrue(entry.checks().get("lang"));
        assertTrue(entry.missing().isEmpty());
        assertEquals("assets/aprism/items/smoke_ruby.json",
                entry.expected().get("item_definition"));
        assertEquals("assets/aprism/models/item/smoke_ruby.json", entry.expected().get("model"));
        assertEquals("assets/aprism/textures/item/smoke_ruby.png", entry.expected().get("texture"));
    }

    @Test
    void missingItemAssetsAreReportedWithoutPacks(@TempDir Path dir) {
        GameRegistries registries = new GameRegistries();
        registries.items().register(ResourceKey.parse("aprism:orphan"),
                new ItemContent(ResourceKey.parse("aprism:orphan"), 16));

        ContentAssetAudit.Report report = ContentAssetAudit.audit("v26.11-Alpha.2", registries);

        assertEquals(1, report.items());
        assertEquals(0, report.complete());
        assertEquals(1, report.incomplete());
        ContentAssetAudit.Entry entry = report.entries().get(0);
        assertFalse(entry.complete());
        assertEquals(List.of("item_definition", "model", "texture", "lang"), entry.missing());
        assertFalse(entry.checks().get("item_definition"));
        assertFalse(entry.checks().get("model"));
        assertFalse(entry.checks().get("texture"));
        assertFalse(entry.checks().get("lang"));
        assertEquals("item.aprism.orphan", entry.langKey());
    }

    @Test
    void blockConventionChecksModelTextureBlockstateAndLang(@TempDir Path dir) throws IOException {
        Path mod = dir.resolve("examplemod");
        write(mod, "assets/aprism/blockstates/stone_lamp.json", "{}");
        write(mod, "assets/aprism/models/block/stone_lamp.json", "{}");
        write(mod, "assets/aprism/textures/block/stone_lamp.png", "png");
        write(mod, "assets/aprism/lang/en_us.json",
                "{\"block.aprism.stone_lamp\":\"Stone Lamp\"}");
        stage(mod);

        GameRegistries registries = new GameRegistries();
        ResourceKey key = ResourceKey.parse("aprism:stone_lamp");
        registries.blocks().register(key, new BlockContent(key, 1.5f, 2.0f, 10));
        registries.blocks().register(ResourceKey.parse("aprism:bare_block"),
                new BlockContent(ResourceKey.parse("aprism:bare_block"), 1f, 1f, 0));

        ContentAssetAudit.Report report = ContentAssetAudit.audit("v26.11-Alpha.2", registries);

        assertEquals(2, report.blocks());
        assertEquals(1, report.complete());
        assertEquals(1, report.incomplete());
        ContentAssetAudit.Entry complete = report.entries().get(0);
        assertEquals("block", complete.type());
        assertEquals("aprism:stone_lamp", complete.id());
        assertTrue(complete.complete());
        assertTrue(complete.checks().get("blockstate"));
        assertTrue(complete.checks().get("model"));
        assertTrue(complete.checks().get("texture"));
        assertTrue(complete.checks().get("lang"));
        ContentAssetAudit.Entry bare = report.entries().get(1);
        assertEquals("block", bare.type());
        assertFalse(bare.complete());
        assertEquals(List.of("blockstate", "model", "texture", "lang"), bare.missing());
        assertEquals("block.aprism.bare_block", bare.langKey());
    }

    @Test
    void langAndAssetsCanComeFromDifferentPacks(@TempDir Path dir) throws IOException {
        Path assetsPack = dir.resolve("assets-pack");
        write(assetsPack, "assets/aprism/items/token.json", "{}");
        write(assetsPack, "assets/aprism/models/item/token.json", "{}");
        write(assetsPack, "assets/aprism/textures/item/token.png", "png");
        write(assetsPack, "assets/aprism/lang/en_us.json", "{not json");
        Path langPack = dir.resolve("lang-pack");
        write(langPack, "assets/aprism/lang/en_us.json",
                "{\"item.aprism.token\":\"Token\"}");
        assertEquals(2, AprismResourcePacks.install(List.of(
                new StubModContainer("assets_pack", assetsPack),
                new StubModContainer("lang_pack", langPack))));

        GameRegistries registries = new GameRegistries();
        registries.items().register(ResourceKey.parse("aprism:token"),
                new ItemContent(ResourceKey.parse("aprism:token"), 1));

        ContentAssetAudit.Report report = ContentAssetAudit.audit("v26.11-Alpha.2", registries);
        assertTrue(report.entries().get(0).complete());
        assertTrue(report.entries().get(0).checks().get("lang"));
    }

    @Test
    void publishWritesJsonReportAndIsFailSafe(@TempDir Path dir) throws IOException {
        Path gameRoot = dir.resolve("instance");
        GameRegistries registries = new GameRegistries();
        registries.items().register(ResourceKey.parse("aprism:orphan"),
                new ItemContent(ResourceKey.parse("aprism:orphan"), 8));

        assertNull(ContentAssetAudit.publish(null, "v26.11-Alpha.2", registries));
        Path target = ContentAssetAudit.publish(gameRoot, "v26.11-Alpha.2", registries);
        assertNotNull(target);
        assertEquals(gameRoot.resolve("aprism-assets.json"), target);
        assertTrue(Files.isRegularFile(target));

        JsonObject doc = JsonParser.parseString(Files.readString(target)).getAsJsonObject();
        assertEquals("aprism.assets/v1", doc.get("schemaVersion").getAsString());
        assertEquals("v26.11-Alpha.2", doc.get("aprismVersion").getAsString());
        JsonObject summary = doc.getAsJsonObject("summary");
        assertEquals(1, summary.get("items").getAsInt());
        assertEquals(0, summary.get("blocks").getAsInt());
        assertEquals(0, summary.get("complete").getAsInt());
        assertEquals(1, summary.get("incomplete").getAsInt());
        assertEquals(1, doc.getAsJsonArray("entries").size());
        JsonObject entry = doc.getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals("aprism:orphan", entry.get("id").getAsString());
        assertFalse(entry.get("complete").getAsBoolean());
        assertEquals(4, entry.getAsJsonArray("missing").size());
    }

    @Test
    void emptyRegistriesProduceEmptyReport() {
        ContentAssetAudit.Report report =
                ContentAssetAudit.audit("v26.11-Alpha.2", new GameRegistries());
        assertEquals(0, report.items());
        assertEquals(0, report.blocks());
        assertEquals(0, report.complete());
        assertEquals(0, report.incomplete());
        assertTrue(report.entries().isEmpty());
    }

    private static void stage(Path mod) {
        assertEquals(1, AprismResourcePacks.install(List.of(
                new StubModContainer(mod.getFileName().toString(), mod))));
    }

    private static void write(Path root, String relative, String content) throws IOException {
        Path target = root.resolve(relative);
        Files.createDirectories(target.getParent());
        Files.writeString(target, content);
    }

    private record StubModContainer(String id, Path source) implements ModContainer {
        @Override
        public String getId() {
            return id;
        }

        @Override
        public String getVersion() {
            return "1.0.0";
        }

        @Override
        public String getDisplayName() {
            return id;
        }

        @Override
        public String getDescription() {
            return "";
        }

        @Override
        public Path getSourcePath() {
            return source;
        }

        @Override
        public Object getInstance() {
            return null;
        }

        @Override
        public <T> Optional<T> getInstance(Class<T> type) {
            return Optional.empty();
        }
    }
}
