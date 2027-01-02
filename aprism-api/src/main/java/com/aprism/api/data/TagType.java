package com.aprism.api.data;

/**
 * The two Minecraft data-pack tag registries queried by
 * {@link DataQueries} (v26.11-Alpha.3). Each type maps to
 * {@code data/<namespace>/tags/<folder>/*.json}.
 *
 * @author AprismLab@StarsailsClover
 */
public enum TagType {
    /** Item tags stored under {@code tags/item}. */
    ITEM("item"),
    /** Block tags stored under {@code tags/block}. */
    BLOCK("block");

    private final String folder;

    TagType(String folder) {
        this.folder = folder;
    }

    /**
     * @return the tag folder name ({@code item} or {@code block})
     */
    public String folder() {
        return folder;
    }

    /**
     * @return the path prefix below {@code data/<namespace>/} ({@code tags/item}
     *         or {@code tags/block})
     */
    public String dataDirectory() {
        return "tags/" + folder;
    }
}
