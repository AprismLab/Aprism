package com.aprism.api.networking;

import java.util.List;

/**
 * Loader-facing packet channel registry (v26.10-Alpha.1). Mirrors the
 * loader-core {@code NetworkingRegistry} surface so loader-support
 * extensions can register channels, subscribe listeners, send packets and
 * deliver inbound packets without depending on loader-core classes.
 *
 * <p>The registry is fail-closed: sending on an unregistered channel or
 * without an available transport returns {@code false}; a throwing
 * listener never aborts delivery to the remaining listeners.
 *
 * @author BlockConnect@StarsailsClover
 */
public interface NetworkRegistry {

    /**
     * Registers a channel. Duplicate registration of the same id is refused.
     *
     * @param channel the channel to register
     * @return the registered channel
     * @throws IllegalArgumentException when the channel id is already registered
     */
    PacketChannel registerChannel(PacketChannel channel);

    /**
     * @param channelId the channel id
     * @return true when the channel is registered
     */
    boolean isChannelRegistered(String channelId);

    /**
     * @return the ids of all registered channels
     */
    List<String> getChannelIds();

    /**
     * Subscribes a listener to a registered channel.
     *
     * @param channelId the channel id
     * @param listener the listener
     * @throws IllegalArgumentException when the channel is not registered
     */
    void addListener(String channelId, NetworkListener listener);

    /**
     * Removes a listener from a channel.
     *
     * @param channelId the channel id
     * @param listener the listener
     */
    void removeListener(String channelId, NetworkListener listener);

    /**
     * Sends a packet on its channel (fail-closed).
     *
     * @param packet the packet to send
     * @param direction the travel direction
     * @return true when the transport accepted the packet for delivery
     */
    boolean send(NetworkPacket packet, NetworkDirection direction);

    /**
     * Delivers an inbound packet to the channel's listeners.
     *
     * @param packet the received packet
     * @param direction the direction the packet travelled
     */
    void deliver(NetworkPacket packet, NetworkDirection direction);
}