/*
 * Copyright (C) 2026 The MegaMek Team. All Rights Reserved.
 *
 * This file is part of MekHQ.
 *
 * MekHQ is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License (GPL),
 * version 3 or (at your option) any later version,
 * as published by the Free Software Foundation.
 *
 * MekHQ is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty
 * of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU General Public License for more details.
 *
 * A copy of the GPL should have been included with this project;
 * if not, see <https://www.gnu.org/licenses/>.
 *
 * NOTICE: The MegaMek organization is a non-profit group of volunteers
 * creating free software for the BattleTech community.
 *
 * MechWarrior, BattleMech, `Mech and AeroTech are registered trademarks
 * of The Topps Company, Inc. All Rights Reserved.
 *
 * Catalyst Game Labs and the Catalyst Game Labs logo are trademarks of
 * InMediaRes Productions, LLC.
 *
 * MechWarrior Copyright Microsoft Corporation. MekHQ was created under
 * Microsoft's "Game Content Usage Rules"
 * <https://www.xbox.com/en-US/developers/rules> and it is not endorsed by or
 * affiliated with Microsoft.
 */
package mekhq.session;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import mekhq.session.SessionMessage.Bye;
import mekhq.session.SessionMessage.GmPresence;
import mekhq.session.SessionMessage.Hello;
import mekhq.session.SessionMessage.HostStatus;
import mekhq.session.SessionMessage.LookHere;
import mekhq.session.SessionMessage.Ping;
import mekhq.session.SessionMessage.Pong;
import mekhq.session.SessionMessage.Presence;
import mekhq.session.SessionMessage.Reject;
import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.SnapshotRequest;
import mekhq.session.SessionMessage.Welcome;

/**
 * Turns session messages into bytes and back.
 *
 * <p>One frame on the wire is: a 4-byte header length, the header as JSON, an 8-byte payload length, then the
 * payload. The header is the message with a {@code type} field added. Only a {@link Snapshot} carries a payload, which
 * is the gzipped campaign save.</p>
 *
 * <p>Nothing here uses Java object serialization, so a frame can never make the reader build an object of the
 * sender's choosing.</p>
 */
public final class SessionCodec {
    private static final String TYPE_FIELD = "type";
    private static final int COPY_BUFFER_BYTES = 64 * 1024;
    private static final byte[] NO_PAYLOAD = new byte[0];

    private static final ObjectMapper MAPPER = new ObjectMapper()
          .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

    /** The name each kind of message carries in its {@code type} field. */
    private enum MessageType {
        HELLO(Hello.class),
        WELCOME(Welcome.class),
        REJECT(Reject.class),
        SNAPSHOT(Snapshot.class),
        SNAPSHOT_REQUEST(SnapshotRequest.class),
        HOST_STATUS(HostStatus.class),
        PRESENCE(Presence.class),
        GM_PRESENCE(GmPresence.class),
        LOOK_HERE(LookHere.class),
        PING(Ping.class),
        PONG(Pong.class),
        BYE(Bye.class);

        private final Class<? extends SessionMessage> messageClass;

        MessageType(Class<? extends SessionMessage> messageClass) {
            this.messageClass = messageClass;
        }

        private static MessageType of(SessionMessage message) {
            for (MessageType type : values()) {
                if (type.messageClass == message.getClass()) {
                    return type;
                }
            }
            throw new IllegalArgumentException("No wire type for " + message.getClass().getName());
        }
    }

    private SessionCodec() {
        // Static helpers only
    }

    /**
     * Writes one message with no payload.
     *
     * @param stream  where to write
     * @param message the message
     *
     * @throws IOException if the stream cannot be written
     */
    public static void write(OutputStream stream, SessionMessage message) throws IOException {
        write(stream, message, NO_PAYLOAD);
    }

    /**
     * Writes one message and its payload, then flushes the stream.
     *
     * @param stream  where to write
     * @param message the message
     * @param payload the payload; empty for every message except a {@link Snapshot}
     *
     * @throws IOException if the stream cannot be written, or the frame breaks a size limit
     */
    public static void write(OutputStream stream, SessionMessage message, byte[] payload) throws IOException {
        if ((payload.length > 0) && !(message instanceof Snapshot)) {
            throw new SessionProtocolException("Only a snapshot may carry a payload");
        }
        if (payload.length > SessionLimits.MAX_PAYLOAD_BYTES) {
            throw new SessionProtocolException("Payload of " + payload.length + " bytes is over the limit");
        }
        ObjectNode header = MAPPER.valueToTree(message);
        header.put(TYPE_FIELD, MessageType.of(message).name());
        byte[] headerBytes = MAPPER.writeValueAsBytes(header);
        if (headerBytes.length > SessionLimits.MAX_HEADER_BYTES) {
            throw new SessionProtocolException("Header of " + headerBytes.length + " bytes is over the limit");
        }

        DataOutputStream data = new DataOutputStream(stream);
        data.writeInt(headerBytes.length);
        data.write(headerBytes);
        data.writeLong(payload.length);
        data.write(payload);
        data.flush();
    }

