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

import java.util.UUID;

import jakarta.annotation.Nullable;

/**
 * Builds the keys MekHQ sends to say which item is selected, and that the other side builds for its own rows to find
 * the same item. A view-only copy is made from the GM's save, so units, people, parts and formations keep their IDs
 * and the keys match.
 *
 * <p>A key is only used to find a row in the receiver's own window. Nothing in the campaign is changed by one.</p>
 */
public final class PresenceKeys {
    private static final String UNIT_PREFIX = "unit:";
    private static final String PERSON_PREFIX = "person:";

    private PresenceKeys() {}

    /**
     * @param key a key, as made by this class
     *
     * @return the unit's ID if it is a unit key, otherwise {@code null}
     */
    public static @Nullable UUID unitId(String key) {
        return idAfter(key, UNIT_PREFIX);
    }

    /**
     * @param key a key, as made by this class
     *
     * @return the person's ID if it is a person key, otherwise {@code null}
     */
    public static @Nullable UUID personId(String key) {
        return idAfter(key, PERSON_PREFIX);
    }

    private static @Nullable UUID idAfter(String key, String prefix) {
        if (!key.startsWith(prefix)) {
            return null;
        }
        try {
            return UUID.fromString(key.substring(prefix.length()));
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /**
     * @param unitId the unit's ID
     *
     * @return the key for that unit
     */
    public static String unit(UUID unitId) {
        return UNIT_PREFIX + unitId;
    }

    /**
     * @param personId the person's ID
     *
     * @return the key for that person
     */
    public static String person(UUID personId) {
        return PERSON_PREFIX + personId;
    }

    /**
     * @param partId the part's ID
     *
     * @return the key for that part
     */
    public static String part(int partId) {
        return "part:" + partId;
    }

    /**
     * @param formationId the formation's ID
     *
     * @return the key for that formation
     */
    public static String formation(int formationId) {
        return "formation:" + formationId;
    }
}
