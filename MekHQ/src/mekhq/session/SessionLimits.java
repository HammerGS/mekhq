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
 * The fixed sizes and timings of a campaign session. Both the host and the players use them, so the two sides always
 * agree on what is too big and what is too slow.
 */
public final class SessionLimits {
    /** The port a host listens on unless the GM picks another. MegaMek games use 2346. */
    public static final int DEFAULT_PORT = 2350;

    /** The most players a session accepts unless the GM picks another number. */
    public static final int DEFAULT_MAX_PLAYERS = 8;

    /** The largest message header accepted, in bytes. Headers are small JSON objects. */
    public static final int MAX_HEADER_BYTES = 64 * 1024;

    /** The largest gzipped campaign copy accepted, in bytes. */
    public static final long MAX_PAYLOAD_BYTES = 64L * 1024 * 1024;

    /** The largest campaign copy accepted once unzipped, in bytes. Guards against zip bombs. */
    public static final long MAX_UNZIPPED_BYTES = 512L * 1024 * 1024;

    /** The longest player name accepted, in characters. */
    public static final int MAX_NAME_LENGTH = 32;

    /** The longest tab name or selection label accepted in a presence message, in characters. */
    public static final int MAX_LABEL_LENGTH = 96;

    /** The most detached tabs listed in one presence message. */
    public static final int MAX_DETACHED_TABS = 16;

    /** How long a new connection has to send its first message, in milliseconds. */
    public static final long HANDSHAKE_TIMEOUT_MILLIS = 10_000;

    /** How long a player waits for the host to answer a connection attempt, in milliseconds. */
    public static final int CONNECT_TIMEOUT_MILLIS = 10_000;

    /** How often each side pings the other, in milliseconds. */
    public static final long PING_INTERVAL_MILLIS = 15_000;

    /** How long a connection may stay silent before it is dropped, in milliseconds. */
    public static final long SILENCE_TIMEOUT_MILLIS = 45_000;

    /** The shortest gap between two copy requests from one player, in milliseconds. */
    public static final long SNAPSHOT_REQUEST_GAP_MILLIS = 30_000;

    /** The most messages that may wait to be sent on one connection before it is dropped as too slow. */
    public static final int MAX_QUEUED_MESSAGES = 64;

    /** The shortest gap between two "Look here" pings from one player; pings sent closer together are dropped. */
    public static final long LOOK_HERE_GAP_MILLIS = 2_000;

    /** The most connections that may be waiting to log in at once. Joined players do not count. */
    public static final int MAX_WAITING_CONNECTIONS = 16;

    /** The most connections from one address that may be waiting to log in at once. */
    public static final int MAX_WAITING_PER_ADDRESS = 4;

    /** How many wrong passwords in a row one address may send before it is made to wait. */
    public static final int MAX_WRONG_PASSWORDS = 5;

    /** How long an address waits after too many wrong passwords, in milliseconds. */
    public static final long WRONG_PASSWORD_WAIT_MILLIS = 60_000;

    private SessionLimits() {
        // Constants only
    }
}
