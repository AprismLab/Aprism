package com.aprism.loader.fabric;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.aprism.loader.ModDiscoverer;

/**
 * Tests for the Fabric Loader 0.19/0.20 compatibility profile and its
 * fail-closed selection (v26.10-Alpha.1).
 *
 * @author BlockConnect@StarsailsClover
 */
@SuppressWarnings("deprecation")
class FabricLoaderSupportTest {

    @AfterEach
    void clearProperty() {
        System.clearProperty(FabricLoaderSupport.VERSION_PROPERTY);
    }

    @Test
    void defaultsTo0201WhenUnconfigured() {
        FabricLoaderSupport.Profile profile = FabricLoaderSupport.resolve(null);
        assertThat(profile.version()).isEqualTo("0.20.1");
        assertThat(profile.line()).isEqualTo(FabricLoaderSupport.MinorLine.V0_20);
        assertThat(FabricLoaderSupport.currentVersion()).isEqualTo("0.20.1");
        assertThat(ModDiscoverer.FABRIC_LOADER_VERSION)
                .isEqualTo(FabricLoaderSupport.DEFAULT_VERSION);
    }

    @Test
    void accepts019And020Lines() {
        FabricLoaderSupport.Profile oldLine = FabricLoaderSupport.resolve("0.19.3");
        assertThat(oldLine.line()).isEqualTo(FabricLoaderSupport.MinorLine.V0_19);
        assertThat(oldLine.version()).isEqualTo("0.19.3");

        FabricLoaderSupport.Profile newLine = FabricLoaderSupport.resolve("0.20.1");
        assertThat(newLine.line()).isEqualTo(FabricLoaderSupport.MinorLine.V0_20);
        assertThat(FabricLoaderSupport.isSupported("0.20.0-rc.1")).isTrue();
        assertThat(FabricLoaderSupport.isSupported("0.19")).isTrue();
    }

    @Test
    void currentVersionFollowsSystemProperty() {
        System.setProperty(FabricLoaderSupport.VERSION_PROPERTY, "0.19.3");
        assertThat(FabricLoaderSupport.currentVersion()).isEqualTo("0.19.3");
        System.setProperty(FabricLoaderSupport.VERSION_PROPERTY, "0.20.1");
        assertThat(FabricLoaderSupport.currentVersion()).isEqualTo("0.20.1");
    }

    @Test
    void rejectsUnsupportedLinesAndMalformedVersions() {
        assertThat(FabricLoaderSupport.isSupported("0.18.9")).isFalse();
        assertThat(FabricLoaderSupport.isSupported("0.21.0")).isFalse();
        assertThat(FabricLoaderSupport.isSupported("1.0.0")).isFalse();
        assertThat(FabricLoaderSupport.isSupported("not-a-version")).isFalse();
        assertThatThrownBy(() -> FabricLoaderSupport.resolve("0.18.9"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("unsupported");

        System.setProperty(FabricLoaderSupport.VERSION_PROPERTY, "0.21.0");
        assertThatThrownBy(FabricLoaderSupport::currentVersion)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(FabricLoaderSupport.VERSION_PROPERTY);
    }
}