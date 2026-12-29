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
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.stream.XMLStreamException;

import mekhq.gui.enums.MHQTabType;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;

/**
 * Checks that the copy sent to players leaves out what the GM hid, keeps everything else, and still reads back.
 */
class SessionCopyRedactorTest {
    private static final UUID HIDDEN_ID = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID SHOWN_ID = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private static final String SAVE = """
          <?xml version="1.0" encoding="UTF-8"?>
          <campaign version="0.51.1">
            <humanResources>
              <personnel>
                <person id="%s" type="class mekhq.campaign.personnel.Person">
                  <givenName>Kerensky</givenName>
                  <rank>5</rank>
                  <skill><type>Gunnery/Mek</type><level>5</level></skill>
                  <atowAttributes><strength>6</strength><edge>2</edge></atowAttributes>
                  <biography>A secret past</biography>
                  <personnelLog><logEntry><desc>Met the spymaster</desc></logEntry></personnelLog>
                  <loyalty>3</loyalty>
                </person>
                <person id="%s" type="class mekhq.campaign.personnel.Person">
                  <givenName>Shown</givenName>
                  <skill><type>Piloting/Mek</type><level>4</level></skill>
                  <biography>An open book</biography>
                </person>
              </personnel>
            </humanResources>
            <missions>
              <contract type="AtBContract">
                <name>Raid</name>
                <obfuscatedIntel>ALLIED_COMMAND</obfuscatedIntel>
                <enemyData>
                  <factionCode>DC</factionCode>
                  <opposingCommander><person id="33333333-3333-3333-3333-333333333333"><givenName>Theodore</givenName></person></opposingCommander>
                </enemyData>
                <scenarios>
                  <scenario id="7">
                    <name>Ambush</name>
                    <botForce><name>Ryuken-ni</name><entities/></botForce>
                    <botForceStub name="Old foe"><entityStub>Atlas</entityStub></botForceStub>
                    <effectiveOpForSkill>VETERAN</effectiveOpForSkill>
                  </scenario>
                </scenarios>
              </contract>
              <contract type="AtBContract">
                <name>Garrison</name>
              </contract>
            </missions>
            <finances>
              <transactions><transaction><amount>1000</amount></transaction></transactions>
              <loans><loan><principal>500</principal></loan></loans>
              <wentIntoDebt>false</wentIntoDebt>
            </finances>
          </campaign>
          """.formatted(HIDDEN_ID, SHOWN_ID);

    private static String redact(SessionPrivacy privacy) throws XMLStreamException {
        byte[] result = SessionCopyRedactor.redact(SAVE.getBytes(StandardCharsets.UTF_8), privacy);
        return new String(result, StandardCharsets.UTF_8);
    }

    @Test
    void nothingHiddenSendsTheCopyUnchanged() throws XMLStreamException {
        byte[] save = SAVE.getBytes(StandardCharsets.UTF_8);
        assertSame(save, SessionCopyRedactor.redact(save, new SessionPrivacy()));
    }

    @Test
    void hiddenPersonKeepsTheirNameButLosesTheirDetails() throws XMLStreamException {
        SessionPrivacy privacy = new SessionPrivacy();
        privacy.setPersonHidden(HIDDEN_ID, true);

        String copy = redact(privacy);

        assertTrue(copy.contains("<givenName>Kerensky</givenName>"), copy);
        assertTrue(copy.contains("<rank>5</rank>"), copy);
        assertFalse(copy.contains("Gunnery/Mek"), copy);
        assertFalse(copy.contains("<strength>"), copy);
        assertFalse(copy.contains("A secret past"), copy);
        assertFalse(copy.contains("Met the spymaster"), copy);
        assertFalse(copy.contains("<loyalty>"), copy);
        // Someone not hidden keeps everything
        assertTrue(copy.contains("Piloting/Mek"), copy);
        assertTrue(copy.contains("An open book"), copy);
        // Nothing else is touched
        assertTrue(copy.contains("Ryuken-ni"), copy);
        assertTrue(copy.contains("<transactions>"), copy);
    }

    @Test
    void hiddenEnemyForcesLeaveTheScenarioButNotTheEnemy() throws XMLStreamException {
        SessionPrivacy privacy = new SessionPrivacy();
        privacy.setHideEnemyForces(true);

        String copy = redact(privacy);

        assertTrue(copy.contains("<name>Ambush</name>"), copy);
        assertFalse(copy.contains("Ryuken-ni"), copy);
        assertFalse(copy.contains("Old foe"), copy);
        assertFalse(copy.contains("VETERAN"), copy);
        assertFalse(copy.contains("Theodore"), copy);
        // The contract it was already hiding intel on keeps that and gains the rest
        assertTrue(copy.contains("<obfuscatedIntel>ALLIED_COMMAND,OPPOSITION,THREAT,MORALE</obfuscatedIntel>"), copy);
        // The contract with no intel list gets one, so it appears once per contract
        assertEquals(2, copy.split("<obfuscatedIntel>", -1).length - 1, copy);
        // People are untouched
        assertTrue(copy.contains("A secret past"), copy);
    }

    @Test
    void hiddenFinancesTabRemovesTheMoneyRecords() throws XMLStreamException {
        SessionPrivacy privacy = new SessionPrivacy();
        privacy.setTabHidden(MHQTabType.FINANCES, true);

        String copy = redact(privacy);

        assertFalse(copy.contains("<transactions>"), copy);
        assertFalse(copy.contains("<loans>"), copy);
        assertTrue(copy.contains("<wentIntoDebt>false</wentIntoDebt>"), copy);
    }

    @Test
    void otherHiddenTabsLeaveTheCopyUnchanged() throws XMLStreamException {
        SessionPrivacy privacy = new SessionPrivacy();
        privacy.setTabHidden(MHQTabType.INFIRMARY, true);
        byte[] save = SAVE.getBytes(StandardCharsets.UTF_8);

        assertSame(save, SessionCopyRedactor.redact(save, privacy));
    }

    @Test
    void editedCopyStillParses() throws Exception {
        SessionPrivacy privacy = new SessionPrivacy();
        privacy.setPersonHidden(HIDDEN_ID, true);
        privacy.setHideEnemyForces(true);
        privacy.setTabHidden(MHQTabType.FINANCES, true);

        byte[] copy = SessionCopyRedactor.redact(SAVE.getBytes(StandardCharsets.UTF_8), privacy);
        Document document = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                                  .parse(new ByteArrayInputStream(copy));

        assertEquals("campaign", document.getDocumentElement().getNodeName());
    }

    @Test
    void brokenSaveIsRefusedRatherThanSentAsIs() {
        SessionPrivacy privacy = new SessionPrivacy();
        privacy.setHideEnemyForces(true);
        byte[] broken = "<campaign><missions>".getBytes(StandardCharsets.UTF_8);

        assertThrows(XMLStreamException.class, () -> SessionCopyRedactor.redact(broken, privacy));
    }
}
