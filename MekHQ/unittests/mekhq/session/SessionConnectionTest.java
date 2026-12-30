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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.SnapshotReason;
import org.junit.jupiter.api.Test;

/** How a connection tells a slow download from a silent other side. */
class SessionConnectionTest {
    private static final long PAUSE_MILLIS = 400;

    @Test
    void aCopyStillArrivingIsNotSilenceButAStoppedOneIs() throws Exception {
        BlockingQueue<SessionFrame> frames = new LinkedBlockingQueue<>();
        SessionConnection.Handler handler = new SessionConnection.Handler() {
            @Override
            public void onMessage(SessionConnection connection, SessionFrame frame) {
                frames.add(frame);
            }

            @Override
            public void onClosed(SessionConnection connection, String reason) {}
        };
        byte[] save = new byte[4000];
        ByteArrayOutputStream wire = new ByteArrayOutputStream();
        SessionCodec.write(wire, new Snapshot(1, "3052-04-14", SnapshotReason.MANUAL), save);
        byte[] bytes = wire.toByteArray();

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
              Socket sender = new Socket(server.getInetAddress(), server.getLocalPort())) {
            SessionConnection receiver = new SessionConnection(server.accept(), "test", handler, true);
            receiver.start();
            OutputStream output = sender.getOutputStream();

            Thread.sleep(PAUSE_MILLIS);
            assertTrue(receiver.millisSinceLastHeard() >= PAUSE_MILLIS, "nothing has arrived, so it is silent");

            output.write(bytes, 0, bytes.length / 2);
            output.flush();
            Thread.sleep(PAUSE_MILLIS / 4);
            assertNull(frames.peek(), "the copy is only half here");
            assertTrue(receiver.millisSinceLastHeard() < PAUSE_MILLIS, "but the other side has been heard from");

            Thread.sleep(PAUSE_MILLIS);
            assertTrue(receiver.millisSinceLastHeard() >= PAUSE_MILLIS, "a copy that stops arriving is silence");

            output.write(bytes, bytes.length / 2, bytes.length - (bytes.length / 2));
            output.flush();
            SessionFrame frame = frames.poll(10, TimeUnit.SECONDS);
            assertNotNull(frame);
            assertArrayEquals(save, frame.payload());
            receiver.close("test over");
        }
    }
}
