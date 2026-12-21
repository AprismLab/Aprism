package com.aprism.loader;

import com.aprism.api.commands.CommandRegistration;
import com.aprism.api.keybinding.KeyBindingRegistry;
import com.aprism.api.networking.NetworkRegistry;
import com.aprism.api.registry.BlockContent;
import com.aprism.api.registry.EntityContent;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.TypedRegistry;
import com.aprism.api.resourcereload.ResourceReloadRegistry;

/**
 * Loader-owned services shared with extensions through
 * {@code ExtensionContext} (v26.10-Alpha.1). Loader-support extensions use
 * these to map a foreign loader's registration/event/network surfaces onto
 * Aprism's parity services without reflecting into runtime internals.
 *
 * @param commands live command registration window
 * @param keyBindings live key-binding registration window
 * @param networking live packet-channel registry
 * @param resourceReload live resource-reload listener registry
 * @param itemRegistry typed item content registry
 * @param blockRegistry typed block content registry
 * @param entityRegistry typed entity content registry
 * @author BlockConnect@StarsailsClover
 */
public record ExtensionHostServices(
        CommandRegistration commands,
        KeyBindingRegistry keyBindings,
        NetworkRegistry networking,
        ResourceReloadRegistry resourceReload,
        TypedRegistry<ItemContent> itemRegistry,
        TypedRegistry<BlockContent> blockRegistry,
        TypedRegistry<EntityContent> entityRegistry) {
    //GitHub@AprismLab | AprismLab@StarsailsClover
}