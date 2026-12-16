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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import mekhq.MekHQ;
import mekhq.campaign.Campaign;
import mekhq.campaign.CampaignController;
import mekhq.campaign.personnel.skills.SkillType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import testUtilities.parts.PartsScenario;

/**
 * A view-only copy of a GM's campaign cannot advance the day, and being a copy, or having been hosted, leaves no mark
 * in a save.
 */
class SessionCopyGateTest {

    @BeforeAll
    static void loadSkills() {
        SkillType.initializeTypes();
    }

    @AfterEach
    void clearViewOnlyMode() {
        ViewOnlyMode.setActive(false);
    }

    @Test
    void aCampaignIsNotACopyUnlessMarked() {
        Campaign campaign = PartsScenario.create().getCampaign();

        assertFalse(campaign.isSessionCopy());
    }

    @Test
    void aCopyDoesNotAdvanceTheDay() {
        Campaign campaign = PartsScenario.create().getCampaign();
        LocalDate before = campaign.getLocalDate();
        campaign.setSessionCopy(true);

        assertFalse(campaign.newDay(), "a copy refuses to advance the day");

        assertEquals(before, campaign.getLocalDate());
        assertNull(campaign.getNewDayManager(), "the gate stops before any new day work starts");
    }

    @Test
    void theCopyMarkIsNeverWrittenToASave() {
        Campaign campaign = PartsScenario.create().getCampaign();
        String normalSave = new String(CampaignSnapshotWriter.writeUnzipped(campaign), StandardCharsets.UTF_8);
        campaign.setSessionCopy(true);

        String copySave = new String(CampaignSnapshotWriter.writeUnzipped(campaign), StandardCharsets.UTF_8);

        assertFalse(copySave.contains("sessionCopy"), "the mark is not in the save");
        assertEquals(normalSave.length(), copySave.length(), "a copy saves the same data as the original");
    }

    @Test
    void aNewControllerIsOutsideAnySession() {
        Campaign campaign = PartsScenario.create().getCampaign();

        CampaignController controller = new CampaignController(mock(MekHQ.class), campaign);

        assertEquals(SessionRole.LOCAL, controller.getSessionRole());
    }

    @Test
    void theRoleIsWhateverWasSetNotWorkedOutFromTheCampaignId() {
        Campaign campaign = PartsScenario.create().getCampaign();
        CampaignController controller = new CampaignController(mock(MekHQ.class), campaign);

        controller.setSessionRole(SessionRole.CLIENT);

        assertTrue(controller.getSessionRole().isClient());
        assertFalse(controller.getSessionRole().isHost());
    }

    @Test
    void viewOnlyModeIsOffUntilSwitchedOn() {
        assertFalse(ViewOnlyMode.isActive());

        ViewOnlyMode.setActive(true);

        assertTrue(ViewOnlyMode.isActive());
    }
}
