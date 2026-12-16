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

import java.awt.Font;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTabbedPane;
import javax.swing.UIManager;

import jakarta.annotation.Nullable;
import megamek.client.ui.util.UIUtil;
import mekhq.gui.CampaignGUI;
import mekhq.gui.CampaignGuiTab;
import mekhq.session.CampaignSessionHost;
import mekhq.session.CampaignSessionManager;
import mekhq.session.CampaignSessionManager.ClientState;
import mekhq.session.ConnectedPlayer;
import mekhq.session.JoinSettings;
import mekhq.session.PresenceTracker;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.SnapshotReason;
import mekhq.session.SessionMessage.Welcome;
import mekhq.session.SessionRole;

/**
 * The strip across the top of the campaign window during a campaign session. For the GM it shows who is connected
 * and what a sync costs. For a player it says the campaign is a view-only copy and offers the next copy.
 *
 * <p>It is hidden outside a session.</p>
 */
public class SessionBanner extends JPanel {
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final String SEPARATOR = " - ";
    private static final int PADDING = 4;
    private static final int GAP = 6;
    private static final double BYTES_PER_MEGABYTE = 1024.0 * 1024.0;
    private static final double MILLIS_PER_SECOND = 1000.0;

    private final CampaignSessionManager sessionManager;
    private final CampaignGUI gui;
    private final Runnable changeListener = this::refresh;
    private boolean hasTabTooltips;
    private final JLabel lblStatus = new JLabel();
    private final JButton btnPlayers = button("banner.host.players.button", "banner.host.players.button.tooltip");
    private final JButton btnSync = button("banner.host.sync", "banner.host.sync.tooltip");
    private final JButton btnStop = button("banner.host.stop", null);
    private final JButton btnRefresh = button("banner.client.refresh", "banner.client.refresh.tooltip");
    private final JButton btnHold = button("banner.client.hold", "banner.client.hold.tooltip");
    private final JButton btnRequest = button("banner.client.request", "banner.client.request.tooltip");
    private final JButton btnReconnect = button("banner.client.reconnect", null);
    private final JButton btnLeave = button("banner.client.leave", null);

    /**
     * @param sessionManager the session this banner shows
     * @param gui            the campaign window the banner sits in
     */
    public SessionBanner(CampaignSessionManager sessionManager, CampaignGUI gui) {
        this.sessionManager = sessionManager;
        this.gui = gui;
        setLayout(new BoxLayout(this, BoxLayout.X_AXIS));
        int padding = UIUtil.scaleForGUI(PADDING);
        setBorder(BorderFactory.createCompoundBorder(
              BorderFactory.createMatteBorder(0, 0, 1, 0, UIManager.getColor("Separator.foreground")),
              BorderFactory.createEmptyBorder(padding, padding * 2, padding, padding * 2)));
        lblStatus.setFont(lblStatus.getFont().deriveFont(Font.BOLD));

        add(lblStatus);
        add(Box.createHorizontalGlue());
        for (JButton button : allButtons()) {
            add(Box.createHorizontalStrut(UIUtil.scaleForGUI(GAP)));
            add(button);
        }

        btnPlayers.addActionListener(event -> new SessionPlayersDialog(gui, sessionManager).setVisible(true));

        btnSync.addActionListener(event -> sessionManager.syncNow(SnapshotReason.MANUAL));
        btnStop.addActionListener(event -> sessionManager.stopHosting());
        btnRefresh.addActionListener(event -> sessionManager.refreshNow());
        btnHold.addActionListener(event -> sessionManager.holdAutoRefresh());
        btnRequest.addActionListener(event -> sessionManager.requestFreshCopy());
        btnReconnect.addActionListener(event -> sessionManager.reconnect());
        btnLeave.addActionListener(event -> sessionManager.leave());
        refresh();
    }

    private List<JButton> allButtons() {
        return List.of(btnPlayers, btnSync, btnStop, btnRefresh, btnHold, btnRequest, btnReconnect, btnLeave);
    }

