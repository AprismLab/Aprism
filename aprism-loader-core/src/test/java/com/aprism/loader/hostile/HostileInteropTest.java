package com.aprism.loader.hostile;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.aprism.api.commands.CommandSpec;
import com.aprism.api.networking.NetworkDirection;
import com.aprism.api.registry.ResourceKey;
import com.aprism.loader.eventinterop.EnvelopeDispatch;
import com.aprism.loader.eventinterop.EventEnvelope;
import com.aprism.loader.hostinterop.AdapterReport;
import com.aprism.loader.hostinterop.HostCapability;
import com.aprism.loader.hostinterop.HostDescriptor;
import com.aprism.loader.hostinterop.HostDiscovery;
import com.aprism.loader.hostinterop.InputAdapter;
import com.aprism.loader.hostinterop.SettingsGuiAdapter;
import com.aprism.loader.livectx.LiveContext;
import com.aprism.loader.netinterop.CodecRegistry;
import com.aprism.loader.netinterop.NetworkCodec;
import com.aprism.loader.netinterop.NetworkEnvelope;
import com.aprism.loader.reginterop.RegistrySchema;
import com.aprism.loader.reginterop.RegistrySchemaSink;

import org.junit.jupiter.api.Test;
// GitHub@NDBlockConnect | BlockConnect@StarsailsClover

/**
 * Hostile-input regression across the v26.9 interop surface (v26.9-Alpha.9):
 * envelopes, network frames and limits, registry schema, host descriptors,
 * and hook keys. Every attack must fail closed with a typed refusal - none
 * may corrupt state, escape validation, or crash the caller's thread with an
 * unexpected exception type.
 *
 * @author BlockConnect@StarsailsClover
 */
class HostileInteropTest {

    // ---- event envelopes -------------------------------------------------

    @Test
    void envelopeTypeAttacksAreRefused() {
        for (String hostile : new String[] {null, "", "   ", ":noname",
                "nosource:", "A:b", "a b:c", "a:b\nc", "a:b\u0000",
                "../esc:ape"}) {
            assertThrows(Exception.class, () -> EventEnvelope.builder(hostile),
                    "type accepted: " + hostile);
        }
        // Header injection must not survive into the immutable map.
        EventEnvelope envelope = EventEnvelope.builder("ok:type").build();
        assertThrows(UnsupportedOperationException.class,
                () -> envelope.headers().put("k", "v"));
    }

    @Test
    void dispatchSurvivesHostileListenersAndNulls() {
        EnvelopeDispatch dispatch = new EnvelopeDispatch(null);
        assertThrows(Exception.class, () -> dispatch.register(null, e -> { },
                null, null));
        assertThrows(Exception.class, () -> dispatch.register("ok:t", null,
                null, null));
        // Posting null must be a typed refusal, not an NPE leaking upward.
        assertThrows(Exception.class, () -> dispatch.post(null));
        // A listener that mutates the cancelled flag on a non-cancellable
        // envelope cannot hijack other listeners' delivery decisions.
        dispatch.register("ok:t", EventEnvelope::cancel,
                com.aprism.api.EventPriority.HIGHEST, null);
        assertFalse(dispatch.post(EventEnvelope.builder("ok:t")
                .cancellable(false).build()));
    }

    // ---- network frames ---------------------------------------------------

    private static final NetworkCodec<byte[]> PASSTHROUGH = new NetworkCodec<>() {
        @Override
        public String id() {
            return "hostile:passthrough";
        }

        @Override
        public byte[] encode(byte[] value) {
            return value;
        }

        @Override
        public byte[] decode(byte[] payload) {
            return payload;
        }
    };

    @Test
    void networkFrameAttacksAreRefused() {
        for (String hostile : new String[] {null, "", ":", "a:", ":b",
                "UPPER:case", "a:b:c", "a/:b", "..:c"}) {
            assertThrows(Exception.class, () -> new NetworkEnvelope(1, "src",
                    NetworkDirection.CLIENT_TO_SERVER, hostile, null, new byte[0]),
                    "channel accepted: " + hostile);
        }
        assertThrows(Exception.class, () -> new NetworkEnvelope(0, "src",
                NetworkDirection.CLIENT_TO_SERVER, "a:b", null, new byte[0]));
        assertThrows(Exception.class, () -> new NetworkEnvelope(1, " ",
                NetworkDirection.CLIENT_TO_SERVER, "a:b", null, new byte[0]));
        assertThrows(Exception.class, () -> new NetworkEnvelope(1, "src",
                NetworkDirection.CLIENT_TO_SERVER, "a:b", null,
                new byte[com.aprism.loader.netinterop.NetworkEnvelope
                        .DEFAULT_MAX_PAYLOAD + 1]));
    }

    @Test
    void codecRegistryRefusesSpecAttacks() {
        CodecRegistry registry = new CodecRegistry();
        for (int hostileMax : new int[] {0, -1,
                com.aprism.loader.netinterop.NetworkEnvelope.DEFAULT_MAX_PAYLOAD + 1}) {
            assertThrows(Exception.class, () -> new CodecRegistry.ChannelSpec(
                    "a:b", "hostile:passthrough", hostileMax));
        }
        assertThrows(Exception.class, () -> new CodecRegistry.ChannelSpec(
                "a:b", null, 16));
        // First valid registration succeeds; a duplicate must be refused
        // instead of silently replacing the first codec.
        registry.register(new CodecRegistry.ChannelSpec("a:b",
                "hostile:passthrough", 16), PASSTHROUGH);
        assertThrows(Exception.class, () -> registry.register(
                new CodecRegistry.ChannelSpec("a:b", "hostile:passthrough", 16),
                PASSTHROUGH));
        assertThrows(Exception.class, () -> registry.encode("a:b", null));
    }

