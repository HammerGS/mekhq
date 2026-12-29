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

import mekhq.session.SessionMessage.LookHere;

/**
 * Hears what happens in a session the GM is hosting. Every method is called through the executor given to
 * {@link CampaignSessionHost}, which in MekHQ is the Swing thread.
 */
public interface SessionHostListener {
    /**
     * A player passed the checks and joined. They have no campaign copy yet.
     *
     * @param player the player who joined
     */
    void playerJoined(ConnectedPlayer player);

    /**
     * A player left or was dropped.
     *
     * @param playerName the player's name
     * @param reason     why they left
     */
    void playerLeft(String playerName, String reason);

    /**
     * A player moved to another tab, changed their selection, loaded a newer copy, or had their ping measured.
     *
     * @param player the player's new state
     */
    void presenceChanged(ConnectedPlayer player);

    /**
     * A player asked for a fresh campaign copy, and has not asked too recently.
     *
     * @param playerName the player's name
     */
    void snapshotRequested(String playerName);

    /**
     * A player sent "Look here".
     *
     * @param lookHere what to look at, and who sent it
     */
    default void lookHereReceived(LookHere lookHere) {}
}
