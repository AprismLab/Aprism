package com.example;

import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import com.aprism.api.AprismContext;
import com.aprism.api.IAprismMod;
import com.aprism.api.gameevent.GameTickEvent;
import com.aprism.api.gameevent.WorldLoadEvent;
import com.aprism.api.gameevent.WorldUnloadEvent;
import com.aprism.api.keybinding.KeyBindingSpec;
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
        context.getEventBus().register(GameTickEvent.class, event -> {
            if (event.getStage() == GameTickEvent.Stage.START) {
                long count = tickStarts.incrementAndGet();
                if (count <= 3 || count % 100 == 0) {
                    log.info("[ExampleMod] GameTickEvent START #" + count
                            + " tick=" + event.getTickNumber());
                }
            } else {
                long count = tickEnds.incrementAndGet();
                if (count <= 3) {
                    log.info("[ExampleMod] GameTickEvent END #" + count
                            + " tick=" + event.getTickNumber());
                }
            }
        });
        context.getEventBus().register(WorldLoadEvent.class, event ->
                log.info("[ExampleMod] WorldLoadEvent worldId='" + event.getWorldId() + "'"));
        context.getEventBus().register(WorldUnloadEvent.class, event ->
                log.info("[ExampleMod] WorldUnloadEvent worldId='" + event.getWorldId() + "'"));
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
    }
}
