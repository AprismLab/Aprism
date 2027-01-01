# NeoForge-style migration sample

This is a minimal **Aprism-native** mod that follows the shape of a NeoForge
`@Mod`: queued content registration, setup-phase command registration, and
event-bus listeners. It is a migration sample, not a Forge/NeoForge
compatibility layer; recompile against `aprism-api`.

## NeoForge → Aprism mapping

| NeoForge | Aprism |
|---|---|
| `META-INF/neoforge.mods.toml` | `aprism.manifest.json` |
| `@Mod(MODID)` constructor | `IAprismMod.onInitialize(AprismContext)` |
| `DeferredRegister.Items` / `.Blocks` | `context.getItemRegistry()` / `getBlockRegistry()` |
| `FMLCommonSetupEvent` / `RegisterCommandsEvent` | `IAprismMod.onSetup(AprismContext)` |
| `@SubscribeEvent` on the game bus | `context.getEventBus().register(...)` |
| `RegisterCommandsEvent` command | `context.getCommandRegistration().register(...)` |
| `IEventBus#addListener` | `context.getEventBus().register(EventType.class, listener)` |

## Build

```bash
./gradlew :examples:migration-neoforge:build :examples:migration-neoforge:packageAje
```

The packaged mod is written to
`examples/migration-neoforge/build/aprism/migrationneoforge-1.0.0.aje`.

## What the sample verifies

- `onInitialize` queues `migrationneoforge:ember_sigil` and
  `migrationneoforge:ember_block`.
- `onSetup` registers the `migration_neoforge` command.
- World load/unload and the first three `END` tick hooks log markers.
- `onComplete` reports the registered item and block counts.
