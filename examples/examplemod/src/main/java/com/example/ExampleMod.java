package com.example;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import com.aprism.api.AprismContext;
import com.aprism.api.IAprismMod;
import com.aprism.api.data.DataKey;
import com.aprism.api.data.LootTableView;
import com.aprism.api.data.RecipeView;
import com.aprism.api.data.TagType;
import com.aprism.api.gameevent.GameTickEvent;
import com.aprism.api.gameevent.WorldLoadEvent;
import com.aprism.api.gameevent.WorldUnloadEvent;
import com.aprism.api.keybinding.KeyBindingSpec;
import com.aprism.api.networking.NetworkDirection;
import com.aprism.api.networking.NetworkPacket;
import com.aprism.api.networking.PacketChannel;
import com.aprism.api.scheduler.TickSide;
import com.aprism.api.settings.SettingsAccess;

/**
 * The canonical example of an Aprism-native mod. Implements the required
 * {@link IAprismMod} interface and logs each lifecycle callback so that a
 * successful load is visible in the Aprism log output.
 *
 * <p>This mod intentionally uses no Mixin and no access widener: it is the
 * smallest mod that can prove the Aprism loading path end-to-end.
 *
 * @author BlockConnect@StarsailsClover
 */
public final class ExampleMod implements IAprismMod {

