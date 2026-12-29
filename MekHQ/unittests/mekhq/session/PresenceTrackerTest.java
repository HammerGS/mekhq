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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class PresenceTrackerTest {

    private static ConnectedPlayer player(String name, String tab, List<String> detachedTabs, long snapshotSeq) {
        return new ConnectedPlayer(name, "127.0.0.1", tab, "", "", detachedTabs, snapshotSeq, 10, 0, 0);
    }

    @Test
    void playersAreGroupedByTheTabTheyAreOn() {
        List<ConnectedPlayer> players = List.of(player("Ann", "HANGAR", List.of(), 1),
              player("Bob", "PERSONNEL", List.of(), 1),
              player("Cat", "HANGAR", List.of(), 1));

        Map<String, List<String>> byTab = PresenceTracker.playersByTab(players);

        assertEquals(List.of("Ann", "Cat"), byTab.get("HANGAR"));
        assertEquals(List.of("Bob"), byTab.get("PERSONNEL"));
        assertEquals(2, byTab.size());
    }

    @Test
    void aTornOffTabCountsAsWellAsTheSelectedOne() {
        List<ConnectedPlayer> players = List.of(player("Ann", "HANGAR", List.of("TOE", "WAREHOUSE"), 1));

        Map<String, List<String>> byTab = PresenceTracker.playersByTab(players);

        assertEquals(List.of("Ann"), byTab.get("HANGAR"));
        assertEquals(List.of("Ann"), byTab.get("TOE"));
        assertEquals(List.of("Ann"), byTab.get("WAREHOUSE"));
    }

    @Test
    void aPlayerIsListedOnceForATabEvenIfReportedTwice() {
        List<ConnectedPlayer> players = List.of(player("Ann", "HANGAR", List.of("HANGAR"), 1));

        assertEquals(List.of("Ann"), PresenceTracker.playersByTab(players).get("HANGAR"));
    }

    @Test
    void aPlayerWhoHasNotReportedYetIsLeftOut() {
        List<ConnectedPlayer> players = List.of(player("Ann", "", List.of(), 0));

        assertTrue(PresenceTracker.playersByTab(players).isEmpty());
    }

    @Test
    void copiesBehindCountsFromTheNewestCopy() {
        assertEquals(0, PresenceTracker.copiesBehind(player("Ann", "HANGAR", List.of(), 7), 7));
        assertEquals(3, PresenceTracker.copiesBehind(player("Ann", "HANGAR", List.of(), 4), 7));
        assertEquals(7, PresenceTracker.copiesBehind(player("Ann", "", List.of(), 0), 7));
    }

    @Test
    void copiesBehindIsNeverNegative() {
        assertEquals(0, PresenceTracker.copiesBehind(player("Ann", "HANGAR", List.of(), 99), 7));
    }

    @Test
    void aLabelCannotCarryHtmlToTheGmsScreen() {
        String cleaned = PresenceTracker.cleanLabel("<html><b>Atlas</b> AS7-D");

        assertFalse(cleaned.contains("<"));
        assertFalse(cleaned.contains(">"));
        assertEquals("htmlbAtlas/b AS7-D", cleaned);
    }

    @Test
    void aLabelLosesControlCharactersAndExtraSpaces() {
        assertEquals("Atlas AS7-D", PresenceTracker.cleanLabel("  Atlas\n\t AS7-D\u0007 "));
    }

    @Test
    void aLabelIsCutToTheLimit() {
        String cleaned = PresenceTracker.cleanLabel("x".repeat(SessionLimits.MAX_LABEL_LENGTH * 3));

        assertEquals(SessionLimits.MAX_LABEL_LENGTH, cleaned.length());
    }

    @Test
    void aMissingLabelIsEmpty() {
        assertEquals("", PresenceTracker.cleanLabel(null));
    }
}
