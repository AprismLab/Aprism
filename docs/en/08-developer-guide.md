# Aprism Mod Developer Guide (Java Edition)

> Document 08 | Aprism Loader documentation set
> Applies to: `v26.11-Alpha.4` (Minecraft Java Edition 26.2)
> Author: AprismLab@StarsailsClover

## 1. Scope

This guide shows how to build, package, install, and diagnose an **Aprism-native Java Edition mod** as a `.aje` archive.

It describes what the current loader actually implements and verifies:

- the native `com.aprism.api` entrypoint and lifecycle;
- the `aprism.manifest.json` manifest;
- content, event, command, key-binding, network, settings, resource-reload, and tick-scheduler APIs;
- packaging with `com.aprism.packaging`;
- failure isolation and the machine-readable load status.

It does **not** describe translating existing Fabric/Forge/NeoForge jars into Aprism mods. Aprism does not translate jars in v26.11-Alpha.4; the cross-loader extension surface is a separate, frozen workstream. To bring a mod over, port it to the API in this guide and recompile it.

The Bedrock Edition `.abe` pipeline and multi-loader Architectury build are not part of the verified v26.11-Alpha.4 JE surface and are not covered here.

## 2. Requirements

| Item | Requirement |
|---|---|
| Minecraft | Java Edition 26.2 (the live-verified target for v26.11-Alpha.4) |
| Build JDK | JDK 21+ for the Gradle build in this repository (`javaVersion = 21`) |
| Game runtime | Java 25 for Minecraft 26.2 |
| Gradle | 9.x, or use the repository wrapper (`./gradlew` / `gradlew.bat`) |
| Output | `.aje`, then place it in `<gameRoot>/mods/` |

## 3. Quick start: smallest working mod

The canonical sample is `examples/examplemod/`. The two migration samples are:

- `examples/migration-fabric/` — single `onInitialize`, one item, tick/world listeners;
- `examples/migration-neoforge/` — queued content, `onSetup` command, event-bus listeners.

### 3.1 Project layout

```text
my-mod/
  build.gradle
  aprism.manifest.json
  src/main/java/com/example/mymod/MyMod.java
```

### 3.2 `build.gradle`

```groovy
plugins {
    id 'java-library'
    id 'com.aprism.packaging'
}

dependencies {
    compileOnly project(':aprism-api')
}

aprismPackaging {
    manifestFile = 'aprism.manifest.json'
    aprismBaseline = 'v26.11-Alpha.4'
}
```

> `com.aprism.packaging` is currently consumed from this repository through
> `pluginManagement { includeBuild 'aprism-packaging' }`. It is not published
> to the Gradle Plugin Portal. The simplest workflow is to add your module to
> this repository's `settings.gradle` (see the `examples/` modules), or include
> `aprism-packaging` as a composite build in your own build.

### 3.3 `aprism.manifest.json`

```json
{
  "schemaVersion": 1,
  "id": "mymod",
  "version": "1.0.0",
  "displayName": "My Mod",
  "description": "Minimal Aprism-native mod.",
  "environment": "*",
  "entrypoints": {
    "main": ["com.example.mymod.MyMod"]
  },
  "mixins": [],
  "depends": {"aprism": ">=26.11-Alpha.4"},
  "platforms": {},
  "accessWidener": null,
  "provides": [],
  "custom": {}
}
```

Required identity fields are `id` and `version`. `id` and content names must be lowercase `[a-z0-9][a-z0-9_-]*`. `entrypoints.main` is the list of lifecycle entrypoint classes.

### 3.4 Entrypoint

```java
package com.example.mymod;

import com.aprism.api.AprismContext;
import com.aprism.api.IAprismMod;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.ResourceKey;

public final class MyMod implements IAprismMod {

    @Override
    public void onInitialize(AprismContext context) {
        ResourceKey key = ResourceKey.parse("mymod:ruby");
        context.getItemRegistry().register(key, new ItemContent(key, 64));
        context.getLogger().info("Registered " + key.combined());
    }
}
```

### 3.5 Build and package

```bash
./gradlew :examples:examplemod:build :examples:examplemod:packageAje
```

On Windows use `gradlew.bat`. The `.aje` is written to
`examples/<module>/build/aprism/<modid>-<version>.aje`.
`build` alone does not run `packageAje`; invoke both tasks (or `packageAje` alone after compilation).

