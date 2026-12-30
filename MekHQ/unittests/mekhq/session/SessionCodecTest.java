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

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import mekhq.session.SessionMessage.Bye;
import mekhq.session.SessionMessage.Hello;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.HostStatus;
import mekhq.session.SessionMessage.Ping;
import mekhq.session.SessionMessage.Pong;
import mekhq.session.SessionMessage.Presence;
import mekhq.session.SessionMessage.Reject;
import mekhq.session.SessionMessage.RejectReason;
import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.SnapshotReason;
import mekhq.session.SessionMessage.SnapshotRequest;
import mekhq.session.SessionMessage.Welcome;
import org.junit.jupiter.api.Test;

/**
 * Messages survive the trip to bytes and back, and frames that break the rules are refused.
 */
class SessionCodecTest {

    private static SessionFrame roundTrip(SessionMessage message, byte[] payload) throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        SessionCodec.write(wire, message, payload);
        return SessionCodec.read(new ByteArrayInputStream(wire.toByteArray()), true);
    }

    private static byte[] rawFrame(String header, long payloadLength, byte[] payload) throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        DataOutputStream data = new DataOutputStream(wire);
        byte[] headerBytes = header.getBytes(StandardCharsets.UTF_8);
        data.writeInt(headerBytes.length);
        data.write(headerBytes);
        data.writeLong(payloadLength);
        data.write(payload);
        return wire.toByteArray();
    }

    @Test
    void everyMessageTypeComesBackEqual() throws IOException {
        List<SessionMessage> messages = List.of(
              new Hello("0.51.01", "0.51.01", "secret", "Alice"),
              new Welcome("Gray Death Legion", "GM", List.of("Alice", "Bob")),
              new Reject(RejectReason.VERSION_MISMATCH, "MekHQ 0.51.01"),
              new Snapshot(7, "3052-04-14", SnapshotReason.NEW_DAY),
              new SnapshotRequest(),
              new HostStatus(HostState.ADVANCING_DAY),
              new Presence("WAREHOUSE", "Medium Laser", "part:12", List.of("HANGAR"), 7),
              new Ping(123456789L),
              new Pong(123456789L),
              new Bye("done"));

        for (SessionMessage message : messages) {
            SessionFrame frame = roundTrip(message, new byte[0]);
            assertEquals(message, frame.message());
            assertEquals(0, frame.payload().length);
        }
    }

    @Test
    void aSnapshotCarriesItsPayload() throws IOException {
        byte[] payload = { 1, 2, 3, 4, 5 };

        SessionFrame frame = roundTrip(new Snapshot(1, "3025-01-01", SnapshotReason.CONNECT), payload);

        assertArrayEquals(payload, frame.payload());
    }

    @Test
    void twoFramesInARowAreReadSeparately() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        SessionCodec.write(wire, new Ping(1));
        SessionCodec.write(wire, new Snapshot(2, "3025-01-01", SnapshotReason.MANUAL), new byte[] { 9 });
        ByteArrayInputStream input = new ByteArrayInputStream(wire.toByteArray());

        assertEquals(new Ping(1), SessionCodec.read(input, true).message());
        SessionFrame second = SessionCodec.read(input, true);
        assertEquals(new Snapshot(2, "3025-01-01", SnapshotReason.MANUAL), second.message());
        assertArrayEquals(new byte[] { 9 }, second.payload());
    }

    @Test
    void onlyASnapshotMayBeWrittenWithAPayload() {
        assertThrows(SessionProtocolException.class,
              () -> SessionCodec.write(new ByteArrayOutputStream(), new Ping(1), new byte[] { 1 }));
    }

    @Test
    void aPayloadOnAnyOtherMessageIsRefusedOnRead() throws IOException {
        byte[] wire = rawFrame("{\"type\":\"PRESENCE\",\"tab\":\"HANGAR\"}", 3, new byte[] { 1, 2, 3 });

        assertThrows(SessionProtocolException.class, () -> SessionCodec.read(new ByteArrayInputStream(wire), true));
    }

    @Test
    void anOversizedHeaderLengthIsRefusedBeforeItIsRead() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        new DataOutputStream(wire).writeInt(SessionLimits.MAX_HEADER_BYTES + 1);

        assertThrows(SessionProtocolException.class,
              () -> SessionCodec.read(new ByteArrayInputStream(wire.toByteArray()), true));
    }

    @Test
    void aNegativeHeaderLengthIsRefused() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        new DataOutputStream(wire).writeInt(-1);

        assertThrows(SessionProtocolException.class,
              () -> SessionCodec.read(new ByteArrayInputStream(wire.toByteArray()), true));
    }

    @Test
    void anOversizedPayloadLengthIsRefusedBeforeItIsRead() throws IOException {
        byte[] wire = rawFrame("{\"type\":\"SNAPSHOT\",\"snapshotSeq\":1}", SessionLimits.MAX_PAYLOAD_BYTES + 1,
              new byte[0]);

        assertThrows(SessionProtocolException.class, () -> SessionCodec.read(new ByteArrayInputStream(wire), true));
    }

    @Test
    void anUnknownTypeIsRefused() throws IOException {
        byte[] wire = rawFrame("{\"type\":\"SET_FUNDS\",\"amount\":1000000}", 0, new byte[0]);

        assertThrows(SessionProtocolException.class, () -> SessionCodec.read(new ByteArrayInputStream(wire), true));
    }

    @Test
    void aHeaderWithNoTypeIsRefused() throws IOException {
        byte[] wire = rawFrame("{\"tab\":\"HANGAR\"}", 0, new byte[0]);

        assertThrows(SessionProtocolException.class, () -> SessionCodec.read(new ByteArrayInputStream(wire), true));
    }

    @Test
    void aHeaderThatIsNotJsonIsRefused() throws IOException {
        byte[] wire = rawFrame("this is not json", 0, new byte[0]);

        assertThrows(SessionProtocolException.class, () -> SessionCodec.read(new ByteArrayInputStream(wire), true));
    }

    @Test
    void aFrameCutShortEndsTheStream() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        SessionCodec.write(wire, new Snapshot(1, "3025-01-01", SnapshotReason.CONNECT), new byte[100]);
        byte[] truncated = Arrays.copyOf(wire.toByteArray(), wire.size() - 10);

        assertThrows(EOFException.class, () -> SessionCodec.read(new ByteArrayInputStream(truncated), true));
    }

    @Test
    void gzipThenGunzipGivesTheSameBytes() throws IOException {
        byte[] plain = "<campaign><name>Gray Death Legion</name></campaign>".getBytes(StandardCharsets.UTF_8);

        assertArrayEquals(plain, SessionCodec.gunzip(SessionCodec.gzip(plain)));
    }

    @Test
    void aCopyThatUnzipsPastTheLimitIsRefused() throws IOException {
        // 1 MB of zeros zips to about 1 KB: a small zip bomb
        byte[] bomb = SessionCodec.gzip(new byte[1024 * 1024]);

        assertThrows(SessionProtocolException.class, () -> SessionCodec.gunzip(bomb, 64 * 1024));
    }

    @Test
    void aSideThatTakesNoPayloadRefusesItWithoutReadingIt() throws IOException {
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        SessionCodec.write(wire, new Snapshot(1, "3052-04-14", SnapshotReason.MANUAL), new byte[1000]);
        ByteArrayInputStream input = new ByteArrayInputStream(wire.toByteArray());

        assertThrows(SessionProtocolException.class, () -> SessionCodec.read(input, false));

        assertEquals(1000, input.available(), "the payload is left unread");
    }
}
