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

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.RenderingHints;
import java.awt.geom.Point2D;
import javax.swing.JComponent;
import javax.swing.JLayeredPane;
import javax.swing.SwingUtilities;
import javax.swing.Timer;

import jakarta.annotation.Nullable;
import megamek.client.ui.util.UIUtil;
import megamek.logging.MMLogger;
import mekhq.gui.CampaignGUI;

/**
 * A ring that pulses for about ten seconds over a spot on the open tab, for a "Look here" that points at a spot rather
 * than a row. The spot is given as a share of the tab's width and height, so it lands in the same place on screens of
 * different sizes. The ring never takes clicks.
 */
final class SpotRing extends JComponent {
    private static final MMLogger LOGGER = MMLogger.create(SpotRing.class);
    private static final int STEP_MILLIS = 60;
    // About ten seconds, long enough to spot it after switching tabs
    private static final int STEPS = 170;
    private static final int PULSE_STEPS = 12;
    private static final int RADIUS = 22;
    private static final int STROKE = 3;

    private final Component tab;
    private final Point2D.Double spot;
    private final Color color;
    private int stepsLeft = STEPS;

    private SpotRing(Component tab, Point2D.Double spot, Color color) {
        this.tab = tab;
        this.spot = spot;
        this.color = color;
        setOpaque(false);
    }

    /**
     * Shows a ring over a spot on the tab now open in a campaign window. Does nothing if no tab is showing.
     *
     * @param gui   the campaign window
     * @param spot  where on the tab, from 0 to 1 each way
     * @param color the ring's colour, or {@code null} for the theme's highlight
     */
    static void show(CampaignGUI gui, Point2D.Double spot, @Nullable Color color) {
        Component tab = gui.getTabMain().getSelectedComponent();
        if ((tab == null) || !tab.isShowing()) {
            LOGGER.debug("[CampaignSession] Spot ring not shown: no tab is showing in this window");
            return;
        }
        LOGGER.debug("[CampaignSession] Spot ring shown at {},{} px on a {}x{} tab, colour {}",
              (int) (spot.x * tab.getWidth()), (int) (spot.y * tab.getHeight()), tab.getWidth(), tab.getHeight(),
              color);
        JLayeredPane layers = gui.getFrame().getLayeredPane();
        Color ringColor = (color == null) ? Color.ORANGE : color;
        SpotRing ring = new SpotRing(tab, spot, ringColor);
        ring.setBounds(0, 0, layers.getWidth(), layers.getHeight());
        layers.add(ring, JLayeredPane.POPUP_LAYER);
        Timer timer = new Timer(STEP_MILLIS, null);
        timer.addActionListener(event -> {
            ring.stepsLeft--;
            if (ring.stepsLeft <= 0) {
                timer.stop();
                layers.remove(ring);
                layers.repaint();
            } else {
                ring.repaint();
            }
        });
        timer.start();
    }

    @Override
    public boolean contains(int x, int y) {
        // Never in the way of a click
        return false;
    }

    @Override
    protected void paintComponent(Graphics graphics) {
        if (!tab.isShowing()) {
            return;
        }
        Point center = new Point((int) (spot.x * tab.getWidth()), (int) (spot.y * tab.getHeight()));
        center = SwingUtilities.convertPoint(tab, center, this);
        Graphics2D g2 = (Graphics2D) graphics.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setStroke(new BasicStroke(UIUtil.scaleForGUI(STROKE)));
            g2.setColor(color);
            int radius = UIUtil.scaleForGUI(RADIUS);
            g2.drawOval(center.x - radius, center.y - radius, radius * 2, radius * 2);
            // A second ring grows outward and fades, so the spot catches the eye
            double pulse = ((STEPS - stepsLeft) % PULSE_STEPS) / (double) PULSE_STEPS;
            int outer = (int) (radius * (1.0 + pulse));
            int alpha = (int) (255 * (1.0 - pulse));
            g2.setColor(new Color(color.getRed(), color.getGreen(), color.getBlue(), alpha));
            g2.drawOval(center.x - outer, center.y - outer, outer * 2, outer * 2);
        } finally {
            g2.dispose();
        }
    }
}
