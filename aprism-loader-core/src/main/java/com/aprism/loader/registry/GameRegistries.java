package com.aprism.loader.registry;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import com.aprism.api.registry.BlockContent;
import com.aprism.api.registry.EntityContent;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.ResourceKey;
import com.aprism.api.registry.TypedRegistry;

/**
 * Aggregate holder of the typed game-content registries (v26.3-Alpha.2, QA0
 * gap #2). Provides typed access to the block, item, and entity registries
 * so mods register content without downcasting the generic
 * {@code AprismRegistry}.
 *
 * <p>The native game binding (projecting registered content into real
 * Minecraft registries) is delegated to the platform adapter layer and is
 * not part of the loader core.
 *
 * @author BlockConnect@StarsailsClover
 */
//GitHub@AprismLab | AprismLab@StarsailsClover
public final class GameRegistries {

    private final TypedRegistryImpl<BlockContent> blocks = new TypedRegistryImpl<>();
    private final TypedRegistryImpl<ItemContent> items = new TypedRegistryImpl<>();
    private final TypedRegistryImpl<EntityContent> entities = new TypedRegistryImpl<>();
    private final Map<ResourceKey, Object> liveItems = new ConcurrentHashMap<>();
    private final Map<ResourceKey, Object> liveBlocks = new ConcurrentHashMap<>();

    /**
     * @return the typed block registry
     */
    public TypedRegistry<BlockContent> blocks() {
        return blocks;
    }

    /**
     * @return the typed item registry
     */
    public TypedRegistry<ItemContent> items() {
        return items;
    }

    /**
     * @return the typed entity registry
     */
    public TypedRegistry<EntityContent> entities() {
        return entities;
    }

    /**
     * Records an actual live item instance constructed by a loader-support
     * extension so the game content binder registers that exact object instead
     * of constructing a separate equivalent (v26.10-Alpha.5).
     *
     * @param key      the content key
     * @param instance the live item instance
     */
    public void offerLiveItem(ResourceKey key, Object instance) {
        if (key != null && instance != null) {
            liveItems.put(key, instance);
        }
    }

    /**
     * @param key the content key
     * @return the offered live item instance, if any
     */
    public Optional<Object> liveItem(ResourceKey key) {
        return key == null ? Optional.empty() : Optional.ofNullable(liveItems.get(key));
    }

    /**
     * Records an actual live block instance constructed by a loader-support
     * extension so the game content binder registers that exact object.
     *
     * @param key      the content key
     * @param instance the live block instance
     */
    public void offerLiveBlock(ResourceKey key, Object instance) {
        if (key != null && instance != null) {
            liveBlocks.put(key, instance);
        }
    }

    /**
     * @param key the content key
     * @return the offered live block instance, if any
     */
    public Optional<Object> liveBlock(ResourceKey key) {
        return key == null ? Optional.empty() : Optional.ofNullable(liveBlocks.get(key));
    }

    /**
     * Drops all registered content (runtime shutdown).
     */
    public void clear() {
        blocks.clear();
        items.clear();
        entities.clear();
        liveItems.clear();
        liveBlocks.clear();
    }
}
