package com.aprism.api.data;

import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Read-only query surface over the recipe, item/block tag and loot table JSON
 * provided by staged Aprism mod packs (v26.11-Alpha.3; loot tables added in
 * v26.11-Alpha.4).
 *
 * <p><strong>Scope:</strong> this view is built from the loader's staged mod
 * data packs. It does not mirror vanilla or unstaged data packs, and it does
 * not replace Minecraft's own {@code RecipeManager} / tag registries / loot
 * table registry, which remain the authority for crafting, in-game tag
 * behavior and loot execution. Because the snapshot is assembled during mod
 * loading, later {@code /reload} refreshes are not reflected here in
 * v26.11-Alpha.4.
 *
 * <p>All query methods are fail-safe: null arguments return an empty result
 * or {@code false} rather than throwing.
 *
 * @author AprismLab@StarsailsClover
 */
public interface DataQueries {

    /**
     * @return every indexed recipe from staged mod packs, sorted by id
     */
    List<RecipeView> recipes();

    /**
     * @param id recipe id
     * @return the recipe view, or empty when absent
     */
    Optional<RecipeView> recipe(DataKey id);

    /**
     * @param itemId result item id
     * @return recipes whose projected result list contains {@code itemId},
     *         sorted by id
     */
    List<RecipeView> recipesProducing(DataKey itemId);

    /**
     * @param type item or block tag registry
     * @return every tag of that type declared by staged mod packs, sorted by id
     */
    List<TagView> tags(TagType type);

    /**
     * @param type tag registry
     * @param id   tag id
     * @return the resolved tag view, or empty when absent
     */
    Optional<TagView> tag(TagType type, DataKey id);

    /**
     * Convenience accessor for the concrete entries of one tag.
     *
     * @param type  tag registry
     * @param tagId tag id
     * @return resolved element ids, or empty when the tag is absent
     */
    List<DataKey> resolvedTagEntries(TagType type, DataKey tagId);

    /**
     * @param type    tag registry
     * @param element concrete item/block id
     * @param tagId   tag id
     * @return whether the resolved tag entries contain {@code element}
     */
    boolean isInTag(TagType type, DataKey element, DataKey tagId);

    /**
     * @param type    tag registry
     * @param element concrete item/block id
     * @return ids of tags of {@code type} whose resolved entries contain
     *         {@code element}, sorted
     */
    Set<DataKey> tagsFor(TagType type, DataKey element);

    /**
     * @param itemId item id
     * @return loot tables whose projected item entries contain {@code itemId},
     *         sorted by id
     */
    List<LootTableView> lootTablesProducing(DataKey itemId);

    /**
     * @return every indexed loot table from staged mod packs, sorted by id
     */
    List<LootTableView> lootTables();

    /**
     * @param id loot table id
     * @return the loot table view, or empty when absent
     */
    Optional<LootTableView> lootTable(DataKey id);

    /**
     * @return malformed/unreadable mod data files recorded while indexing
     */
    List<DataFailure> failures();
}