Copy the `.aje` into `<gameRoot>/mods/` and start Minecraft with the Aprism
agent attached through your launcher. The agent computes the game root so it
can find `mods/` and write `aprism-logs/` and `aprism-status.json`.

## 4. Lifecycle and context

`IAprismMod` has four phases, invoked in this order:

1. `onPreInitialize(AprismContext)` — optional pre-init hook.
2. `onInitialize(AprismContext)` — **required**; register content, channels, commands, listeners, settings.
3. `onSetup(AprismContext)` — optional post-registration wiring, cross-mod integration, setup-time commands.
4. `onComplete(AprismContext)` — optional final hook after all mods initialized.

The same entrypoint instance is retained across all phases. Use the same
`AprismContext` instance the runtime passes to each phase; `context.getMod()`
returns the owning `ModContainer` (id, version, display name, description,
source path, and retained instance).

Common context services:

| Method | Purpose |
|---|---|
| `getLogger()` | Mod-scoped `java.util.logging.Logger` |
| `getMod()` | `ModContainer` metadata and retained instance |
| `getEventBus()` | Subscribe to typed events |
| `getItemRegistry()` / `getBlockRegistry()` | Register typed item/block content |
| `getEntityRegistry()` | Records content only; live entity binding is not implemented in v26.11-Alpha.4 |
| `getCommandRegistration()` | Register loader-level commands |
| `getKeyBindingRegistry()` | Register key-binding specs during the INIT window |
| `getNetworkRegistry()` | Register packet channels and listeners, send packets |
| `getResourceReloadRegistry()` | Register resource-reload listeners during the INIT window |
| `getSettings()` | Read/write declared mod settings |
| `getTickScheduler()` | Schedule repeating or one-shot tick tasks |
| `getDataQueries()` | Read-only recipe, item/block tag and loot table queries over staged mod data packs |
| `getInterModComms()` | Inter-mod message surface |
| `getRegistry()` | Generic key/value registry |

### 4.1 Content registration

```java
ResourceKey ruby = ResourceKey.parse("mymod:ruby");
context.getItemRegistry().register(ruby, new ItemContent(ruby, 64));

ResourceKey lamp = ResourceKey.parse("mymod:lamp_block");
context.getBlockRegistry().register(lamp,
        new BlockContent(lamp, 1.5f, 2.0f, 12)); // hardness, blast resistance, luminance 0-15
```

Items and blocks registered here are bound into the live Minecraft registries
on the client and on a dedicated server. Entity content is registry-recorded
only and logs a warning when live binding is unavailable.

### 4.2 Game events

```java
context.getEventBus().register(WorldLoadEvent.class, event -> {
    context.getLogger().info("World loaded: " + event.getWorldId()); // e.g. minecraft:overworld
});

context.getEventBus().register(WorldUnloadEvent.class, event -> {
    context.getLogger().info("World unloaded: " + event.getWorldId());
});

context.getEventBus().register(GameTickEvent.class, event -> {
    if (event.getStage() == GameTickEvent.Stage.END) {
        // runs once per server/client tick
    }
});
```

`WorldLoadEvent` and `WorldUnloadEvent` fire on the client (including the
integrated server) and on a dedicated server. `worldId` is the dimension
identifier when available, or an empty string when unavailable.

You can pass an explicit priority as the third argument:
`context.getEventBus().register(GameTickEvent.class, listener, EventPriority.HIGH)`.
Listeners dispatch from `HIGHEST` to `LOWEST`; equal priorities preserve
registration order.

### 4.3 Commands

```java
context.getCommandRegistration().register(new CommandSpec(
        "mymod_hello",
        "Print a greeting",
        (Runnable) () -> context.getLogger().info("mymod_hello executed")));
```

On the client, commands bind into the integrated server dispatcher. On a
dedicated server, they bind into the live server dispatcher and are rebound
after `/reload` when the dispatcher is replaced. Rebinding is poll-driven; a
command issued in the short window after `/reload` may hit the old dispatcher.

### 4.4 Key bindings

```java
context.getKeyBindingRegistry().register(
        new KeyBindingSpec("key.mymod.ping", "My Mod", 75)); // GLFW key code
```

Register key bindings during the INIT registration window.

