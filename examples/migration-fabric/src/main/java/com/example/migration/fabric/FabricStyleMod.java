package com.example.migration.fabric;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import com.aprism.api.AprismContext;
import com.aprism.api.IAprismMod;
import com.aprism.api.gameevent.GameTickEvent;
import com.aprism.api.gameevent.WorldLoadEvent;
import com.aprism.api.gameevent.WorldUnloadEvent;
import com.aprism.api.registry.ItemContent;
import com.aprism.api.registry.ResourceKey;

/**
 * Fabric-style migration sample.
 *
 * <p>A Fabric mod usually has one {@code ModInitializer} and calls
 * {@code Registry.register(...)} plus event callbacks. The Aprism equivalent
 * keeps the same single-entrypoint shape: implement {@link IAprismMod}, put
 * registration in {@link #onInitialize(AprismContext)}, and subscribe through
 * the event bus. The mod must be recompiled against Aprism; an unmodified
 * Fabric jar is not translated by this loader.
 *
 * @author AprismLab@StarsailsClover
 */
public final class FabricStyleMod implements IAprismMod {

    private static final ResourceKey COPPER_COIN =
            ResourceKey.parse("migrationfabric:copper_coin");

    @Override
    public void onInitialize(AprismContext context) {
        Logger log = context.getLogger();
        log.info("[MigrationFabric] onInitialize modId=" + context.getMod().getId()
                + " version=" + context.getMod().getVersion());

        // Fabric: Registry.register(Registries.ITEM, id, new Item(...))
        // Aprism: declare content once against the native registry.
        context.getItemRegistry().register(COPPER_COIN, new ItemContent(COPPER_COIN, 64));
        log.info("[MigrationFabric] registered item " + COPPER_COIN.combined());

        // Fabric: ServerWorldEvents.LOAD / ClientWorldEvents.AFTER_CLIENT_WORLD_CHANGE
        // Aprism: one common WorldLoadEvent carries the dimension id on both sides.
        AtomicBoolean inWorld = new AtomicBoolean(false);
        AtomicLong ticks = new AtomicLong();
        context.getEventBus().register(WorldLoadEvent.class, event -> {
            inWorld.set(true);
            ticks.set(0);
            log.info("[MigrationFabric] WorldLoadEvent worldId='" + event.getWorldId() + "'");
        });
        context.getEventBus().register(WorldUnloadEvent.class, event -> {
            inWorld.set(false);
            log.info("[MigrationFabric] WorldUnloadEvent worldId='" + event.getWorldId() + "'");
        });

        // Fabric: ServerTickEvents.END_SERVER_TICK.register(server -> ...)
        // Aprism: GameTickEvent delivers both START and END stages.
        context.getEventBus().register(GameTickEvent.class, event -> {
            if (event.getStage() == GameTickEvent.Stage.START || !inWorld.get()) {
                return;
            }
            long count = ticks.incrementAndGet();
            if (count <= 3) {
                log.info("[MigrationFabric] tick hook fired #" + count
                        + " tick=" + event.getTickNumber());
            }
        });
    }
}
