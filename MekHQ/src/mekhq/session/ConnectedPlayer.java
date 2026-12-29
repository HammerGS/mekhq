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

import java.util.List;

/**
 * What the host knows about one connected player at a moment in time.
 *
 * @param name              the player's name
 * @param address           the address the player connected from
 * @param tab               the name of the main tab the player is on, or empty if not yet known
 * @param selection         a short label for what the player has selected there, or empty
 * @param selectionId       which item the player has selected, as made by {@link PresenceKeys}; empty if none
 * @param detachedTabs      the names of tabs the player has torn off into their own windows
 * @param snapshotSeq       the number of the campaign copy the player is looking at; 0 if none yet
 * @param pingMillis        the last measured round trip to the player in milliseconds; -1 if not yet measured
 * @param connectedAtMillis when the player joined, by the host's clock
 * @param colorSlot         the player's colour on the GM's screen, as a slot number: the lowest slot no other player
 *                          had when this player joined, so colours stay put while players come and go
 */
public record ConnectedPlayer(String name, String address, String tab, String selection, String selectionId,
      List<String> detachedTabs, long snapshotSeq, long pingMillis, long connectedAtMillis, int colorSlot) {}