### 4.5 Resource reload

```java
context.getResourceReloadRegistry().register(
        () -> context.getLogger().info("Resource reload requested"));
```

Listeners fire when a resource/datapack reload request enters (client
`reloadResourcePacks` or server `reloadResources`), not after the asynchronous
reload future completes.

### 4.6 Tick scheduler

```java
import com.aprism.api.scheduler.TickSide;

context.getTickScheduler().schedule(TickSide.CLIENT, 20, (Runnable) () ->
        context.getLogger().info("one second elapsed"));

context.getTickScheduler().scheduleOnce(TickSide.SERVER, 100, (Runnable) () ->
        context.getLogger().info("five seconds after scheduling"));
```

Tasks run only when a host drives the scheduler. On a dedicated server, use
`TickSide.SERVER`; on a client, `TickSide.CLIENT`. The production game loop
attaches the appropriate driver on both sides.

### 4.7 Settings

Declare settings in the manifest under `custom.aprism.settings`:

```json
"custom": {
  "aprism": {
    "settings": {
      "greeting": {"type": "string", "default": "hello", "label": "Greeting"},
      "banner": {"type": "boolean", "default": true, "label": "Show banner"}
    }
  }
}
```

Read them through `SettingsAccess`:

```java
SettingsAccess settings = context.getSettings();
String greeting = settings.getString("greeting");
boolean banner = settings.getBool("banner");
settings.subscribe(key -> context.getLogger().info("Setting changed: " + key));
settings.set("banner", false);
settings.save(); // persist immediately instead of waiting for shutdown
```

The same `SettingsAccess` instance is returned in every phase, so listeners
survive across lifecycle phases.

### 4.8 Networking

Aprism provides a single native custom-payload channel, `aprism:net`, with
protocol version 1 and a maximum frame payload of 30,000 bytes. The runtime
performs a handshake after the client world loads and only delivers mod
packets after both ends negotiate. Sends are **fail-closed**: if the peer is
missing (vanilla server/client) or the peer rejected the handshake, `send`
returns `false`. There is no fragmentation, compression, or encryption in
v26.11-Alpha.4.

```java
import java.nio.charset.StandardCharsets;
import com.aprism.api.networking.NetworkDirection;
import com.aprism.api.networking.NetworkPacket;
import com.aprism.api.networking.PacketChannel;

PacketChannel channel = context.getNetworkRegistry()
        .registerChannel(PacketChannel.of("mymod:main"));

context.getNetworkRegistry().addListener("mymod:main", (packet, direction) -> {
    String text = new String(packet.payload(), StandardCharsets.UTF_8);
    context.getLogger().info("Received " + text + " direction=" + direction);
    if (direction == NetworkDirection.CLIENT_TO_SERVER) {
        boolean accepted = context.getNetworkRegistry().send(
                new NetworkPacket(channel, ("echo:" + text).getBytes(StandardCharsets.UTF_8)),
                NetworkDirection.SERVER_TO_CLIENT);
        context.getLogger().info("Reply accepted=" + accepted);
    }
});

// Later, for example from a tick/event callback:
boolean accepted = context.getNetworkRegistry().send(
        new NetworkPacket(channel, "hello".getBytes(StandardCharsets.UTF_8)),
        NetworkDirection.CLIENT_TO_SERVER);
```

Boundaries verified in v26.11-Alpha.4:

- Handshake happens after world load and packet-listener readiness; it is not
  a configuration/login-phase protocol.
- Protocol mismatches are rejected by the server with a log line beginning
  `Rejecting Aprism peer: protocol-mismatch`; the client logs the rejection
  and keeps the world open. Configure a non-default protocol for testing with
  `-Daprism.network.protocol=<n>`.
- A vanilla peer yields no negotiation; sends fail closed with a message such
  as `Aprism peer not negotiated` and the game stays open.
- The remapped pre-26.1 payload bridge is not live-verified; only the 26.2
  target has live proof.

### 4.9 Native resources and data packs

A mod can ship standard Minecraft 26.2 resource and data files directly, with no client/server injection code:

