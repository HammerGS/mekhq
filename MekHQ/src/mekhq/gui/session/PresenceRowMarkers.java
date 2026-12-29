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

import java.awt.Color;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.IntFunction;
import javax.swing.JComponent;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.Timer;
import javax.swing.tree.TreePath;

import jakarta.annotation.Nullable;
import megamek.logging.MMLogger;
import mekhq.campaign.force.Formation;
import mekhq.campaign.parts.Part;
import mekhq.campaign.personnel.Person;
import mekhq.campaign.unit.Unit;
import mekhq.gui.CampaignGUI;
import mekhq.gui.enums.MHQTabType;
import mekhq.gui.model.PartsTableModel;
import mekhq.gui.model.PersonnelTableModel;
import mekhq.gui.model.UnitTableModel;
import mekhq.session.PresenceKeys;

/**
 * Shows, in one campaign window, which rows other people in the session have selected: on the GM's screen, each
 * player's selection; on a player's screen, the GM's. Each gets a stripe and outline in that person's colour, or a
 * chip at the list's edge when the row is out of sight. Also takes this window to a "Look here" and flashes the row.
 *
 * <p>The marks are added the first time there is something to show and stay in place after, drawing nothing while
 * nobody has anything selected.</p>
 */
public final class PresenceRowMarkers {
    private static final MMLogger LOGGER = MMLogger.create(PresenceRowMarkers.class);
    private static final int FLASH_STEP_MILLIS = 300;
    private static final int FLASH_STEPS = 10;

    /**
     * One person's mark on a row.
     *
     * @param name  who has it selected
     * @param label what they have selected, as text, or empty
     * @param color their colour
     */
    public record RowMark(String name, String label, Color color) {}

    private final CampaignGUI gui;
    private final Map<MHQTabType, PresenceMarkViewport> viewports = new EnumMap<>(MHQTabType.class);
    private Map<String, List<RowMark>> marks = Map.of();
    private boolean isInstalled;
    private final Timer flashTimer = new Timer(FLASH_STEP_MILLIS, event -> stepFlash());
    private @Nullable String flashKey;
    private Color flashColor = Color.WHITE;
    private int flashStepsLeft;

    /**
     * @param gui the campaign window
     */
    public PresenceRowMarkers(CampaignGUI gui) {
        this.gui = gui;
    }

    /**
     * Shows which rows are selected, and by whom. Installs the marks the first time there is something to show.
     *
     * @param newMarks for each selected item's key, everyone who has it selected; empty to clear
     */
    public void update(Map<String, List<RowMark>> newMarks) {
        if (newMarks.equals(marks)) {
            return;
        }
        marks = Map.copyOf(newMarks);
        if (!marks.isEmpty()) {
            install();
        }
        repaintAll();
    }

    /**
     * Flashes a row for a few seconds, wherever it shows in this window.
     *
     * @param key   the item's key, as made by {@link PresenceKeys}
     * @param color the colour to flash it in
     */
    public void flash(String key, Color color) {
        if (key.isEmpty()) {
            return;
        }
        install();
        List<String> listsWithRow = new ArrayList<>();
        for (Map.Entry<MHQTabType, PresenceMarkViewport> entry : viewports.entrySet()) {
            if (entry.getValue().findRow(key) >= 0) {
                listsWithRow.add(entry.getKey().name());
            }
        }
        LOGGER.debug("[CampaignSession] Flash {}: row found in {} (of {} lists watched); this window is on {}", key,
              listsWithRow.isEmpty() ? "no list" : listsWithRow, viewports.size(), gui.getSelectedTabType());
        flashKey = key;
        flashColor = color;
        flashStepsLeft = FLASH_STEPS;
        flashTimer.restart();
        repaintAll();
    }

    /**
     * Takes this window to a tab and selects an item there, for "Go there". Selecting it here also tells the others
     * this window is now looking at it.
     *
     * @param tabName the name of the main tab, as {@link MHQTabType#name()} gives it
     * @param key     the item's key, as made by {@link PresenceKeys}, or empty to only switch tabs
     * @param color   the colour to flash the item in
     *
     * @return {@code true} if the tab was found, and the item too when there was one
     */
    public boolean goTo(String tabName, String key, Color color) {
        MHQTabType tabType = tabType(tabName);
        if (tabType == null) {
            LOGGER.debug("[CampaignSession] Go there: no tab called '{}'", tabName);
            return false;
        }
        gui.setSelectedTab(tabType);
        if (key.isEmpty()) {
            LOGGER.debug("[CampaignSession] Go there: switched to {}; no row to select", tabType);
            return true;
        }
        boolean isFound = selectItem(tabType, key);
        LOGGER.debug("[CampaignSession] Go there: {} on {} {}", key, tabType, isFound ? "selected" : "not found");
        flash(key, color);
        return isFound;
    }

