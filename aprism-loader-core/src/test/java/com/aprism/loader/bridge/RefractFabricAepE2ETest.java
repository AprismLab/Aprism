package com.aprism.loader.bridge;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.condition.EnabledIf;

import com.aprism.api.AprismPhase;
import com.aprism.api.gameevent.GameTickEvent;
import com.aprism.api.networking.NetworkDirection;
import com.aprism.api.networking.NetworkPacket;
import com.aprism.api.networking.PacketChannel;
import com.aprism.api.registry.ResourceKey;
import com.aprism.loader.AprismRuntime;
import com.aprism.loader.testmods.FabricRecordingMod;

/**
 * Cross-repository end-to-end test: loads the {@code Fabric-Support.aep}
 * produced by the AprismRefract {@code fabric} branch (a sibling repository
 * build artifact) through the real Aprism runtime, then loads a genuine
 * Fabric-style mod from {@code fabric-mods/}.
 *
 * <p>This proves the Refract -> Aprism integration loop: the extension jar
 * bundled in the Refract-built {@code .aep} is extracted by Aprism's
 * {@code ExtensionLoader} into the classloader, its entrypoint
 * ({@code com.aprism.refract.fabric.FabricSupportExtension}) registers
 * {@code fabric-mods/}, and a Fabric mod is then discovered and its
 * {@code onInitialize} entrypoint invoked through the Fabric bridge.
 *
 * <p>The test is skipped when the Refract build artifact is absent (the test
 * compiles against the Aprism repo alone); run {@code ./gradlew packageAep}
 * in the AprismRefract fabric branch first.
 *
 * @author BlockConnect@StarsailsClover
 */
class RefractFabricAepE2ETest {

    /**
     * Resolves the Refract-built Fabric-Support .aep produced by whichever
     * Fabric branch checkout is adjacent to this repo. The artifact name
     * carries the manifest loaderRange and can change between lines, so the
     * test matches by prefix/suffix instead of pinning one stale range.
     *
     * @return the newest matching MC 26.2 Fabric-Support .aep, or null when absent
     */
    static Path resolveRefractAep() {
        for (String checkout : new String[] {"AprismRefract", "AprismRefract-fabric"}) {
            Path dir = Paths.get("..", "..", checkout, "build", "aprism");
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (var stream = Files.list(dir)) {
                Path found = stream
                        .filter(Files::isRegularFile)
                        .filter(p -> {
                            String name = p.getFileName().toString();
                            return name.startsWith("Fabric-Support-")
                                    && name.endsWith("-JE-26.2.aep");
                        })
                        .sorted()
                        .findFirst()
                        .orElse(null);
                if (found != null) {
                    return found;
                }
            } catch (IOException e) {
                // try next checkout
            }
        }
        return null;
    }

    /**
     * @return whether the Refract build artifact exists (enables the test)
     */
    static boolean refractAepPresent() {
        return resolveRefractAep() != null;
    }

    private static final String FABRIC_MOD_CLASS =
            "com.aprism.loader.testmods.FabricRecordingMod";

    @TempDir
    Path gameRoot;

    @BeforeEach
    void setUp() {
        FabricRecordingMod.resetGlobal();
    }

    @AfterEach
    void tearDown() {
        AprismRuntime.instance().shutdown();
    }

    @Test
    @EnabledIf("refractAepPresent")
    void refractBuiltAepRegistersFabricFolderAndInvokesMod() throws Exception {
        // Phase 1: install the Refract-built Fabric-Support.aep
        Path extDir = gameRoot.resolve("aprism-extensions");
        Files.createDirectories(extDir);
        Path aep = resolveRefractAep();
        assertThat(aep).as("Refract Fabric-Support .aep").isNotNull();
        Files.copy(aep, extDir.resolve("Fabric-Support.aep"),
                StandardCopyOption.REPLACE_EXISTING);

        // Phase 2: a genuine Fabric-style mod in fabric-mods/
        writeFabricModJar(gameRoot.resolve("fabric-mods/fabricmod.jar"), "fabricmod");

        AprismRuntime runtime = AprismRuntime.instance();
        runtime.initialize(null, "26.0.0", "JE", "26.2");
        runtime.performLoad(gameRoot, gameRoot.resolve("aprism-extensions"));

        // The Refract extension registered the Fabric loader folder
        assertThat(runtime.getLoaderFolders()).containsEntry("Fa", "fabric-mods");
        // The extension entrypoint was instantiated (from the Refract-bundled jar)
        assertThat(runtime.getExtension("fabric-support")).isNotNull();

        // The Fabric mod was discovered and its INIT entrypoint invoked
        assertThat(runtime.getMods()).hasSize(1);
        runtime.invokeEntrypoints(AprismPhase.INIT);
        assertThat(FabricRecordingMod.getGlobalCalls()).contains("main");
    }

