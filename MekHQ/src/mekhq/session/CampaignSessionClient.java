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
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import jakarta.annotation.Nullable;
import megamek.logging.MMLogger;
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
 * A player's side of a campaign session. It connects to the GM, receives campaign copies and reports where the player
 * is looking.
 *
 * <p>It can ask for a fresh copy and say which tab the player is on. It has no way to send a change to the
 * campaign.</p>
 */
public final class CampaignSessionClient implements SessionConnection.Handler {
    private static final MMLogger LOGGER = MMLogger.create(CampaignSessionClient.class);
    private static final long TICK_MILLIS = 1_000;

    private final JoinSettings settings;
    private final SessionClientListener listener;
    private final Executor callbackExecutor;
    private final Object lock = new Object();
    private @Nullable SessionConnection connection;
    private @Nullable ScheduledExecutorService ticker;
    private long lastPingSentMillis;
    private volatile boolean welcomed;

    /**
     * @param settings         where to connect and who to connect as
     * @param listener         hears about copies arriving and the connection closing
     * @param callbackExecutor runs every listener call; in MekHQ this posts to the Swing thread
     */
    public CampaignSessionClient(JoinSettings settings, SessionClientListener listener, Executor callbackExecutor) {
        this.settings = settings;
        this.listener = listener;
        this.callbackExecutor = callbackExecutor;
    }

    /**
     * Opens the connection and says hello. Blocks for up to {@link SessionLimits#CONNECT_TIMEOUT_MILLIS}, so call it
     * from a worker thread. The host's answer arrives later through the listener.
     *
     * @throws IOException if the host cannot be reached
     */
    public void connect() throws IOException {
        InetSocketAddress target = new InetSocketAddress(settings.hostAddress(), settings.port());
        LOGGER.info("[CampaignSession] Connecting to {} (resolved as {}), waiting up to {} ms",
              settings.hostAddress(), target.isUnresolved() ? "UNRESOLVED" : target.getAddress().getHostAddress(),
              SessionLimits.CONNECT_TIMEOUT_MILLIS);
        Socket socket = new Socket();
        try {
            socket.connect(target, SessionLimits.CONNECT_TIMEOUT_MILLIS);
            socket.setTcpNoDelay(true);
        } catch (IOException exception) {
            socket.close();
            throw exception;
        }
        SessionConnection opened = new SessionConnection(socket, settings.hostAddress() + ":" + settings.port(),
              this, true);
        synchronized (lock) {
            connection = opened;
            lastPingSentMillis = System.currentTimeMillis();
            ticker = Executors.newSingleThreadScheduledExecutor(runnable -> {
                Thread thread = new Thread(runnable, "CampaignSession client timer");
                thread.setDaemon(true);
                return thread;
            });
            ticker.scheduleAtFixedRate(this::tick, TICK_MILLIS, TICK_MILLIS, TimeUnit.MILLISECONDS);
        }
        opened.start();
        opened.send(new Hello(settings.mekhqVersion(), settings.megamekVersion(), settings.password(),
              settings.playerName()));
        LOGGER.info("[CampaignSession] Connected to {}:{} as {}; hello sent, waiting for the host's answer",
              settings.hostAddress(), settings.port(), settings.playerName());
    }

    /**
     * @return {@code true} while the connection is open and the host has accepted this player
     */
    public boolean isConnected() {
        synchronized (lock) {
            return welcomed && (connection != null) && !connection.isClosed();
        }
    }

    /**
     * @return the settings this client connects with
     */
    public JoinSettings getSettings() {
        return settings;
    }

    /**
     * Tells the host where the player is looking.
     *
     * @param tab          the name of the main tab
     * @param selection    a short label for what is selected there, or empty
     * @param selectionId  which item is selected, as made by {@link PresenceKeys}, or empty
     * @param detachedTabs the names of tabs torn off into their own windows
     * @param snapshotSeq  the number of the copy the player is looking at
     */
    public void sendPresence(String tab, String selection, String selectionId, List<String> detachedTabs,
          long snapshotSeq) {
        send(new Presence(tab, selection, selectionId, detachedTabs, snapshotSeq));
    }

    /**
     * Sends "Look here" to the GM and the other players. The host drops pings that come too close together.
     *
     * @param tab         the name of the main tab to look at
     * @param selection   a short label for the item to look at, or empty
     * @param selectionId which item to look at, as made by {@link PresenceKeys}, or empty
     * @param spot        where on the tab to look, from 0 to 1 each way, or {@code null} to look at the item
     */
    public void sendLookHere(String tab, String selection, String selectionId, @Nullable Point2D.Double spot) {
        send(new LookHere("", LookHere.GM_COLOR_SLOT, tab, selection, selectionId, spot != null,
              (spot == null) ? 0 : spot.x, (spot == null) ? 0 : spot.y));
    }