    @Override
    public void onInitialize(AprismContext context) {
        Logger log = context.getLogger();
        log.info("[ExampleMod] onInitialize: modId=" + context.getMod().getId()
                + ", version=" + context.getMod().getVersion());
        // v26.7-Alpha.1 live proof: register an item; the loader binds it into
        // the real MC registries after the common lifecycle.
        com.aprism.api.registry.ResourceKey key =
                com.aprism.api.registry.ResourceKey.parse("aprism:smoke_ruby");
        context.getItemRegistry().register(key, new com.aprism.api.registry.ItemContent(key, 32));
        log.info("[ExampleMod] registered content aprism:smoke_ruby");
        // v26.7-Alpha.5 live proof: a command bound into the live Brigadier
        // dispatcher when the integrated server exists.
        context.getCommandRegistration().register(new com.aprism.api.commands.CommandSpec(
                "aprism_hello", "smoke proof command",
                (Runnable) () -> log.info("[ExampleMod] command aprism_hello executed")));
        log.info("[ExampleMod] registered command aprism_hello");
        // v26.7-Alpha.8 multi-content soak: 10 items + blocks registered
        for (int i = 1; i <= 10; i++) {
            com.aprism.api.registry.ResourceKey k = com.aprism.api.registry.ResourceKey.parse("aprism:soak_item_" + i);
            context.getItemRegistry().register(k, new com.aprism.api.registry.ItemContent(k, 16));
        }
        for (int i = 1; i <= 5; i++) {
            com.aprism.api.registry.ResourceKey bk = com.aprism.api.registry.ResourceKey.parse("aprism:soak_block_" + i);
            context.getBlockRegistry().register(bk, new com.aprism.api.registry.BlockContent(bk, 1.5f, 2.0f, i));
        }
        context.getCommandRegistration().register(new com.aprism.api.commands.CommandSpec(
                "aprism_soak", "soak probe command",
                (Runnable) () -> log.info("[ExampleMod] command aprism_soak executed")));
        log.info("[ExampleMod] soak content registered: 10 items, 5 blocks, 2 commands");
        // v26.10-Alpha.5: native context parity - key binding, packet channel,
        // resource-reload listener and mod-scoped settings from one context.
        context.getKeyBindingRegistry().register(
                new KeyBindingSpec("key.examplemod.smoke", "ExampleMod", 75));
        PacketChannel channel = context.getNetworkRegistry()
                .registerChannel(PacketChannel.of("examplemod:smoke"));
        // v26.10-Alpha.8 live proof: C2S arrives on the server listener and is
        // echoed back S2C on the same channel.
        context.getNetworkRegistry().addListener("examplemod:smoke",
                (packet, direction) -> {
                    String text = new String(packet.payload(), StandardCharsets.UTF_8);
                    log.info("[ExampleMod] network received channel=" + packet.channelId()
                            + " direction=" + direction + " payload=" + text);
                    if (direction == NetworkDirection.CLIENT_TO_SERVER) {
                        boolean replySent = context.getNetworkRegistry().send(
                                new NetworkPacket(channel,
                                        ("echo:" + text).getBytes(StandardCharsets.UTF_8)),
                                NetworkDirection.SERVER_TO_CLIENT);
                        log.info("[ExampleMod] network S2C reply accepted=" + replySent);
                    }
                });
        context.getResourceReloadRegistry().register(
                () -> log.info("[ExampleMod] resource reload observed"));
        SettingsAccess settings = context.getSettings();
        settings.subscribe(changedKey ->
                log.info("[ExampleMod] setting changed: " + changedKey));
        settings.save();
        log.info("[ExampleMod] settings persisted immediately");
        log.info("[ExampleMod] native services registered: keyBindings="
                + context.getKeyBindingRegistry().registeredKeyBindings().size()
                + ", channel=" + channel.id()
                + ", reloadListeners="
                + context.getResourceReloadRegistry().registeredListeners().size()
                + ", settings=" + settings.keys()
                + ", smokeGreeting=" + settings.getString("smokeGreeting")
                + ", smokeBanner=" + settings.getBool("smokeBanner"));
        // v26.10-Alpha.6 live proof: subscribe to production game events and
        // drive a repeating task through the attached tick scheduler.
        AtomicLong tickStarts = new AtomicLong();
        AtomicLong tickEnds = new AtomicLong();
        AtomicBoolean worldLoaded = new AtomicBoolean(false);
        AtomicLong networkTicks = new AtomicLong();
        AtomicBoolean networkProbeSent = new AtomicBoolean(false);
        context.getEventBus().register(GameTickEvent.class, event -> {
            if (event.getStage() == GameTickEvent.Stage.START) {
                long count = tickStarts.incrementAndGet();
                if (count <= 3 || count % 100 == 0) {
                    log.info("[ExampleMod] GameTickEvent START #" + count
                            + " tick=" + event.getTickNumber());
                }
                if (worldLoaded.get()
                        && "client".equalsIgnoreCase(System.getProperty("aprism.side"))
                        && !networkProbeSent.get()) {
                    long n = networkTicks.incrementAndGet();
                    if (n >= 100 && networkProbeSent.compareAndSet(false, true)) {
                        boolean accepted = context.getNetworkRegistry().send(
                                new NetworkPacket(channel,
                                        "hello-from-client".getBytes(StandardCharsets.UTF_8)),
                                NetworkDirection.CLIENT_TO_SERVER);
                        log.info("[ExampleMod] network C2S send accepted=" + accepted);
                    }
                }
            } else {
                long count = tickEnds.incrementAndGet();
                if (count <= 3) {
                    log.info("[ExampleMod] GameTickEvent END #" + count
                            + " tick=" + event.getTickNumber());
                }
            }
        });
        context.getEventBus().register(WorldLoadEvent.class, event -> {
            worldLoaded.set(true);
            networkTicks.set(0);
            networkProbeSent.set(false);
            log.info("[ExampleMod] WorldLoadEvent worldId='" + event.getWorldId() + "'");
        });
        context.getEventBus().register(WorldUnloadEvent.class, event -> {
            worldLoaded.set(false);
            networkTicks.set(0);
            networkProbeSent.set(false);
            log.info("[ExampleMod] WorldUnloadEvent worldId='" + event.getWorldId() + "'");
        });
        TickSide side = "server".equalsIgnoreCase(System.getProperty("aprism.side"))
                ? TickSide.SERVER : TickSide.CLIENT;
        AtomicLong scheduledFires = new AtomicLong();
        context.getTickScheduler().schedule(side, 20, (Runnable) () -> {
            long count = scheduledFires.incrementAndGet();
            if (count <= 5) {
                log.info("[ExampleMod] scheduled " + side + " task fired #" + count);
            }
        });
        log.info("[ExampleMod] game-event probes registered: side=" + side);
    }

