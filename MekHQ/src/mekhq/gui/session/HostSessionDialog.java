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

import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.io.IOException;
import java.net.InetAddress;
import java.net.UnknownHostException;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;

import megamek.client.ui.util.UIUtil;
import megamek.logging.MMLogger;
import mekhq.MHQConstants;
import mekhq.campaign.Campaign;
import mekhq.gui.baseComponents.immersiveDialogs.ImmersiveDialogNotification;
import mekhq.session.CampaignSessionManager;
import mekhq.session.HostSettings;
import mekhq.session.SessionLimits;
import mekhq.session.SessionPreferences;
import mekhq.session.SessionPreferences.HostChoices;
import mekhq.session.SessionProtocolException;

/**
 * Asks the GM for the port, password and other settings of a campaign session, then starts it.
 */
public class HostSessionDialog extends JDialog {
    private static final MMLogger LOGGER = MMLogger.create(HostSessionDialog.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final int[] TIMER_CHOICES_MINUTES = { 0, 1, 2, 5, 10 };
    private static final int DEFAULT_TIMER_MINUTES = 2;
    private static final int FIELD_COLUMNS = 16;
    private static final int PADDING = 10;
    private static final int GAP = 4;
    private static final int TEXT_WIDTH = 420;
    private static final int MAX_PORT = 65535;
    private static final int MAX_PLAYERS = 32;

    private static final HostChoices DEFAULTS = new HostChoices("GM", SessionLimits.DEFAULT_PORT,
          SessionLimits.DEFAULT_MAX_PLAYERS, DEFAULT_TIMER_MINUTES);

    // The password is never saved to disk, so it is only kept while MekHQ runs
    private static String lastPassword = "";

    private final Campaign campaign;
    private final CampaignSessionManager sessionManager;
    // What the GM chose last time, saved with MekHQ's settings. Read before the fields below, which start from it.
    private final HostChoices saved = SessionPreferences.loadHost(DEFAULTS);
    private final JTextField txtGmName = new JTextField(saved.gmName(), FIELD_COLUMNS);
    private final JSpinner spnPort = new JSpinner(new SpinnerNumberModel(Math.clamp(saved.port(), 1, MAX_PORT), 1,
          MAX_PORT, 1));
    private final JTextField txtPassword = new JTextField(lastPassword, FIELD_COLUMNS);
    private final JSpinner spnMaxPlayers = new JSpinner(new SpinnerNumberModel(
          Math.clamp(saved.maxPlayers(), 1, MAX_PLAYERS), 1, MAX_PLAYERS, 1));
    private final JComboBox<String> cboTimer = new JComboBox<>();

    /**
     * @param frame          the GM's campaign window
     * @param campaign       the campaign to host
     * @param sessionManager starts the session
     */
    public HostSessionDialog(JFrame frame, Campaign campaign, CampaignSessionManager sessionManager) {
        super(frame, getTextAt(RESOURCE_BUNDLE, "host.title"), true);
        this.campaign = campaign;
        this.sessionManager = sessionManager;
        initialize();
        pack();
        setLocationRelativeTo(frame);
    }

    private void initialize() {
        spnPort.setEditor(new JSpinner.NumberEditor(spnPort, "#"));
        for (int minutes : TIMER_CHOICES_MINUTES) {
            cboTimer.addItem(timerLabel(minutes));
            if (minutes == saved.timerMinutes()) {
                cboTimer.setSelectedIndex(cboTimer.getItemCount() - 1);
            }
        }

        int padding = UIUtil.scaleForGUI(PADDING);
        JPanel content = new JPanel(new BorderLayout(padding, padding));
        content.setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));

        JLabel lblIntro = new JLabel(getTextAt(RESOURCE_BUNDLE, "host.intro"));
        lblIntro.setPreferredSize(UIUtil.scaleForGUI(TEXT_WIDTH, 50));
        content.add(lblIntro, BorderLayout.PAGE_START);

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        addRow(form, row++, "host.gmName", txtGmName);
        addRow(form, row++, "host.port", spnPort);
        addRow(form, row++, "host.password", txtPassword);
        addRow(form, row++, "host.maxPlayers", spnMaxPlayers);
        addRow(form, row++, "host.timer", cboTimer);
        addRow(form, row, "host.address", new JLabel(localAddress()));
        content.add(form, BorderLayout.CENTER);

