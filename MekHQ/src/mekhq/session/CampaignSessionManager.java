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

import static mekhq.utilities.MHQInternationalization.getFormattedTextAt;
import static mekhq.utilities.MHQInternationalization.getTextAt;

import java.awt.Rectangle;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import javax.swing.JFrame;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;
import javax.swing.Timer;

import jakarta.annotation.Nullable;
import megamek.common.event.MMEvent;
import megamek.common.event.Subscribe;
import megamek.logging.MMLogger;
import mekhq.MekHQ;
import mekhq.campaign.Campaign;
import mekhq.campaign.events.NewDayEvent;
import mekhq.campaign.events.scenarios.ScenarioResolvedEvent;
import mekhq.campaign.io.CampaignLoader;
import mekhq.gui.CampaignGUI;
import mekhq.gui.baseComponents.immersiveDialogs.ImmersiveDialogNotification;
import mekhq.gui.dialog.DataLoadingDialog;
import mekhq.gui.enums.MHQTabType;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.Reject;
import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.SnapshotReason;
import mekhq.session.SessionMessage.Welcome;

/**
 * Runs campaign sessions for one MekHQ window: hosting the open campaign for players to look at, or joining a GM's
 * session to look at a view-only copy.
 *
 * <p>Every method here must be called on the Swing thread, and every listener is told of changes on it.</p>
 *
 * <p>As a host, this class is the only thing that reads the campaign for the session, and it only ever reads. As a
 * player, it loads each copy the host sends and opens it in place of the last one.</p>
 */