    @Override
    public void onPreInitialize(AprismContext context) {
        context.getLogger().info("[ExampleMod] onPreInitialize");
    }

    @Override
    public void onSetup(AprismContext context) {
        context.getLogger().info("[ExampleMod] onSetup");
    }

    @Override
    public void onComplete(AprismContext context) {
        context.getLogger().info("[ExampleMod] onComplete: keyBindings="
                + context.getKeyBindingRegistry().registeredKeyBindings().size()
                + ", channelRegistered="
                + context.getNetworkRegistry().isChannelRegistered("examplemod:smoke")
                + ", settingsKeys=" + context.getSettings().keys().size());
        // v26.11-Alpha.3 live proof: read-only DataQueries over staged mod data.
        DataKey recipeId = DataKey.parse("examplemod:smoke_ruby");
        RecipeView recipe = context.getDataQueries().recipe(recipeId).orElse(null);
        DataKey ruby = DataKey.parse("aprism:smoke_ruby");
        DataKey itemTag = DataKey.parse("examplemod:smoke_rubies");
        DataKey blockTag = DataKey.parse("examplemod:smoke_blocks");
        context.getLogger().info("[ExampleMod] DataQueries recipe=" + recipeId.combined()
                + " present=" + (recipe != null)
                + " type=" + (recipe == null ? "none" : recipe.type())
                + " ingredients=" + (recipe == null ? "[]" : recipe.ingredientIds())
                + " results=" + (recipe == null ? "[]" : recipe.resultIds())
                + " recipesProducing=" + context.getDataQueries().recipesProducing(ruby).stream()
                        .map(r -> r.id().combined()).toList()
                + " itemTag=" + itemTag.combined()
                + " entries=" + context.getDataQueries()
                        .resolvedTagEntries(TagType.ITEM, itemTag)
                + " itemTagOk=" + context.getDataQueries().isInTag(TagType.ITEM, ruby, itemTag)
                + " blockTag=" + blockTag.combined()
                + " entries=" + context.getDataQueries()
                        .resolvedTagEntries(TagType.BLOCK, blockTag)
                + " blockTagOk=" + context.getDataQueries().isInTag(
                        TagType.BLOCK, DataKey.parse("aprism:soak_block_1"), blockTag)
                + " failures=" + context.getDataQueries().failures().size());
        // v26.11-Alpha.4 live proof: read-only loot table slice.
        DataKey blockLootId = DataKey.parse("aprism:blocks/soak_block_1");
        DataKey entityLootId = DataKey.parse("examplemod:entities/smoke_probe");
        LootTableView blockLoot = context.getDataQueries().lootTable(blockLootId).orElse(null);
        LootTableView entityLoot = context.getDataQueries().lootTable(entityLootId).orElse(null);
        context.getLogger().info("[ExampleMod] DataQueries lootTable=" + blockLootId.combined()
                + " present=" + (blockLoot != null)
                + " type=" + (blockLoot == null ? "none" : blockLoot.type())
                + " pools=" + (blockLoot == null ? 0 : blockLoot.poolCount())
                + " items=" + (blockLoot == null ? "[]" : blockLoot.itemIds())
                + " lootTablesProducing=" + context.getDataQueries()
                        .lootTablesProducing(ruby).stream()
                        .map(t -> t.id().combined()).toList()
                + " entityLootTable=" + entityLootId.combined()
                + " present=" + (entityLoot != null)
                + " type=" + (entityLoot == null ? "none" : entityLoot.type())
                + " items=" + (entityLoot == null ? "[]" : entityLoot.itemIds()));
    }
}
