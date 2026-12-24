package com.aprism.loader.networking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.junit.jupiter.api.Test;

/**
 * Tests for the Aprism wire frame (v26.10-Alpha.8).
 *
 * @author AprismLab@StarsailsClover
 */
class AprismPayloadFrameTest {

    @Test
    void encodesAndDecodesDataFrame() {
        byte[] body = "hello".getBytes(StandardCharsets.UTF_8);
        AprismPayloadFrame original = AprismPayloadFrame.data(
                AprismPayloadFrame.PROTOCOL_VERSION, "examplemod:smoke", body);

        AprismPayloadFrame decoded = AprismPayloadFrame.decode(original.encode());

        assertThat(decoded.protocol()).isEqualTo(AprismPayloadFrame.PROTOCOL_VERSION);
        assertThat(decoded.type()).isEqualTo(AprismPayloadFrame.FrameType.DATA);
        assertThat(decoded.channel()).isEqualTo("examplemod:smoke");
        assertThat(decoded.payload()).isEqualTo(body);
    }

    @Test
    void encodesHandshakeAndRejectFrames() {
        assertThat(AprismPayloadFrame.decode(
                AprismPayloadFrame.hello(1).encode()).type())
                .isEqualTo(AprismPayloadFrame.FrameType.HELLO);
        assertThat(AprismPayloadFrame.decode(
                AprismPayloadFrame.helloAck(1).encode()).type())
                .isEqualTo(AprismPayloadFrame.FrameType.HELLO_ACK);
        AprismPayloadFrame reject = AprismPayloadFrame.decode(
                AprismPayloadFrame.reject("protocol-mismatch").encode());
        assertThat(reject.type()).isEqualTo(AprismPayloadFrame.FrameType.REJECT);
        assertThat(reject.reasonText()).isEqualTo("protocol-mismatch");
    }

    @Test
    void payloadAccessorReturnsDefensiveCopy() {
        byte[] body = new byte[] {1, 2, 3};
        AprismPayloadFrame frame = AprismPayloadFrame.data(1, "a:b", body);
        byte[] copy = frame.payload();
        copy[0] = 99;
        assertThat(frame.payload()).isEqualTo(new byte[] {1, 2, 3});
    }

    @Test
    void rejectsMalformedAndOversizedFrames() {
        assertThatThrownBy(() -> AprismPayloadFrame.decode(null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AprismPayloadFrame.decode(new byte[] {1, 2}))
                .isInstanceOf(IllegalArgumentException.class);
        byte[] valid = AprismPayloadFrame.data(1, "a:b", new byte[0]).encode();
        byte[] truncated = Arrays.copyOf(valid, valid.length - 1);
        assertThatThrownBy(() -> AprismPayloadFrame.decode(truncated))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> AprismPayloadFrame.data(
                1, "a:b", new byte[AprismPayloadFrame.MAX_PAYLOAD + 1]))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void appendTypeAndCodecIsNullSafeWithoutMinecraftSurface() {
        // Unit test classpath has no Minecraft networking classes; the helper
        // must fail closed without throwing and preserve the original list.
        java.util.List<Object> input = new java.util.ArrayList<>(
                java.util.List.of("original"));
        @SuppressWarnings("unchecked")
        java.util.List<Object> result =
                (java.util.List<Object>) AprismPayloadCodec.appendTypeAndCodec(input);
        assertThat(result).containsExactly("original");
    }
}