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
package mekhq.gui.session;

import static mekhq.utilities.MHQInternationalization.getFormattedTextAt;
import static mekhq.utilities.MHQInternationalization.getTextAt;

import java.awt.Color;
import java.awt.Font;
import java.awt.geom.Point2D;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.Icon;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import jakarta.annotation.Nullable;
import megamek.client.ui.util.UIUtil;
import megamek.common.event.Subscribe;
import megamek.logging.MMLogger;
import mekhq.MHQOptionsChangedEvent;
import mekhq.MekHQ;
import mekhq.gui.CampaignGUI;
import mekhq.gui.CampaignGuiTab;
import mekhq.gui.enums.MHQTabType;
import mekhq.gui.session.PresenceRowMarkers.RowMark;
import mekhq.session.CampaignSessionHost;
import mekhq.session.CampaignSessionManager;
import mekhq.session.CampaignSessionManager.ClientState;
import mekhq.session.ConnectedPlayer;
import mekhq.session.JoinSettings;
import mekhq.session.SessionMessage.GmPresence;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.LookHere;
import mekhq.session.SessionMessage.SnapshotReason;
import mekhq.session.SessionMessage.Welcome;
import mekhq.session.SessionRole;

/**
 * The strip across the top of the campaign window during a campaign session. For the GM it shows who is connected
 * and what a sync costs. For a player it says the campaign is a view-only copy and offers the next copy.
 *
 * <p>Outside a session it shows only when Allow Multiplayer MekHQ is on in the client options, and then offers to
 * host or join. A player in someone else's session sees Host greyed out.</p>
 */
