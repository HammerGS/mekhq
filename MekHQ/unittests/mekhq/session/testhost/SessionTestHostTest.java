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
package mekhq.session.testhost;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import mekhq.MHQConstants;
import mekhq.session.CampaignSessionClient;
import mekhq.session.JoinSettings;
import mekhq.session.SessionClientListener;
import mekhq.session.SessionCodec;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.Reject;
import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.Welcome;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The developer tool that hosts a save with no screen. */
class SessionTestHostTest {
    private static final String SAVE = """
          <?xml version="1.0" encoding="UTF-8"?>
          <campaign version="0.51.01">
              <info>
                  <calendar>3052-04-14</calendar>
                  <name>Gray Death Legion</name>
                  <reputation><name>not this one</name></reputation>
              </info>
              <missions><scenario><name>Raid</name><botForce>Hidden Clanners</botForce></scenario></missions>
              <sessionPrivacy>
                  <hideEnemyForces>true</hideEnemyForces>
              </sessionPrivacy>
              <finances><balance>5</balance></finances>
          </campaign>
          """;

    @TempDir
    private Path folder;

    private Path write(String name, byte[] content) throws IOException {
        return Files.write(folder.resolve(name), content);
    }

    @Test
    void aSavesHiddenPartsAreRemovedWhetherOrNotItIsZipped() throws IOException {
        byte[] plain = SAVE.getBytes(StandardCharsets.UTF_8);
        for (Path file : new Path[] { write("a.cpnx", plain), write("b.cpnx.gz", SessionCodec.gzip(plain)) }) {
            SaveFileCopy copy = SaveFileCopy.read(file);

            assertEquals("Gray Death Legion", copy.campaignName());
            assertEquals("3052-04-14", copy.campaignDate());
            String sent = new String(SessionCodec.gunzip(copy.zippedSave()), StandardCharsets.UTF_8);
            assertFalse(sent.contains("Hidden Clanners"));
            assertTrue(sent.contains("<balance>5</balance>"), "the rest of the save is still there");
        }
    }

    @Test
    void aFileThatIsNotACampaignIsRefused() throws IOException {
        Path other = write("other.cpnx", "<unit/>".getBytes(StandardCharsets.UTF_8));

        assertThrows(IOException.class, () -> SaveFileCopy.read(other));
    }

    @Test
    void aPlayerWhoJoinsIsSentTheSave() throws Exception {
        BlockingQueue<Snapshot> snapshots = new LinkedBlockingQueue<>();
        SessionClientListener player = new SessionClientListener() {
            @Override
            public void welcomed(Welcome welcome) {}

            @Override
            public void rejected(Reject reject) {}

            @Override
            public void snapshotReceived(Snapshot snapshot, byte[] zippedSave) {
                snapshots.add(snapshot);
            }

            @Override
            public void hostStateChanged(HostState state) {}

            @Override
            public void disconnected(String reason) {}
        };
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        SessionTestHost testHost = new SessionTestHost(write("a.cpnx", SAVE.getBytes(StandardCharsets.UTF_8)), 0,
              "hunter2", new PrintStream(printed, true, StandardCharsets.UTF_8));
        testHost.start();
        String version = MHQConstants.VERSION.toString();
        CampaignSessionClient client = new CampaignSessionClient(new JoinSettings("localhost", testHost.getPort(),
              "hunter2", "Alice", version, version), player, Runnable::run);
        try {
            client.connect();

            Snapshot first = snapshots.poll(10, TimeUnit.SECONDS);
            assertNotNull(first);
            assertEquals("3052-04-14", first.campaignDate());

            assertTrue(testHost.run("send"));
            Snapshot second = snapshots.poll(10, TimeUnit.SECONDS);
            assertNotNull(second);
            assertEquals(first.snapshotSeq() + 1, second.snapshotSeq());

            testHost.run("players");
            assertTrue(printed.toString(StandardCharsets.UTF_8).contains("Alice from"));
            assertFalse(testHost.run("stop"));
        } finally {
            client.disconnect();
            testHost.stop();
        }
    }
}
