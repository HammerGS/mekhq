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

import static mekhq.utilities.MHQInternationalization.getTextAt;

import java.awt.AlphaComposite;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.KeyEventDispatcher;
import java.awt.KeyboardFocusManager;
import java.awt.Point;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.Point2D;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import jakarta.annotation.Nullable;
import megamek.client.ui.util.UIUtil;
import megamek.logging.MMLogger;
import mekhq.gui.CampaignGUI;
import mekhq.gui.enums.MHQTabType;
import mekhq.session.CampaignSessionManager;

/**
 * "Look here" by pointing: after the button is pressed the cursor becomes a crosshair, and the next left click picks
 * what to show everyone. A click on a row of the Hangar, Personnel, Warehouse or TO&amp;E lists selects that row and
 * points at it, as before. A click anywhere else on the tab points at that spot, shown to the others as a ring.
 * Escape or a right click cancels. Only the main campaign window can be pointed at, not a torn-off tab.
 */
public final class LookHerePicker {
    private static final MMLogger LOGGER = MMLogger.create(LookHerePicker.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final int HINT_PADDING = 8;
    private static final float TINT_ALPHA = 0.08f;

    private final CampaignGUI gui;
    private final CampaignSessionManager sessionManager;
    private final JFrame frame;
    private final Component previousGlassPane;
    private final boolean previousGlassVisible;
    private final JComponent glass = new PickingGlass();
    private final KeyEventDispatcher escapeKey = this::onKey;
    private boolean isFinished;

    private LookHerePicker(CampaignGUI gui, CampaignSessionManager sessionManager) {
        this.gui = gui;
        this.sessionManager = sessionManager;
        this.frame = gui.getFrame();
        this.previousGlassPane = frame.getGlassPane();
        this.previousGlassVisible = previousGlassPane.isVisible();
    }

    /**
     * Starts picking in a campaign window. The next left click sends "Look here"; Escape or a right click cancels.
     *
     * @param gui            the campaign window
     * @param sessionManager sends the "Look here"
     */
    public static void start(CampaignGUI gui, CampaignSessionManager sessionManager) {
        new LookHerePicker(gui, sessionManager).begin();
    }

    private void begin() {
        LOGGER.debug("[CampaignSession] Look here pressed: picking a spot in this window (on {})",
              gui.getSelectedTabType());
        glass.setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));
        glass.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent event) {
                event.consume();
                boolean isLeftClick = SwingUtilities.isLeftMouseButton(event);
                // Taken on screen before the cover comes off: once removed it is no longer in the window, and
                // a point measured from it lands in the wrong place
                Point onScreen = event.getLocationOnScreen();
                finish();
                if (isLeftClick) {
                    pick(onScreen);
                } else {
                    LOGGER.debug("[CampaignSession] Look here: cancelled with a right click");
                }
            }
        });
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addKeyEventDispatcher(escapeKey);
        frame.setGlassPane(glass);
        glass.setVisible(true);
    }

    private boolean onKey(KeyEvent event) {
        if ((event.getID() == KeyEvent.KEY_PRESSED) && (event.getKeyCode() == KeyEvent.VK_ESCAPE)) {
            LOGGER.debug("[CampaignSession] Look here: cancelled with Escape");
            finish();
            return true;
        }
        return false;
    }

    private void finish() {
        if (isFinished) {
            return;
        }
        isFinished = true;
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removeKeyEventDispatcher(escapeKey);
        glass.setVisible(false);
        frame.setGlassPane(previousGlassPane);
        previousGlassPane.setVisible(previousGlassVisible);
    }

    private void pick(Point onScreen) {
        Point inLayers = fromScreen(onScreen, frame.getLayeredPane());
        Component clicked = SwingUtilities.getDeepestComponentAt(frame.getLayeredPane(), inLayers.x, inLayers.y);
        LOGGER.debug("[CampaignSession] Look here: click at {},{} on screen, on {}", onScreen.x, onScreen.y,
              (clicked == null) ? "nothing" : clicked.getClass().getName());
        if (pickTableRow(gui.getHangarTab().getUnitTable(), clicked, onScreen)
              || pickTableRow(gui.getPersonnelTab().getPersonnelTable(), clicked, onScreen)
              || pickTableRow(gui.getWarehouseTab().getPartsTable(), clicked, onScreen)
              || pickTreeRow(gui.getTOETab().getOrgTree(), clicked, onScreen)) {
            sessionManager.sendLookHereAfterReport();
            return;
        }
        pickSpot(onScreen);
    }

    private static Point fromScreen(Point onScreen, Component component) {
        Point point = new Point(onScreen);
        SwingUtilities.convertPointFromScreen(point, component);
        return point;
    }

    private boolean pickTableRow(@Nullable JTable table, @Nullable Component clicked, Point onScreen) {
        if ((table == null) || (clicked == null) || !SwingUtilities.isDescendingFrom(clicked, table)) {
            return false;
        }
        int row = table.rowAtPoint(fromScreen(onScreen, table));
        if (row < 0) {
            return false;
        }
        LOGGER.debug("[CampaignSession] Look here: picked row {} of {}", row, table.getName());
        table.setRowSelectionInterval(row, row);
        return true;
    }

    private boolean pickTreeRow(@Nullable JTree tree, @Nullable Component clicked, Point onScreen) {
        if ((tree == null) || (clicked == null) || !SwingUtilities.isDescendingFrom(clicked, tree)) {
            return false;
        }
        Point inTree = fromScreen(onScreen, tree);
        int row = tree.getRowForLocation(inTree.x, inTree.y);
        if (row < 0) {
            return false;
        }
        LOGGER.debug("[CampaignSession] Look here: picked TO&E row {}", row);
        tree.setSelectionRow(row);
        return true;
    }

    private void pickSpot(Point onScreen) {
        MHQTabType tabType = gui.getSelectedTabType();
        Component tab = gui.getTabMain().getSelectedComponent();
        if ((tabType == null) || (tab == null) || !tab.isShowing()) {
            LOGGER.debug("[CampaignSession] Look here: no tab showing in this window; nothing sent");
            return;
        }
        Point inTab = fromScreen(onScreen, tab);
        boolean isOnTab = (inTab.x >= 0) && (inTab.y >= 0) && (inTab.x < tab.getWidth()) && (inTab.y < tab.getHeight());
        if (!isOnTab || (tab.getWidth() <= 0) || (tab.getHeight() <= 0)) {
            LOGGER.debug("[CampaignSession] Look here: click at {},{} was outside the {} tab ({}x{}); nothing sent",
                  inTab.x, inTab.y, tabType, tab.getWidth(), tab.getHeight());
            return;
        }
        Point2D.Double spot = new Point2D.Double(inTab.x / (double) tab.getWidth(), inTab.y / (double) tab.getHeight());
        LOGGER.debug("[CampaignSession] Look here: picked a spot on {} at {}", tabType, spot);
        sessionManager.sendLookHereSpot(tabType.name(), spot);
        // Show the sender the same ring the others will see
        SpotRing.show(gui, spot, UIManager.getColor("Component.focusColor"));
    }

    /** Covers the window while picking: a faint tint, a hint at the top, and a crosshair cursor. */
    private static final class PickingGlass extends JComponent {
        @Override
        protected void paintComponent(Graphics graphics) {
            Graphics2D g2 = (Graphics2D) graphics.create();
            try {
                g2.setComposite(AlphaComposite.getInstance(AlphaComposite.SRC_OVER, TINT_ALPHA));
                g2.setColor(Color.BLACK);
                g2.fillRect(0, 0, getWidth(), getHeight());
                g2.setComposite(AlphaComposite.SrcOver);
                String hint = getTextAt(RESOURCE_BUNDLE, "banner.lookHere.picking");
                g2.setFont(UIManager.getFont("Label.font"));
                FontMetrics metrics = g2.getFontMetrics();
                int padding = UIUtil.scaleForGUI(HINT_PADDING);
                int width = metrics.stringWidth(hint) + (padding * 2);
                int height = metrics.getHeight() + padding;
                int left = (getWidth() - width) / 2;
                g2.setColor(UIManager.getColor("ToolTip.background"));
                g2.fillRoundRect(left, padding, width, height, padding, padding);
                g2.setColor(UIManager.getColor("ToolTip.foreground"));
                g2.drawString(hint, left + padding, padding + (padding / 2) + metrics.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }
}