public class SessionBanner extends JPanel {
    private static final MMLogger LOGGER = MMLogger.create(SessionBanner.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final String SEPARATOR = " - ";
    /** A filled circle, written as an HTML character reference so the source stays plain ASCII. */
    private static final String HTML_DOT = "&#9679;";
    private static final int PADDING = 4;
    private static final int GAP = 6;
    private static final double BYTES_PER_MEGABYTE = 1024.0 * 1024.0;
    private static final double MILLIS_PER_SECOND = 1000.0;

    private final CampaignSessionManager sessionManager;
    private final CampaignGUI gui;
    private final Runnable changeListener = this::refresh;
    private final PresenceRowMarkers rowMarkers;
    private boolean hasTabMarks;
    private final JLabel lblStatus = new JLabel();
    private final JPanel noticeRow = new JPanel();
    private final JLabel lblLookHere = new JLabel();
    private final JButton btnGoThere = button("banner.goThere", "banner.goThere.tooltip");
    private final JButton btnDismiss = button("banner.dismiss", null);
    private long shownLookHereCount;
    /** Which "Look here" last had its spot ring shown, so each ring shows once however the tab is reached. */
    private long ringShownForCount;
    private final JButton btnLookHere = button("banner.lookHere", "banner.lookHere.tooltip");
    private final JButton btnPlayers = button("banner.host.players.button", "banner.host.players.button.tooltip");
    private final JButton btnSync = button("banner.host.sync", "banner.host.sync.tooltip");
    private final JButton btnStop = button("banner.host.stop", null);
    private final JButton btnRefresh = button("banner.client.refresh", "banner.client.refresh.tooltip");
    private final JButton btnHold = button("banner.client.hold", "banner.client.hold.tooltip");
    private final JButton btnRequest = button("banner.client.request", "banner.client.request.tooltip");
    private final JButton btnReconnect = button("banner.client.reconnect", null);
    private final JButton btnLeave = button("banner.client.leave", null);
    private final JButton btnHost = button("banner.local.host", "banner.local.host.tooltip");
    private final JButton btnJoin = button("banner.local.join", "banner.local.join.tooltip");
    private final JButton btnPrivacy = button("banner.privacy", "banner.privacy.tooltip");

    /**
     * @param sessionManager the session this banner shows
     * @param gui            the campaign window the banner sits in
     */
    public SessionBanner(CampaignSessionManager sessionManager, CampaignGUI gui) {
        this.sessionManager = sessionManager;
        this.gui = gui;
        rowMarkers = new PresenceRowMarkers(gui);
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        int padding = UIUtil.scaleForGUI(PADDING);
        setBorder(BorderFactory.createCompoundBorder(
              BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Separator.foreground")),
              BorderFactory.createEmptyBorder(padding, padding * 2, padding, padding * 2)));
        lblStatus.setFont(lblStatus.getFont().deriveFont(Font.BOLD));

        JPanel statusRow = new JPanel();
        statusRow.setOpaque(false);
        statusRow.setLayout(new BoxLayout(statusRow, BoxLayout.X_AXIS));
        statusRow.add(lblStatus);
        statusRow.add(Box.createHorizontalGlue());
        for (JButton button : allButtons()) {
            statusRow.add(Box.createHorizontalStrut(UIUtil.scaleForGUI(GAP)));
            statusRow.add(button);
        }
        add(statusRow);

        // A "Look here" from someone else shows on a second line, until it is dismissed or goes stale
        noticeRow.setOpaque(false);
        noticeRow.setLayout(new BoxLayout(noticeRow, BoxLayout.X_AXIS));
        noticeRow.setBorder(BorderFactory.createEmptyBorder(padding, 0, 0, 0));
        noticeRow.add(lblLookHere);
        noticeRow.add(Box.createHorizontalStrut(UIUtil.scaleForGUI(GAP)));
        noticeRow.add(btnGoThere);
        noticeRow.add(Box.createHorizontalStrut(UIUtil.scaleForGUI(GAP)));
        noticeRow.add(btnDismiss);
        noticeRow.add(Box.createHorizontalGlue());
        noticeRow.setVisible(false);
        add(noticeRow);

        btnLookHere.addActionListener(event -> LookHerePicker.start(gui, sessionManager));
        btnGoThere.addActionListener(event -> goToLookHere());
        // Reaching the spot's tab any way at all, not only with Go There, shows the ring while the notice is up
        gui.getTabMain().addChangeListener(event -> showSpotOnArrival());
        btnDismiss.addActionListener(event -> sessionManager.dismissLookHere());

        btnPlayers.addActionListener(event -> new SessionPlayersDialog(gui, sessionManager).setVisible(true));

        btnSync.addActionListener(event -> sessionManager.syncNow(SnapshotReason.MANUAL));
        btnStop.addActionListener(event -> sessionManager.stopHosting());
        btnRefresh.addActionListener(event -> sessionManager.refreshNow());
        btnHold.addActionListener(event -> sessionManager.holdAutoRefresh());
        btnRequest.addActionListener(event -> sessionManager.requestFreshCopy());
        btnReconnect.addActionListener(event -> sessionManager.reconnect());
        btnLeave.addActionListener(event -> sessionManager.leave());
        btnHost.addActionListener(event -> new HostSessionDialog(gui.getFrame(), gui.getCampaign(), sessionManager)
                                                 .setVisible(true));
        btnJoin.addActionListener(event -> new JoinSessionDialog(gui.getFrame(), sessionManager).setVisible(true));
        btnPrivacy.addActionListener(event -> new SessionPrivacyDialog(gui.getFrame(), gui.getCampaign(),
              sessionManager).setVisible(true));
        refresh();
    }

    private List<JButton> allButtons() {
        return List.of(btnHost, btnJoin, btnPrivacy, btnLookHere, btnPlayers, btnSync, btnStop, btnRefresh, btnHold,
              btnRequest, btnReconnect, btnLeave);
    }

    /**
     * Someone whose place this window shows: a player, on the GM's screen, or the GM, on a player's screen.
     *
     * @param name        the person's name
     * @param tab         the main tab they are on, or empty
     * @param selection   what they have selected, as text, or empty
     * @param selectionId the item they have selected, or empty
     * @param color       their colour
     */
    private record Watcher(String name, String tab, String selection, String selectionId, Color color) {}

    /**
     * @return the players while hosting, the GM while connected as a player, or nobody outside a session
     */
    private List<Watcher> watchers() {
        List<Watcher> watchers = new ArrayList<>();
        CampaignSessionHost host = sessionManager.getHost();
        if (host != null) {
            for (ConnectedPlayer player : host.getPlayers()) {
                watchers.add(new Watcher(player.name(), player.tab(), player.selection(), player.selectionId(),
                      PlayerColors.colorFor(player.colorSlot())));
            }
            return watchers;
        }
        GmPresence gmPresence = sessionManager.getGmPresence();
        Welcome welcome = sessionManager.getWelcome();
        if ((gmPresence != null) && (welcome != null) && (sessionManager.getClientState() == ClientState.CONNECTED)) {
            watchers.add(new Watcher(welcome.gmName(), gmPresence.tab(), gmPresence.selection(),
                  gmPresence.selectionId(), PlayerColors.GM_COLOR));
        }
        return watchers;
    }

    /**
     * Marks each tab with a dot in the colour of everyone looking at it, lists their names in the tab's tooltip, and
     * marks the rows they have selected. Clears all of it once nobody is left to show.
     */
    private void showWatchers() {
        List<Watcher> watchers = watchers();
        if (watchers.isEmpty() && !hasTabMarks) {
            return;
        }
        Map<String, List<Watcher>> watchersByTab = new HashMap<>();
        Map<String, List<RowMark>> rowMarks = new HashMap<>();
        for (Watcher watcher : watchers) {
            if (!watcher.tab().isEmpty()) {
                watchersByTab.computeIfAbsent(watcher.tab(), tab -> new ArrayList<>()).add(watcher);
            }
            if (!watcher.selectionId().isEmpty()) {
                rowMarks.computeIfAbsent(watcher.selectionId(), key -> new ArrayList<>())
                      .add(new RowMark(watcher.name(), watcher.selection(), watcher.color()));
            }
        }
        rowMarkers.update(rowMarks);
        JTabbedPane tabMain = gui.getTabMain();
        if (tabMain == null) {
            return;
        }
        for (int i = 0; i < tabMain.getTabCount(); i++) {
            String tooltip = null;
            Icon dots = null;
            if (tabMain.getComponentAt(i) instanceof CampaignGuiTab tab) {
                List<Watcher> watchersHere = watchersByTab.get(tab.tabType().name());
                if (watchersHere != null) {
                    List<String> names = new ArrayList<>();
                    List<Color> colors = new ArrayList<>();
                    for (Watcher watcher : watchersHere) {
                        names.add(watcher.name());
                        colors.add(watcher.color());
                    }
                    tooltip = getFormattedTextAt(RESOURCE_BUNDLE, "tab.playersHere", String.join(", ", names));
                    dots = PlayerColors.dots(colors);
                }
            }
            tabMain.setToolTipTextAt(i, tooltip);
            tabMain.setIconAt(i, dots);
        }
        hasTabMarks = !watchers.isEmpty();
    }

    /**
     * @param text plain text
     *
     * @return the text made safe to put inside HTML
     */
    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /**
     * @param player a connected player
     *
     * @return the player's name with a dot in their colour in front, as HTML
     */
    private static String coloredName(ConnectedPlayer player) {
        return coloredName(player.name(), PlayerColors.colorFor(player.colorSlot()));
    }

    /**
     * @param name  a name
     * @param color the colour to show it with
     *
     * @return the name with a dot in that colour in front, as HTML
     */
    private static String coloredName(String name, Color color) {
        return "<font color='" + PlayerColors.toHex(color) + "'>" + HTML_DOT + "</font>&nbsp;" + escapeHtml(name);
    }

    /**
     * @return where the GM is looking, as HTML for the player's banner; empty if not known yet
     */
    private String gmLocation(Welcome welcome) {
        GmPresence gmPresence = sessionManager.getGmPresence();
        if ((gmPresence == null) || gmPresence.tab().isEmpty()) {
            return "";
        }
        String place = PresenceLabels.tabName(gmPresence.tab());
        if (!gmPresence.selection().isEmpty()) {
            place = getFormattedTextAt(RESOURCE_BUNDLE, "banner.host.playerOnTab", place, gmPresence.selection());
        }
        return getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.gmLocation",
              coloredName(welcome.gmName(), PlayerColors.GM_COLOR), escapeHtml(place));
    }

