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

/**
 * Says whether the campaign open in this MekHQ window is a view-only copy of a GM's campaign.
 *
 * <p>Most code should ask the campaign itself with {@code Campaign.isSessionCopy()}. This flag is for the few shared
 * GUI helpers that never see a campaign, such as the base class of the right-click menus.</p>
 */
public final class ViewOnlyMode {
    private static volatile boolean active;

    private ViewOnlyMode() {
        // Static state only
    }

    /**
     * @return {@code true} if the open campaign is a view-only copy
     */
    public static boolean isActive() {
        return active;
    }

    /**
     * Called when a campaign opens or closes.
     *
     * @param isViewOnly {@code true} if the campaign now open is a view-only copy
     */
    public static void setActive(boolean isViewOnly) {
        active = isViewOnly;
    }
}
