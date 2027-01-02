package com.aprism.api.data;

import java.util.List;
import java.util.Objects;

/**
 * Read-only resolved view of one item or block tag assembled from staged mod
 * data packs (v26.11-Alpha.3).
 *
 * <p>Multiple declarations of the same tag id are merged in staged pack order;
 * a declaration with {@code "replace": true} clears previously accumulated
 * values before adding its own. {@code entries} contains concrete element ids
 * reachable from this tag, including values pulled in through tag references
 * that are themselves declared by staged mod packs. References to tags that
 * exist only in vanilla or in unstaged packs cannot be expanded by this
 * loader-side view and are kept in {@code references} / {@code rawValues};
 * they are not treated as failures.
 *
 * @param type         item or block tag registry
 * @param id           tag id derived from the file path
 * @param rawValues    merged direct values as written ({@code "ns:path"} or
 *                     {@code "#ns:tag"}), with replaced values dropped
 * @param entries      resolved concrete element ids supplied by staged mod data
 * @param references   direct tag references found in {@code rawValues}
 * @param sourcePacks  staged pack ids that declared this tag, in merge order
 * @author AprismLab@StarsailsClover
 */
public record TagView(TagType type, DataKey id, List<String> rawValues,
        List<DataKey> entries, List<DataKey> references, List<String> sourcePacks) {

    public TagView {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
        rawValues = List.copyOf(Objects.requireNonNull(rawValues, "rawValues"));
        entries = List.copyOf(Objects.requireNonNull(entries, "entries"));
        references = List.copyOf(Objects.requireNonNull(references, "references"));
        sourcePacks = List.copyOf(Objects.requireNonNull(sourcePacks, "sourcePacks"));
    }
}