- Put `assets/<namespace>/...` and `data/<namespace>/...` under the normal Gradle `src/main/resources/` (packed into the embedded `<modid>.jar` inside the `.aje`), or under `src/main/resources-shared/` (packaged by `aprismPackaging.extraResources` as the `.aje` `resources/` overlay, which overrides the embedded jar on identical paths).
- The loader registers one required, fixed-position resource pack per mod that ships resources, with pack ID `aprism/<modid>`. Every client, integrated-server, and dedicated-server `PackRepository` discovers and selects it automatically.
- Resources are read lazily from the `.aje`/embedded jar without extracting to disk; invalid namespaces, invalid paths, and traversal entries are ignored.
- 26.2 data directories use singular names, e.g. `data/<namespace>/recipe/*.json`, `data/<namespace>/tags/item/*.json`, `data/<namespace>/loot_table/*.json`. A recipe ID comes from its file path (`data/examplemod/recipe/smoke_ruby.json` → `examplemod:smoke_ruby`), not from the result item ID.

Boundaries: `v26.11-Alpha.1` introduced native resource-pack injection; content asset conventions and diagnostics are covered in 4.10 (`v26.11-Alpha.2`); 4.11 adds read-only recipe/tag queries (`v26.11-Alpha.3`); 4.12 adds the loot table slice (`v26.11-Alpha.4`). No release provides datagen or a recipe/tag/loot table authoring API.

### 4.10 Native content asset conventions and audit

`v26.11-Alpha.2` defines canonical client asset paths for native items and blocks. Paths follow the content ID's namespace (`<ns>:<path>`), not the mod id or pack id, and use Minecraft 26.2 formats.

| Content | Expected files under `assets/<ns>/` | Lang key in `lang/en_us.json` |
|---|---|---|
| Item | `items/<path>.json` (26.2 item definition), `models/item/<path>.json`, `textures/item/<path>.png` | `item.<ns>.<path>` |
| Block | `blockstates/<path>.json`, `models/block/<path>.json`, `textures/block/<path>.png` | `block.<ns>.<path>` |

Minimal item assets for `aprism:smoke_ruby`:

```json
// assets/aprism/items/smoke_ruby.json
{"model": {"type": "minecraft:model", "model": "aprism:item/smoke_ruby"}}
```

```json
// assets/aprism/models/item/smoke_ruby.json
{"parent": "minecraft:item/generated", "textures": {"layer0": "aprism:item/smoke_ruby"}}
```

`assets/aprism/textures/item/smoke_ruby.png` is a 16x16 PNG and `assets/aprism/lang/en_us.json` contains `"item.aprism.smoke_ruby": "Smoke Ruby"`.

After content binding, the loader audits every registered native item and block across all staged mod packs and writes `<gameRoot>/aprism-assets.json` (`schemaVersion: "aprism.assets/v1"`). Each entry contains `type`, `id`, `complete`, `checks` booleans (`item_definition`, `blockstate`, `model`, `texture`, `lang` as applicable), `expected` paths, `langKey`, and `missing`; `summary` gives total/complete/incomplete counts. Missing files are also logged as `Content asset incomplete: ...`.

The audit is advisory and fail-safe: it never modifies or generates mod files. Lang presence is checked against `lang/en_us.json` only (extra locales are allowed but not required). Block auditing covers blockstate, model, texture, and lang diagnosis; it does not add a BlockItem or live world rendering. Automatic asset synthesis and build-time datagen remain future Alpha work.

### 4.11 Recipes and tags: DataQueries

`v26.11-Alpha.3` adds a read-only query surface over the recipe and item/block tag JSON shipped by staged mod packs. The same JSON is still executed by Minecraft's native data-pack loader (`RecipeManager` and tag registries); `DataQueries` is the loader-side, mod-contributed view that mod code can inspect without reflecting into Minecraft internals.

```java
import java.util.List;
import com.aprism.api.data.DataKey;
import com.aprism.api.data.RecipeView;
import com.aprism.api.data.TagType;

DataKey recipeId = DataKey.parse("examplemod:smoke_ruby");
RecipeView recipe = context.getDataQueries().recipe(recipeId).orElse(null);
if (recipe != null) {
    context.getLogger().info("type=" + recipe.type()
            + " ingredients=" + recipe.ingredientIds()
            + " results=" + recipe.resultIds());
}

DataKey ruby = DataKey.parse("aprism:smoke_ruby");
DataKey gems = DataKey.parse("examplemod:smoke_rubies");
boolean inTag = context.getDataQueries().isInTag(TagType.ITEM, ruby, gems);
List<DataKey> entries = context.getDataQueries().resolvedTagEntries(TagType.ITEM, gems);
List<RecipeView> producing = context.getDataQueries().recipesProducing(ruby);
```

