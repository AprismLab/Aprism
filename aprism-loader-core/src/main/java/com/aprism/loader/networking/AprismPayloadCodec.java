package com.aprism.loader.networking;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.logging.Logger;

/**
 * Bridge between Aprism's logical channels and Minecraft's single custom
 * payload type {@code aprism:net} (v26.10-Alpha.8).
 *
 * <p>Vanilla copies the registered payload codecs into an unmodifiable map at
 * class initialization. The class transformer rewrites the packet static
 * initializer's factory call to append our {@code TypeAndCodec} before that
 * copy happens, so both directions encode/decode the raw frame bytes without
 * referencing Minecraft types at loader compile time.
 *
 * @author AprismLab@StarsailsClover
 */
public final class AprismPayloadCodec {

    private static final Logger LOG = Logger.getLogger("aprism.networking");

    /** Wire payload identifier. */
    public static final String PAYLOAD_ID = "aprism:net";

    private static final String CUSTOM_PAYLOAD_CLASS =
            "net.minecraft.network.protocol.common.custom.CustomPacketPayload";
    private static final String CUSTOM_PAYLOAD_TYPE_CLASS =
            "net.minecraft.network.protocol.common.custom.CustomPacketPayload$Type";
    private static final String CUSTOM_PAYLOAD_FALLBACK_CLASS =
            "net.minecraft.network.protocol.common.custom.CustomPacketPayload$FallbackProvider";
    private static final String TYPE_AND_CODEC_CLASS =
            "net.minecraft.network.protocol.common.custom.CustomPacketPayload$TypeAndCodec";
    private static final String IDENTIFIER_CLASS = "net.minecraft.resources.Identifier";
    private static final String STREAM_CODEC_CLASS = "net.minecraft.network.codec.StreamCodec";
    private static final String SERVERBOUND_PACKET_CLASS =
            "net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket";
    private static final String CLIENTBOUND_PACKET_CLASS =
            "net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket";

    private static volatile CodecSurface surface;
    private static volatile boolean initFailed;

    private AprismPayloadCodec() {
    }

    /**
     * Data carried by a proxied {@code CustomPacketPayload}.
     */
    public static final class PayloadHandler implements InvocationHandler {
        private final AprismPayloadFrame frame;

        PayloadHandler(AprismPayloadFrame frame) {
            this.frame = frame;
        }

