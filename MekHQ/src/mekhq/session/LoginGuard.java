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

import java.net.InetAddress;
import java.util.HashMap;
import java.util.Map;

/**
 * Protects a host whose port is open to the internet from people who are not players: it limits how many connections
 * may wait to log in, and makes an address wait after too many wrong passwords.
 *
 * <p>Times are passed in rather than read from the clock. Not thread safe: the host calls it with its lock held.</p>
 */
final class LoginGuard {

    /**
     * The wrong passwords one address has sent in a row.
     *
     * @param count      how many
     * @param lastMillis when the last one arrived
     */
    private record WrongPasswords(int count, long lastMillis) {
        private boolean isOld(long nowMillis) {
            return (nowMillis - lastMillis) >= SessionLimits.WRONG_PASSWORD_WAIT_MILLIS;
        }
    }

    private final Map<InetAddress, WrongPasswords> wrongPasswords = new HashMap<>();

    /**
     * @param waiting            how many connections are already waiting to log in
     * @param waitingFromAddress how many of those are from the new connection's address
     *
     * @return {@code true} if one more connection may wait to log in
     */
    static boolean hasRoomToWait(int waiting, int waitingFromAddress) {
        return (waiting < SessionLimits.MAX_WAITING_CONNECTIONS)
              && (waitingFromAddress < SessionLimits.MAX_WAITING_PER_ADDRESS);
    }

    /**
     * @param address   the address trying to log in
     * @param nowMillis the time now
     *
     * @return {@code true} if this address has sent too many wrong passwords and must wait. Trying again while waiting
     *       does not make the wait longer
     */
    boolean mustWait(InetAddress address, long nowMillis) {
        WrongPasswords earlier = wrongPasswords.get(address);
        return (earlier != null) && !earlier.isOld(nowMillis)
              && (earlier.count() >= SessionLimits.MAX_WRONG_PASSWORDS);
    }

    /**
     * @param address   the address that sent a wrong password
     * @param nowMillis the time now
     *
     * @return {@code true} if this address must now wait
     */
    boolean recordWrongPassword(InetAddress address, long nowMillis) {
        WrongPasswords earlier = wrongPasswords.get(address);
        int count = ((earlier == null) || earlier.isOld(nowMillis)) ? 1 : (earlier.count() + 1);
        wrongPasswords.put(address, new WrongPasswords(count, nowMillis));
        return count >= SessionLimits.MAX_WRONG_PASSWORDS;
    }

    /**
     * @param address the address that sent the right password, which starts again with a clean slate
     */
    void recordRightPassword(InetAddress address) {
        wrongPasswords.remove(address);
    }

    /**
     * Drops addresses whose last wrong password was long enough ago not to matter.
     *
     * @param nowMillis the time now
     */
    void forgetOld(long nowMillis) {
        wrongPasswords.values().removeIf(entry -> entry.isOld(nowMillis));
    }
}