    @Test
    @EnabledIf("refractAepPresent")
    void refractBuiltAepCoverageBridgeMutatesLiveRuntime() throws Exception {
        Path extDir = gameRoot.resolve("aprism-extensions");
        Files.createDirectories(extDir);
        Files.copy(resolveRefractAep(), extDir.resolve("Fabric-Support.aep"),
                StandardCopyOption.REPLACE_EXISTING);
        writeFabricModJar(gameRoot.resolve("fabric-mods/fabricmod.jar"), "fabricmod");

        AprismRuntime runtime = AprismRuntime.instance();
        runtime.initialize(null, "26.0.0", "JE", "26.2");
        runtime.performLoad(gameRoot, gameRoot.resolve("aprism-extensions"));
        runtime.invokeEntrypoints(AprismPhase.INIT);

        ClassLoader aepLoader = runtime.getExtension("fabric-support")
                .getInstance().getClass().getClassLoader();
        Class<?> bridge = aepLoader.loadClass(
                "com.aprism.refract.fabric.FabricCoverageBridge");
        Method registerCommand = bridge.getMethod("registerCommand",
                String.class, String.class, Object.class);
        Method registerKeyBinding = bridge.getMethod("registerKeyBinding",
                String.class, String.class, int.class);
        Method registerItem = bridge.getMethod("registerItem",
                String.class, String.class, int.class);
        Method registerBlock = bridge.getMethod("registerBlock",
                String.class, String.class, float.class, float.class, int.class);
        Method registerPayload = bridge.getMethod("registerPayloadChannel",
                String.class, String.class,
                aepLoader.loadClass("com.aprism.api.networking.NetworkListener"));
        Method registerReload = bridge.getMethod("registerResourceReloadListener",
                aepLoader.loadClass("com.aprism.api.resourcereload.ResourceReloadListener"));
        Class<?> eventListenerType = aepLoader.loadClass(
                "com.aprism.api.AprismEventListener");
        Method registerEvent = bridge.getMethod("registerEventListener",
                Class.class, eventListenerType);

        assertReportClean(registerCommand.invoke(null,
                "e2eprobe", "E2E probe command", (Runnable) () -> { }));
        assertThat(runtime.getCommandRegistration().registeredCommands())
                .extracting(c -> c.name()).contains("e2eprobe");

        assertReportClean(registerKeyBinding.invoke(null,
                "key.e2eprobe.activate", "E2E Probe", 75));
        assertThat(runtime.getKeyBindingRegistry().registeredKeyBindings())
                .extracting(k -> k.id()).contains("key.e2eprobe.activate");

        assertReportClean(registerItem.invoke(null, "e2eprobe", "ruby", 16));
        assertReportClean(registerBlock.invoke(null,
                "e2eprobe", "ore", 3.0f, 3.0f, 4));
        assertThat(runtime.getGameRegistries().items()
                .contains(new ResourceKey("e2eprobe", "ruby"))).isTrue();
        assertThat(runtime.getGameRegistries().blocks()
                .contains(new ResourceKey("e2eprobe", "ore"))).isTrue();

        AtomicInteger packets = new AtomicInteger();
        Object networkListener = Proxy.newProxyInstance(aepLoader,
                new Class<?>[] { aepLoader.loadClass(
                        "com.aprism.api.networking.NetworkListener") },
                (proxy, method, args) -> {
                    if ("onPacket".equals(method.getName())) {
                        packets.incrementAndGet();
                    }
                    return null;
                });
        assertReportClean(registerPayload.invoke(null,
                "e2eprobe:sync", "e2e payload", networkListener));
        assertThat(runtime.getNetworking().isChannelRegistered("e2eprobe:sync"))
                .isTrue();
        runtime.getNetworking().deliver(
                NetworkPacket.empty(PacketChannel.of("e2eprobe:sync")),
                NetworkDirection.CLIENT_TO_SERVER);
        assertThat(packets).hasValue(1);

        AtomicInteger ticks = new AtomicInteger();
        Object eventListener = Proxy.newProxyInstance(aepLoader,
                new Class<?>[] { eventListenerType },
                (proxy, method, args) -> {
                    if ("onEvent".equals(method.getName())) {
                        ticks.incrementAndGet();
                    }
                    return null;
                });
        assertReportClean(registerEvent.invoke(null,
                GameTickEvent.class, eventListener));
        runtime.getEventBus().post(new GameTickEvent(GameTickEvent.Stage.END, 0));
        assertThat(ticks).hasValue(1);

        AtomicInteger reloads = new AtomicInteger();
        Class<?> reloadListenerType = aepLoader.loadClass(
                "com.aprism.api.resourcereload.ResourceReloadListener");
        Object reloadListener = Proxy.newProxyInstance(aepLoader,
                new Class<?>[] { reloadListenerType },
                (proxy, method, args) -> {
                    if ("onResourceReload".equals(method.getName())) {
                        reloads.incrementAndGet();
                    }
                    return null;
                });
        assertReportClean(registerReload.invoke(null, reloadListener));
        runtime.getResourceReloadRegistry().fireReload();
        assertThat(reloads).hasValue(1);
    }

    private static void assertReportClean(Object report) throws Exception {
        assertThat(report).isNotNull();
        Method clean = report.getClass().getMethod("clean");
        assertThat(clean.invoke(report)).as("AdapterReport clean").isEqualTo(true);
    }

    private static void writeFabricModJar(Path jarFile, String id) throws IOException {
        Files.createDirectories(jarFile.getParent());
        String fabricJson = """
                {
                  "schemaVersion": 1,
                  "id": "%s",
                  "version": "1.0.0",
                  "name": "%s",
                  "environment": "*",
                  "entrypoints": {"main": ["%s"]}
                }
                """.formatted(id, id, FABRIC_MOD_CLASS);

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(jarFile))) {
            zos.putNextEntry(new ZipEntry("fabric.mod.json"));
            zos.write(fabricJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }
}
