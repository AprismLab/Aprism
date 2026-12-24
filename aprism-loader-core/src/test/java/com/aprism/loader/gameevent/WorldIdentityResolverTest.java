package com.aprism.loader.gameevent;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link WorldIdentityResolver} (v26.10-Alpha.7).
 *
 * @author AprismLab@StarsailsClover
 */
class WorldIdentityResolverTest {

    static class FakeMinecraftServer {
        private final Object overworld;

        FakeMinecraftServer(Object overworld) {
            this.overworld = overworld;
        }

        public Object overworld() {
            return overworld;
        }
    }

    static final class FakeLevel {
        private final Object dimension;

        FakeLevel(Object dimension) {
            this.dimension = dimension;
        }

        public Object dimension() {
            return dimension;
        }
    }

    static final class FakeKey {
        private final String id;

        FakeKey(String id) {
            this.id = id;
        }

        public Object identifier() {
            return id;
        }
    }

    @AfterEach
    void tearDown() {
        WorldIdentityResolver.reset();
    }

    @Test
    void serverWorldIdUsesOverworldDimensionIdentifier() {
        Object server = new FakeMinecraftServer(
                new FakeLevel(new FakeKey("minecraft:overworld")));

        assertThat(WorldIdentityResolver.serverWorldId(server))
                .isEqualTo("minecraft:overworld");
    }

    @Test
    void serverWorldIdFallsBackToLevelNameWhenOverworldUnavailable() {
        Object server = new FakeMinecraftServer(null) {
            public Object getWorldData() {
                return new FakeWorldData();
            }
        };

        assertThat(WorldIdentityResolver.serverWorldId(server)).isEqualTo("world");
    }

    static final class FakeWorldData {
        public String getLevelName() {
            return "world";
        }
    }

    @Test
    void loadRemembersWorldIdForUnload() {
        Object server = new FakeMinecraftServer(
                new FakeLevel(new FakeKey("minecraft:the_nether")));

        assertThat(WorldIdentityResolver.onWorldLoad(server))
                .isEqualTo("minecraft:the_nether");
        assertThat(WorldIdentityResolver.onWorldUnload(server))
                .isEqualTo("minecraft:the_nether");
    }

    @Test
    void missingRuntimeClassesFailSafeToEmptyString() {
        assertThat(WorldIdentityResolver.resolve(null)).isEmpty();
        assertThat(WorldIdentityResolver.serverWorldId(null)).isEmpty();
        assertThat(WorldIdentityResolver.clientWorldId(null)).isEmpty();
    }
}