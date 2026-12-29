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
import java.awt.Color;
import java.awt.Component;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JDialog;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTable;
import javax.swing.ListSelectionModel;
import javax.swing.table.AbstractTableModel;
import javax.swing.table.DefaultTableCellRenderer;

import megamek.client.ui.util.UIUtil;
import megamek.logging.MMLogger;
import mekhq.gui.CampaignGUI;
import mekhq.gui.enums.MHQTabType;
import mekhq.session.CampaignSessionHost;
import mekhq.session.CampaignSessionManager;
import mekhq.session.ConnectedPlayer;
import mekhq.session.PresenceTracker;

/**
 * The GM's list of connected players: which tab each is on, what they have selected, how old their copy is and how
 * good their connection is. Double-clicking a player takes the GM to that player's tab.
 */
public class SessionPlayersDialog extends JDialog {
    private static final MMLogger LOGGER = MMLogger.create(SessionPlayersDialog.class);
    private static final String RESOURCE_BUNDLE = "mekhq.resources.CampaignSession";
    private static final String[] COLUMN_KEYS = { "players.column.name", "players.column.tab",
                                                  "players.column.selection", "players.column.copy",
                                                  "players.column.ping" };
    private static final int COLUMN_NAME = 0;
    private static final int COLUMN_TAB = 1;
    private static final int COLUMN_SELECTION = 2;
    private static final int COLUMN_COPY = 3;
    private static final int PADDING = 8;

    private final CampaignGUI gui;
    private final CampaignSessionManager sessionManager;
    private final Runnable changeListener = this::refresh;
    private final PlayerTableModel model = new PlayerTableModel();
    private final JTable table = new JTable(model);
    private final JButton btnGoTo = new JButton(getTextAt(RESOURCE_BUNDLE, "players.goTo"));
    private final JButton btnRemove = new JButton(getTextAt(RESOURCE_BUNDLE, "players.remove"));

    /**
     * @param gui            the GM's campaign window
     * @param sessionManager the session being hosted
     */
    public SessionPlayersDialog(CampaignGUI gui, CampaignSessionManager sessionManager) {
        super(gui.getFrame(), getTextAt(RESOURCE_BUNDLE, "players.title"), false);
        this.gui = gui;
        this.sessionManager = sessionManager;
        initialize();
        setSize(UIUtil.scaleForGUI(640, 280));
        setLocationRelativeTo(gui.getFrame());
    }

    private void initialize() {
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setRowHeight(UIUtil.scaleForGUI(22));
        table.getSelectionModel().addListSelectionListener(event -> updateButtons());
        table.getColumnModel().getColumn(COLUMN_NAME).setCellRenderer(new DefaultTableCellRenderer() {
            @Override
            public Component getTableCellRendererComponent(JTable cellTable, Object value, boolean isSelected,
                  boolean hasFocus, int row, int column) {
                super.getTableCellRendererComponent(cellTable, value, isSelected, hasFocus, row, column);
                // Each player's dot matches the dots on the GM's tabs and the stripe on their selected row
                Color color = PlayerColors.colorFor(model.playerAt(cellTable.convertRowIndexToModel(row)).colorSlot());
                setIcon(PlayerColors.dots(List.of(color)));
                return this;
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent event) {
                if (event.getClickCount() == 2) {
                    goToSelectedPlayersTab();
                }
            }
        });

        int padding = UIUtil.scaleForGUI(PADDING);
        JPanel content = new JPanel(new BorderLayout(padding, padding));
        content.setBorder(BorderFactory.createEmptyBorder(padding, padding, padding, padding));
        content.add(new JScrollPane(table), BorderLayout.CENTER);

        btnGoTo.setToolTipText(getTextAt(RESOURCE_BUNDLE, "players.goTo.tooltip"));
        btnGoTo.addActionListener(event -> goToSelectedPlayersTab());
        btnRemove.addActionListener(event -> removeSelectedPlayer());
        JButton btnClose = new JButton(getTextAt(RESOURCE_BUNDLE, "players.close"));
        btnClose.addActionListener(event -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.TRAILING));
        buttons.add(btnGoTo);
        buttons.add(btnRemove);
        buttons.add(btnClose);
        content.add(buttons, BorderLayout.PAGE_END);
        setContentPane(content);
        updateButtons();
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

