package com.aprism.loader.networking;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * Transport-neutral wire frame inside the single {@code aprism:net} custom
 * payload (v26.10-Alpha.8).
 *
 * <p>Wire layout: protocol int, frame type byte, channel UTF, payload length
 * int, payload bytes. Hello/ack/reject frames use the internal
 * {@code aprism:handshake} channel. The frame is bounded to fit inside the
 * vanilla server-bound custom payload limit (32767 bytes).
 *
 * @param protocol wire protocol version
 * @param type     frame kind
 * @param channel  logical Aprism channel id (or {@code aprism:handshake})
 * @param payload  raw payload bytes
 * @author AprismLab@StarsailsClover
 */
public record AprismPayloadFrame(int protocol, FrameType type, String channel,
        byte[] payload) {

    /** Current Aprism wire protocol version. */
    public static final int PROTOCOL_VERSION = 1;

    /** Internal channel used by handshake frames. */
    public static final String HANDSHAKE_CHANNEL = "aprism:handshake";

    /** Hard upper bound on a single payload body (fits serverbound 32767 limit). */
    public static final int MAX_PAYLOAD = 30000;

    /** Maximum accepted channel id length. */
    public static final int MAX_CHANNEL_LENGTH = 128;

    /** Frame types carried inside the {@code aprism:net} payload. */
    public enum FrameType {
        HELLO(0), HELLO_ACK(1), DATA(2), REJECT(3);

        private final int code;

        FrameType(int code) {
            this.code = code;
        }

        /**
         * @param code wire code
         * @return the matching frame type
         * @throws IllegalArgumentException when the code is unknown
         */
        public static FrameType fromCode(int code) {
            for (FrameType type : values()) {
                if (type.code == code) {
                    return type;
                }
            }
            throw new IllegalArgumentException("unknown frame type: " + code);
        }

        /** @return wire code */
        public int code() {
            return code;
        }
    }

    /**
     * Validates the frame fields.
     */
    public AprismPayloadFrame {
        if (type == null) {
            throw new IllegalArgumentException("type must not be null");
        }
        if (channel == null || channel.isBlank() || channel.length() > MAX_CHANNEL_LENGTH) {
            throw new IllegalArgumentException("invalid channel: " + channel);
        }
        if (payload == null) {
            throw new IllegalArgumentException("payload must not be null");
        }
        if (payload.length > MAX_PAYLOAD) {
            throw new IllegalArgumentException("payload exceeds limit: " + payload.length);
        }
        payload = Arrays.copyOf(payload, payload.length);
    }

    /** @return a defensive payload copy */
    @Override
    public byte[] payload() {
        return Arrays.copyOf(payload, payload.length);
    }

    /**
     * Builds a handshake HELLO frame.
     *
     * @param protocol protocol version
     * @return the frame
     */
    public static AprismPayloadFrame hello(int protocol) {
        return new AprismPayloadFrame(protocol, FrameType.HELLO,
                HANDSHAKE_CHANNEL, new byte[0]);
    }

    /**
     * Builds a handshake HELLO_ACK frame.
     *
     * @param protocol protocol version
     * @return the frame
     */
    public static AprismPayloadFrame helloAck(int protocol) {
        return new AprismPayloadFrame(protocol, FrameType.HELLO_ACK,
                HANDSHAKE_CHANNEL, new byte[0]);
    }

    /**
     * Builds a handshake REJECT frame with a UTF-8 reason payload.
     *
     * @param reason rejection reason
     * @return the frame
     */
    public static AprismPayloadFrame reject(String reason) {
        return new AprismPayloadFrame(PROTOCOL_VERSION, FrameType.REJECT,
                HANDSHAKE_CHANNEL,
                (reason == null ? "" : reason).getBytes(StandardCharsets.UTF_8));
    }

    /**
     * Builds a DATA frame.
     *
     * @param protocol protocol version
     * @param channel logical channel
     * @param bytes payload bytes
     * @return the frame
     */
    public static AprismPayloadFrame data(int protocol, String channel, byte[] bytes) {
        return new AprismPayloadFrame(protocol, FrameType.DATA, channel,
                bytes == null ? new byte[0] : bytes);
    }

    /**
     * Encodes this frame to bytes.
     *
     * @return encoded wire bytes
     */
    public byte[] encode() {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream(
                    16 + channel.length() + payload.length);
            DataOutputStream data = new DataOutputStream(out);
            data.writeInt(protocol);
            data.writeByte(type.code());
            byte[] channelBytes = channel.getBytes(StandardCharsets.UTF_8);
            data.writeInt(channelBytes.length);
            data.write(channelBytes);
            data.writeInt(payload.length);
            data.write(payload);
            data.flush();
            return out.toByteArray();
        } catch (IOException impossible) {
            throw new IllegalStateException("in-memory frame encode failed", impossible);
        }
    }

    /**
     * Decodes a frame from bytes.
     *
     * @param bytes encoded bytes
     * @return decoded frame
     * @throws IllegalArgumentException on malformed or oversized input
     */
    public static AprismPayloadFrame decode(byte[] bytes) {
        if (bytes == null || bytes.length < 9 || bytes.length > MAX_PAYLOAD + 512) {
            throw new IllegalArgumentException("invalid frame size: "
                    + (bytes == null ? -1 : bytes.length));
        }
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
            int protocol = in.readInt();
            FrameType type = FrameType.fromCode(in.readUnsignedByte());
            int channelLen = in.readInt();
            if (channelLen <= 0 || channelLen > MAX_CHANNEL_LENGTH * 4) {
                throw new IllegalArgumentException("invalid channel length: " + channelLen);
            }
            byte[] channelBytes = new byte[channelLen];
            in.readFully(channelBytes);
            String channel = new String(channelBytes, StandardCharsets.UTF_8);
            int payloadLen = in.readInt();
            if (payloadLen < 0 || payloadLen > MAX_PAYLOAD
                    || payloadLen > in.available()) {
                throw new IllegalArgumentException("invalid payload length: " + payloadLen);
            }
            byte[] payload = new byte[payloadLen];
            in.readFully(payload);
            if (in.available() != 0) {
                throw new IllegalArgumentException("trailing bytes: " + in.available());
            }
            return new AprismPayloadFrame(protocol, type, channel, payload);
        } catch (IOException | IllegalArgumentException e) {
            throw new IllegalArgumentException("malformed Aprism frame: " + e.getMessage(), e);
        }
    }

    /**
     * @param reason payload decoded as UTF-8 rejection reason
     * @return the reason text
     */
    public String reasonText() {
        return new String(payload, StandardCharsets.UTF_8);
    }
}