package com.aprism.loader.contentbind;

import java.util.List;
import java.util.logging.Logger;

import com.aprism.loader.registry.GameRegistries;

/**
 * Entry point for binding Aprism-native content into the live Minecraft
 * registries (v26.7-Alpha.1, reworked in v26.10-Alpha.7).
 *
 * <p>Production binding is driven by the common
 * {@code BuiltInRegistries.bootStrap()} entry hook installed in premain,
 * which runs identically on client and dedicated-server distributions while
 * vanilla registries are still writable. The old client-only
 * {@code net.minecraft.client.main.Main} hook with a fixed 3-second sleep was
 * removed in v26.10-Alpha.7: it never covered dedicated servers and was
 * superseded by the deterministic pre-freeze path.
 *
 * <p>{@link #bindNow} remains the fail-closed manual fallback used after the
 * common lifecycle when the pre-freeze hook did not run (for example in unit
 * tests or non-Minecraft embedders).
 *
 * @author BlockConnect@StarsailsClover
 */
public final class ContentBindingRunner {

    private static final Logger LOG = Logger.getLogger("aprism.contentbind");

    private ContentBindingRunner() {
    }

    /**
     * Performs the bind immediately (tests / manual fallback).
     *
     * @param gameRegistries the content registries to bind
     * @param remapProfile   whether the runtime selected a remapped profile
     * @return per-entry binding results
     */
    public static List<GameContentBindingInstaller.BindingResult> bindNow(
            GameRegistries gameRegistries, boolean remapProfile) {
        return bindNow(gameRegistries, remapProfile, null);
    }

    //GitHub@NDBlockConnect | BlockConnect@StarsailsClover
    /**
     * Performs binding with optional official-name mappings for REMAPPED
     * profiles.
     *
     * @param gameRegistries content registries
     * @param remapProfile whether the runtime selected REMAPPED
     * @param officialMappings Mojang client mappings, or null
     * @return per-entry results
     */
    public static List<GameContentBindingInstaller.BindingResult> bindNow(
            GameRegistries gameRegistries, boolean remapProfile,
            OfficialMappings officialMappings) {
        GameContentBindingInstaller installer =
                new GameContentBindingInstaller(gameRegistries);
        installer.setRemapProfile(remapProfile);
        installer.setOfficialMappings(officialMappings);
        // The installer logs the bound-count line itself (v26.8-Alpha.9:
        // removed the duplicate that printed every result line twice).
        List<GameContentBindingInstaller.BindingResult> results = installer.bindAll();
        LOG.fine("Content binding invoked directly: " + results.size() + " unit(s)");
        return results;
    }
}