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
package mekhq.campaign.io;

import static mekhq.campaign.universe.warriorsAlmanac.WarriorsAlmanacEntry.buildAlmanacPartsData;
import static mekhq.campaign.universe.warriorsAlmanac.WarriorsAlmanacEntry.buildAlmanacUnitsData;
import static mekhq.utilities.EntityUtilities.isUnsupportedEntity;

import java.io.IOException;
import java.io.InputStream;
import java.util.Collection;

import megamek.Version;
import megamek.common.units.Entity;
import megamek.logging.MMLogger;
import mekhq.MekHQ;
import mekhq.NullEntityException;
import mekhq.campaign.Campaign;
import mekhq.campaign.CampaignFactory;
import mekhq.campaign.events.OptionsChangedEvent;
import mekhq.campaign.market.PartsStore;
import mekhq.campaign.unit.Unit;
import mekhq.campaign.universe.factionHints.WarAndPeaceProcessor;
import mekhq.gui.utilities.EventDispatch;

/**
 * The steps that turn a saved campaign into one that is ready to open. They are kept here, apart from any window, so
 * every way of loading a campaign runs the same steps in the same order.
 *
 * <p>The methods are meant to be called from a worker thread, in this order: {@link #loadFromStream},
 * {@link #applyLoadFixes} and {@link #buildAlmanacs}. Game data (factions, systems, the unit cache) must already be
 * loaded.</p>
 */
public final class CampaignLoader {
    private static final MMLogger LOGGER = MMLogger.create(CampaignLoader.class);

    /** Campaigns saved before this version need their faction relations rebuilt on load. */
    private static final Version WAR_AND_PEACE_VERSION = new Version("0.50.10");

    private CampaignLoader() {
        // Static helpers only
    }

    /**
     * Reads a campaign from a stream of save data, plain or gzipped, and restores its transient state.
     *
     * <p>The caller keeps ownership of the stream and closes it.</p>
     *
     * @param stream      the save data
     * @param application the running application
     *
     * @return the loaded campaign
     *
     * @throws CampaignXmlParseException if the save cannot be parsed
     * @throws IOException               if the stream cannot be read
     * @throws NullEntityException       if the campaign contains a unit that cannot be loaded
     * @throws InterruptedException      if the thread is interrupted while the options event is sent
     */
    public static Campaign loadFromStream(InputStream stream, MekHQ application)
          throws CampaignXmlParseException, IOException, NullEntityException, InterruptedException {
        final Campaign campaign = CampaignFactory.newInstance(application).createCampaign(stream);
        // Restores all transient attributes from serialized objects
        campaign.restore();
        campaign.cleanUp();
        // Make sure campaign options event handlers get their data. Fire on the EDT: subscribers include the
        // open campaign's GUI, which refreshes its tables; on a worker thread that sorted them concurrently
        // with the EDT and crashed the row sorters
        EventDispatch.runAndWait(() -> MekHQ.triggerEvent(new OptionsChangedEvent(campaign)));
        LOGGER.debug("Loaded a campaign with {} units", campaign.getUnits().size());
        return campaign;
    }

    /**
     * Applies the fixes every loaded campaign gets before it opens: crews leave units MekHQ no longer supports, and
     * campaigns from before 0.50.10 get their faction relations rebuilt.
     *
     * @param campaign the campaign that was just loaded
     */
    public static void applyLoadFixes(Campaign campaign) {
        unassignCrewFromUnsupportedUnits(campaign.getUnits());

        // <50.10 compatibility handler
        if (campaign.getVersion().isLowerThan(WAR_AND_PEACE_VERSION)) {
            new WarAndPeaceProcessor(campaign, true);
        }
    }

    /**
     * Builds the parts and units almanacs for a campaign. Every campaign needs them before it opens, new or loaded.
     *
     * @param campaign the campaign to build the almanacs for
     */
    public static void buildAlmanacs(Campaign campaign) {
        PartsStore partsStore = campaign.getPartsStore();
        // Parts carry separate Inner Sphere and Clan tech dates; use the player force's perspective.
        boolean isClanForce = campaign.getPlayerForce().isClanForce();
        campaign.setPartsAlmanac(buildAlmanacPartsData(partsStore, isClanForce));
        campaign.setUnitsAlmanac(buildAlmanacUnitsData());
    }

    /**
     * Clears the crew of every unit whose type MekHQ does not support. Units with no entity are skipped.
     *
     * @param units the units to check
     */
    private static void unassignCrewFromUnsupportedUnits(Collection<Unit> units) {
        for (Unit unit : units) {
            Entity entity = unit.getEntity();

            if (entity == null) {
                continue;
            }

            if (isUnsupportedEntity(entity)) {
                unit.clearCrew();
            }
        }
    }
}
