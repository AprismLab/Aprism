package com.aprism.loader.resources;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.api.ModContainer;

class AprismResourcePacksTest {

    @AfterEach
    void cleanUp() {
        AprismResourcePacks.resetForTests();
    }

    @Test
    void installStagesOnlyModsWithResources(@TempDir Path dir) throws IOException {
        Path withResources = dir.resolve("demo");
        Files.createDirectories(withResources.resolve("assets/demo/lang"));
        Files.writeString(withResources.resolve("assets/demo/lang/en_us.json"), "{}");

        Path withoutResources = dir.resolve("plain");
        Files.createDirectories(withoutResources);

        int staged = AprismResourcePacks.install(List.of(
                new StubModContainer("demo", withResources),
                new StubModContainer("plain", withoutResources),
                new StubModContainer("missing", dir.resolve("does-not-exist"))));

        assertEquals(1, staged);
        List<AprismResourcePacks.PackSummary> summaries = AprismResourcePacks.stagedSummaries();
        assertEquals(1, summaries.size());
        AprismResourcePacks.PackSummary summary = summaries.get(0);
        assertEquals("aprism/demo", summary.id());
        assertEquals("demo", summary.modId());
        assertEquals(1, summary.client());
        assertEquals(0, summary.data());
        assertEquals(Set.of("demo"), summary.clientNamespaces());
        assertTrue(summary.dataNamespaces().isEmpty());
    }

    @Test
    void withRepositorySourceIsNoOpWhenNoMinecraftTypesOrPacks(@TempDir Path dir) throws IOException {
        Set<Object> original = Set.of("existing-source");
        assertSame(original, AprismResourcePacks.withRepositorySource(original));

        Path demo = dir.resolve("demo");
        Files.createDirectories(demo.resolve("data/demo/recipe"));
        Files.writeString(demo.resolve("data/demo/recipe/x.json"), "{}");
        AprismResourcePacks.install(List.of(new StubModContainer("demo", demo)));

        // Unit tests run without Minecraft on the classpath, so the reflection
        // bridge must fail closed and leave the original source set untouched.
        assertSame(original, AprismResourcePacks.withRepositorySource(original));
        assertEquals(1, AprismResourcePacks.stagedSummaries().size());
    }

    @Test
    void reinstallReplacesPreviousSnapshot(@TempDir Path dir) throws IOException {
        Path one = dir.resolve("one");
        Files.createDirectories(one.resolve("assets/one/textures"));
        Files.writeString(one.resolve("assets/one/textures/x.png"), "x");
        Path two = dir.resolve("two");
        Files.createDirectories(two.resolve("data/two/recipe"));
        Files.writeString(two.resolve("data/two/recipe/y.json"), "{}");

        assertEquals(1, AprismResourcePacks.install(List.of(new StubModContainer("one", one))));
        assertEquals("aprism/one", AprismResourcePacks.stagedSummaries().get(0).id());

        assertEquals(1, AprismResourcePacks.install(List.of(new StubModContainer("two", two))));
        assertEquals("aprism/two", AprismResourcePacks.stagedSummaries().get(0).id());
        assertEquals(0, AprismResourcePacks.install(List.of()));
        assertTrue(AprismResourcePacks.stagedSummaries().isEmpty());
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
