package com.aprism.loader.networking;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import com.aprism.api.AprismEventBus;
import com.aprism.api.gameevent.WorldLoadEvent;
import com.aprism.api.gameevent.WorldUnloadEvent;
import com.aprism.api.networking.NetworkDirection;
import com.aprism.api.networking.NetworkPacket;
import com.aprism.api.networking.NetworkTransport;
import com.aprism.api.networking.PacketChannel;
import com.aprism.loader.contentbind.LiveInstanceDiscovery;

/**
 * Production network bridge moving Aprism channel packets over Minecraft's
 * single {@code aprism:net} custom payload (v26.10-Alpha.8).
 *
 * <p>Handshake: the client sends HELLO on world load; a compatible server
 * replies HELLO_ACK and remembers that listener as an established peer. A
 * protocol mismatch receives REJECT and explicit logs; a vanilla/missing peer
 * never acknowledges, so outbound sends fail closed with a clear refusal
 * instead of silently disappearing. In an integrated-server client JVM the
 * same bridge handles both directions because both listeners share the JVM.
 *
 * @author AprismLab@StarsailsClover
 */
public final class AprismNetworkBridge {

    private static final Logger LOG = Logger.getLogger("aprism.networking");

    private static volatile AprismNetworkBridge active;

    /** Per-process protocol version (diagnostic override via system property). */
    public static final String PROTOCOL_PROPERTY = "aprism.network.protocol";

    private final NetworkingRegistry registry;
    private final String side;
    private final int protocolVersion;

    private final Set<Object> serverPeers = ConcurrentHashMap.newKeySet();
    private volatile long worldEpoch;
    private volatile boolean clientPeerEstablished;
    private volatile boolean clientPeerRejected;
    private volatile int remoteProtocol = -1;
    private volatile String rejectReason = "";

    /**
     * @param registry        shared networking registry
     * @param side            distribution side ({@code client} or {@code server})
     */
    public AprismNetworkBridge(NetworkingRegistry registry, String side) {
        this.registry = registry;
        this.side = side == null ? "client" : side;
        this.protocolVersion = resolveProtocolVersion();
    }

    /**
     * Installs the active bridge that core Mixins call into.
     *
     * @param bridge bridge to activate
     */
    public static void activate(AprismNetworkBridge bridge) {
        active = bridge;
    }

    /**
     * Clears the active bridge if it matches.
     *
     * @param bridge bridge being shut down
     */
    public static void deactivate(AprismNetworkBridge bridge) {
        if (active == bridge) {
            active = null;
        }
    }

    /**
     * Entry point called by client/server custom-payload Mixins.
     *
     * @param listener packet listener instance
     * @param packet   clientbound or serverbound custom payload packet
     * @return true when Aprism consumed the payload (Mixin cancels vanilla)
     */
    public static boolean handleInboundPacket(Object listener, Object packet) {
        AprismNetworkBridge bridge = active;
        if (bridge == null) {
            return false;
        }
        Object payload = AprismPayloadCodec.payloadFromPacket(packet);
        AprismPayloadFrame frame = AprismPayloadCodec.extractFrame(payload);
        if (frame == null) {
            return false;
        }
        try {
            bridge.receive(listener, frame);
        } catch (Throwable t) {
            LOG.warning("Network inbound handling failed (frame dropped): " + t);
        }
        return true;
    }

    /**
     * Attaches the Minecraft transport and world-lifecycle handshake triggers.
     *
     * @param installer transport installer bound to the registry
     * @param eventBus  shared event bus
     */
    public void attach(NetworkTransportInstaller installer, AprismEventBus eventBus) {
        installer.setTransport(new PacketTransport());
        if (eventBus != null) {
            eventBus.register(WorldLoadEvent.class, event -> onWorldLoad());
            eventBus.register(WorldUnloadEvent.class, event -> onWorldUnload());
        }
        LOG.info("Aprism network bridge attached: side=" + side
                + ", protocol=" + protocolVersion);
    }

    /**
     * Detaches the transport and resets handshake state.
     */
    public void shutdown() {
        registry.attachTransport(null);
        serverPeers.clear();
        clientPeerEstablished = false;
        clientPeerRejected = false;
        remoteProtocol = -1;
        rejectReason = "";
        deactivate(this);
    }

    /** @return local protocol version */
    public int getProtocolVersion() {
        return protocolVersion;
    }

    /** @return whether the server side has any established Aprism client */
    public boolean hasServerPeer() {
        return !serverPeers.isEmpty();
    }