`DataQueries` provides:

- `recipes()`, `recipe(DataKey)`, `recipesProducing(DataKey)` — recipe views with id, `type`, best-effort `ingredientIds` / `resultIds`, `sourcePack`, and the authoritative `rawJson`; `ingredientIds` keeps `#tag` references unresolved.
- `tags(TagType)`, `tag(TagType, DataKey)`, `resolvedTagEntries(TagType, DataKey)`, `isInTag(TagType, DataKey, DataKey)`, `tagsFor(TagType, DataKey)` — item or block tag views. `TagType.ITEM` maps to `data/<ns>/tags/item/`, `TagType.BLOCK` to `data/<ns>/tags/block/`.
- `failures()` — malformed/unreadable data files skipped during indexing.

Details:

- `DataKey` is `namespace:path` and accepts subdirectory paths (for example `examplemod:group/recipe_name`), unlike the single-segment content `ResourceKey`. `DataKey.from(ResourceKey)` converts a content key.
- Tag files from staged packs are merged in pack order; a declaration with `"replace": true` clears values accumulated from earlier packs. Nested `#ns:tag` references declared by staged mod data resolve transitively; cycles are guarded.
- The runtime indexes staged mod data during load and writes `<gameRoot>/aprism-data.json` (`schemaVersion: "aprism.data/v1"`) with summary counts, recipe projections, merged tags, and failures. Malformed files produce entries in `failures` / the report instead of aborting loading; one JSON file over 1 MiB is rejected by the loader-side index.
- `DataQueries` is a snapshot built at load time from **mod-contributed** data only. It does not mirror vanilla or unstaged packs, cannot expand tag references that exist only in vanilla/external packs (such references remain in `rawValues` / `references`), and is not refreshed by later `/reload` calls in v26.11-Alpha.4 (Alpha.6 owns reload/ownership reporting). Minecraft's live recipe/tag managers remain the authority for actual crafting and in-game tag behavior.

### 4.12 Loot table slice

`v26.11-Alpha.4` extends `DataQueries` with a read-only slice over loot table JSON shipped by staged mod packs. Files live at `data/<namespace>/loot_table/<path>.json` (26.2 singular directory); the table id is derived from the file path (for example `data/aprism/loot_table/blocks/soak_block_1.json` → `aprism:blocks/soak_block_1`). Minecraft's native loot table registry still parses and executes the same JSON for actual drops; `LootTableView` is the loader-side, mod-contributed view.

Example block/entity tables:

```json
// data/aprism/loot_table/blocks/soak_block_1.json
{
  "type": "minecraft:block",
  "pools": [
    {"rolls": 1.0, "entries": [
      {"type": "minecraft:item", "name": "aprism:smoke_ruby"}
    ]}
  ],
  "random_sequence": "aprism:blocks/soak_block_1"
}
```

```json
// data/examplemod/loot_table/entities/smoke_probe.json
{
  "type": "minecraft:entity",
  "pools": [
    {"rolls": 1.0, "entries": [
      {"type": "minecraft:item", "name": "aprism:smoke_ruby"}
    ]}
  ],
  "random_sequence": "examplemod:entities/smoke_probe"
}
```

```java
import com.aprism.api.data.DataKey;
import com.aprism.api.data.LootTableView;

DataKey lootId = DataKey.parse("aprism:blocks/soak_block_1");
LootTableView loot = context.getDataQueries().lootTable(lootId).orElse(null);
if (loot != null) {
    context.getLogger().info("type=" + loot.type()
            + " pools=" + loot.poolCount()
            + " items=" + loot.itemIds());
}
List<LootTableView> tables = context.getDataQueries()
        .lootTablesProducing(DataKey.parse("aprism:smoke_ruby"));
```

`LootTableView` fields: `id`, `type` (for example `minecraft:block` or `minecraft:entity`), `randomSequence` (empty when absent), `poolCount`, best-effort `itemIds`, `sourcePack`, and authoritative `rawJson`. `DataQueries` adds `lootTables()`, `lootTable(DataKey)`, `lootTablesProducing(DataKey)`. `aprism-data.json` adds `summary.lootTables` and a top-level `lootTables` array with `id`, `type`, `randomSequence`, `poolCount`, `items`, `sourcePack`.

