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
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.EnumMap;
import java.util.Map;
import javax.swing.BorderFactory;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;

import megamek.client.ui.util.UIUtil;
import megamek.logging.MMLogger;
import mekhq.campaign.Campaign;
import mekhq.gui.enums.MHQTabType;
import mekhq.session.CampaignSessionManager;
import mekhq.session.SessionPrivacy;

/**
 * Lets the GM choose what players in a campaign session cannot see: enemy forces, and whole tabs. Hidden people are
 * chosen from the Personnel tab's right-click menu; this dialog only counts them.
 */
public class SessionPrivacyDialog extends JDialog {
    private static final MMLogger LOGGER = MMLogger.create(SessionPrivacyDialog.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final int PADDING = 10;
    private static final int TEXT_WIDTH = 420;
    private static final int TAB_COLUMNS = 2;

    private final Campaign campaign;
    private final CampaignSessionManager sessionManager;
    private final JCheckBox chkHideEnemy = new JCheckBox(getTextAt(RESOURCE_BUNDLE, "privacy.enemy"));
    private final Map<MHQTabType, JCheckBox> tabBoxes = new EnumMap<>(MHQTabType.class);

    /**
     * @param frame          the GM's campaign window
     * @param campaign       the GM's campaign, which holds the choices
     * @param sessionManager sends players a fresh copy when the choices change
     */
    public SessionPrivacyDialog(JFrame frame, Campaign campaign, CampaignSessionManager sessionManager) {
        super(frame, getTextAt(RESOURCE_BUNDLE, "privacy.title"), true);
        this.campaign = campaign;
        this.sessionManager = sessionManager;
        initialize();
        pack();
        setLocationRelativeTo(frame);
    }

    private void initialize() {
        SessionPrivacy privacy = campaign.getSessionPrivacy();
        int padding = UIUtil.scaleForGUI(PADDING);
        JPanel content = new JPanel(new BorderLayout(padding, padding));
        content.setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));

        JLabel lblIntro = new JLabel(getTextAt(RESOURCE_BUNDLE, "privacy.intro"));
        lblIntro.setPreferredSize(UIUtil.scaleForGUI(TEXT_WIDTH, 60));
        content.add(lblIntro, BorderLayout.PAGE_START);

        JPanel choices = new JPanel();
        choices.setLayout(new BoxLayout(choices, BoxLayout.PAGE_AXIS));

        chkHideEnemy.setSelected(privacy.isHideEnemyForces());
        chkHideEnemy.setToolTipText(getTextAt(RESOURCE_BUNDLE, "privacy.enemy.tooltip"));
        chkHideEnemy.setAlignmentX(LEFT_ALIGNMENT);
        choices.add(chkHideEnemy);

        JPanel tabsPanel = new JPanel(new GridLayout(0, TAB_COLUMNS));
        tabsPanel.setBorder(BorderFactory.createTitledBorder(getTextAt(RESOURCE_BUNDLE, "privacy.tabs")));
        tabsPanel.setAlignmentX(LEFT_ALIGNMENT);
        for (MHQTabType tab : MHQTabType.values()) {
            if (tab == MHQTabType.MEK_LAB) {
                // Players never get the Mek Lab, so there is nothing to choose
                continue;
            }
            JCheckBox box = new JCheckBox(tab.toString(), privacy.isTabHidden(tab));
            tabBoxes.put(tab, box);
            tabsPanel.add(box);
        }
        choices.add(tabsPanel);

        JLabel lblTabsNote = new JLabel(getTextAt(RESOURCE_BUNDLE, "privacy.tabs.note"));
        lblTabsNote.setPreferredSize(UIUtil.scaleForGUI(TEXT_WIDTH, 40));
        lblTabsNote.setAlignmentX(LEFT_ALIGNMENT);
        choices.add(lblTabsNote);

        JLabel lblPeople = new JLabel(getFormattedTextAt(RESOURCE_BUNDLE, "privacy.people",
              privacy.getHiddenPeople().size()));
        lblPeople.setPreferredSize(UIUtil.scaleForGUI(TEXT_WIDTH, 40));
        lblPeople.setAlignmentX(LEFT_ALIGNMENT);
        choices.add(lblPeople);
        content.add(choices, BorderLayout.CENTER);

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        JButton btnCancel = new JButton(getTextAt(RESOURCE_BUNDLE, "privacy.cancel"));
        btnCancel.addActionListener(event -> dispose());
        JButton btnSave = new JButton(getTextAt(RESOURCE_BUNDLE, "privacy.save"));
        btnSave.addActionListener(event -> save());
        buttons.add(btnCancel);
        buttons.add(btnSave);
        content.add(buttons, BorderLayout.PAGE_END);

        setContentPane(content);
        getRootPane().setDefaultButton(btnSave);
    }

    private void save() {
        SessionPrivacy privacy = campaign.getSessionPrivacy();
        boolean changed = privacy.isHideEnemyForces() != chkHideEnemy.isSelected();
        privacy.setHideEnemyForces(chkHideEnemy.isSelected());
        for (Map.Entry<MHQTabType, JCheckBox> entry : tabBoxes.entrySet()) {
            boolean hidden = entry.getValue().isSelected();
            if (privacy.isTabHidden(entry.getKey()) != hidden) {
                changed = true;
                privacy.setTabHidden(entry.getKey(), hidden);
            }
        }
        LOGGER.info("[CampaignSession] Player privacy saved: enemy forces {}, changed {}",
              privacy.isHideEnemyForces() ? "hidden" : "shown", changed);
        if (changed) {
            sessionManager.privacyChanged();
        }
        dispose();
    }
}