        /** @return the wrapped frame */
        public AprismPayloadFrame frame() {
            return frame;
        }

        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "type" -> payloadType();
                case "toString" -> "AprismPayloadFrame[" + frame.type()
                        + " channel=" + frame.channel()
                        + " protocol=" + frame.protocol()
                        + " bytes=" + frame.payload().length + "]";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == (args != null && args.length > 0 ? args[0] : null);
                default -> null;
            };
        }
    }

    private record CodecSurface(Class<?> customPayloadClass, Class<?> typeClass,
            Class<?> identifierClass, Class<?> streamCodecClass,
            Class<?> serverboundPacketClass, Class<?> clientboundPacketClass,
            Object payloadType, Object typeAndCodec) {
    }

    /**
     * Replacement for {@code CustomPacketPayload.codec(fallback, list)} in the
     * two custom-payload packet static initializers (v26.10-Alpha.8). Appends
     * Aprism's codec and delegates to the vanilla factory so the packet codec
     * map includes {@code aprism:net}.
     *
     * @param fallback vanilla fallback provider
     * @param list     original codec list
     * @return the resulting {@code StreamCodec}
     */
    @SuppressWarnings("rawtypes")
    public static Object wrapCodec(Object fallback, List list) {
        try {
            ClassLoader loader = AprismPayloadCodec.class.getClassLoader();
            Class<?> payloadClass = Class.forName(CUSTOM_PAYLOAD_CLASS, true, loader);
            Class<?> fallbackClass = Class.forName(CUSTOM_PAYLOAD_FALLBACK_CLASS, true, loader);
            java.lang.reflect.Method factory = payloadClass.getMethod(
                    "codec", fallbackClass, List.class);
            return factory.invoke(null, fallback, appendTypeAndCodec(list));
        } catch (Throwable t) {
            LOG.warning("AprismPayloadCodec: codec factory augmentation failed; "
                    + "falling back to vanilla codec list: " + t);
            try {
                ClassLoader loader = AprismPayloadCodec.class.getClassLoader();
                Class<?> payloadClass = Class.forName(CUSTOM_PAYLOAD_CLASS, true, loader);
                Class<?> fallbackClass = Class.forName(
                        CUSTOM_PAYLOAD_FALLBACK_CLASS, true, loader);
                return payloadClass.getMethod("codec", fallbackClass, List.class)
                        .invoke(null, fallback, list);
            } catch (Throwable fallbackFailure) {
                throw new IllegalStateException("vanilla custom payload codec failed",
                        fallbackFailure);
            }
        }
    }

    /**
     * Appends the Aprism {@code TypeAndCodec} to the list supplied to
     * {@code CustomPacketPayload.codec(...)}.
     *
     * @param list the original mutable codec list
     * @return a new list containing the original entries plus Aprism's codec
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    public static List appendTypeAndCodec(List list) {
        List result = new ArrayList(list == null ? List.of() : list);
        Object typeAndCodec = typeAndCodec();
        if (typeAndCodec != null && !result.contains(typeAndCodec)) {
            result.add(typeAndCodec);
        }
        return result;
    }

    /**
     * @return the constructed {@code TypeAndCodec}, or null when unavailable
     */
    public static Object typeAndCodec() {
        CodecSurface s = surface();
        return s == null ? null : s.typeAndCodec();
    }

    /**
     * @return the Aprism payload {@code Type}, or null when unavailable
     */
    public static Object payloadType() {
        CodecSurface s = surface();
        return s == null ? null : s.payloadType();
    }

    /**
     * Builds a Minecraft payload proxy carrying the frame.
     *
     * @param frame frame to wrap
     * @return the payload object, or null when the MC surface is unavailable
     */
    public static Object createPayload(AprismPayloadFrame frame) {
        Objects.requireNonNull(frame, "frame");
        CodecSurface s = surface();
        if (s == null) {
            return null;
        }
        ClassLoader loader = s.customPayloadClass().getClassLoader();
        return Proxy.newProxyInstance(loader,
                new Class<?>[] {s.customPayloadClass()},
                new PayloadHandler(frame));
    }

    /**
     * Extracts the Aprism frame from a proxied payload.
     *
     * @param payload candidate payload object
     * @return the frame, or null when the object is not an Aprism payload
     */
    public static AprismPayloadFrame extractFrame(Object payload) {
        if (payload == null || !Proxy.isProxyClass(payload.getClass())) {
            return null;
        }
        InvocationHandler handler = Proxy.getInvocationHandler(payload);
        if (handler instanceof PayloadHandler aprismHandler) {
            return aprismHandler.frame();
        }
        return null;
    }

    /**
     * @param packet clientbound or serverbound custom payload packet
     * @return the packet's payload object, or null when unavailable
     */
    public static Object payloadFromPacket(Object packet) {
        if (packet == null) {
            return null;
        }
        try {
            return packet.getClass().getMethod("payload").invoke(packet);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    /**
     * Builds a vanilla custom-payload packet around an Aprism payload.
     *
     * @param payload  the Aprism payload proxy
     * @param toClient true for {@code ClientboundCustomPayloadPacket}
     * @return the packet object, or null when unavailable
     */
    public static Object packetFor(Object payload, boolean toClient) {
        CodecSurface s = surface();
        if (s == null || payload == null) {
            return null;
        }
        try {
            Class<?> packetClass = toClient
                    ? s.clientboundPacketClass() : s.serverboundPacketClass();
            return packetClass.getConstructor(s.customPayloadClass()).newInstance(payload);
        } catch (ReflectiveOperationException | RuntimeException e) {
            LOG.warning("AprismPayloadCodec: packet construction failed: " + e);
            return null;
        }
    }

    /**
     * @return whether the reflective MC codec surface initialized successfully
     */
    public static boolean isAvailable() {
        return surface() != null;
    }

    private static CodecSurface surface() {
        CodecSurface current = surface;
        if (current != null || initFailed) {
            return current;
        }
        synchronized (AprismPayloadCodec.class) {
            if (surface != null) {
                return surface;
            }
            if (initFailed) {
                return null;
            }
            try {
                ClassLoader loader = AprismPayloadCodec.class.getClassLoader();
                Class<?> payloadClass = Class.forName(CUSTOM_PAYLOAD_CLASS, true, loader);
                Class<?> typeClass = Class.forName(CUSTOM_PAYLOAD_TYPE_CLASS, true, loader);
                Class<?> typeAndCodecClass = Class.forName(TYPE_AND_CODEC_CLASS, true, loader);
                Class<?> identifierClass = Class.forName(IDENTIFIER_CLASS, true, loader);
                Class<?> streamCodecClass = Class.forName(STREAM_CODEC_CLASS, true, loader);
                // Do not initialize the packet classes here: surface() runs
                // from inside their <clinit> via wrapCodec, and forcing
                // initialization would re-enter them recursively.
                Class<?> serverbound = Class.forName(SERVERBOUND_PACKET_CLASS, false, loader);
                Class<?> clientbound = Class.forName(CLIENTBOUND_PACKET_CLASS, false, loader);

                Object identifier = identifierClass
                        .getMethod("fromNamespaceAndPath", String.class, String.class)
                        .invoke(null, "aprism", "net");
                Object type = typeClass.getConstructor(identifierClass).newInstance(identifier);
                Object streamCodec = Proxy.newProxyInstance(
                        streamCodecClass.getClassLoader(),
                        new Class<?>[] {streamCodecClass},
                        new StreamCodecHandler());
                Object typeAndCodec = typeAndCodecClass
                        .getConstructor(typeClass, streamCodecClass)
                        .newInstance(type, streamCodec);
                surface = new CodecSurface(payloadClass, typeClass, identifierClass,
                        streamCodecClass, serverbound, clientbound, type, typeAndCodec);
                LOG.info("Aprism payload codec surface ready: " + PAYLOAD_ID);
                return surface;
            } catch (Throwable t) {
                initFailed = true;
                LOG.warning("Aprism payload codec surface unavailable (network bridge "
                        + "will fail closed): " + t);
                return null;
            }
        }
    }

    /** StreamCodec proxy writing/reading frame bytes via FriendlyByteBuf. */
    private static final class StreamCodecHandler implements InvocationHandler {
        @Override
        public Object invoke(Object proxy, Method method, Object[] args) {
            return switch (method.getName()) {
                case "encode" -> {
                    try {
                        AprismPayloadFrame frame = extractFrame(args[1]);
                        if (frame == null) {
                            throw new IllegalArgumentException(
                                    "not an Aprism payload: " + args[1]);
                        }
                        Object buf = args[0];
                        buf.getClass().getMethod("writeByteArray", byte[].class)
                                .invoke(buf, (Object) frame.encode());
                    } catch (ReflectiveOperationException | RuntimeException e) {
                        throw new IllegalStateException("Aprism payload encode failed: " + e, e);
                    }
                    yield null;
                }
                case "decode" -> {
                    try {
                        Object buf = args[0];
                        byte[] bytes = (byte[]) buf.getClass().getMethod("readByteArray")
                                .invoke(buf);
                        yield createPayload(AprismPayloadFrame.decode(bytes));
                    } catch (Throwable e) {
                        LOG.warning("Aprism payload decode failed; dropping frame: " + e);
                        yield createPayload(AprismPayloadFrame.reject(
                                "malformed-frame:" + e.getClass().getSimpleName()));
                    }
                }
                case "toString" -> "AprismStreamCodec[" + PAYLOAD_ID + "]";
                case "hashCode" -> System.identityHashCode(proxy);
                case "equals" -> proxy == (args != null && args.length > 0 ? args[0] : null);
                default -> null;
            };
        }
    }
}