Boundaries: the loader index only covers staged mod `loot_table` files; it does not mirror vanilla/unstaged tables or execute loot logic, does not expand tag/dynamic entries in the `itemIds` projection, does not provide a loot table authoring/datagen API (Alpha.5), and is not refreshed by `/reload` (Alpha.6). Minecraft remains the authority for loading and executing loot tables; `block` tables follow vanilla's `blocks/<block_path>` id convention under the block's namespace, and `entity` tables follow `entities/<entity_path>`.

## 5. Manifest reference

Top-level fields:

| Field | Type | Notes |
|---|---|---|
| `schemaVersion` | number | `1` |
| `id` | string | Required, unique, lowercase namespace |
| `version` | string | Required, SemVer-style |
| `displayName` / `description` | string | Human-readable metadata |
| `environment` | string | `*`, `client`, or `server` |
| `entrypoints` | object | `main` array of fully-qualified classes; also side keys where supported |
| `mixins` | array | Mixin config file paths packaged inside the `.aje` |
| `depends` | object | `{ "modid": "version-range" }`; also accepts environment ids |
| `platforms` | object | Platform-specific providers (`fabric`, `neoforge`, `forge`) |
| `accessWidener` | string/null | Access widener path |
| `provides` | array | Alternative ids this mod provides |
| `custom` | object | Loader-specific metadata (for example `custom.aprism.settings`) |

The running environment supplies these ids to dependency resolution:
`minecraft`, `aprism`, `fabricloader`, `neoforge`, `forge`, `quilt_loader`,
`liteloader`, `java`.

Version ranges accept exact versions, `*`, and comparator-style bounds such as
`>=26.11-Alpha.4`, `<2.0.0`, `>=1.0 <2.0`. Unbounded / malformed ranges should
be avoided; declare a concrete lower bound for `aprism`.

## 6. Packaging and verification

`com.aprism.packaging` tasks:

- `packageAje` — assembles the `.aje` (manifest + compiled classes + resources) under `build/aprism/`;
- `packageAep` — extension archive;
- `packageAbe` — Bedrock archive.

Run `packageAje` after `build`:

```bash
./gradlew :examples:migration-fabric:packageAje
./gradlew :examples:migration-neoforge:packageAje
```

Verify the archive contents (manifest at archive root, classes under their
package path):

```bash
jar tf examples/migration-fabric/build/aprism/migrationfabric-1.0.0.aje
```

A live run should print the startup load report and write:

- `aprism-logs/` — loader logs;
- `aprism-status.json` — machine-readable snapshot with `okCount`,
  `failureCount`, and one `units[]` entry per mod/extension.

Example status unit:

```json
{
  "kind": "mod",
  "id": "mymod",
  "version": "1.0.0",
  "loaderKey": "aprism",
  "state": "LOADED",
  "durationMs": 12
}
```

A failed unit has `"state": "FAILED"` and a `"failure"` field containing the
phase and cause.

## 7. Migration from Fabric / NeoForge

Aprism is not a binary-compatible host for Fabric/NeoForge jars. To migrate,
port the source to the Aprism API and repackage it as `.aje`. The mapping is
mostly mechanical:

| Fabric / NeoForge | Aprism |
|---|---|
| `fabric.mod.json` / `neoforge.mods.toml` | `aprism.manifest.json` |
| `ModInitializer` / `@Mod` constructor | `IAprismMod.onInitialize(AprismContext)` |
| `Registry.register` / `DeferredRegister` | `context.getItemRegistry()` / `getBlockRegistry()` |
| `ServerTickEvents` / `ClientTickEvents` | `GameTickEvent` on `context.getEventBus()` |
| World load/unload callbacks | `WorldLoadEvent` / `WorldUnloadEvent` |
| Setup / command-registration events | `onSetup(AprismContext)` + `CommandRegistration` |
| Mod config screen / config file | `SettingsAccess` + manifest `custom.aprism.settings` |
| `@SubscribeEvent` / `addListener` | `context.getEventBus().register(...)` |
| Key binding registry | `context.getKeyBindingRegistry().register(...)` |
| Custom payload packet channel | `context.getNetworkRegistry()` (real native channel in Alpha.8+) |