public final class CampaignSessionManager implements SessionHostListener {
    private static final MMLogger LOGGER = MMLogger.create(CampaignSessionManager.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";

    /** How long to wait after a new day or a resolved battle before sending a copy, so several in a row send one. */
    private static final int EVENT_SYNC_DELAY_MILLIS = 750;
    /** How many seconds a player has to hold off the automatic refresh after the GM advances the day. */
    private static final int AUTO_REFRESH_SECONDS = 10;
    /** A sync slower than this is flagged to the GM as slow. */
    public static final long SLOW_SYNC_MILLIS = 500;
    private static final int MILLIS_PER_MINUTE = 60_000;

    /** Where a player's connection stands. */
    public enum ClientState {
        /** Not in a session. */
        NONE,
        /** Trying to reach the host. */
        CONNECTING,
        /** Connected and accepted. */
        CONNECTED,
        /** Was in a session; the last copy is still open. */
        DISCONNECTED
    }

    /**
     * A campaign copy that has arrived but is not open yet.
     *
     * @param snapshot   the copy's number, date and reason
     * @param zippedSave the gzipped save
     */
    private record PendingCopy(Snapshot snapshot, byte[] zippedSave) {}

    /**
     * Passes one connection's events on, but only while that connection is still the current one. Without this, the
     * late goodbye of a connection the player replaced would be taken for the new connection closing.
     */
    private final class ClientEvents implements SessionClientListener {
        private @Nullable CampaignSessionClient source;

        private boolean isCurrent() {
            return (source != null) && (source == client);
        }

        @Override
        public void welcomed(Welcome hostWelcome) {
            if (isCurrent()) {
                handleWelcomed(hostWelcome);
            }
        }

        @Override
        public void rejected(Reject reject) {
            if (isCurrent()) {
                handleRejected(reject);
            }
        }

        @Override
        public void snapshotReceived(Snapshot snapshot, byte[] zippedSave) {
            if (isCurrent()) {
                handleSnapshotReceived(snapshot, zippedSave);
            }
        }

        @Override
        public void hostStateChanged(HostState state) {
            if (isCurrent()) {
                handleHostStateChanged(state);
            }
        }

        @Override
        public void disconnected(String reason) {
            if (isCurrent()) {
                LOGGER.info("[CampaignSession] Connection ended: {}", reason);
                connectionEnded();
            } else {
                LOGGER.debug("[CampaignSession] An earlier connection ended: {}", reason);
            }
        }
    }

    private final MekHQ app;
    private final List<Runnable> changeListeners = new CopyOnWriteArrayList<>();

    // region Host state
    private @Nullable CampaignSessionHost host;
    private @Nullable Campaign hostedCampaign;
    private @Nullable Timer syncTimer;
    private final Timer eventSyncTimer;
    private SnapshotReason eventSyncReason = SnapshotReason.MANUAL;
    private volatile boolean dirty;
    private boolean syncInProgress;
    private @Nullable SnapshotReason queuedSyncReason;
    private int timerMinutes;
    private long lastRawBytes;
    private long lastZippedBytes;
    private long lastWriteMillis;
    // endregion Host state

    // region Player state
    private ClientState clientState = ClientState.NONE;
    private @Nullable CampaignSessionClient client;
    private @Nullable JoinSettings joinSettings;
    private @Nullable Welcome welcome;
    private @Nullable PendingCopy pendingCopy;
    private @Nullable JFrame ownerFrame;
    private HostState hostState = HostState.IDLE;
    private long loadedSeq;
    private String loadedDate = "";
    private boolean loadingCopy;
    private int autoRefreshSecondsLeft = -1;
    private final Timer autoRefreshTimer;
    private String lastProblem = "";
    private String lastTab = "";
    private String lastSelection = "";
    private List<String> lastDetachedTabs = List.of();
    // endregion Player state

    /**
     * @param app the running application
     */
    public CampaignSessionManager(MekHQ app) {
        this.app = app;
        eventSyncTimer = new Timer(EVENT_SYNC_DELAY_MILLIS, event -> syncNow(eventSyncReason));
        eventSyncTimer.setRepeats(false);
        autoRefreshTimer = new Timer(1000, event -> tickAutoRefresh());
    }

    // region Shared

    /**
     * @return the part this window plays: host, player, or neither
     */
    public SessionRole getRole() {
        if (isHosting()) {
            return SessionRole.HOST;
        }
        return (clientState == ClientState.NONE) ? SessionRole.LOCAL : SessionRole.CLIENT;
    }

    /**
     * Adds a listener told, on the Swing thread, whenever anything about the session changes.
     *
     * @param listener the listener to add
     */
    public void addChangeListener(Runnable listener) {
        changeListeners.add(listener);
    }

    /**
     * @param listener the listener to remove
     */
    public void removeChangeListener(Runnable listener) {
        changeListeners.remove(listener);
    }

    private void fireChanged() {
        if (app.getCampaignController() != null) {
            app.getCampaignController().setSessionRole(getRole());
        }
        for (Runnable listener : changeListeners) {
            listener.run();
        }
    }

    /**
     * Called just before a campaign opens. A session only lasts as long as its campaign: opening another campaign
     * stops hosting, and opening anything other than a view-only copy leaves a session.
     *
     * @param campaign the campaign about to open
     */
    public void onCampaignActivating(Campaign campaign) {
        if (isHosting() && (campaign != hostedCampaign)) {
            LOGGER.info("[CampaignSession] Another campaign is opening, so the session stops");
            stopHosting();
        }
        if (!campaign.isSessionCopy() && (clientState != ClientState.NONE)) {
            LOGGER.info("[CampaignSession] A normal campaign is opening, so this window leaves the session");
            endClientSession();
        }
    }

    /** Stops hosting or leaves the session. Called when MekHQ closes or returns to the start screen. */
    public void shutdown() {
        if (isHosting()) {
            stopHosting();
        }
        if (clientState != ClientState.NONE) {
            endClientSession();
        }
    }

    /**
     * @return {@code true} if a session is running in this window, as host or as player
     */
    public boolean isActive() {
        return isHosting() || (clientState == ClientState.CONNECTING) || (clientState == ClientState.CONNECTED);
    }

    private void showMessage(String message) {
        CampaignGUI gui = app.getCampaigngui();
        if (gui != null) {
            new ImmersiveDialogNotification(gui.getCampaign(), message, true);
        } else {
            // No campaign is open, so there is nobody to speak the message
            JOptionPane.showMessageDialog(ownerFrame, message, getTextAt(RESOURCE_BUNDLE, "session.title"),
                  JOptionPane.INFORMATION_MESSAGE);
        }
    }
    // endregion Shared

    // region Host

    /**
     * @return {@code true} while this window is hosting a session
     */
    public boolean isHosting() {
        return (host != null) && host.isRunning();
    }

    /**
     * Starts hosting the open campaign.
     *
     * @param settings        the port, password and names
     * @param syncEveryMinutes how often to send a copy while the campaign is changing; 0 for never
     *
     * @throws SessionProtocolException if the campaign is too large to send
     * @throws IOException              if the port cannot be opened
     */
    public void startHosting(HostSettings settings, int syncEveryMinutes) throws IOException {
        Campaign campaign = app.getCampaign();
        if (campaign.isSessionCopy()) {
            throw new IllegalStateException("A view-only copy cannot be hosted");
        }
        if (isHosting()) {
            stopHosting();
        }

        long start = System.nanoTime();
        byte[] rawSave = CampaignSnapshotWriter.writeUnzipped(campaign);
        long writeMillis = (System.nanoTime() - start) / 1_000_000;
        byte[] zippedSave = SessionCodec.gzip(rawSave);
        if ((rawSave.length > SessionLimits.MAX_UNZIPPED_BYTES)
              || (zippedSave.length > SessionLimits.MAX_PAYLOAD_BYTES)) {
            LOGGER.warn("[CampaignSession] Campaign too large to host: {} bytes, {} zipped", rawSave.length,
                  zippedSave.length);
            throw new SessionProtocolException(getFormattedTextAt(RESOURCE_BUNDLE, "host.tooBig",
                  megabytes(rawSave.length), megabytes(SessionLimits.MAX_UNZIPPED_BYTES)));
        }

        CampaignSessionHost newHost = new CampaignSessionHost(settings, this, SwingUtilities::invokeLater);
        newHost.start();
        newHost.publishSnapshot(SnapshotReason.CONNECT, campaign.getLocalDate().toString(), zippedSave);

        host = newHost;
        hostedCampaign = campaign;
        timerMinutes = syncEveryMinutes;
        dirty = false;
        recordSyncCost(rawSave.length, zippedSave.length, writeMillis);
        MekHQ.registerHandler(this);
        if (syncEveryMinutes > 0) {
            syncTimer = new Timer(syncEveryMinutes * MILLIS_PER_MINUTE, event -> syncIfChanged());
            syncTimer.start();
        }
        fireChanged();
    }

    /** Stops hosting and disconnects every player. Safe to call when not hosting. */
    public void stopHosting() {
        if (host == null) {
            return;
        }
        MekHQ.unregisterHandler(this);
        if (syncTimer != null) {
            syncTimer.stop();
            syncTimer = null;
        }
        eventSyncTimer.stop();
        host.stop();
        host = null;
        hostedCampaign = null;
        queuedSyncReason = null;
        fireChanged();
    }

    /**
     * @return the running host, or {@code null} when not hosting
     */
    public @Nullable CampaignSessionHost getHost() {
        return isHosting() ? host : null;
    }

    /**
     * @return how often the timer sends a copy, in minutes; 0 if the timer is off
     */
    public int getTimerMinutes() {
        return timerMinutes;
    }

    /**
     * @return the size of the last copy before zipping, in bytes
     */
    public long getLastRawBytes() {
        return lastRawBytes;
    }

    /**
     * @return the size of the last copy as sent, in bytes
     */
    public long getLastZippedBytes() {
        return lastZippedBytes;
    }

    /**
     * @return how long the GM's window paused to write the last copy, in milliseconds
     */
    public long getLastWriteMillis() {
        return lastWriteMillis;
    }

    /**
     * Writes a fresh copy of the hosted campaign and sends it to every player. The write happens here, on the Swing
     * thread; zipping and sending happen in the background.
     *
     * @param reason why the copy is going out
     */
    public void syncNow(SnapshotReason reason) {
        CampaignSessionHost running = getHost();
        Campaign campaign = hostedCampaign;
        if ((running == null) || (campaign == null)) {
            LOGGER.debug("[CampaignSession] Sync ({}) skipped: not hosting", reason);
            return;
        }
        if (syncInProgress) {
            LOGGER.debug("[CampaignSession] Sync ({}) queued behind the one in progress", reason);
            queuedSyncReason = reason;
            return;
        }
        syncInProgress = true;
        dirty = false;
        long start = System.nanoTime();
        byte[] rawSave = CampaignSnapshotWriter.writeUnzipped(campaign);
        long writeMillis = (System.nanoTime() - start) / 1_000_000;
        String campaignDate = campaign.getLocalDate().toString();

        new SwingWorker<byte[], Void>() {
            @Override
            protected byte[] doInBackground() throws IOException {
                return SessionCodec.gzip(rawSave);
            }

            @Override
            protected void done() {
                syncInProgress = false;
                try {
                    byte[] zippedSave = get();
                    if (running.isRunning()) {
                        running.publishSnapshot(reason, campaignDate, zippedSave);
                        recordSyncCost(rawSave.length, zippedSave.length, writeMillis);
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException | SessionProtocolException exception) {
                    LOGGER.error("[CampaignSession] Could not send a campaign copy", exception);
                    dirty = true;
                }
                fireChanged();
                if (queuedSyncReason != null) {
                    SnapshotReason next = queuedSyncReason;
                    queuedSyncReason = null;
                    syncNow(next);
                }
            }
        }.execute();
    }

    private void syncIfChanged() {
        if (dirty) {
            syncNow(SnapshotReason.TIMER);
        } else {
            LOGGER.debug("[CampaignSession] Timer sync skipped: nothing changed");
        }
    }

    private void recordSyncCost(long rawBytes, long zippedBytes, long writeMillis) {
        lastRawBytes = rawBytes;
        lastZippedBytes = zippedBytes;
        lastWriteMillis = writeMillis;
        LOGGER.info("[CampaignSession] Copy written: {} bytes, {} zipped, {} ms on the Swing thread", rawBytes,
              zippedBytes, writeMillis);
    }

    /**
     * Any campaign event means the campaign may have changed since the last copy. Events are known to miss some
     * edits, which is why the GM also has a Sync button.
     *
     * @param event the event
     */
    @Subscribe
    public void handleAnyEvent(MMEvent event) {
        dirty = true;
    }

    /**
     * A new day sends a copy. Advancing several days at once sends one copy at the end.
     *
     * @param event the event
     */
    @Subscribe
    public void handleNewDay(NewDayEvent event) {
        scheduleEventSync(SnapshotReason.NEW_DAY);
    }

    /**
     * A resolved battle sends a copy.
     *
     * @param event the event
     */
    @Subscribe
    public void handleScenarioResolved(ScenarioResolvedEvent event) {
        scheduleEventSync(SnapshotReason.SCENARIO_RESOLVED);
    }

    private void scheduleEventSync(SnapshotReason reason) {
        SwingUtilities.invokeLater(() -> {
            if (!isHosting()) {
                return;
            }
            // A new day outranks a resolved battle when both happen close together
            if (!eventSyncTimer.isRunning() || (reason == SnapshotReason.NEW_DAY)) {
                eventSyncReason = reason;
            }
            eventSyncTimer.restart();
        });
    }

    @Override
    public void playerJoined(ConnectedPlayer player) {
        CampaignSessionHost running = getHost();
        if (running == null) {
            return;
        }
        if (dirty) {
            syncNow(SnapshotReason.CONNECT);
        } else if (!syncInProgress) {
            running.sendLatestSnapshot(player.name(), SnapshotReason.CONNECT);
        }
        fireChanged();
    }

    @Override
    public void playerLeft(String playerName, String reason) {
        fireChanged();
    }

    @Override
    public void presenceChanged(ConnectedPlayer player) {
        fireChanged();
    }

    @Override
    public void snapshotRequested(String playerName) {
        CampaignSessionHost running = getHost();
        if (running == null) {
            return;
        }
        if (dirty) {
            syncNow(SnapshotReason.REQUESTED);
        } else if (!syncInProgress) {
            running.sendLatestSnapshot(playerName, SnapshotReason.REQUESTED);
        }
    }
    // endregion Host

    // region Player

    /**
     * @return where this window's connection to a host stands
     */
    public ClientState getClientState() {
        return clientState;
    }

    /**
     * @return the settings of the session this window joined last, or {@code null} if none
     */
    public @Nullable JoinSettings getJoinSettings() {
        return joinSettings;
    }

    /**
     * @return the host's welcome, with the campaign and GM names, or {@code null} before the host accepts
     */
    public @Nullable Welcome getWelcome() {
        return welcome;
    }

    /**
     * @return what the GM's MekHQ is doing, as last reported
     */
    public HostState getHostState() {
        return hostState;
    }

    /**
     * @return the number of the copy now open; 0 if none
     */
    public long getLoadedSeq() {
        return loadedSeq;
    }

    /**
     * @return the campaign date of the copy now open, or empty if none
     */
    public String getLoadedDate() {
        return loadedDate;
    }

    /**
     * @return {@code true} if a newer copy has arrived and is waiting to be opened
     */
    public boolean hasPendingCopy() {
        return pendingCopy != null;
    }

    /**
     * @return the campaign date of the waiting copy, or empty if none is waiting
     */
    public String getPendingDate() {
        return (pendingCopy == null) ? "" : pendingCopy.snapshot().campaignDate();
    }

    /**
     * @return why the waiting copy was sent, or {@code null} if none is waiting
     */
    public @Nullable SnapshotReason getPendingReason() {
        return (pendingCopy == null) ? null : pendingCopy.snapshot().reason();
    }

    /**
     * @return {@code true} while a copy is being loaded
     */
    public boolean isLoadingCopy() {
        return loadingCopy;
    }

    /**
     * @return the seconds left before the waiting copy opens by itself, or -1 if it will not
     */
    public int getAutoRefreshSecondsLeft() {
        return autoRefreshSecondsLeft;
    }

    /**
     * @return the last problem to show the player, such as a copy that failed to load; empty if none
     */
    public String getLastProblem() {
        return lastProblem;
    }

    /**
     * Connects to a GM's session. The answer arrives later: either the first copy opens, or a message explains why
     * not.
     *
     * @param settings where to connect and who to connect as
     * @param frame    the window the player joined from, hidden while the first copy loads
     */
    public void join(JoinSettings settings, JFrame frame) {
        if (isHosting()) {
            LOGGER.warn("[CampaignSession] Join refused: this window is hosting a session");
            return;
        }
        if (client != null) {
            client.disconnect();
        }
        joinSettings = settings;
        ownerFrame = frame;
        welcome = null;
        pendingCopy = null;
        lastProblem = "";
        clientState = ClientState.CONNECTING;
        ClientEvents events = new ClientEvents();
        CampaignSessionClient newClient = new CampaignSessionClient(settings, events, SwingUtilities::invokeLater);
        events.source = newClient;
        client = newClient;
        fireChanged();

        new SwingWorker<Void, Void>() {
            @Override
            protected Void doInBackground() throws IOException {
                newClient.connect();
                return null;
            }

            @Override
            protected void done() {
                try {
                    get();
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException exception) {
                    LOGGER.info("[CampaignSession] Could not reach {}:{}: {}", settings.hostAddress(),
                          settings.port(), exception.getCause().getMessage());
                    if (client == newClient) {
                        connectionEnded();
                        showMessage(getFormattedTextAt(RESOURCE_BUNDLE, "join.unreachable", settings.hostAddress(),
                              String.valueOf(settings.port())));
                    }
                }
            }
        }.execute();
    }

    /** Connects again with the settings used last, and opens the fresh copy the host sends. */
    public void reconnect() {
        CampaignGUI gui = app.getCampaigngui();
        if ((joinSettings != null) && (gui != null)) {
            join(joinSettings, gui.getFrame());
        }
    }

    /** Leaves the session. The copy that is open stays open, view only. */
    public void leave() {
        if (client != null) {
            client.disconnect();
        }
    }

    /** Asks the host for a fresh copy. The host ignores requests that come less than 30 seconds apart. */
    public void requestFreshCopy() {
        if (client != null) {
            client.requestSnapshot();
        }
    }

    /** Stops the countdown to the automatic refresh. The copy stays waiting until the player asks for it. */
    public void holdAutoRefresh() {
        stopAutoRefresh();
        fireChanged();
    }

    /** Opens the waiting copy now. */
    public void refreshNow() {
        loadPendingCopy();
    }

    /**
     * Tells the host where the player is looking. Does nothing when not connected.
     *
     * @param tab          the name of the main tab
     * @param selection    a short label for what is selected there, or empty
     * @param detachedTabs the names of tabs torn off into their own windows
     */
    public void sendPresence(String tab, String selection, List<String> detachedTabs) {
        lastTab = tab;
        lastSelection = selection;
        lastDetachedTabs = List.copyOf(detachedTabs);
        resendPresence();
    }

    /** Sends the last known tab and selection again, for example after reconnecting. */
    private void resendPresence() {
        if ((client != null) && (clientState == ClientState.CONNECTED)) {
            client.sendPresence(lastTab, lastSelection, new ArrayList<>(lastDetachedTabs), loadedSeq);
        }
    }

    private void handleWelcomed(Welcome hostWelcome) {
        welcome = hostWelcome;
        clientState = ClientState.CONNECTED;
        resendPresence();
        fireChanged();
    }

    private void handleRejected(Reject reject) {
        String key = "reject." + reject.reason().name();
        lastProblem = getFormattedTextAt(RESOURCE_BUNDLE, key, reject.detail());
        showMessage(lastProblem);
    }

    private void handleSnapshotReceived(Snapshot snapshot, byte[] zippedSave) {
        pendingCopy = new PendingCopy(snapshot, zippedSave);
        boolean hasOpenCopy = hasOpenCopy();
        if (!hasOpenCopy || (snapshot.reason() == SnapshotReason.CONNECT)) {
            loadPendingCopy();
        } else if (snapshot.reason() == SnapshotReason.NEW_DAY) {
            autoRefreshSecondsLeft = AUTO_REFRESH_SECONDS;
            autoRefreshTimer.restart();
            fireChanged();
        } else {
            fireChanged();
        }
    }

    private void handleHostStateChanged(HostState state) {
        hostState = state;
        fireChanged();
    }

    /** The connection is gone. Keep the open copy, if there is one, and show that it is no longer live. */
    private void connectionEnded() {
        client = null;
        stopAutoRefresh();
        pendingCopy = null;
        clientState = hasOpenCopy() ? ClientState.DISCONNECTED : ClientState.NONE;
        fireChanged();
    }

    /** Forgets the session completely, because a normal campaign is opening or MekHQ is closing. */
    private void endClientSession() {
        CampaignSessionClient open = client;
        client = null;
        if (open != null) {
            open.disconnect();
        }
        stopAutoRefresh();
        pendingCopy = null;
        welcome = null;
        loadedSeq = 0;
        loadedDate = "";
        clientState = ClientState.NONE;
        fireChanged();
    }

    private boolean hasOpenCopy() {
        return (app.getCampaigngui() != null) && app.getCampaign().isSessionCopy();
    }

    private void tickAutoRefresh() {
        if (autoRefreshSecondsLeft < 0) {
            autoRefreshTimer.stop();
            return;
        }
        autoRefreshSecondsLeft--;
        if (autoRefreshSecondsLeft <= 0) {
            loadPendingCopy();
        } else {
            fireChanged();
        }
    }

    private void stopAutoRefresh() {
        autoRefreshTimer.stop();
        autoRefreshSecondsLeft = -1;
    }

    private void loadPendingCopy() {
        PendingCopy copy = pendingCopy;
        if ((copy == null) || loadingCopy) {
            return;
        }
        pendingCopy = null;
        stopAutoRefresh();
        loadingCopy = true;
        lastProblem = "";
        fireChanged();

        if (!hasOpenCopy()) {
            // The first copy: game data may not be loaded yet, so use the full loading screen
            JFrame frame = ownerFrame;
            if (frame != null) {
                frame.setVisible(false);
            }
            DataLoadingDialog.sessionCopy(frame, app, copy.zippedSave(), campaign -> copyLoaded(copy, campaign))
                  .setVisible(true);
            return;
        }

        long start = System.currentTimeMillis();
        new SwingWorker<Campaign, Void>() {
            @Override
            protected Campaign doInBackground() throws Exception {
                Campaign campaign = CampaignLoader.loadFromStream(
                      new ByteArrayInputStream(SessionCodec.gunzip(copy.zippedSave())), app);
                campaign.setSessionCopy(true);
                CampaignLoader.applyLoadFixes(campaign);
                CampaignLoader.buildAlmanacs(campaign);
                return campaign;
            }

            @Override
            protected void done() {
                Campaign campaign = null;
                try {
                    campaign = get();
                    LOGGER.info("[CampaignSession] Copy {} loaded in {} ms", copy.snapshot().snapshotSeq(),
                          System.currentTimeMillis() - start);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } catch (ExecutionException exception) {
                    LOGGER.error("[CampaignSession] Copy {} failed to load", copy.snapshot().snapshotSeq(),
                          exception.getCause());
                }
                copyLoaded(copy, campaign);
            }
        }.execute();
    }

    /**
     * Opens a copy that finished loading, in place of whatever was open, keeping the player's tab and window.
     *
     * @param copy     the copy that was loaded
     * @param campaign the loaded campaign, or {@code null} if loading failed
     */
    private void copyLoaded(PendingCopy copy, @Nullable Campaign campaign) {
        loadingCopy = false;
        JFrame previousFrame = ownerFrame;
        if (campaign == null) {
            lastProblem = getTextAt(RESOURCE_BUNDLE, "copy.loadFailed");
            if (!hasOpenCopy()) {
                // The first copy failed, so there is nothing to show: go back to where the player joined from
                if (previousFrame != null) {
                    previousFrame.setVisible(true);
                }
                if (client != null) {
                    client.disconnect();
                }
                showMessage(lastProblem);
            }
            fireChanged();
            return;
        }

        MHQTabType selectedTab = null;
        Rectangle bounds = null;
        int extendedState = JFrame.NORMAL;
        CampaignGUI oldGui = app.getCampaigngui();
        if ((oldGui != null) && oldGui.getCampaign().isSessionCopy()) {
            selectedTab = oldGui.getSelectedTabType();
            bounds = oldGui.getFrame().getBounds();
            extendedState = oldGui.getFrame().getExtendedState();
        }

        campaign.setSessionCopy(true);
        app.activateCampaign(campaign);
        loadedSeq = copy.snapshot().snapshotSeq();
        loadedDate = copy.snapshot().campaignDate();

        CampaignGUI newGui = app.getCampaigngui();
        if (bounds != null) {
            newGui.getFrame().setBounds(bounds);
            newGui.getFrame().setExtendedState(extendedState);
        }
        if (selectedTab != null) {
            newGui.setSelectedTab(selectedTab);
        }
        if ((previousFrame != null) && (previousFrame != newGui.getFrame())) {
            previousFrame.dispose();
        }
        ownerFrame = newGui.getFrame();
        fireChanged();
    }
    // endregion Player

    private static String megabytes(long bytes) {
        return String.format("%.1f", bytes / (1024.0 * 1024.0));
    }
}
