package com.example.migration.neoforge;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import com.aprism.api.AprismContext;
import com.aprism.api.IAprismMod;
import com.aprism.api.commands.CommandSpec;
import com.aprism.api.gameevent.GameTickEvent;
import com.aprism.api.gameevent.WorldLoadEvent;
import com.aprism.api.gameevent.WorldUnloadEvent;
import com.aprism.api.registry.BlockContent;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.ResourceKey;

/**
 * NeoForge-style migration sample.
 *
 * <p>A NeoForge mod commonly declares a {@code @Mod} class, queues entries in
 * {@code DeferredRegister}, registers a command during setup, and subscribes
 * with {@code @SubscribeEvent}. The Aprism equivalent keeps the same split:
 * content declarations go in {@code onInitialize}, setup-time bindings go in
 * {@code onSetup}, and listeners subscribe through the native event bus.
 *
 * @author AprismLab@StarsailsClover
 */
public final class NeoForgeStyleMod implements IAprismMod {

    private static final ResourceKey SIGIL = ResourceKey.parse("migrationneoforge:ember_sigil");
    private static final ResourceKey BLOCK = ResourceKey.parse("migrationneoforge:ember_block");

    private boolean contentRegistered;

    @Override
    public void onInitialize(AprismContext context) {
        Logger log = context.getLogger();
        log.info("[MigrationNeoForge] onInitialize modId=" + context.getMod().getId()
                + " version=" + context.getMod().getVersion());

        // NeoForge: DeferredRegister.Items / DeferredRegister.Blocks
        // Aprism: records content against the same native registries; the
        // loader binds them before the common lifecycle ends.
        context.getItemRegistry().register(SIGIL, new ItemContent(SIGIL, 16));
        context.getBlockRegistry().register(BLOCK, new BlockContent(BLOCK, 2.0f, 6.0f, 3));
        contentRegistered = true;
        log.info("[MigrationNeoForge] queued content " + SIGIL.combined()
                + ", " + BLOCK.combined());

        // NeoForge: @SubscribeEvent on the mod event bus / game bus.
        AtomicBoolean inWorld = new AtomicBoolean(false);
        AtomicLong ticks = new AtomicLong();
        context.getEventBus().register(WorldLoadEvent.class, event -> {
            inWorld.set(true);
            ticks.set(0);
            log.info("[MigrationNeoForge] WorldLoadEvent worldId='" + event.getWorldId() + "'");
        });
        context.getEventBus().register(WorldUnloadEvent.class, event -> {
            inWorld.set(false);
            log.info("[MigrationNeoForge] WorldUnloadEvent worldId='" + event.getWorldId() + "'");
        });
        context.getEventBus().register(GameTickEvent.class, event -> {
            if (!inWorld.get() || event.getStage() != GameTickEvent.Stage.END) {
                return;
            }
            long count = ticks.incrementAndGet();
            if (count <= 3) {
                log.info("[MigrationNeoForge] tick hook fired #" + count
                        + " tick=" + event.getTickNumber());
            }
        });
    }

    @Override
    public void onSetup(AprismContext context) {
        // NeoForge: RegisterCommandsEvent / FMLCommonSetupEvent work.
        Logger log = context.getLogger();
        context.getCommandRegistration().register(new CommandSpec(
                "migration_neoforge",
                "NeoForge-style migration sample command",
                (Runnable) () -> log.info("[MigrationNeoForge] command executed")));
        log.info("[MigrationNeoForge] onSetup contentRegistered=" + contentRegistered
                + ", command=migration_neoforge");
    }

    @Override
    public void onComplete(AprismContext context) {
        context.getLogger().info("[MigrationNeoForge] onComplete registeredItems="
                + context.getItemRegistry().size()
                + ", registeredBlocks=" + context.getBlockRegistry().size());
    }
}