Complete runnable migrations live in:

- `examples/migration-fabric/README.md`
- `examples/migration-neoforge/README.md`

Both are real `.aje` mods built by the repository and use only the native API.

## 8. Failure isolation and diagnostics

`v26.11-Alpha.4` isolates a broken mod or extension and records it instead of
silently dropping it or aborting the whole boot.

**Isolated and reported as `FAILED`:**

- malformed `.aje` archive, missing `aprism.manifest.json`, invalid JSON, or
  manifest identity validation failure (`id`/`version` missing);
- malformed recognized descriptor in a foreign jar (for example invalid
  `fabric.mod.json`), or an unreadable `.aje`;
- duplicate mod id;
- missing dependency, unsatisfied dependency version range, unsatisfied
  environment dependency, or dependency cycle (dependents of a failed mod are
  also isolated);
- an entrypoint constructor, class-load, linkage, or lifecycle method throwing
  (except fatal JVM errors such as `OutOfMemoryError`). Once a mod fails in a
  phase, its remaining lifecycle phases are skipped.

**Fatal (the loader cannot safely continue):**

- the mods directory itself cannot be listed/read;
- fatal `VirtualMachineError` other than `StackOverflowError`;
- loader-internal failures that leave runtime state unusable.

Where to look:

1. The log line `Mod <id> failed ...; isolating it...` and the startup
   **Aprism Load Report** summary.
2. `aprism-status.json` units with `state: "FAILED"` and `failure: "..."`.
3. The in-memory `ModList` (`state == FAILED`, description replaced by the
   failure reason).

A bad archive is skipped while the rest of the mods directory continues
loading. A bad dependency graph isolates only the affected mods; independent
mods still load.

## 9. Explicit capability boundaries (v26.11-Alpha.4)

Only claim what has been tested:

- **JE 26.2 native `.aje` mods** are the supported target.
- **Items and blocks** are bound to live client and dedicated-server registries.
- **Entities** are recorded only; live entity-type binding is not implemented.
- **Beach / `.abe`**, cross-edition loading, and multi-loader build profiles
  are outside this guide's verified surface.
- **Resource reload callbacks** fire at reload request entry.
- **Native resource packs and content assets**: `.aje` embedded-jar
  `assets/`/`data/` and the `resources/` overlay are injected as a required
  `aprism/<modid>` pack into client and integrated/dedicated servers; native
  items/blocks are audited against canonical 26.2 asset paths and reported in
  `aprism-assets.json`. No datagen, recipe/tag/loot table authoring API, or
  automatic asset synthesis is included.
- **Recipe/tag/loot table queries**: `DataQueries` indexes mod-contributed
  recipe, item/block tag and loot table JSON from staged packs into a load-time
  snapshot and `aprism-data.json`; loot table projections are best-effort and
  do not execute loot logic. It does not mirror vanilla/unstaged data, expand
  external tag references, or refresh on `/reload` in this release.
- **Command rebinding after `/reload`** is poll-driven (2-second poll).
- **Networking** is one payload channel with protocol 1, no fragmentation,
  compression, or encryption; handshake is post-world-load and fail-closed.
- **Remapped pre-26.1 targets** have not been live-verified for the payload
  channel or all 26.x game-event hooks.
- **No jar translation**: Fabric/Forge/NeoForge jars are not converted to
  Aprism mods by this loader.

## 10. Troubleshooting checklist

1. Confirm the archive is a `.aje` in `<gameRoot>/mods/` and the manifest is
   readable JSON with non-empty `id` and `version`.
2. Confirm `entrypoints.main` points at a class implementing `IAprismMod` with
   a public no-arg constructor.
3. Confirm `depends.aprism` range includes the running version
   (`26.11-Alpha.4` normalizes without the leading `v`).
4. Check `aprism-status.json` for `FAILED` and read the `failure` field; check
   `aprism-assets.json` for missing item/block asset paths and `aprism-data.json`
   for parsed recipe/tag/loot table counts plus `failures` entries.
5. For networking, verify both client and server run Aprism with the same
   protocol version and wait until the world has loaded before sending.
6. For remapped pre-26.1 instances, do not assume 26.2 hook/payload behavior.
