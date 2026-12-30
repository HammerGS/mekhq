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

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetAddress;
import java.net.UnknownHostException;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** How the host treats connections and passwords from people who may not be players. */
class LoginGuardTest {
    private static final long NOW = 1_000_000;
    private static final long WAIT = SessionLimits.WRONG_PASSWORD_WAIT_MILLIS;

    private final LoginGuard guard = new LoginGuard();
    private InetAddress stranger;
    private InetAddress player;

    @BeforeEach
    void setUp() throws UnknownHostException {
        stranger = InetAddress.getByAddress(new byte[] { 10, 0, 0, 1 });
        player = InetAddress.getByAddress(new byte[] { 10, 0, 0, 2 });
    }

    private void sendWrongPasswords(int count) {
        for (int i = 0; i < count; i++) {
            guard.recordWrongPassword(stranger, NOW);
        }
    }

    @Test
    void onlyTheAddressThatGuessedMustWait() {
        sendWrongPasswords(SessionLimits.MAX_WRONG_PASSWORDS - 1);
        assertFalse(guard.mustWait(stranger, NOW));

        assertTrue(guard.recordWrongPassword(stranger, NOW));

        assertTrue(guard.mustWait(stranger, NOW));
        assertFalse(guard.mustWait(player, NOW));
    }

    @Test
    void theWaitEnds() {
        sendWrongPasswords(SessionLimits.MAX_WRONG_PASSWORDS);

        assertTrue(guard.mustWait(stranger, NOW + WAIT - 1));
        assertFalse(guard.mustWait(stranger, NOW + WAIT));
        assertFalse(guard.recordWrongPassword(stranger, NOW + WAIT), "the count starts again after the wait");
    }

    @Test
    void forgettingOldMistakesKeepsAWaitThatIsStillRunning() {
        sendWrongPasswords(SessionLimits.MAX_WRONG_PASSWORDS);

        guard.forgetOld(NOW + WAIT - 1);

        assertTrue(guard.mustWait(stranger, NOW + WAIT - 1));
    }

    @Test
    void waitingConnectionsAreLimitedInTotalAndPerAddress() {
        assertTrue(LoginGuard.hasRoomToWait(SessionLimits.MAX_WAITING_CONNECTIONS - 1, 0));
        assertFalse(LoginGuard.hasRoomToWait(SessionLimits.MAX_WAITING_CONNECTIONS, 0));
        assertTrue(LoginGuard.hasRoomToWait(5, SessionLimits.MAX_WAITING_PER_ADDRESS - 1));
        assertFalse(LoginGuard.hasRoomToWait(5, SessionLimits.MAX_WAITING_PER_ADDRESS));
    }
}