    /**
     * Puts the names of the players looking at each tab in that tab's tooltip, while hosting. Clears them again once
     * the session stops.
     */
    private void showPlayersOnTabs() {
        CampaignSessionHost host = sessionManager.getHost();
        if ((host == null) && !hasTabTooltips) {
            return;
        }
        Map<String, List<String>> playersByTab = (host == null)
              ? Map.of()
              : PresenceTracker.playersByTab(host.getPlayers());
        JTabbedPane tabMain = gui.getTabMain();
        if (tabMain == null) {
            return;
        }
        for (int i = 0; i < tabMain.getTabCount(); i++) {
            String tooltip = null;
            if (tabMain.getComponentAt(i) instanceof CampaignGuiTab tab) {
                List<String> names = playersByTab.get(tab.tabType().name());
                if (names != null) {
                    tooltip = getFormattedTextAt(RESOURCE_BUNDLE, "tab.playersHere", String.join(", ", names));
                }
            }
            tabMain.setToolTipTextAt(i, tooltip);
        }
        hasTabTooltips = (host != null);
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
        refresh();
    }

    @Override
    public void removeNotify() {
        sessionManager.removeChangeListener(changeListener);
        super.removeNotify();
    }

    /** Rebuilds the text and shows the buttons that apply to the session's current state. */
    private void refresh() {
        SessionRole role = sessionManager.getRole();
        for (JButton button : allButtons()) {
            button.setVisible(false);
        }
        showPlayersOnTabs();
        setVisible(role != SessionRole.LOCAL);
        if (role == SessionRole.HOST) {
            refreshAsHost();
        } else if (role == SessionRole.CLIENT) {
            refreshAsPlayer();
        }
        revalidate();
        repaint();
    }

    private void refreshAsHost() {
        CampaignSessionHost host = sessionManager.getHost();
        if (host == null) {
            return;
        }
        List<String> parts = new ArrayList<>();
        parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.host", host.getSettings().campaignName(),
              String.valueOf(host.getPort())));

        List<String> names = new ArrayList<>();
        for (ConnectedPlayer player : host.getPlayers()) {
            String tabName = PresenceLabels.tabName(player.tab());
            names.add(tabName.isEmpty()
                  ? player.name()
                  : getFormattedTextAt(RESOURCE_BUNDLE, "banner.host.playerOnTab", player.name(), tabName));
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
            parts.add(getTextAt(RESOURCE_BUNDLE, "banner.host.slow"));
        }
        lblStatus.setText(String.join(SEPARATOR, parts));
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
            parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.disconnected",
                  sessionManager.getLoadedDate()));
            btnReconnect.setVisible(settings != null);
        } else if ((state == ClientState.CONNECTING) || (welcome == null)) {
            parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.connecting",
                  (settings == null) ? "" : settings.hostAddress()));
            btnLeave.setVisible(true);
        } else {
            parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.viewing", welcome.campaignName(),
                  welcome.gmName(), (settings == null) ? "" : settings.playerName()));
            if (!sessionManager.getLoadedDate().isEmpty()) {
                parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.copyDate",
                      sessionManager.getLoadedDate()));
            }
            addCopyStatus(parts);
            btnLeave.setVisible(true);
        }

        if (!sessionManager.getLastProblem().isEmpty()) {
            parts.add(sessionManager.getLastProblem());
        }
        lblStatus.setText(String.join(SEPARATOR, parts));
        lblStatus.setToolTipText(null);
    }

    /** Adds what is happening with the next copy, and shows the buttons that go with it. */
    private void addCopyStatus(List<String> parts) {
        if (sessionManager.isLoadingCopy()) {
            parts.add(getTextAt(RESOURCE_BUNDLE, "banner.client.loading"));
            return;
        }
        if (sessionManager.getHostState() == HostState.CLOSING) {
            parts.add(getTextAt(RESOURCE_BUNDLE, "banner.client.hostClosing"));
        }
        if (!sessionManager.hasPendingCopy()) {
            btnRequest.setVisible(true);
            return;
        }
        int secondsLeft = sessionManager.getAutoRefreshSecondsLeft();
        if (secondsLeft >= 0) {
            parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.newDay", sessionManager.getPendingDate(),
                  secondsLeft));
            btnHold.setVisible(true);
        } else {
            parts.add(getFormattedTextAt(RESOURCE_BUNDLE, "banner.client.newCopy",
                  sessionManager.getPendingDate()));
        }
        btnRefresh.setVisible(true);
    }
}
