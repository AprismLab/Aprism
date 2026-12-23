package com.aprism.loader.remap;

import java.util.ArrayList;
import java.util.List;

/**
 * Composes multiple remappers for a mod class that may reference either
 * Mojang official names or Intermediary names.
 *
 * <p>Class names and descriptors are composed sequentially. Member lookups try
 * each remapper with the original owner/name/descriptor and return the first
 * mapping that actually changes the name, so an unmapped official member does
 * not hide a valid Intermediary mapping.
 */
//GitHub@AprismLab | AprismLab@StarsailsClover
public final class FallbackRemapper implements Remapper {

    private final List<Remapper> remappers;

    public FallbackRemapper(Remapper... remappers) {
        List<Remapper> ordered = new ArrayList<>();
        if (remappers != null) {
            for (Remapper remapper : remappers) {
                if (remapper != null) {
                    ordered.add(remapper);
                }
            }
        }
        this.remappers = List.copyOf(ordered);
    }

    @Override
    public String mapClassName(String internalName) {
        String current = internalName;
        for (Remapper remapper : remappers) {
            current = remapper.mapClassName(current);
        }
        return current;
    }

    @Override
    public String mapMethodName(String owner, String name, String descriptor) {
        for (Remapper remapper : remappers) {
            String mapped = remapper.mapMethodName(owner, name, descriptor);
            if (mapped != null && !mapped.equals(name)) {
                return mapped;
            }
        }
        return name;
    }

    @Override
    public String mapFieldName(String owner, String name, String descriptor) {
        for (Remapper remapper : remappers) {
            String mapped = remapper.mapFieldName(owner, name, descriptor);
            if (mapped != null && !mapped.equals(name)) {
                return mapped;
            }
        }
        return name;
    }

    @Override
    public String mapDesc(String descriptor) {
        String current = descriptor;
        for (Remapper remapper : remappers) {
            current = remapper.mapDesc(current);
        }
        return current;
    }
}