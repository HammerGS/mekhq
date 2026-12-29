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

import mekhq.session.SessionMessage.GmPresence;
import mekhq.session.SessionMessage.HostState;
import mekhq.session.SessionMessage.LookHere;
import mekhq.session.SessionMessage.Reject;
import mekhq.session.SessionMessage.Snapshot;
import mekhq.session.SessionMessage.Welcome;

/**
 * Hears what happens on a player's connection to a campaign session. Every method is called through the executor
 * given to {@link CampaignSessionClient}, which in MekHQ is the Swing thread.
 */
public interface SessionClientListener {
    /**
     * The host accepted this player.
     *
     * @param welcome the campaign and GM names, and who else is connected
     */
    void welcomed(Welcome welcome);

    /**
     * The host turned this player away, or kicked them. The connection is closing.
     *
     * @param reject why
     */
    void rejected(Reject reject);

    /**
     * A campaign copy arrived.
     *
     * @param snapshot   the copy's number, date and reason
     * @param zippedSave the gzipped campaign save
     */
    void snapshotReceived(Snapshot snapshot, byte[] zippedSave);

    /**
     * The GM's MekHQ started or finished something, such as advancing the day.
     *
     * @param state what it is doing now
     */
    void hostStateChanged(HostState state);

    /**
     * The GM looked somewhere else.
     *
     * @param presence where the GM is looking now
     */
    default void gmPresenceChanged(GmPresence presence) {}

    /**
     * The GM or another player sent "Look here".
     *
     * @param lookHere what to look at, and who sent it
     */
    default void lookHereReceived(LookHere lookHere) {}

    /**
     * The connection closed, for any reason. Called once, after any {@link #rejected} call.
     *
     * @param reason why
     */
    void disconnected(String reason);
}
