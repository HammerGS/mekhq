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
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JSpinner;
import javax.swing.JTextField;
import javax.swing.SpinnerNumberModel;

import megamek.client.ui.util.UIUtil;
import mekhq.MHQConstants;
import mekhq.session.CampaignSessionManager;
import mekhq.session.JoinSettings;
import mekhq.session.SessionLimits;
import mekhq.session.SessionPreferences;
import mekhq.session.SessionPreferences.JoinChoices;

/**
 * Asks a player for the GM's address, the session password and a name, then connects.
 *
 * <p>It can open from the start screen, before any campaign exists, so its own messages are plain message boxes
 * rather than campaign dialogs.</p>
 */
public class JoinSessionDialog extends JDialog {
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final int FIELD_COLUMNS = 16;
    private static final int PADDING = 10;
    private static final int GAP = 4;
    private static final int TEXT_WIDTH = 420;
    private static final int MAX_PORT = 65535;

    private static final JoinChoices DEFAULTS = new JoinChoices("", SessionLimits.DEFAULT_PORT, "");

    private final JFrame ownerFrame;
    private final CampaignSessionManager sessionManager;
    // What the player typed last time, saved with MekHQ's settings. Read before the fields below, which start from
    // it. The password is never saved.
    private final JoinChoices saved = SessionPreferences.loadJoin(DEFAULTS);
    private final JTextField txtAddress = new JTextField(saved.address(), FIELD_COLUMNS);
    private final JSpinner spnPort = new JSpinner(new SpinnerNumberModel(Math.clamp(saved.port(), 1, MAX_PORT), 1,
          MAX_PORT, 1));
    private final JPasswordField txtPassword = new JPasswordField(FIELD_COLUMNS);
    private final JTextField txtName = new JTextField(saved.name(), FIELD_COLUMNS);

    /**
     * @param frame          the window the player is joining from: the start screen or a campaign window
     * @param sessionManager makes the connection
     */
    public JoinSessionDialog(JFrame frame, CampaignSessionManager sessionManager) {
        super(frame, getTextAt(RESOURCE_BUNDLE, "join.title"), true);
        this.ownerFrame = frame;
        this.sessionManager = sessionManager;
        initialize();
        pack();
        setLocationRelativeTo(frame);
    }

    private void initialize() {
        spnPort.setEditor(new JSpinner.NumberEditor(spnPort, "#"));

        int padding = UIUtil.scaleForGUI(PADDING);
        JPanel content = new JPanel(new BorderLayout(padding, padding));
        content.setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));

        JLabel lblIntro = new JLabel(getTextAt(RESOURCE_BUNDLE, "join.intro"));
        lblIntro.setPreferredSize(UIUtil.scaleForGUI(TEXT_WIDTH, 50));
        content.add(lblIntro, BorderLayout.PAGE_START);

        JPanel form = new JPanel(new GridBagLayout());
        int row = 0;
        addRow(form, row++, "join.address", txtAddress);
        addRow(form, row++, "join.port", spnPort);
        addRow(form, row++, "join.password", txtPassword);
        addRow(form, row, "join.name", txtName);
        content.add(form, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        JButton btnCancel = new JButton(getTextAt(RESOURCE_BUNDLE, "join.cancel"));
        btnCancel.addActionListener(event -> dispose());
        JButton btnConnect = new JButton(getTextAt(RESOURCE_BUNDLE, "join.connect"));
        btnConnect.addActionListener(event -> connect());
        buttons.add(btnCancel);
        buttons.add(btnConnect);
        content.add(buttons, BorderLayout.PAGE_END);

        setContentPane(content);
        getRootPane().setDefaultButton(btnConnect);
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

    private void connect() {
        String address = txtAddress.getText().strip();
        String name = txtName.getText().strip();
        if (address.isEmpty()) {
            showProblem(getTextAt(RESOURCE_BUNDLE, "join.addressNeeded"));
            return;
        }
        if (name.isEmpty() || (name.length() > SessionLimits.MAX_NAME_LENGTH)) {
            showProblem(getFormattedTextAt(RESOURCE_BUNDLE, "join.nameNeeded", SessionLimits.MAX_NAME_LENGTH));
            return;
        }
        int port = (Integer) spnPort.getValue();
        String version = MHQConstants.VERSION.toString();
        JoinSettings settings = new JoinSettings(address, port, new String(txtPassword.getPassword()), name, version,
              version);

        SessionPreferences.saveJoin(new JoinChoices(address, port, name));
        dispose();
        sessionManager.join(settings, ownerFrame);
    }

    private void showProblem(String message) {
        JOptionPane.showMessageDialog(this, message, getTextAt(RESOURCE_BUNDLE, "join.title"),
              JOptionPane.WARNING_MESSAGE);
    }
}
