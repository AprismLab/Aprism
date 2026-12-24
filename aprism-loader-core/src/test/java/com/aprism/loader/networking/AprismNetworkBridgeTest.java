package com.aprism.loader.networking;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Tests for {@link AprismNetworkBridge} (v26.10-Alpha.8).
 *
 * @author AprismLab@StarsailsClover
 */
class AprismNetworkBridgeTest {

    @AfterEach
    void tearDown() {
        System.clearProperty(AprismNetworkBridge.PROTOCOL_PROPERTY);
    }

    @Test
    void protocolVersionDefaultsAndHonoursDiagnosticOverride() {
        AprismNetworkBridge defaults = new AprismNetworkBridge(
                new NetworkingRegistry(), "client");
        assertThat(defaults.getProtocolVersion())
                .isEqualTo(AprismPayloadFrame.PROTOCOL_VERSION);

        System.setProperty(AprismNetworkBridge.PROTOCOL_PROPERTY, "7");
        AprismNetworkBridge override = new AprismNetworkBridge(
                new NetworkingRegistry(), "server");
        assertThat(override.getProtocolVersion()).isEqualTo(7);
    }

    @Test
    void inactiveBridgeDoesNotConsumePackets() {
        assertThat(AprismNetworkBridge.handleInboundPacket(new Object(), new Object()))
                .isFalse();
    }

    @Test
    void shutdownDeactivatesOnlyMatchingBridge() {
        AprismNetworkBridge first = new AprismNetworkBridge(
                new NetworkingRegistry(), "client");
        AprismNetworkBridge.activate(first);
        first.shutdown();
        assertThat(AprismNetworkBridge.handleInboundPacket(new Object(), new Object()))
                .isFalse();
    }
}