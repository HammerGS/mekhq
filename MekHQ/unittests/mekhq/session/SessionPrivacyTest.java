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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;

import mekhq.gui.enums.MHQTabType;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Node;

/**
 * Checks that the GM's privacy choices survive a save and load, and that a campaign which never used them saves
 * nothing extra.
 */
class SessionPrivacyTest {
    private static Node parse(String xml) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder()
                     .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)))
                     .getDocumentElement();
    }

    private static String write(SessionPrivacy privacy) {
        StringWriter written = new StringWriter();
        try (PrintWriter writer = new PrintWriter(written)) {
            privacy.writeToXML(writer, 0);
        }
        return written.toString();
    }

    @Test
    void choicesSurviveASaveAndLoad() throws Exception {
        UUID personId = UUID.randomUUID();
        SessionPrivacy privacy = new SessionPrivacy();
        privacy.setPersonHidden(personId, true);
        privacy.setHideEnemyForces(true);
        privacy.setTabHidden(MHQTabType.FINANCES, true);

        SessionPrivacy loaded = SessionPrivacy.generateInstanceFromXML(parse(write(privacy)));

        assertTrue(loaded.isPersonHidden(personId));
        assertTrue(loaded.isHideEnemyForces());
        assertTrue(loaded.isTabHidden(MHQTabType.FINANCES));
        assertFalse(loaded.isTabHidden(MHQTabType.HANGAR));
    }

    @Test
    void nothingHiddenWritesNothing() {
        assertEquals("", write(new SessionPrivacy()));
    }

    @Test
    void unreadableEntriesAreSkipped() throws Exception {
        SessionPrivacy loaded = SessionPrivacy.generateInstanceFromXML(parse("""
              <sessionPrivacy>
                <hiddenTab>NO_SUCH_TAB</hiddenTab>
                <hiddenTab>INFIRMARY</hiddenTab>
                <hiddenPerson>not-an-id</hiddenPerson>
              </sessionPrivacy>
              """));

        assertTrue(loaded.isTabHidden(MHQTabType.INFIRMARY));
        assertTrue(loaded.getHiddenPeople().isEmpty());
    }

    @Test
    void copyIsSeparateFromTheOriginal() {
        SessionPrivacy privacy = new SessionPrivacy();
        SessionPrivacy copy = privacy.copy();
        privacy.setHideEnemyForces(true);
        privacy.setPersonHidden(UUID.randomUUID(), true);

        assertFalse(copy.isHideEnemyForces());
        assertTrue(copy.getHiddenPeople().isEmpty());
    }
}