        JPanel bottom = new JPanel(new BorderLayout(padding, padding));
        JLabel lblWarning = new JLabel(getTextAt(RESOURCE_BUNDLE, "host.warning"));
        lblWarning.setPreferredSize(UIUtil.scaleForGUI(TEXT_WIDTH, 60));
        bottom.add(lblWarning, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        JButton btnCancel = new JButton(getTextAt(RESOURCE_BUNDLE, "host.cancel"));
        btnCancel.addActionListener(event -> dispose());
        JButton btnStart = new JButton(getTextAt(RESOURCE_BUNDLE, "host.start"));
        btnStart.addActionListener(event -> startSession());
        buttons.add(btnCancel);
        buttons.add(btnStart);
        bottom.add(buttons, BorderLayout.PAGE_END);
        content.add(bottom, BorderLayout.PAGE_END);

        setContentPane(content);
        getRootPane().setDefaultButton(btnStart);
    }

    private static void addRow(JPanel form, int row, String labelKey, Component field) {
        int gap = UIUtil.scaleForGUI(GAP);
        GridBagConstraints constraints = new GridBagConstraints();
        constraints.gridy = row;
        constraints.insets = new Insets(gap, gap, gap, gap);
        constraints.anchor = GridBagConstraints.LINE_START;
        constraints.gridx = 0;
        form.add(new JLabel(getTextAt(RESOURCE_BUNDLE, labelKey)), constraints);
        constraints.gridx = 1;
        constraints.weightx = 1.0;
        constraints.fill = GridBagConstraints.HORIZONTAL;
        form.add(field, constraints);
    }

    private static String timerLabel(int minutes) {
        if (minutes == 0) {
            return getTextAt(RESOURCE_BUNDLE, "host.timer.off");
        }
        if (minutes == 1) {
            return getTextAt(RESOURCE_BUNDLE, "host.timer.minute");
        }
        return getFormattedTextAt(RESOURCE_BUNDLE, "host.timer.minutes", minutes);
    }

    private static String localAddress() {
        try {
            return InetAddress.getLocalHost().getHostAddress();
        } catch (UnknownHostException exception) {
            LOGGER.debug("[CampaignSession] Could not find the local address: {}", exception.getMessage());
            return getTextAt(RESOURCE_BUNDLE, "host.address.unknown");
        }
    }

    /**
     * Starts hosting with the settings already in the fields, without showing the dialog. Used to host a campaign
     * again after MekHQ restarts.
     *
     * @return {@code true} if hosting started; {@code false} if it did not, and the GM was told why
     */
    public boolean startNow() {
        LOGGER.info("[CampaignSession] Hosting again with the saved settings");
        startSession();
        return sessionManager.isHosting();
    }

    private void startSession() {
        String gmName = txtGmName.getText().strip();
        if (gmName.isEmpty()) {
            LOGGER.info("[CampaignSession] Start Session clicked with no GM name; asking for one");
            new ImmersiveDialogNotification(campaign, getTextAt(RESOURCE_BUNDLE, "host.nameNeeded"), true);
            return;
        }
        int port = (Integer) spnPort.getValue();
        int maxPlayers = (Integer) spnMaxPlayers.getValue();
        int timerMinutes = TIMER_CHOICES_MINUTES[Math.max(0, cboTimer.getSelectedIndex())];
        String password = txtPassword.getText();
        String version = MHQConstants.VERSION.toString();
        HostSettings settings = new HostSettings(port, password, maxPlayers, gmName, campaign.getPlayerForce().getName(), version,
              version);

        String passwordState = password.isEmpty() ? "none" : "set";
        LOGGER.info("[CampaignSession] Start Session clicked: GM {}, port {}, up to {} players, timer {} min, "
              + "password {}", gmName, port, maxPlayers, timerMinutes, passwordState);
        try {
            sessionManager.startHosting(settings, timerMinutes);
        } catch (SessionProtocolException exception) {
            // The campaign is too large; the message already says so in the player's words
            new ImmersiveDialogNotification(campaign, exception.getMessage(), true);
            return;
        } catch (IOException exception) {
            LOGGER.warn("[CampaignSession] Could not open port {}: {}", port, exception.getMessage());
            new ImmersiveDialogNotification(campaign,
                  getFormattedTextAt(RESOURCE_BUNDLE, "host.portInUse", String.valueOf(port)), true);
            return;
        } catch (RuntimeException exception) {
            // Without this the error vanishes on the Swing thread and the GM sees nothing happen
            LOGGER.error("[CampaignSession] Hosting failed to start", exception);
            new ImmersiveDialogNotification(campaign,
                  getFormattedTextAt(RESOURCE_BUNDLE, "host.failed", String.valueOf(exception.getMessage())), true);
            return;
        }
        LOGGER.info("[CampaignSession] Host dialog closing; hosting is {}",
              sessionManager.isHosting() ? "running" : "NOT running");

        lastPassword = password;
        SessionPreferences.saveHost(new HostChoices(gmName, port, maxPlayers, timerMinutes));
        dispose();
    }
}