    /**
     * Reads one frame, waiting until all of it has arrived.
     *
     * @param stream         where to read from
     * @param acceptsPayload {@code false} to refuse any payload, before setting aside memory for it
     *
     * @return the message and its payload
     *
     * @throws EOFException             if the stream ends before or inside a frame
     * @throws SessionProtocolException if the frame breaks a size limit or cannot be understood
     * @throws IOException              if the stream cannot be read
     */
    public static SessionFrame read(InputStream stream, boolean acceptsPayload) throws IOException {
        DataInputStream data = new DataInputStream(stream);

        int headerLength = data.readInt();
        if ((headerLength <= 0) || (headerLength > SessionLimits.MAX_HEADER_BYTES)) {
            throw new SessionProtocolException("Header length " + headerLength + " is outside the limits");
        }
        byte[] headerBytes = new byte[headerLength];
        data.readFully(headerBytes);
        SessionMessage message = parseHeader(headerBytes);

        long payloadLength = data.readLong();
        if ((payloadLength < 0) || (payloadLength > SessionLimits.MAX_PAYLOAD_BYTES)) {
            throw new SessionProtocolException("Payload length " + payloadLength + " is outside the limits");
        }
        if ((payloadLength > 0) && !acceptsPayload) {
            throw new SessionProtocolException("A payload of " + payloadLength + " bytes is not accepted here");
        }
        if ((payloadLength > 0) && !(message instanceof Snapshot)) {
            throw new SessionProtocolException("Only a snapshot may carry a payload");
        }
        byte[] payload = new byte[(int) payloadLength];
        data.readFully(payload);
        return new SessionFrame(message, payload);
    }

    private static SessionMessage parseHeader(byte[] headerBytes) throws SessionProtocolException {
        try {
            JsonNode header = MAPPER.readTree(headerBytes);
            if ((header == null) || !header.isObject() || !header.hasNonNull(TYPE_FIELD)) {
                throw new SessionProtocolException("Header has no type");
            }
            MessageType type = MessageType.valueOf(header.get(TYPE_FIELD).asText());
            SessionMessage message = MAPPER.treeToValue(header, type.messageClass);
            if (message == null) {
                throw new SessionProtocolException("Header is empty");
            }
            return message;
        } catch (JsonProcessingException | IllegalArgumentException exception) {
            throw new SessionProtocolException("Header cannot be read", exception);
        } catch (SessionProtocolException exception) {
            throw exception;
        } catch (IOException exception) {
            throw new SessionProtocolException("Header cannot be read", exception);
        }
    }

    /**
     * Gzips a block of bytes.
     *
     * @param plain the bytes to compress
     *
     * @return the gzipped bytes
     *
     * @throws IOException if compression fails
     */
    public static byte[] gzip(byte[] plain) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.max(1024, plain.length / 8));
        try (GZIPOutputStream gzipStream = new GZIPOutputStream(buffer)) {
            gzipStream.write(plain);
        }
        return buffer.toByteArray();
    }

    /**
     * Unzips a block of bytes, counting as it goes so that a small block cannot expand without limit.
     *
     * @param zipped the gzipped bytes
     *
     * @return the unzipped bytes
     *
     * @throws SessionProtocolException if the result would be larger than {@link SessionLimits#MAX_UNZIPPED_BYTES}
     * @throws IOException              if the bytes are not valid gzip
     */
    public static byte[] gunzip(byte[] zipped) throws IOException {
        return gunzip(zipped, SessionLimits.MAX_UNZIPPED_BYTES);
    }

    /**
     * Unzips a block of bytes up to a size limit.
     *
     * @param zipped   the gzipped bytes
     * @param maxBytes the largest result allowed
     *
     * @return the unzipped bytes
     *
     * @throws SessionProtocolException if the result would be larger than {@code maxBytes}
     * @throws IOException              if the bytes are not valid gzip
     */
    static byte[] gunzip(byte[] zipped, long maxBytes) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(Math.max(1024, zipped.length * 4));
        byte[] chunk = new byte[COPY_BUFFER_BYTES];
        long total = 0;
        try (GZIPInputStream gzipStream = new GZIPInputStream(new ByteArrayInputStream(zipped))) {
            int count = gzipStream.read(chunk);
            while (count >= 0) {
                total += count;
                if (total > maxBytes) {
                    throw new SessionProtocolException("Unzipped copy is over the limit of " + maxBytes + " bytes");
                }
                buffer.write(chunk, 0, count);
                count = gzipStream.read(chunk);
            }
        }
        return buffer.toByteArray();
    }

    /**
     * @param text the text to encode
     *
     * @return the text as UTF-8 bytes
     */
    static byte[] utf8(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }
}