    private static JButton button(String textKey, @Nullable String tooltipKey) {
        JButton button = new JButton(getTextAt(RESOURCE_BUNDLE, textKey));
        if (tooltipKey != null) {
            button.setToolTipText(getTextAt(RESOURCE_BUNDLE, tooltipKey));
        }
        button.setFocusable(false);
        return button;
    }

    @Override
    public void addNotify() {
        super.addNotify();
        sessionManager.addChangeListener(changeListener);
        MekHQ.registerHandler(this);
        refresh();
    }

    @Override
    public void removeNotify() {
        sessionManager.removeChangeListener(changeListener);
        MekHQ.unregisterHandler(this);
        super.removeNotify();
    }

    /**
     * Shows or hides the bar when Allow Multiplayer MekHQ is turned on or off.
     *
     * @param event the client options changed
     */
    @Subscribe
    public void handle(MHQOptionsChangedEvent event) {
        refresh();
    }

    /**
     * Shows the last "Look here" from someone else, and flashes its row the first time it shows.
     */
    private void showLookHere() {
        LookHere lookHere = sessionManager.getLookHere();
        noticeRow.setVisible(lookHere != null);
        if (lookHere == null) {
            return;
        }
        Color color = lookHereColor(lookHere);
        if (sessionManager.getLookHereCount() != shownLookHereCount) {
            shownLookHereCount = sessionManager.getLookHereCount();
            LOGGER.debug("[CampaignSession] Showing Look here {} from {}: tab {}, row '{}' ({}), spot {}",
                  shownLookHereCount, lookHere.from(), lookHere.tab(), lookHere.selection(), lookHere.selectionId(),
                  lookHere.hasSpot() ? (lookHere.spotX() + "," + lookHere.spotY()) : "none");
            rowMarkers.flash(lookHere.selectionId(), color);
            showSpotIfOnItsTab(lookHere, color, shownLookHereCount);
        }
        String place = PresenceLabels.tabName(lookHere.tab());
        if (lookHere.hasSpot()) {
            place = getFormattedTextAt(RESOURCE_BUNDLE, "banner.lookHere.spot", place);
        } else if (!lookHere.selection().isEmpty()) {
            place = getFormattedTextAt(RESOURCE_BUNDLE, "banner.host.playerOnTab", place, lookHere.selection());
        }
        lblLookHere.setText("<html>" + getFormattedTextAt(RESOURCE_BUNDLE, "banner.lookHere.notice",
              coloredName(lookHere.from(), color), escapeHtml(place)) + "</html>");
    }

