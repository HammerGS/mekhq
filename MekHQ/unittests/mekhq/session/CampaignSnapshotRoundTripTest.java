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
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import mekhq.MekHQ;
import mekhq.campaign.Campaign;
import mekhq.campaign.finances.CurrencyManager;
import mekhq.campaign.finances.financialInstitutions.FinancialInstitutions;
import mekhq.campaign.io.CampaignLoader;
import mekhq.campaign.personnel.Person;
import mekhq.campaign.personnel.SpecialAbility;
import mekhq.campaign.personnel.medical.advancedMedical.InjuryTypes;
import mekhq.campaign.personnel.ranks.Ranks;
import mekhq.campaign.personnel.skills.SkillType;
import mekhq.campaign.unit.Unit;
import mekhq.campaign.universe.Factions;
import mekhq.campaign.universe.Systems;
import mekhq.campaign.universe.eras.Eras;
import mekhq.gui.enums.MHQTabType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import testUtilities.parts.PartsScenario;
import testUtilities.parts.UnitFixture;

/**
 * A campaign written as a copy, zipped, unzipped and loaded again holds the same units.
 */
class CampaignSnapshotRoundTripTest {

    @BeforeAll
    static void loadGameData() throws Exception {
        CurrencyManager.getInstance().loadCurrencies();
        Eras.initializeEras();
        FinancialInstitutions.initializeFinancialInstitutions();
        InjuryTypes.registerAll();
        Ranks.initializeRankSystems();
        SkillType.initializeTypes();
        SpecialAbility.initializeSPA(false);
        Factions.setInstance(Factions.loadDefault(false));
        Systems.initializeDefaultSystems();
    }

    @Test
    void aCopyLoadsWithTheSameUnits() throws Exception {
        PartsScenario scenario = PartsScenario.create();
        Unit locust = scenario.withUnit(UnitFixture.LOCUST_LCT_1V);
        Campaign original = scenario.getCampaign();

        byte[] unzipped = CampaignSnapshotWriter.writeUnzipped(original);
        byte[] received = SessionCodec.gunzip(SessionCodec.gzip(unzipped));
        Campaign copy = CampaignLoader.loadFromStream(new ByteArrayInputStream(received), mock(MekHQ.class));

        assertTrue(new String(unzipped, StandardCharsets.UTF_8).contains("<campaign"), "the copy is save XML");
        assertEquals(original.getUnits().size(), copy.getUnits().size());
        Unit copiedLocust = copy.getUnit(locust.getId());
        assertNotNull(copiedLocust, "the unit keeps its id in the copy");
        assertEquals(locust.getName(), copiedLocust.getName());
        assertEquals(original.getLocalDate(), copy.getLocalDate());
    }

    @Test
    void aCopyWithHiddenDetailsStillLoads() throws Exception {
        PartsScenario scenario = PartsScenario.create();
        Unit locust = scenario.withUnit(UnitFixture.LOCUST_LCT_1V);
        Campaign original = scenario.getCampaign();
        Person npc = new Person("Hanse", "Davion", original);
        npc.setBiography("Planned the Fourth Succession War");
        original.importPerson(npc);
        SessionPrivacy privacy = original.getSessionPrivacy();
        privacy.setPersonHidden(npc.getId(), true);
        privacy.setHideEnemyForces(true);
        privacy.setTabHidden(MHQTabType.FINANCES, true);

        byte[] edited = SessionCopyRedactor.redact(CampaignSnapshotWriter.writeUnzipped(original), privacy);
        Campaign copy = CampaignLoader.loadFromStream(new ByteArrayInputStream(edited), mock(MekHQ.class));

        assertNotNull(copy.getUnit(locust.getId()), "units are untouched");
        Person copiedNpc = copy.getPlayerForce().getHumanResources().getPerson(npc.getId());
        assertNotNull(copiedNpc, "a hidden person is still in the copy");
        assertEquals("Hanse", copiedNpc.getGivenName());
        String biography = copiedNpc.getBiography();
        assertTrue((biography == null) || !biography.contains("Succession"), "the biography is not in the copy");
        assertTrue(copy.getSessionPrivacy().isPersonHidden(npc.getId()), "the player's window knows who is hidden");
        assertTrue(copy.getSessionPrivacy().isTabHidden(MHQTabType.FINANCES));
    }
}