    private void refresh() {
        CampaignSessionHost host = sessionManager.getHost();
        if (host == null) {
            // The session stopped, so there is nobody left to list
            dispose();
            return;
        }
        String selectedName = selectedPlayerName();
        model.setPlayers(host.getPlayers(), host.getLatestSnapshotSeq());
        for (int row = 0; row < model.getRowCount(); row++) {
            if (model.getValueAt(row, COLUMN_NAME).equals(selectedName)) {
                table.setRowSelectionInterval(row, row);
            }
        }
        updateButtons();
    }

    private String selectedPlayerName() {
        int row = table.getSelectedRow();
        return (row < 0) ? "" : (String) model.getValueAt(row, COLUMN_NAME);
    }

    private void updateButtons() {
        int row = table.getSelectedRow();
        btnRemove.setEnabled(row >= 0);
        btnGoTo.setEnabled((row >= 0) && (PresenceLabels.tabType(model.playerAt(row).tab()) != null));
    }

    private void goToSelectedPlayersTab() {
        int row = table.getSelectedRow();
        if (row < 0) {
            return;
        }
        ConnectedPlayer player = model.playerAt(row);
        MHQTabType tabType = PresenceLabels.tabType(player.tab());
        if (tabType == null) {
            LOGGER.debug("[CampaignSession] {} is on '{}', which is not a tab here", player.name(), player.tab());
            return;
        }
        gui.setSelectedTab(tabType);
        gui.getFrame().toFront();
    }

    private void removeSelectedPlayer() {
        CampaignSessionHost host = sessionManager.getHost();
        String name = selectedPlayerName();
        if ((host != null) && !name.isEmpty()) {
            LOGGER.info("[CampaignSession] The GM removed {}", name);
            host.kick(name);
        }
    }

    /** One row per connected player. */
    private static final class PlayerTableModel extends AbstractTableModel {
        private List<ConnectedPlayer> players = new ArrayList<>();
        private long latestSnapshotSeq;

        void setPlayers(List<ConnectedPlayer> newPlayers, long newLatestSnapshotSeq) {
            players = new ArrayList<>(newPlayers);
            latestSnapshotSeq = newLatestSnapshotSeq;
            fireTableDataChanged();
        }

        ConnectedPlayer playerAt(int row) {
            return players.get(row);
        }

        @Override
        public int getRowCount() {
            return players.size();
        }

        @Override
        public int getColumnCount() {
            return COLUMN_KEYS.length;
        }

        @Override
        public String getColumnName(int column) {
            return getTextAt(RESOURCE_BUNDLE, COLUMN_KEYS[column]);
        }

        @Override
        public Object getValueAt(int row, int column) {
            ConnectedPlayer player = players.get(row);
            return switch (column) {
                case COLUMN_NAME -> player.name();
                case COLUMN_TAB -> tabsOf(player);
                case COLUMN_SELECTION -> PresenceTracker.cleanLabel(player.selection());
                case COLUMN_COPY -> copyAge(player);
                default -> (player.pingMillis() < 0)
                      ? getTextAt(RESOURCE_BUNDLE, "players.ping.unknown")
                      : getFormattedTextAt(RESOURCE_BUNDLE, "players.ping", player.pingMillis());
            };
        }

        private static String tabsOf(ConnectedPlayer player) {
            List<String> names = new ArrayList<>();
            String selectedTab = PresenceLabels.tabName(player.tab());
            if (!selectedTab.isEmpty()) {
                names.add(selectedTab);
            }
            for (String detachedTab : player.detachedTabs()) {
                String name = PresenceLabels.tabName(detachedTab);
                if (!name.isEmpty() && !names.contains(name)) {
                    names.add(name);
                }
            }
            return String.join(", ", names);
        }

        private String copyAge(ConnectedPlayer player) {
            if (player.snapshotSeq() <= 0) {
                return getTextAt(RESOURCE_BUNDLE, "players.copy.loading");
            }
            long behind = PresenceTracker.copiesBehind(player, latestSnapshotSeq);
            return (behind == 0)
                  ? getTextAt(RESOURCE_BUNDLE, "players.copy.current")
                  : getFormattedTextAt(RESOURCE_BUNDLE, "players.copy.behind", behind);
        }
    }
}
