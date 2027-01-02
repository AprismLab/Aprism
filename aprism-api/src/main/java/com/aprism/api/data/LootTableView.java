package com.aprism.api.data;

import java.util.List;
import java.util.Objects;

/**
 * Read-only view of one loot table JSON provided by a staged Aprism mod
 * (v26.11-Alpha.4).
 *
 * <p>The loader parses every valid {@code data/<namespace>/loot_table/<path>.json}
 * from staged mod packs. {@code type}, {@code randomSequence}, {@code poolCount}
 * and {@code itemIds} are best-effort projections for diagnostics and simple
 * queries; {@code rawJson} is the authoritative loot table document. Item
 * entries are collected recursively from vanilla-shaped entry containers such
 * as {@code alternatives}, {@code group} and {@code sequence}; tag entries and
 * dynamic entries are not expanded into concrete item ids.
 *
 * @param id             loot table id derived from the file path
 * @param type           loot table type (the JSON {@code type} field, for
 *                       example {@code minecraft:block} or
 *                       {@code minecraft:entity})
 * @param randomSequence optional JSON {@code random_sequence} value, or an
 *                       empty string when absent
 * @param poolCount      number of entries in the JSON {@code pools} array (0
 *                       when absent)
 * @param itemIds        best-effort item ids found in item entries, in
 *                       declaration order
 * @param sourcePack     staged pack id that supplied the loot table (for
 *                       example {@code aprism/examplemod})
 * @param rawJson        canonical loot table JSON text
 * @author AprismLab@StarsailsClover
 */
public record LootTableView(DataKey id, String type, String randomSequence,
        int poolCount, List<DataKey> itemIds, String sourcePack, String rawJson) {

    public LootTableView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        randomSequence = randomSequence == null ? "" : randomSequence;
        if (poolCount < 0) {
            throw new IllegalArgumentException("poolCount must not be negative");
        }
        itemIds = List.copyOf(Objects.requireNonNull(itemIds, "itemIds"));
        sourcePack = sourcePack == null ? "" : sourcePack;
        rawJson = rawJson == null ? "" : rawJson;
    }
}
