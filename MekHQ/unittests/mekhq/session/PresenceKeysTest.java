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
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class PresenceKeysTest {
    @Test
    void theSameItemGivesTheSameKeyOnBothSides() {
        UUID unitId = UUID.randomUUID();
        // The player's MekHQ and the GM's MekHQ each build the key from their own copy of the ID
        UUID sameIdFromTheGmsCampaign = UUID.fromString(unitId.toString());

        assertEquals(PresenceKeys.unit(unitId), PresenceKeys.unit(sameIdFromTheGmsCampaign));
    }

    @Test
    void aUnitAndAPersonWithTheSameIdDoNotMatch() {
        UUID sharedId = UUID.randomUUID();

        assertNotEquals(PresenceKeys.unit(sharedId), PresenceKeys.person(sharedId));
    }

    @Test
    void aPartAndAFormationWithTheSameNumberDoNotMatch() {
        assertNotEquals(PresenceKeys.part(12), PresenceKeys.formation(12));
    }

    @Test
    void goThereReadsTheIdBackOnlyFromTheRightKindOfKey() {
        UUID id = UUID.randomUUID();

        assertEquals(id, PresenceKeys.unitId(PresenceKeys.unit(id)));
        assertEquals(id, PresenceKeys.personId(PresenceKeys.person(id)));
        assertNull(PresenceKeys.unitId(PresenceKeys.person(id)), "a person key is not a unit");
        assertNull(PresenceKeys.personId(PresenceKeys.part(3)));
        assertNull(PresenceKeys.unitId("unit:not-an-id"), "a garbled key from the network gives nothing");
    }
}
