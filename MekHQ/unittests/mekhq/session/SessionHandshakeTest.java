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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.geom.Point2D;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import mekhq.session.SessionMessage.GmPresence;
import mekhq.session.SessionMessage.Hello;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.LookHere;
import mekhq.session.SessionMessage.Reject;
import mekhq.session.SessionMessage.RejectReason;
import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.SnapshotReason;
import mekhq.session.SessionMessage.Welcome;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A host and its players, run in one process over localhost: who gets in, who is turned away, and what a player is
 * and is not allowed to send.
 */
class SessionHandshakeTest {
    private static final String VERSION = "0.51.01";
    private static final String PASSWORD = "hunter2";
    private static final long WAIT_SECONDS = 10;
    /** How long to wait to be fairly sure a message is not coming. */
    private static final long QUIET_MILLIS = 500;

    /** Records what the host reports, so a test can wait for it. */
    private static final class HostEvents implements SessionHostListener {
        private final BlockingQueue<ConnectedPlayer> joined = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> left = new LinkedBlockingQueue<>();
        private final BlockingQueue<ConnectedPlayer> presence = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> snapshotRequests = new LinkedBlockingQueue<>();
        private final BlockingQueue<LookHere> lookHeres = new LinkedBlockingQueue<>();

        @Override
        public void lookHereReceived(LookHere lookHere) {
            lookHeres.add(lookHere);
        }

        @Override
        public void playerJoined(ConnectedPlayer player) {
            joined.add(player);
        }

        @Override
        public void playerLeft(String playerName, String reason) {
            left.add(playerName);
        }

        @Override
        public void presenceChanged(ConnectedPlayer player) {
            presence.add(player);
        }

        @Override
        public void snapshotRequested(String playerName) {
            snapshotRequests.add(playerName);
        }
    }

    /** Records what a player's connection reports, so a test can wait for it. */
    private static final class ClientEvents implements SessionClientListener {
        private final BlockingQueue<Welcome> welcomes = new LinkedBlockingQueue<>();
        private final BlockingQueue<Reject> rejects = new LinkedBlockingQueue<>();
        private final BlockingQueue<Snapshot> snapshots = new LinkedBlockingQueue<>();
        private final BlockingQueue<byte[]> payloads = new LinkedBlockingQueue<>();
        private final BlockingQueue<HostState> hostStates = new LinkedBlockingQueue<>();
        private final BlockingQueue<String> disconnects = new LinkedBlockingQueue<>();
        private final BlockingQueue<GmPresence> gmPresences = new LinkedBlockingQueue<>();
        private final BlockingQueue<LookHere> lookHeres = new LinkedBlockingQueue<>();

        @Override
        public void lookHereReceived(LookHere lookHere) {
            lookHeres.add(lookHere);
        }

        @Override
        public void gmPresenceChanged(GmPresence presence) {
            gmPresences.add(presence);
        }

        @Override
        public void welcomed(Welcome welcome) {
            welcomes.add(welcome);
        }

        @Override
        public void rejected(Reject reject) {
            rejects.add(reject);
        }

        @Override
        public void snapshotReceived(Snapshot snapshot, byte[] zippedSave) {
            snapshots.add(snapshot);
            payloads.add(zippedSave);
        }

        @Override
        public void hostStateChanged(HostState state) {
            hostStates.add(state);
        }

        @Override
        public void disconnected(String reason) {
            disconnects.add(reason);
        }
    }

    private HostEvents hostEvents;
    private CampaignSessionHost host;
    private final List<CampaignSessionClient> clients = new ArrayList<>();

    @BeforeEach
    void startHost() throws IOException {
        hostEvents = new HostEvents();
        host = new CampaignSessionHost(new HostSettings(0, PASSWORD, 2, "GM", "Gray Death Legion", VERSION, VERSION),
              hostEvents, Runnable::run);
        host.start();
    }

    @AfterEach
    void stopEverything() {
        for (CampaignSessionClient client : clients) {
            client.disconnect();
        }
        host.stop();
    }

