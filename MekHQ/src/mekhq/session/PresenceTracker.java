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
package mekhq.session;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.annotation.Nullable;

/**
 * Works out, from what connected players last reported, who is looking at which tab and how far behind their copy of
 * the campaign is.
 *
 * <p>Everything a player reports is a label to show the GM. None of it is ever looked up in, or applied to, the
 * campaign.</p>
 */
public final class PresenceTracker {
    private PresenceTracker() {}

    /**
     * Groups players by the tabs they have open. A player counts for the tab selected in their main window and for
     * every tab they have torn off into its own window.
     *
     * @param players the connected players
     *
     * @return tab name to the names of the players looking at it, in the order the players were given; players who
     *       have not reported a tab yet are left out
     */
    public static Map<String, List<String>> playersByTab(List<ConnectedPlayer> players) {
        Map<String, List<String>> byTab = new LinkedHashMap<>();
        for (ConnectedPlayer player : players) {
            addPlayer(byTab, player.tab(), player.name());
            for (String detachedTab : player.detachedTabs()) {
                addPlayer(byTab, detachedTab, player.name());
            }
        }
        return byTab;
    }

    private static void addPlayer(Map<String, List<String>> byTab, @Nullable String tab, String playerName) {
        if ((tab == null) || tab.isBlank()) {
            return;
        }
        List<String> names = byTab.computeIfAbsent(tab, key -> new ArrayList<>());
        if (!names.contains(playerName)) {
            names.add(playerName);
        }
    }

    /**
     * @param player            a connected player
     * @param latestSnapshotSeq the number of the newest copy the host has sent
     *
     * @return how many copies behind the newest the player's open copy is; 0 if the player is up to date
     */
    public static long copiesBehind(ConnectedPlayer player, long latestSnapshotSeq) {
        return Math.max(0, latestSnapshotSeq - player.snapshotSeq());
    }

    /**
     * Makes a label a player sent safe to show: no control characters, no angle brackets (so it cannot be read as
     * HTML by a label or table cell), single spaces, and no longer than {@link SessionLimits#MAX_LABEL_LENGTH}.
     *
     * @param text the label as received, or {@code null}
     *
     * @return the cleaned label; empty if there was nothing to show
     */
    public static String cleanLabel(@Nullable String text) {
        if (text == null) {
            return "";
        }
        StringBuilder cleaned = new StringBuilder();
        boolean lastWasSpace = true;
        for (int i = 0; i < text.length(); i++) {
            char character = text.charAt(i);
            boolean isSpace = Character.isWhitespace(character) || Character.isISOControl(character);
            if (isSpace) {
                if (!lastWasSpace) {
                    cleaned.append(' ');
                }
            } else if ((character != '<') && (character != '>')) {
                cleaned.append(character);
            }
            lastWasSpace = isSpace;
            if (cleaned.length() >= SessionLimits.MAX_LABEL_LENGTH) {
                break;
            }
        }
        return cleaned.toString().strip();
    }
}
