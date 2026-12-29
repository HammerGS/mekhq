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

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Point;
import java.awt.Polygon;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.event.MouseListener;
import java.awt.event.MouseMotionListener;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import javax.swing.JComponent;
import javax.swing.JList;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.JTree;
import javax.swing.JViewport;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;

import jakarta.annotation.Nullable;
import megamek.client.ui.util.UIUtil;
import megamek.logging.MMLogger;
import mekhq.gui.session.PresenceRowMarkers.RowMark;

/**
 * A scroll pane viewport that shows where other people in the session are in one table, tree or list.
 *
 * <ul>
 *   <li>A row someone has selected gets a stripe and outline in their colour.</li>
 *   <li>If that row is scrolled out of sight, a chip at the top or bottom edge names them and what they have
 *   selected. Clicking the chip scrolls to the row.</li>
 *   <li>If the row is not in the list at all (a filter hides it, or its tree branch is closed), the chip says so.</li>
 *   <li>After a "Look here", the row flashes for a few seconds.</li>
 * </ul>
 *
 * <p>It sits in place of the normal viewport and paints after the rows, so it works whatever renderers the list
 * uses. Rows on screen are checked on every paint; the whole list is only searched for marks that are not on
 * screen.</p>
 */
final class PresenceMarkViewport extends JViewport {
    private static final MMLogger LOGGER = MMLogger.create(PresenceMarkViewport.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final int STRIPE_WIDTH = 5;
    private static final float OUTLINE_WIDTH = 2.0f;
    private static final int FLASH_ALPHA = 110;
    private static final int CHIP_PADDING = 4;
    private static final int CHIP_INSET = 4;
    private static final int CHIP_GAP = 2;
    private static final int CHIP_ARC = 8;
    private static final int ARROW_SIZE = 7;
    private static final int LIGHT_COLOR_BRIGHTNESS = 150;

    /** Where a chip's row is, seen from the visible part of the list. */
    private enum ChipPlace {
        ABOVE,
        BELOW,
        NOT_IN_LIST
    }

    /**
     * A chip drawn at the edge, and where it was drawn, so a click can find it.
     *
     * @param bounds where the chip is, in this viewport's coordinates
     * @param row    the view row it points to, or -1 if the row is not in the list
     */
    private record Chip(Rectangle bounds, int row) {}

    private final PresenceRowMarkers source;
    private final IntFunction<String> keyAtRow;
    private final List<Chip> chips = new ArrayList<>();
    private boolean isPressOnChip;
    private boolean isHandCursorSet;

    /**
     * @param source   gives the marks and the row that is flashing
     * @param keyAtRow gives the key of the item on a view row, as made by {@code PresenceKeys}, or {@code null}
     */
    private PresenceMarkViewport(PresenceRowMarkers source, IntFunction<String> keyAtRow) {
        this.source = source;
        this.keyAtRow = keyAtRow;
        // Blitting would copy the marks along with the rows when the list scrolls
        setScrollMode(SIMPLE_SCROLL_MODE);
    }

    /**
     * Puts a marking viewport around a table, tree or list that sits in a scroll pane.
     *
     * @param view     the table, tree or list
     * @param source   gives the marks and the row that is flashing
     * @param keyAtRow gives the key of the item on a view row, or {@code null} if that row has none
     *
     * @return the new viewport; {@code null} if the view is not directly in a scroll pane
     */
    static @Nullable PresenceMarkViewport install(@Nullable JComponent view, PresenceRowMarkers source,
          IntFunction<String> keyAtRow) {
        if (view == null) {
            return null;
        }
        if (!(SwingUtilities.getAncestorOfClass(JScrollPane.class, view) instanceof JScrollPane scrollPane)
              || (scrollPane.getViewport().getView() != view)) {
            LOGGER.debug("[CampaignSession] {} is not directly in a scroll pane, so it gets no selection marks",
                  view.getClass().getSimpleName());
            return null;
        }
        if (scrollPane.getViewport() instanceof PresenceMarkViewport existing) {
            return existing;
        }
        PresenceMarkViewport viewport = new PresenceMarkViewport(source, keyAtRow);
        scrollPane.setViewport(viewport);
        viewport.setView(view);
        viewport.listenForChipClicks(view);
        return viewport;
    }

    /**
     * Puts a listener in front of the list's own, so a click on a chip scrolls to the row instead of selecting the
     * row under the chip. The list's own mouse handling skips an event that is already consumed.
     */
    private void listenForChipClicks(JComponent view) {
        ChipClicks clicks = new ChipClicks(view);
        MouseListener[] mouseListeners = view.getMouseListeners();
        MouseMotionListener[] motionListeners = view.getMouseMotionListeners();
        for (MouseListener listener : mouseListeners) {
            view.removeMouseListener(listener);
        }
        for (MouseMotionListener listener : motionListeners) {
            view.removeMouseMotionListener(listener);
        }
        view.addMouseListener(clicks);
        view.addMouseMotionListener(clicks);
        for (MouseListener listener : mouseListeners) {
            view.addMouseListener(listener);
        }
        for (MouseMotionListener listener : motionListeners) {
            view.addMouseMotionListener(listener);
        }
    }

    private final class ChipClicks extends MouseAdapter {
        private final JComponent view;

        private ChipClicks(JComponent view) {
            this.view = view;
        }

        @Override
        public void mousePressed(MouseEvent event) {
            Chip chip = chipAt(event);
            isPressOnChip = (chip != null);
            if (chip != null) {
                event.consume();
                if (chip.row() >= 0) {
                    scrollToRow(chip.row());
                }
            }
        }

        @Override
        public void mouseReleased(MouseEvent event) {
            if (isPressOnChip) {
                event.consume();
            }
        }

        @Override
        public void mouseClicked(MouseEvent event) {
            if (isPressOnChip) {
                event.consume();
                isPressOnChip = false;
            }
        }

        @Override
        public void mouseDragged(MouseEvent event) {
            if (isPressOnChip) {
                event.consume();
            }
        }

        @Override
        public void mouseMoved(MouseEvent event) {
            boolean isOverChip = chipAt(event) != null;
            if (isOverChip != isHandCursorSet) {
                view.setCursor(isOverChip ? Cursor.getPredefinedCursor(Cursor.HAND_CURSOR) : null);
                isHandCursorSet = isOverChip;
            }
        }

        private @Nullable Chip chipAt(MouseEvent event) {
            Point point = SwingUtilities.convertPoint(view, event.getPoint(), PresenceMarkViewport.this);
            for (Chip chip : chips) {
                if (chip.bounds().contains(point)) {
                    return chip;
                }
            }
            return null;
        }
    }

    /**
     * @param key a key, as made by {@code PresenceKeys}
     *
     * @return the view row holding that item, or -1 if it is not in the list
     */
    int findRow(String key) {
        int rowCount = rowCount();
        for (int row = 0; row < rowCount; row++) {
            if (key.equals(keyAtRow.apply(row))) {
                return row;
            }
        }
        return -1;
    }

    /**
     * Selects a row and scrolls to it.
     *
     * @param row a view row
     */
    void selectRow(int row) {
        Component view = getView();
        if (view instanceof JTable table) {
            table.setRowSelectionInterval(row, row);
        } else if (view instanceof JTree tree) {
            tree.setSelectionRow(row);
        } else if (view instanceof JList<?> list) {
            list.setSelectedIndex(row);
        }
        scrollToRow(row);
    }

    private void scrollToRow(int row) {
        Rectangle bounds = rowBounds(row);
        if ((bounds != null) && (getView() instanceof JComponent view)) {
            view.scrollRectToVisible(bounds);
        }
    }

    @Override
    protected void paintChildren(Graphics graphics) {
        super.paintChildren(graphics);
        chips.clear();
        Map<String, List<RowMark>> marks = source.marks();
        String flashKey = source.flashKey();
        if ((marks.isEmpty() && (flashKey == null)) || (getView() == null)) {
            return;
        }
        Graphics2D graphics2D = (Graphics2D) graphics.create();
        try {
            graphics2D.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            graphics2D.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,
                  RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            Set<String> onScreen = paintRowsOnScreen(graphics2D, marks, flashKey);
            paintChips(graphics2D, marks, onScreen);
        } finally {
            graphics2D.dispose();
        }
    }

    /**
     * @return the keys of the marked rows that are on screen
     */
    private Set<String> paintRowsOnScreen(Graphics2D graphics2D, Map<String, List<RowMark>> marks,
          @Nullable String flashKey) {
        Set<String> onScreen = new HashSet<>();
        Rectangle visible = getViewRect();
        int firstRow = rowAt(visible.y);
        int lastRow = rowAt(visible.y + visible.height - 1);
        if ((firstRow < 0) || (lastRow < firstRow)) {
            return onScreen;
        }
        for (int row = firstRow; row <= lastRow; row++) {
            String key = keyAtRow.apply(row);
            Rectangle bounds = (key == null) ? null : rowBounds(row);
            if (bounds == null) {
                continue;
            }
            int top = bounds.y - visible.y;
            if (key.equals(flashKey)) {
                Color flashColor = source.flashColor();
                graphics2D.setColor(new Color(flashColor.getRed(), flashColor.getGreen(), flashColor.getBlue(),
                      FLASH_ALPHA));
                graphics2D.fillRect(0, top, visible.width, bounds.height);
            }
            List<RowMark> rowMarks = marks.get(key);
            if (rowMarks != null) {
                onScreen.add(key);
                paintMark(graphics2D, rowMarks, top, bounds.height, visible.width);
            }
        }
        return onScreen;
    }

    private static void paintMark(Graphics2D graphics2D, List<RowMark> marks, int top, int height, int width) {
        int stripeWidth = UIUtil.scaleForGUI(STRIPE_WIDTH);
        for (int i = 0; i < marks.size(); i++) {
            graphics2D.setColor(marks.get(i).color());
            graphics2D.fillRect(i * stripeWidth, top, stripeWidth, height);
        }
        float outline = OUTLINE_WIDTH * UIUtil.scaleForGUI(1.0f);
        int inset = Math.round(outline / 2);
        graphics2D.setStroke(new BasicStroke(outline));
        graphics2D.setColor(marks.getFirst().color());
        graphics2D.drawRect(inset, top + inset, width - (2 * inset) - 1, height - (2 * inset) - 1);
    }

    /** Draws a chip at the edge for every mark whose row is not on screen. */
    private void paintChips(Graphics2D graphics2D, Map<String, List<RowMark>> marks, Set<String> onScreen) {
        Map<String, Integer> rowsOffScreen = new HashMap<>();
        for (String key : marks.keySet()) {
            if (!onScreen.contains(key)) {
                rowsOffScreen.put(key, -1);
            }
        }
        if (rowsOffScreen.isEmpty()) {
            return;
        }
        findRows(rowsOffScreen);
        Rectangle visible = getViewRect();
        Font font = UIManager.getFont("Label.font");
        graphics2D.setFont(font);
        FontMetrics metrics = graphics2D.getFontMetrics();
        int padding = UIUtil.scaleForGUI(CHIP_PADDING);
        int inset = UIUtil.scaleForGUI(CHIP_INSET);
        int gap = UIUtil.scaleForGUI(CHIP_GAP);
        int chipHeight = metrics.getHeight() + padding;
        int topY = inset;
        int bottomY = visible.height - inset - chipHeight;
        for (Map.Entry<String, Integer> entry : rowsOffScreen.entrySet()) {
            int row = entry.getValue();
            ChipPlace place = chipPlace(row, visible);
            for (RowMark mark : marks.get(entry.getKey())) {
                int chipY = (place == ChipPlace.ABOVE) ? topY : bottomY;
                Rectangle bounds = paintChip(graphics2D, metrics, mark, place, chipY, chipHeight, visible.width);
                chips.add(new Chip(bounds, row));
                if (place == ChipPlace.ABOVE) {
                    topY += chipHeight + gap;
                } else {
                    bottomY -= chipHeight + gap;
                }
            }
        }
    }

    /** Fills in the view row of each key, stopping once all are found. Rows never found stay -1. */
    private void findRows(Map<String, Integer> rowsByKey) {
        int stillMissing = rowsByKey.size();
        int rowCount = rowCount();
        for (int row = 0; (row < rowCount) && (stillMissing > 0); row++) {
            String key = keyAtRow.apply(row);
            if ((key != null) && (rowsByKey.get(key) != null) && (rowsByKey.get(key) < 0)) {
                rowsByKey.put(key, row);
                stillMissing--;
            }
        }
    }

    private ChipPlace chipPlace(int row, Rectangle visible) {
        Rectangle bounds = (row < 0) ? null : rowBounds(row);
        if (bounds == null) {
            return ChipPlace.NOT_IN_LIST;
        }
        return (bounds.y < visible.y) ? ChipPlace.ABOVE : ChipPlace.BELOW;
    }

    /**
     * @return where the chip was drawn
     */
    private Rectangle paintChip(Graphics2D graphics2D, FontMetrics metrics, RowMark mark, ChipPlace place, int chipY,
          int chipHeight, int viewportWidth) {
        String text = mark.label().isEmpty() ? mark.name() : (mark.name() + ": " + mark.label());
        if (place == ChipPlace.NOT_IN_LIST) {
            text = text + " " + getTextAt(RESOURCE_BUNDLE, "chip.notInList");
        }
        int padding = UIUtil.scaleForGUI(CHIP_PADDING);
        int arrowSize = (place == ChipPlace.NOT_IN_LIST) ? 0 : UIUtil.scaleForGUI(ARROW_SIZE);
        int arrowSpace = (arrowSize == 0) ? 0 : (arrowSize + padding);
        int maxWidth = viewportWidth - (2 * UIUtil.scaleForGUI(CHIP_INSET));
        int chipWidth = Math.min(maxWidth, padding * 2 + arrowSpace + metrics.stringWidth(text));
        int chipX = viewportWidth - UIUtil.scaleForGUI(CHIP_INSET) - chipWidth;
        int arc = UIUtil.scaleForGUI(CHIP_ARC);

        graphics2D.setColor(mark.color());
        graphics2D.fillRoundRect(chipX, chipY, chipWidth, chipHeight, arc, arc);
        Color textColor = isLight(mark.color()) ? Color.BLACK : Color.WHITE;
        graphics2D.setColor(textColor);
        if (arrowSize > 0) {
            int arrowX = chipX + padding;
            int arrowTop = chipY + ((chipHeight - arrowSize) / 2);
            Polygon arrow = new Polygon();
            if (place == ChipPlace.ABOVE) {
                arrow.addPoint(arrowX, arrowTop + arrowSize);
                arrow.addPoint(arrowX + arrowSize, arrowTop + arrowSize);
                arrow.addPoint(arrowX + (arrowSize / 2), arrowTop);
            } else {
                arrow.addPoint(arrowX, arrowTop);
                arrow.addPoint(arrowX + arrowSize, arrowTop);
                arrow.addPoint(arrowX + (arrowSize / 2), arrowTop + arrowSize);
            }
            graphics2D.fillPolygon(arrow);
        }
        Graphics2D clipped = (Graphics2D) graphics2D.create(chipX, chipY, chipWidth - padding, chipHeight);
        try {
            clipped.drawString(text, padding + arrowSpace,
                  ((chipHeight - metrics.getHeight()) / 2) + metrics.getAscent());
        } finally {
            clipped.dispose();
        }
        return new Rectangle(chipX, chipY, chipWidth, chipHeight);
    }

    private static boolean isLight(Color color) {
        double brightness = (0.299 * color.getRed()) + (0.587 * color.getGreen()) + (0.114 * color.getBlue());
        return brightness > LIGHT_COLOR_BRIGHTNESS;
    }

    private int rowCount() {
        Component view = getView();
        if (view instanceof JTable table) {
            return table.getRowCount();
        }
        if (view instanceof JTree tree) {
            return tree.getRowCount();
        }
        if (view instanceof JList<?> list) {
            return list.getModel().getSize();
        }
        return 0;
    }

    /**
     * @param viewY a height within the view
     *
     * @return the row at that height, the last row if it is below the last row, or -1 if the view is empty
     */
    private int rowAt(int viewY) {
        Component view = getView();
        if (view instanceof JTable table) {
            int row = table.rowAtPoint(new Point(0, viewY));
            return (row >= 0) ? row : (table.getRowCount() - 1);
        }
        if (view instanceof JTree tree) {
            return tree.getClosestRowForLocation(0, viewY);
        }
        if (view instanceof JList<?> list) {
            return list.locationToIndex(new Point(0, viewY));
        }
        return -1;
    }

    private @Nullable Rectangle rowBounds(int row) {
        Component view = getView();
        if (view instanceof JTable table) {
            return table.getCellRect(row, 0, true).union(table.getCellRect(row, table.getColumnCount() - 1, true));
        }
        if (view instanceof JTree tree) {
            return tree.getRowBounds(row);
        }
        if (view instanceof JList<?> list) {
            return list.getCellBounds(row, row);
        }
        return null;
    }
}