    private void goToLookHere() {
        LookHere lookHere = sessionManager.getLookHere();
        if (lookHere == null) {
            return;
        }
        Color color = lookHereColor(lookHere);
        LOGGER.debug("[CampaignSession] Go there clicked for {}'s Look here on {}", lookHere.from(), lookHere.tab());
        rowMarkers.goTo(lookHere.tab(), lookHere.selectionId(), color);
        long count = sessionManager.getLookHereCount();
        // The tab has only just been switched to, so wait for it to be laid out before placing the ring
        SwingUtilities.invokeLater(() -> showSpotIfOnItsTab(lookHere, color, count));
        sessionManager.dismissLookHere();
    }

    /** The window switched tabs: if a "Look here" spot is waiting for this tab, show its ring now. */
    private void showSpotOnArrival() {
        LookHere lookHere = sessionManager.getLookHere();
        if ((lookHere == null) || !lookHere.hasSpot()) {
            return;
        }
        long count = sessionManager.getLookHereCount();
        Color color = lookHereColor(lookHere);
        LOGGER.debug("[CampaignSession] Tab changed to {} while {}'s Look here for {} is up", gui.getSelectedTabType(),
              lookHere.from(), lookHere.tab());
        // Wait for the new tab to be laid out before placing the ring
        SwingUtilities.invokeLater(() -> showSpotIfOnItsTab(lookHere, color, count));
    }