    // ---- registry schema --------------------------------------------------

    @Test
    void registrySchemaAttacksAreFailClosedPerEntry() {
        class Sink implements RegistrySchemaSink {
            int accepted;
            int rejected;
            @Override
            public boolean contribute(RegistrySchema.Kind kind,
                    ResourceKey id, Map<String, String> properties) {
                try {
                    new RegistrySchema.Entry(kind, id, properties);
                    accepted++;
                    return true;
                } catch (IllegalArgumentException refused) {
                    rejected++;
                    return false;
                }
            }
        }
        Sink sink = new Sink();
        for (Map<String, String> hostile : new java.util.ArrayList<>(List.of(
                Map.of("maxStack", "-1"),
                Map.of("maxStack", "99999"),
                Map.of("maxStack", "; DROP TABLE"),
                Map.of("luminance", "16"),
                Map.of("luminance", "-3"),
                Map.of("hardness", "NaN"),
                Map.of("hardness", "Infinity"),
                Map.of("unknown_prop", "1"),
                Map.of("factoryClass", "  ")))) {
            sink.contribute(RegistrySchema.Kind.ITEM,
                    ResourceKey.parse("aprism:atk"), hostile);
        }
        sink.contribute(RegistrySchema.Kind.BLOCK,
                ResourceKey.parse("aprism:atk"),
                Map.of("luminance", "99"));
        sink.contribute(RegistrySchema.Kind.ENTITY,
                ResourceKey.parse("aprism:atk"), Map.of());
        assertEquals(0, sink.accepted, "no hostile property set may be accepted");
        // 9 item-attribute attacks + 1 block attack + 1 entity attack: every
        // single contribution is refused.
        assertEquals(11, sink.rejected, "every hostile set must be refused");
    }

    // ---- host descriptors -------------------------------------------------

    @Test
    void hostDescriptorAttacksAreRefused() {
        for (String hostile : new String[] {null, "", "  "}) {
            assertThrows(Exception.class, () -> new HostDescriptor(hostile,
                    HostDescriptor.Kind.EMBEDDER, LiveContext.Side.CLIENT,
                    Set.of(HostCapability.COMMANDS)));
        }
        HostDiscovery discovery = new HostDiscovery();
        // An adapter without its capability declaration fails fast.
        assertThrows(Exception.class, () -> discovery.host(new HostDescriptor(
                        "h", HostDescriptor.Kind.EMBEDDER, LiveContext.Side.CLIENT,
                        Set.of()))
                .commands(specs -> AdapterReport.empty())
                .register());
        // Requests with hostile ids are refused at construction.
        for (String hostile : new String[] {null, "", "nocolon", "UP:x",
                "a:b:c"}) {
            assertThrows(Exception.class, () ->
                    new InputAdapter.KeyBindingRequest(hostile, "K", "c"));
        }
        assertThrows(Exception.class, () ->
                new SettingsGuiAdapter.SettingsScreenRequest(" ", List.of()));
    }

    // ---- hook keys --------------------------------------------------------

    @Test
    void hookRegistrySurvivesHostileKeys() {
        com.aprism.loader.lowlevel.MethodHookRegistry.clear();
        try {
            // Hostile keys must not throw on registration or on fire.
            String hostileKey = "ggb.a(Ladd;)V\n\u0000INJECTED";
            com.aprism.loader.lowlevel.MethodHookRegistry.register("ggb",
                    "a(Ladd;)V\n\u0000INJECTED", "", () -> { });
            assertFalse(com.aprism.loader.lowlevel.MethodHookRegistry
                    .hasAnyHookForClass("ggb\u0000INJECTED"));
            // Fire with a hostile key must be a no-op, not a crash.
            com.aprism.loader.lowlevel.MethodHookRegistry.fire(hostileKey
                    .substring(0, Math.min(4, hostileKey.length())));
            // The real key still works after hostile noise.
            java.util.concurrent.atomic.AtomicInteger fired =
                    new java.util.concurrent.atomic.AtomicInteger();
            com.aprism.loader.lowlevel.MethodHookRegistry.register("ggb", "a",
                    "(Ladd;)V", fired::incrementAndGet);
            com.aprism.loader.lowlevel.MethodHookRegistry.fire(
                    com.aprism.loader.lowlevel.MethodHookRegistry.hookKey(
                            "ggb", "a", "(Ladd;)V"));
            assertEquals(1, fired.get());
        } finally {
            com.aprism.loader.lowlevel.MethodHookRegistry.clear();
        }
    }

    // ---- combined fuzz: dispatch + envelopes -------------------------------

    @Test
    void combinedFuzzDoesNotCorruptDispatch() {
        EnvelopeDispatch dispatch = new EnvelopeDispatch(null);
        java.util.concurrent.atomic.AtomicInteger deliveries =
                new java.util.concurrent.atomic.AtomicInteger();
        dispatch.register("fuzz:t", e -> deliveries.incrementAndGet(),
                com.aprism.api.EventPriority.NORMAL, null);
        String[] typeFuzz = {"fuzz:t", "fuzz:t", "other:u", "fuzz:t",
                "\u0000:e", "", "fuzz:t"};
        for (String type : typeFuzz) {
            try {
                dispatch.post(EventEnvelope.builder(type)
                        .cancellable(true).payload(new Object()).build());
            } catch (IllegalArgumentException refusedType) {
                // fail-closed type validation is acceptable
            }
        }
        // Exactly the 4 well-formed "fuzz:t" posts delivered (the other three
        // are refused at type validation: "other:u" delivers 0, "\u0000:e" and
        // "" are rejected by the builder), and cancellation semantics were not
        // corrupted by the hostile mix.
        assertEquals(4, deliveries.get());
    }
}
