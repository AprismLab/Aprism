package com.aprism.api.data;

import java.util.Objects;

/**
 * One malformed or unreadable mod data file skipped while building the
 * loader-side data snapshot (v26.11-Alpha.3). Failures are diagnostic only;
 * the loader and the game continue to run.
 *
 * @param pack    staged pack id that supplied the file
 * @param path    logical data-pack path (for example
 *                {@code data/examplemod/recipe/broken.json})
 * @param message human-readable reason
 * @author AprismLab@StarsailsClover
 */
public record DataFailure(String pack, String path, String message) {

    public DataFailure {
        pack = pack == null ? "" : pack;
        path = path == null ? "" : path;
        message = Objects.requireNonNull(message, "message");
    }
}
