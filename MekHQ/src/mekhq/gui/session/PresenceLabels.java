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

import jakarta.annotation.Nullable;
import mekhq.gui.enums.MHQTabType;
import mekhq.session.PresenceTracker;

/**
 * Turns the tab names players report into what the GM sees.
 */
final class PresenceLabels {
    private PresenceLabels() {}

    /**
     * @param reportedTab the tab name a player reported
     *
     * @return the matching main tab, or {@code null} if the name is not one of this MekHQ's tabs
     */
    static @Nullable MHQTabType tabType(@Nullable String reportedTab) {
        if (reportedTab == null) {
            return null;
        }
        for (MHQTabType tabType : MHQTabType.values()) {
            if (tabType.name().equals(reportedTab)) {
                return tabType;
            }
        }
        return null;
    }

    /**
     * @param reportedTab the tab name a player reported
     *
     * @return the tab's title as shown on the tab strip, or the reported name made safe to show if it is not a known
     *       tab; empty if the player has not reported yet
     */
    static String tabName(@Nullable String reportedTab) {
        MHQTabType tabType = tabType(reportedTab);
        return (tabType == null) ? PresenceTracker.cleanLabel(reportedTab) : tabType.toString();
    }
}
