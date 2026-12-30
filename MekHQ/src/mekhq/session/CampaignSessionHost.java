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

import java.awt.geom.Point2D;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.Nullable;
import megamek.logging.MMLogger;
import mekhq.session.SessionMessage.Bye;
import mekhq.session.SessionMessage.GmPresence;
import mekhq.session.SessionMessage.Hello;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.HostStatus;
import mekhq.session.SessionMessage.LookHere;
import mekhq.session.SessionMessage.Ping;
import mekhq.session.SessionMessage.Pong;
import mekhq.session.SessionMessage.Presence;
import mekhq.session.SessionMessage.Reject;
import mekhq.session.SessionMessage.RejectReason;
import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.SnapshotReason;
import mekhq.session.SessionMessage.SnapshotRequest;
import mekhq.session.SessionMessage.Welcome;

/**
 * The GM's side of a campaign session. It listens for players, checks them in, sends them campaign copies and keeps
 * track of where each one is looking.
 *
 * <p>This class never touches a campaign. The caller hands it finished, gzipped copies to send. The only messages it
 * accepts from a player are the handshake, a request for a copy, where the player is looking, keep-alives and
 * goodbye. Anything else drops the player. So nothing a player sends can change the GM's campaign.</p>
 */
public final class CampaignSessionHost implements SessionConnection.Handler {
    private static final MMLogger LOGGER = MMLogger.create(CampaignSessionHost.class);
    private static final long TICK_MILLIS = 1_000;

    /** What the host tracks for one connection. All fields are guarded by {@link #lock}. */
    private static final class PlayerState {
        private final InetAddress address;
        private final long connectedAtMillis = System.currentTimeMillis();
        private boolean refused;
        private @Nullable String name;
        private String tab = "";
        private String selection = "";
        private String selectionId = "";
        private int colorSlot = -1;
        private List<String> detachedTabs = List.of();
        private long snapshotSeq;
        private long pingMillis = -1;
        private long lastPingSentMillis = System.currentTimeMillis();
        private long lastSnapshotRequestMillis;
        private long lastLookHereMillis;

        private PlayerState(InetAddress address) {
            this.address = address;
        }

        private boolean hasJoined() {
            return name != null;
        }
    }

    /**
     * The newest campaign copy.
     *
     * @param seq          the copy's number
     * @param campaignDate the campaign date it was taken on
     * @param zippedSave   the gzipped save
     */
    private record LatestSnapshot(long seq, String campaignDate, byte[] zippedSave) {}

    private final HostSettings settings;
    private final SessionHostListener listener;
    private final Executor callbackExecutor;
    private final Object lock = new Object();
    private final Map<SessionConnection, PlayerState> players = new LinkedHashMap<>();
    /** Slows down password guessing. Guarded by {@link #lock}. */
    private final LoginGuard loginGuard = new LoginGuard();
    private boolean turningAwayConnections;
    /** Where the GM is looking, sent to each player as they join. Guarded by {@link #lock}. */
    private GmPresence gmPresence = new GmPresence("", "", "");
    private @Nullable ServerSocket serverSocket;
    private @Nullable ScheduledExecutorService ticker;
    private @Nullable LatestSnapshot latestSnapshot;
    private long nextSnapshotSeq = 1;
    private HostState hostState = HostState.IDLE;
    private volatile boolean running;

    /**
     * @param settings         the port, password and names for this session
     * @param listener         hears about players joining, leaving and moving
     * @param callbackExecutor runs every listener call; in MekHQ this posts to the Swing thread
     */
    public CampaignSessionHost(HostSettings settings, SessionHostListener listener, Executor callbackExecutor) {
        this.settings = settings;
        this.listener = listener;
        this.callbackExecutor = callbackExecutor;
    }

