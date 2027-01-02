package com.aprism.loader;

import com.aprism.api.commands.CommandRegistration;
import com.aprism.api.keybinding.KeyBindingRegistry;
import com.aprism.api.networking.NetworkRegistry;
import com.aprism.api.registry.BlockContent;
import com.aprism.api.registry.EntityContent;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.TypedRegistry;
import com.aprism.api.resourcereload.ResourceReloadRegistry;
import com.aprism.api.scheduler.TickScheduler;
import com.aprism.api.settings.SettingsAccess;
import com.aprism.loader.settings.ModSettings;
import com.aprism.loader.settings.SettingsAccessImpl;
import com.aprism.loader.settings.SettingsRegistry;
import java.util.logging.Logger;

import com.aprism.api.AprismContext;
import com.aprism.api.AprismEventBus;
import com.aprism.api.AprismRegistry;
import com.aprism.api.ModContainer;
import com.aprism.api.imc.InterModComms;

/**
 * Mod-scoped {@link AprismContext} implementation. Each loaded mod receives
 * its own context instance bound to its container, the shared event bus and
 * registry, and a logger named after the mod id.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class AprismContextImpl implements AprismContext {

    private final ModContainer mod;
    private final AprismEventBus eventBus;
    private final AprismRegistry registry;
    private final Logger logger;
    private final InterModComms interModComms;
    private volatile SettingsAccess settingsAccess;

    /**
     * @param mod           the owning mod container
     * @param eventBus      the shared event bus
     * @param registry      the shared registry
     * @param interModComms the shared inter-mod communication surface
     */
    public AprismContextImpl(ModContainer mod, AprismEventBus eventBus, AprismRegistry registry,
                             InterModComms interModComms) {
        this.mod = mod;
        this.eventBus = eventBus;
        this.registry = registry;
        this.interModComms = interModComms;
        this.logger = Logger.getLogger("aprism." + mod.getId());
    }

    @Override
    public ModContainer getMod() {
        return mod;
    }

    @Override
    public AprismEventBus getEventBus() {
        return eventBus;
    }

    @Override
    public AprismRegistry getRegistry() {
        return registry;
    }

    @Override
    public Logger getLogger() {
        return logger;
    }

    @Override
    public InterModComms getInterModComms() {
        return interModComms;
    }

    @Override
    public com.aprism.api.registry.TypedRegistry<com.aprism.api.registry.ItemContent> getItemRegistry() {
        return AprismRuntime.instance().getGameRegistries().items();
    }

    @Override
    public CommandRegistration getCommandRegistration() {
        return AprismRuntime.instance().getCommandRegistration();
    }

    @Override
    public TypedRegistry<BlockContent> getBlockRegistry() {
        return AprismRuntime.instance().getGameRegistries().blocks();
    }

    @Override
    public KeyBindingRegistry getKeyBindingRegistry() {
        return AprismRuntime.instance().getKeyBindingRegistry();
    }

    @Override
    public NetworkRegistry getNetworkRegistry() {
        return AprismRuntime.instance().getNetworking();
    }

    @Override
    public ResourceReloadRegistry getResourceReloadRegistry() {
        return AprismRuntime.instance().getResourceReloadRegistry();
    }

    @Override
    public TypedRegistry<EntityContent> getEntityRegistry() {
        return AprismRuntime.instance().getGameRegistries().entities();
    }

    @Override
    public SettingsAccess getSettings() {
        SettingsAccess current = settingsAccess;
        if (current == null) {
            synchronized (this) {
                current = settingsAccess;
                if (current == null) {
                    SettingsRegistry settingsRegistry = AprismRuntime.instance().getSettings();
                    String modId = mod.getId();
                    ModSettings modSettings = settingsRegistry.get(modId);
                    if (modSettings == null) {
                        throw new IllegalStateException(
                                "No settings registered for mod '" + modId + "'");
                    }
                    current = new SettingsAccessImpl(modId, modSettings,
                            () -> settingsRegistry.persist(modId));
                    settingsAccess = current;
                }
            }
        }
        return current;
    }

    @Override
    public TickScheduler getTickScheduler() {
        return AprismRuntime.instance().getTickScheduler();
    }

    @Override
    public com.aprism.api.data.DataQueries getDataQueries() {
        return AprismRuntime.instance().getDataQueries();
    }
}
