package com.aprism.loader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.aprism.manifest.AprismManifest;

/**
 * Tests for the native mod context host-service surface and immediate
 * settings persistence (v26.10-Alpha.5).
 *
 * @author BlockConnect@StarsailsClover
 */
class AprismContextImplTest {

    @TempDir
    Path gameRoot;

    @BeforeEach
    void setUp() {
        AprismRuntime.instance().initialize(null, "26.10.0", "JE", "26.2");
    }

    @AfterEach
    void tearDown() {
        AprismRuntime.instance().shutdown();
    }

    private AprismManifest manifest() {
        Map<String, Object> settings = Map.of(
                "smokeGreeting", Map.of("type", "string", "default", "hello", "label", "Greeting"),
                "smokeBanner", Map.of("type", "boolean", "default", true, "label", "Banner"));
        return new AprismManifest(1, "examplemod", "1.0.0", "Example", "", "*",
                Map.of(), List.of(), Map.of(), Map.of(), null, List.of(),
                Map.of("aprism", Map.of("settings", settings)));
    }

    private AprismContextImpl contextFor(AprismManifest manifest) {
        LoadedModContainer container = new LoadedModContainer(
                manifest, gameRoot.resolve("mods/examplemod.aje"), ModDiscoverer.APRISM_NATIVE);
        AprismRuntime runtime = AprismRuntime.instance();
        return new AprismContextImpl(container, runtime.getEventBus(), runtime.getRegistry(),
                runtime.getInterModComms());
    }

    @Test
    void exposesLiveHostServices() {
        AprismContextImpl context = contextFor(manifest());
        AprismRuntime runtime = AprismRuntime.instance();

        assertThat(context.getCommandRegistration()).isSameAs(runtime.getCommandRegistration());
        assertThat(context.getKeyBindingRegistry()).isSameAs(runtime.getKeyBindingRegistry());
        assertThat(context.getNetworkRegistry()).isSameAs(runtime.getNetworking());
        assertThat(context.getResourceReloadRegistry())
                .isSameAs(runtime.getResourceReloadRegistry());
        assertThat(context.getItemRegistry()).isSameAs(runtime.getGameRegistries().items());
        assertThat(context.getBlockRegistry()).isSameAs(runtime.getGameRegistries().blocks());
        assertThat(context.getEntityRegistry()).isSameAs(runtime.getGameRegistries().entities());
        assertThat(context.getTickScheduler()).isSameAs(runtime.getTickScheduler());
        assertThat(context.getDataQueries()).isSameAs(runtime.getDataQueries());
    }

    @Test
    void settingsAccessReadsDeclarationsValidatesAndPersists() throws Exception {
        AprismManifest manifest = manifest();
        AprismRuntime runtime = AprismRuntime.instance();
        runtime.getSettings().bindStorage(gameRoot.resolve("config/aprism-settings"));
        runtime.getSettings().register(manifest);
        AprismContextImpl context = contextFor(manifest);

        var settings = context.getSettings();
        assertThat(settings).isSameAs(context.getSettings());
        assertThat(settings.getString("smokeGreeting")).isEqualTo("hello");
        assertThat(settings.getBool("smokeBanner")).isTrue();
        assertThat(settings.set("smokeBanner", false)).isTrue();
        settings.save();

        Path file = gameRoot.resolve("config/aprism-settings/examplemod.json");
        assertThat(Files.readString(file, StandardCharsets.UTF_8))
                .contains("\"smokeBanner\": false");
        assertThat(settings.set("smokeBanner", "maybe")).isFalse();
    }

    @Test
    void settingsFailsClosedWhenModIsNotRegistered() {
        AprismContextImpl context = contextFor(manifest());

        assertThatThrownBy(context::getSettings)
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No settings registered");
    }
}