    /**
     * Shows a "Look here" spot as a ring, if this window is on the tab it points at and that ring has not shown yet.
     *
     * @param lookHere the "Look here", which may not have a spot
     * @param color    the sender's colour
     * @param count    which "Look here" this is, as counted by the session manager
     */
    private void showSpotIfOnItsTab(LookHere lookHere, Color color, long count) {
        if (!lookHere.hasSpot()) {
            return;
        }
        if (count == ringShownForCount) {
            LOGGER.debug("[CampaignSession] Spot ring for Look here {} already shown", count);
            return;
        }
        MHQTabType tabType = gui.getSelectedTabType();
        if ((tabType != null) && tabType.name().equals(lookHere.tab())) {
            ringShownForCount = count;
            SpotRing.show(gui, new Point2D.Double(lookHere.spotX(), lookHere.spotY()), color);
        } else {
            LOGGER.debug("[CampaignSession] Spot ring not shown yet: this window is on {}, the spot is on {}",
                  tabType, lookHere.tab());
        }
    }

    private static Color lookHereColor(LookHere lookHere) {
        return (lookHere.colorSlot() == LookHere.GM_COLOR_SLOT)
              ? PlayerColors.GM_COLOR
              : PlayerColors.colorFor(lookHere.colorSlot());
    }

    /** Rebuilds the text and shows the buttons that apply to the session's current state. */
    private void refresh() {
        SessionRole role = sessionManager.getRole();
        for (JButton button : allButtons()) {
            button.setVisible(false);
        }
        btnHost.setEnabled(true);
        btnHost.setToolTipText(getTextAt(RESOURCE_BUNDLE, "banner.local.host.tooltip"));
        showWatchers();
        showLookHere();
        boolean isMultiplayerAllowed = MekHQ.getMHQOptions().getAllowMultiplayer();
        setVisible((role != SessionRole.LOCAL) || isMultiplayerAllowed);
        if (role == SessionRole.HOST) {
            refreshAsHost();
        } else if (role == SessionRole.CLIENT) {
            refreshAsPlayer();
        } else if (isMultiplayerAllowed) {
            refreshAsLocal();
        }
        revalidate();
        repaint();
    }

    /** Outside a session, with Allow Multiplayer MekHQ on: offers to host this campaign or join someone else's. */
    private void refreshAsLocal() {
        boolean isViewOnly = gui.getCampaign().isSessionCopy();
        lblStatus.setText(getTextAt(RESOURCE_BUNDLE, "banner.local"));
        btnHost.setVisible(true);
        btnHost.setEnabled(!isViewOnly);
        btnJoin.setVisible(true);
        btnPrivacy.setVisible(!isViewOnly);
    }

