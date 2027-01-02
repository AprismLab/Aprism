package com.aprism.api;

import java.util.logging.Logger;

/**
 * Context object passed to mod lifecycle methods. Provides access to the owning
 * mod container, the phase-strict event bus, the global registry, and a logger
 * scoped to the mod.
 *
 * @author BlockConnect@StarsailsClover
 */
public interface AprismContext {

    /**
     * @return the mod container that owns this context
     */
    ModContainer getMod();

    /**
     * @return the phase-strict event bus
     */
    AprismEventBus getEventBus();

    /**
     * @return the global Aprism registry
     */
    AprismRegistry getRegistry();

    /**
     * @return a logger scoped to the owning mod
     */
    Logger getLogger();

    /**
     * @return the inter-mod communication surface
     *         (Forge/NeoForge parity, v26.3-Alpha.7)
     */
    com.aprism.api.imc.InterModComms getInterModComms();

    /**
     * @return the command registration surface (Fabric parity, v26.3-Alpha.8)
     */
    default com.aprism.api.commands.CommandRegistration getCommandRegistration() {
        throw new UnsupportedOperationException(
                "getCommandRegistration not supported by this context implementation");
    }

    /**
     * @return the typed item content registry whose entries bind into the
     *         live game registries (v26.7-Alpha.1)
     */
    default com.aprism.api.registry.TypedRegistry<com.aprism.api.registry.ItemContent> getItemRegistry() {
        throw new UnsupportedOperationException(
                "getItemRegistry not supported by this context implementation");
    }

    /**
     * @return the typed block content registry whose entries bind into the
     *         live game registries (v26.7-Alpha.1)
     */
    default com.aprism.api.registry.TypedRegistry<com.aprism.api.registry.BlockContent> getBlockRegistry() {
        throw new UnsupportedOperationException(
                "getBlockRegistry not supported by this context implementation");
    }

    /**
     * @return the key-binding registry (v26.10-Alpha.5); registration is
     *         accepted during the INIT registration window
     */
    default com.aprism.api.keybinding.KeyBindingRegistry getKeyBindingRegistry() {
        throw new UnsupportedOperationException(
                "getKeyBindingRegistry not supported by this context implementation");
    }

    /**
     * @return the packet-channel registry (v26.10-Alpha.5)
     */
    default com.aprism.api.networking.NetworkRegistry getNetworkRegistry() {
        throw new UnsupportedOperationException(
                "getNetworkRegistry not supported by this context implementation");
    }

    /**
     * @return the resource-reload listener registry (v26.10-Alpha.5);
     *         registration is accepted during the INIT registration window
     */
    default com.aprism.api.resourcereload.ResourceReloadRegistry getResourceReloadRegistry() {
        throw new UnsupportedOperationException(
                "getResourceReloadRegistry not supported by this context implementation");
    }

    /**
     * Returns the typed entity content registry (v26.10-Alpha.5).
     *
     * <p><strong>Boundary:</strong> entries registered here are recorded in
     * the Aprism registry only. Live Minecraft entity-type binding is not
     * implemented in v26.10; only item and block content is bound into the
     * game registries.
     *
     * @return the typed entity content registry
     */
    default com.aprism.api.registry.TypedRegistry<com.aprism.api.registry.EntityContent>
            getEntityRegistry() {
        throw new UnsupportedOperationException(
                "getEntityRegistry not supported by this context implementation");
    }

    /**
     * Returns this mod's typed settings access (v26.10-Alpha.5). The same
     * access instance is returned on every call so change listeners survive
     * across lifecycle phases. Call {@link com.aprism.api.settings.SettingsAccess#save()}
     * to persist immediately instead of waiting for loader shutdown.
     *
     * @return the mod-scoped settings access
     */
    default com.aprism.api.settings.SettingsAccess getSettings() {
        throw new UnsupportedOperationException(
                "getSettings not supported by this context implementation");
    }

    /**
     * Returns the tick-task scheduler (v26.10-Alpha.5). Tasks run only when
     * the host drives the scheduler; callers on hosts without an attached
     * tick driver must not assume wall-clock execution.
     *
     * @return the tick-task scheduler
     */
    default com.aprism.api.scheduler.TickScheduler getTickScheduler() {
        throw new UnsupportedOperationException(
                "getTickScheduler not supported by this context implementation");
    }

    /**
     * Returns the read-only query surface over recipe, item/block tag and loot
     * table JSON shipped by staged Aprism mod packs (v26.11-Alpha.3; loot
     * tables added in v26.11-Alpha.4). The snapshot is assembled during mod
     * loading from mod-contributed data only; it does not replace Minecraft's
     * live recipe/tag/loot table registries and is not refreshed by later
     * {@code /reload} calls in this release.
     *
     * @return the data query surface
     */
    default com.aprism.api.data.DataQueries getDataQueries() {
        throw new UnsupportedOperationException(
                "getDataQueries not supported by this context implementation");
    }
}
