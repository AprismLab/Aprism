package com.aprism.api.data;

import java.util.Objects;

import com.aprism.api.registry.ResourceKey;

/**
 * A Minecraft resource identifier used by data-pack queries (v26.11-Alpha.3):
 * a lowercase namespace and a path that may contain {@code /} subdirectories,
 * dots, dashes and underscores (for example {@code examplemod:smoke_ruby} or
 * {@code mymod:group/recipe_name}).
 *
 * <p>Unlike {@link ResourceKey} (which validates single-segment content keys),
 * {@code DataKey} accepts the full Minecraft resource-location path grammar so
 * recipes and tags stored in subdirectories can be queried.
 *
 * @param namespace the resource namespace
 * @param path      the resource path
 * @author AprismLab@StarsailsClover
 */
public record DataKey(String namespace, String path) {

    private static final String SEGMENT_PATTERN = "[a-z0-9_.-]+";

    public DataKey {
        Objects.requireNonNull(namespace, "namespace");
        Objects.requireNonNull(path, "path");
        if (!namespace.matches(SEGMENT_PATTERN)) {
            throw new IllegalArgumentException("invalid data namespace: " + namespace);
        }
        if (path.isEmpty() || path.startsWith("/") || path.endsWith("/")) {
            throw new IllegalArgumentException("invalid data path: " + path);
        }
        for (String segment : path.split("/", -1)) {
            if (!segment.matches(SEGMENT_PATTERN)) {
                throw new IllegalArgumentException("invalid data path: " + path);
            }
        }
    }

    /**
     * Parses a {@code namespace:path} identifier.
     *
     * @param combined the combined identifier
     * @return the parsed key
     * @throws IllegalArgumentException when the format or segments are invalid
     */
    public static DataKey parse(String combined) {
        Objects.requireNonNull(combined, "combined");
        int colon = combined.indexOf(':');
        if (colon <= 0 || colon == combined.length() - 1) {
            throw new IllegalArgumentException("expected namespace:path, got: " + combined);
        }
        return new DataKey(combined.substring(0, colon), combined.substring(colon + 1));
    }

    /**
     * Converts an Aprism content key into a data key.
     *
     * @param key the content key
     * @return the equivalent data key
     */
    public static DataKey from(ResourceKey key) {
        Objects.requireNonNull(key, "key");
        return new DataKey(key.namespace(), key.name());
    }

    /**
     * @return the combined {@code namespace:path} form
     */
    public String combined() {
        return namespace + ":" + path;
    }
}
