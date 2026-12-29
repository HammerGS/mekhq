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
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.List;
import javax.swing.Icon;

import megamek.client.ui.util.UIUtil;

/**
 * The colour each player has on the GM's screen, and the small coloured dots that show where players are.
 *
 * <p>The colours are the Okabe-Ito set, chosen so that people with the common kinds of colour blindness can still
 * tell them apart, and bright enough to read on both light and dark themes.</p>
 */
public final class PlayerColors {
    private static final List<Color> PALETTE = List.of(
          new Color(0xE69F00),  // orange
          new Color(0x56B4E9),  // sky blue
          new Color(0x009E73),  // bluish green
          new Color(0xF0E442),  // yellow
          new Color(0x0072B2),  // blue
          new Color(0xD55E00),  // vermillion
          new Color(0xCC79A7),  // reddish purple
          new Color(0x999999)); // grey
    /**
     * The GM's colour, shown on players' screens. Players only ever see the GM, never each other, so it cannot be
     * mistaken for a player's colour.
     */
    public static final Color GM_COLOR = new Color(0xE8000B);
    private static final int DOT_SIZE = 8;
    private static final int DOT_GAP = 2;
    /** More dots than this on one tab are drawn as this many, so the tab does not grow without limit. */
    private static final int MAX_DOTS = 6;

    private PlayerColors() {}

    /**
     * @param colorSlot the player's colour slot, from the host; the colours repeat after eight players
     *
     * @return the player's colour
     */
    public static Color colorFor(int colorSlot) {
        return PALETTE.get(Math.floorMod(colorSlot, PALETTE.size()));
    }

    /**
     * @param color the colour
     *
     * @return the colour as an HTML hex code such as {@code #E69F00}
     */
    public static String toHex(Color color) {
        return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }

    /**
     * @param colors one colour per player to show
     *
     * @return an icon with one dot per colour, side by side
     */
    public static Icon dots(List<Color> colors) {
        return new DotsIcon(List.copyOf(colors.subList(0, Math.min(colors.size(), MAX_DOTS))));
    }

    /** A row of filled circles, scaled with the GUI. */
    private record DotsIcon(List<Color> colors) implements Icon {
        @Override
        public void paintIcon(Component component, Graphics graphics, int x, int y) {
            int size = UIUtil.scaleForGUI(DOT_SIZE);
            int step = size + UIUtil.scaleForGUI(DOT_GAP);
            Graphics2D graphics2D = (Graphics2D) graphics.create();
            try {
                graphics2D.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                for (int i = 0; i < colors.size(); i++) {
                    graphics2D.setColor(colors.get(i));
                    graphics2D.fillOval(x + (i * step), y, size, size);
                    graphics2D.setColor(colors.get(i).darker());
                    graphics2D.drawOval(x + (i * step), y, size - 1, size - 1);
                }
            } finally {
                graphics2D.dispose();
            }
        }

        @Override
        public int getIconWidth() {
            int size = UIUtil.scaleForGUI(DOT_SIZE);
            return (colors.size() * size) + (Math.max(0, colors.size() - 1) * UIUtil.scaleForGUI(DOT_GAP));
        }

        @Override
        public int getIconHeight() {
            return UIUtil.scaleForGUI(DOT_SIZE);
        }
    }
}
