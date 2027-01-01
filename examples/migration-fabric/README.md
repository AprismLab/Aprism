# Fabric-style migration sample

This is a minimal **Aprism-native** mod that follows the shape of a Fabric
`ModInitializer`. It is a migration sample, not a Fabric compatibility layer:
recompile the mod against `aprism-api`; do not drop the original Fabric jar
into `mods/`.

## Fabric → Aprism mapping

| Fabric | Aprism |
|---|---|
| `fabric.mod.json` `id` / `version` / `entrypoints` | `aprism.manifest.json` `id` / `version` / `entrypoints.main` |
| `ModInitializer.onInitialize()` | `IAprismMod.onInitialize(AprismContext)` |
| `Registry.register(...)` | `context.getItemRegistry().register(...)` / `getBlockRegistry()` |
| `ServerTickEvents` / `ClientTickEvents` | `context.getEventBus().register(GameTickEvent.class, ...)` |
| `ServerWorldEvents.LOAD` | `WorldLoadEvent` (client and dedicated server) |
| `ServerWorldEvents.UNLOAD` | `WorldUnloadEvent` |
| `FabricLoader.getInstance().getModContainer(id)` | `context.getMod()` |

## Build

```bash
./gradlew :examples:migration-fabric:build :examples:migration-fabric:packageAje
```

The packaged mod is written to
`examples/migration-fabric/build/aprism/migrationfabric-1.0.0.aje`.

## What the sample verifies

- `onInitialize` runs.
- `migrationfabric:copper_coin` is registered and bound to the live registry.
- A world load reports `worldId='minecraft:overworld'`.
- The `GameTickEvent` callback logs its first three ticks.
- World unload clears the in-world state.