    /**
     * Opens the port and starts accepting players.
     *
     * @throws IOException if the port cannot be opened, for example because it is already in use
     */
    public void start() throws IOException {
        ServerSocket socket = new ServerSocket(settings.port());
        synchronized (lock) {
            serverSocket = socket;
            running = true;
            ticker = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "CampaignSession host timer");
                thread.setDaemon(true);
                return thread;
            });
            ticker.scheduleAtFixedRate(this::tick, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
        }
        Thread acceptor = new Thread(() -> acceptLoop(socket), "CampaignSession accept");
        acceptor.setDaemon(true);
        acceptor.start();
        LOGGER.info("[CampaignSession] Hosting '{}' on {} for up to {} players", settings.campaignName(),
              socket.getLocalSocketAddress(), settings.maxPlayers());
    }

    /**
     * Tells every player the session is closing, then closes the port and every connection.
     */
    public void stop() {
        List<SessionConnection> connections;
        synchronized (lock) {
            if (!running) {
                return;
            }
            running = false;
            connections = new ArrayList<>(players.keySet());
            if (ticker != null) {
                ticker.shutdownNow();
            }
            if (serverSocket != null) {
                try {
                    serverSocket.close();
                } catch (IOException exception) {
                    LOGGER.debug("[CampaignSession] Error closing the host port: {}", exception.getMessage());
                }
            }
        }
        for (SessionConnection connection : connections) {
            connection.send(new HostStatus(HostState.CLOSING));
            connection.sendThenClose(new Bye("host closed the session"), "host closed the session");
        }
        LOGGER.info("[CampaignSession] Session stopped");
    }

    /**
     * @return {@code true} while the session is accepting players
     */
    public boolean isRunning() {
        return running;
    }

    /**
     * @return the port the session is listening on, or -1 if it is not running
     */
    public int getPort() {
        synchronized (lock) {
            return (serverSocket == null) ? -1 : serverSocket.getLocalPort();
        }
    }

    /**
     * @return the settings this session was started with
     */
    public HostSettings getSettings() {
        return settings;
    }

    /**
     * @return the players who have joined, in the order they joined
     */
    public List<ConnectedPlayer> getPlayers() {
        List<ConnectedPlayer> result = new ArrayList<>();
        synchronized (lock) {
            for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
                if (entry.getValue().hasJoined()) {
                    result.add(describe(entry.getKey(), entry.getValue()));
                }
            }
        }
        return result;
    }

    /**
     * @return the number of the newest campaign copy, or 0 if none has been published
     */
    public long getLatestSnapshotSeq() {
        synchronized (lock) {
            return (latestSnapshot == null) ? 0 : latestSnapshot.seq();
        }
    }

    /**
     * Sends a new campaign copy to every player and keeps it for players who join later.
     *
     * @param reason       why the copy is going out
     * @param campaignDate the campaign's date, as ISO text
     * @param zippedSave   the gzipped campaign save
     *
     * @return the new copy's number
     *
     * @throws SessionProtocolException if the copy is larger than {@link SessionLimits#MAX_PAYLOAD_BYTES}
     */
    public long publishSnapshot(SnapshotReason reason, String campaignDate, byte[] zippedSave)
          throws SessionProtocolException {
        if (zippedSave.length > SessionLimits.MAX_PAYLOAD_BYTES) {
            throw new SessionProtocolException("Campaign copy of " + zippedSave.length
                  + " bytes is over the limit of " + SessionLimits.MAX_PAYLOAD_BYTES);
        }
        long seq;
        int sentTo = 0;
        synchronized (lock) {
            seq = nextSnapshotSeq++;
            latestSnapshot = new LatestSnapshot(seq, campaignDate, zippedSave);
            Snapshot message = new Snapshot(seq, campaignDate, reason);
            for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
                if (entry.getValue().hasJoined()) {
                    entry.getKey().send(message, zippedSave);
                    sentTo++;
                }
            }
        }
        LOGGER.info("[CampaignSession] Copy {} ({}, {} bytes zipped, date {}) sent to {} players", seq, reason,
              zippedSave.length, campaignDate, sentTo);
        return seq;
    }

    /**
     * Sends the newest campaign copy to one player, without making a new one.
     *
     * @param playerName the player to send it to
     * @param reason     why the copy is going out
     *
     * @return {@code true} if the copy was queued; {@code false} if there is no copy yet or no such player
     */
    public boolean sendLatestSnapshot(String playerName, SnapshotReason reason) {
        synchronized (lock) {
            SessionConnection connection = findConnection(playerName);
            if ((latestSnapshot == null) || (connection == null)) {
                LOGGER.debug("[CampaignSession] No copy sent to {}: {}", playerName,
                      (latestSnapshot == null) ? "no copy published yet" : "no such player");
                return false;
            }
            connection.send(new Snapshot(latestSnapshot.seq(), latestSnapshot.campaignDate(), reason),
                  latestSnapshot.zippedSave());
            LOGGER.info("[CampaignSession] Copy {} ({}) re-sent to {}", latestSnapshot.seq(), reason, playerName);
            return true;
        }
    }

    /**
     * Tells every player what the GM's MekHQ is doing, and tells players who join later too.
     *
     * @param state the new state
     */
    public void publishHostState(HostState state) {
        synchronized (lock) {
            hostState = state;
            for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
                if (entry.getValue().hasJoined()) {
                    entry.getKey().send(new HostStatus(state));
                }
            }
        }
        LOGGER.debug("[CampaignSession] Host state is now {}", state);
    }

    /**
     * Removes a player from the session.
     *
     * @param playerName the player to remove
     *
     * @return {@code true} if the player was found
     */
    public boolean kick(String playerName) {
        SessionConnection connection;
        synchronized (lock) {
            connection = findConnection(playerName);
        }
        if (connection == null) {
            LOGGER.debug("[CampaignSession] Kick: no player named {}", playerName);
            return false;
        }
        LOGGER.info("[CampaignSession] Kicking {}", playerName);
        connection.sendThenClose(new Reject(RejectReason.KICKED, ""), "kicked by the GM");
        return true;
    }

    private void acceptLoop(ServerSocket socket) {
        while (running) {
            try {
                Socket playerSocket = socket.accept();
                InetAddress address = playerSocket.getInetAddress();
                if (!hasRoomToWait(address)) {
                    playerSocket.close();
                    continue;
                }
                playerSocket.setTcpNoDelay(true);
                SessionConnection connection = new SessionConnection(playerSocket,
                      String.valueOf(playerSocket.getRemoteSocketAddress()), this, false);
                synchronized (lock) {
                    players.put(connection, new PlayerState(address));
                }
                LOGGER.info("[CampaignSession] Connection from {}", connection.getRemoteAddress());
                connection.start();
            } catch (IOException exception) {
                if (running) {
                    LOGGER.warn("[CampaignSession] Could not accept a connection: {}", exception.getMessage());
                }
            }
        }
        LOGGER.info("[CampaignSession] No longer accepting players on port {}", socket.getLocalPort());
    }

    /**
     * Keeps strangers from filling the host with connections that never log in.
     *
     * @param address where the new connection is from
     *
     * @return {@code true} if the connection may wait to log in
     */
    private boolean hasRoomToWait(InetAddress address) {
        synchronized (lock) {
            int waiting = 0;
            int waitingFromAddress = 0;
            for (PlayerState state : players.values()) {
                if (state.hasJoined()) {
                    continue;
                }
                waiting++;
                if (state.address.equals(address)) {
                    waitingFromAddress++;
                }
            }
            boolean hasRoom = LoginGuard.hasRoomToWait(waiting, waitingFromAddress);
            // Logged once per rush, so a flood of connections does not flood the log too
            if (!hasRoom && !turningAwayConnections) {
                LOGGER.warn("[CampaignSession] Turning away connections: {} waiting to log in, {} of them from {}",
                      waiting, waitingFromAddress, address.getHostAddress());
            }
            turningAwayConnections = !hasRoom;
            return hasRoom;
        }
    }

    @Override
    public void onMessage(SessionConnection connection, SessionFrame frame) {
        SessionMessage message = frame.message();
        synchronized (lock) {
            PlayerState state = players.get(connection);
            if (state == null) {
                return;
            }
            if (state.refused) {
                // Already told no, and closing. Anything more it sends must not count as another try
                return;
            }
            if (!state.hasJoined()) {
                if (message instanceof Hello hello) {
                    handleHello(connection, state, hello);
                } else {
                    LOGGER.warn("[CampaignSession] {} sent {} before saying hello, dropping it",
                          connection.getRemoteAddress(), message.getClass().getSimpleName());
                    connection.close("no hello");
                }
                return;
            }
            switch (message) {
                case Presence presence -> handlePresence(connection, state, presence);
                case SnapshotRequest ignored -> handleSnapshotRequest(state);
                case LookHere lookHere -> handleLookHere(connection, state, lookHere);
                case Ping ping -> connection.send(new Pong(ping.sentAtMillis()));
                case Pong pong -> handlePong(connection, state, pong);
                case Bye bye -> {
                    LOGGER.info("[CampaignSession] {} said goodbye: {}", state.name, bye.reason());
                    connection.close("left the session");
                }
                default -> {
                    // A player has no business sending anything else. Nothing here is ever applied to the campaign.
                    LOGGER.warn("[CampaignSession] {} sent a {} message, which players may not send; dropping them",
                          state.name, message.getClass().getSimpleName());
                    connection.close("sent a message players may not send");
                }
            }
        }
    }

    private void handleHello(SessionConnection connection, PlayerState state, Hello hello) {
        String name = (hello.playerName() == null) ? "" : hello.playerName().strip();
        RejectReason refusal = checkHello(hello, name, state.address);
        if (refusal != null) {
            state.refused = true;
            String detail = (refusal == RejectReason.VERSION_MISMATCH)
                  ? ("MekHQ " + settings.mekhqVersion() + ", MegaMek " + settings.megamekVersion())
                  : "";
            LOGGER.info("[CampaignSession] Refused {} ({}): {}", connection.getRemoteAddress(), name, refusal);
            connection.sendThenClose(new Reject(refusal, detail), "refused: " + refusal);
            return;
        }

        state.name = name;
        state.colorSlot = freeColorSlot();
        List<String> names = new ArrayList<>();
        for (PlayerState other : players.values()) {
            if (other.hasJoined()) {
                names.add(other.name);
            }
        }
        connection.send(new Welcome(settings.campaignName(), settings.gmName(), names));
        connection.send(new HostStatus(hostState));
        connection.send(gmPresence);
        LOGGER.info("[CampaignSession] {} joined from {}", name, connection.getRemoteAddress());
        ConnectedPlayer joined = describe(connection, state);
        callbackExecutor.execute(() -> listener.playerJoined(joined));
    }

    /**
     * @return why the player is refused, or {@code null} if they may join
     */
    private @Nullable RejectReason checkHello(Hello hello, String name, InetAddress address) {
        boolean isSameMekHQ = settings.mekhqVersion().equals(hello.mekhqVersion());
        boolean isSameMegaMek = settings.megamekVersion().equals(hello.megamekVersion());
        if (!isSameMekHQ || !isSameMegaMek) {
            return RejectReason.VERSION_MISMATCH;
        }
        long now = System.currentTimeMillis();
        if (loginGuard.mustWait(address, now)) {
            return RejectReason.TOO_MANY_TRIES;
        }
        String offered = (hello.sessionPassword() == null) ? "" : hello.sessionPassword();
        // Constant-time compare, so timing does not leak how much of the password was right
        if (!MessageDigest.isEqual(SessionCodec.utf8(settings.password()), SessionCodec.utf8(offered))) {
            if (loginGuard.recordWrongPassword(address, now)) {
                LOGGER.warn("[CampaignSession] {} wrong passwords from {}; refusing it for {} seconds",
                      SessionLimits.MAX_WRONG_PASSWORDS, address.getHostAddress(),
                      SessionLimits.WRONG_PASSWORD_WAIT_MILLIS / 1_000);
            }
            return RejectReason.BAD_PASSWORD;
        }
        loginGuard.recordRightPassword(address);
        if (name.isEmpty() || (name.length() > SessionLimits.MAX_NAME_LENGTH)) {
            return RejectReason.BAD_NAME;
        }
        int joinedCount = 0;
        for (PlayerState other : players.values()) {
            if (!other.hasJoined()) {
                continue;
            }
            joinedCount++;
            if (other.name.equalsIgnoreCase(name)) {
                return RejectReason.NAME_TAKEN;
            }
        }
        if (joinedCount >= settings.maxPlayers()) {
            return RejectReason.SESSION_FULL;
        }
        return null;
    }

    private void handlePresence(SessionConnection connection, PlayerState state, Presence presence) {
        state.tab = clamp(presence.tab());
        state.selection = clamp(presence.selection());
        state.selectionId = clamp(presence.selectionId());
        List<String> detached = new ArrayList<>();
        if (presence.detachedTabs() != null) {
            for (String tabName : presence.detachedTabs()) {
                if (detached.size() >= SessionLimits.MAX_DETACHED_TABS) {
                    break;
                }
                detached.add(clamp(tabName));
            }
        }
        state.detachedTabs = List.copyOf(detached);
        state.snapshotSeq = presence.snapshotSeq();
        LOGGER.debug("[CampaignSession] {} is on '{}' selection '{}' ({}) copy {}", state.name, state.tab,
              state.selection, state.selectionId, state.snapshotSeq);
        ConnectedPlayer changed = describe(connection, state);
        callbackExecutor.execute(() -> listener.presenceChanged(changed));
    }

    /** Must be called with {@link #lock} held. */
    private void handleLookHere(SessionConnection sender, PlayerState state, LookHere sent) {
        long now = System.currentTimeMillis();
        long sinceLast = now - state.lastLookHereMillis;
        if (sinceLast < SessionLimits.LOOK_HERE_GAP_MILLIS) {
            LOGGER.debug("[CampaignSession] {} sent Look here again after {} ms, ignored", state.name, sinceLast);
            return;
        }
        state.lastLookHereMillis = now;
        // Who sent it comes from the connection, never from the message
        LookHere relayed = new LookHere(state.name, state.colorSlot, clamp(sent.tab()), clamp(sent.selection()),
              clamp(sent.selectionId()), sent.hasSpot(), LookHere.clampSpot(sent.spotX()),
              LookHere.clampSpot(sent.spotY()));
        List<SessionConnection> others = new ArrayList<>();
        for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
            if ((entry.getKey() != sender) && entry.getValue().hasJoined()) {
                others.add(entry.getKey());
            }
        }
        LOGGER.info("[CampaignSession] {} says look at '{}' selection '{}' ({}) spot {}, passing it to the GM and {} "
              + "players", relayed.from(), relayed.tab(), relayed.selection(), relayed.selectionId(),
              relayed.hasSpot() ? (relayed.spotX() + "," + relayed.spotY()) : "none", others.size());
        for (SessionConnection connection : others) {
            connection.send(relayed);
        }
        callbackExecutor.execute(() -> listener.lookHereReceived(relayed));
    }

    private void handleSnapshotRequest(PlayerState state) {
        long now = System.currentTimeMillis();
        long sinceLast = now - state.lastSnapshotRequestMillis;
        if (sinceLast < SessionLimits.SNAPSHOT_REQUEST_GAP_MILLIS) {
            LOGGER.debug("[CampaignSession] {} asked for a copy again after {} ms, ignored", state.name, sinceLast);
            return;
        }
        state.lastSnapshotRequestMillis = now;
        String name = state.name;
        LOGGER.info("[CampaignSession] {} asked for a fresh copy", name);
        callbackExecutor.execute(() -> listener.snapshotRequested(name));
    }

    private void handlePong(SessionConnection connection, PlayerState state, Pong pong) {
        long roundTrip = System.currentTimeMillis() - pong.sentAtMillis();
        if ((roundTrip < 0) || (roundTrip > SessionLimits.SILENCE_TIMEOUT_MILLIS)) {
            return;
        }
        state.pingMillis = roundTrip;
        ConnectedPlayer changed = describe(connection, state);
        callbackExecutor.execute(() -> listener.presenceChanged(changed));
    }

    @Override
    public void onClosed(SessionConnection connection, String reason) {
        PlayerState state;
        synchronized (lock) {
            state = players.remove(connection);
        }
        if ((state == null) || !state.hasJoined()) {
            LOGGER.debug("[CampaignSession] {} closed before joining: {}", connection.getRemoteAddress(), reason);
            return;
        }
        String name = state.name;
        LOGGER.info("[CampaignSession] {} left: {}", name, reason);
        callbackExecutor.execute(() -> listener.playerLeft(name, reason));
    }

    /** Runs once a second: drops connections that never said hello or went silent, and sends pings. */
    private void tick() {
        List<SessionConnection> toDrop = new ArrayList<>();
        List<String> dropReasons = new ArrayList<>();
        long now = System.currentTimeMillis();
        synchronized (lock) {
            loginGuard.forgetOld(now);
            for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
                SessionConnection connection = entry.getKey();
                PlayerState state = entry.getValue();
                boolean isLateHello = !state.hasJoined()
                      && ((now - state.connectedAtMillis) > SessionLimits.HANDSHAKE_TIMEOUT_MILLIS);
                boolean isSilent = connection.millisSinceLastHeard() > SessionLimits.SILENCE_TIMEOUT_MILLIS;
                if (isLateHello) {
                    toDrop.add(connection);
                    dropReasons.add("no hello in time");
                } else if (isSilent) {
                    toDrop.add(connection);
                    dropReasons.add("timed out");
                } else if (state.hasJoined()
                      && ((now - state.lastPingSentMillis) >= SessionLimits.PING_INTERVAL_MILLIS)) {
                    state.lastPingSentMillis = now;
                    connection.send(new Ping(now));
                }
            }
        }
        for (int i = 0; i < toDrop.size(); i++) {
            toDrop.get(i).close(dropReasons.get(i));
        }
    }

    /**
     * Must be called with {@link #lock} held.
     *
     * @return the lowest colour slot no joined player is using
     */
    private int freeColorSlot() {
        Set<Integer> used = new HashSet<>();
        for (PlayerState other : players.values()) {
            if (other.hasJoined()) {
                used.add(other.colorSlot);
            }
        }
        int slot = 0;
        while (used.contains(slot)) {
            slot++;
        }
        return slot;
    }

    /**
     * Tells every player where the GM is looking. Players who join later are told when they join.
     *
     * @param tab         the name of the main tab the GM is on
     * @param selection   a short label for what the GM has selected there, or empty
     * @param selectionId which item the GM has selected, as made by {@link PresenceKeys}, or empty
     */
    public void publishGmPresence(String tab, String selection, String selectionId) {
        GmPresence presence = new GmPresence(clamp(tab), clamp(selection), clamp(selectionId));
        List<SessionConnection> joined = new ArrayList<>();
        synchronized (lock) {
            if (!running || presence.equals(gmPresence)) {
                return;
            }
            gmPresence = presence;
            for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
                if (entry.getValue().hasJoined()) {
                    joined.add(entry.getKey());
                }
            }
        }
        LOGGER.debug("[CampaignSession] GM is on '{}' selection '{}' ({}), telling {} players", presence.tab(),
              presence.selection(), presence.selectionId(), joined.size());
        for (SessionConnection connection : joined) {
            connection.send(presence);
        }
    }

    /**
     * Sends the GM's "Look here" to every player.
     *
     * @param tab         the name of the main tab to look at
     * @param selection   a short label for the item to look at, or empty
     * @param selectionId which item to look at, as made by {@link PresenceKeys}, or empty
     * @param spot        where on the tab to look, from 0 to 1 each way, or {@code null} to look at the item
     */
    public void publishLookHere(String tab, String selection, String selectionId, @Nullable Point2D.Double spot) {
        LookHere lookHere = new LookHere(settings.gmName(), LookHere.GM_COLOR_SLOT, clamp(tab), clamp(selection),
              clamp(selectionId), spot != null, (spot == null) ? 0 : LookHere.clampSpot(spot.x),
              (spot == null) ? 0 : LookHere.clampSpot(spot.y));
        List<SessionConnection> joined = new ArrayList<>();
        synchronized (lock) {
            if (!running) {
                return;
            }
            for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
                if (entry.getValue().hasJoined()) {
                    joined.add(entry.getKey());
                }
            }
        }
        LOGGER.info("[CampaignSession] The GM says look at '{}' selection '{}' ({}) spot {}, telling {} players",
              lookHere.tab(), lookHere.selection(), lookHere.selectionId(),
              lookHere.hasSpot() ? (lookHere.spotX() + "," + lookHere.spotY()) : "none", joined.size());
        for (SessionConnection connection : joined) {
            connection.send(lookHere);
        }
    }

    /** Must be called with {@link #lock} held. */
    private @Nullable SessionConnection findConnection(String playerName) {
        for (Map.Entry<SessionConnection, PlayerState> entry : players.entrySet()) {
            PlayerState state = entry.getValue();
            if (state.hasJoined() && state.name.equalsIgnoreCase(playerName)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static ConnectedPlayer describe(SessionConnection connection, PlayerState state) {
        return new ConnectedPlayer(state.name, connection.getRemoteAddress(), state.tab, state.selection,
              state.selectionId, state.detachedTabs, state.snapshotSeq, state.pingMillis, state.connectedAtMillis,
              state.colorSlot);
    }

    private static String clamp(@Nullable String text) {
        if (text == null) {
            return "";
        }
        return (text.length() > SessionLimits.MAX_LABEL_LENGTH)
              ? text.substring(0, SessionLimits.MAX_LABEL_LENGTH)
              : text;
    }
}