    /** @return whether the client side completed the handshake */
    public boolean isClientPeerEstablished() {
        return clientPeerEstablished;
    }

    /** @return whether the client received a handshake rejection */
    public boolean isClientPeerRejected() {
        return clientPeerRejected;
    }

    /** @return last rejection reason, or empty */
    public String getRejectReason() {
        return rejectReason;
    }

    private void onWorldLoad() {
        long epoch = ++worldEpoch;
        serverPeers.clear();
        clientPeerEstablished = false;
        clientPeerRejected = false;
        remoteProtocol = -1;
        rejectReason = "";
        if ("client".equals(side)) {
            scheduleClientHello(epoch);
        }
    }

    private void onWorldUnload() {
        worldEpoch++;
        serverPeers.clear();
        clientPeerEstablished = false;
        clientPeerRejected = false;
        remoteProtocol = -1;
        rejectReason = "";
    }

    /**
     * WorldLoadEvent fires from {@code setLevel} before the local player and
     * connection are installed; poll briefly for the client listener on a
     * daemon thread instead of refusing the handshake prematurely.
     */
    private void scheduleClientHello(long epoch) {
        Thread t = new Thread(() -> {
            for (int i = 0; i < 300; i++) {
                if (epoch != worldEpoch) {
                    return;
                }
                Object clientListener = LiveInstanceDiscovery.clientPacketListener();
                if (clientListener != null) {
                    if (sendFrameToListener(clientListener,
                            AprismPayloadFrame.hello(protocolVersion), false)) {
                        LOG.info("Aprism network HELLO sent to server (protocol="
                                + protocolVersion + ")");
                    } else {
                        LOG.warning("Cannot send Aprism HELLO: client transport rejected packet");
                    }
                    return;
                }
                try {
                    Thread.sleep(100);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            LOG.warning("Cannot send Aprism HELLO: client connection did not become ready");
        }, "aprism-network-hello");
        t.setDaemon(true);
        t.start();
    }

    private void receive(Object listener, AprismPayloadFrame frame) {
        boolean fromServerSide = isServerListener(listener);
        switch (frame.type()) {
            case HELLO -> {
                if (!fromServerSide) {
                    LOG.warning("Ignoring client-side HELLO frame");
                    return;
                }
                if (frame.protocol() != protocolVersion) {
                    String reason = "protocol-mismatch: local=" + protocolVersion
                            + ", remote=" + frame.protocol();
                    LOG.warning("Rejecting Aprism peer: " + reason);
                    sendFrameToListener(listener,
                            AprismPayloadFrame.reject(reason), true);
                    return;
                }
                serverPeers.add(listener);
                LOG.info("Aprism network handshake established with client (protocol="
                        + protocolVersion + ")");
                sendFrameToListener(listener,
                        AprismPayloadFrame.helloAck(protocolVersion), true);
            }
            case HELLO_ACK -> {
                if (fromServerSide) {
                    LOG.warning("Ignoring server-side HELLO_ACK frame");
                    return;
                }
                if (frame.protocol() != protocolVersion) {
                    clientPeerRejected = true;
                    clientPeerEstablished = false;
                    rejectReason = "protocol-mismatch: local=" + protocolVersion
                            + ", remote=" + frame.protocol();
                    LOG.warning("Rejecting Aprism server: " + rejectReason);
                    return;
                }
                clientPeerEstablished = true;
                clientPeerRejected = false;
                remoteProtocol = frame.protocol();
                LOG.info("Aprism network handshake established with server (protocol="
                        + protocolVersion + ")");
            }
            case REJECT -> {
                String reason = frame.reasonText();
                rejectReason = reason;
                if (fromServerSide) {
                    LOG.warning("Aprism client rejected handshake: " + reason);
                    serverPeers.remove(listener);
                } else {
                    clientPeerRejected = true;
                    clientPeerEstablished = false;
                    LOG.warning("Aprism server rejected handshake: " + reason);
                }
            }
            case DATA -> {
                if (fromServerSide) {
                    if (!serverPeers.contains(listener)) {
                        LOG.warning("Dropping Aprism DATA before server handshake");
                        return;
                    }
                    deliverData(frame, NetworkDirection.CLIENT_TO_SERVER);
                } else {
                    if (!clientPeerEstablished) {
                        LOG.warning("Dropping Aprism DATA before client handshake");
                        return;
                    }
                    if (frame.protocol() != protocolVersion) {
                        LOG.warning("Dropping Aprism DATA with protocol mismatch: local="
                                + protocolVersion + ", remote=" + frame.protocol());
                        return;
                    }
                    deliverData(frame, NetworkDirection.SERVER_TO_CLIENT);
                }
            }
            default -> {
                // exhaustive enum; unreachable
            }
        }
    }

    private void deliverData(AprismPayloadFrame frame, NetworkDirection direction) {
        String channelId = frame.channel();
        if (!registry.isChannelRegistered(channelId)) {
            LOG.warning("Dropping Aprism frame for unregistered channel: " + channelId);
            return;
        }
        PacketChannel channel = PacketChannel.of(channelId);
        byte[] payload = frame.payload();
        registry.deliver(new NetworkPacket(channel, payload), direction);
    }

    private boolean sendFrameToListener(Object listener, AprismPayloadFrame frame,
            boolean toClient) {
        try {
            Object payload = AprismPayloadCodec.createPayload(frame);
            Object packet = AprismPayloadCodec.packetFor(payload, toClient);
            if (packet == null) {
                return false;
            }
            Method send = findMethod(listener.getClass(), "send", 1);
            if (send == null) {
                LOG.warning("Network transport: listener has no send(Packet) method: "
                        + listener.getClass().getName());
                return false;
            }
            send.setAccessible(true);
            send.invoke(listener, packet);
            return true;
        } catch (Throwable t) {
            if (t instanceof java.lang.reflect.InvocationTargetException ite
                    && ite.getCause() != null) {
                LOG.warning("Network send failed: " + ite.getCause());
            } else {
                LOG.warning("Network send failed: " + t);
            }
            return false;
        }
    }

    private static boolean isServerListener(Object listener) {
        if (listener == null) {
            return false;
        }
        String name = listener.getClass().getName();
        return name.startsWith("net.minecraft.server.")
                || name.contains("ServerCommonPacketListener")
                || name.contains("ServerGamePacketListener");
    }

    private static Method findMethod(Class<?> type, String name, int paramCount) {
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == paramCount) {
                    return m;
                }
            }
        }
        return null;
    }

    private static int resolveProtocolVersion() {
        String raw = System.getProperty(PROTOCOL_PROPERTY);
        if (raw != null && !raw.isBlank()) {
            try {
                int parsed = Integer.parseInt(raw.trim());
                if (parsed > 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignored) {
                // fall through to default
            }
        }
        return AprismPayloadFrame.PROTOCOL_VERSION;
    }

    /** Minecraft custom-payload transport implementation. */
    private final class PacketTransport implements NetworkTransport {

        @Override
        public boolean isAvailable() {
            if (LiveInstanceDiscovery.clientPacketListener() != null) {
                return true;
            }
            return !serverPeers.isEmpty();
        }

        @Override
        public boolean send(NetworkPacket packet, NetworkDirection direction) {
            if (direction == NetworkDirection.CLIENT_TO_SERVER) {
                if (clientPeerRejected) {
                    LOG.warning("Refusing C2S send on " + packet.channelId()
                            + ": peer rejected handshake (" + rejectReason + ")");
                    return false;
                }
                if (!clientPeerEstablished) {
                    LOG.warning("Refusing C2S send on " + packet.channelId()
                            + ": Aprism peer not negotiated (missing peer or handshake pending)");
                    return false;
                }
                Object clientListener = LiveInstanceDiscovery.clientPacketListener();
                if (clientListener == null) {
                    LOG.warning("Refusing C2S send on " + packet.channelId()
                            + ": client connection unavailable");
                    return false;
                }
                AprismPayloadFrame frame = AprismPayloadFrame.data(protocolVersion,
                        packet.channelId(), packet.payload());
                boolean sent = sendFrameToListener(clientListener, frame, false);
                if (sent) {
                    LOG.info("Network C2S send channel=" + packet.channelId()
                            + " bytes=" + packet.payloadLength());
                }
                return sent;
            }
            if (serverPeers.isEmpty()) {
                LOG.warning("Refusing S2C send on " + packet.channelId()
                        + ": no established Aprism client peer");
                return false;
            }
            AprismPayloadFrame frame = AprismPayloadFrame.data(protocolVersion,
                    packet.channelId(), packet.payload());
            boolean any = false;
            for (Object peer : serverPeers) {
                any |= sendFrameToListener(peer, frame, true);
            }
            if (any) {
                LOG.info("Network S2C send channel=" + packet.channelId()
                        + " bytes=" + packet.payloadLength());
            }
            return any;
        }

        @Override
        public void deliver(NetworkPacket packet, NetworkDirection direction) {
            registry.deliver(packet, direction);
        }
    }
}