    private boolean selectItem(MHQTabType tabType, String key) {
        install();
        // The Hangar and Personnel tabs know how to find an item their filter hides, so let them do it
        UUID unitId = PresenceKeys.unitId(key);
        if ((tabType == MHQTabType.HANGAR) && (unitId != null)) {
            gui.getHangarTab().focusOnUnit(unitId);
            return true;
        }
        UUID personId = PresenceKeys.personId(key);
        if ((tabType == MHQTabType.PERSONNEL) && (personId != null)) {
            gui.getPersonnelTab().focusOnPerson(personId);
            return true;
        }
        PresenceMarkViewport viewport = viewports.get(tabType);
        int row = (viewport == null) ? -1 : viewport.findRow(key);
        if (row < 0) {
            return false;
        }
        viewport.selectRow(row);
        return true;
    }

    private static @Nullable MHQTabType tabType(String tabName) {
        for (MHQTabType tabType : MHQTabType.values()) {
            if (tabType.name().equals(tabName)) {
                return tabType;
            }
        }
        return null;
    }

    /**
     * @return everyone's marks, by item key
     */
    Map<String, List<RowMark>> marks() {
        return marks;
    }

    /**
     * @return the key of the row to draw flashed right now, or {@code null} if none
     */
    @Nullable
    String flashKey() {
        return ((flashKey != null) && ((flashStepsLeft % 2) == 0)) ? flashKey : null;
    }

    /**
     * @return the colour of the flashing row
     */
    Color flashColor() {
        return flashColor;
    }

    private void stepFlash() {
        flashStepsLeft--;
        if (flashStepsLeft <= 0) {
            flashTimer.stop();
            flashKey = null;
        }
        repaintAll();
    }

    private void repaintAll() {
        for (PresenceMarkViewport viewport : viewports.values()) {
            viewport.repaint();
        }
    }

    private void install() {
        if (isInstalled) {
            return;
        }
        isInstalled = true;
        add(MHQTabType.HANGAR, gui.getHangarTab().getUnitTable(), this::unitKeyAt);
        add(MHQTabType.PERSONNEL, gui.getPersonnelTab().getPersonnelTable(), this::personKeyAt);
        add(MHQTabType.WAREHOUSE, gui.getWarehouseTab().getPartsTable(), this::partKeyAt);
        add(MHQTabType.TOE, gui.getTOETab().getOrgTree(), this::organizationKeyAt);
        LOGGER.info("[CampaignSession] Selection marks added to {} lists in this window", viewports.size());
    }

    private void add(MHQTabType tabType, @Nullable JComponent view, IntFunction<String> keyAtRow) {
        PresenceMarkViewport viewport = PresenceMarkViewport.install(view, this, keyAtRow);
        if (viewport != null) {
            viewports.put(tabType, viewport);
        }
    }

    private @Nullable String unitKeyAt(int viewRow) {
        JTable table = gui.getHangarTab().getUnitTable();
        if (!(table.getModel() instanceof UnitTableModel model)) {
            return null;
        }
        Unit unit = model.getUnit(table.convertRowIndexToModel(viewRow));
        return (unit == null) ? null : PresenceKeys.unit(unit.getId());
    }

    private @Nullable String personKeyAt(int viewRow) {
        JTable table = gui.getPersonnelTab().getPersonnelTable();
        if (!(table.getModel() instanceof PersonnelTableModel model)) {
            return null;
        }
        Person person = model.getRow(table.convertRowIndexToModel(viewRow));
        return (person == null) ? null : PresenceKeys.person(person.getId());
    }

    private @Nullable String partKeyAt(int viewRow) {
        JTable table = gui.getWarehouseTab().getPartsTable();
        if (!(table.getModel() instanceof PartsTableModel model)) {
            return null;
        }
        Part part = model.getPartAt(table.convertRowIndexToModel(viewRow));
        return (part == null) ? null : PresenceKeys.part(part.getId());
    }

    private @Nullable String organizationKeyAt(int viewRow) {
        JTree tree = gui.getTOETab().getOrgTree();
        TreePath path = tree.getPathForRow(viewRow);
        Object node = (path == null) ? null : path.getLastPathComponent();
        if (node instanceof Unit unit) {
            return PresenceKeys.unit(unit.getId());
        }
        return (node instanceof Formation formation) ? PresenceKeys.formation(formation.getId()) : null;
    }
}
