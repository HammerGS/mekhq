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

import java.awt.Component;
import java.awt.Window;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.Timer;

import megamek.common.ui.DetachedTabInfo;
import megamek.common.ui.EnhancedTabbedPane;
import megamek.logging.MMLogger;
import mekhq.campaign.force.Formation;
import mekhq.campaign.personnel.Person;
import mekhq.campaign.unit.Unit;
import mekhq.gui.CampaignGUI;
import mekhq.gui.enums.MHQTabType;
import mekhq.gui.model.PartsTableModel;
import mekhq.gui.model.UnitTableModel;
import mekhq.session.CampaignSessionManager;
import mekhq.session.PresenceTracker;

/**
 * Tells the GM where a player is looking: which tab, and what is selected on the Hangar, Personnel, Warehouse and
 * TO&amp;E tabs.
 *
 * <p>It watches one campaign window and sends a short report a moment after the player stops clicking around, so
 * fast clicking sends one report rather than many. Only display text is sent; the GM's MekHQ shows it and does nothing
 * else with it.</p>
 */
public final class PresenceReporter {
    private static final MMLogger LOGGER = MMLogger.create(PresenceReporter.class);
    private static final int REPORT_DELAY_MILLIS = 500;

    private final CampaignGUI gui;
    private final CampaignSessionManager sessionManager;
    private final Timer reportTimer;

    private PresenceReporter(CampaignGUI gui, CampaignSessionManager sessionManager) {
        this.gui = gui;
        this.sessionManager = sessionManager;
        reportTimer = new Timer(REPORT_DELAY_MILLIS, event -> report());
        reportTimer.setRepeats(false);
    }

    /**
     * Starts reporting for a window showing a view-only copy. The first report goes out shortly after the window
     * opens.
     *
     * @param gui            the player's campaign window
     * @param sessionManager sends the reports
     */
    public static void attach(CampaignGUI gui, CampaignSessionManager sessionManager) {
        PresenceReporter reporter = new PresenceReporter(gui, sessionManager);
        reporter.listen();
        reporter.reportTimer.restart();
    }

    private void listen() {
        EnhancedTabbedPane tabMain = gui.getTabMain();
        tabMain.addChangeListener(event -> reportTimer.restart());
        tabMain.addTabStateListener(new EnhancedTabbedPane.TabStateListener() {
            @Override
            public void onTabDetached(Window window, DetachedTabInfo tabInfo) {
                reportTimer.restart();
            }

            @Override
            public void onTabReattached(int tabIndex, Component component) {
                reportTimer.restart();
            }
        });

        watch(gui.getHangarTab().getUnitTable());
        watch(gui.getPersonnelTab().getPersonnelTable());
        watch(gui.getWarehouseTab().getPartsTable());
        JTree orgTree = gui.getTOETab().getOrgTree();
        if (orgTree != null) {
            orgTree.addTreeSelectionListener(event -> reportTimer.restart());
        }
    }

    private void watch(JTable table) {
        if (table != null) {
            table.getSelectionModel().addListSelectionListener(event -> reportTimer.restart());
        }
    }

    private void report() {
        MHQTabType tabType = gui.getSelectedTabType();
        String tab = (tabType == null) ? "" : tabType.name();
        String selection = PresenceTracker.cleanLabel(selectionOn(tabType));
        List<String> detachedTabs = new ArrayList<>();
        for (MHQTabType detached : gui.getDetachedTabTypes()) {
            detachedTabs.add(detached.name());
        }
        LOGGER.debug("[CampaignSession] Reporting tab '{}' selection '{}' detached {}", tab, selection,
              detachedTabs);
        sessionManager.sendPresence(tab, selection, detachedTabs);
    }

    /**
     * @param tabType the selected tab, or {@code null}
     *
     * @return a label for what is selected on that tab, or empty for a tab that does not report its selection
     */
    private String selectionOn(MHQTabType tabType) {
        if (tabType == null) {
            return "";
        }
        return switch (tabType) {
            case HANGAR -> selectedUnitName();
            case PERSONNEL -> selectedPersonName();
            case WAREHOUSE -> selectedPartName();
            case TOE -> selectedOrganizationName();
            default -> "";
        };
    }

    private String selectedUnitName() {
        JTable table = gui.getHangarTab().getUnitTable();
        int row = (table == null) ? -1 : table.getSelectedRow();
        if ((row < 0) || !(table.getModel() instanceof UnitTableModel model)) {
            return "";
        }
        Unit unit = model.getUnit(table.convertRowIndexToModel(row));
        return (unit == null) ? "" : withCount(unit.getName(), table.getSelectedRowCount());
    }

    private String selectedPersonName() {
        List<Person> selected = gui.getPersonnelTab().getSelectedPersons();
        if (selected.isEmpty() || (selected.getFirst() == null)) {
            return "";
        }
        return withCount(selected.getFirst().getFullTitle(), selected.size());
    }

    private String selectedPartName() {
        JTable table = gui.getWarehouseTab().getPartsTable();
        int row = (table == null) ? -1 : table.getSelectedRow();
        if ((row < 0) || !(table.getModel() instanceof PartsTableModel model)) {
            return "";
        }
        return withCount(model.getPartAt(table.convertRowIndexToModel(row)).getName(), table.getSelectedRowCount());
    }

    private String selectedOrganizationName() {
        JTree orgTree = gui.getTOETab().getOrgTree();
        Object node = (orgTree == null) ? null : orgTree.getLastSelectedPathComponent();
        if (node instanceof Unit unit) {
            return unit.getName();
        }
        if (node instanceof Formation formation) {
            return formation.getName();
        }
        return "";
    }

    /**
     * @param firstName     the name of the first selected item
     * @param selectedCount how many items are selected
     *
     * @return the name alone, or the name and how many more are selected with it
     */
    private static String withCount(String firstName, int selectedCount) {
        return (selectedCount > 1) ? (firstName + " +" + (selectedCount - 1)) : firstName;
    }
}