    private ClientEvents join(String name, String password, String version) throws IOException {
        ClientEvents events = new ClientEvents();
        CampaignSessionClient client = new CampaignSessionClient(
              new JoinSettings("localhost", host.getPort(), password, name, version, VERSION), events, Runnable::run);
        clients.add(client);
        client.connect();
        return events;
    }

    private static <T> T await(BlockingQueue<T> queue) throws InterruptedException {
        T value = queue.poll(WAIT_SECONDS, TimeUnit.SECONDS);
        assertNotNull(value, "timed out waiting for an event");
        return value;
    }

    @Test
    void aPlayerWithTheRightPasswordAndVersionJoins() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);

        Welcome welcome = await(alice.welcomes);
        assertEquals("Gray Death Legion", welcome.campaignName());
        assertEquals("GM", welcome.gmName());
        assertEquals(List.of("Alice"), welcome.connectedPlayers());
        assertEquals("Alice", await(hostEvents.joined).name());
        assertEquals(HostState.IDLE, await(alice.hostStates));
        assertEquals(1, host.getPlayers().size());
    }

    @Test
    void aWrongPasswordIsRefused() throws Exception {
        ClientEvents alice = join("Alice", "wrong", VERSION);

        assertEquals(RejectReason.BAD_PASSWORD, await(alice.rejects).reason());
        await(alice.disconnects);
        assertTrue(host.getPlayers().isEmpty());
        assertNull(hostEvents.joined.poll());
    }

    @Test
    void afterFiveWrongPasswordsEvenTheRightOneMustWait() throws Exception {
        for (int i = 0; i < SessionLimits.MAX_WRONG_PASSWORDS; i++) {
            assertEquals(RejectReason.BAD_PASSWORD, await(join("Mallory", "guess" + i, VERSION).rejects).reason());
        }

        assertEquals(RejectReason.TOO_MANY_TRIES, await(join("Mallory", PASSWORD, VERSION).rejects).reason());
        assertTrue(host.getPlayers().isEmpty());
    }

    @Test
    void theRightPasswordWipesOutEarlierMistakes() throws Exception {
        for (int i = 0; i < (SessionLimits.MAX_WRONG_PASSWORDS - 1); i++) {
            await(join("Alice", "typo", VERSION).rejects);
        }
        await(join("Alice", PASSWORD, VERSION).welcomes);

        assertEquals(RejectReason.BAD_PASSWORD, await(join("Bob", "typo", VERSION).rejects).reason());
        await(join("Bob", PASSWORD, VERSION).welcomes);
    }

    @Test
    void tooManyWaitingConnectionsAreTurnedAwayWithoutHurtingPlayers() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);
        List<Socket> strangers = new ArrayList<>();
        try {
            for (int i = 0; i < SessionLimits.MAX_WAITING_PER_ADDRESS; i++) {
                strangers.add(new Socket("localhost", host.getPort()));
            }
            try (Socket oneTooMany = new Socket("localhost", host.getPort())) {
                oneTooMany.setSoTimeout(5_000);
                assertEquals(-1, oneTooMany.getInputStream().read(), "the host closes it at once");
            }

            host.publishSnapshot(SnapshotReason.MANUAL, "3052-04-15", new byte[] { 1 });
            await(alice.snapshots);
        } finally {
            for (Socket stranger : strangers) {
                stranger.close();
            }
        }
    }

    @Test
    void aPayloadSentBeforeLoggingInIsRefusedWithoutWaitingForIt() throws Exception {
        try (Socket socket = new Socket("localhost", host.getPort())) {
            socket.setSoTimeout(5_000);
            byte[] header = "{\"type\":\"SNAPSHOT\"}".getBytes();
            DataOutputStream output = new DataOutputStream(socket.getOutputStream());
            output.writeInt(header.length);
            output.write(header);
            // Claims the largest copy allowed, then sends none of it. A host that set aside the memory would sit waiting
            output.writeLong(SessionLimits.MAX_PAYLOAD_BYTES);
            output.flush();

            assertEquals(-1, socket.getInputStream().read());
        }
    }

    @Test
    void aDifferentVersionIsRefusedAndToldTheHostsVersion() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, "0.50.00");

        Reject reject = await(alice.rejects);
        assertEquals(RejectReason.VERSION_MISMATCH, reject.reason());
        assertTrue(reject.detail().contains(VERSION));
    }

    @Test
    void aNameAlreadyInUseIsRefusedWhateverItsCase() throws Exception {
        await(join("Alice", PASSWORD, VERSION).welcomes);

        ClientEvents second = join("ALICE", PASSWORD, VERSION);

        assertEquals(RejectReason.NAME_TAKEN, await(second.rejects).reason());
    }

    @Test
    void aBlankNameIsRefused() throws Exception {
        ClientEvents nobody = join("   ", PASSWORD, VERSION);

        assertEquals(RejectReason.BAD_NAME, await(nobody.rejects).reason());
    }

    @Test
    void aFullSessionRefusesTheNextPlayer() throws Exception {
        await(join("Alice", PASSWORD, VERSION).welcomes);
        await(join("Bob", PASSWORD, VERSION).welcomes);

        ClientEvents carol = join("Carol", PASSWORD, VERSION);

        assertEquals(RejectReason.SESSION_FULL, await(carol.rejects).reason());
    }

    @Test
    void aPublishedCopyReachesEveryPlayerUnchanged() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        ClientEvents bob = join("Bob", PASSWORD, VERSION);
        await(alice.welcomes);
        await(bob.welcomes);
        byte[] save = SessionCodec.gzip("<campaign/>".getBytes());

        long seq = host.publishSnapshot(SnapshotReason.NEW_DAY, "3052-04-15", save);

        for (ClientEvents player : List.of(alice, bob)) {
            Snapshot snapshot = await(player.snapshots);
            assertEquals(seq, snapshot.snapshotSeq());
            assertEquals("3052-04-15", snapshot.campaignDate());
            assertEquals(SnapshotReason.NEW_DAY, snapshot.reason());
            assertArrayEquals(save, await(player.payloads));
        }
    }

    @Test
    void theNewestCopyCanBeSentAgainToOnePlayer() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);
        assertFalse(host.sendLatestSnapshot("Alice", SnapshotReason.CONNECT), "there is no copy yet");
        long seq = host.publishSnapshot(SnapshotReason.MANUAL, "3052-04-15", new byte[] { 1 });
        await(alice.snapshots);

        assertTrue(host.sendLatestSnapshot("Alice", SnapshotReason.REQUESTED));

        Snapshot again = await(alice.snapshots);
        assertEquals(seq, again.snapshotSeq());
        assertEquals(SnapshotReason.REQUESTED, again.reason());
    }

    @Test
    void presenceReachesTheHost() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        clients.get(0).sendPresence("WAREHOUSE", "Medium Laser", "part:12", List.of("HANGAR"), 3);

        ConnectedPlayer seen = await(hostEvents.presence);
        assertEquals("Alice", seen.name());
        assertEquals("WAREHOUSE", seen.tab());
        assertEquals("Medium Laser", seen.selection());
        assertEquals("part:12", seen.selectionId());
        assertEquals(List.of("HANGAR"), seen.detachedTabs());
        assertEquals(3, seen.snapshotSeq());
    }

    @Test
    void playersAreToldWhereTheGmIsLookingIncludingPlayersWhoJoinLater() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);
        assertEquals("", await(alice.gmPresences).tab(), "before the GM reports, the GM's place is unknown");

        host.publishGmPresence("HANGAR", "Atlas AS7-D", "unit:1234");

        GmPresence seen = await(alice.gmPresences);
        assertEquals("HANGAR", seen.tab());
        assertEquals("Atlas AS7-D", seen.selection());
        assertEquals("unit:1234", seen.selectionId());

        ClientEvents bob = join("Bob", PASSWORD, VERSION);
        await(bob.welcomes);
        assertEquals("HANGAR", await(bob.gmPresences).tab(), "a player who joins later is told at once");
    }

    @Test
    void aPlayerWhoSendsTheGmsPresenceIsDropped() throws Exception {
        try (Socket socket = new Socket("localhost", host.getPort())) {
            SessionCodec.write(socket.getOutputStream(), new Hello(VERSION, VERSION, PASSWORD, "Mallory"));
            assertEquals("Mallory", await(hostEvents.joined).name());

            // Only the host may say where the GM is looking
            SessionCodec.write(socket.getOutputStream(), new GmPresence("HANGAR", "Atlas", "unit:1"));

            assertEquals("Mallory", await(hostEvents.left));
        }
    }

    @Test
    void aPlayersLookHereReachesTheGmAndOtherPlayersUnderTheirRealName() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);
        ConnectedPlayer aliceOnHost = await(hostEvents.joined);
        try (Socket socket = new Socket("localhost", host.getPort())) {
            SessionCodec.write(socket.getOutputStream(), new Hello(VERSION, VERSION, PASSWORD, "Mallory"));
            assertEquals("Mallory", await(hostEvents.joined).name());

            // Mallory claims to be the GM; the host must name the real sender
            SessionCodec.write(socket.getOutputStream(),
                  new LookHere("GM", LookHere.GM_COLOR_SLOT, "HANGAR", "Atlas AS7-D", "unit:1", false, 0, 0));

            LookHere toGm = await(hostEvents.lookHeres);
            assertEquals("Mallory", toGm.from());
            assertNotEquals(LookHere.GM_COLOR_SLOT, toGm.colorSlot());
            LookHere toAlice = await(alice.lookHeres);
            assertEquals("Mallory", toAlice.from());
            assertEquals("HANGAR", toAlice.tab());
            assertEquals("unit:1", toAlice.selectionId());
        }

        clients.get(0).sendLookHere("TOE", "Alfa Lance", "formation:3", null);
        LookHere fromAlice = await(hostEvents.lookHeres);
        assertEquals("Alice", fromAlice.from());
        assertEquals(aliceOnHost.colorSlot(), fromAlice.colorSlot());
        assertNull(alice.lookHeres.poll(QUIET_MILLIS, TimeUnit.MILLISECONDS), "the sender is not pinged");
    }

    @Test
    void lookHereSentAgainTooSoonIsDropped() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        clients.get(0).sendLookHere("HANGAR", "", "", null);
        clients.get(0).sendLookHere("PERSONNEL", "", "", null);

        assertEquals("HANGAR", await(hostEvents.lookHeres).tab());
        assertNull(hostEvents.lookHeres.poll(QUIET_MILLIS, TimeUnit.MILLISECONDS), "the second ping was dropped");
        assertEquals(1, host.getPlayers().size(), "a fast second ping is ignored, not punished");
    }

    @Test
    void aPlayersSpotIsPassedOnKeptOnTheTab() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        clients.get(0).sendLookHere("FINANCES", "", "", new Point2D.Double(0.25, 1.7));

        LookHere seen = await(hostEvents.lookHeres);
        assertTrue(seen.hasSpot());
        assertEquals("FINANCES", seen.tab());
        assertEquals(0.25, seen.spotX(), 0.0001);
        assertEquals(1.0, seen.spotY(), 0.0001, "a spot past the edge is moved back onto the tab");
    }

    @Test
    void theGmsSpotReachesThePlayers() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        host.publishLookHere("COMMAND_CENTER", "", "", new Point2D.Double(0.5, 0.1));

        LookHere seen = await(alice.lookHeres);
        assertTrue(seen.hasSpot());
        assertEquals(0.5, seen.spotX(), 0.0001);
        assertEquals(0.1, seen.spotY(), 0.0001);
    }

    @Test
    void theGmsLookHereReachesEveryPlayerAsTheGm() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        host.publishLookHere("WAREHOUSE", "Medium Laser", "part:7", null);

        LookHere seen = await(alice.lookHeres);
        assertEquals("GM", seen.from());
        assertEquals(LookHere.GM_COLOR_SLOT, seen.colorSlot());
        assertEquals("part:7", seen.selectionId());
    }

    @Test
    void aPlayerWhoJoinsLaterTakesTheLowestFreeColour() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);
        assertEquals(0, await(hostEvents.joined).colorSlot());
        ClientEvents bob = join("Bob", PASSWORD, VERSION);
        await(bob.welcomes);
        assertEquals(1, await(hostEvents.joined).colorSlot());

        clients.get(0).disconnect();
        assertEquals("Alice", await(hostEvents.left));
        ClientEvents carol = join("Carol", PASSWORD, VERSION);
        await(carol.welcomes);

        assertEquals(0, await(hostEvents.joined).colorSlot(), "Carol takes the colour Alice gave up");
        int bobSlot = -1;
        for (ConnectedPlayer player : host.getPlayers()) {
            if (player.name().equals("Bob")) {
                bobSlot = player.colorSlot();
            }
        }
        assertEquals(1, bobSlot, "Bob is still connected and keeps his colour");
    }

    @Test
    void anOverlongPresenceLabelIsCutShort() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        clients.get(0).sendPresence("x".repeat(500), "", "", List.of(), 0);

        assertEquals(SessionLimits.MAX_LABEL_LENGTH, await(hostEvents.presence).tab().length());
    }

    @Test
    void aSecondCopyRequestRightAwayIsIgnored() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        clients.get(0).requestSnapshot();
        clients.get(0).requestSnapshot();
        clients.get(0).sendPresence("HANGAR", "", "", List.of(), 0);

        assertEquals("Alice", await(hostEvents.snapshotRequests));
        // The presence message was sent after both requests, so both have been handled by now
        await(hostEvents.presence);
        assertNull(hostEvents.snapshotRequests.poll(), "the second request is ignored");
    }

    @Test
    void aKickedPlayerIsToldAndRemoved() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        assertTrue(host.kick("Alice"));

        assertEquals(RejectReason.KICKED, await(alice.rejects).reason());
        assertEquals("Alice", await(hostEvents.left));
        assertTrue(host.getPlayers().isEmpty());
    }

    @Test
    void aPlayerWhoLeavesIsRemoved() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);

        clients.get(0).disconnect();

        assertEquals("Alice", await(hostEvents.left));
        await(alice.disconnects);
    }

    @Test
    void stoppingTheHostDisconnectsPlayers() throws Exception {
        ClientEvents alice = join("Alice", PASSWORD, VERSION);
        await(alice.welcomes);
        assertEquals(HostState.IDLE, await(alice.hostStates));

        host.stop();

        assertEquals(HostState.CLOSING, await(alice.hostStates));
        await(alice.disconnects);
        assertFalse(host.isRunning());
    }

    @Test
    void aPlayerWhoSendsAHostOnlyMessageIsDropped() throws Exception {
        try (Socket socket = new Socket("localhost", host.getPort())) {
            SessionCodec.write(socket.getOutputStream(), new Hello(VERSION, VERSION, PASSWORD, "Mallory"));
            assertEquals("Mallory", await(hostEvents.joined).name());

            // A campaign copy is something only the host sends. A player sending one must change nothing.
            SessionCodec.write(socket.getOutputStream(), new Snapshot(99, "3052-01-01", SnapshotReason.MANUAL),
                  new byte[] { 1, 2, 3 });

            assertEquals("Mallory", await(hostEvents.left));
            assertTrue(host.getPlayers().isEmpty());
            assertEquals(0, host.getLatestSnapshotSeq(), "the host kept none of what the player sent");
        }
    }

    @Test
    void aConnectionThatSkipsHelloIsDropped() throws Exception {
        try (Socket socket = new Socket("localhost", host.getPort())) {
            SessionCodec.write(socket.getOutputStream(), new SessionMessage.SnapshotRequest());

            // The host closes the socket, so the next read reaches the end of the stream
            assertEquals(-1, socket.getInputStream().read());
            assertTrue(host.getPlayers().isEmpty());
            assertNull(hostEvents.snapshotRequests.poll());
        }
    }
}