    /** Asks the host for a fresh campaign copy. The host ignores requests that come too close together. */
    public void requestSnapshot() {
        send(new SnapshotRequest());
    }

    /** Says goodbye and closes the connection. */
    public void disconnect() {
        SessionConnection open;
        synchronized (lock) {
            open = connection;
        }
        if (open != null) {
            open.sendThenClose(new Bye("player left"), "you left the session");
        }
    }

    private void send(SessionMessage message) {
        SessionConnection open;
        synchronized (lock) {
            open = connection;
        }
        if ((open != null) && welcomed) {
            open.send(message);
        }
    }

    @Override
    public void onMessage(SessionConnection source, SessionFrame frame) {
        switch (frame.message()) {
            case Welcome welcome -> {
                welcomed = true;
                LOGGER.info("[CampaignSession] Joined '{}' hosted by {}", welcome.campaignName(),
                      welcome.gmName());
                callbackExecutor.execute(() -> listener.welcomed(welcome));
            }
            case Reject reject -> {
                LOGGER.info("[CampaignSession] Refused by the host: {} {}", reject.reason(), reject.detail());
                callbackExecutor.execute(() -> listener.rejected(reject));
            }
            case Snapshot snapshot -> {
                LOGGER.info("[CampaignSession] Copy {} arrived ({}, {} bytes zipped, date {})",
                      snapshot.snapshotSeq(), snapshot.reason(), frame.payload().length, snapshot.campaignDate());
                byte[] zippedSave = frame.payload();
                callbackExecutor.execute(() -> listener.snapshotReceived(snapshot, zippedSave));
            }
            case LookHere lookHere -> {
                LOGGER.info("[CampaignSession] {} says look at '{}' selection '{}' ({}) spot {}", lookHere.from(),
                      lookHere.tab(), lookHere.selection(), lookHere.selectionId(),
                      lookHere.hasSpot() ? (lookHere.spotX() + "," + lookHere.spotY()) : "none");
                callbackExecutor.execute(() -> listener.lookHereReceived(lookHere));
            }
            case GmPresence gmPresence -> {
                LOGGER.debug("[CampaignSession] The GM is on '{}' selection '{}' ({})", gmPresence.tab(),
                      gmPresence.selection(), gmPresence.selectionId());
                callbackExecutor.execute(() -> listener.gmPresenceChanged(gmPresence));
            }
            case HostStatus status -> {
                LOGGER.info("[CampaignSession] Host state is now {}", status.state());
                callbackExecutor.execute(() -> listener.hostStateChanged(status.state()));
            }
            case Ping ping -> source.send(new Pong(ping.sentAtMillis()));
            case Pong ignored -> LOGGER.trace("[CampaignSession] Pong from the host");
            case Bye bye -> {
                LOGGER.info("[CampaignSession] The host said goodbye: {}", bye.reason());
                source.close(bye.reason());
            }
            default -> {
                LOGGER.warn("[CampaignSession] The host sent an unexpected {} message, disconnecting",
                      frame.message().getClass().getSimpleName());
                source.close("unexpected message from the host");
            }
        }
    }

    @Override
    public void onClosed(SessionConnection source, String reason) {
        synchronized (lock) {
            if (ticker != null) {
                ticker.shutdownNow();
            }
        }
        welcomed = false;
        LOGGER.info("[CampaignSession] Disconnected: {}", reason);
        callbackExecutor.execute(() -> listener.disconnected(reason));
    }

    /** Runs once a second: pings the host, and gives up if the host has gone silent. */
    private void tick() {
        SessionConnection open;
        boolean isPingDue;
        long now = System.currentTimeMillis();
        synchronized (lock) {
            open = connection;
            isPingDue = (now - lastPingSentMillis) >= SessionLimits.PING_INTERVAL_MILLIS;
            if (isPingDue) {
                lastPingSentMillis = now;
            }
        }
        if ((open == null) || open.isClosed()) {
            return;
        }
        if (open.millisSinceLastHeard() > SessionLimits.SILENCE_TIMEOUT_MILLIS) {
            open.close("the host stopped answering");
        } else if (isPingDue && welcomed) {
            open.send(new Ping(now));
        }
    }
}