    private void refreshAsHost() {
        CampaignSessionHost host = sessionManager.getHost();
        if (host == null) {
            return;
        }
        List<String> parts = new ArrayList<>();
        parts.add(escapeHtml(getFormattedTextAt(RESOURCE_BUNDLE, "banner.host", host.getSettings().campaignName(),
              String.valueOf(host.getPort()))));

        List<String> names = new ArrayList<>();
        for (ConnectedPlayer player : host.getPlayers()) {
            String tabName = PresenceLabels.tabName(player.tab());
            names.add(tabName.isEmpty()
                  ? coloredName(player)
                  : getFormattedTextAt(RESOURCE_BUNDLE, "banner.host.playerOnTab", coloredName(player),
                        escapeHtml(tabName)));
        }
        parts.add(names.isEmpty()
              ? getTextAt(RESOURCE_BUNDLE, "banner.host.noPlayers")
              : getFormattedTextAt(RESOURCE_BUNDLE, "banner.host.players", names.size(), String.join(", ", names)));

        parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.host.lastCopy",
              String.format("%.1f", sessionManager.getLastZippedBytes() / BYTES_PER_MEGABYTE),
              String.format("%.2f", sessionManager.getLastWriteMillis() / MILLIS_PER_SECOND)));

        boolean isSlow = sessionManager.getLastWriteMillis() > CampaignSessionManager.SLOW_SYNC_MILLIS;
        boolean isTimerOn = sessionManager.getTimerMinutes() > 0;
        if (isSlow && isTimerOn) {
            parts.add(escapeHtml(getTextAt(RESOURCE_BUNDLE, "banner.host.slow")));
        }
        lblStatus.setText("<html>" + String.join(SEPARATOR, parts) + "</html>");
        btnPrivacy.setVisible(true);
        btnLookHere.setVisible(true);
        btnPlayers.setVisible(true);
        btnSync.setVisible(true);
        btnStop.setVisible(true);
    }

    private void refreshAsPlayer() {
        ClientState state = sessionManager.getClientState();
        JoinSettings settings = sessionManager.getJoinSettings();
        Welcome welcome = sessionManager.getWelcome();
        List<String> parts = new ArrayList<>();

        if (state == ClientState.DISCONNECTED) {
            parts.add(escapeHtml(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.disconnected",
                  sessionManager.getLoadedDate())));
            btnReconnect.setVisible(settings != null);
        } else if ((state == ClientState.CONNECTING) || (welcome == null)) {
            parts.add(escapeHtml(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.connecting",
                  (settings == null) ? "" : settings.hostAddress())));
            btnLeave.setVisible(true);
        } else {
            parts.add(escapeHtml(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.viewing", welcome.campaignName(),
                  welcome.gmName(), (settings == null) ? "" : settings.playerName())));
            String gmLocation = gmLocation(welcome);
            if (!gmLocation.isEmpty()) {
                parts.add(gmLocation);
            }
            if (!sessionManager.getLoadedDate().isEmpty()) {
                parts.add(escapeHtml(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.copyDate",
                      sessionManager.getLoadedDate())));
            }
            addCopyStatus(parts);
            btnLookHere.setVisible(state == ClientState.CONNECTED);
            btnLeave.setVisible(true);
        }

        if (!sessionManager.getLastProblem().isEmpty()) {
            parts.add(escapeHtml(sessionManager.getLastProblem()));
        }
        lblStatus.setText("<html>" + String.join(SEPARATOR, parts) + "</html>");
        lblStatus.setToolTipText(null);
        // A player cannot host while in someone else's session; the button stays in view, greyed out, to say why
        btnHost.setVisible(true);
        btnHost.setEnabled(false);
        btnHost.setToolTipText(getTextAt(RESOURCE_BUNDLE, "banner.local.host.disabled"));
    }

    /** Adds what is happening with the next copy, and shows the buttons that go with it. */
    private void addCopyStatus(List<String> parts) {
        if (sessionManager.isLoadingCopy()) {
            parts.add(escapeHtml(getTextAt(RESOURCE_BUNDLE, "banner.client.loading")));
            return;
        }
        if (sessionManager.getHostState() == HostState.CLOSING) {
            parts.add(escapeHtml(getTextAt(RESOURCE_BUNDLE, "banner.client.hostClosing")));
        }
        if (!sessionManager.hasPendingCopy()) {
            btnRequest.setVisible(true);
            return;
        }
        int secondsLeft = sessionManager.getAutoRefreshSecondsLeft();
        if (secondsLeft >= 0) {
            parts.add(escapeHtml(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.newDay",
                  sessionManager.getPendingDate(), secondsLeft)));
            btnHold.setVisible(true);
        } else {
            parts.add(escapeHtml(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.newCopy",
                  sessionManager.getPendingDate())));
        }
        btnRefresh.setVisible(true);
    }
}
