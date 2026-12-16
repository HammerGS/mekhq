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
 * One message sent between the host and a player. Each kind of message is a record, and the set is closed: nothing
 * outside this file can add a new kind.
 *
 * <p>Messages a player may send: {@link Hello}, {@link SnapshotRequest}, {@link Presence}, {@link Ping},
 * {@link Pong} and {@link Bye}. None of them carries anything the host applies to its campaign.</p>
 */
public sealed interface SessionMessage {

    /** Why the host turned a player away. */
    enum RejectReason {
        BAD_PASSWORD,
        VERSION_MISMATCH,
        NAME_TAKEN,
        BAD_NAME,
        SESSION_FULL,
        KICKED
    }

    /** Why the host sent a campaign copy. */
    enum SnapshotReason {
        CONNECT,
        NEW_DAY,
        SCENARIO_RESOLVED,
        MANUAL,
        TIMER,
        REQUESTED
    }

    /** What the GM's MekHQ is doing, shown on the players' banner. */
    enum HostState {
        IDLE,
        ADVANCING_DAY,
        IN_BATTLE,
        CLOSING
    }

    /**
     * A player's first message.
     *
     * @param mekhqVersion    the player's MekHQ version
     * @param megamekVersion  the player's MegaMek version
     * @param sessionPassword the session password the player typed
     * @param playerName      the name to show the GM
     */
    record Hello(String mekhqVersion, String megamekVersion, String sessionPassword, String playerName)
          implements SessionMessage {}

    /**
     * The host accepted the player.
     *
     * @param campaignName     the name of the hosted campaign
     * @param gmName           the name the GM chose to show
     * @param connectedPlayers the names of the players now in the session, this one included
     */
    record Welcome(String campaignName, String gmName, List<String> connectedPlayers) implements SessionMessage {}

    /**
     * The host turned the player away. The connection closes after this.
     *
     * @param reason why
     * @param detail extra text for the player, such as the host's versions; may be empty
     */
    record Reject(RejectReason reason, String detail) implements SessionMessage {}

    /**
     * A full copy of the campaign. The gzipped save travels as the message's payload.
     *
     * @param snapshotSeq  the copy's number, which goes up by one with each new copy
     * @param campaignDate the campaign's date, as ISO text such as 3052-04-14
     * @param reason       why the copy was sent
     */
    record Snapshot(long snapshotSeq, String campaignDate, SnapshotReason reason) implements SessionMessage {}

    /** A player asks for a fresh copy. */
    record SnapshotRequest() implements SessionMessage {}

    /**
     * What the GM's MekHQ is doing.
     *
     * @param state the current state
     */
    record HostStatus(HostState state) implements SessionMessage {}

    /**
     * Where a player is looking.
     *
     * @param tab          the name of the main tab the player is on
     * @param selection    a short label for what is selected there, or empty
     * @param detachedTabs the names of tabs the player has torn off into their own windows
     * @param snapshotSeq  the number of the copy the player is looking at
     */
    record Presence(String tab, String selection, List<String> detachedTabs, long snapshotSeq)
          implements SessionMessage {}

    /**
     * A keep-alive.
     *
     * @param sentAtMillis the sender's clock when it was sent
     */
    record Ping(long sentAtMillis) implements SessionMessage {}

    /**
     * The answer to a {@link Ping}.
     *
     * @param sentAtMillis the value from the ping being answered
     */
    record Pong(long sentAtMillis) implements SessionMessage {}

    /**
     * A clean goodbye from either side.
     *
     * @param reason a short reason, for the log
     */
    record Bye(String reason) implements SessionMessage {}
}
