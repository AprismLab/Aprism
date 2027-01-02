package com.aprism.api.data;

import java.util.List;
import java.util.Objects;

/**
 * Read-only view of one recipe JSON provided by a staged Aprism mod
 * (v26.11-Alpha.3).
 *
 * <p>The loader parses every valid {@code data/<namespace>/recipe/<path>.json}
 * from staged mod packs. {@code type}, {@code resultIds} and
 * {@code ingredientIds} are best-effort projections for common vanilla recipe
 * shapes (crafting shaped/shapeless, cooking, stonecutting, smithing);
 * {@code rawJson} is the authoritative recipe document. Ingredient entries may
 * carry a leading {@code #} when they reference a tag; tag references are not
 * expanded by this view.
 *
 * @param id             recipe id derived from the file path
 * @param type           recipe type (the JSON {@code type} field)
 * @param ingredientIds  best-effort raw ingredient references in declaration order
 * @param resultIds      best-effort result item ids in declaration order
 * @param sourcePack     staged pack id that supplied the recipe (for example
 *                       {@code aprism/examplemod})
 * @param rawJson        canonical recipe JSON text
 * @author AprismLab@StarsailsClover
 */
public record RecipeView(DataKey id, String type, List<String> ingredientIds,
        List<DataKey> resultIds, String sourcePack, String rawJson) {

    public RecipeView {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(type, "type");
        ingredientIds = List.copyOf(Objects.requireNonNull(ingredientIds, "ingredientIds"));
        resultIds = List.copyOf(Objects.requireNonNull(resultIds, "resultIds"));
        sourcePack = sourcePack == null ? "" : sourcePack;
        rawJson = rawJson == null ? "" : rawJson;
    }
}
